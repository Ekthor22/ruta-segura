package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.location.Address;
import android.location.Geocoder;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Formas de elegir un destino. Todas terminan llamando a cb.onPick(nombre, lat, lng). */
final class DestPicker {
    interface Callback { void onPick(String name, double lat, double lng); }

    private final Activity a;
    private final Callback cb;

    DestPicker(Activity a, Callback cb) { this.a = a; this.cb = cb; }

    /** Ubicación actual del teléfono. */
    void current(String name) {
        if (!Geo.hasPerm(a)) { Ui.toast(a, "Primero concede el permiso de ubicación."); Perms.next(a); return; }
        Ui.toast(a, "Obteniendo tu ubicación…");
        Geo.current(a, loc -> {
            if (loc == null) { Ui.toast(a, "No se pudo obtener la ubicación. Revisa que el GPS esté encendido."); return; }
            cb.onPick(name, loc.getLatitude(), loc.getLongitude());
        });
    }

    /** Buscar una dirección o lugar (requiere internet). */
    void search() {
        EditText e = Ui.edit(a, "Ej: Av. San Miguel 1234, Talca", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS);
        new AlertDialog.Builder(a)
                .setTitle("Buscar dirección o lugar")
                .setView(pad(e))
                .setPositiveButton("Buscar", (d, w) -> geocode(e.getText().toString().trim(), null))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void geocode(String q, String forcedName) {
        if (q.isEmpty()) return;
        if (!Geocoder.isPresent()) { Ui.toast(a, "Este teléfono no permite buscar direcciones. Usa un link de Google Maps."); return; }
        Ui.toast(a, "Buscando…");
        new Thread(() -> {
            List<Address> res = null;
            try {
                Geocoder g = new Geocoder(a, new Locale("es", "CL"));
                res = g.getFromLocationName(q, 6);
            } catch (Exception ignored) {}
            final List<Address> r = res;
            a.runOnUiThread(() -> {
                if (r == null || r.isEmpty()) { Ui.toast(a, "No se encontró. Prueba con comuna o ciudad, o pega un link de Maps."); return; }
                String[] labels = new String[r.size()];
                for (int k = 0; k < r.size(); k++) labels[k] = label(r.get(k));
                new AlertDialog.Builder(a).setTitle("Elige el lugar")
                        .setItems(labels, (d, w) -> {
                            Address ad = r.get(w);
                            String n = forcedName != null && !forcedName.isEmpty() ? forcedName : shortLabel(ad, q);
                            cb.onPick(n, ad.getLatitude(), ad.getLongitude());
                        })
                        .setNegativeButton("Cancelar", null).show();
            });
        }).start();
    }

    private static String label(Address ad) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k <= ad.getMaxAddressLineIndex(); k++) {
            if (k > 0) sb.append(", ");
            sb.append(ad.getAddressLine(k));
        }
        return sb.length() > 0 ? sb.toString() : (Geo.coord(ad.getLatitude()) + ", " + Geo.coord(ad.getLongitude()));
    }

    private static String shortLabel(Address ad, String q) {
        String f = ad.getFeatureName();
        String t = ad.getThoroughfare();
        String l = ad.getLocality();
        StringBuilder sb = new StringBuilder();
        if (t != null) { sb.append(t); if (ad.getSubThoroughfare() != null) sb.append(" ").append(ad.getSubThoroughfare()); }
        else if (f != null) sb.append(f);
        if (l != null) sb.append(sb.length() > 0 ? ", " : "").append(l);
        String s = sb.toString().trim();
        return s.isEmpty() ? q : s;
    }

    /** Pegar link de Google Maps / Waze o coordenadas. */
    void paste() {
        EditText e = Ui.edit(a, "Link de Google Maps o Waze, o \"-35.4264, -71.6554\"", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cd = cm != null ? cm.getPrimaryClip() : null;
            if (cd != null && cd.getItemCount() > 0) {
                CharSequence t = cd.getItemAt(0).coerceToText(a);
                if (t != null && (t.toString().contains("http") || Geo.parse(t.toString()) != null)) e.setText(t);
            }
        } catch (Exception ignored) {}
        new AlertDialog.Builder(a)
                .setTitle("Pegar link o coordenadas")
                .setMessage("En Google Maps o Waze toca \"Compartir\" → \"Copiar\" y pégalo aquí. " +
                        "También puedes compartir el lugar directo a RutaSegura.")
                .setView(pad(e))
                .setPositiveButton("Usar", (d, w) -> fromText(e.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    /** Lee coordenadas desde un texto compartido (sigue links cortos si hace falta). */
    void fromText(String text) {
        if (text == null || text.trim().isEmpty()) return;
        final String name = Geo.nameFromShared(text);
        double[] p = Geo.parse(text);
        if (p != null) { askName(name, p[0], p[1]); return; }
        final String url = Geo.firstUrl(text);
        if (url == null) { geocode(text.trim(), null); return; }
        Ui.toast(a, "Leyendo el link…");
        new Thread(() -> {
            String full = Geo.expand(url);
            double[] q = Geo.parse(full);
            a.runOnUiThread(() -> {
                if (q != null) askName(name, q[0], q[1]);
                else if (!name.isEmpty()) geocode(name, name);
                else Ui.toast(a, "No pude leer la ubicación del link. Prueba buscando la dirección.");
            });
        }).start();
    }

    private void askName(String suggested, double lat, double lng) {
        EditText e = Ui.edit(a, "Nombre del lugar (ej: Casa de Pedro)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(suggested.isEmpty() ? "" : suggested);
        new AlertDialog.Builder(a)
                .setTitle("¿Cómo se llama este lugar?")
                .setMessage(Geo.coord(lat) + ", " + Geo.coord(lng))
                .setView(pad(e))
                .setPositiveButton("OK", (d, w) -> {
                    String n = e.getText().toString().trim();
                    cb.onPick(n.isEmpty() ? "Destino" : n, lat, lng);
                })
                .show();
    }

    /** Casa + lugares frecuentes. */
    void saved() {
        final List<String> labels = new ArrayList<>();
        final List<double[]> coords = new ArrayList<>();
        if (Store.b(a, Store.C_HOME_HAS, false)) {
            labels.add("🏠 " + Store.s(a, Store.C_HOME_NAME, "Casa"));
            coords.add(new double[]{Store.d(a, Store.C_HOME_LAT), Store.d(a, Store.C_HOME_LNG)});
        }
        JSONArray pl = Store.places(a);
        for (int k = 0; k < pl.length(); k++) {
            JSONObject o = pl.optJSONObject(k);
            if (o == null) continue;
            labels.add("📍 " + o.optString("n"));
            coords.add(new double[]{o.optDouble("lat"), o.optDouble("lng")});
        }
        if (labels.isEmpty()) { Ui.toast(a, "Aún no tienes lugares guardados."); return; }
        new AlertDialog.Builder(a).setTitle("Lugares guardados")
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    String n = labels.get(w).substring(2).trim();
                    cb.onPick(n, coords.get(w)[0], coords.get(w)[1]);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    static void showOnMap(Activity a, String name, double lat, double lng) {
        try {
            Uri u = Uri.parse("geo:" + Geo.coord(lat) + "," + Geo.coord(lng) + "?q=" + Geo.coord(lat) + "," + Geo.coord(lng)
                    + "(" + Uri.encode(name) + ")");
            a.startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception e) {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(Geo.maps(lat, lng))));
        }
    }

    static android.view.View pad(EditText e) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(e.getContext());
        int p = Ui.dp(e.getContext(), 20);
        f.setPadding(p, Ui.dp(e.getContext(), 8), p, 0);
        f.addView(e);
        return f;
    }
}
