package com.gta.game.ui;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Boutique 24/7 native (remplace assets/shop/). Le serveur reste seul juge des prix et de l'argent. */
public final class NativeShopPanel extends FrameLayout {
    public interface Callback {
        void onBuy(String item, int qty, String pay);
        void onClose();
    }

    private static final String[][] CATALOG = {
        {"eau_kirene", "Eau Kirène", "Boissons", "Eau minérale. Soif +40, un peu de santé."},
        {"vody", "Vody Vodka Energy", "Boissons", "Canette de vodka énergisante (18 %)."},
        {"soda", "Soda", "Boissons", "Soda bien frais. Soif +30."},
        {"hamburger", "Hamburger", "Nourriture", "Faim +35 et un peu de santé."},
        {"frites", "Frites", "Nourriture", "Faim +20 et un peu de santé."},
        {"pizza", "Pizza", "Nourriture", "Faim +40 et de la santé."},
        {"iphone_orange", "iPhone Orange", "Téléphonie", "Smartphone, finition orange cuivré."},
        {"iphone_noir", "iPhone Titane Noir", "Téléphonie", "Smartphone, finition titane noir."},
        {"carte_sim", "Carte SIM", "Téléphonie", "Donne un numéro à ton téléphone."},
        {"enceinte_jbl", "Enceinte JBL", "Accessoires", "Enceinte Bluetooth portable."},
        {"apple_watch", "Apple Watch", "Accessoires", "Montre connectée, bracelet noir."},
        {"talkie", "Talkie-walkie", "Accessoires", "Parler sur une fréquence radio."},
        {"tablette_job", "Tablette Job", "Accessoires", "Emplois, service et missions."},
        {"gilet_tactique", "Gilet tactique", "Équipement", "Donne 100 d'armure."},
        {"liasse_billets", "Liasse de billets", "Divers", "Une liasse de billets."},
    };
    private static final String[] CATS = {"Tout", "Nourriture", "Boissons", "Téléphonie", "Accessoires", "Équipement", "Divers"};

    private static final class Item { String id; long price; int owned; }

    private final Callback callback;
    private final List<Item> items = new ArrayList<>();
    private final LinearLayout cats, grid, detail;
    private final TextView title, wallet, message;
    private String cat = "Tout", sel = "", pay = "cash";
    private int qty = 1, maxBuy = 10, tax;
    private long cash, balance;
    private boolean card, busy, cheapFirst;

    private final Runnable unlock = () -> { busy = false; renderDetail(); };

    public NativeShopPanel(Context c, Callback cb) {
        super(c);
        CwMotion.attach(this);
        callback = cb;
        setClickable(true);
        setBackgroundColor(0x99000000);

        LinearLayout panel = column(c);
        panel.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        panel.setPadding(d(14), d(10), d(14), d(12));
        LayoutParams plp = new LayoutParams(-1, -1);
        plp.setMargins(d(24), d(16), d(24), d(16));
        addView(panel, plp);

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        title = CwUi.text(c, "Boutique", 17f, CwUi.TEXT, CwUi.black(c));
        wallet = CwUi.text(c, "", 12f, CwUi.MUTED, CwUi.bold(c));
        wallet.setPadding(d(12), 0, d(12), 0);
        TextView close = CwUi.chip(c, "✕", false);
        close.setOnClickListener(v -> callback.onClose());
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(wallet);
        head.addView(close);
        panel.addView(head);

        message = CwUi.text(c, "", 12f, CwUi.ACCENT, CwUi.bold(c));
        message.setPadding(0, d(6), 0, d(6));
        panel.addView(message);

        LinearLayout body = new LinearLayout(c);
        cats = column(c);
        grid = column(c);
        detail = column(c);
        body.addView(scroll(c, cats), new LinearLayout.LayoutParams(0, -1, 1.1f));
        body.addView(scroll(c, grid), new LinearLayout.LayoutParams(0, -1, 3f));
        body.addView(scroll(c, detail), new LinearLayout.LayoutParams(0, -1, 2f));
        panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
        setVisibility(View.GONE);
    }

