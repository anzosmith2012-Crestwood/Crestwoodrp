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
        "M5.5,7.5Q7.2,5.8 8.6,7.5V12H9.4V5Q11,3.2 12.4,5V12H13.2V5Q14.8,3.2 16.2,5V12H17V7Q18.6,5.3 20,7V15L18,17.5V21H8V17.5L4,14.5V12Q4,11 5.5,11Z",
        "M3.05,13H1V11H3.05C3.5,6.83 6.83,3.5 11,3.05V1H13V3.05C17.17,3.5 20.5,6.83 20.95,11H23V13H20.95C20.5,17.17 17.17,20.5 13,20.95V23H11V20.95C6.83,20.5 3.5,17.17 3.05,13M12,5A7,7 0 0,0 5,12A7,7 0 0,0 12,19A7,7 0 0,0 19,12A7,7 0 0,0 12,5Z",
        "M15,20H9V12H4.16L12,4.16L19.84,12H15V20Z",
        "M9,4H15V12H19.84L12,19.84L4.16,12H9V4Z",
        "M16.5,5.5A2,2 0 0,0 18.5,3.5A2,2 0 0,0 16.5,1.5A2,2 0 0,0 14.5,3.5A2,2 0 0,0 16.5,5.5M12.9,19.4L13.9,15L16,17V23H18V15.5L15.9,13.5L16.5,10.5C17.89,12.09 19.89,13 22,13V11C20.24,11.03 18.6,10.11 17.7,8.6L16.7,7C16.34,6.4 15.7,6 15,6C14.7,6 14.5,6.1 14.2,6.1L9,8.3V13H11V9.6L12.8,8.9L11.2,17L6.3,16L5.9,18L12.9,19.4M4,9A1,1 0 0,1 3,8A1,1 0 0,1 4,7H7V9H4M5,5A1,1 0 0,1 4,4A1,1 0 0,1 5,3H10V5H5M3,13A1,1 0 0,1 2,12A1,1 0 0,1 3,11H7V13H3Z",
        "M21,9L17,5V8H10V10H17V13M7,11L3,15L7,19V16H14V14H7V11Z",
        "M5,11L6.5,6.5H17.5L19,11M17.5,16A1.5,1.5 0 0,1 16,14.5A1.5,1.5 0 0,1 17.5,13A1.5,1.5 0 0,1 19,14.5A1.5,1.5 0 0,1 17.5,16M6.5,16A1.5,1.5 0 0,1 5,14.5A1.5,1.5 0 0,1 6.5,13A1.5,1.5 0 0,1 8,14.5A1.5,1.5 0 0,1 6.5,16M18.92,6C18.72,5.42 18.16,5 17.5,5H6.5C5.84,5 5.28,5.42 5.08,6L3,12V20A1,1 0 0,0 4,21H5A1,1 0 0,0 6,20V19H18V20A1,1 0 0,0 19,21H20A1,1 0 0,0 21,20V12L18.92,6Z",
        "M19,14H16V16H19V14M22,21H3V11L11,3H21A1,1 0 0,1 22,4V21M11.83,5L5.83,11H20V5H11.83Z",
        "M20,9V15H12V19.84L4.16,12L12,4.16V9H20Z",
        "M4,15V9H12V4.16L19.84,12L12,19.84V15H4Z",
        "M8,2H16Q18,2 18,4V20Q18,22 16,22H8Q6,22 6,20V4Q6,2 8,2ZM8.5,6V7.8H15.5V6ZM8.5,11.1V12.9H15.5V11.1ZM8.5,16.2V18H15.5V16.2Z",
        "M10.5,2H13.5V9H10.5ZM4,8H20Q22,8 22,10V17Q22,19 20,19H4Q2,19 2,17V10Q2,8 4,8ZM5.8,10.5V16.5H7.8V10.5ZM11,10.5V16.5H13V10.5ZM16.2,10.5V16.5H18.2V10.5Z",
        "M12,3C7,3 3,7 3,12C3,17 7,21 12,21C17,21 21,17 21,12C21,7 17,3 12,3M12,19C8.1,19 5,15.9 5,12C5,8.1 8.1,5 12,5C15.9,5 19,8.1 19,12C19,15.9 15.9,19 12,19M20.5,20.5C22.7,18.3 24,15.3 24,12C24,8.7 22.7,5.7 20.5,3.5L19.4,4.6C21.3,6.5 22.5,9.1 22.5,12C22.5,14.9 21.3,17.5 19.4,19.4L20.5,20.5M4.6,19.4C2.7,17.5 1.5,14.9 1.5,12C1.5,9.1 2.7,6.5 4.6,4.6L3.5,3.5C1.3,5.7 0,8.7 0,12C0,15.3 1.3,18.3 3.5,20.5L4.6,19.4M9.5,7V17H11.5V13H13.5A2,2 0 0,0 15.5,11V9A2,2 0 0,0 13.5,7H9.5M11.5,9H13.5V11H11.5V9Z",
        "M12,8H4A2,2 0 0,0 2,10V14A2,2 0 0,0 4,16H5V20A1,1 0 0,0 6,21H8A1,1 0 0,0 9,20V16H12L17,20V4L12,8M21.5,12C21.5,13.71 20.54,15.26 19,16V8C20.53,8.75 21.5,10.3 21.5,12Z",
        "M5,11L6.5,6.5H17.5L19,11M17.5,16A1.5,1.5 0 0,1 16,14.5A1.5,1.5 0 0,1 17.5,13A1.5,1.5 0 0,1 19,14.5A1.5,1.5 0 0,1 17.5,16M6.5,16A1.5,1.5 0 0,1 5,14.5A1.5,1.5 0 0,1 6.5,13A1.5,1.5 0 0,1 8,14.5A1.5,1.5 0 0,1 6.5,16M18.92,6C18.72,5.42 18.16,5 17.5,5H6.5C5.84,5 5.28,5.42 5.08,6L3,12V20A1,1 0 0,0 4,21H5A1,1 0 0,0 6,20V19H18V20A1,1 0 0,0 19,21H20A1,1 0 0,0 21,20V12L18.92,6Z",
        "M12,2A3,3 0 0,1 15,5V11A3,3 0 0,1 12,14A3,3 0 0,1 9,11V5A3,3 0 0,1 12,2M19,11C19,14.53 16.39,17.44 13,17.93V21H11V17.93C7.61,17.44 5,14.53 5,11H7A5,5 0 0,0 12,16A5,5 0 0,0 17,11H19Z",
        "M4,7H7L9,4H15L17,7H20Q22,7 22,9V18Q22,20 20,20H4Q2,20 2,18V9Q2,7 4,7ZM12,9A4.5,4.5 0 1,0 12.01,9ZM12,11A2.5,2.5 0 1,1 11.99,11Z"
    };
    // bouton de tir : pistolet avec eclats au bout du canon (arme a feu en main)
    private static final String GUN = "M1,7H17V11H11.500V12Q11.500,14.500 9,14.500H8.500L7,20H2.500L4.500,12Q2.500,11.500 1,11ZM18.500,8.200H23V9.800H18.500ZM18.200,6L20.700,3.900L21.700,5.100L19.200,7.200ZM19.200,10.800L21.700,12.900L20.700,14.100L18.200,12Z";

    // {controle, icone, x depuis la droite, y depuis le bas, rayon} en unites d'un ecran haut de 1080
    private static final Object[][] FOOT = {
        {"fire", 0, 200, 220, 86}, {"sprint", 4, 76, 464, 58}, {"mic", 15, 284, 368, 58},
        {"enter", 6, 76, 300, 50}, {"passenger", 7, 76, 170, 46}
    };
    private static final Object[][] CAR = {
        {"accelerate", 10, 130, 280, 90}, {"brake", 11, 340, 180, 80}, {"handbrake", 12, 130, 500, 56},
        {"horn", 13, 340, 390, 56}, {"enter", 14, 130, 660, 50}, {"mic", 15, 340, 540, 50}, {"camera", 16, 130, 820, 50}
    };
    private static final Object[][] STEER = { {"left", 8, 150, 260, 100}, {"right", 9, 390, 260, 100} };   // x depuis la GAUCHE

    private final View[] foot = new View[FOOT.length], car = new View[CAR.length + STEER.length];
    private final Stick stick;
    private boolean analog;   // reglage "Direction au volant"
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
        for (int i = 0; i < STEER.length; i++) car[CAR.length + i] = add(root, STEER[i], u, true, l);
        weaponView = new android.widget.ImageView(c) {   // fond en fondu, comme les boutons
            private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas cv) {
                fade(cv, bg, getWidth() / 2f, getHeight() / 2f, getWidth() / 2f);
                super.onDraw(cv);
            }
        };
        weaponView.setOnClickListener(v -> { l.onKey("weaponNext", true); l.onKey("weaponNext", false); });
        FrameLayout.LayoutParams wp = new FrameLayout.LayoutParams(Math.round(130 * u), Math.round(130 * u), Gravity.TOP | Gravity.END);
        wp.rightMargin = Math.round(65 * u);
        wp.topMargin = Math.round(116 * u);
        weaponView.setVisibility(View.GONE);
        root.addView(weaponView, wp);
        setDriving(false);
    }

    private static View add(FrameLayout root, Object[] d, float u, boolean left, Listener l) {
        int r = Math.round((Integer) d[4] * u);
        View v = new Key(root.getContext(), (String) d[0], ICONS[(Integer) d[1]], l);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(2 * r, 2 * r, Gravity.BOTTOM | (left ? Gravity.START : Gravity.END));
        int x = Math.max(0, Math.round((Integer) d[2] * u) - r);
        if (left) p.leftMargin = x; else p.rightMargin = x;
        p.bottomMargin = Math.max(0, Math.round((Integer) d[3] * u) - r);
        root.addView(v, p);
        return v;
    }

    private boolean near;
    private boolean heli;
    private int weapon;
    private android.widget.ImageView weaponView;

    /** vehicule proche (boutons monter) et arme en main (image a droite, toucher = arme suivante) */
    public void setState(boolean nearVehicle, int weaponId, boolean inHeli) {
        heli = inHeli;   // helicoptere : toujours le joystick
        applyPrefs();
        if (near != nearVehicle) { near = nearVehicle; showNear(); }
        if (weapon != weaponId) {
            weapon = weaponId;
            showWeapon();
            // meme bouton, meme fondu : seule l'icone change (poing / tir)
            ((Key) foot[0]).setIcon(weaponId >= 22 && weaponId <= 38 ? GUN : ICONS[0]);
        }
    }

    private static String weaponItem(int id) {
        switch (id) {
            case 1: return "poing_americain";
            case 3: return "matraque";
            case 4: return "couteau";
            case 22: return "pistolet";
            case 23: return "taser";
            case 24: return "desert_eagle";
            case 25: return "fusil_a_pompe";
            case 29: return "mp5";
            case 30: return "ak47";
            case 31: return "m4";
            case 32: return "tec9";
            case 34: return "sniper";
            default: return null;
        }
    }

    /** reglages du joueur : direction (fleches / analogique) et bouton micro */
    private void applyPrefs() {
        if (driving == null) return;
        android.content.SharedPreferences sp = stick.getContext().getSharedPreferences("display_settings", Context.MODE_PRIVATE);
        analog = heli || sp.getInt("cw_steer_analog", 0) != 0;
        boolean mic = sp.getInt("cw_voice_btn", 1) != 0;
        boolean d = driving;
        stick.driving = d;
        stick.setVisibility(!d || analog ? View.VISIBLE : View.GONE);
        for (int i = CAR.length; i < car.length; i++) car[i].setVisibility(d && !analog ? View.VISIBLE : View.GONE);
        foot[2].setVisibility(!d && mic ? View.VISIBLE : View.GONE);
        car[5].setVisibility(d && mic ? View.VISIBLE : View.GONE);
    }

    private void showNear() {
        int v = near && driving != null && !driving ? View.VISIBLE : View.GONE;
        foot[3].setVisibility(v);
        foot[4].setVisibility(v);
    }

    private void showWeapon() {
        if (weaponView == null) return;
        boolean ok = false;
        if (weapon > 0 && driving != null && !driving) {
            // image realiste de l'inventaire, sinon icone GTA
            String item = weaponItem(weapon);
            String[] paths = {item == null ? null : "inventory/items/" + item + ".png", "hud/assets/weapons/GTASA_Weapon" + weapon + ".png"};
            for (String path : paths) {
                if (ok || path == null) continue;
                try (java.io.InputStream in = weaponView.getContext().getAssets().open(path)) {
                    weaponView.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
                    ok = true;
                } catch (java.io.IOException ignored) { }
            }
        }
        weaponView.setVisibility(ok ? View.VISIBLE : View.GONE);
    }

    public void setDriving(boolean on) {
        if (driving != null && driving == on) return;
        driving = on;
        for (View v : foot) v.setVisibility(on ? View.GONE : View.VISIBLE);
        for (View v : car) v.setVisibility(on ? View.VISIBLE : View.GONE);
        stick.end();   // ne pas garder une direction en changeant de mode
        applyPrefs();
        showNear();
        showWeapon();
    }

    /** disque sombre en fondu (style de la capture) */
    static void fade(Canvas cv, Paint p, float cx, float cy, float r) {
        p.setShader(new RadialGradient(cx, cy, r, new int[]{0xD914080A, 0xAD14080A, 0x0014080A}, new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
    }

    private static final class Key extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Path icon;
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

        void setIcon(String path) {
            icon = PathParser.createPathFromPathData(path);
            invalidate();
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
        private int finger = -1;   // doigt qui tient le joystick
        boolean driving;   // au volant : direction seule, pas de sprint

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
            finger = -1;
            if (!active) return;
            active = false;
            if (!driving) listener.onKey("sprint", false);
            listener.onStick(0, 0, false);
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL
                    || (a == MotionEvent.ACTION_POINTER_UP && e.getPointerId(e.getActionIndex()) == finger)) { end(); return true; }
            if (a == MotionEvent.ACTION_DOWN) { active = true; finger = e.getPointerId(0); ox = e.getX(); oy = e.getY(); }
            if (!active) return true;
            int i = e.findPointerIndex(finger);   // jamais la position d'un autre doigt
            if (i < 0) return true;
            float dx = e.getX(i) - ox, dy = e.getY(i) - oy, d = (float) Math.hypot(dx, dy), r = radius();
            float k = d > r ? r / d : 1f;
            kx = dx * k;
            ky = dy * k;
            listener.onStick(Math.round(kx / r * 128), Math.round(ky / r * 128), true);
            if (!driving) listener.onKey("sprint", d > r * 1.32f);
            invalidate();
            return true;
        }

        @Override protected void onVisibilityChanged(View v, int visibility) {
            super.onVisibilityChanged(v, visibility);
            if (visibility != VISIBLE && listener != null) end();
        }
    }
}
