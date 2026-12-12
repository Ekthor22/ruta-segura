package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Pantalla principal: estado de la salida, iniciar, SOS y herramientas. */
public class MainActivity extends Activity {

    private LinearLayout root;
    private String lastKey = "";
    // Partes del estado que se actualizan cada 2 s sin redibujar la pantalla
    private TextView heroTimer, heroProgressLabel;
    private ProgressBar heroProgress;
    private LinearLayout heroPills;

    private final Handler h = new Handler(Looper.getMainLooper());
    private int ticks = 0;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            refreshOnly();
            if (ticks++ % 8 == 0) Circle.syncAsync(MainActivity.this, null);   // cada ~16 s
            h.postDelayed(this, 2000);
        }
    };

    private String key() {
        return Trip.visibleActive(this) + "|" + Trip.visibleState(this) + "|" + Perms.missing(this) + "|"
                + Store.name(this) + "|" + Billing.active(this) + Billing.freeLeft(this) + "|" + Trip.mode(this)
                + "|" + Trip.dest(this) + "|" + Store.s(this, Server.T_VIEW, "") + "|" + Store.configured(this)
                + "|" + Store.s(this, Circle.K_JSON, "").hashCode();
    }

    private void refreshOnly() {
        if (!key().equals(lastKey) || root == null) { render(); return; }
        updateHero();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Notif.channels(this);
        handleAction(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleAction(i);
    }

    private void handleAction(Intent i) {
        if (i != null && "home".equals(i.getStringExtra("action")) && Trip.visibleActive(this)) {
            startActivity(new Intent(this, VerifyActivity.class).putExtra("mode", VerifyActivity.M_HOME));
        }
        // Ruta Segura Go: "¿Deseas activar?" tras salir de casa → elegir destino
        if (i != null && "go".equals(i.getStringExtra("action")) && !Trip.active(this)) {
            i.removeExtra("action");
            Notif.nm(this).cancel(HomeFence.ID_ASK);
            startTrip(false);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        lastKey = "";
        ticks = 0;
        Push.registerAsync(this);
        h.removeCallbacks(refresh);
        h.post(refresh);
        Billing.refresh(this, (ok, m) -> runOnUiThread(() -> { lastKey = ""; }));
        Server.refreshAsync(this);
        HomeFence.sync(this);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(refresh);
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        lastKey = "";
    }

    /** Inicia una salida solo con suscripción o salidas gratis (la de GitHub no la exige). */
    private void startTrip(boolean quickHome) {
        if (!Store.configured(this)) { startActivity(new Intent(this, SetupActivity.class)); return; }
        if (!Billing.canStartTrip(this)) { startActivity(new Intent(this, PaywallActivity.class)); return; }
        Intent i = new Intent(this, TripActivity.class);
        if (quickHome) i.putExtra("quickHome", true);
        startActivity(i);
    }

    // ================== Pantalla ==================
    private void render() {
        lastKey = key();
        String first = Store.name(this).trim().split(" ")[0];
        root = Ui.page(this, "RutaSegura", first.isEmpty() ? "Bienvenido 👋" : "Hola, " + first + " 👋", false);
        heroTimer = null; heroProgress = null; heroProgressLabel = null; heroPills = null;

        boolean active = Trip.visibleActive(this);
        LinearLayout hero = Ui.cardBox(this);
        if (active) buildActive(hero);
        else if (!Store.configured(this)) buildWelcome(hero);
        else buildIdle(hero);
        root.addView(hero);

        // Personas que acompaño
        JSONArray watching = Circle.watching(this);
        if (watching.length() > 0) {
            root.addView(Ui.title(this, "Acompaño a"));
            for (int k = 0; k < watching.length(); k++) {
                JSONObject o = watching.optJSONObject(k);
                if (o != null) root.addView(CircleActivity.personRow(this, o));
            }
        }

        // Salidas gratis / suscripción
        if (Billing.required() && !Billing.active(this)) {
            int left = Billing.freeLeft(this);
            LinearLayout b = Ui.row(this);
            Ui.card(b, left > 0 ? Ui.BG_GREEN : Ui.BG_ORANGE);
            TextView ic = Ui.text(this, left > 0 ? "🎁" : "⭐", 24, false);
            b.addView(ic);
            TextView tx = Ui.text(this, Billing.freeStatus(this), 14, true);
            tx.setPadding(Ui.dp(this, 12), 0, 0, 0);
            b.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
            b.setOnClickListener(v -> startActivity(new Intent(this, PaywallActivity.class)));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
            bl.topMargin = Ui.dp(this, 12);
            root.addView(b, bl);
        }

        // Permisos faltantes
        String miss = Perms.missing(this);
        if (!miss.isEmpty()) {
            LinearLayout w = Ui.col(this);
            Ui.card(w, Ui.BG_ORANGE);
            w.addView(Ui.text(this, "⚠  Faltan permisos para protegerte bien", 15, true));
            w.addView(Ui.text(this, miss, 14, false));
            w.addView(Ui.btn(this, "Conceder permisos", Ui.ORANGE, v -> Perms.next(this)));
            LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, -2);
            wl.topMargin = Ui.dp(this, 12);
            root.addView(w, wl);
        }

        // SOS
        root.addView(Ui.title(this, "Emergencia"));
        LinearLayout sosBox = Ui.cardBox(this);
        sosBox.setGravity(Gravity.CENTER_HORIZONTAL);
        SosButton sos = new SosButton(this);
        sos.setListener(new SosButton.Listener() {
            @Override public void onFire() {
                Trip.sos(MainActivity.this);
                TrackingService.start(MainActivity.this);
                Ui.toast(MainActivity.this, "SOS enviado: tus tutores reciben tu ubicación.");
                lastKey = "";
            }
            @Override public void onTap() {
                Ui.toast(MainActivity.this, "Mantén presionado hasta que el anillo se complete.");
            }
        });
        sosBox.addView(sos, new LinearLayout.LayoutParams(Ui.dp(this, 210), Ui.dp(this, 210)));
        TextView sh = Ui.hint(this, "Tus tutores reciben tu ubicación al instante y cada pocos minutos, hasta que lo canceles con tu código.");
        sh.setGravity(Gravity.CENTER);
        sosBox.addView(sh);
        root.addView(sosBox);

        // Herramientas
        root.addView(Ui.title(this, "Herramientas"));
        List<View> tiles = new ArrayList<>();
        tiles.add(Ui.tile(this, "👥", "Mi círculo", Ui.BG_GREEN, v -> startActivity(new Intent(this, CircleActivity.class))));
        tiles.add(Ui.tile(this, "📍", "Enviar mi ubicación", Ui.BG_BLUE, v -> sendLocation()));
        tiles.add(Ui.tile(this, "💬", "Compartir por WhatsApp", Ui.BG_GREEN, v -> shareWhatsApp()));
        tiles.add(Ui.tile(this, "📞", "Llamar a un tutor", Ui.BG_ORANGE, v -> callTutor()));
        tiles.add(Ui.tile(this, "👥", "Tutores y ajustes", Ui.BG_BLUE, v -> {
            if (Trip.visibleActive(this)) { Ui.toast(this, "Termina la salida para cambiar la configuración."); return; }
            startActivity(new Intent(this, SetupActivity.class));
        }));
        tiles.add(Ui.tile(this, "📒", "Bitácora", Ui.BG_GREY, v -> startActivity(new Intent(this, LogActivity.class))));
        if (Billing.required()) {
            tiles.add(Ui.tile(this, "⭐", Billing.active(this) ? "Mi suscripción" : "Suscribirme", Ui.BG_ORANGE,
                    v -> startActivity(new Intent(this, PaywallActivity.class))));
        }
        root.addView(Ui.grid(this, tiles));

        // Números de emergencia
        LinearLayout em = Ui.row(this);
        em.setGravity(Gravity.CENTER);
        em.setPadding(0, Ui.dp(this, 18), 0, 0);
        TextView c133 = Ui.pill(this, "🚓  133 Carabineros", Ui.BG_BLUE, Ui.NAVY);
        TextView c131 = Ui.pill(this, "🚑  131 SAMU", Ui.BG_RED, 0xFF991B1B);
        c133.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:133"))));
        c131.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:131"))));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
        pl.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        em.addView(c133, pl);
        em.addView(c131, pl);
        root.addView(em);

        Ui.animChildren(root);
        updateHero();
    }

    /** Primera vez: elegir si quiere ser acompañado o acompañar. */
    private void buildWelcome(LinearLayout hero) {
        TextView shield = new TextView(this);
        shield.setText("🛡️");
        shield.setTextSize(40);
        shield.setGravity(Gravity.CENTER);
        shield.setBackground(Ui.round(Ui.BG_BLUE, Ui.dp(this, 44)));
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(Ui.dp(this, 88), Ui.dp(this, 88));
        sl.gravity = Gravity.CENTER_HORIZONTAL;
        hero.addView(shield, sl);
        TextView t = Ui.text(this, "¿Cómo quieres usar RutaSegura?", 20, true);
        t.setTextColor(Ui.NAVY);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
        hero.addView(t);
        TextView h1 = Ui.hint(this, "Puedes hacer las dos cosas: salir acompañado y acompañar a tu familia.");
        h1.setGravity(Gravity.CENTER);
        hero.addView(h1);
        hero.addView(Ui.btn(this, "🛡️   Quiero que me acompañen", Ui.GREEN,
                v -> startActivity(new Intent(this, SetupActivity.class).putExtra("first", true))));
        hero.addView(Ui.btn(this, "🤝   Quiero acompañar a alguien", Ui.BLUE,
                v -> CircleActivity.joinDialog(this, () -> lastKey = "")));
    }

    /** Sin salida activa: invitación a salir protegido. */
    private void buildIdle(LinearLayout hero) {
        LinearLayout top = Ui.row(this);
        TextView shield = new TextView(this);
        shield.setText("🛡️");
        shield.setTextSize(38);
        shield.setGravity(Gravity.CENTER);
        shield.setBackground(Ui.round(Ui.BG_BLUE, Ui.dp(this, 40)));
        top.addView(shield, new LinearLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 80)));
        LinearLayout tc = Ui.col(this);
        tc.setPadding(Ui.dp(this, 14), 0, 0, 0);
        TextView t1 = Ui.text(this, "Todo tranquilo", 21, true);
        t1.setTextColor(Ui.NAVY);
        tc.addView(t1);
        tc.addView(Ui.hint(this, "Antes de salir, activa tu salida: tu familia te acompaña en cada ruta."));
        top.addView(tc, new LinearLayout.LayoutParams(0, -2, 1f));
        hero.addView(top);
        hero.addView(Ui.btn(this, "▶   Iniciar salida", Ui.GREEN, v -> startTrip(false)));
        hero.addView(Ui.btn(this, "🏠   Voy a casa", Ui.TEAL, v -> {
            if (!Store.b(this, Store.C_HOME_HAS, false)) { Ui.toast(this, "Primero guarda tu Casa en Tutores y ajustes."); return; }
            startTrip(true);
        }));
    }

    /** Salida activa: estado, destino, progreso y acciones. */
    private void buildActive(LinearLayout hero) {
        String st = Trip.visibleState(this);
        int color = Trip.VERIFY.equals(st) ? Ui.ORANGE : Trip.ALERT.equals(st) ? Ui.RED : Ui.GREEN;
        String label = Trip.VERIFY.equals(st) ? "Te desviaste: ingresa tu código"
                : Trip.ALERT.equals(st) ? (Store.b(this, Trip.SOS, false) ? "SOS activo" : "Alerta enviada a tus tutores")
                : (Trip.PERM.equals(Trip.mode(this)) ? "En el lugar, protegido" : "En ruta segura");

        LinearLayout top = Ui.row(this);
        View dot = new View(this);
        dot.setBackground(Ui.dot(color));
        top.addView(dot, new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14)));
        Ui.pulse(dot, 1.45f, 700);
        TextView sl = Ui.text(this, label, 16, true);
        sl.setTextColor(color == Ui.GREEN ? 0xFF15803D : color == Ui.ORANGE ? 0xFFB45309 : 0xFFB91C1C);
        sl.setPadding(Ui.dp(this, 12), 0, 0, 0);
        top.addView(sl, new LinearLayout.LayoutParams(0, -2, 1f));
        hero.addView(top);

        TextView dest = Ui.text(this, Trip.hasDest(this) ? "Hacia " + Trip.dest(this) : "Seguimiento sin destino", 24, true);
        dest.setTextColor(Ui.NAVY);
        dest.setPadding(0, Ui.dp(this, 10), 0, 0);
        hero.addView(dest);
        hero.addView(Ui.hint(this, emojiFor(Store.s(this, Trip.TYPE, "")) + "  " + Store.s(this, Trip.TYPE, "Salida")
                + " · desde las " + Ui.hhmm(Store.l(this, Trip.START, System.currentTimeMillis()))));

        if (Trip.VERIFY.equals(st)) {
            heroTimer = Ui.text(this, "", 30, true);
            heroTimer.setTextColor(0xFFB45309);
            heroTimer.setGravity(Gravity.CENTER);
            LinearLayout tb = Ui.col(this);
            Ui.card(tb, Ui.BG_ORANGE);
            tb.addView(heroTimer);
            TextView why = Ui.text(this, Store.s(this, Trip.REASON, ""), 13, false);
            why.setGravity(Gravity.CENTER);
            tb.addView(why);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
            tl.topMargin = Ui.dp(this, 12);
            hero.addView(tb, tl);
        }

        if (Trip.RUTA.equals(Trip.mode(this)) && Trip.hasDest(this)) {
            heroProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            heroProgress.setMax(100);
            heroProgress.setProgressTintList(ColorStateList.valueOf(color));
            heroProgress.setProgressBackgroundTintList(ColorStateList.valueOf(0xFFE2E8F0));
            LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 12));
            pl.topMargin = Ui.dp(this, 14);
            hero.addView(heroProgress, pl);
            heroProgressLabel = Ui.hint(this, "");
            hero.addView(heroProgressLabel);
        }

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        heroPills = Ui.row(this);
        hs.addView(heroPills);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
        hl.topMargin = Ui.dp(this, 10);
        hero.addView(hs, hl);

        String view = Store.s(this, Server.T_VIEW, "");
        if (!view.isEmpty()) {
            TextView map = Ui.pill(this, "🗺  Ver mi mapa en vivo (el que ve tu tutor)", Ui.BG_BLUE, Ui.BLUE);
            map.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(view))));
            LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-2, -2);
            ml.topMargin = Ui.dp(this, 10);
            hero.addView(map, ml);
        }

        if (Trip.VERIFY.equals(st) || Trip.ALERT.equals(st)) {
            View b = Ui.btn(this, "⚠   Ingresar código ahora", Trip.ALERT.equals(st) ? Ui.RED : Ui.ORANGE,
                    v -> openVerify(VerifyActivity.M_CONFIRM));
            hero.addView(b);
            Ui.pulse(b, 1.03f, 600);
        } else {
            hero.addView(Ui.btn(this, "✔   Ingresar código", Ui.BLUE, v -> openVerify(VerifyActivity.M_CONFIRM)));
        }
        LinearLayout two = Ui.row(this);
        View home = Ui.btn(this, "🏠  Ir a casa", Ui.GREY, v -> openVerify(VerifyActivity.M_HOME));
        View stop = Ui.btn(this, "■  Terminar", Ui.GREY, v -> openVerify(VerifyActivity.M_STOP));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, -2, 1f);
        a.topMargin = Ui.dp(this, 8);
        a.rightMargin = Ui.dp(this, 5);
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(0, -2, 1f);
        bb.topMargin = Ui.dp(this, 8);
        bb.leftMargin = Ui.dp(this, 5);
        two.addView(home, a);
        two.addView(stop, bb);
        hero.addView(two);
    }

    /** Datos que cambian solos: cuenta regresiva, progreso y píldoras. */
    private void updateHero() {
        if (!Trip.visibleActive(this)) return;
        if (heroTimer != null) {
            long left = Math.max(0, Store.l(this, Trip.DEADLINE, 0) - System.currentTimeMillis()) / 1000;
            heroTimer.setText("⏳ " + (left / 60) + ":" + String.format("%02d", left % 60));
        }
        float d = Trip.distToDest(this);
        if (heroProgress != null) {
            float d0 = Store.f(this, Trip.D0, -1f);
            int pct = (d0 > 0 && d >= 0) ? (int) Math.max(0, Math.min(100, Math.round(100f * (1f - d / d0)))) : 0;
            heroProgress.setProgress(pct);
            heroProgressLabel.setText(d >= 0 ? "Faltan " + Geo.fmt(d) + " · " + pct + " % del camino" : "Buscando señal GPS…");
        }
        if (heroPills != null) {
            heroPills.removeAllViews();
            long eta = Store.l(this, Trip.ETA, 0);
            if (eta > 0 && Trip.RUTA.equals(Trip.mode(this))) addPill("⏱  Llegada " + Ui.hhmm(eta));
            int bat = Trip.battery(this);
            if (bat >= 0) addPill((bat <= 15 ? "🪫" : "🔋") + "  " + bat + " %");
            long fix = Store.l(this, Trip.FIX, 0);
            if (fix > 0) {
                long m = (System.currentTimeMillis() - fix) / 60000;
                addPill("📡  " + (m < 1 ? "GPS al día" : "GPS hace " + m + " min"));
            } else addPill("📡  Buscando GPS");
            if (Trip.RUTA.equals(Trip.mode(this)) && Route.has(this)) {
                float off = Store.f(this, Route.OFF_D, -1f);
                addPill(off >= 0 && off > Route.corridor(this) ? "⚠️  Fuera de ruta" : "🛣  En la ruta");
            }
            addPill("↪  " + Store.i(this, Trip.DEVS, 0) + " desvíos");
        }
    }

    private void addPill(String s) {
        TextView p = Ui.pill(this, s, Ui.BG_GREY, Ui.NAVY);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = Ui.dp(this, 8);
        heroPills.addView(p, lp);
    }

    static String emojiFor(String type) {
        if (type == null) return "📍";
        String t = type.toLowerCase();
        if (t.contains("casa")) return "🏠";
        if (t.contains("fiesta")) return "🎉";
        if (t.contains("comer")) return "🍽️";
        if (t.contains("amigos")) return "👯";
        if (t.contains("cita")) return "❤️";
        if (t.contains("trabajo")) return "💼";
        if (t.contains("taxi")) return "🚕";
        if (t.contains("sos")) return "🆘";
        return "📍";
    }

    private void openVerify(String mode) {
        startActivity(new Intent(this, VerifyActivity.class).putExtra("mode", mode));
    }

    // ================== Herramientas ==================
    private void sendLocation() {
        new AlertDialog.Builder(this).setTitle("Enviar mi ubicación")
                .setMessage("Tus tutores recibirán tu ubicación con links de Google Maps y Waze.")
                .setPositiveButton("Enviar", (d, w) -> {
                    if (Trip.active(this)) { Trip.sendNow(this); Ui.toast(this, "Ubicación enviada."); return; }
                    Ui.toast(this, "Obteniendo ubicación…");
                    Geo.current(this, loc -> {
                        if (loc == null) { Ui.toast(this, "Sin ubicación disponible."); return; }
                        int n = Sms.sendAll(this, "RutaSegura: " + Store.name(this) + " te comparte su ubicacion."
                                + "\nGoogle Maps: " + Geo.maps(loc.getLatitude(), loc.getLongitude())
                                + "\nWaze: " + Geo.waze(loc.getLatitude(), loc.getLongitude()));
                        Store.log(this, "Ubicación enviada manualmente a " + n + " tutor(es).");
                        Ui.toast(this, "Ubicación enviada a " + n + " tutor(es).");
                    });
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void shareWhatsApp() {
        Ui.toast(this, "Obteniendo ubicación…");
        Geo.current(this, loc -> {
            Location l = loc;
            if (l == null) { Ui.toast(this, "Sin ubicación disponible."); return; }
            String txt = "📍 Mi ubicación (" + Ui.hhmm(System.currentTimeMillis()) + "):\n"
                    + "Google Maps: " + Geo.maps(l.getLatitude(), l.getLongitude()) + "\n"
                    + "Waze: " + Geo.waze(l.getLatitude(), l.getLongitude());
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, txt);
            Intent wa = new Intent(i).setPackage("com.whatsapp");
            try { startActivity(wa); } catch (Exception e) { startActivity(Intent.createChooser(i, "Compartir ubicación")); }
        });
    }

    private void callTutor() {
        JSONArray t = Store.tutors(this);
        if (t.length() == 0) { Ui.toast(this, "No tienes tutores."); return; }
        String[] names = new String[t.length()];
        for (int k = 0; k < t.length(); k++) {
            JSONObject o = t.optJSONObject(k);
            names[k] = o == null ? "" : o.optString("name") + " · " + o.optString("phone");
        }
        new AlertDialog.Builder(this).setTitle("Llamar a")
                .setItems(names, (d, w) -> {
                    JSONObject o = t.optJSONObject(w);
                    if (o != null) startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Sms.cleanPhone(o.optString("phone")))));
                })
                .setNegativeButton("Cancelar", null).show();
    }
}
