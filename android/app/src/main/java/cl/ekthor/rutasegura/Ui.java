package cl.ekthor.rutasegura;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Sistema visual de RutaSegura: azul marino (confianza), verde (seguro), ámbar (atención), rojo (alerta).
 * Todas las pantallas se arman con estas piezas, así el estilo es uno solo.
 */
final class Ui {
    private Ui() {}

    // Paleta
    static final int NAVY = 0xFF0B1F3A;
    static final int BLUE = 0xFF1A56DB;
    static final int GREEN = 0xFF16A34A;
    static final int ORANGE = 0xFFF59E0B;
    static final int RED = 0xFFDC2626;
    static final int GREY = 0xFF64748B;      // botones secundarios (se dibujan con borde)
    static final int DARK = 0xFF0F172A;
    static final int MUTED = 0xFF64748B;
    static final int TEAL = 0xFF0D9488;
    static final int BG = 0xFFF3F6FB;
    static final int LINE = 0xFFDCE3ED;
    static final int BG_GREEN = 0xFFE7F6EC;
    static final int BG_ORANGE = 0xFFFFF3DC;
    static final int BG_RED = 0xFFFDE8E8;
    static final int BG_GREY = 0xFFEEF2F7;
    static final int BG_BLUE = 0xFFE8F0FE;

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    // ---------- Página con barra superior ----------
    static LinearLayout page(Activity a) {
        boolean main = a instanceof MainActivity;
        CharSequence t = a.getTitle();
        return page(a, t == null ? "RutaSegura" : t.toString(), null, !main);
    }

    static LinearLayout page(Activity a, String title, String subtitle, boolean back) {
        a.getWindow().getDecorView().setBackgroundColor(BG);
        systemBars(a);

        LinearLayout outer = new LinearLayout(a);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(BG);

        // Barra superior con degradado y esquinas inferiores redondeadas
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{NAVY, BLUE});
        float r = dp(a, 26);
        g.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        bar.setBackground(g);
        bar.setElevation(dp(a, 6));
        final int ph = dp(a, 18);
        bar.setPadding(ph, dp(a, 14), ph, dp(a, 20));

