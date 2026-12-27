package com.crestwood.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.text.NumberFormat;
import java.util.Locale;

/** Armurerie native (boutique + gestion staff), animee. Le serveur re-verifie tout. */
public class GunShopView extends FrameLayout {

    public interface Callback {
        void onAction(String command);   // suite de "/gunact "
        void onClose();
    }

    private static final int RED = 0xFFE5484D, CARD = 0xFF1B1C21, PANEL = 0xF5111216, GREY = 0xFF2C2E35;

    private final Activity activity;
    private final Callback callback;
    private final LinearLayout panel, grid, extras;
    private final TextView title, money, message;
    private boolean open, closing;

    public GunShopView(Activity a, Callback cb) {
        super(a);
        activity = a;
        callback = cb;
        setBackgroundColor(0xB0000000);
        setClickable(true);
        setVisibility(GONE);

        panel = column();
        panel.setBackground(shape(PANEL, 18, 0));
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        LayoutParams lp = new LayoutParams(-1, -1, Gravity.CENTER);
        lp.setMargins(dp(36), dp(18), dp(36), dp(18));
        addView(panel, lp);

        LinearLayout head = row();
        title = text("", 22, Color.WHITE, true);
        money = text("", 13, 0xFFB8BCC6, false);
        TextView close = button("Fermer", GREY, v -> callback.onClose());
        head.addView(title);
        head.addView(money, new LinearLayout.LayoutParams(0, -2, 1f));
        money.setGravity(Gravity.END);
        money.setPadding(0, 0, dp(14), 0);
        head.addView(close);
        panel.addView(head);

        View line = new View(a);
        line.setBackgroundColor(RED);
        panel.addView(line, new LinearLayout.LayoutParams(dp(64), dp(3)));
        message = text("", 13, Color.WHITE, true);
        panel.addView(message);

        ScrollView scroll = new ScrollView(a);
        LinearLayout body = column();
        extras = column();
        grid = column();
        body.addView(extras);
        body.addView(grid);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    public boolean isOpen() { return open; }

    public void open(String json) {
        boolean animate = !open || closing;
        open = true;
        closing = false;
        animate().cancel();
        setVisibility(VISIBLE);
        bringToFront();
        render(json, animate);
        if (animate) {
            setAlpha(0f);
            animate().alpha(1f).setDuration(180).withEndAction(null).start();
            panel.setTranslationY(dp(90));
            panel.setScaleX(0.92f);
            panel.setScaleY(0.92f);
            panel.animate().translationY(0).scaleX(1f).scaleY(1f).setDuration(420)
                    .setInterpolator(new OvershootInterpolator(1.1f)).start();
        }
    }

    public void update(String json) {
        if (open && !closing) render(json, false);
    }

    public void close() {
        if (!open) return;
        open = false;
        closing = true;
        panel.animate().translationY(dp(60)).scaleX(0.95f).scaleY(0.95f).setDuration(160).start();
        animate().alpha(0f).setDuration(180).withEndAction(() -> {
            closing = false;
            if (!open) setVisibility(GONE);
        }).start();
    }

    private void render(String json, boolean animate) {
        try {
            JSONObject o = new JSONObject(json);
            boolean admin = o.optInt("adm") == 1;
            title.setText(admin ? "ARMURERIE · GESTION" : "ARMURERIE");
            money.setText("Liquide " + price(o.optInt("cash")) + "   Banque " + price(o.optInt("balance")));
            String msg = o.optString("msg");
            message.setText(msg);
            message.setTextColor(o.optInt("ok") == 1 ? 0xFF4ADE80 : RED);
            if (!msg.isEmpty()) {
                message.setScaleX(1.15f);
                message.setAlpha(0f);
                message.setPivotX(0);
                message.animate().alpha(1f).scaleX(1f).setDuration(300).start();
            }

            extras.removeAllViews();
            if (admin) renderPoints(o.optJSONArray("shops"));
            else if (o.optInt("canAdm") == 1) {
                extras.addView(button("Gestion staff", GREY, v -> callback.onAction("admin")), wrap());
            }

            grid.removeAllViews();
            JSONArray items = o.getJSONArray("items");
            LinearLayout line = null;
            for (int i = 0; i < items.length(); i++) {
                if (i % 4 == 0) {
                    line = row();
                    line.setWeightSum(4);
                    grid.addView(line);
                }
                View card = card(items.getJSONObject(i), admin);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
                cp.setMargins(dp(4), dp(4), dp(4), dp(4));
                line.addView(card, cp);
                if (animate) {
                    card.setAlpha(0f);
                    card.setTranslationY(dp(34));
                    card.animate().alpha(1f).translationY(0).setStartDelay(120 + i * 55L).setDuration(320)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }
            }
            if (items.length() == 0) grid.addView(text("Aucune arme en vente.", 14, 0xFFB8BCC6, false));
        } catch (Exception e) {
            message.setText("Données illisibles.");
        }
    }

    private void renderPoints(JSONArray shops) {
        extras.addView(button("+ Placer une armurerie ici", RED, v -> callback.onAction("place")), wrap());
        if (shops == null) return;
        HorizontalScrollView hs = new HorizontalScrollView(activity);
        LinearLayout list = row();
        for (int i = 0; i < shops.length(); i++) {
            JSONObject s = shops.optJSONObject(i);
            if (s == null) continue;
            int id = s.optInt("id");
            list.addView(button("Supprimer #" + id + " (" + s.optInt("x") + ", " + s.optInt("y") + ")", GREY,
                    v -> new AlertDialog.Builder(activity)
                            .setTitle("Supprimer l'armurerie #" + id + " ?")
                            .setPositiveButton("Supprimer", (d, w) -> callback.onAction("del " + id))
                            .setNegativeButton("Annuler", null).show()), wrap());
        }
        hs.addView(list);
        extras.addView(hs);
    }

    private View card(JSONObject it, boolean admin) {
        final String id = it.optString("id").replaceAll("[^a-z0-9_]", "");
        final String name = it.optString("n");
        final int cost = it.optInt("price");
        final int raw = it.optInt("raw");

        LinearLayout c = column();
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setBackground(shape(CARD, 14, 0x33FFFFFF));
        c.setPadding(dp(8), dp(8), dp(8), dp(8));

        ImageView icon = new ImageView(activity);
        try (InputStream in = activity.getAssets().open("inventory/items/" + id + ".png")) {
            icon.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
        } catch (Exception ignored) { }
        c.addView(icon, new LinearLayout.LayoutParams(-1, dp(58)));
        int qty = it.optInt("qty", 1);
        c.addView(text(qty > 1 ? name + "  x" + qty : name, 13, Color.WHITE, true));
        c.addView(text(admin ? (raw > 0 ? price(raw) : "Pas en vente") : price(cost), 14, RED, true));

        if (admin) {
            c.addView(button("Fixer le prix", GREY, v -> askPrice(id, name, raw)));
        } else {
            LinearLayout pay = row();
            pay.addView(button("Espèces", RED, v -> callback.onAction("buy " + id + " cash")), wrap());
            pay.addView(button("Carte", GREY, v -> callback.onAction("buy " + id + " card")), wrap());
            c.addView(pay);
        }
        return c;
    }

    private void askPrice(String id, String name, int current) {
        EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(9)});
        input.setText(String.valueOf(current));
        input.setSelectAllOnFocus(true);
        new AlertDialog.Builder(activity)
                .setTitle("Prix : " + name)
                .setMessage("0 = retirer de la vente")
                .setView(input)
                .setPositiveButton("Valider", (d, w) -> {
                    String v = input.getText().toString().trim();
                    if (!v.isEmpty()) callback.onAction("price " + id + " " + v);
                })
                .setNegativeButton("Annuler", null).show();
    }

    private static String price(int v) { return NumberFormat.getIntegerInstance(Locale.FRANCE).format(v) + " $"; }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(activity);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams wrap() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, -2);
        p.setMargins(dp(3), dp(4), dp(3), 0);
        return p;
    }

    private GradientDrawable shape(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView button(String label, int color, OnClickListener click) {
        TextView b = text(label, 12, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(shape(color, 9, 0));
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        b.setOnClickListener(click);
        b.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(70).start();
            else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL)
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
            return false;
        });
        return b;
    }
}
