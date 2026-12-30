package com.gta.game.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Fenetres au style Crestwood (bleu, blanc, noir) a la place des AlertDialog Android. */
public final class CwDialog {
    private CwDialog() {}

    public interface Choice { void on(int index); }
    public interface Text { void on(String value); }

    private static final int BG = 0xFA0B1220, FIELD = 0xFF080E1A;
    public static final int BLUE = 0xFF2F6FE4, NAVY = 0xFF25365C, RED = 0xFFD93A45;

    /** Vrai bouton : aplat de couleur, tranche sombre en bas, s'enfonce a l'appui. */
    public static android.graphics.drawable.Drawable solid(android.content.Context c, int color) {
        android.graphics.drawable.StateListDrawable s = new android.graphics.drawable.StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, face(c, shade(color, 0.75f), shade(color, 0.75f), 0));
        s.addState(new int[]{-android.R.attr.state_enabled}, face(c, 0xFF2A2F3A, 0xFF1B1F27, 3));
        s.addState(new int[]{}, face(c, color, shade(color, 0.55f), 3));
        return s;
    }

    private static int shade(int c, float f) {
        return android.graphics.Color.rgb((int) (android.graphics.Color.red(c) * f),
                (int) (android.graphics.Color.green(c) * f), (int) (android.graphics.Color.blue(c) * f));
    }

    private static android.graphics.drawable.Drawable face(android.content.Context c, int top, int edge, int depth) {
        GradientDrawable back = new GradientDrawable(), front = new GradientDrawable();
        back.setColor(edge);
        front.setColor(top);
        back.setCornerRadius(CwUi.dp(c, 8));
        front.setCornerRadius(CwUi.dp(c, 8));
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{back, front});
        l.setLayerInset(1, 0, 0, 0, CwUi.dp(c, depth));
        return l;
    }

    /** Choix en tuiles (2 colonnes). Une entree qui commence par "Retirer" est en rouge. */
    public static Dialog list(Activity a, String title, String[] labels, Choice choice, Runnable cancel) {
        final Dialog d = new Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout body = column(a);
        LinearLayout row = null;
        int cols = labels.length > 3 ? 2 : 1;
        for (int i = 0; i < labels.length; i++) {
            if (i % cols == 0) { row = new LinearLayout(a); body.addView(row); }
            final int index = i;
            TextView t = tile(a, labels[i], 0xFFFFFFFF, labels[i].startsWith("Retirer") ? RED : NAVY);
            t.setOnClickListener(v -> { d.dismiss(); choice.on(index); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1);
            p.setMargins(dp(a, 3), dp(a, 3), dp(a, 3), dp(a, 3));
            row.addView(t, p);
        }
        if (cols == 2 && labels.length % 2 == 1) row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        show(a, d, title, body, null, null, cancel);
        return d;
    }

    public static Dialog input(Activity a, String title, String hint, String value, Text ok) {
        final Dialog d = new Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout body = column(a);
        TextView h = CwUi.text(a, hint, 11f, CwUi.MUTED, CwUi.medium(a));
        h.setPadding(dp(a, 3), 0, 0, dp(a, 6));
        body.addView(h);
        EditText e = new EditText(a);
        e.setText(value);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        e.setTextSize(14f);
        e.setTextColor(CwUi.TEXT);
        e.setBackground(CwUi.box(a, FIELD, 0x663B82FF));
        e.setPadding(dp(a, 12), dp(a, 9), dp(a, 12), dp(a, 9));
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        body.addView(e);
        show(a, d, title, body, "Valider", () -> ok.on(e.getText().toString()), null);
        return d;
    }

    public static Dialog confirm(Activity a, String title, String message, Runnable yes) {
        final Dialog d = new Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        TextView m = CwUi.text(a, message, 12.5f, CwUi.MUTED, CwUi.medium(a));
        show(a, d, title, m, "Confirmer", yes, null);
        return d;
    }

    private static void show(Activity a, Dialog d, String title, View content, String okLabel, Runnable ok, Runnable cancel) {
        LinearLayout card = column(a);
        card.setBackground(CwUi.box(a, BG, 0x553B82FF));
        card.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        View mark = new View(a);
        GradientDrawable g = new GradientDrawable();
        g.setColor(CwUi.ACCENT);
        g.setCornerRadius(dp(a, 2));
        mark.setBackground(g);
        card.addView(mark, new LinearLayout.LayoutParams(dp(a, 34), dp(a, 3)));
        TextView t = CwUi.text(a, title, 16f, CwUi.TEXT, CwUi.black(a));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(0, dp(a, 8), 0, dp(a, 10));
        card.addView(t);
        ScrollView s = new ScrollView(a);
        s.addView(content);
        card.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout foot = new LinearLayout(a);
        foot.setGravity(Gravity.END);
        TextView no = tile(a, "Annuler", 0xFFFFFFFF, RED);
        no.setOnClickListener(v -> { d.dismiss(); if (cancel != null) cancel.run(); });
        foot.addView(no, new LinearLayout.LayoutParams(dp(a, 110), -2));
        if (okLabel != null) {
            TextView yes = tile(a, okLabel, 0xFFFFFFFF, BLUE);
            yes.setOnClickListener(v -> { d.dismiss(); ok.run(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(a, 120), -2);
            p.leftMargin = dp(a, 8);
            foot.addView(yes, p);
        }
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(a, 10);
        card.addView(foot, fp);

        // la liste defile si elle depasse l'ecran
        android.util.DisplayMetrics m = a.getResources().getDisplayMetrics();
        int width = Math.min(dp(a, 360), m.widthPixels * 8 / 10);
        content.measure(View.MeasureSpec.makeMeasureSpec(width - dp(a, 28), View.MeasureSpec.EXACTLY), 0);
        int height = Math.min(content.getMeasuredHeight() + dp(a, 118), m.heightPixels * 82 / 100);
        d.setContentView(card);
        d.setOnCancelListener(x -> { if (cancel != null) cancel.run(); });
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(width, height);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.6f);
            w.getDecorView().setSystemUiVisibility(a.getWindow().getDecorView().getSystemUiVisibility());
        }
    }

    private static int dp(Activity a, int v) { return CwUi.dp(a, v); }

    private static LinearLayout column(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static TextView tile(Activity a, String label, int color, int fill) {
        TextView t = CwUi.text(a, label, 12.5f, color, CwUi.bold(a));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(a, 40));
        t.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 8));
        t.setBackground(solid(a, fill));
        t.setClickable(true);
        return t;
    }
}
