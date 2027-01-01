package com.gta.game.ui;

import android.app.Activity;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Menu d'interaction de la police routiere : un rectangle par action, le jeu reste visible. */
public final class NativeRouteMenu extends LinearLayout {
    private static final String[][] ACTIONS = {
        {"controle", "Contr\u00f4ler"}, {"amende", "Amende"}, {"immobiliser", "Immobiliser"},
        {"restituer", "Rendre le permis"}, {"suspendre", "Suspendre"}, {"fourriere", "Fourri\u00e8re"}};

    public NativeRouteMenu(Activity a, NativeRoutePanel.Listener listener) {
        super(a);
        setOrientation(VERTICAL);
        setClickable(true);
        add(a, "close", "Fermer  \u2715", 0xE6374151).setOnClickListener(v -> setVisibility(GONE));
        for (int i = 0; i < ACTIONS.length; i++) {
            final String id = ACTIONS[i][0], label = ACTIONS[i][1];
            final boolean danger = i >= 4;
            final LinearLayout row = add(a, id, label, danger ? 0xE6991B1B : 0xE617100A);
            final boolean[] armed = {false};
            row.setOnClickListener(v -> {
                TextView t = (TextView) row.getChildAt(1);
                if (danger && !armed[0]) {             // double appui pour les sanctions
                    armed[0] = true;
                    t.setText("Confirmer ?");
                    row.postDelayed(() -> { armed[0] = false; t.setText(label); }, 3000);
                    return;
                }
                setVisibility(GONE);
                listener.action(id);
            });
        }
    }

    private LinearLayout add(Activity a, String icon, String label, int color) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(CwUi.dp(a, 10), 0, CwUi.dp(a, 10), 0);
        row.setBackground(CwUi.box(a, color, 0x88F97316));
        ImageView image = new ImageView(a);
        try (java.io.InputStream in = a.getAssets().open("routiere/img/" + icon + ".png")) {
            image.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
        } catch (java.io.IOException ignored) { }
        row.addView(image, new LayoutParams(CwUi.dp(a, 20), CwUi.dp(a, 20)));
        TextView t = CwUi.text(a, label, 12f, 0xFFFFFFFF, CwUi.bold(a));
        t.setPadding(CwUi.dp(a, 10), 0, 0, 0);
        row.addView(t);
        LayoutParams p = new LayoutParams(CwUi.dp(a, 170), CwUi.dp(a, 38));
        p.topMargin = CwUi.dp(a, 5);
        addView(row, p);
        return row;
    }

    public static FrameLayout.LayoutParams place(Activity a) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        p.rightMargin = CwUi.dp(a, 12);
        return p;
    }
}
