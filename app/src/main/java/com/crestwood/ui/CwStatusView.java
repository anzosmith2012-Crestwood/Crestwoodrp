package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import androidx.core.graphics.PathParser;

/** [Crestwood] Argent, recherche, lieu, anneaux et ID du joueur (affichage seul). */
public final class CwStatusView extends View {
    private static final String[] ICONS = {
        "M12,21.35L10.55,20.03C5.4,15.36 2,12.27 2,8.5C2,5.41 4.42,3 7.5,3C9.24,3 10.91,3.81 12,5.08C13.09,3.81 14.76,3 16.5,3C19.58,3 22,5.41 22,8.5C22,12.27 18.6,15.36 13.45,20.03L12,21.35Z",
        "M12,1L3,5V11C3,16.55 6.84,21.74 12,23C17.16,21.74 21,16.55 21,11V5L12,1Z",
        "M22 13C22 14.11 21.11 15 20 15H4C2.9 15 2 14.11 2 13S2.9 11 4 11H13L15.5 13L18 11H20C21.11 11 22 11.9 22 13M12 3C3 3 3 9 3 9H21C21 9 21 3 12 3M3 18C3 19.66 4.34 21 6 21H18C19.66 21 21 19.66 21 18V17H3V18Z",
        "M12,20A6,6 0 0,1 6,14C6,10 12,3.25 12,3.25C12,3.25 18,10 18,14A6,6 0 0,1 12,20Z"
    };
    private static final int[] COLORS = {0xFFFF4D5E, 0xFFDFE8FF, 0xFFFFB020, 0xFF3D8BFF};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path[] icons = new Path[4];
    private final float[] values = new float[4];
    private android.graphics.Typeface moneyFont;
    private int money = Integer.MIN_VALUE, id = -1, wanted;
    private String place = "";

    public CwStatusView(Context c) {
        super(c);
        for (int i = 0; i < 4; i++) icons[i] = PathParser.createPathFromPathData(ICONS[i]);
        p.setFakeBoldText(true);
    }

    public void set(float health, float armour, float hunger, float thirst, int money, int id, int wanted, String place) {
        values[0] = health; values[1] = armour; values[2] = hunger; values[3] = thirst;
        this.money = money; this.id = id; this.wanted = wanted; this.place = place == null ? "" : place;
        invalidate();
    }

    private void text(Canvas cv, String s, float x, float y, float size, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setTextSize(size);
        p.setColor(0xCC070B14);
        cv.drawText(s, x + size * .05f, y + size * .07f, p);
        p.setColor(color);
        cv.drawText(s, x, y, p);
    }

    @Override protected void onDraw(Canvas cv) {
        float u = Math.min(getWidth(), getHeight()) / 1080f, right = getWidth() - 36 * u;
        p.setTextAlign(Paint.Align.RIGHT);
        if (money != Integer.MIN_VALUE) {
            // argent : police arrondie, pastille sombre et rond vert "$"
            if (moneyFont == null) {
                try { moneyFont = android.graphics.Typeface.createFromAsset(getContext().getAssets(), "common/fonts/visby_round_cf_extra_bold.ttf"); }
                catch (RuntimeException e) { moneyFont = android.graphics.Typeface.DEFAULT_BOLD; }
            }
            android.graphics.Typeface before = p.getTypeface();
            p.setTypeface(moneyFont);
            p.setFakeBoldText(false);
            String s = String.format(java.util.Locale.US, "%,d", money).replace(',', ' ');
            p.setTextSize(52 * u);
            float w = p.measureText(s);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xD90C0E16);
            cv.drawRoundRect(right - w - 100 * u, 28 * u, right + 12 * u, 108 * u, 40 * u, 40 * u, p);
            p.setColor(0xFF2ECC71);
            cv.drawCircle(right - w - 60 * u, 68 * u, 30 * u, p);
            p.setColor(0xFFFFFFFF);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(40 * u);
            cv.drawText("$", right - w - 60 * u, 82 * u, p);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTextSize(52 * u);
            cv.drawText(s, right - 6 * u, 87 * u, p);
            p.setTypeface(before);
            p.setFakeBoldText(true);
        }
        if (wanted > 0) text(cv, new String(new char[Math.min(6, wanted)]).replace('\0', '\u2605'), right, 250 * u, 36 * u, 0xFFFFB020);
        if (id >= 0) text(cv, "ID " + id, right, getHeight() - 30 * u, 28 * u, 0xFFFFFFFF);
        for (int i = 0; i < 4; i++) {
            float x = (70 + i * 88) * u, y = getHeight() - 76 * u, r = 34 * u, s = 36 * u / 24f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xCC070B14);
            cv.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(7 * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0x2EFFFFFF);
            cv.drawCircle(x, y, r, p);
            p.setColor(COLORS[i]);
            cv.drawArc(x - r, y - r, x + r, y + r, -90, 3.6f * Math.max(0, Math.min(100, values[i])), false, p);
            p.setStyle(Paint.Style.FILL);
            cv.save();
            cv.translate(x - 12 * s, y - 12 * s);
            cv.scale(s, s);
            cv.drawPath(icons[i], p);
            cv.restore();
        }
    }
}
