package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Mi círculo: quién me acompaña con la app y a quién acompaño yo. */
public class CircleActivity extends Activity {

    private LinearLayout root;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { Circle.syncAsync(CircleActivity.this, r -> render()); h.postDelayed(this, 15000); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        render();
        if (getIntent().getBooleanExtra("join", false)) joinDialog(this, this::render);
        if (getIntent().getBooleanExtra("invite", false)) invite();
    }

    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void render() {
        root = Ui.page(this, "Mi círculo", "Acompaña y déjate acompañar", true);
        if (!Server.enabled()) {
            root.addView(Ui.hint(this, "Esta versión no tiene servidor: el círculo no está disponible."));
            return;
        }

        // Explicación
        LinearLayout how = Ui.col(this);
        Ui.card(how, Ui.BG_BLUE);
        how.addView(Ui.text(this, "👥  Así funciona", 15, true));
        how.addView(Ui.hint(this, "Tus tutores instalan RutaSegura y reciben tus avisos como notificación: desvíos, alertas, SOS y tu mapa en vivo. "
                + "Tú también puedes acompañar a otros. No necesitan Telegram ni WhatsApp."));
        root.addView(how);

        LinearLayout two = Ui.row(this);
        View inv = Ui.btn(this, "🔗  Invitar tutor", Ui.BLUE, v -> invite());
        View join = Ui.btn(this, "🤝  Acompañar", Ui.GREEN, v -> joinDialog(this, this::render));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1f);
        a.rightMargin = Ui.dp(this, 5);
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(0, -2, 1f);
        bb.leftMargin = Ui.dp(this, 5);
        two.addView(inv, a);
        two.addView(join, bb);
        root.addView(two);

        // A quién acompaño
        root.addView(Ui.title(this, "A quién acompaño"));
        JSONArray w = Circle.watching(this);
        if (w.length() == 0) root.addView(Ui.hint(this, "Aún no acompañas a nadie. Pide a esa persona su código de invitación y toca \"Acompañar\"."));
        for (int k = 0; k < w.length(); k++) {
            JSONObject o = w.optJSONObject(k);
            if (o != null) root.addView(personRow(this, o));
        }

