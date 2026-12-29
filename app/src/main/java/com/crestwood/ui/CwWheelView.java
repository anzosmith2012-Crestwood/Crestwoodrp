package com.crestwood.ui;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.core.graphics.PathParser;

/** [Crestwood] Menu rotatif natif unique : 6 secteurs, sous-menus Vehicule / Gang / Plus. */
public final class CwWheelView extends View {
    public interface Listener { void onAction(String action); }

    private static final String[] ICONS = {
        "M5,1C5,3.7 6.56,6.16 9,7.32V22H11V15H13V22H15V7.31C17.44,6.16 19,3.7 19,1H17A5,5 0 0,1 12,6A5,5 0 0,1 7,1M12,1C10.89,1 10,1.89 10,3C10,4.11 10.89,5 12,5C13.11,5 14,4.11 14,3C14,1.89 13.11,1 12,1Z",
        "M16,5V4A2,2 0 0,0 14,2H10A2,2 0 0,0 8,4V5A4,4 0 0,0 4,9V20A2,2 0 0,0 6,22H18A2,2 0 0,0 20,20V9A4,4 0 0,0 16,5M10,4H14V5H10V4M12,9L14,11L12,13L10,11L12,9M18,16H9V18H8V16H6V15H18V16Z",
        "M17,19H7V5H17M17,1H7C5.89,1 5,1.89 5,3V21A2,2 0 0,0 7,23H17A2,2 0 0,0 19,21V3C19,1.89 18.1,1 17,1Z",
        "M2,3H22C23.05,3 24,3.95 24,5V19C24,20.05 23.05,21 22,21H2C0.95,21 0,20.05 0,19V5C0,3.95 0.95,3 2,3M14,6V7H22V6H14M14,8V9H21.5L22,9V8H14M14,10V11H21V10H14M8,13.91C6,13.91 2,15 2,17V18H14V17C14,15 10,13.91 8,13.91M8,6A3,3 0 0,0 5,9A3,3 0 0,0 8,12A3,3 0 0,0 11,9A3,3 0 0,0 8,6Z",
        "M5,11L6.5,6.5H17.5L19,11M17.5,16A1.5,1.5 0 0,1 16,14.5A1.5,1.5 0 0,1 17.5,13A1.5,1.5 0 0,1 19,14.5A1.5,1.5 0 0,1 17.5,16M6.5,16A1.5,1.5 0 0,1 5,14.5A1.5,1.5 0 0,1 6.5,13A1.5,1.5 0 0,1 8,14.5A1.5,1.5 0 0,1 6.5,16M18.92,6C18.72,5.42 18.16,5 17.5,5H6.5C5.84,5 5.28,5.42 5.08,6L3,12V20A1,1 0 0,0 4,21H5A1,1 0 0,0 6,20V19H18V20A1,1 0 0,0 19,21H20A1,1 0 0,0 21,20V12L18.92,6Z",
        "M12,5.5A3.5,3.5 0 0,1 15.5,9A3.5,3.5 0 0,1 12,12.5A3.5,3.5 0 0,1 8.5,9A3.5,3.5 0 0,1 12,5.5M5,8C5.56,8 6.08,8.15 6.53,8.42C6.38,9.85 6.8,11.27 7.66,12.38C7.16,13.34 6.16,14 5,14A3,3 0 0,1 2,11A3,3 0 0,1 5,8M19,8A3,3 0 0,1 22,11A3,3 0 0,1 19,14C17.84,14 16.84,13.34 16.34,12.38C17.2,11.27 17.62,9.85 17.47,8.42C17.92,8.15 18.44,8 19,8M5.5,18.25C5.5,16.18 8.41,14.5 12,14.5C15.59,14.5 18.5,16.18 18.5,18.25V20H5.5V18.25M0,20V18.5C0,17.11 1.89,15.94 4.45,15.6C3.86,16.28 3.5,17.22 3.5,18.25V20H0M24,20H20.5V18.25C20.5,17.22 20.14,16.28 19.55,15.6C22.11,15.94 24,17.11 24,18.5V20Z"
    };
    // {libelle, action} ; ">n" ouvre le sous-menu n
    private static final String[][][] MENUS = {
        {{"Animations","anims"},{"Inventaire","inventory"},{"Téléphone","phone"},{"Papiers","papers"},{"Véhicule",">1"},{"Gang",">2"}},
        {{"Commandes","cmd:/vmenu"},{"Garage","garage"},{"Ceinture","cmd:/ceinture"},{"Location","cmd:/rendrelocation"},{"Course","cmd:/course"},{"Carte","map"}},
        {{"Mon gang","cmd:/gang"},{"MDT","term"},{"Vestiaire","cmd:/vestiaire"},{"Arsenal","cmd:/arsenal"},{"Véhicules","cmd:/gfaction"},{"Talkie","cmd:/talkie"}},
        {{"Tenue","clothes"},{"Emploi","jobs"},{"Boutique","store"},{"Aide","cmd:/aide"},{"Staff","report"},{"Réglages","settings"}}
    };

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Listener listener;
    private final String allowed;
    private int menu = 0, pressed = -2;