    public boolean isOpen() { return getVisibility() == View.VISIBLE; }

    /** Ouvre ou met a jour. Retourne false si le JSON est inutilisable. */
    public boolean open(String json) {
        try {
            JSONObject o = new JSONObject(json);
            JSONArray list = o.optJSONArray("items");
            if (list != null) {
                items.clear();
                for (int i = 0; i < list.length(); i++) {
                    JSONObject e = list.getJSONObject(i);
                    Item it = new Item();
                    it.id = e.optString("id").replaceAll("[^a-z0-9_]", "");
                    it.price = e.optLong("price");
                    it.owned = e.optInt("owned");
                    if (!it.id.isEmpty()) items.add(it);
                }
            }
            title.setText(o.optString("shopName", "Boutique"));
            cash = o.optLong("cash");
            balance = o.optLong("balance");
            card = o.optInt("card") != 0;
            maxBuy = Math.max(1, o.optInt("max", 10));
            tax = o.optInt("tax");
            if (!card) pay = "cash";
            message.setText(o.optString("msg"));
            message.setTextColor(o.optInt("ok", 1) != 0 ? 0xFF4ADE80 : 0xFFF87171);
            if (!isOpen()) { cat = "Tout"; qty = 1; }
            if (find(sel) == null) sel = items.isEmpty() ? "" : items.get(0).id;
            removeCallbacks(unlock);
            busy = false;
            setVisibility(View.VISIBLE);
            render();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void close() {
        removeCallbacks(unlock);
        setVisibility(View.GONE);
    }

    private void render() {
        Context c = getContext();
        wallet.setText("Liquide " + money(cash) + "   ·   Banque " + (card ? money(balance) : "—"));

        cats.removeAllViews();
        for (String name : CATS) {
            int n = 0;
            for (Item it : items) if (name.equals("Tout") || info(it.id)[2].equals(name)) n++;
            if (n == 0) continue;
            TextView b = CwUi.chip(c, name + "  " + n, name.equals(cat));
            b.setOnClickListener(v -> { cat = name; render(); });
            cats.addView(b, spaced());
        }
        TextView sort = CwUi.ghostButton(c, cheapFirst ? "Prix croissant ✓" : "Trier par prix");
        sort.setPadding(d(6), d(8), d(6), d(8));
        sort.setOnClickListener(v -> { cheapFirst = !cheapFirst; render(); });
        cats.addView(sort, spaced());

        List<Item> shownItems = new ArrayList<>();
        for (Item it : items) if (cat.equals("Tout") || info(it.id)[2].equals(cat)) shownItems.add(it);
        if (cheapFirst) java.util.Collections.sort(shownItems, (a, b) -> Long.compare(a.price, b.price));
        grid.removeAllViews();
        LinearLayout row = null;
        for (int i = 0; i < shownItems.size(); i++) {
            if (i % 3 == 0) { row = new LinearLayout(c); grid.addView(row, new LinearLayout.LayoutParams(-1, -2)); }
            final Item it = shownItems.get(i);
            LinearLayout cell = column(c);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(d(6), d(8), d(6), d(8));
            cell.setBackground(CwUi.box(c, it.id.equals(sel) ? CwUi.BG_CARD_ON : CwUi.BG_CARD, it.id.equals(sel) ? CwUi.ACCENT : 0));
            cell.addView(icon(it.id), new LinearLayout.LayoutParams(d(48), d(48)));
            cell.addView(centered(info(it.id)[1], 10.5f, CwUi.TEXT));
            boolean tooDear = it.price > Math.max(cash, card ? balance : 0);
            cell.addView(centered(money(it.price), 11f, tooDear ? 0xFFF87171 : CwUi.MUTED));
            if (it.owned > 0) cell.addView(centered("Sac : " + it.owned, 9.5f, CwUi.ACCENT));
            cell.setOnClickListener(v -> { if (!it.id.equals(sel)) { sel = it.id; qty = 1; } render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            lp.setMargins(d(3), d(3), d(3), d(3));
            row.addView(cell, lp);
        }
        if (row != null) for (int i = row.getChildCount(); i < 3; i++) row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        renderDetail();
    }

    private void renderDetail() {
        Context c = getContext();
        detail.removeAllViews();
        final Item it = find(sel);
        if (it == null) return;
        detail.setPadding(d(10), 0, 0, 0);
        detail.addView(CwUi.eyebrow(c, info(it.id)[2]), spaced());
        detail.addView(CwUi.text(c, info(it.id)[1], 15f, CwUi.TEXT, CwUi.black(c)), spaced());
        detail.addView(CwUi.text(c, info(it.id)[3], 11f, CwUi.MUTED, CwUi.medium(c)), spaced());

        final long funds = pay.equals("card") ? balance : cash;
        final int room = Math.max(0, 99 - it.owned);
        final int limit = Math.max(1, Math.min(maxBuy, room));
        qty = Math.max(1, Math.min(qty, limit));

        LinearLayout q = new LinearLayout(c);
        q.setGravity(Gravity.CENTER_VERTICAL);
        q.addView(step("−", () -> qty--));
        TextView n = CwUi.text(c, String.valueOf(qty), 15f, CwUi.TEXT, CwUi.black(c));
        n.setGravity(Gravity.CENTER);
        q.addView(n, new LinearLayout.LayoutParams(0, -2, 1f));
        q.addView(step("+", () -> qty++));
        q.addView(step("MAX", () -> qty = (int) Math.max(1, Math.min(limit, it.price > 0 ? funds / it.price : limit))));
        detail.addView(q, spaced());

        LinearLayout p = new LinearLayout(c);
        TextView esp = CwUi.chip(c, "Espèces", pay.equals("cash"));
        esp.setOnClickListener(v -> { pay = "cash"; renderDetail(); });
        p.addView(esp, new LinearLayout.LayoutParams(0, -2, 1f));
        if (card) {
            TextView cb = CwUi.chip(c, "Carte", pay.equals("card"));
            cb.setOnClickListener(v -> { pay = "card"; renderDetail(); });
            p.addView(cb, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        detail.addView(p, spaced());

        final long total = it.price * qty;
        final boolean poor = total > funds;
        detail.addView(CwUi.text(c, "Total : " + money(total) + (tax > 0 ? "  (TVA " + tax + " % incluse)" : ""), 12f, CwUi.TEXT, CwUi.bold(c)), spaced());
        TextView buy = CwUi.primaryButton(c, room == 0 ? "SAC PLEIN" : poor ? "IL MANQUE " + money(total - funds) : "ACHETER");
        buy.setPadding(d(8), d(12), d(8), d(12));
        buy.setEnabled(!busy && !poor && room > 0);
        buy.setOnClickListener(v -> {
            if (busy) return;
            busy = true;
            renderDetail();
            postDelayed(unlock, 3000); // si le serveur ne repond pas
            callback.onBuy(it.id, qty, pay);
        });
        detail.addView(buy, spaced());
    }

    private TextView step(String label, Runnable action) {
        TextView t = CwUi.chip(getContext(), label, false);
        t.setOnClickListener(v -> { action.run(); renderDetail(); });
        return t;
    }

    private ImageView icon(String id) {
        ImageView v = new ImageView(getContext());
        try (InputStream in = getContext().getAssets().open("inventory/items/" + id + ".png")) {
            v.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (Exception ignored) { }
        return v;
    }

    private Item find(String id) {
        for (Item it : items) if (it.id.equals(id)) return it;
        return null;
    }

    private static String[] info(String id) {
        for (String[] e : CATALOG) if (e[0].equals(id)) return e;
        return new String[]{id, id, "Divers", ""};
    }

    private static String money(long v) { return String.format(Locale.FRANCE, "%,d $", v); }

    private int d(float v) { return CwUi.dp(getContext(), v); }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static ScrollView scroll(Context c, View child) {
        ScrollView s = new ScrollView(c);
        s.addView(child);
        return s;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = d(7);
        return lp;
    }

    private TextView centered(String s, float sp, int color) {
        TextView t = CwUi.text(getContext(), s, sp, color, CwUi.bold(getContext()));
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, d(3), 0, 0);
        return t;
    }
}
