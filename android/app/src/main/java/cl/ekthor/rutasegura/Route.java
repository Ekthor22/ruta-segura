package cl.ekthor.rutasegura;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Ruta por calles con OSRM (OpenStreetMap, gratis y sin clave).
 * Se traza al iniciar (y al reconfirmar tras un desvío) y se vigila un corredor alrededor de ella.
 * Si no hay internet, la app sigue con la detección por distancia al destino.
 */
final class Route {
    private Route() {}

    static final String KEY = "t_route", DIST = "t_routeDist", DUR = "t_routeDur", TRIED = "t_routeTry",
            PROFILE = "t_profile", OFF = "t_offCount", OFF_D = "t_offDist", FAIL_LOGGED = "t_routeFail";

    static final String CAR = "car", FOOT = "foot", BIKE = "bike", BUS = "bus";

    private static volatile boolean busy;
    private static String cacheKey;
    private static double[] cLat, cLng;

    static boolean enabled(Context c) { return Store.b(c, Store.C_ROUTE, true); }
    static boolean has(Context c) { return !Store.s(c, KEY, "").isEmpty(); }
    static String profile(Context c) { return Store.s(c, PROFILE, CAR); }

    /** Ancho del corredor (m). En micro/bus se duplica porque el recorrido puede diferir de la ruta en auto. */
    static int corridor(Context c) {
        int base = Store.i(c, Store.C_CORR_M, 150);
        return BUS.equals(profile(c)) ? base * 2 : base;
    }

    static String travelMode(String profile) {
        if (FOOT.equals(profile)) return "walking";
        if (BIKE.equals(profile)) return "bicycling";
        if (BUS.equals(profile)) return "transit";
        return "driving";
    }

    static String label(String profile) {
        if (FOOT.equals(profile)) return "a pie";
        if (BIKE.equals(profile)) return "en bicicleta";
        if (BUS.equals(profile)) return "en micro/bus";
        return "en auto";
    }

    private static String url(String host, double fLat, double fLng, double tLat, double tLng) {
        return host + Geo.coord(fLng) + "," + Geo.coord(fLat) + ";" + Geo.coord(tLng) + "," + Geo.coord(tLat)
                + "?overview=full&geometries=polyline&alternatives=false&steps=false";
    }

    private static String get(String u) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(u).openConnection();
        try {
            con.setConnectTimeout(10000);
            con.setReadTimeout(15000);
            con.setRequestProperty("User-Agent", "RutaSegura/1.0 (app personal de seguridad, Android)");
            if (con.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            con.disconnect();
        }
    }

