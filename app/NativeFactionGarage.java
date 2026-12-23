package com.gta.game.ui;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

/** Garage de faction natif, memes unites que la page (scene 1600x720, tablette 1440x670). */
public class NativeFactionGarage extends View {
    public interface Callback { void onSortir(int model); void onAnnuler(); void onClosed(); }

    private static final int ACCENT = 0xFFFFB020, VERT = 0xFF1FBF63, ROUGE = 0xFFE5383B,
            CARTE = 0xFF1F2127, BORD = 0x17FFFFFF, GRIS = 0xFF9B9EA8, BLANC = 0xFFF4F4F6;
    private static final int[] MODEL = {596, 599, 490, 523, 427, 601, 528, 497};
    private static final String[] NOM = {"Voiture de patrouille", "Police Ranger", "FBI Rancher", "Moto HPV1000",
            "Enforcer", "Camion S.W.A.T.", "FBI Truck", "H\u00e9licopt\u00e8re de police"};
    private static final String[] TYPE = {"Voiture", "Voiture", "Voiture", "Moto", "Blind\u00e9", "Blind\u00e9", "Blind\u00e9", "Air"};
    private static final int[] PLACES = {4, 4, 4, 2, 4, 2, 2, 4}, FUEL = {100, 85, 90, 70, 100, 40, 80, 100},
            ETAT = {100, 92, 100, 88, 96, 65, 90, 100};
    private static final String[] TABS = {"Tous", "Voiture", "Moto", "Blind\u00e9", "Air"};
    private final int[] dispo = {6, 3, 2, 4, 1, 0, 2, 1};

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Callback cb;
    private final Typeface bold, italic;
    private int sel, filtre;
    private long opened, picked, leaving;
    private float u, ox, oy, scroll, downY, lastY;
    private boolean dragging;

    public NativeFactionGarage(Context c, Callback cb) {
        super(c);
        this.cb = cb;
        bold = Typeface.create("sans-serif", Typeface.BOLD);
        italic = Typeface.create("sans-serif-black", Typeface.ITALIC);
    }

    public void open() {
        opened = picked = System.currentTimeMillis();
        leaving = 0;
        filtre = sel = 0;
        scroll = 0;
        invalidate();
    }

    private boolean shown(int i) { return filtre == 0 || TYPE[i].equals(TABS[filtre]); }

    private static float ease(float t) {
        t = Math.max(0, Math.min(1, t));
        return t >= 1 ? 1 : 1 - (float) Math.pow(2, -10 * t);
    }

