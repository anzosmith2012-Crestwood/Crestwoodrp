package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import androidx.core.graphics.PathParser;

/** [Crestwood] Boutons et joystick natifs (une vue par bouton : le multi-touch est gere par Android). */
public final class CwControls {
    public interface Listener {
        void onKey(String control, boolean pressed);
        void onStick(int x, int y, boolean active);
    }

    private static final String[] ICONS = {
        "M19,16V6H22V16H19M12,4C8,4 7,4 7,4C7,4 2,4 2,8V14C2,15.77 3,16.76 4.07,17.31C4.4,15.43 6.03,14 8,14H11V16H8A2,2 0 0,0 6,18C6,19.11 6.9,20 8,20H13C17,20 17,16 17,16V6C17,6 16,4 12,4Z",
        "M3.05,13H1V11H3.05C3.5,6.83 6.83,3.5 11,3.05V1H13V3.05C17.17,3.5 20.5,6.83 20.95,11H23V13H20.95C20.5,17.17 17.17,20.5 13,20.95V23H11V20.95C6.83,20.5 3.5,17.17 3.05,13M12,5A7,7 0 0,0 5,12A7,7 0 0,0 12,19A7,7 0 0,0 19,12A7,7 0 0,0 12,5Z",
        "M15,20H9V12H4.16L12,4.16L19.84,12H15V20Z",
        "M9,4H15V12H19.84L12,19.84L4.16,12H9V4Z",
        "M16.5,5.5A2,2 0 0,0 18.5,3.5A2,2 0 0,0 16.5,1.5A2,2 0 0,0 14.5,3.5A2,2 0 0,0 16.5,5.5M12.9,19.4L13.9,15L16,17V23H18V15.5L15.9,13.5L16.5,10.5C17.89,12.09 19.89,13 22,13V11C20.24,11.03 18.6,10.11 17.7,8.6L16.7,7C16.34,6.4 15.7,6 15,6C14.7,6 14.5,6.1 14.2,6.1L9,8.3V13H11V9.6L12.8,8.9L11.2,17L6.3,16L5.9,18L12.9,19.4M4,9A1,1 0 0,1 3,8A1,1 0 0,1 4,7H7V9H4M5,5A1,1 0 0,1 4,4A1,1 0 0,1 5,3H10V5H5M3,13A1,1 0 0,1 2,12A1,1 0 0,1 3,11H7V13H3Z",
        "M21,9L17,5V8H10V10H17V13M7,11L3,15L7,19V16H14V14H7V11Z",
        "M5,11L6.5,6.5H17.5L19,11M17.5,16A1.5,1.5 0 0,1 16,14.5A1.5,1.5 0 0,1 17.5,13A1.5,1.5 0 0,1 19,14.5A1.5,1.5 0 0,1 17.5,16M6.5,16A1.5,1.5 0 0,1 5,14.5A1.5,1.5 0 0,1 6.5,13A1.5,1.5 0 0,1 8,14.5A1.5,1.5 0 0,1 6.5,16M18.92,6C18.72,5.42 18.16,5 17.5,5H6.5C5.84,5 5.28,5.42 5.08,6L3,12V20A1,1 0 0,0 4,21H5A1,1 0 0,0 6,20V19H18V20A1,1 0 0,0 19,21H20A1,1 0 0,0 21,20V12L18.92,6Z",
        "M19,14H16V16H19V14M22,21H3V11L11,3H21A1,1 0 0,1 22,4V21M11.83,5L5.83,11H20V5H11.83Z",
        "M20,9V15H12V19.84L4.16,12L12,4.16V9H20Z",
        "M4,15V9H12V4.16L19.84,12L12,19.84V15H4Z",
        "M12,16A3,3 0 0,1 9,13C9,11.88 9.61,10.9 10.5,10.39L20.21,4.77L14.68,14.35C14.18,15.33 13.17,16 12,16M12,3C13.81,3 15.5,3.5 16.97,4.32L14.87,5.53C14,5.19 13,5 12,5A8,8 0 0,0 4,13C4,15.21 4.89,17.21 6.34,18.65H6.35C6.74,19.04 6.74,19.67 6.35,20.06C5.96,20.45 5.32,20.45 4.93,20.07V20.07C3.12,18.26 2,15.76 2,13A10,10 0 0,1 12,3M22,13C22,15.76 20.88,18.26 19.07,20.07V20.07C18.68,20.45 18.05,20.45 17.66,20.06C17.27,19.67 17.27,19.04 17.66,18.65V18.65C19.11,17.2 20,15.21 20,13C20,12 19.81,11 19.46,10.1L20.67,8C21.5,9.5 22,11.18 22,13Z",
        "M11,15H13V17H11V15M11,7H13V13H11V7M12,3A9,9 0 0,0 3,12A9,9 0 0,0 12,21A9,9 0 0,0 21,12A9,9 0 0,0 12,3M12,19C8.14,19 5,15.86 5,12C5,8.14 8.14,5 12,5C15.86,5 19,8.14 19,12C19,15.86 15.86,19 12,19M20.5,20.5C22.66,18.31 24,15.31 24,12C24,8.69 22.66,5.69 20.5,3.5L19.42,4.58C21.32,6.5 22.5,9.11 22.5,12C22.5,14.9 21.32,17.5 19.42,19.42L20.5,20.5M4.58,19.42C2.68,17.5 1.5,14.9 1.5,12C1.5,9.11 2.68,6.5 4.58,4.58L3.5,3.5C1.34,5.69 0,8.69 0,12C0,15.31 1.34,18.31 3.5,20.5L4.58,19.42Z",
        "M12,3C7,3 3,7 3,12C3,17 7,21 12,21C17,21 21,17 21,12C21,7 17,3 12,3M12,19C8.1,19 5,15.9 5,12C5,8.1 8.1,5 12,5C15.9,5 19,8.1 19,12C19,15.9 15.9,19 12,19M20.5,20.5C22.7,18.3 24,15.3 24,12C24,8.7 22.7,5.7 20.5,3.5L19.4,4.6C21.3,6.5 22.5,9.1 22.5,12C22.5,14.9 21.3,17.5 19.4,19.4L20.5,20.5M4.6,19.4C2.7,17.5 1.5,14.9 1.5,12C1.5,9.1 2.7,6.5 4.6,4.6L3.5,3.5C1.3,5.7 0,8.7 0,12C0,15.3 1.3,18.3 3.5,20.5L4.6,19.4M9.5,7V17H11.5V13H13.5A2,2 0 0,0 15.5,11V9A2,2 0 0,0 13.5,7H9.5M11.5,9H13.5V11H11.5V9Z",
        "M12,8H4A2,2 0 0,0 2,10V14A2,2 0 0,0 4,16H5V20A1,1 0 0,0 6,21H8A1,1 0 0,0 9,20V16H12L17,20V4L12,8M21.5,12C21.5,13.71 20.54,15.26 19,16V8C20.53,8.75 21.5,10.3 21.5,12Z",
        "M5,11L6.5,6.5H17.5L19,11M17.5,16A1.5,1.5 0 0,1 16,14.5A1.5,1.5 0 0,1 17.5,13A1.5,1.5 0 0,1 19,14.5A1.5,1.5 0 0,1 17.5,16M6.5,16A1.5,1.5 0 0,1 5,14.5A1.5,1.5 0 0,1 6.5,13A1.5,1.5 0 0,1 8,14.5A1.5,1.5 0 0,1 6.5,16M18.92,6C18.72,5.42 18.16,5 17.5,5H6.5C5.84,5 5.28,5.42 5.08,6L3,12V20A1,1 0 0,0 4,21H5A1,1 0 0,0 6,20V19H18V20A1,1 0 0,0 19,21H20A1,1 0 0,0 21,20V12L18.92,6Z"
    };
    // {controle, icone, x depuis la droite, y depuis le bas, rayon} en unites d'un ecran haut de 1080
    private static final Object[][] FOOT = {
        {"fire", 0, 200, 270, 86}, {"sprint", 4, 76, 464, 56}, {"jump", 2, 76, 320, 52}, {"crouch", 3, 200, 96, 52},
        {"aim", 1, 396, 200, 52}, {"weaponNext", 5, 76, 168, 46}, {"enter", 6, 396, 370, 46}, {"passenger", 7, 516, 300, 46}
    };
    private static final Object[][] CAR = {
        {"accelerate", 10, 130, 280, 90}, {"brake", 11, 340, 180, 80}, {"handbrake", 12, 130, 500, 56},
        {"horn", 13, 340, 390, 56}, {"enter", 14, 130, 660, 50}
    };
    private static final Object[][] STEER = { {"left", 8, 1780, 220, 90}, {"right", 9, 1560, 220, 90} };

