package com.gta.game.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;

/** Station-service native. Le serveur reste seul juge du prix, du vehicule et de l'argent. */
public final class NativeFuelPanel extends FrameLayout {
    public interface Callback {
        void onFill(int percent, String pay);
        void onClose();
    }

    private final Callback callback;
    private final LinearLayout panel;
    private JSONObject data = new JSONObject();
    private int pick = 100;

    public NativeFuelPanel(Context c, Callback cb) {
        super(c);
        CwMotion.attach(this);
        callback = cb;
        setClickable(true);
        setBackgroundColor(0x66000000);
        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        panel.setPadding(d(16), d(12), d(16), d(14));
        int width = Math.min(d(460), getResources().getDisplayMetrics().widthPixels - d(32));
        addView(panel, new LayoutParams(width, -2, Gravity.CENTER));
        setVisibility(View.GONE);
    }

    public boolean isOpen() { return getVisibility() == View.VISIBLE; }

    public void open(String json) {
        try {
            data = new JSONObject(json);
        } catch (Exception e) {
            return;
        }
        if (!isOpen()) pick = 100;
        setVisibility(View.VISIBLE);
        render();
    }

    public void close() { setVisibility(View.GONE); }

    private void render() {
        Context c = getContext();
        panel.removeAllViews();
        final double fuel = Math.max(0, Math.min(100, data.optDouble("fuel", 0)));
        final int price = data.optInt("price", 6);
        final boolean car = data.optInt("vid") != 0 && data.optInt("bike") == 0;
        final boolean card = data.optInt("card") != 0;

        LinearLayout head = row();
        head.addView(CwUi.text(c, "Station-service", 17f, CwUi.TEXT, CwUi.black(c)), weight());
        TextView x = CwUi.chip(c, "✕", false);
        x.setOnClickListener(v -> callback.onClose());
        head.addView(x);
        panel.addView(head, spaced());
        line(data.optString("veh", "") + (car ? "  ·  " + price + " $ par %" : ""), CwUi.MUTED);
        line("Liquide " + money(data.optLong("cash")) + "   ·   Banque " + (card ? money(data.optLong("bank")) : "—"), CwUi.MUTED);
        if (!data.optString("msg").isEmpty())
            line(data.optString("msg"), data.optInt("ok", 1) != 0 ? 0xFF4ADE80 : 0xFFF87171);
        if (!car) {
            line(data.optInt("bike") != 0 ? "Un vélo n'a pas besoin d'essence." : "Gare ton véhicule à côté de la pompe.", CwUi.TEXT);
            return;
        }

        line("Réservoir : " + Math.round(fuel) + " %", CwUi.TEXT);
        ProgressBar bar = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress((int) Math.round(fuel));
        bar.setProgressTintList(ColorStateList.valueOf(fuel < 15 ? 0xFFF87171 : 0xFF4ADE80));
        panel.addView(bar, spaced());

        if (pick <= fuel) pick = 100;
        LinearLayout opts = row();
        for (final int p : new int[]{25, 50, 75, 100}) {
            TextView b = CwUi.chip(c, p == 100 ? "Plein" : p + " %", pick == p);
            b.setGravity(Gravity.CENTER);
            b.setEnabled(p > fuel + .5);
            b.setAlpha(b.isEnabled() ? 1f : .35f);
            b.setOnClickListener(v -> { pick = p; render(); });
            opts.addView(b, weight());
        }
        panel.addView(opts, spaced());

        final long cost = (long) Math.ceil(Math.max(0, pick - fuel) * price);
        LinearLayout pay = row();
        TextView cash = CwUi.primaryButton(c, "Payer " + money(cost) + " en espèces");
        cash.setEnabled(pick > fuel + .5);
        cash.setOnClickListener(v -> { v.setEnabled(false); callback.onFill(pick, "cash"); });
        pay.addView(cash, weight());
        if (card) {
            TextView bank = CwUi.ghostButton(c, "Carte");
            bank.setOnClickListener(v -> { v.setEnabled(false); callback.onFill(pick, "bank"); });
            pay.addView(bank);
        }
        panel.addView(pay, spaced());
    }

    private void line(String s, int color) {
        panel.addView(CwUi.text(getContext(), s, 12f, color, CwUi.bold(getContext())), spaced());
    }
    private LinearLayout row() {
        LinearLayout l = new LinearLayout(getContext());
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private static LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1f); }
    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = d(8);
        return lp;
    }
    private static String money(long v) { return String.format(Locale.FRANCE, "%,d $", v); }
    private int d(float v) { return CwUi.dp(getContext(), v); }
}