    private CwWheelView(Context c, String allowed, Listener l) { super(c); this.allowed = "," + allowed + ","; this.listener = l; }

    public static void show(Activity a, String allowed, Listener l) {
        ViewGroup root = (ViewGroup) a.findViewById(android.R.id.content);
        if (root.findViewWithTag("cwWheel") != null) return;
        CwWheelView v = new CwWheelView(a, allowed, l);
        v.setTag("cwWheel");
        root.addView(v, new ViewGroup.LayoutParams(-1, -1));
    }

    private void close() { ViewGroup g = (ViewGroup) getParent(); if (g != null) g.removeView(this); }

    private float unit() { return Math.min(getWidth(), getHeight()) / 1080f; }

    @Override protected void onDraw(Canvas cv) {
        float u = unit(), cx = getWidth() / 2f, cy = getHeight() / 2f, R = 390 * u, r = 160 * u;
        cv.drawColor(0x99070B14);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        for (int i = 0; i < 6; i++) {
            float a = -90 + i * 60;
            path.reset();
            path.arcTo(new RectF(cx - R, cy - R, cx + R, cy + R), a - 29, 58, true);
            path.arcTo(new RectF(cx - r, cy - r, cx + r, cy + r), a + 27, -54);
            path.close();
            p.setColor(pressed == i ? 0xFF2F6BFF : 0xE6070B14);
            cv.drawPath(path, p);
            float x = cx + (float) Math.cos(Math.toRadians(a)) * 275 * u, y = cy + (float) Math.sin(Math.toRadians(a)) * 275 * u;
            p.setColor(0xFFFFFFFF);
            p.setTextSize(30 * u);
            if (menu == 0) {
                cv.save();
                cv.translate(x - 36 * u, y - 60 * u);
                cv.scale(3 * u, 3 * u);
                cv.drawPath(PathParser.createPathFromPathData(ICONS[i]), p);
                cv.restore();
                cv.drawText(MENUS[menu][i][0], x, y + 52 * u, p);
            } else cv.drawText(MENUS[menu][i][0], x, y + 10 * u, p);
        }
        p.setColor(0xFF070B14);
        cv.drawCircle(cx, cy, 128 * u, p);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(40 * u);
        cv.drawText(menu == 0 ? "Plus" : "Retour", cx, cy - 4 * u, p);
        p.setTextSize(24 * u);
        p.setColor(0xFFB9C4DC);
        cv.drawText("toucher à côté : fermer", cx, cy + 40 * u, p);
    }

    /** -1 = centre, 0..5 = secteur, -2 = dehors */
    private int hit(float x, float y) {
        float u = unit(), dx = x - getWidth() / 2f, dy = y - getHeight() / 2f, d = (float) Math.hypot(dx, dy);
        if (d <= 140 * u) return -1;
        if (d > 400 * u) return -2;
        double a = (Math.toDegrees(Math.atan2(dy, dx)) + 90 + 30 + 360) % 360;
        return (int) (a / 60);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int h = hit(e.getX(), e.getY());
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { pressed = h; invalidate(); return true; }
        if (e.getActionMasked() != MotionEvent.ACTION_UP) return true;
        boolean same = h == pressed;
        pressed = -2;
        invalidate();
        if (!same) return true;
        if (h == -2) { close(); return true; }
        if (h == -1) { menu = menu == 0 ? 3 : 0; return true; }
        String act = MENUS[menu][h][1];
        if (act.startsWith(">")) { menu = act.charAt(1) - '0'; return true; }
        if (act.equals("term")) {
            act = null;
            for (String t : new String[]{"mdt", "ems", "fbi", "armee", "gouvernement"})
                if (allowed.contains("," + t + ",")) { act = "cmd:/" + t; break; }
        }
        close();
        if (act != null) listener.onAction(act);
        return true;
    }
}
