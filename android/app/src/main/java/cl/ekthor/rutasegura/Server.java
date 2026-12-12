package cl.ekthor.rutasegura;

import android.content.Context;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;

/**
 * Conexión con el servidor de RutaSegura (Cloudflare). Es una capa extra:
 * si no hay servidor o no hay internet, la app funciona igual que siempre.
 *  - Bot central de Telegram para los tutores
 *  - Aviso si el teléfono deja de reportar en plena salida
 *  - Mapa en vivo para el tutor
 *  - Contador de salidas gratis que no se reinicia al reinstalar
 */
final class Server {
    private Server() {}

    static final String T_TRIP = "t_srvTrip", T_VIEW = "t_view", T_LAST_PING = "t_lastPing", T_TRY = "t_srvTry";
    static final String K_REG = "srv_reg", K_FREE = "srv_free", K_BOT = "srv_bot", K_SMS = "srv_sms", K_CFG_AT = "srv_cfgAt";

    static String base() {
        String b = BuildConfig.SERVER_URL;
        return b == null ? "" : b.trim().replaceAll("/+$", "");
    }

    static boolean enabled() { return !base().isEmpty(); }

    /** Bot central disponible (servidor con token de Telegram configurado). */
    static String bot(Context c) { return Store.s(c, K_BOT, ""); }
    static boolean centralTelegram(Context c) { return enabled() && !bot(c).isEmpty(); }

