package com.gta.game.ui;

import android.app.Activity;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Petite carte affichee sur le cote chez le joueur arrete. Ne bloque pas le tactile. */
public final class NativeStopCard extends LinearLayout {
    private final TextView officer;
    private final Runnable hide = () -> setVisibility(GONE);

    public NativeStopCard(Activity a) {
        super(a);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackground(CwUi.box(a, 0xF217100A, 0xFFF97316));
        setPadding(CwUi.dp(a, 12), CwUi.dp(a, 10), CwUi.dp(a, 14), CwUi.dp(a, 10));
        ImageView logo = new ImageView(a);
        try (java.io.InputStream in = a.getAssets().open("routiere/img/logo.png")) {
            logo.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
        } catch (java.io.IOException ignored) { }
        addView(logo, new LayoutParams(CwUi.dp(a, 40), CwUi.dp(a, 40)));
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(VERTICAL);
        texts.setPadding(CwUi.dp(a, 10), 0, 0, 0);
        texts.addView(CwUi.text(a, "ARR\u00caT DE POLICE", 13f, 0xFFF97316, CwUi.black(a)));
        officer = CwUi.text(a, "", 11f, 0xFFFFFFFF, CwUi.medium(a));
        officer.setPadding(0, CwUi.dp(a, 5), 0, 0);
        texts.addView(officer);
        addView(texts);
        setVisibility(GONE);
    }

    /** Position : bord droit, au milieu de l'ecran. */
    public static FrameLayout.LayoutParams place(Activity a) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        p.rightMargin = CwUi.dp(a, 12);
        return p;
    }

    public void show(String name) {
        officer.setText(name == null || name.isEmpty() ? "Reste sur place." : name.replace('_', ' ') + " : reste sur place.");
        removeCallbacks(hide);
        setVisibility(VISIBLE);
        bringToFront();
        postDelayed(hide, 10000);
    }

    public void dismiss() {
        removeCallbacks(hide);
        setVisibility(GONE);
    }
}