    /** Pide la ruta (bloqueante, usar en hilo secundario). Devuelve routes[0] o null. */
    static JSONObject fetch(String profile, double fLat, double fLng, double tLat, double tLng) {
        String host = FOOT.equals(profile) ? "routed-foot" : BIKE.equals(profile) ? "routed-bike" : "routed-car";
        String[] urls = {
                url("https://routing.openstreetmap.de/" + host + "/route/v1/driving/", fLat, fLng, tLat, tLng),
                url("https://router.project-osrm.org/route/v1/driving/", fLat, fLng, tLat, tLng)   // respaldo (solo auto)
        };
        for (String u : urls) {
            try {
                String body = get(u);
                if (body == null) continue;
                JSONObject o = new JSONObject(body);
                if (!"Ok".equals(o.optString("code"))) continue;
                JSONArray rs = o.optJSONArray("routes");
                if (rs != null && rs.length() > 0 && !rs.getJSONObject(0).optString("geometry").isEmpty()) {
                    return rs.getJSONObject(0);
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    /** Borra la ruta para que se vuelva a trazar desde la posición actual. */
    static void reset(Context c) {
        Store.sp(c).edit().remove(KEY).remove(DIST).remove(DUR).putLong(TRIED, 0).putInt(OFF, 0)
                .putFloat(OFF_D, -1f).putBoolean(FAIL_LOGGED, false).commit();
    }

    /** Traza la ruta en segundo plano si falta (reintenta cada 2 min sin internet). */
    static void recalcAsync(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!enabled(c) || has(c) || busy) return;
        if (!Trip.active(c) || !Trip.RUTA.equals(Trip.mode(c)) || !Trip.hasDest(c) || !Trip.hasFix(c)) return;
        final long now = System.currentTimeMillis();
        if (now - Store.l(c, TRIED, 0) < 120000) return;
        busy = true;
        Store.putL(c, TRIED, now);
        final double fLat = Store.d(c, Trip.LAT), fLng = Store.d(c, Trip.LNG);
        final double tLat = Store.d(c, Trip.DLAT), tLng = Store.d(c, Trip.DLNG);
        final String profile = profile(c);
        new Thread(() -> {
            try {
                JSONObject r = fetch(profile, fLat, fLng, tLat, tLng);
                boolean sameDest = Trip.active(c) && Store.d(c, Trip.DLAT) == tLat && Store.d(c, Trip.DLNG) == tLng;
                if (r != null && sameDest) {
                    float dist = (float) r.optDouble("distance", 0);
                    float dur = (float) r.optDouble("duration", 0);
                    long t = System.currentTimeMillis();
                    android.content.SharedPreferences.Editor e = Store.sp(c).edit()
                            .putString(KEY, r.getString("geometry"))
                            .putFloat(DIST, dist).putFloat(DUR, dur).putInt(OFF, 0).putBoolean(FAIL_LOGGED, false);
                    String etaTxt = "";
                    if (Store.b(c, Trip.ETA_AUTO, false) && dur > 0) {
                        // Hora estimada automática: duración de la ruta x1,3 + 10 min de holgura
                        long eta = t + (long) (dur * 1.3f * 1000f) + 10 * 60000L;
                        e.putLong(Trip.ETA, eta).putBoolean(Trip.ETA_WARNED, false);
                        etaTxt = ", llegada estimada " + Ui.hhmm(eta);
                    }
                    e.commit();
                    Store.log(c, "Ruta por calles trazada " + label(profile) + ": " + Geo.fmt(dist) + ", ~"
                            + Math.round(dur / 60f) + " min" + etaTxt + ". Corredor ±" + corridor(c) + " m.");
                    Notif.updateOngoing(c);
                } else if (r == null && !Store.b(c, FAIL_LOGGED, false)) {
                    Store.putB(c, FAIL_LOGGED, true);
                    Store.log(c, "No se pudo trazar la ruta por calles (sin internet). Se reintenta cada 2 min; " +
                            "mientras tanto se vigila la distancia al destino.");
                }
            } catch (Exception e) {
                Store.log(c, "Error trazando ruta: " + e.getMessage());
            } finally {
                busy = false;
            }
        }).start();
    }

    // ---- Geometría ----
    private static synchronized boolean load(String enc) {
        if (enc.equals(cacheKey) && cLat != null) return true;
        try {
            int len = enc.length(), idx = 0, lat = 0, lng = 0, n = 0;
            double[] la = new double[len / 2 + 2], lo = new double[len / 2 + 2];
            while (idx < len) {
                int b, shift = 0, result = 0;
                do { b = enc.charAt(idx++) - 63; result |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20 && idx < len);
                lat += ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
                shift = 0; result = 0;
                do { b = enc.charAt(idx++) - 63; result |= (b & 0x1f) << shift; shift += 5; } while (b >= 0x20 && idx < len);
                lng += ((result & 1) != 0 ? ~(result >> 1) : (result >> 1));
                la[n] = lat / 1e5; lo[n] = lng / 1e5; n++;
            }
            cLat = java.util.Arrays.copyOf(la, n);
            cLng = java.util.Arrays.copyOf(lo, n);
            cacheKey = enc;
            return n > 0;
        } catch (Exception e) {
            cacheKey = null; cLat = null; cLng = null;
            return false;
        }
    }

    /** Distancia (m) desde el punto a la ruta trazada; -1 si no hay ruta. */
    static synchronized float distTo(Context c, double lat, double lng) {
        String enc = Store.s(c, KEY, "");
        if (enc.isEmpty() || !load(enc)) return -1;
        double kx = Math.cos(Math.toRadians(lat)) * 111320.0, ky = 110540.0;
        double best = Double.MAX_VALUE;
        if (cLat.length == 1) return Geo.dist(lat, lng, cLat[0], cLng[0]);
        for (int i = 0; i < cLat.length - 1; i++) {
            double ax = (cLng[i] - lng) * kx, ay = (cLat[i] - lat) * ky;
            double bx = (cLng[i + 1] - lng) * kx, by = (cLat[i + 1] - lat) * ky;
            double dx = bx - ax, dy = by - ay;
            double l2 = dx * dx + dy * dy;
            double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
            double px = ax + t * dx, py = ay + t * dy;
            double d = px * px + py * py;
            if (d < best) best = d;
        }
        return (float) Math.sqrt(best);
    }
}
