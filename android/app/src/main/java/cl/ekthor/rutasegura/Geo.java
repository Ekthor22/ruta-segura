package cl.ekthor.rutasegura;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cálculos de distancia, links de Google Maps / Waze y lectura de links o coordenadas. */
final class Geo {
    private Geo() {}

    static float dist(double lat1, double lng1, double lat2, double lng2) {
        float[] r = new float[1];
        Location.distanceBetween(lat1, lng1, lat2, lng2, r);
        return r[0];
    }

    static String coord(double v) {
        return String.format(Locale.US, "%.6f", v);
    }

    static String maps(double lat, double lng) {
        return "https://maps.google.com/?q=" + coord(lat) + "," + coord(lng);
    }

    static String waze(double lat, double lng) {
        return "https://waze.com/ul?ll=" + coord(lat) + "," + coord(lng) + "&navigate=yes";
    }

    /** Link de Google Maps con la ruta de origen a destino (para que el tutor vea el camino esperado). */
    static String mapsRoute(double oLat, double oLng, double dLat, double dLng, String travelMode) {
        return "https://www.google.com/maps/dir/?api=1&origin=" + coord(oLat) + "," + coord(oLng)
                + "&destination=" + coord(dLat) + "," + coord(dLng) + "&travelmode=" + travelMode;
    }

    static String fmt(float m) {
        if (m < 1000) return Math.round(m) + " m";
        return String.format(Locale.US, "%.1f km", m / 1000f);
    }

    // ---- Lectura de coordenadas desde texto / links ----
    private static final Pattern[] PATS = new Pattern[]{
            Pattern.compile("!3d(-?\\d{1,2}\\.\\d+)!4d(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("[?&](?:q|ll|query|destination|daddr|center|sll)=(?:loc:)?(-?\\d{1,2}\\.\\d+)(?:,|%2C|%2c)\\s*(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("@(-?\\d{1,2}\\.\\d+),(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("geo:(-?\\d{1,2}\\.\\d+),(-?\\d{1,3}\\.\\d+)"),
            Pattern.compile("(-?\\d{1,2}\\.\\d{3,})\\s*[,;]\\s*(-?\\d{1,3}\\.\\d{3,})")
    };

    /** Devuelve {lat,lng} o null. */
    static double[] parse(String s) {
        if (s == null) return null;
        String t = s;
        try { t = URLDecoder.decode(s, "UTF-8"); } catch (Exception ignored) {}
        for (String x : new String[]{t, s}) {
            for (Pattern p : PATS) {
                Matcher m = p.matcher(x);
                if (m.find()) {
                    try {
                        double lat = Double.parseDouble(m.group(1));
                        double lng = Double.parseDouble(m.group(2));
                        if (Math.abs(lat) <= 90 && Math.abs(lng) <= 180 && !(lat == 0 && lng == 0)) {
                            return new double[]{lat, lng};
                        }
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    static String firstUrl(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("https?://\\S+").matcher(s);
        return m.find() ? m.group() : null;
    }

    /** Sigue redirecciones de links cortos (maps.app.goo.gl, goo.gl/maps, waze.com/ul/...). Usar en hilo secundario. */
    static String expand(String url) {
        String cur = url;
        for (int k = 0; k < 7 && cur != null; k++) {
            if (parse(cur) != null) return cur;
            HttpURLConnection con = null;
            try {
                con = (HttpURLConnection) new URL(cur).openConnection();
                con.setInstanceFollowRedirects(false);
                con.setConnectTimeout(8000);
                con.setReadTimeout(8000);
                con.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) RutaSegura");
                int code = con.getResponseCode();
                String loc = con.getHeaderField("Location");
                if (code >= 300 && code < 400 && loc != null) {
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                return cur;
            } catch (Exception e) {
                return cur;
            } finally {
                if (con != null) con.disconnect();
            }
        }
        return cur;
    }

    /** Texto compartido desde Maps: normalmente "Nombre del lugar\nhttps://maps.app.goo.gl/...". */
    static String nameFromShared(String s) {
        if (s == null) return "";
        String u = firstUrl(s);
        String n = u == null ? s : s.replace(u, "");
        n = n.replaceAll("\\s+", " ").trim();
        if (n.length() > 60) n = n.substring(0, 60);
        return n;
    }

    // ---- Ubicación ----
    static boolean hasPerm(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressWarnings("MissingPermission")
    static Location lastKnown(Context c) {
        if (!hasPerm(c)) return null;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location best = null;
        for (String p : lm.getAllProviders()) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Exception ignored) {}
        }
        return best;
    }

    /** Obtiene una ubicación fresca (máx. ~25 s). Devuelve null si no hay permiso ni señal. */
    @SuppressWarnings("MissingPermission")
    static void current(Context c, Consumer<Location> cb) {
        if (!hasPerm(c)) { cb.accept(null); return; }
        final LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        final Handler h = new Handler(Looper.getMainLooper());
        final Location[] best = new Location[]{null};
        final boolean[] done = new boolean[]{false};
        final LocationListener[] holder = new LocationListener[1];
        final Runnable finish = () -> {
            if (done[0]) return;
            done[0] = true;
            try { lm.removeUpdates(holder[0]); } catch (Exception ignored) {}
            Location r = best[0] != null ? best[0] : lastKnown(c);
            cb.accept(r);
        };
        holder[0] = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (best[0] == null || l.getAccuracy() < best[0].getAccuracy()) best[0] = l;
                if (l.hasAccuracy() && l.getAccuracy() <= 35) h.post(finish);
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        boolean any = false;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (lm.getAllProviders().contains(p) && lm.isProviderEnabled(p)) {
                    lm.requestLocationUpdates(p, 1000, 0, holder[0], Looper.getMainLooper());
                    any = true;
                }
            } catch (Exception ignored) {}
        }
        if (!any) { finish.run(); return; }
        h.postDelayed(finish, 25000);
    }
}
