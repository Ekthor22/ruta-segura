package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/** Vista del tutor: estado de una persona que acompaña, su ubicación y sus avisos. */
public class PersonActivity extends Activity {

    private String user;
    private JSONArray history = new JSONArray();
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { refresh(); h.postDelayed(this, 10000); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        user = getIntent().getStringExtra("user");
        render();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        user = i.getStringExtra("user");
        render();
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void refresh() {
        Context0.run(this, () -> {
            Circle.sync(this);
            try {
                JSONObject r = Server.post(this, "/api/inbox", new JSONObject().put("since", 0));
                JSONArray all = r == null ? null : r.optJSONArray("items");
                JSONArray mine = new JSONArray();
                if (all != null) for (int k = 0; k < all.length(); k++) {
                    JSONObject it = all.optJSONObject(k);
                    if (it != null && it.optString("user_device").equals(user)) mine.put(it);
                }
                history = mine;
            } catch (Exception ignored) {}
        }, this::render);
    }

    private void render() {
        JSONObject p = Circle.person(this, user);
        String name = p == null ? "Persona" : p.optString("name");
        LinearLayout root = Ui.page(this, name, "Persona que acompañas", true);
        if (p == null) {
            root.addView(Ui.hint(this, "Ya no acompañas a esta persona o aún no carga. Revisa tu conexión."));
            return;
        }
        JSONObject trip = p.optJSONObject("trip");
        int color = Circle.stateColor(trip);

        LinearLayout hero = Ui.cardBox(this);
        LinearLayout top = Ui.row(this);
        View dot = new View(this);
        dot.setBackground(Ui.dot(color));
        top.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16)));
        if (trip != null) Ui.pulse(dot, 1.45f, 700);
        TextView st = Ui.text(this, Circle.stateLabel(trip), 18, true);
        st.setTextColor(color == Ui.RED ? 0xFFB91C1C : color == Ui.ORANGE ? 0xFFB45309 : color == Ui.GREEN ? 0xFF15803D : Ui.MUTED);
        st.setPadding(Ui.dp(this, 12), 0, 0, 0);
        top.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
        hero.addView(top);

        if (trip == null) {
            hero.addView(Ui.hint(this, "Cuando " + name + " inicie una salida, verás aquí su recorrido y te avisaremos si algo pasa."));
        } else {
            String s = trip.optString("state");
            if ("SILENT".equals(s)) {
                TextView w = Ui.text(this, "Ingresó su código de COACCIÓN: puede estar con alguien que lo/la obliga. "
                        + "NO le escribas ni llames. Llama a Carabineros (133) y entrega su ubicación.", 15, true);
                Ui.card(w, Ui.BG_RED);
                w.setTextColor(0xFF991B1B);
                hero.addView(w);
            }
            if (!trip.optString("dest").isEmpty()) {
                TextView d = Ui.text(this, "Hacia " + trip.optString("dest"), 22, true);
                d.setTextColor(Ui.NAVY);
                d.setPadding(0, Ui.dp(this, 10), 0, 0);
                hero.addView(d);
            }
            String info = "Salió " + Ui.hhmm(trip.optLong("started"));
            if (trip.optLong("last") > 0) info += " · último reporte " + Ui.hhmm(trip.optLong("last"));
            if (!trip.isNull("bat")) info += " · 🔋 " + trip.optInt("bat") + " %";
            hero.addView(Ui.hint(this, info));
            if (!trip.optString("reason").isEmpty() && !"NORMAL".equals(s)) hero.addView(Ui.hint(this, "Motivo: " + trip.optString("reason")));

            String view = trip.optString("view");
            if ("SILENT".equals(s)) {
                // Código de coacción: el audio se escucha casi en vivo en el mapa
                hero.addView(Ui.btn(this, "🎧   Escuchar audio en vivo", 0xFFC62828, v -> open(view)));
            }
            hero.addView(Ui.btn(this, "🗺   Ver mapa en vivo", Ui.BLUE, v -> open(view)));
            if (!trip.isNull("lat") && !trip.isNull("lng")) {
                double lat = trip.optDouble("lat"), lng = trip.optDouble("lng");
                LinearLayout two = Ui.row(this);
                View gm = Ui.btn(this, "📍 Google Maps", Ui.GREY, v -> open(String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lng)));
                View wz = Ui.btn(this, "🚗 Waze", Ui.GREY, v -> open(String.format(Locale.US, "https://waze.com/ul?ll=%.6f,%.6f&navigate=yes", lat, lng)));
                LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1f);
                a.rightMargin = Ui.dp(this, 5);
                LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(0, -2, 1f);
                bb.leftMargin = Ui.dp(this, 5);
                two.addView(gm, a);
                two.addView(wz, bb);
                hero.addView(two);
            }
            if (color == Ui.RED) {
                hero.addView(Ui.btn(this, "🚓   Llamar a Carabineros (133)", Ui.RED,
                        v -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:133")))));
            }
        }
        root.addView(hero);

        root.addView(Ui.title(this, "Últimos avisos"));
        if (history.length() == 0) root.addView(Ui.hint(this, "Sin avisos en los últimos 7 días."));
        for (int k = 0; k < Math.min(15, history.length()); k++) {
            JSONObject it = history.optJSONObject(k);
            if (it == null) continue;
            String lv = it.optString("level");
            LinearLayout c = Ui.col(this);
            Ui.card(c, "alert".equals(lv) ? Ui.BG_RED : "warn".equals(lv) ? Ui.BG_ORANGE : "ok".equals(lv) ? Ui.BG_GREEN : 0xFFFFFFFF);
            TextView when = Ui.text(this, Ui.full(it.optLong("created")), 12, true);
            when.setTextColor(Ui.MUTED);
            c.addView(when);
            c.addView(Ui.text(this, it.optString("text").replaceFirst("^RutaSegura:\\s*", ""), 14, false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.dp(this, 8);
            root.addView(c, lp);
        }

        TextView leave = Ui.pill(this, "Dejar de acompañar a " + name, Ui.BG_GREY, Ui.MUTED);
        leave.setGravity(Gravity.CENTER);
        leave.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("¿Dejar de acompañar?")
                .setMessage("Ya no recibirás los avisos de " + name + ".")
                .setPositiveButton("Dejar", (d, w) -> Circle.remove(this, user, r -> finish()))
                .setNegativeButton("Cancelar", null).show());
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-2, -2);
        ll.topMargin = Ui.dp(this, 22);
        ll.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(leave, ll);
    }

    private void open(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { Ui.toast(this, "No se pudo abrir."); }
    }

    /** Ejecuta en segundo plano y vuelve al hilo principal. */
    static final class Context0 {
        static void run(Activity a, Runnable bg, Runnable then) {
            Server.bg(() -> {
                bg.run();
                a.runOnUiThread(() -> { if (!a.isFinishing()) then.run(); });
            });
        }
    }
}
