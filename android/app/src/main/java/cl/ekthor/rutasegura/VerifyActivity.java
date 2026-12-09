package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Ingreso del código. Aparece sobre la pantalla bloqueada cuando hay un desvío.
 * Con el código de coacción la pantalla se comporta EXACTAMENTE igual que con el correcto.
 */
public class VerifyActivity extends Activity {

    static final String M_CONFIRM = "confirm";
    static final String M_STOP = "stop";
    static final String M_HOME = "home";

    private LinearLayout root;
    private TextView info, msg;
    private EditText code;
    private String mode;
    private boolean duress;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() { updateInfo(); h.postDelayed(this, 1000); }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mode = getIntent().getStringExtra("mode");
        if (mode == null) mode = M_CONFIRM;
        buildEntry();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        String m = i.getStringExtra("mode");
        if (m != null) mode = m;
        buildEntry();
    }

    @Override protected void onResume() { super.onResume(); h.removeCallbacks(tick); h.post(tick); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(tick); }

    private void buildEntry() {
        root = Ui.page(this);
        String title = M_STOP.equals(mode) ? "Terminar seguimiento" : M_HOME.equals(mode) ? "Cambiar destino a Casa" : "Confirma que estás bien";
        TextView t = Ui.text(this, title, 22, true);
        t.setTextColor(Ui.BLUE);
        root.addView(t);
        info = Ui.text(this, "", 15, false);
        root.addView(info);
        updateInfo();

        code = Ui.pin(this, "Tu código");
        code.setTextSize(28);
        code.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 16);
        code.setLayoutParams(lp);
        root.addView(code);
        msg = Ui.text(this, "", 15, true);
        msg.setTextColor(Ui.RED);
        root.addView(msg);
        root.addView(Ui.btn(this, "Confirmar", Ui.GREEN, v -> submit()));
        root.addView(Ui.btn(this, "Cerrar", Ui.GREY, v -> finish()));
        code.requestFocus();
    }

    private void updateInfo() {
        if (info == null) return;
        if (!Trip.visibleActive(this)) {
            info.setText("No hay un seguimiento activo.");
            Ui.card(info, Ui.BG_GREY);
            return;
        }
        String st = Trip.visibleState(this);
        StringBuilder sb = new StringBuilder();
        if (Trip.VERIFY.equals(st)) {
            long left = Math.max(0, Store.l(this, Trip.DEADLINE, 0) - System.currentTimeMillis()) / 1000;
            sb.append("Motivo: ").append(Store.s(this, Trip.REASON, "")).append("\n\n");
            sb.append("Tus tutores ya recibieron tu ubicación. Ingresa tu código en ")
                    .append(left / 60).append(":").append(String.format("%02d", left % 60))
                    .append(" o se enviará una ALERTA.");
            Ui.card(info, Ui.BG_ORANGE);
        } else if (Trip.ALERT.equals(st)) {
            sb.append(Store.b(this, Trip.SOS, false) ? "SOS activo." : "Alerta enviada a tus tutores.")
                    .append(" Si estás bien, ingresa tu código para cancelarla.");
            Ui.card(info, Ui.BG_RED);
        } else {
            sb.append(Trip.shortStatus(this));
            Ui.card(info, Ui.BG_GREEN);
        }
        info.setText(sb.toString());
    }

    private void submit() {
        String c = code.getText().toString().trim();
        if (c.isEmpty()) return;
        code.setText("");
        int r = Trip.submitCode(this, c);
        if (r == Trip.R_WRONG) {
            int left = Trip.attemptsLeft(this);
            msg.setText(left > 0 ? "Código incorrecto. Te quedan " + left + " intento(s)." : "Código incorrecto.");
            updateInfo();
            return;
        }
        duress = (r == Trip.R_DURESS);
        if (!Trip.active(this)) { Ui.toast(this, "Código correcto."); finish(); return; }
        if (M_STOP.equals(mode)) {
            Trip.finish(this, duress);
            Ui.toast(this, "Seguimiento terminado.");
            finishAndHome();
            return;
        }
        if (M_HOME.equals(mode)) {
            doHome();
            return;
        }
        showChoices();
    }

    private void doHome() {
        if (!Trip.goHome(this)) { Ui.toast(this, "No tienes tu Casa guardada (Configuración)."); return; }
        Ui.toast(this, "Destino cambiado a Casa. Tus tutores fueron avisados.");
        finishAndHome();
    }

    private void showChoices() {
        root = Ui.page(this);
        TextView t = Ui.text(this, "✔ Código correcto", 22, true);
        t.setTextColor(Ui.GREEN);
        root.addView(t);
        root.addView(Ui.text(this, "Tus tutores fueron avisados de que estás bien. ¿Qué haces ahora?", 16, false));
        String dest = Trip.dest(this);
        if (Trip.hasDest(this)) {
            root.addView(Ui.btn(this, "Sigo hacia " + dest, Ui.BLUE, v -> {
                Ui.toast(this, "Seguimiento continúa hacia " + dest + ".");
                finishAndHome();
            }));
        }
        if (Store.b(this, Store.C_HOME_HAS, false) && !Store.b(this, Trip.IS_HOME, false)) {
            root.addView(Ui.btn(this, "🏠 Ahora voy a casa", Ui.TEAL, v -> doHome()));
        }
        root.addView(Ui.btn(this, "📍 Nuevo destino", Ui.BLUE, v -> new DestPicker(this, (n, la, lo) -> {
            Trip.changeDest(this, n, la, lo, false);
            Ui.toast(this, "Nuevo destino: " + n);
            finishAndHome();
        }).saved()));
        root.addView(Ui.btn(this, "🔗 Nuevo destino desde link de Maps", Ui.BLUE, v -> new DestPicker(this, (n, la, lo) -> {
            Trip.changeDest(this, n, la, lo, false);
            Ui.toast(this, "Nuevo destino: " + n);
            finishAndHome();
        }).paste()));
        root.addView(Ui.btn(this, "■ Terminar seguimiento", Ui.GREY, v -> {
            Trip.finish(this, duress);
            Ui.toast(this, "Seguimiento terminado.");
            finishAndHome();
        }));
    }

    private void finishAndHome() {
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
        finish();
    }
}
