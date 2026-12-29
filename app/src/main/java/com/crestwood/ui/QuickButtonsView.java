package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;

import androidx.core.graphics.PathParser;

/**
 * [Crestwood natif] Colonne de 3 boutons rapides (Reglages, Inventaire, Menu) : remplace
 * .quick-actions du HUD HTML. Memes dimensions que hud-v49.css (u = hauteur ecran / 842,
 * bouton 76u x .85, rayon 18u x .85, ecart 10u, fond rgb(22,23,26), appui rgb(48,50,56)).
 * Un toucher a cote d'un bouton passe au jeu.
 */
public class QuickButtonsView extends View {
    public static final int PHONE = 0, INVENTORY = 1, MENU = 2;

    public interface Listener { void onQuickButton(int which); }

    private static final String[] ICON_PATHS = {
        "M17,19H7V5H17M17,1H7C5.89,1 5,1.89 5,3V21A2,2 0 0,0 7,23H17A2,2 0 0,0 19,21V3C19,1.89 18.1,1 17,1Z",
        "M16,5V4A2,2 0 0,0 14,2H10A2,2 0 0,0 8,4V5A4,4 0 0,0 4,9V20A2,2 0 0,0 6,22H18A2,2 0 0,0 20,20V9A4,4 0 0,0 16,5M10,4H14V5H10V4M12,9L14,11L12,13L10,11L12,9M18,16H9V18H8V16H6V15H18V16Z",
        "M3 3h8v8H3zM13 3h8v8h-8zM3 13h8v8H3zM13 13h8v8h-8z"
    };

    private final Path[] icons = new Path[3];
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float btn, gap, radius, icon;

    private Listener listener;
    private int pressed = -1;

    public QuickButtonsView(Context c) { this(c, null); }

    public QuickButtonsView(Context c, AttributeSet a) {
        super(c, a);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float u = Math.min(dm.widthPixels, dm.heightPixels) / 1080f;
        // la colonne fait exactement la hauteur de la minimap
        gap = 12 * u;
        btn = (MinimapView.mapDiameter(dm) * .82f - 2 * gap) / 3f;
        radius = btn / 2f;
        icon = btn * .52f;
        fill.setColor(0xFFFFFFFF);
        for (int i = 0; i < 3; i++) icons[i] = PathParser.createPathFromPathData(ICON_PATHS[i]);
    }

    public void setListener(Listener l) { listener = l; }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension((int) Math.ceil(btn), (int) Math.ceil(3 * btn + 2 * gap));
    }

    private int buttonAt(float x, float y) {
        if (x < 0 || x > btn) return -1;
        for (int i = 0; i < 3; i++) {
            float top = i * (btn + gap);
            if (y >= top && y <= top + btn) return i;
        }
        return -1;
    }

    @Override protected void onDraw(Canvas cv) {
        float scale = icon / 24f;
        for (int i = 0; i < 3; i++) {
            float top = i * (btn + gap);
            bg.setColor(pressed == i ? 0xF02F6BFF : 0xCC070B14);
            cv.drawCircle(btn / 2f, top + btn / 2f, btn / 2f, bg);
            cv.save();
            cv.translate((btn - icon) / 2f, top + (btn - icon) / 2f);
            cv.scale(scale, scale);
            cv.drawPath(icons[i], fill);
            cv.restore();
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = buttonAt(e.getX(), e.getY());
                if (pressed < 0) return false;   // a cote des boutons : le toucher va au jeu
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pressed >= 0 && buttonAt(e.getX(), e.getY()) != pressed) { pressed = -1; invalidate(); }
                return true;
            case MotionEvent.ACTION_UP: {
                int hit = pressed;
                pressed = -1;
                invalidate();
                if (hit >= 0 && hit == buttonAt(e.getX(), e.getY())) {
                    performClick();
                    if (listener != null) listener.onQuickButton(hit);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                invalidate();
                return true;
            default:
                return false;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }
}
