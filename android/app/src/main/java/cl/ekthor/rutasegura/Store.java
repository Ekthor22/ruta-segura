package cl.ekthor.rutasegura;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** Almacenamiento local (configuración, estado del viaje y bitácora). Nada sale del teléfono salvo los SMS. */
final class Store {
    private Store() {}

    // ---- Configuración ----
    static final String C_NAME = "c_name";
    static final String C_TUTORS = "c_tutors";
    static final String C_PERSONAL = "c_personalHash";
    static final String C_DURESS = "c_duressHash";
    static final String C_HOME_HAS = "c_home_has";
    static final String C_HOME_LAT = "c_home_lat";
    static final String C_HOME_LNG = "c_home_lng";
    static final String C_HOME_NAME = "c_home_name";
    static final String C_PLACES = "c_places";
    static final String C_DEV_M = "c_devM";
    static final String C_ARR_M = "c_arrM";
    static final String C_STAY_M = "c_stayM";
    static final String C_CONF_MIN = "c_confMin";
    static final String C_STOP_MIN = "c_stopMin";
    static final String C_CHECK_MIN = "c_checkMin";
    static final String C_ALERT_MIN = "c_alertMin";
    static final String C_SMS_START = "c_smsStart";
    static final String C_SMS_ARRIVE = "c_smsArrive";
    static final String C_BATT = "c_batt";
    static final String C_ROUTE = "c_route";
    static final String C_SMS_ON = "c_smsOn";
    static final String C_BOT = "c_botPhone";
    static final String C_TG_TOKEN = "c_tgToken";
    static final String C_TG_USER = "c_tgUser";
    static final String C_TG_OFFSET = "c_tgOffset";
    static final String C_CORR_M = "c_corrM";
    // Ruta Segura Go: geocerca de casa
    static final String C_FENCE_MODE = "c_fenceMode";
    static final String C_FENCE_M = "c_fenceM";
    static final String C_FENCE_OK = "c_fenceOk";
    static final String C_NIGHT_ON = "c_nightOn";
    static final String C_NIGHT_FROM = "c_nightFrom";
    static final String C_NIGHT_TO = "c_nightTo";
    static final String LOG = "log";

    static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("rutasegura", Context.MODE_PRIVATE);
    }

    static String s(Context c, String k, String def) { return sp(c).getString(k, def); }
    static void put(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }
    static boolean b(Context c, String k, boolean def) { return sp(c).getBoolean(k, def); }
    static void putB(Context c, String k, boolean v) { sp(c).edit().putBoolean(k, v).apply(); }
    static int i(Context c, String k, int def) { return sp(c).getInt(k, def); }
    static void putI(Context c, String k, int v) { sp(c).edit().putInt(k, v).apply(); }
    static long l(Context c, String k, long def) { return sp(c).getLong(k, def); }
    static void putL(Context c, String k, long v) { sp(c).edit().putLong(k, v).apply(); }
    static float f(Context c, String k, float def) { return sp(c).getFloat(k, def); }
    static void putF(Context c, String k, float v) { sp(c).edit().putFloat(k, v).apply(); }

    static double d(Context c, String k) {
        return Double.longBitsToDouble(sp(c).getLong(k, Double.doubleToRawLongBits(0d)));
    }

    static void putD(Context c, String k, double v) {
        sp(c).edit().putLong(k, Double.doubleToRawLongBits(v)).apply();
    }

    /** Borra todas las claves que empiezan con el prefijo (se usa para el estado del viaje "t_"). */
    static void clearPrefix(Context c, String prefix) {
        SharedPreferences p = sp(c);
        SharedPreferences.Editor e = p.edit();
        for (Map.Entry<String, ?> en : p.getAll().entrySet()) {
            if (en.getKey().startsWith(prefix)) e.remove(en.getKey());
        }
        e.apply();
    }

    static String name(Context c) {
        String n = s(c, C_NAME, "").trim();
        return n.isEmpty() ? "El usuario" : n;
    }

    // ---- Tutores ----
    static JSONArray tutors(Context c) {
        try { return new JSONArray(s(c, C_TUTORS, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void saveTutors(Context c, JSONArray a) { put(c, C_TUTORS, a.toString()); }

    static boolean configured(Context c) {
        return !s(c, C_NAME, "").trim().isEmpty() && (tutors(c).length() > 0 || Circle.appTutorCount(c) > 0)
                && !s(c, C_PERSONAL, "").isEmpty();
    }

    // ---- Lugares frecuentes ----
    static JSONArray places(Context c) {
        try { return new JSONArray(s(c, C_PLACES, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void addPlace(Context c, String n, double lat, double lng) {
        try {
            JSONArray a = places(c);
            JSONObject o = new JSONObject();
            o.put("n", n); o.put("lat", lat); o.put("lng", lng);
            a.put(o);
            put(c, C_PLACES, a.toString());
        } catch (Exception ignored) {}
    }

    static void removePlace(Context c, int idx) {
        JSONArray a = places(c);
        JSONArray b = new JSONArray();
        for (int k = 0; k < a.length(); k++) if (k != idx) b.put(a.opt(k));
        put(c, C_PLACES, b.toString());
    }

    // ---- Códigos (solo se guarda el hash) ----
    static String hash(String code) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] h = md.digest(("rutasegura|" + code.trim()).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte x : h) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return code.trim();
        }
    }

    // ---- Bitácora ----
    static synchronized void log(Context c, String msg) {
        try {
            JSONArray a;
            try { a = new JSONArray(s(c, LOG, "[]")); } catch (Exception e) { a = new JSONArray(); }
            JSONObject o = new JSONObject();
            o.put("t", System.currentTimeMillis());
            o.put("m", msg);
            a.put(o);
            JSONArray b = new JSONArray();
            int from = Math.max(0, a.length() - 500);
            for (int k = from; k < a.length(); k++) b.put(a.get(k));
            sp(c).edit().putString(LOG, b.toString()).commit();
        } catch (Exception ignored) {}
    }

    static JSONArray logs(Context c) {
        try { return new JSONArray(s(c, LOG, "[]")); } catch (Exception e) { return new JSONArray(); }
    }
}
