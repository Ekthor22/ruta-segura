package cl.ekthor.rutasegura;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Botón SOS circular: se mantiene presionado ~1,6 s mientras un anillo blanco se completa.
 * Al completarse vibra y dispara el SOS. Soltarlo antes lo cancela (evita envíos por accidente).
 */
public class SosButton extends View {

    interface Listener {
        void onFire();
        void onTap();
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint inner = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();

    private float progress = 0f;
    private float haloPhase = 0f;
    private boolean fired;
    private long downAt;
    private ValueAnimator hold, haloAnim;
    private Listener listener;

    public SosButton(Context c) {
        super(c);
        fill.setColor(Ui.RED);
        inner.setColor(0xFFB91C1C);
        halo.setColor(Ui.RED);
        ring.setColor(Color.WHITE);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeWidth(Ui.dp(c, 7));
        track.setColor(0x40FFFFFF);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(Ui.dp(c, 7));
        big.setColor(Color.WHITE);
        big.setTextAlign(Paint.Align.CENTER);
        big.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        big.setTextSize(Ui.dp(c, 44));
        small.setColor(0xE6FFFFFF);
        small.setTextAlign(Paint.Align.CENTER);
        small.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        small.setTextSize(Ui.dp(c, 12));
        setClickable(true);
        setContentDescription("Botón SOS. Mantén presionado para pedir ayuda.");
    }

    void setListener(Listener l) { this.listener = l; }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        haloAnim = ValueAnimator.ofFloat(0f, 1f);
        haloAnim.setDuration(1800);
        haloAnim.setRepeatCount(ValueAnimator.INFINITE);
        haloAnim.setInterpolator(new LinearInterpolator());
        haloAnim.addUpdateListener(a -> { haloPhase = (float) a.getAnimatedValue(); invalidate(); });
        haloAnim.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (haloAnim != null) haloAnim.cancel();
        if (hold != null) hold.cancel();
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int w, int h) {
        int size = Ui.dp(getContext(), 200);
        setMeasuredDimension(resolveSize(size, w), resolveSize(size, h));
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f - Ui.dp(getContext(), 20);
        // Halo que late
        halo.setAlpha((int) (90 * (1f - haloPhase)));
        cv.drawCircle(cx, cy, r + Ui.dp(getContext(), 18) * haloPhase, halo);
        // Cuerpo
        cv.drawCircle(cx, cy, r, fill);
        cv.drawCircle(cx, cy, r * 0.78f, inner);
        // Anillo de progreso
        float rr = r - Ui.dp(getContext(), 9);
        arc.set(cx - rr, cy - rr, cx + rr, cy + rr);
        cv.drawCircle(cx, cy, rr, track);
        if (progress > 0) cv.drawArc(arc, -90, 360f * progress, false, ring);
        // Texto
        cv.drawText("SOS", cx, cy + Ui.dp(getContext(), 12), big);
        String sub = progress > 0 ? "Suelta para cancelar" : "Mantén presionado";
        cv.drawText(sub, cx, cy + Ui.dp(getContext(), 36), small);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                fired = false;
                downAt = System.currentTimeMillis();
                animate().scaleX(0.95f).scaleY(0.95f).setDuration(120).start();
                hold = ValueAnimator.ofFloat(0f, 1f);
                hold.setDuration(1600);
                hold.setInterpolator(new LinearInterpolator());
                hold.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
                hold.addListener(new AnimatorListenerAdapter() {
                    private boolean cancelled;
                    @Override public void onAnimationCancel(Animator a) { cancelled = true; }
                    @Override public void onAnimationEnd(Animator a) {
                        if (cancelled) return;
                        fired = true;
                        vibrate();
                        progress = 0f;
                        invalidate();
                        animate().scaleX(1f).scaleY(1f).setDuration(200).start();
                        if (listener != null) listener.onFire();
                    }
                });
                hold.start();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1f).scaleY(1f).setDuration(200).start();
                if (hold != null && hold.isRunning()) hold.cancel();
                if (!fired) {
                    ValueAnimator back = ValueAnimator.ofFloat(progress, 0f);
                    back.setDuration(220);
                    back.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
                    back.start();
                    if (System.currentTimeMillis() - downAt < 350 && listener != null) listener.onTap();
                }
                return true;
            default:
                return true;
        }
    }

    private void vibrate() {
        try {
            Vibrator v = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 120, 80, 260}, -1));
        } catch (Exception ignored) {}
    }
}
