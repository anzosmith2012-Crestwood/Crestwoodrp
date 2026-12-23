package com.gta.game.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

import org.json.JSONObject;

/** Petit bouton carre anime des jobs : apparition, halo, progression, gain qui s'envole. */
public class NativeJobSquare extends View {
    public interface Callback { void onTap(); }

    private static final int[] COLORS = {0xFFFFA63D, 0xFFFFD93D, 0xFF5BD66F, 0xFF55C2FF};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path path = new Path();
    private final Callback callback;
    private final float d;
    private int type;
    private String label = "";
    private float pulse, progress, gain = 1f;
    private int pay;
    private long waitUntil;
    private boolean busy, shown;
    private ValueAnimator idle, work, fly;

    public NativeJobSquare(Context context, Callback callback) {
        super(context);
        this.callback = callback;
        d = getResources().getDisplayMetrics().density;
        setVisibility(GONE);
    }

    public void update(JSONObject o) {
        if (o.has("work")) { startWork(o.optInt("work", 3000)); return; }
        if (o.has("done")) {
            busy = false;
            progress = 0f;
            pay = o.optInt("pay", 0);
            waitUntil = System.currentTimeMillis() + o.optInt("wait", 0) * 1000L;
            fly = animate(0f, 1f, 1100, v -> gain = v);
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            return;
        }
        if (o.optInt("show", 0) == 0) { hide(); return; }
        type = Math.max(0, Math.min(COLORS.length - 1, o.optInt("t", 0)));
        label = o.optString("label", "");
        waitUntil = System.currentTimeMillis() + o.optInt("wait", 0) * 1000L;
        show();
    }

    private interface Step { void set(float v); }

    private ValueAnimator animate(float from, float to, long ms, Step step) {
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(ms);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(x -> { step.set((float) x.getAnimatedValue()); invalidate(); });
        a.start();
        return a;
    }

    private void show() {
        animate().cancel();
        shown = true;
        busy = false;
        progress = 0f;
        gain = 1f;
        setVisibility(VISIBLE);
        setAlpha(0f);
        setScaleX(0.3f);
        setScaleY(0.3f);
        animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new OvershootInterpolator(2.2f)).start();
        if (idle == null) {
            idle = animate(0f, 1f, 1300, v -> pulse = v);
            idle.setRepeatCount(ValueAnimator.INFINITE);
        }
    }

    private void hide() {
        if (!shown) return;
        shown = false;
        if (work != null) work.cancel();
        animate().cancel();
        animate().alpha(0f).scaleX(0.5f).scaleY(0.5f).setDuration(180).withEndAction(() -> {
            if (shown) return;
            setVisibility(GONE);
            if (idle != null) { idle.cancel(); idle = null; }
        }).start();
    }

    private void startWork(int ms) {
        busy = true;
        if (work != null) work.cancel();
        work = animate(0f, 1f, Math.max(500, ms), v -> progress = v);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        boolean inside = e.getY() >= 34 * d && e.getY() <= 104 * d;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!inside || !shown) return false;
                animate().scaleX(0.86f).scaleY(0.86f).setDuration(80).start();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                animate().scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(new OvershootInterpolator(3f)).start();
                if (e.getActionMasked() == MotionEvent.ACTION_UP && inside && !busy
                        && System.currentTimeMillis() >= waitUntil) {
                    busy = true; // evite le double tap
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    callback.onTap();
                    postDelayed(() -> { if (work == null || !work.isRunning()) busy = false; }, 1500);
                }
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = 68 * d, h = 28 * d;
        int color = COLORS[type];
        long left = (waitUntil - System.currentTimeMillis() + 999) / 1000;
        boolean waiting = left > 0 && !busy;

        // halo qui respire
        if (!busy && !waiting) {
            float g = h + pulse * 10 * d;
            box.set(cx - g, cy - g, cx + g, cy + g);
            stroke(2 * d, (color & 0x00FFFFFF) | ((int) ((1f - pulse) * 190) << 24));
            c.drawRoundRect(box, 16 * d, 16 * d, paint);
        }
        box.set(cx - h, cy - h, cx + h, cy + h);
        fill(0xE614161C);
        c.drawRoundRect(box, 14 * d, 14 * d, paint);
        stroke(2 * d, waiting ? 0xFF555B66 : color);
        c.drawRoundRect(box, 14 * d, 14 * d, paint);

        if (busy && progress > 0f) {
            float g = h + 5 * d;
            box.set(cx - g, cy - g, cx + g, cy + g);
            stroke(4 * d, color);
            c.drawArc(box, -90, 360 * progress, false, paint);
        }

        if (waiting) {
            text(c, left + "s", cx, cy + 6 * d, 17 * d, 0xFF9AA3B2);
        } else {
            c.save();
            c.translate(cx, cy - 6 * d);
            if (busy) c.rotate((float) Math.sin(progress * 50) * 18);
            drawIcon(c, color);
            c.restore();
            text(c, label, cx, cy + 21 * d, 9.5f * d, 0xFFFFFFFF);
        }
        if (waiting && shown) postInvalidateDelayed(250);

        if (gain < 1f) {
            int alpha = (int) (255 * Math.min(1f, (1f - gain) * 2.5f));
            text(c, "+" + pay + " $", cx, 34 * d - gain * 24 * d, 17 * d, (alpha << 24) | 0x6BE584);
        }
    }

    private void drawIcon(Canvas c, int color) {
        path.reset();
        stroke(3 * d, color);
        if (type == 0) {            // pioche
            path.moveTo(-11 * d, -5 * d);
            path.quadTo(0, -15 * d, 11 * d, -5 * d);
            path.moveTo(0, -10 * d);
            path.lineTo(0, 11 * d);
        } else if (type == 1) {     // eclair
            fill(color);
            path.moveTo(3 * d, -13 * d);
            path.lineTo(-8 * d, 2 * d);
            path.lineTo(0, 2 * d);
            path.lineTo(-3 * d, 13 * d);
            path.lineTo(8 * d, -3 * d);
            path.lineTo(0, -3 * d);
            path.close();
        } else if (type == 2) {     // feuille
            path.moveTo(-9 * d, 10 * d);
            path.quadTo(-12 * d, -12 * d, 11 * d, -11 * d);
            path.quadTo(12 * d, 10 * d, -9 * d, 10 * d);
            path.lineTo(5 * d, -5 * d);
        } else {                    // ecrou
            for (int i = 0; i < 6; i++) {
                double a = Math.PI / 3 * i;
                float x = (float) Math.cos(a) * 12 * d, y = (float) Math.sin(a) * 12 * d;
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            path.addCircle(0, 0, 4 * d, Path.Direction.CW);
        }
        c.drawPath(path, paint);
    }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private void stroke(float width, int color) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(width);
        paint.setColor(color);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color) {
        fill(color);
        paint.setTextSize(size);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setFakeBoldText(true);
        c.drawText(s, x, y, paint);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (idle != null) idle.cancel();
        if (work != null) work.cancel();
        if (fly != null) fly.cancel();
        idle = null;
        super.onDetachedFromWindow();
    }
}
