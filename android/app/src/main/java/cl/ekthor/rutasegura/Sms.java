package cl.ekthor.rutasegura;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

/**
 * Avisos a los tutores por dos canales:
 *  - WhatsApp automático con CallMeBot (cada tutor activa su API key; necesita internet).
 *  - SMS (sin internet, solo señal celular). Se puede apagar en Configuración.
 */
final class Sms {
    private Sms() {}

    /** Número del bot de CallMeBot (cambia cuando se llena; se puede editar en la app). */
    static final String CALLMEBOT_PHONE = "+34 610 39 84 97";

    static String botPhone(Context c) {
        String b = Store.s(c, Store.C_BOT, "").trim();
        return b.isEmpty() ? CALLMEBOT_PHONE : b;
    }
    static final String CALLMEBOT_MSG = "I allow callmebot to send me messages";
    static final String CALLMEBOT_HELP = "https://www.callmebot.com/blog/free-api-whatsapp-messages/";

    /** Quita tildes y símbolos para que el SMS use el alfabeto GSM (más largo y más barato). */
    static String plain(String s) {
        String n = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{Mn}+", "");
        n = n.replace("·", "-").replace("±", "+/-").replace("¿", "").replace("¡", "");
        return n.replaceAll("[^\\x09\\x0A\\x0D\\x20-\\x7E]", "");
    }

    static String cleanPhone(String p) {
        String x = p.replaceAll("[^0-9+]", "");
        if (x.startsWith("00")) x = "+" + x.substring(2);
        if (!x.startsWith("+")) {
            if (x.length() == 9 && x.startsWith("9")) x = "+56" + x;          // celular chileno
            else if (x.length() == 11 && x.startsWith("56")) x = "+" + x;
        }
        return x;
    }

