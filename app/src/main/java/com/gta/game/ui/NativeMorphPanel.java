package com.gta.game.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Panneau Morphologie : curseurs progressifs 0..100, 50 = normal. */
public class NativeMorphPanel extends FrameLayout {
    public interface Callback {
        void onChange(int h, int b, int v, int s);
        void onClose();
    }

    private static final String[] TITLES = {"Taille", "Corpulence", "Ventre", "Hanches et fesses"};
    private static final String[] KEYS = {"h", "b", "v", "s"};

    private final Callback cb;
    private final int[] values = {50, 50, 50, 50};
    private final int[] initial = {50, 50, 50, 50};
    private final TextView[] labels = new TextView[4];
    private final android.widget.SeekBar[] bars = new android.widget.SeekBar[4];
    private long lastSend;

    public NativeMorphPanel(Context c, Callback cb) {
        super(c);
        CwMotion.attach(this);
        this.cb = cb;
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(box(0xE60B0B0D));
        card.setClickable(true);
        card.addView(text("Morphologie", 18, 0xFFF3F4F6));
        for (int p = 0; p < 4; p++) {
            final int part = p;
            labels[p] = text("", 13, 0xFFD6D8DC);
            card.addView(labels[p]);
            bars[p] = new android.widget.SeekBar(c);
            bars[p].setMax(100);
            bars[p].setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(android.widget.SeekBar s, int n, boolean user) {
                    if (!user) return;
                    values[part] = n;
                    refresh();
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastSend >= 200) send();
                }
                @Override public void onStartTrackingTouch(android.widget.SeekBar s) {}
                @Override public void onStopTrackingTouch(android.widget.SeekBar s) { send(); }
            });
            card.addView(bars[p], new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(36)));
        }
        LinearLayout actions = new LinearLayout(c);
        actions.addView(button("Annuler", v -> {
            System.arraycopy(initial, 0, values, 0, 4);
            send();
            close();
        }), weighted(dp(44)));
        actions.addView(button("Enregistrer", v -> close()), weighted(dp(44)));
        card.addView(actions);

        android.widget.ScrollView scroll = new android.widget.ScrollView(c);
        scroll.addView(card);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(290), LayoutParams.WRAP_CONTENT,
                Gravity.END | Gravity.CENTER_VERTICAL);
        lp.setMargins(dp(12), dp(8), dp(12), dp(8));
        addView(scroll, lp);
        setVisibility(View.GONE);
    }

    public void open(String json) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            for (int i = 0; i < 4; i++) {
                values[i] = Math.max(0, Math.min(100, o.optInt(KEYS[i], 50)));
                initial[i] = values[i];
                bars[i].setProgress(values[i]);
            }
            int female = o.optInt("f", 0) == 1 ? View.VISIBLE : View.GONE;
            labels[3].setVisibility(female);
            bars[3].setVisibility(female);
        } catch (org.json.JSONException ignored) {}
        refresh();
        setVisibility(View.VISIBLE);
        bringToFront();
    }

    private void close() {
        setVisibility(View.GONE);
        cb.onClose();
    }

    private void send() {
        lastSend = android.os.SystemClock.uptimeMillis();
        cb.onChange(values[0], values[1], values[2], values[3]);
    }

    private void refresh() {
        for (int p = 0; p < 4; p++) {
            int d = (values[p] - 50) * 2;
            labels[p].setText(TITLES[p] + " : " + (d == 0 ? "normal" : (d > 0 ? "+" : "") + d + " %"));
        }
    }

    private TextView button(String label, View.OnClickListener l) {
        TextView t = text(label, 14, 0xFFF3F4F6);
        t.setBackground(box(0x33FFFFFF));
        t.setOnClickListener(l);
        return t;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private LinearLayout.LayoutParams weighted(int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private GradientDrawable box(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(8));
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
