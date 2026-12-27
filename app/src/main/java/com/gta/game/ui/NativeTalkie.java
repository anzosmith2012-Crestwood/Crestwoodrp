package com.gta.game.ui;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.util.Locale;

/** Talkie-walkie compact, pose en bas de l'ecran : tous les boutons sont sur l'appareil. */
public class NativeTalkie extends View {
    public interface Callback { void onPtt(boolean down); void onFreq(int f10); void onSos(); void onClose(); }

    private static final String[] NAMES = {"POLICE", "EMS", "PRIVÉ 1", "FBI", "ARMÉE", "GOUV", "DÉPANNAGE", "PRIVÉ 2", "PRIVÉ 3"};
    private static final int[] FREQS = {9111, 1125, 4550, 9333, 9444, 9555, 1888, 4660, 4770};
    private static final String[] KEYS = {"◀ CANAL", "CANAL ▶", "✕", "▼ FRÉQ", "▲ FRÉQ", "SOS", "VOL −", "VOL +", "ON/OFF"};
    private static final float W = 600, H = 170;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Callback cb;
    private int f = 9111, channel = 0, vol = 6, pressed = -1;
    private boolean on = true, tx;

    public NativeTalkie(Context c, Callback cb) { super(c); this.cb = cb; }

    /** En bas au centre, 480 dp au plus et jamais plus de 70 % de la largeur. */
    public android.widget.FrameLayout.LayoutParams bottomParams() {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int w = Math.round(Math.min(480 * m.density, m.widthPixels * .7f));
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                w, Math.round(w * H / W), android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(4 * m.density);
        return lp;
    }

    public void sendFreq() { cb.onFreq(on ? f : 0); }

    private static RectF key(int i) {
        float x = 226 + (i % 3) * 82, y = 40 + (i / 3) * 42;
        return new RectF(x, y, x + 76, y + 36);
    }
    private static final RectF PTT = new RectF(478, 40, 590, 160);

    private void box(Canvas c, RectF r, float radius, int color) {
        p.setColor(color);
        c.drawRoundRect(r, radius, radius, p);
    }
    private void text(Canvas c, String s, float x, float y, float size, int color) {
        p.setColor(color);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        c.drawText(s, x, y, p);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.scale(getWidth() / W, getWidth() / W);
        box(c, new RectF(40, 0, 66, 50), 8, 0xFF17191C);          // antenne
        box(c, new RectF(160, 12, 190, 46), 6, 0xFF2A2D31);       // molette
        box(c, new RectF(0, 28, 600, 170), 22, 0xFF4A4E55);
        box(c, new RectF(3, 31, 597, 167), 20, 0xFF191B1F);
        box(c, new RectF(14, 44, 214, 154), 10, 0xFF07080A);
        box(c, new RectF(22, 52, 206, 146), 6, on ? 0xFF3DFA2E : 0xFF152018);
        if (on) {
            int ink = 0xFF06230A;
            text(c, channel >= 0 ? NAMES[channel] : "LIBRE", 114, 72, 15, ink);
            text(c, String.format(Locale.US, "%.1f", f / 10f), 114, 114, 38, ink);
            text(c, (tx ? "TRANSMISSION" : "En écoute") + "   VOL " + vol, 114, 137, 13, ink);
        }
        for (int i = 0; i < KEYS.length; i++) {
            RectF r = key(i);
            box(c, r, 9, i == pressed ? 0xFF55595F : i == 2 ? 0xFFC8342A : 0xFF34373D);
            text(c, KEYS[i], r.centerX(), r.centerY() + 5, 13, Color.WHITE);
        }
        box(c, PTT, 16, tx ? 0xFFC8342A : 0xFF3B414B);
        text(c, "PARLER", PTT.centerX(), PTT.centerY() + 2, 20, Color.WHITE);
        text(c, "(maintenir)", PTT.centerX(), PTT.centerY() + 22, 12, 0xFFBBBBBB);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        float x = e.getX() * W / getWidth(), y = e.getY() * W / getWidth();
        if (a == MotionEvent.ACTION_DOWN) {
            if (on && PTT.contains(x, y)) { tx = true; cb.onPtt(true); }
            else for (int i = 0; i < KEYS.length; i++) if (key(i).contains(x, y)) pressed = i;
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            int k = pressed;
            pressed = -1;
            if (tx) stop();
            else if (k >= 0 && a == MotionEvent.ACTION_UP && key(k).contains(x, y)) press(k);
        }
        invalidate();
        return true;
    }

    private void press(int k) {
        if (k == 2) { cb.onClose(); return; }
        if (k == 8) { on = !on; sendFreq(); return; }
        if (!on) return;
        if (k == 0 || k == 1) {
            channel = channel < 0 ? 0 : (channel + (k == 1 ? 1 : NAMES.length - 1)) % NAMES.length;
            f = FREQS[channel];
        } else if (k == 3 || k == 4) {
            f = Math.max(1000, Math.min(9999, f + (k == 4 ? 1 : -1)));
            channel = -1;
            for (int i = 0; i < FREQS.length; i++) if (FREQS[i] == f) channel = i;
        } else if (k == 5) { cb.onSos(); return; }
        else { vol = Math.max(0, Math.min(10, vol + (k == 7 ? 1 : -1))); return; }
        sendFreq();
    }

    public void stop() {
        if (!tx) return;
        tx = false;
        cb.onPtt(false);
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }
}
