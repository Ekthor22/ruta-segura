package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Pantalla principal: estado del seguimiento, iniciar salida, SOS y accesos. */
public class MainActivity extends Activity {

    private LinearLayout root;
    private TextView card;
    private String lastKey = "";

    /** Solo actualiza la tarjeta de estado; reconstruye la pantalla si cambió el estado. */
    private void refreshOnly() {
        String key = Trip.visibleActive(this) + "|" + Trip.visibleState(this) + "|" + Perms.missing(this) + "|" + Store.name(this) + "|" + Billing.active(this) + Billing.freeLeft(this);
        if (!key.equals(lastKey) || card == null) { render(); return; }
        if (Trip.visibleActive(this)) card.setText(statusText());
    }
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() { refreshOnly(); h.postDelayed(this, 2000); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Notif.channels(this);
        root = Ui.page(this);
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
    }

    @Override protected void onResume() {
        super.onResume();
        if (!Store.configured(this)) {
            startActivity(new Intent(this, SetupActivity.class).putExtra("first", true));
        }
        h.removeCallbacks(refresh);
        h.post(refresh);
        Billing.refresh(this, (ok, m) -> runOnUiThread(() -> { lastKey = ""; }));
        Server.refreshAsync(this);
    }

    /** Inicia una salida solo con suscripción activa (la de GitHub no la exige). */
    private void startTrip(boolean quickHome) {
        if (!Store.configured(this)) { startActivity(new Intent(this, SetupActivity.class)); return; }
        if (!Billing.canStartTrip(this)) { startActivity(new Intent(this, PaywallActivity.class)); return; }
        Intent i = new Intent(this, TripActivity.class);
        if (quickHome) i.putExtra("quickHome", true);
        startActivity(i);
    }

    @Override protected void onPause() {
        super.onPause();
        h.removeCallbacks(refresh);
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        render();
    }

    private void render() {
        root.removeAllViews();
        lastKey = Trip.visibleActive(this) + "|" + Trip.visibleState(this) + "|" + Perms.missing(this) + "|" + Store.name(this) + "|" + Billing.active(this) + Billing.freeLeft(this);
        TextView t = Ui.text(this, "RutaSegura", 26, true);
        t.setTextColor(Ui.BLUE);
        root.addView(t);
        root.addView(Ui.hint(this, "Hola " + Store.name(this) + ". Tus tutores reciben tu ubicación si te desvías."));

        boolean active = Trip.visibleActive(this);
        String st = Trip.visibleState(this);

        // Tarjeta de estado
        card = Ui.text(this, "", 15, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 12);
        card.setLayoutParams(lp);
        if (!active) {
            card.setText("Sin seguimiento activo.\nAntes de salir, toca \"Iniciar salida\".");
            Ui.card(card, Ui.BG_GREY);
        } else {
            card.setText(statusText());
            Ui.card(card, Trip.VERIFY.equals(st) ? Ui.BG_ORANGE : Trip.ALERT.equals(st) ? Ui.BG_RED : Ui.BG_GREEN);
        }
        root.addView(card);

        // Permisos faltantes
        String miss = Perms.missing(this);
        if (!miss.isEmpty()) {
            TextView w = Ui.text(this, "Faltan permisos para funcionar bien:\n" + miss, 14, false);
            Ui.card(w, Ui.BG_ORANGE);
            LinearLayout.LayoutParams lw = new LinearLayout.LayoutParams(-1, -2);
            lw.topMargin = Ui.dp(this, 10);
            w.setLayoutParams(lw);
            root.addView(w);
            root.addView(Ui.btn(this, "Conceder permisos", Ui.ORANGE, v -> Perms.next(this)));
        }

        root.addView(Ui.title(this, active ? "Seguimiento" : "Salir"));
        if (!active) {
            root.addView(Ui.btn(this, "▶  Iniciar salida", Ui.GREEN, v -> startTrip(false)));
            root.addView(Ui.btn(this, "🏠  Voy a casa (rápido)", Ui.TEAL, v -> {
                if (!Store.b(this, Store.C_HOME_HAS, false)) { Ui.toast(this, "Primero guarda tu Casa en Configuración."); return; }
                startTrip(true);
            }));
            if (Billing.required() && !Billing.active(this)) {
                TextView s = Ui.text(this, Billing.freeStatus(this), 14, false);
                Ui.card(s, Billing.freeLeft(this) > 0 ? Ui.BG_GREEN : Ui.BG_ORANGE);
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
                sl.topMargin = Ui.dp(this, 8);
                s.setLayoutParams(sl);
                root.addView(s);
            }
        } else {
            if (!Trip.VERIFY.equals(st) && !Trip.ALERT.equals(st)) {
                root.addView(Ui.btn(this, "✔  Ingresar código", Ui.BLUE, v -> openVerify(VerifyActivity.M_CONFIRM)));
            } else {
                root.addView(Ui.btn(this, "⚠  INGRESAR CÓDIGO AHORA", Trip.ALERT.equals(st) ? Ui.RED : Ui.ORANGE,
                        v -> openVerify(VerifyActivity.M_CONFIRM)));
            }
            root.addView(Ui.btn(this, "🏠  Cambiar destino a Casa", Ui.TEAL, v -> openVerify(VerifyActivity.M_HOME)));
            root.addView(Ui.btn(this, "■  Terminar seguimiento", Ui.GREY, v -> openVerify(VerifyActivity.M_STOP)));
        }

        // SOS
        Button sos = Ui.btn(this, "🆘  SOS — mantén presionado", Ui.RED, v ->
                Ui.toast(this, "Mantén presionado el botón 2 segundos para enviar el SOS."));
        sos.setTextSize(20);
        sos.setMinHeight(Ui.dp(this, 72));
        sos.setOnLongClickListener(v -> {
            Trip.sos(this);
            TrackingService.start(this);
            Ui.toast(this, "SOS enviado a tus tutores con tu ubicación.");
            render();
            return true;
        });
        LinearLayout.LayoutParams ls = (LinearLayout.LayoutParams) sos.getLayoutParams();
        ls.topMargin = Ui.dp(this, 16);
        root.addView(sos);

        root.addView(Ui.title(this, "Herramientas"));
        root.addView(Ui.btn(this, "📍  Enviar mi ubicación a tutores", Ui.BLUE, v -> sendLocationSms()));
        root.addView(Ui.btn(this, "💬  Compartir ubicación por WhatsApp", 0xFF25D366, v -> shareWhatsApp()));
        root.addView(Ui.btn(this, "📞  Llamar a un tutor", Ui.BLUE, v -> callTutor()));
        if (Billing.required()) {
            root.addView(Ui.btn(this, Billing.active(this) ? "⭐  Mi suscripción (activa)" : "⭐  Suscribirme",
                    Ui.GREEN, v -> startActivity(new Intent(this, PaywallActivity.class))));
        }
        root.addView(Ui.btn(this, "📒  Bitácora", Ui.GREY, v -> startActivity(new Intent(this, LogActivity.class))));
        root.addView(Ui.btn(this, "⚙  Configuración", Ui.GREY, v -> {
            if (Trip.visibleActive(this)) { Ui.toast(this, "Termina el seguimiento para cambiar la configuración."); return; }
            startActivity(new Intent(this, SetupActivity.class));
        }));

        TextView foot = Ui.hint(this, "\nEn emergencias llama al 133 (Carabineros) o 131 (SAMU).");
        foot.setGravity(Gravity.CENTER);
        root.addView(foot);
    }