        // Quién me acompaña
        root.addView(Ui.title(this, "Quién me acompaña con la app"));
        JSONArray t = Circle.appTutors(this);
        if (t.length() == 0) root.addView(Ui.hint(this, "Nadie todavía. Toca \"Invitar tutor\" y envíale el código."));
        for (int k = 0; k < t.length(); k++) {
            JSONObject o = t.optJSONObject(k);
            if (o == null) continue;
            LinearLayout r = Ui.row(this);
            Ui.card(r, 0xFFFFFFFF);
            TextView n = Ui.text(this, "🛡️  " + o.optString("name", "Tutor"), 16, true);
            r.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView x = Ui.pill(this, "Quitar", Ui.BG_GREY, Ui.MUTED);
            String id = o.optString("id");
            String name = o.optString("name");
            x.setOnClickListener(v -> confirmRemove(id, name + " dejará de recibir tus avisos."));
            r.addView(x);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = Ui.dp(this, 8);
            root.addView(r, lp);
        }
        if (!Push.configured()) {
            TextView note = Ui.hint(this, "ℹ Avisos instantáneos aún no activados en esta versión: la app de tu tutor revisa cada 15 minutos y al abrirla. Mantén Telegram o SMS como respaldo.");
            note.setPadding(0, Ui.dp(this, 14), 0, 0);
            root.addView(note);
        }
        Ui.animChildren(root);
    }

    /** Tarjeta de una persona acompañada (también se usa en la pantalla principal). */
    static View personRow(Activity a, JSONObject o) {
        JSONObject trip = o.optJSONObject("trip");
        int color = Circle.stateColor(trip);
        LinearLayout r = Ui.row(a);
        Ui.card(r, color == Ui.RED ? Ui.BG_RED : color == Ui.ORANGE ? Ui.BG_ORANGE : 0xFFFFFFFF);
        View dot = new View(a);
        dot.setBackground(Ui.dot(color));
        r.addView(dot, new LinearLayout.LayoutParams(Ui.dp(a, 14), Ui.dp(a, 14)));
        if (trip != null) Ui.pulse(dot, 1.45f, 700);
        LinearLayout col = Ui.col(a);
        col.setPadding(Ui.dp(a, 12), 0, 0, 0);
        TextView n = Ui.text(a, o.optString("name"), 16, true);
        n.setTextColor(Ui.NAVY);
        col.addView(n);
        String sub = Circle.stateLabel(trip);
        if (trip != null && !trip.optString("dest").isEmpty()) sub += " · hacia " + trip.optString("dest");
        if (trip != null && trip.optLong("last") > 0) sub += " · " + Ui.hhmm(trip.optLong("last"));
        TextView s = Ui.text(a, sub, 13, false);
        s.setTextColor(color == Ui.RED ? 0xFFB91C1C : color == Ui.ORANGE ? 0xFFB45309 : Ui.MUTED);
        col.addView(s);
        r.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView go = Ui.text(a, "›", 26, true);
        go.setTextColor(Ui.MUTED);
        r.addView(go);
        String id = o.optString("id");
        r.setOnClickListener(v -> a.startActivity(new Intent(a, PersonActivity.class).putExtra("user", id)));
        Ui.pressable(r);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(a, 8);
        r.setLayoutParams(lp);
        return r;
    }

    private void confirmRemove(String other, String msg) {
        new AlertDialog.Builder(this).setTitle("¿Quitar del círculo?").setMessage(msg)
                .setPositiveButton("Quitar", (d, w) -> Circle.remove(this, other, r -> { Ui.toast(this, "Listo."); render(); }))
                .setNegativeButton("Cancelar", null).show();
    }

    private void invite() {
        Ui.toast(this, "Generando código…");
        Circle.invite(this, r -> {
            if (r == null || !r.optBoolean("ok")) { Ui.toast(this, "Sin conexión con el servidor. Intenta de nuevo."); return; }
            String code = r.optString("code");
            LinearLayout box = Ui.col(this);
            box.setPadding(Ui.dp(this, 22), Ui.dp(this, 10), Ui.dp(this, 22), 0);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView big = Ui.text(this, code.substring(0, 3) + " " + code.substring(3), 40, true);
            big.setTextColor(Ui.BLUE);
            big.setLetterSpacing(0.12f);
            big.setGravity(Gravity.CENTER);
            box.addView(big);
            TextView hint = Ui.hint(this, "Tu tutor instala RutaSegura, toca \"Acompañar a alguien\" e ingresa este código. Vale " + r.optInt("minutes", 30) + " minutos.");
            hint.setGravity(Gravity.CENTER);
            box.addView(hint);
            String share = "Hola, quiero que seas mi tutor/a en RutaSegura: te avisará si me desvío de mi ruta o necesito ayuda.\n\n"
                    + "1) Instala RutaSegura\n2) Toca \"Acompañar a alguien\"\n3) Ingresa este código: " + code
                    + "\n\n(El código vence en " + r.optInt("minutes", 30) + " minutos)";
            new AlertDialog.Builder(this).setTitle("Tu código de invitación").setView(box)
                    .setPositiveButton("Compartir", (d, w) -> {
                        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, share);
                        startActivity(Intent.createChooser(i, "Enviar invitación"));
                    })
                    .setNegativeButton("Cerrar", null).show();
        });
    }

    /** Pide nombre (si falta) y código, y se une como tutor. */
    static void joinDialog(Activity a, Runnable after) {
        LinearLayout box = Ui.col(a);
        box.setPadding(Ui.dp(a, 22), Ui.dp(a, 6), Ui.dp(a, 22), 0);
        EditText name = null;
        if (Store.name(a).trim().isEmpty()) {
            name = Ui.edit(a, "Tu nombre (lo verá la otra persona)", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            box.addView(name);
        }
        EditText code = Ui.pin(a, "Código de 6 dígitos");
        box.addView(code);
        final EditText fName = name;
        new AlertDialog.Builder(a).setTitle("🤝 Acompañar a alguien")
                .setMessage("Ingresa el código que te envió la persona que quieres acompañar.")
                .setView(box)
                .setPositiveButton("Unirme", (d, w) -> {
                    if (fName != null) {
                        String n = fName.getText().toString().trim();
                        if (n.isEmpty()) { Ui.toast(a, "Escribe tu nombre."); return; }
                        Store.put(a, Store.C_NAME, n);
                    }
                    String cd = code.getText().toString().replaceAll("\\D", "");
                    if (cd.length() != 6) { Ui.toast(a, "El código tiene 6 dígitos."); return; }
                    Ui.toast(a, "Conectando…");
                    Circle.join(a, cd, r -> {
                        if (r == null) { Ui.toast(a, "Sin conexión con el servidor."); return; }
                        if (!r.optBoolean("ok")) { Ui.toast(a, r.optString("error", "No se pudo unir.")); return; }
                        Push.registerAsync(a);
                        new AlertDialog.Builder(a).setTitle("✔ Listo")
                                .setMessage("Ahora acompañas a " + r.optString("name", "tu contacto")
                                        + ". Te avisaremos con una notificación si se desvía, no llega o pide ayuda.")
                                .setPositiveButton("Entendido", null).show();
                        if (after != null) after.run();
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }
}
