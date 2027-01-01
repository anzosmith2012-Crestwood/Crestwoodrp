package com.gta.game.ui;

import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;

/** Couleurs et animations des panneaux natifs : chaque panneau a sa teinte et son entree. */
public final class CwMotion {
    static final int RED = 0xFFB4545A, GREEN = 0xFF2F7D5B, YELLOW = 0xFF9A7B3F, TEAL = 0xFF3D7479;

    /** Couleur selon l'action ; 0 = couleur du panneau. */
    static int action(CharSequence label) {
        String s = String.valueOf(label).toLowerCase(java.util.Locale.FRENCH);
        if (s.matches(".*(✕|fermer|annuler|refuser|supprimer|jeter|quitter|confisquer).*")) return RED;
        if (s.matches(".*(acheter|payer|confirmer|valider|accepter|envoyer|enregistrer|déposer|deposer).*")) return GREEN;
        if (s.matches(".*(sortir|retirer|réparer|reparer|prendre).*")) return YELLOW;
        if (s.matches(".*(localiser|gps|itin|suivre).*")) return TEAL;
        return 0;
    }

    private static int accent(View panel) {
        return 0xFF46536B;   // ardoise discrete, la meme partout
    }

    /** Les boutons s'enfoncent puis rebondissent. */
    static void press(View b) {
        b.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) v.animate().scaleX(.92f).scaleY(.92f).setDuration(70).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                v.animate().scaleX(1f).scaleY(1f).setInterpolator(new OvershootInterpolator(4f)).setDuration(260).start();
            return false;
        });
    }

    /** A appeler dans le constructeur d'un panneau : anime chaque ouverture et colore ses boutons. */
    public static void attach(ViewGroup panel) {
        final boolean[] shown = {false};
        panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            boolean now = panel.isShown();
            if (now) paint(panel, accent(panel));
            if (now && !shown[0]) enter(panel);
            shown[0] = now;
        });
        // un panneau masque avec GONE ne relance pas de layout : on surveille aussi le dessin
        panel.getViewTreeObserver().addOnPreDrawListener(() -> { if (!panel.isShown()) shown[0] = false; return true; });
    }

    private static void enter(ViewGroup panel) {
        if (panel.getChildCount() == 0) return;
        View card = panel.getChildAt(0);
        float d = panel.getResources().getDisplayMetrics().density;
        int style = Math.abs(panel.getClass().getSimpleName().hashCode()) % 3;
        card.setAlpha(0f);
        if (style == 0) card.setTranslationY(90 * d);
        else if (style == 1) card.setTranslationX(140 * d);
        else { card.setScaleX(.82f); card.setScaleY(.82f); }
        card.animate().alpha(1f).translationX(0).translationY(0).scaleX(1f).scaleY(1f)
                .setInterpolator(new OvershootInterpolator(.9f)).setDuration(380).start();
        if (!(card instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) card;
        for (int i = 0; i < g.getChildCount(); i++) {   // les lignes arrivent l'une apres l'autre
            View v = g.getChildAt(i);
            v.setAlpha(0f);
            v.setTranslationY(18 * d);
            v.animate().alpha(1f).translationY(0).setStartDelay(90 + i * 55L)
                    .setInterpolator(new DecelerateInterpolator()).setDuration(260).start();
        }
    }

    /** Boutons crees par CwUi : tag = {fond pose, couleur, plein}. */
    private static void paint(View v, int accent) {
        if (v instanceof TextView && v.getTag() instanceof Object[]) {
            Object[] t = (Object[]) v.getTag();
            int c = action(((TextView) v).getText());
            if (c == 0) c = accent;
            if (v.getBackground() == t[0] && (Integer) t[1] != c) style((TextView) v, c, (Boolean) t[2]);
        } else if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) paint(g.getChildAt(i), accent);
        }
    }

    static void style(TextView b, int color, boolean solid) {
        int l = b.getPaddingLeft(), tp = b.getPaddingTop(), r = b.getPaddingRight(), bt = b.getPaddingBottom();
        Drawable bg = CwUi.button(b.getContext(), solid ? color : CwUi.alpha(color, .16f),
                CwUi.alpha(color, .7f), solid ? 0 : CwUi.alpha(color, .8f));
        b.setBackground(bg);
        b.setPadding(l, tp, r, bt);
        b.setTag(new Object[]{bg, color, solid});
    }
}