    private String statusText() {
        StringBuilder sb = new StringBuilder();
        String st = Trip.visibleState(this);
        if (Trip.VERIFY.equals(st)) {
            long left = Math.max(0, Store.l(this, Trip.DEADLINE, 0) - System.currentTimeMillis()) / 1000;
            sb.append("⚠ TE DESVIASTE — ingresa tu código (quedan ").append(left / 60).append(":")
                    .append(String.format("%02d", left % 60)).append(")\n").append(Store.s(this, Trip.REASON, "")).append("\n\n");
        } else if (Trip.ALERT.equals(st)) {
            sb.append(Store.b(this, Trip.SOS, false) ? "🆘 SOS ACTIVO" : "🚨 ALERTA ENVIADA A TUS TUTORES")
                    .append("\nSe envía tu ubicación cada ").append(Trip.alertMin(this)).append(" min. Ingresa tu código para cancelar.\n\n");
        } else {
            sb.append("✅ Seguimiento activo\n\n");
        }
        sb.append("Salida: ").append(Store.s(this, Trip.TYPE, "")).append("\n");
        if (Trip.hasDest(this)) sb.append("Destino: ").append(Trip.dest(this)).append("\n");
        sb.append("Modo: ").append(Trip.modeLabel(this)).append("\n");
        float d = Trip.distToDest(this);
        if (d >= 0) sb.append("Distancia al destino: ").append(Geo.fmt(d)).append("\n");
        long eta = Store.l(this, Trip.ETA, 0);
        if (eta > 0 && Trip.RUTA.equals(Trip.mode(this))) sb.append("Llegada estimada: ").append(Ui.hhmm(eta)).append("\n");
        if (Trip.RUTA.equals(Trip.mode(this)) && Trip.hasDest(this)) {
            if (Route.has(this)) {
                sb.append("Ruta por calles ").append(Route.label(Route.profile(this))).append(": ")
                        .append(Geo.fmt(Store.f(this, Route.DIST, 0))).append(", ~")
                        .append(Math.round(Store.f(this, Route.DUR, 0) / 60f)).append(" min\n");
                float off = Store.f(this, Route.OFF_D, -1f);
                if (off >= 0) sb.append(off <= Route.corridor(this) ? "✔ En la ruta" : "⚠ Fuera de la ruta").append(" (a ")
                        .append(Geo.fmt(off)).append(", corredor ±").append(Route.corridor(this)).append(" m)\n");
            } else if (Route.enabled(this)) {
                sb.append("Ruta por calles: trazando… (sin internet se vigila la distancia al destino)\n");
            }
        }
        long fix = Store.l(this, Trip.FIX, 0);
        sb.append("Última ubicación: ").append(fix > 0 ? Ui.hhmmss(fix) + " (±" + Math.round(Store.f(this, Trip.ACC, 0)) + " m)" : "buscando GPS…").append("\n");
        sb.append("Desvíos en esta salida: ").append(Store.i(this, Trip.DEVS, 0)).append("\n");
        sb.append("Inicio: ").append(Ui.hhmm(Store.l(this, Trip.START, System.currentTimeMillis())));
        return sb.toString();
    }

    private void openVerify(String mode) {
        startActivity(new Intent(this, VerifyActivity.class).putExtra("mode", mode));
    }

    private void sendLocationSms() {
        new AlertDialog.Builder(this).setTitle("Enviar ubicación")
                .setMessage("Se enviará un SMS a tus tutores con tu ubicación (links de Google Maps y Waze).")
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