    private void box(Canvas c, float x, float y, float w, float h, float rad, int color) {
        r.set(x, y, x + w, y + h);
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawRoundRect(r, rad, rad, p);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Typeface f, Paint.Align a) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setTypeface(f);
        p.setTextSize(size);
        p.setTextAlign(a);
        c.drawText(s, x, y, p);
    }

    private void roue(Canvas c, float x, float y, float rad, int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF15161A);
        c.drawCircle(x, y, rad, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(color);
        c.drawCircle(x, y, rad, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, rad / 3, p);
    }

    /** Silhouettes de la page (repere 160x90), placees dans le cadre donne. */
    private void vehicule(Canvas c, int i, float x, float y, float w, float h, int color) {
        float k = Math.min(w / 160, h / 90);
        c.save();
        c.translate(x + (w - 160 * k) / 2, y + (h - 90 * k) / 2);
        c.scale(k, k);
        Path a = new Path(), v = new Path();
        float rx1 = 40, rx2 = 122, ry = 63, rr = 13;
        if (TYPE[i].equals("Moto")) {
            poly(a, 52, 36, 96, 36, 86, 54, 66, 54);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(7);
            p.setColor(color);
            c.drawLines(new float[]{42, 62, 64, 40, 64, 40, 98, 40, 98, 40, 120, 62, 98, 40, 106, 22, 106, 22, 120, 22}, p);
            rx1 = 42; rx2 = 120; ry = 62; rr = 17;
        } else if (TYPE[i].equals("Blind\u00e9")) {
            poly(a, 10, 64, 10, 18, 104, 18, 104, 30, 128, 30, 148, 50, 148, 64);
            poly(v, 110, 36, 126, 36, 138, 49, 110, 49);
            v.addRect(22, 28, 52, 38, Path.Direction.CW);
            rx2 = 120; ry = 64;
        } else if (TYPE[i].equals("Air")) {
            poly(a, 50, 36, 96, 36, 130, 46, 128, 62, 100, 68, 70, 68, 46, 50, 14, 40, 14, 24, 22, 24, 32, 40, 50, 40);
            poly(v, 100, 42, 122, 56, 100, 56);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(color);
            c.drawLines(new float[]{24, 18, 156, 18, 90, 18, 90, 36, 62, 80, 132, 80, 74, 68, 74, 80, 110, 68, 110, 80}, p);
            rr = 0;
        } else {
            poly(a, 8, 62, 8, 47, 28, 42, 50, 21, 104, 21, 130, 42, 154, 47, 154, 62);
            poly(v, 54, 26, 77, 26, 77, 43, 36, 43);
            poly(v, 82, 26, 102, 26, 122, 43, 82, 43);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        c.drawPath(a, p);
        p.setColor(0xFF2A2D35);
        c.drawPath(v, p);
        if (rr > 0) { roue(c, rx1, ry, rr, color); roue(c, rx2, ry, rr, color); }
        c.restore();
    }

    private void poly(Path path, float... q) {
        path.moveTo(q[0], q[1]);
        for (int i = 2; i < q.length; i += 2) path.lineTo(q[i], q[i + 1]);
        path.close();
    }

    @Override
    protected void onDraw(Canvas c) {
        long now = System.currentTimeMillis(), t = now - opened;
        u = Math.min(getWidth() / 1600f, getHeight() / 720f);
        ox = (getWidth() - 1600 * u) / 2;
        oy = (getHeight() - 720 * u) / 2;
        float in = ease(t / 850f);
        c.save();
        c.translate(ox, oy + (1 - in) * getHeight() * 1.2f);
        c.scale(u, u);
        c.rotate(7 * (1 - in), 800, 360);

        box(c, 80, 25, 1440, 670, 46, 0xFF55585F);
        box(c, 83, 28, 1434, 664, 43, 0xFF0B0B0D);
        box(c, 120, 47, 1360, 626, 22, 0xFF141519);
        text(c, "Garage", 144, 91, 28, BLANC, italic, Paint.Align.LEFT);
        box(c, 280, 66, 86, 30, 15, ACCENT);
        text(c, "Police", 323, 87, 17, 0xFF1B1300, bold, Paint.Align.CENTER);
        box(c, 880, 59, 510, 46, 12, 0xFF0D0E11);
        for (int i = 0; i < TABS.length; i++) {
            if (i == filtre) box(c, 884 + i * 101, 63, 98, 38, 9, 0xFF32353E);
            text(c, TABS[i], 933 + i * 101, 88, 18, i == filtre ? Color.WHITE : GRIS, bold, Paint.Align.CENTER);
        }
        text(c, android.text.format.DateFormat.format("HH:mm", now).toString(), 1456, 89, 18, GRIS, bold, Paint.Align.RIGHT);
        box(c, 120, 115, 1360, 1, 0, BORD);
        box(c, 550, 115, 1, 558, 0, BORD);

        // liste
        c.save();
        c.clipRect(120, 116, 550, 673);
        float y = 129 - scroll;
        int n = 0;
        for (int i = 0; i < MODEL.length; i++) {
            if (!shown(i)) continue;
            float k = ease((t - 1100 - Math.min(n++, 8) * 65) / 600f);
            float x = 134 - 90 * (1 - k);
            box(c, x, y, 402, 94, 14, i == sel ? ACCENT : BORD);
            box(c, x + 1, y + 1, 400, 92, 13, i == sel ? 0xFF322915 : CARTE);
            vehicule(c, i, x + 8, y + 8, 124, 78, dispo[i] < 1 ? 0x59C9CCD4 : 0xFFC9CCD4);
            text(c, NOM[i], x + 146, y + 42, 19, BLANC, bold, Paint.Align.LEFT);
            text(c, TYPE[i], x + 146, y + 66, 14, GRIS, bold, Paint.Align.LEFT);
            text(c, dispo[i] < 1 ? "Sorti" : "\u00d7" + dispo[i], x + 388, y + 76, 17, dispo[i] < 1 ? ROUGE : VERT, bold, Paint.Align.RIGHT);
            y += 103;
        }
        c.restore();

        // fiche
        text(c, NOM[sel], 580, 172, 42, BLANC, italic, Paint.Align.LEFT);
        text(c, "Mod\u00e8le " + MODEL[sel] + " \u00b7 " + PLACES[sel] + " places", 1450, 172, 16, GRIS, bold, Paint.Align.RIGHT);
        float pulse = (float) Math.abs(Math.sin(now / 1528.0));
        r.set(650 - 14 * pulse, 410, 1380 + 14 * pulse, 485);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x20FFB020);
        c.drawOval(r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(0x66FFB020);
        c.drawOval(r, p);
        float a = ease((now - picked) / 850f);
        float out = leaving == 0 ? 0 : Math.min(1, (now - leaving) / 750f);
        c.save();
        c.translate(600 * (1 - a) - 1200 * out * out, 0);
        c.skew(-0.2f * (1 - a) + 0.18f * out, 0);
        if (out < 1) vehicule(c, sel, 670, 195, 690, 270, 0xFFC9CCD4);
        c.restore();

        String[] lab = {"Carburant", "\u00c9tat", "En stock"};
        String[] val = {FUEL[sel] + " %", ETAT[sel] + " %", "" + dispo[sel]};
        float[] pc = {FUEL[sel] / 100f, ETAT[sel] / 100f, Math.min(1, dispo[sel] / 6f)};
        for (int i = 0; i < 3; i++) {
            float x = 580 + i * 294;
            box(c, x, 493, 282, 68, 12, CARTE);
            text(c, lab[i], x + 16, 520, 15, GRIS, bold, Paint.Align.LEFT);
            text(c, val[i], x + 266, 520, 15, Color.WHITE, bold, Paint.Align.RIGHT);
            box(c, x + 16, 539, 250, 6, 3, 0xFF353842);
            box(c, x + 16, 539, 250 * pc[i] * ease((now - picked) / 900f), 6, 3, ACCENT);
        }
        box(c, 580, 587, 342, 66, 14, ROUGE);
        text(c, "\u2715 Annuler", 751, 629, 25, Color.WHITE, italic, Paint.Align.CENTER);
        box(c, 936, 587, 514, 66, 14, dispo[sel] < 1 ? 0xFF3A3F3C : VERT);
        text(c, "\u2713 Valider", 1193, 629, 25, dispo[sel] < 1 ? GRIS : Color.WHITE, italic, Paint.Align.CENTER);

        // confirmation
        if (leaving != 0 && now - leaving > 650) {
            float k = ease((now - leaving - 750) / 800f);
            box(c, 120, 47, 1360, 626, 22, 0xE80A0B0D);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(12);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(VERT);
            r.set(736, 196, 864, 324);
            c.drawArc(r, -90, 360 * k, false, p);
            Path check = new Path();
            check.moveTo(770, 260);
            check.lineTo(790, 280);
            check.lineTo(832, 237);
            if (k > .6f) c.drawPath(check, p);
            p.setStrokeCap(Paint.Cap.BUTT);
            text(c, "V\u00e9hicule sorti", 800, 390, 38, BLANC, italic, Paint.Align.CENTER);
            text(c, NOM[sel] + " : \u00e0 la sortie du garage.", 800, 432, 20, GRIS, bold, Paint.Align.CENTER);
        }
        // demarrage
        if (t < 1350) {
            int al = t < 1050 ? 255 : (int) (255 * (1350 - t) / 300);
            box(c, 120, 47, 1360, 626, 22, (al << 24) | 0x08080A);
            text(c, "CRESTWOOD GARAGE", 800, 355, 30, (al << 24) | 0xF4F4F6, italic, Paint.Align.CENTER);
            box(c, 680, 380, 240, 5, 2, (al << 24) | 0x2A2C33);
            box(c, 680, 380, 240 * ease((t - 100) / 900f), 5, 2, (al << 24) | 0xFFB020);
        }
        c.restore();

        if (leaving != 0 && now - leaving >= 2400) {
            leaving = 0;
            dispo[sel]--;
            cb.onSortir(MODEL[sel]);
            cb.onClosed();
            return;
        }
        postInvalidateOnAnimation();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - ox) / u, y = (e.getY() - oy) / u;
        if (leaving != 0 || System.currentTimeMillis() - opened < 1100) return true;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downY = lastY = y;
            dragging = false;
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && x < 550 && y > 115) {
            if (Math.abs(y - downY) > 12) dragging = true;
            if (dragging) {
                int count = 0;
                for (int i = 0; i < MODEL.length; i++) if (shown(i)) count++;
                scroll = Math.max(0, Math.min(Math.max(0, count * 103 + 19 - 557), scroll - (y - lastY)));
            }
            lastY = y;
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP && !dragging) {
            tap(x, y);
        }
        return true;
    }

    private void tap(float x, float y) {
        if (y >= 59 && y <= 105 && x >= 884 && x < 1389) {
            filtre = (int) ((x - 884) / 101);
            scroll = 0;
            if (!shown(sel)) for (int i = 0; i < MODEL.length; i++) if (shown(i)) { select(i); break; }
        } else if (x >= 134 && x <= 536 && y > 116) {
            float top = 129 - scroll;
            for (int i = 0; i < MODEL.length; i++) {
                if (!shown(i)) continue;
                if (y >= top && y <= top + 94 && i != sel) select(i);
                top += 103;
            }
        } else if (y >= 587 && y <= 653 && x >= 580 && x <= 922) {
            cb.onAnnuler();
            cb.onClosed();
        } else if (y >= 587 && y <= 653 && x >= 936 && x <= 1450 && dispo[sel] > 0) {
            leaving = System.currentTimeMillis();
        }
    }

    private void select(int i) {
        sel = i;
        picked = System.currentTimeMillis();
    }
}
