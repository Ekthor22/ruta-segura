package cl.ekthor.rutasegura;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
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
    private LinearLayout dots;
    private final StringBuilder typed = new StringBuilder();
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
        String title = M_STOP.equals(mode) ? "Terminar salida" : M_HOME.equals(mode) ? "Ir a casa" : "¿Estás bien?";
        root = Ui.page(this, title, "Ingresa tu código para continuar", true);
        info = Ui.text(this, "", 15, false);
        root.addView(info);
        updateInfo();

        // Puntos del código
        dots = Ui.row(this);
        dots.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, Ui.dp(this, 64));
        dl.topMargin = Ui.dp(this, 18);
        root.addView(dots, dl);
        typed.setLength(0);
        drawDots();

        msg = Ui.text(this, "", 14, true);
        msg.setTextColor(Ui.RED);
        msg.setGravity(Gravity.CENTER);
        root.addView(msg);

        // Teclado numérico
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "✓"};
        LinearLayout pad = Ui.col(this);
        for (int r = 0; r < 4; r++) {
            LinearLayout row = Ui.row(this);
            for (int k = 0; k < 3; k++) {
                String key = keys[r * 3 + k];
                TextView t = new TextView(this);
                t.setText(key);
                t.setGravity(Gravity.CENTER);
                t.setTextSize("✓".equals(key) ? 28 : 26);
                t.setTypeface(Ui.MEDIUM);
                boolean ok = "✓".equals(key);
                t.setTextColor(ok ? Color.WHITE : Ui.NAVY);
                android.graphics.drawable.GradientDrawable g = Ui.round(ok ? Ui.GREEN : Color.WHITE, Ui.dp(this, 36));
                if (!ok) g.setStroke(Ui.dp(this, 1), Ui.LINE);
                t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x221A56DB), g, null));
                t.setElevation(Ui.dp(this, ok ? 3 : 1));
                t.setOnClickListener(v -> press(key));
                Ui.pressable(t);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72));
                lp.setMargins(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
                row.addView(t, lp);
            }
            row.setGravity(Gravity.CENTER);
            pad.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        root.addView(pad);
        root.addView(Ui.btn(this, "Cerrar", Ui.GREY, v -> finish()));
        Ui.animChildren(root);
    }

    private void press(String key) {
        try { getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Exception ignored) {}
        if ("⌫".equals(key)) { if (typed.length() > 0) typed.setLength(typed.length() - 1); }
        else if ("✓".equals(key)) { submit(); return; }
        else if (typed.length() < 6) typed.append(key);
        msg.setText("");
        drawDots();
    }

    private void drawDots() {
        dots.removeAllViews();
        int n = Math.max(4, typed.length());
        for (int i = 0; i < n; i++) {
            View d = new View(this);
            boolean on = i < typed.length();
            android.graphics.drawable.GradientDrawable g = Ui.round(on ? Ui.BLUE : Color.TRANSPARENT, Ui.dp(this, 9));
            g.setStroke(Ui.dp(this, 2), on ? Ui.BLUE : 0xFFB6C2D3);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
            lp.setMargins(Ui.dp(this, 9), 0, Ui.dp(this, 9), 0);
            dots.addView(d, lp);
            if (on && i == typed.length() - 1) {
                d.setScaleX(0.4f); d.setScaleY(0.4f);
                d.animate().scaleX(1f).scaleY(1f).setDuration(150).start();
            }
        }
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
        String c = typed.toString();
        if (c.length() < 4) { msg.setText("El código tiene 4 a 6 dígitos."); Ui.shake(dots); return; }
        typed.setLength(0);
        drawDots();
        int r = Trip.submitCode(this, c);
        if (r == Trip.R_WRONG) {
            int left = Trip.attemptsLeft(this);
            msg.setText(left > 0 ? "Código incorrecto. Te quedan " + left + " intento(s)." : "Código incorrecto.");
            Ui.shake(dots);
            try { getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Exception ignored) {}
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
        root = Ui.page(this, "Código correcto", "Tus tutores saben que estás bien", true);
        LinearLayout ok = Ui.cardBox(this);
        ok.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView check = new TextView(this);
        check.setText("✔");
        check.setTextSize(44);
        check.setTextColor(Color.WHITE);
        check.setGravity(Gravity.CENTER);
        check.setBackground(Ui.round(Ui.GREEN, Ui.dp(this, 48)));
        ok.addView(check, new LinearLayout.LayoutParams(Ui.dp(this, 96), Ui.dp(this, 96)));
        check.setScaleX(0f); check.setScaleY(0f);
        check.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(new OvershootInterpolator(2.2f)).start();
        TextView ttl = Ui.text(this, "¡Todo bien!", 22, true);
        ttl.setTextColor(Ui.NAVY);
        ttl.setGravity(Gravity.CENTER);
        ttl.setPadding(0, Ui.dp(this, 10), 0, 0);
        ok.addView(ttl);
        TextView sub = Ui.hint(this, "¿Qué haces ahora?");
        sub.setGravity(Gravity.CENTER);
        ok.addView(sub);
        root.addView(ok);
        String dest = Trip.dest(this);
        if (Trip.hasDest(this)) {
            root.addView(Ui.btn(this, "➜  Sigo hacia " + dest, Ui.GREEN, v -> {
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
