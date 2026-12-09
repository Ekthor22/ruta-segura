package cl.ekthor.rutasegura;

import android.content.Context;
import android.location.Location;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

/**
 * Avisos por Telegram con un bot propio del usuario (API oficial, gratis, sin límite de usuarios).
 * - El usuario crea su bot con @BotFather y pega el token en la app.
 * - Cada tutor toca un link t.me/<bot>?start=<código> → queda registrado (chat_id).
 * - El tutor puede escribir "ubicación" al bot durante una salida y recibe la ubicación al instante.
 */
final class Telegram {
    private Telegram() {}

    static final String BOTFATHER = "https://t.me/BotFather";
    private static volatile boolean polling;

    static String token(Context c) { return Store.s(c, Store.C_TG_TOKEN, "").trim(); }
    static String user(Context c) { return Store.s(c, Store.C_TG_USER, "").trim(); }
    static boolean enabled(Context c) { return !token(c).isEmpty() && !user(c).isEmpty(); }
    static boolean has(JSONObject t) { return t != null && !t.optString("tg").trim().isEmpty(); }

    static String newCode() {
        String abc = "abcdefghjkmnpqrstuvwxyz23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder("rs");
        for (int k = 0; k < 8; k++) sb.append(abc.charAt(r.nextInt(abc.length())));
        return sb.toString();
    }

    static String startLink(Context c, String code) {
        return "https://t.me/" + user(c) + "?start=" + code;
    }

    // ---- HTTP ----
    /** Llama a la API (POST form). Devuelve el JSON o null. Bloqueante. */
    static JSONObject call(String token, String method, String form) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL("https://api.telegram.org/bot" + token + "/" + method).openConnection();
            con.setConnectTimeout(12000);
            con.setReadTimeout(20000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
            byte[] body = (form == null ? "" : form).getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = con.getOutputStream()) { os.write(body); }
            int code = con.getResponseCode();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    code >= 400 ? con.getErrorStream() : con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** Valida el token y devuelve el @usuario del bot, o null. */
    static String getMe(String token) {
        JSONObject o = call(token, "getMe", "");
        if (o == null || !o.optBoolean("ok")) return null;
        JSONObject r = o.optJSONObject("result");
        return r == null ? null : r.optString("username", null);
    }

    /** Devuelve null si salió bien, o el error. */
    static String sendText(String token, String chatId, String text) {
        JSONObject o = call(token, "sendMessage", "chat_id=" + enc(chatId) + "&text=" + enc(text)
                + "&disable_web_page_preview=true");
        if (o == null) return "sin internet";
        if (o.optBoolean("ok")) return null;
        return o.optString("description", "error");
    }

    static void sendLocation(String token, String chatId, double lat, double lng) {
        call(token, "sendLocation", "chat_id=" + enc(chatId) + "&latitude=" + Geo.coord(lat) + "&longitude=" + Geo.coord(lng));
    }

    /** Coordenadas actuales (del seguimiento o del GPS) o null. */
    static double[] currentCoords(Context c) {
        if (Trip.active(c) && Trip.hasFix(c)) return new double[]{Store.d(c, Trip.LAT), Store.d(c, Trip.LNG)};
        Location l = Geo.lastKnown(c);
        return l == null ? null : new double[]{l.getLatitude(), l.getLongitude()};
    }

    /** Envía a los tutores con Telegram (en hilo secundario, con reintentos). Agrega el pin de ubicación si el mensaje la trae. */
    static void sendAsync(Context ctx, List<JSONObject> tutors, String msg) {
        final Context c = ctx.getApplicationContext();
        final String token = token(c);
        final boolean withPin = msg.contains("maps.google.com/?q=");
        final double[] pin = withPin ? currentCoords(c) : null;
        new Thread(() -> {
            for (JSONObject o : tutors) {
                String chat = o.optString("tg");
                String err = null;
                for (int attempt = 0; attempt < 4; attempt++) {
                    err = sendText(token, chat, msg);
                    if (err == null) break;
                    if (!"sin internet".equals(err)) break;
                    try { Thread.sleep(20000L * (attempt + 1)); } catch (InterruptedException ignored) {}
                }
                if (err == null && pin != null) sendLocation(token, chat, pin[0], pin[1]);
                Store.log(c, err == null ? "Telegram enviado a " + o.optString("name") + "." : "Telegram a " + o.optString("name") + " falló: " + err);
            }
        }).start();
    }