    static boolean hasPerm(Context c) {
        return c.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean smsOn(Context c) { return Store.b(c, Store.C_SMS_ON, true); }

    static boolean hasWhatsApp(JSONObject t) { return t != null && !t.optString("wa").trim().isEmpty(); }

    /** Envía el mensaje a todos los tutores por WhatsApp (si tienen API key) y por SMS (si está activo). */
    static int sendAll(Context c, String msg) {
        JSONArray t = Store.tutors(c);
        int app = Server.enabled() ? Circle.appTutorCount(c) : 0;      // tutores con la app (el servidor les avisa)
        if (t.length() == 0 && app == 0) {
            Store.log(c, "No hay tutores configurados: no se envió el aviso.");
            return 0;
        }
        int n = 0;
        boolean sms = smsOn(c);
        List<JSONObject> wa = new ArrayList<>();
        List<JSONObject> tg = new ArrayList<>();
        boolean tgOn = Telegram.enabled(c);
        boolean srv = Server.enabled();
        boolean srvSms = srv && Store.b(c, Server.K_SMS, false);
        List<String> central = new ArrayList<>();
        List<String> srvPhones = new ArrayList<>();
        for (int k = 0; k < t.length(); k++) {
            JSONObject o = t.optJSONObject(k);
            if (o == null) continue;
            boolean any = false;
            if (srv && !o.optString("tgc").isEmpty()) { central.add(o.optString("tgc")); any = true; }   // bot central
            else if (tgOn && Telegram.has(o)) { tg.add(o); any = true; }                                // bot propio
            if (hasWhatsApp(o) && !BuildConfig.REQUIRE_SUB) { wa.add(o); any = true; }               // CallMeBot: solo versión de pruebas
            if (sms && sendSms(c, o, msg)) any = true;
            else if (srvSms) { srvPhones.add(cleanPhone(o.optString("phone"))); any = true; }       // SMS desde el servidor
            if (any) n++;
        }
        if (!central.isEmpty() || !srvPhones.isEmpty() || app > 0) Server.notifyAsync(c, msg, central, srvPhones);
        n += app;
        if (!tg.isEmpty()) Telegram.sendAsync(c, tg, msg);
        if (!wa.isEmpty()) sendWhatsAppAsync(c, wa, msg);
        if (n == 0) Store.log(c, "⚠ Ningún canal disponible: activa Telegram para tus tutores en Configuración.");
        return n;
    }

    // ---- WhatsApp (CallMeBot) ----
    private static void sendWhatsAppAsync(Context ctx, List<JSONObject> tutors, String msg) {
        final Context c = ctx.getApplicationContext();
        new Thread(() -> {
            for (JSONObject o : tutors) {
                String name = o.optString("name");
                String err = null;
                for (int attempt = 0; attempt < 4; attempt++) {
                    err = sendWhatsApp(cleanPhone(o.optString("phone")), o.optString("wa").trim(), msg);
                    if (err == null) break;
                    try { Thread.sleep(20000L * (attempt + 1)); } catch (InterruptedException ignored) {}
                }
                Store.log(c, err == null ? "WhatsApp enviado a " + name + "." : "WhatsApp a " + name + " falló: " + err);
            }
        }).start();
    }

    /** Envío bloqueante. Devuelve null si salió bien, o el error. */
    static String sendWhatsApp(String phone, String apikey, String msg) {
        HttpURLConnection con = null;
        try {
            String u = "https://api.callmebot.com/whatsapp.php?phone=" + URLEncoder.encode(phone, "UTF-8")
                    + "&text=" + URLEncoder.encode(msg, "UTF-8")
                    + "&apikey=" + URLEncoder.encode(apikey, "UTF-8");
            con = (HttpURLConnection) new URL(u).openConnection();
            con.setConnectTimeout(15000);
            con.setReadTimeout(30000);
            con.setRequestProperty("User-Agent", "RutaSegura/1.1");
            int code = con.getResponseCode();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    code >= 400 ? con.getErrorStream() : con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null && sb.length() < 2000) sb.append(line).append(' ');
            } catch (Exception ignored) {}
            String body = sb.toString().replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim();
            String low = body.toLowerCase();
            if (code == 200 && (low.contains("queued") || low.contains("sent"))) return null;
            if (code == 200 && !low.contains("apikey is invalid") && !low.contains("error")) return null;
            if (low.contains("apikey")) return "API key no válida para " + phone;
            return "HTTP " + code + (body.isEmpty() ? "" : " " + body.substring(0, Math.min(120, body.length())));
        } catch (Exception e) {
            return "sin internet (" + e.getClass().getSimpleName() + ")";
        } finally {
            if (con != null) con.disconnect();
        }
    }

    // ---- SMS ----
    private static boolean sendSms(Context c, JSONObject o, String msg) {
        if (!hasPerm(c)) {
            Store.log(c, "Sin permiso de SMS.");
            return false;
        }
        String phone = cleanPhone(o.optString("phone"));
        if (phone.length() < 6) return false;
        String m = plain(msg);
        String lastErr = null;
        for (SmsManager sm : managers(c)) {
            try {
                ArrayList<String> parts = sm.divideMessage(m);
                if (parts.size() > 1) sm.sendMultipartTextMessage(phone, null, parts, null, null);
                else sm.sendTextMessage(phone, null, m, null, null);
                return true;
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
        }
        Store.log(c, "SMS a " + o.optString("name") + " no salió (" + lastErr + "). " +
                (Telegram.has(o) || hasWhatsApp(o) ? "Se usa Telegram/WhatsApp." : "Activa Telegram para este tutor."));
        return false;
    }

    /** Distintas formas de obtener el SmsManager (algunos teléfonos con doble SIM o eSIM fallan con la primera). */
    @SuppressWarnings("deprecation")
    private static List<SmsManager> managers(Context c) {
        List<SmsManager> l = new ArrayList<>();
        try {
            int sub = SubscriptionManager.getDefaultSmsSubscriptionId();
            if (sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                if (Build.VERSION.SDK_INT >= 31) {
                    SmsManager m = c.getSystemService(SmsManager.class);
                    if (m != null) l.add(m.createForSubscriptionId(sub));
                } else {
                    l.add(SmsManager.getSmsManagerForSubscriptionId(sub));
                }
            }
        } catch (Exception ignored) {}
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                SmsManager m = c.getSystemService(SmsManager.class);
                if (m != null) l.add(m);
            }
        } catch (Exception ignored) {}
        try { l.add(SmsManager.getDefault()); } catch (Exception ignored) {}
        return l;
    }
}
