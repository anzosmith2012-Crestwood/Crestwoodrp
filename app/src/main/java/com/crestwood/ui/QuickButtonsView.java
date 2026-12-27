package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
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
    public static final int SETTINGS = 0, INVENTORY = 1, MENU = 2;

    public interface Listener { void onQuickButton(int which); }

    private static final String[][] ICON_PATHS = {
        // reglages (engrenage ; le cercle central est plein)
        {"M10.3 3.2h3.4l.5 2.4a7 7 0 0 1 1.9 1.1l2.3-.8 1.7 2.9-1.8 1.6a7 7 0 0 1 0 2.2l1.8 1.6-1.7 2.9-2.3-.8a7 7 0 0 1-1.9 1.1l-.5 2.4h-3.4l-.5-2.4a7 7 0 0 1-1.9-1.1l-2.3.8-1.7-2.9 1.8-1.6a7 7 0 0 1 0-2.2L3.9 8.8l1.7-2.9 2.3.8a7 7 0 0 1 1.9-1.1z"},
        // inventaire (sac)
        {"M8.2 7.6V6.2a3.8 3.8 0 0 1 7.6 0v1.4", "M5.6 7.6h12.8l1.1 11.2a1.8 1.8 0 0 1-1.8 2H6.3a1.8 1.8 0 0 1-1.8-2z", "M9 12.4h6"},
        {}   // menu : 5 cercles, dessines a la main
    };

    private final Path[][] icons = new Path[3][];
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float btn, gap, radius, icon;

    private Listener listener;
    private int pressed = -1;

    public QuickButtonsView(Context c) { this(c, null); }

    public QuickButtonsView(Context c, AttributeSet a) {
        super(c, a);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        float u = Math.min(dm.widthPixels, dm.heightPixels) / 842f;
        btn = 76 * u * .85f;
        gap = 10 * u;
        radius = 18 * u * .85f;
        icon = 38 * u * .85f;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(0xFFFFFFFF);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        fill.setColor(0xFFFFFFFF);
        for (int i = 0; i < 3; i++) {
            icons[i] = new Path[ICON_PATHS[i].length];
            for (int j = 0; j < ICON_PATHS[i].length; j++) icons[i][j] = PathParser.createPathFromPathData(ICON_PATHS[i][j]);
        }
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
        stroke.setStrokeWidth(1.9f * scale);
        for (int i = 0; i < 3; i++) {
            float top = i * (btn + gap);
            rect.set(0, top, btn, top + btn);
            bg.setStyle(Paint.Style.FILL);
            bg.setColor(pressed == i ? 0xFF1D6FE0 : 0xE60F1626);
            cv.drawRoundRect(rect, btn / 2f, btn / 2f, bg);
            bg.setStyle(Paint.Style.STROKE);   // lisere bleu Crestwood
            bg.setStrokeWidth(btn * .04f);
            bg.setColor(0xFF2F80ED);
            rect.inset(btn * .02f, btn * .02f);
            cv.drawRoundRect(rect, btn / 2f, btn / 2f, bg);
            cv.save();
            cv.translate((btn - icon) / 2f, top + (btn - icon) / 2f);
            cv.scale(scale, scale);
            for (Path p : icons[i]) if (p != null) cv.drawPath(p, stroke);
            if (i == SETTINGS) cv.drawCircle(12, 12, 2.6f, fill);
            if (i == MENU) {
                cv.drawCircle(12, 12, 2.8f, stroke);
                cv.drawCircle(12, 4.4f, 1.9f, stroke);
                cv.drawCircle(12, 19.6f, 1.9f, stroke);
                cv.drawCircle(4.4f, 12, 1.9f, stroke);
                cv.drawCircle(19.6f, 12, 1.9f, stroke);
            }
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
