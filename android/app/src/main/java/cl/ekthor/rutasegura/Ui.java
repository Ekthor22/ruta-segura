package cl.ekthor.rutasegura;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Pequeños ayudantes para armar pantallas por código (sin librerías). */
final class Ui {
    private Ui() {}

    static final int BLUE = 0xFF0D47A1;
    static final int GREEN = 0xFF2E7D32;
    static final int ORANGE = 0xFFEF6C00;
    static final int RED = 0xFFC62828;
    static final int GREY = 0xFF546E7A;
    static final int DARK = 0xFF263238;
    static final int TEAL = 0xFF00796B;
    static final int BG_GREEN = 0xFFE8F5E9;
    static final int BG_ORANGE = 0xFFFFF3E0;
    static final int BG_RED = 0xFFFFEBEE;
    static final int BG_GREY = 0xFFECEFF1;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static LinearLayout page(Activity a) {
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setFitsSystemWindows(true);   // Android 15+: pantalla de borde a borde
        LinearLayout root = col(a);
        int p = dp(a, 16);
        root.setPadding(p, p, p, dp(a, 40));
        sv.addView(root);
        a.setContentView(sv);
        return root;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    static TextView text(Context c, CharSequence s, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(DARK);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(c, 3), 0, dp(c, 3));
        return t;
    }

    static TextView title(Context c, String s) {
        TextView t = text(c, s, 18, true);
        t.setTextColor(BLUE);
        t.setPadding(0, dp(c, 18), 0, dp(c, 4));
        return t;
    }

    static TextView hint(Context c, String s) {
        TextView t = text(c, s, 13, false);
        t.setTextColor(GREY);
        return t;
    }

    static Button btn(Context c, String s, int color, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setBackgroundTintList(ColorStateList.valueOf(color));
        if (l != null) b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(c, 4);
        b.setLayoutParams(lp);
        return b;
    }

    static EditText edit(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine(type != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        return e;
    }

    static EditText number(Context c, String hint, int value) {
        EditText e = edit(c, hint, InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(value));
        return e;
    }

    static EditText pin(Context c, String hint) {
        EditText e = edit(c, hint, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        return e;
    }

    static void card(View v, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(v.getContext(), 12));
        v.setBackground(g);
        int p = dp(v.getContext(), 14);
        v.setPadding(p, p, p, p);
    }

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