    // ---- identidad del teléfono ----
    static String device(Context c) {
        String id = null;
        try { id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID); } catch (Exception ignored) {}
        if (id == null || id.isEmpty()) {
            id = Store.s(c, "srv_uuid", "");
            if (id.isEmpty()) { id = UUID.randomUUID().toString(); Store.put(c, "srv_uuid", id); }
        }
        return "a-" + Store.hash(id).substring(0, 32);
    }

    static String key(Context c) {
        String k = Store.s(c, "srv_key", "");
        if (k.isEmpty()) {
            byte[] b = new byte[24];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            k = sb.toString();
            Store.put(c, "srv_key", k);
        }
        return k;
    }

    // ---- HTTP ----
    private static JSONObject http(String method, String path, JSONObject b) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(base() + path).openConnection();
            con.setConnectTimeout(10000);
            con.setReadTimeout(20000);
            con.setRequestMethod(method);
            con.setRequestProperty("User-Agent", "RutaSegura-Android");
            if (b != null) {
                con.setDoOutput(true);
                con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = con.getOutputStream()) { os.write(b.toString().getBytes(StandardCharsets.UTF_8)); }
            }
            int code = con.getResponseCode();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    code >= 400 ? con.getErrorStream() : con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            JSONObject o = new JSONObject(sb.toString());
            o.put("_http", code);
            return o;
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** POST autenticado (bloqueante). Registra el teléfono si hace falta. */
    static JSONObject post(Context c, String path, JSONObject b) {
        if (!enabled()) return null;
        try {
            if (!Store.b(c, K_REG, false) && !"/api/register".equals(path)) register(c);
            b.put("device", device(c));
            b.put("key", key(c));
            JSONObject r = http("POST", path, b);
            if (r != null && r.optInt("_http") == 401 && !"/api/register".equals(path)) {
                Store.putB(c, K_REG, false);
                register(c);
                r = http("POST", path, b);
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    static void bg(Runnable r) { new Thread(r).start(); }

    /** Registro + configuración (bloqueante). */
    static boolean register(Context c) {
        if (!enabled()) return false;
        try {
            JSONObject b = new JSONObject().put("device", device(c)).put("key", key(c)).put("name", Store.name(c));
            JSONObject r = http("POST", "/api/register", b);
            if (r != null && r.optBoolean("ok")) {
                Store.putB(c, K_REG, true);
                Store.putI(c, K_FREE, r.optInt("freeUsed", 0));
            }
            JSONObject cfg = http("GET", "/api/config", null);
            if (cfg != null && cfg.optBoolean("ok")) {
                Store.put(c, K_BOT, cfg.isNull("bot") ? "" : cfg.optString("bot", ""));
                Store.putB(c, K_SMS, cfg.optBoolean("sms", false));
                Store.putL(c, K_CFG_AT, System.currentTimeMillis());
            }
            return r != null && r.optBoolean("ok");
        } catch (Exception e) {
            return false;
        }
    }

    /** Al abrir la app: registra y actualiza la configuración (máx. cada 10 min). */
    static void refreshAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!enabled()) return;
        if (System.currentTimeMillis() - Store.l(c, K_CFG_AT, 0) < 10 * 60000L && Store.b(c, K_REG, false)) return;
        bg(() -> register(c));
    }

    // ---- salidas gratis ----
    static void useFreeAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!enabled()) return;
        bg(() -> {
            try {
                JSONObject r = post(c, "/api/free", new JSONObject().put("use", true));
                if (r != null && r.optBoolean("ok")) Store.putI(c, K_FREE, r.optInt("freeUsed", 0));
            } catch (Exception ignored) {}
        });
    }

    // ---- tutores de Telegram (bot central) ----
    static JSONArray centralChats(Context c) {
        JSONArray a = new JSONArray();
        JSONArray t = Store.tutors(c);
        for (int k = 0; k < t.length(); k++) {
            JSONObject o = t.optJSONObject(k);
            if (o != null && !o.optString("tgc").isEmpty()) a.put(o.optString("tgc"));
        }
        return a;
    }

    /** Comprueba si el tutor ya tocó "Iniciar" en el bot con su código. Devuelve el chat o null (bloqueante). */
    static String checkLink(Context c, String code) {
        try {
            JSONObject r = post(c, "/api/tg/check", new JSONObject().put("code", code));
            if (r == null || !r.optBoolean("ok") || r.isNull("chat")) return null;
            String chat = r.optString("chat", "");
            return chat.isEmpty() ? null : chat;
        } catch (Exception e) {
            return null;
        }
    }

    /** Envía un aviso por el bot central (y SMS del servidor si corresponde). */
    static void notifyAsync(Context ctx, String text, List<String> chats, List<String> phones) {
        final Context c = ctx.getApplicationContext();
        final double[] pin = text.contains("maps.google.com/?q=") ? Telegram.currentCoords(c) : null;
        bg(() -> {
            JSONObject r = null;
            for (int attempt = 0; attempt < 4 && r == null; attempt++) {
                try {
                    JSONObject b = new JSONObject().put("text", text)
                            .put("chats", new JSONArray(chats)).put("phones", new JSONArray(phones));
                    if (pin != null) b.put("lat", pin[0]).put("lng", pin[1]);
                    r = post(c, "/api/notify", b);
                } catch (Exception ignored) {}
                if (r == null) { try { Thread.sleep(15000L * (attempt + 1)); } catch (InterruptedException ignored) {} }
            }
            if (r == null) Store.log(c, "Servidor sin conexión: el aviso por el bot central no salió.");
            else if (!r.optBoolean("ok")) Store.log(c, "Servidor: " + r.optString("error", "error"));
            else Store.log(c, "Servidor: " + r.optInt("tg") + " Telegram" + (r.optInt("sms") > 0 ? ", " + r.optInt("sms") + " SMS" : "")
                    + (r.optInt("app") > 0 ? ", " + r.optInt("app") + " tutor(es) con la app" : "") + ".");
        });
    }

    // ---- salidas ----
    static String viewLine(Context c) {
        String v = Store.s(c, T_VIEW, "");
        return v.isEmpty() ? "" : "\nMapa en vivo: " + v;
    }

    /** Registra la salida en el servidor (bloqueante dentro del hilo) y luego ejecuta 'after'. */
    static void tripStartAsync(Context ctx, Runnable after) {
        final Context c = ctx.getApplicationContext();
        if (!enabled()) { if (after != null) after.run(); return; }
        Store.putL(c, T_TRY, System.currentTimeMillis());
        bg(() -> {
            try {
                JSONObject b = new JSONObject()
                        .put("name", Store.name(c))
                        .put("mode", Trip.mode(c))
                        .put("chats", centralChats(c))
                        .put("phones", serverPhones(c));
                if (Trip.hasDest(c)) {
                    b.put("dest", new JSONObject().put("name", Trip.dest(c))
                            .put("lat", Store.d(c, Trip.DLAT)).put("lng", Store.d(c, Trip.DLNG)));
                }
                JSONObject r = post(c, "/api/trip/start", b);
                if (r != null && r.optBoolean("ok") && Trip.active(c)) {
                    Store.put(c, T_TRIP, r.optString("tripId"));
                    Store.put(c, T_VIEW, r.optString("view"));
                    Store.putL(c, T_LAST_PING, 0);
                    Store.log(c, "Servidor: salida registrada (mapa en vivo y aviso si el teléfono deja de reportar).");
                }
            } catch (Exception ignored) {}
            if (after != null) after.run();
        });
    }

    private static JSONArray serverPhones(Context c) {
        JSONArray a = new JSONArray();
        if (!Store.b(c, K_SMS, false)) return a;
        JSONArray t = Store.tutors(c);
        for (int k = 0; k < t.length(); k++) {
            JSONObject o = t.optJSONObject(k);
            if (o != null) a.put(Sms.cleanPhone(o.optString("phone")));
        }
        return a;
    }

    /** Desde el servicio, cada ~20 s: reporta cada 2 min (cada 30 s si hay desvío o alerta). */
    static void tick(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!enabled() || !Trip.active(c)) return;
        long now = System.currentTimeMillis();
        String trip = Store.s(c, T_TRIP, "");
        if (trip.isEmpty()) {
            if (now - Store.l(c, T_TRY, 0) > 120000) tripStartAsync(c, null);   // reintento si al iniciar no había internet
            return;
        }
        String st = Trip.state(c);
        long every = Trip.NORMAL.equals(st) ? 120000 : 30000;
        if (now - Store.l(c, T_LAST_PING, 0) < every) return;
        Store.putL(c, T_LAST_PING, now);
        bg(() -> {
            try {
                JSONObject b = new JSONObject().put("tripId", trip)
                        .put("state", st).put("silent", Trip.silent(c))
                        .put("reason", Store.s(c, Trip.REASON, "")).put("mode", Trip.mode(c));
                if (Trip.hasFix(c)) {
                    b.put("lat", Store.d(c, Trip.LAT)).put("lng", Store.d(c, Trip.LNG)).put("acc", Store.f(c, Trip.ACC, 0));
                }
                int bat = Trip.battery(c);
                if (bat >= 0) b.put("bat", bat);
                if (Trip.hasDest(c)) {
                    b.put("dest", new JSONObject().put("name", Trip.dest(c))
                            .put("lat", Store.d(c, Trip.DLAT)).put("lng", Store.d(c, Trip.DLNG)));
                }
                post(c, "/api/trip/ping", b);
            } catch (Exception ignored) {}
        });
    }

    static void tripEndAsync(Context ctx, String tripId) {
        final Context c = ctx.getApplicationContext();
        if (!enabled() || tripId == null || tripId.isEmpty()) return;
        bg(() -> {
            for (int attempt = 0; attempt < 5; attempt++) {
                try {
                    JSONObject r = post(c, "/api/trip/end", new JSONObject().put("tripId", tripId));
                    if (r != null && r.optBoolean("ok")) return;
                } catch (Exception ignored) {}
                try { Thread.sleep(20000L * (attempt + 1)); } catch (InterruptedException ignored) {}
            }
        });
    }
}