    /**
     * Lee los mensajes que llegaron al bot:
     *  - "/start <código>": registra al tutor dueño de ese código.
     *  - "ubicación" / "dónde" desde un tutor: responde con la ubicación actual.
     * Bloqueante; devuelve cuántos tutores quedaron registrados en esta pasada.
     */
    static synchronized int poll(Context ctx) {
        Context c = ctx.getApplicationContext();
        if (!enabled(c)) return 0;
        String token = token(c);
        long offset = Store.l(c, Store.C_TG_OFFSET, 0);
        JSONObject res = call(token, "getUpdates", "offset=" + offset + "&timeout=0&allowed_updates=" + enc("[\"message\"]"));
        if (res == null || !res.optBoolean("ok")) return 0;
        JSONArray ups = res.optJSONArray("result");
        if (ups == null || ups.length() == 0) return 0;
        JSONArray tutors = Store.tutors(c);
        int registered = 0;
        boolean changed = false;
        long nowSec = System.currentTimeMillis() / 1000;
        for (int k = 0; k < ups.length(); k++) {
            JSONObject u = ups.optJSONObject(k);
            if (u == null) continue;
            offset = Math.max(offset, u.optLong("update_id") + 1);
            JSONObject m = u.optJSONObject("message");
            if (m == null) continue;
            JSONObject chat = m.optJSONObject("chat");
            if (chat == null) continue;
            String chatId = String.valueOf(chat.optLong("id"));
            String text = m.optString("text", "").trim();
            String low = Sms.plain(text).toLowerCase();

            if (low.startsWith("/start")) {
                String code = text.length() > 6 ? text.substring(6).trim() : "";
                boolean ok = false;
                for (int j = 0; j < tutors.length(); j++) {
                    JSONObject t = tutors.optJSONObject(j);
                    if (t != null && !code.isEmpty() && code.equals(t.optString("tgcode"))) {
                        try { t.put("tg", chatId); } catch (Exception ignored) {}
                        changed = true; ok = true; registered++;
                        Store.log(c, "Telegram: " + t.optString("name") + " quedó registrado/a.");
                        sendText(token, chatId, "✅ Listo, " + t.optString("name") + ". Quedaste como tutor/a de " + Store.name(c)
                                + " en RutaSegura.\n\nRecibirás aquí sus avisos de salida, desvíos, alertas y SOS con su ubicación "
                                + "(Google Maps y Waze).\n\nDurante una salida puedes escribir \"ubicación\" y te responderé dónde está.");
                    }
                }
                if (!ok) sendText(token, chatId, "Este bot es de RutaSegura. Pide a tu contacto que te envíe su link de invitación.");
                continue;
            }

            JSONObject tutor = null;
            for (int j = 0; j < tutors.length(); j++) {
                JSONObject t = tutors.optJSONObject(j);
                if (t != null && chatId.equals(t.optString("tg"))) tutor = t;
            }
            if (tutor == null) continue;
            boolean fresh = nowSec - m.optLong("date", nowSec) < 600;
            if (fresh && (low.contains("ubic") || low.contains("donde") || low.contains("/ubicacion") || low.contains("where"))) {
                String head = Trip.active(c) && !Trip.hidden(c)
                        ? "📍 " + Store.name(c) + " — " + Trip.shortStatus(c)
                        : "📍 Ubicación de " + Store.name(c) + (Trip.active(c) ? "" : " (sin salida activa)");
                sendText(token, chatId, head + Trip.locBlock(c));
                double[] p = currentCoords(c);
                if (p != null) sendLocation(token, chatId, p[0], p[1]);
                Store.log(c, "Telegram: " + tutor.optString("name") + " pidió la ubicación (respondida).");
            } else if (fresh) {
                sendText(token, chatId, "Escribe \"ubicación\" para saber dónde está " + Store.name(c) + ".");
            }
        }
        Store.putL(c, Store.C_TG_OFFSET, offset);
        if (changed) Store.saveTutors(c, tutors);
        return registered;
    }

    /** Lectura periódica desde el servicio (sin bloquear el hilo principal). */
    static void pollAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!enabled(c) || polling) return;
        polling = true;
        new Thread(() -> {
            try { poll(c); } catch (Exception ignored) {} finally { polling = false; }
        }).start();
    }
}
