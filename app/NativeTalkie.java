package com.gta.game.ui;

import android.content.Context;
import android.graphics.*;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.view.MotionEvent;
import android.view.View;

import java.util.Locale;

/** Talkie-walkie natif : memes coordonnees que la page (viewBox 300x660 + bouton PTT). */
public class NativeTalkie extends View {
    public interface Callback { void onPtt(boolean down); void onFreq(int f10); void onSos(); void onClose(); }

    // x, y, largeur, ligne de base du texte
    private static final float[][] KEYS = {
            {48, 375, 60, 397}, {120, 388, 60, 410}, {192, 375, 60, 397},
            {48, 424, 60, 440}, {120, 436, 60, 452}, {192, 424, 60, 440},
            {62, 474, 50, 496}, {125, 486, 50, 508}, {188, 474, 50, 496}};
    private static final String[] TOP = {"POLICE", "EMS", "PRIV\u00c9", "\u25bc", "\u23fb", "\u25b2", "VOL \u2212", "SOS", "VOL +"};
    private static final String[] SUB = {null, null, null, "FR\u00c9Q", "ON/OFF", "FR\u00c9Q", null, null, null};
    private static final String[] CH = {"POLICE", "EMS", "PRIV\u00c9"};
    private static final float[] FQ = {911.1f, 112.5f, 455.0f};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path antenna = new Path(), body = new Path(), face = new Path();
    private final Callback cb;
    private final Typeface font;
    private final float d;
    private float freq = 911.1f, s, ox, oy;
    private int vol = 6, pressed = -1;
    private boolean on = true, tx;
    private String msg = "En \u00e9coute";

    public NativeTalkie(Context c, Callback cb) {
        super(c);
        this.cb = cb;
        d = getResources().getDisplayMetrics().density;
        setLayerType(LAYER_TYPE_SOFTWARE, null); // ombres et halos identiques a la page
        Typeface f = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        int id = getResources().getIdentifier("chakrapetch_bold", "font", c.getPackageName());
        if (id != 0) f = getResources().getFont(id);
        font = f;

        antenna.moveTo(52, 220); antenna.lineTo(55, 22); antenna.quadTo(56, 6, 76, 6);
        antenna.quadTo(96, 6, 97, 22); antenna.lineTo(106, 220); antenna.close();

        body.moveTo(30, 250); body.quadTo(35, 218, 75, 216); body.lineTo(235, 216);
        body.quadTo(270, 220, 272, 258); body.lineTo(260, 420); body.lineTo(265, 615);
        body.quadTo(262, 645, 230, 650); body.lineTo(70, 650); body.quadTo(38, 645, 35, 615);
        body.lineTo(40, 420); body.close();

        face.moveTo(54, 250); face.quadTo(150, 232, 246, 250); face.lineTo(238, 340);
        face.quadTo(200, 372, 150, 372); face.quadTo(100, 372, 62, 340); face.close();
    }

    private static final float TOP_Y = 130, H = 598; // haut de l'antenne hors cadre

    private float scale() {
        return Math.min(320 * d / 300f, (getResources().getDisplayMetrics().heightPixels - 16 * d) / H);
    }