    private final View[] foot = new View[FOOT.length], car = new View[CAR.length + STEER.length];
    private final View stick;
    private Boolean driving;

    public CwControls(FrameLayout root, Listener l) {
        Context c = root.getContext();
        float u = Math.min(c.getResources().getDisplayMetrics().widthPixels, c.getResources().getDisplayMetrics().heightPixels) / 1080f;
        stick = new Stick(c, l);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Math.round(520 * u), Math.round(460 * u), Gravity.BOTTOM | Gravity.START);
        sp.leftMargin = Math.round(40 * u);
        sp.bottomMargin = Math.round(130 * u);
        root.addView(stick, sp);
        for (int i = 0; i < FOOT.length; i++) foot[i] = add(root, FOOT[i], u, false, l);
        for (int i = 0; i < CAR.length; i++) car[i] = add(root, CAR[i], u, false, l);
        for (int i = 0; i < STEER.length; i++) car[CAR.length + i] = add(root, STEER[i], u, false, l);
        setDriving(false);
    }

    private static View add(FrameLayout root, Object[] d, float u, boolean left, Listener l) {
        int r = Math.round((Integer) d[4] * u);
        View v = new Key(root.getContext(), (String) d[0], ICONS[(Integer) d[1]], l);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(2 * r, 2 * r, Gravity.BOTTOM | Gravity.END);
        p.rightMargin = Math.max(0, Math.round((Integer) d[2] * u) - r);
        p.bottomMargin = Math.max(0, Math.round((Integer) d[3] * u) - r);
        root.addView(v, p);
        return v;
    }

    public void setDriving(boolean on) {
        if (driving != null && driving == on) return;
        driving = on;
        for (View v : foot) v.setVisibility(on ? View.GONE : View.VISIBLE);
        for (View v : car) v.setVisibility(on ? View.VISIBLE : View.GONE);
        stick.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    /** disque sombre en fondu (style de la capture) */
    static void fade(Canvas cv, Paint p, float cx, float cy, float r) {
        p.setShader(new RadialGradient(cx, cy, r, new int[]{0xD914080A, 0xAD14080A, 0x0014080A}, new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    private static final class Key extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path icon;
        private final String control;
        private final Listener listener;
        private boolean down;

        Key(Context c, String control, String path, Listener l) {
            super(c);
            this.control = control;
            this.icon = PathParser.createPathFromPathData(path);
            this.listener = l;
        }

        @Override protected void onDraw(Canvas cv) {
            float r = getWidth() / 2f, s = r / 24f;
            fade(cv, p, r, r, r);
            p.setColor(down ? 0xFF2F6BFF : 0xFFFFFFFF);
            cv.save();
            cv.translate(r - 12 * s, r - 12 * s);
            cv.scale(s, s);
            cv.drawPath(icon, p);
            cv.restore();
            p.setColor(0xFF000000);
        }

        private void set(boolean on) {
            if (down == on) return;
            down = on;
            listener.onKey(control, on);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) set(true);
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) set(false);
            return true;
        }

        @Override protected void onVisibilityChanged(View v, int visibility) {
            super.onVisibilityChanged(v, visibility);
            if (visibility != VISIBLE && listener != null) set(false);
        }
    }

    private static final class Stick extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Listener listener;
        private float ox, oy, kx, ky;
        private boolean active;

        Stick(Context c, Listener l) { super(c); listener = l; }

        private float radius() { return getHeight() * .22f; }

        @Override protected void onDraw(Canvas cv) {
            float r = radius(), x = active ? ox : getWidth() * .34f, y = active ? oy : getHeight() * .62f;
            fade(cv, p, x, y, r * 1.35f);
            p.setColor(0xE6FFFFFF);
            cv.drawCircle(x + (active ? kx : 0), y + (active ? ky : 0), r * .42f, p);
            p.setColor(0xFF000000);
        }

        private void end() {
            if (!active) return;
            active = false;
            listener.onStick(0, 0, false);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) { end(); return true; }
            if (a == MotionEvent.ACTION_DOWN) { active = true; ox = e.getX(); oy = e.getY(); }
            if (!active) return true;
            float dx = e.getX() - ox, dy = e.getY() - oy, d = (float) Math.hypot(dx, dy), r = radius();
            float k = d > r ? r / d : 1f;
            kx = dx * k;
            ky = dy * k;
            listener.onStick(Math.round(kx / r * 128), Math.round(ky / r * 128), true);
            listener.onKey("sprint", d > r * 1.32f);
            invalidate();
            return true;
        }

        @Override protected void onVisibilityChanged(View v, int visibility) {
            super.onVisibilityChanged(v, visibility);
            if (visibility != VISIBLE && listener != null) end();
        }
    }
}