        if (back) {
            TextView b = new TextView(a);
            b.setText("←");
            b.setTextSize(22);
            b.setTextColor(Color.WHITE);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(0x33FFFFFF, dp(a, 22)));
            b.setOnClickListener(v -> a.finish());
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44));
            bl.rightMargin = dp(a, 14);
            bar.addView(b, bl);
            pressable(b);
        } else {
            FrameLayout logo = new FrameLayout(a);
            logo.setBackground(round(0x26FFFFFF, dp(a, 24)));
            ImageView iv = new ImageView(a);
            iv.setImageResource(R.drawable.ic_fg);
            logo.addView(iv, new FrameLayout.LayoutParams(dp(a, 48), dp(a, 48)));
            LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48));
            ll.rightMargin = dp(a, 14);
            bar.addView(logo, ll);
        }
        LinearLayout tc = col(a);
        TextView tt = new TextView(a);
        tt.setText(title);
        tt.setTextSize(22);
        tt.setTypeface(BOLD);
        tt.setTextColor(Color.WHITE);
        tc.addView(tt);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView st = new TextView(a);
            st.setText(subtitle);
            st.setTextSize(14);
            st.setTextColor(0xCCFFFFFF);
            tc.addView(st);
        }
        bar.addView(tc, new LinearLayout.LayoutParams(0, -2, 1f));
        outer.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        final LinearLayout root = col(a);
        final int p = dp(a, 16);
        root.setPadding(p, dp(a, 14), p, dp(a, 40));
        sv.addView(root);
        outer.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Bordes del sistema (Android 15+: pantalla de borde a borde)
        final int barTop = dp(a, 14);
        outer.setOnApplyWindowInsetsListener((v, ins) -> {
            int top, bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars());
                top = i.top;
                bottom = i.bottom;
            } else {
                top = ins.getSystemWindowInsetTop();
                bottom = ins.getSystemWindowInsetBottom();
            }
            bar.setPadding(ph, barTop + top, ph, dp(a, 20));
            root.setPadding(p, dp(a, 14), p, dp(a, 40) + bottom);
            return ins;
        });
        a.setContentView(outer);
        return root;
    }

    @SuppressWarnings("deprecation")
    private static void systemBars(Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = a.getWindow().getInsetsController();
                if (c != null) {
                    c.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                }
            } else {
                a.getWindow().setStatusBarColor(NAVY);
                a.getWindow().setNavigationBarColor(BG);
                a.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            }
        } catch (Exception ignored) {}
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    // ---------- Texto ----------
    static TextView text(Context c, CharSequence s, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(DARK);
        t.setLineSpacing(0, 1.12f);
        if (bold) t.setTypeface(MEDIUM);
        t.setPadding(0, dp(c, 3), 0, dp(c, 3));
        return t;
    }

    /** Título de sección: corto, en mayúsculas pequeñas, sobrio. */
    static TextView title(Context c, String s) {
        TextView t = new TextView(c);
        t.setText(s.toUpperCase(Locale.getDefault()));
        t.setTextSize(13);
        t.setTypeface(MEDIUM);
        t.setLetterSpacing(0.08f);
        t.setTextColor(MUTED);
        t.setPadding(dp(c, 4), dp(c, 22), 0, dp(c, 8));
        return t;
    }

    /** Encabezado de paso numerado. */
    static LinearLayout step(Context c, int n, String s) {
        LinearLayout r = row(c);
        r.setPadding(0, dp(c, 22), 0, dp(c, 10));
        TextView num = new TextView(c);
        num.setText(String.valueOf(n));
        num.setTextColor(Color.WHITE);
        num.setTypeface(BOLD);
        num.setTextSize(14);
        num.setGravity(Gravity.CENTER);
        num.setBackground(round(BLUE, dp(c, 14)));
        r.addView(num, new LinearLayout.LayoutParams(dp(c, 28), dp(c, 28)));
        TextView t = text(c, s, 18, true);
        t.setTextColor(NAVY);
        t.setPadding(dp(c, 10), 0, 0, 0);
        r.addView(t);
        return r;
    }

    static TextView hint(Context c, String s) {
        TextView t = text(c, s, 13, false);
        t.setTextColor(MUTED);
        return t;
    }

    // ---------- Botones ----------
    /** Botón principal relleno (GREY = secundario con borde). Se encoge levemente al tocarlo. */
    static Button btn(Context c, String s, int color, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(MEDIUM);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(c, 54));
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        boolean outline = color == GREY;
        GradientDrawable shape = round(outline ? Color.WHITE : color, dp(c, 16));
        if (outline) shape.setStroke(dp(c, 1.5f), LINE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(outline ? 0x221A56DB : 0x33FFFFFF), shape, null));
        b.setTextColor(outline ? NAVY : Color.WHITE);
        if (!outline) b.setElevation(dp(c, 2));
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 8);
        b.setLayoutParams(lp);
        pressable(b);
        return b;
    }

    /** Efecto de presión (escala) para cualquier vista tocable. */
    static void pressable(View v) {
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(new OvershootInterpolator()).start();
            }
            return false;
        });
    }

    /** Mosaico de acción: ícono en círculo de color suave + texto. */
    static LinearLayout tile(Context c, String emoji, String label, int tint, View.OnClickListener l) {
        LinearLayout t = col(c);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(c, 10), dp(c, 16), dp(c, 10), dp(c, 14));
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x161A56DB), round(Color.WHITE, dp(c, 20)), null));
        t.setElevation(dp(c, 2));
        TextView ic = new TextView(c);
        ic.setText(emoji);
        ic.setTextSize(24);
        ic.setGravity(Gravity.CENTER);
        ic.setBackground(round(tint, dp(c, 26)));
        t.addView(ic, new LinearLayout.LayoutParams(dp(c, 52), dp(c, 52)));
        TextView tx = text(c, label, 14, true);
        tx.setGravity(Gravity.CENTER);
        tx.setTextColor(NAVY);
        tx.setPadding(0, dp(c, 8), 0, 0);
        t.addView(tx);
        t.setOnClickListener(l);
        pressable(t);
        return t;
    }

    /** Grilla de mosaicos de 2 columnas. */
    static LinearLayout grid(Context c, List<View> items) {
        LinearLayout g = col(c);
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout r = row(c);
            r.setGravity(Gravity.TOP);
            for (int k = i; k < i + 2; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.setMargins(dp(c, 5), dp(c, 5), dp(c, 5), dp(c, 5));
                if (k < items.size()) r.addView(items.get(k), lp);
                else r.addView(new View(c), lp);
            }
            g.addView(r);
        }
        return g;
    }

    /** Grupo de chips seleccionables (uno a la vez), en filas de 'perRow'. */
    interface OnPick { void pick(int index); }

    static LinearLayout chips(Context c, String[] labels, int selected, int perRow, OnPick cb) {
        LinearLayout box = col(c);
        List<TextView> all = new ArrayList<>();
        LinearLayout r = null;
        for (int i = 0; i < labels.length; i++) {
            if (i % perRow == 0) { r = row(c); box.addView(r); }
            final int idx = i;
            TextView t = new TextView(c);
            t.setText(labels[i]);
            t.setTextSize(14);
            t.setTypeface(MEDIUM);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(c, 8), dp(c, 12), dp(c, 8), dp(c, 12));
            all.add(t);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.setMargins(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
            r.addView(t, lp);
            t.setOnClickListener(v -> {
                for (int k = 0; k < all.size(); k++) styleChip(c, all.get(k), k == idx);
                cb.pick(idx);
            });
            pressable(t);
        }
        if (r != null) {
            for (int k = r.getChildCount(); k < perRow; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.setMargins(dp(c, 4), 0, dp(c, 4), 0);
                r.addView(new View(c), lp);
            }
        }
        for (int k = 0; k < all.size(); k++) styleChip(c, all.get(k), k == selected);
        box.setTag(all);
        return box;
    }

    /** Marca por código un chip del grupo (como si el usuario lo tocara). */
    @SuppressWarnings("unchecked")
    static void selectChip(LinearLayout group, int idx) {
        Object tag = group.getTag();
        if (!(tag instanceof List)) return;
        List<TextView> all = (List<TextView>) tag;
        if (idx >= 0 && idx < all.size()) all.get(idx).performClick();
    }

    private static void styleChip(Context c, TextView t, boolean on) {
        GradientDrawable g = round(on ? BLUE : Color.WHITE, dp(c, 14));
        if (!on) g.setStroke(dp(c, 1.2f), LINE);
        t.setBackground(g);
        t.setTextColor(on ? Color.WHITE : NAVY);
        t.setElevation(on ? dp(c, 3) : 0);
    }

    /** Píldora informativa pequeña (ej. "Batería 80 %"). */
    static TextView pill(Context c, String s, int bg, int fg) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(13);
        t.setTypeface(MEDIUM);
        t.setTextColor(fg);
        t.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        t.setBackground(round(bg, dp(c, 14)));
        return t;
    }

    // ---------- Campos ----------
    static EditText edit(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        e.setTextSize(16);
        e.setTextColor(DARK);
        e.setHintTextColor(0xFF94A3B8);
        int p = dp(c, 14);
        e.setPadding(p, p, p, p);
        GradientDrawable normal = round(Color.WHITE, dp(c, 14));
        normal.setStroke(dp(c, 1.2f), LINE);
        GradientDrawable focus = round(Color.WHITE, dp(c, 14));
        focus.setStroke(dp(c, 2), BLUE);
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, focus);
        sl.addState(new int[]{}, normal);
        e.setBackground(sl);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 6);
        lp.bottomMargin = dp(c, 4);
        e.setLayoutParams(lp);
        return e;
    }

    static EditText number(Context c, String hint, int value) {
        EditText e = edit(c, hint, InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(value));
        return e;
    }

    static EditText pin(Context c, String hint) {
        EditText e = edit(c, hint, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setLetterSpacing(0.3f);
        return e;
    }

    // ---------- Tarjetas ----------
    static void card(View v, int color) {
        Context c = v.getContext();
        GradientDrawable g = round(color, dp(c, 20));
        if (color != Color.WHITE) g.setStroke(dp(c, 1), darker(color));
        v.setBackground(g);
        v.setElevation(color == Color.WHITE ? dp(c, 3) : dp(c, 1));
        int p = dp(c, 16);
        v.setPadding(p, p, p, p);
    }

    private static int darker(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, hsv[1] + 0.15f);
        hsv[2] = Math.max(0f, hsv[2] - 0.08f);
        return Color.HSVToColor(hsv);
    }

    /** Tarjeta blanca vacía con márgenes, para armar contenido dentro. */
    static LinearLayout cardBox(Context c) {
        LinearLayout l = col(c);
        card(l, Color.WHITE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 10);
        lp.leftMargin = dp(c, 2);
        lp.rightMargin = dp(c, 2);
        lp.bottomMargin = dp(c, 2);
        l.setLayoutParams(lp);
        return l;
    }

    // ---------- Animaciones ----------
    /** Entrada suave (sube y aparece), escalonada por índice. */
    static void animIn(View v, int index) {
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 18));
        v.animate().alpha(1f).translationY(0).setStartDelay(40L * index).setDuration(380)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    /** Aplica animIn a todos los hijos de un contenedor. */
    static void animChildren(ViewGroup g) {
        for (int i = 0; i < g.getChildCount(); i++) animIn(g.getChildAt(i), Math.min(i, 10));
    }

    /** Latido continuo (para puntos de estado o el SOS). */
    static ValueAnimator pulse(View v, float to, long ms) {
        ValueAnimator a = ValueAnimator.ofFloat(1f, to);
        a.setDuration(ms);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(an -> {
            float s = (float) an.getAnimatedValue();
            v.setScaleX(s);
            v.setScaleY(s);
        });
        a.start();
        return a;
    }

    /** Sacudida horizontal (código incorrecto). */
    static void shake(View v) {
        ObjectAnimator.ofFloat(v, "translationX", 0, 24, -24, 16, -16, 8, -8, 0).setDuration(420).start();
    }

    static Drawable dot(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    // ---------- Varios ----------
    static void toast(Context c, String s) {
        Toast.makeText(c, s, Toast.LENGTH_LONG).show();
    }

    static String hhmm(long t) {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(t));
    }

    static String hhmmss(long t) {
        return new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(t));
    }

    static String full(long t) {
        return new SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.getDefault()).format(new Date(t));
    }

    static int parseInt(EditText e, int def, int min, int max) {
        try {
            int v = Integer.parseInt(e.getText().toString().trim());
            return Math.max(min, Math.min(max, v));
        } catch (Exception ex) {
            return def;
        }
    }
}