    /** Colle a droite de l'ecran : le reste du jeu reste visible et jouable. */
    public android.widget.FrameLayout.LayoutParams sideParams() {
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                Math.round(300 * scale()), Math.round(H * scale()),
                android.view.Gravity.END | android.view.Gravity.CENTER_VERTICAL);
        lp.setMarginEnd(Math.round(24 * d));
        return lp;
    }

    /** Glisse depuis la droite et annonce la frequence au serveur. */
    public void enter() {
        setTranslationX(340 * d);
        animate().translationX(0).setDuration(320)
                .setInterpolator(new android.view.animation.OvershootInterpolator(0.8f)).start();
        sendFreq();
    }

    private void sendFreq() { cb.onFreq(on ? Math.round(freq * 10) : 0); }

    @Override
    protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        p.clearShadowLayer();
        s = scale();
        ox = 0;
        oy = -TOP_Y * s;
        c.save();
        c.translate(ox, oy);
        c.scale(s, s);
        text(c, "\u2715", 284, 165, 26, 0xFFEEEEEE, Paint.Align.CENTER);

        metal(c, antenna, 52, 106);
        for (int y = 185; y <= 217; y += 8) box(c, 54, y, 51, 2, 0, Color.BLACK);
        r.set(205, 155, 255, 225);
        p.setShader(metalShader(205, 255));
        c.drawRoundRect(r, 12, 12, p);
        p.setShader(null);
        for (int x = 211; x <= 251; x += 8) box(c, x, 160, 2, 40, 0, Color.BLACK);
        r.set(20, 300, 40, 400);
        p.setShader(metalShader(20, 40));
        c.drawRoundRect(r, 6, 6, p);
        p.setShader(null);

        p.setShadowLayer(18 * d, 0, 22 * d, 0xAA000000);
        metal(c, body, 30, 272);
        p.clearShadowLayer();
        line(2, 0xFF44474D);
        c.drawPath(body, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF07080A);
        c.drawPath(face, p);
        line(1, 0xFF3A3D42);
        c.drawPath(face, p);

        // ecran
        if (on) p.setShadowLayer(6 * s, 0, 0, 0x903DFA2E);
        box(c, 76, 262, 148, 86, 6, on ? 0xFF3DFA2E : 0xFF152018);
        p.clearShadowLayer();
        if (on) {
            String name = "LIBRE";
            for (int i = 0; i < FQ.length; i++) if (Math.abs(FQ[i] - freq) < .01f) name = CH[i];
            int ink = 0xFF06230A;
            text(c, name, 84, 279, 12, ink, Paint.Align.LEFT);
            text(c, "\u25ae\u25ae\u25ae", 216, 279, 11, ink, Paint.Align.RIGHT);
            text(c, String.format(Locale.US, "%.1f", freq), 150, 313, 33, ink, Paint.Align.CENTER);
            text(c, msg, 84, 338, 11, ink, Paint.Align.LEFT);
            text(c, "VOL " + vol, 216, 338, 11, ink, Paint.Align.RIGHT);
        }

        // voyant
        if (tx) p.setShadowLayer(6 * s, 0, 0, 0xFFFF3333);
        p.setStyle(Paint.Style.FILL);
        p.setColor(tx ? 0xFFFF3B2F : 0xFF222222);
        c.drawCircle(150, 232, 5, p);
        p.clearShadowLayer();

        // haut-parleur
        for (int row = 0; row < 8; row++)
            for (int col = 0; col < 9; col++) {
                float x = (row % 2 == 0 ? 78 : 86) + col * 16, y = 532 + row * 11;
                box(c, x, y, 9, 5, 2.5f, 0xFF030304);
                line(1, 0xFF2C2F33);
                c.drawRoundRect(r, 2.5f, 2.5f, p);
            }

        for (int i = 0; i < KEYS.length; i++) {
            float[] k = KEYS[i];
            c.save();
            if (i == pressed) c.translate(0, 2);
            r.set(k[0], k[1], k[0] + k[2], k[1] + 34);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.BLACK);
            p.setShader(new LinearGradient(0, k[1], 0, k[1] + 34, 0xFF35383D, 0xFF121316, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, 10, 10, p);
            p.setShader(null);
            line(2, Color.BLACK);
            c.drawRoundRect(r, 10, 10, p);
            float cx = k[0] + k[2] / 2;
            text(c, TOP[i], cx, k[3], 12, 0xFFEEEEEE, Paint.Align.CENTER);
            if (SUB[i] != null) text(c, SUB[i], cx, k[3] + 12, 11, 0xFFEEEEEE, Paint.Align.CENTER);
            c.restore();
        }

        // bouton "Maintenir pour parler"
        float top = 673 + (tx ? 3 : 0);
        box(c, 0, 677, 300, 51, 13, Color.BLACK);
        r.set(0, top, 300, top + 51);
        p.setColor(tx ? 0xFFC8342A : Color.BLACK);
        if (!tx) p.setShader(new LinearGradient(0, top, 0, top + 51, 0xFF3B414B, 0xFF181B20, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 13, 13, p);
        p.setShader(null);
        text(c, "Maintenir pour parler", 150, top + 31, 16, Color.WHITE, Paint.Align.CENTER);
        c.restore();
    }

    private Shader metalShader(float left, float right) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.BLACK);
        return new LinearGradient(left, 0, right, 0,
                new int[]{0xFF0B0C0E, 0xFF3B3E43, 0xFF1C1E21, 0xFF151618, 0xFF383A3F},
                new float[]{0f, .18f, .45f, .85f, 1f}, Shader.TileMode.CLAMP);
    }

    private void metal(Canvas c, Path path, float left, float right) {
        p.setShader(metalShader(left, right));
        c.drawPath(path, p);
        p.setShader(null);
    }

    private void box(Canvas c, float x, float y, float w, float h, float radius, int color) {
        r.set(x, y, x + w, y + h);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawRoundRect(r, radius, radius, p);
    }

    private void line(float width, int color) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(width);
        p.setColor(color);
    }

    private void text(Canvas c, String t, float x, float y, float size, int color, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setTypeface(font);
        p.setTextSize(size);
        p.setTextAlign(align);
        c.drawText(t, x, y, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            float x = (e.getX() - ox) / s, y = (e.getY() - oy) / s;
            if (x > 262 && y < 195) { stop(); cb.onClose(); return true; }
            if (x >= 0 && x <= 300 && y >= 673 && y <= 728) talk();
            else for (int i = 0; i < KEYS.length; i++) {
                float[] k = KEYS[i];
                if (x >= k[0] && x <= k[0] + k[2] && y >= k[1] && y <= k[1] + 34) pressed = i;
            }
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            int key = pressed;
            pressed = -1;
            if (tx) stop();
            else if (key >= 0 && action == MotionEvent.ACTION_UP) press(key);
            invalidate();
        }
        return true; // rien ne passe au jeu derriere
    }

    private void press(int key) {
        if (key == 4) { on = !on; stop(); }
        else if (!on) return;
        else if (key == 5) freq = Math.min(999.9f, Math.round(freq * 10 + 1) / 10f);
        else if (key == 3) freq = Math.max(100f, Math.round(freq * 10 - 1) / 10f);
        else if (key == 8) vol = Math.min(10, vol + 1);
        else if (key == 6) vol = Math.max(0, vol - 1);
        else if (key < 3) freq = FQ[key];
        msg = key == 7 ? "SOS envoy\u00e9" : "En \u00e9coute";
        if (key == 7) cb.onSos();
        if (key != 7) sendFreq();
        beep(key == 7 ? 1400 : 880);
    }

    private void talk() {
        if (!on || tx) return;
        tx = true;
        msg = "Transmission\u2026";
        beep(1200);
        cb.onPtt(true);
    }

    private void stop() {
        if (!tx) return;
        tx = false;
        cb.onPtt(false);
        msg = "En \u00e9coute";
        beep(600);
        invalidate();
    }

    /** Signal carre de 150 ms avec decroissance, comme la page. */
    private void beep(int hz) {
        if (vol == 0) return;
        short[] pcm = new short[22050 * 15 / 100];
        double start = vol / 30.0;
        for (int i = 0; i < pcm.length; i++) {
            double gain = start * Math.pow(.001 / start, Math.min(1.0, i / (22050 * .14)));
            pcm[i] = (short) (((i * hz * 2 / 22050) % 2 == 0 ? gain : -gain) * 32767);
        }
        try {
            final AudioTrack t = new AudioTrack(
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build(),
                    new AudioFormat.Builder().setSampleRate(22050).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    pcm.length * 2, AudioTrack.MODE_STATIC, 0);
            t.write(pcm, 0, pcm.length);
            t.play();
            postDelayed(t::release, 250);
        } catch (Exception ignored) { }
    }
}
