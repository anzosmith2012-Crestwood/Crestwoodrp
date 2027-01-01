package com.gta.game.ui;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Immobilier natif (remplace assets/house/). */
public final class NativeHousePanel extends FrameLayout {
    public interface Callback {
        void onAction(String type, String arg);
        void onClose();
    }

    private static final String[] TYPES = {"Maison", "Studio", "Appartement", "Maison", "Grande maison", "Villa"};

    private final Callback cb;
    private final TextView title, bank, note, tabDoor, tabList;
    private final LinearLayout body;
    private JSONObject s = new JSONObject();
    private boolean list;
    private long skew;

    public NativeHousePanel(Context c, Callback callback) {
        super(c);
        CwMotion.attach(this);
        cb = callback;
        setClickable(true);
        setBackgroundColor(0x99000000);

        // brochure : photo fondue a gauche, fiche a droite
        LinearLayout sheet = box(c, LinearLayout.HORIZONTAL);
        sheet.setBackground(CwUi.box(c, 0xFFF4EFE4, 0));
        sheet.setClipToOutline(true);
        // finition C : trait sombre fin
        sheet.setBackground(CwUi.box(c, 0xFFF4EFE4, 0));
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            android.graphics.drawable.GradientDrawable edge = new android.graphics.drawable.GradientDrawable();
            edge.setColor(0);
            edge.setCornerRadius(d(12));
            edge.setStroke(d(2), 0xFF1F2A24);
            sheet.setForeground(edge);
        }
        LayoutParams p = new LayoutParams(d(680), -1, Gravity.CENTER);
        p.setMargins(0, d(20), 0, d(20));
        addView(sheet, p);

        FrameLayout photo = new FrameLayout(c);
        android.widget.ImageView img = new android.widget.ImageView(c);
        img.setImageResource(c.getResources().getIdentifier("cw_maison", "drawable", c.getPackageName()));
        img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        photo.addView(img, new LayoutParams(-1, -1));
        View fade = new View(c);
        fade.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.RIGHT_LEFT,
                new int[]{0xFFF4EFE4, 0x00F4EFE4, 0x00F4EFE4}));
        photo.addView(fade, new LayoutParams(-1, -1));
        sheet.addView(photo, new LinearLayout.LayoutParams(d(250), -1));

        LinearLayout panel = box(c, LinearLayout.VERTICAL);
        panel.setPadding(d(8), d(12), d(18), d(14));
        sheet.addView(panel, new LinearLayout.LayoutParams(0, -1, 1f));

        LinearLayout head = box(c, LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = box(c, LinearLayout.VERTICAL);
        title = CwUi.text(c, "Immobilier", 19f, 0xFF1F2A24, CwUi.black(c));
        bank = CwUi.text(c, "", 11f, 0xFF6B665C, CwUi.bold(c));
        titles.addView(title);
        titles.addView(bank);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        tabDoor = pill("Cette maison");
        tabDoor.setOnClickListener(v -> tab(false));
        head.addView(tabDoor, side());
        tabList = pill("Biens");
        tabList.setOnClickListener(v -> tab(true));
        head.addView(tabList, side());
        TextView close = pill("✕");
        close.setOnClickListener(v -> cb.onClose());
        head.addView(close, side());
        panel.addView(head);

        note = CwUi.text(c, "", 12f, 0xFF1F2A24, CwUi.bold(c));
        note.setPadding(0, d(6), 0, d(4));
        panel.addView(note);

        ScrollView scroll = new ScrollView(c);
        body = box(c, LinearLayout.VERTICAL);
        scroll.addView(body);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    public void apply(String json) {
        try {
            JSONObject o = new JSONObject(json);
            s = o;
            if (o.has("now")) skew = o.optLong("now") - System.currentTimeMillis() / 1000;
            if ("list".equals(o.optString("v")) && o.optJSONObject("h") == null) list = true;
            note.setText(o.optString("msg"));
            render();
        } catch (Exception e) {
            android.util.Log.e("CwHouse", "json", e);
        }
    }

    private void tab(boolean toList) {
        list = toList;
        render();
        cb.onAction("view", toList ? "list" : "door");
    }

    private void render() {
        Context c = getContext();
        select(tabDoor, !list);
        select(tabList, list);
        bank.setText("Banque " + money(s.optLong("bank")));
        body.removeAllViews();
        if (list) { renderList(); return; }
        JSONObject h = s.optJSONObject("h");
        if (h == null) {
            title.setText("Immobilier");
            line("Va devant la porte d'une maison, ou choisis-en une dans « Biens ».", 0xFF6B665C);
            return;
        }
        String owner = h.optString("owner").replace('_', ' ');
        boolean owned = !owner.isEmpty(), me = h.optInt("me") == 1, inside = h.optInt("in") == 1, locked = h.optInt("lock") == 1;
        title.setText(TYPES[type(h.optInt("t"))] + " #" + h.optInt("id"));
        line(me ? "Ta maison · " + (locked ? "fermée à clé" : "ouverte") : owned ? "À " + owner : "Aux enchères", 0xFF6B665C);
        line("Valeur " + money(h.optLong("price")) + "   ·   Tes biens " + s.optInt("mine") + " / " + s.optInt("max"), 0xFF1F2A24);

        if (!owned) {
            long offer = h.optLong("ab"), min = h.optLong("amin", h.optLong("aopen", 500000)), max = h.optLong("amax", 50000000);
            line(offer > 0 ? "Offre " + money(offer) + " par " + (h.optInt("atop") == 1 ? "toi" : h.optString("abn").replace('_', ' '))
                    + " · fin dans " + left(h.optLong("aend")) : "Aucune offre : l'enchère dure 24 h après la première.", 0xFF1F2A24);
            boolean blocked = h.optInt("atop") == 1 || s.optInt("mine") + s.optInt("atop") >= s.optInt("max");
            if (blocked) line(h.optInt("atop") == 1 ? "Tu as la meilleure offre." : "Tu as atteint ta limite de maisons.", 0xFF6B665C);
            else {
                EditText amount = amount(String.valueOf(min));
                LinearLayout r = row(amount);
                r.addView(button("+100 000", false, v -> amount.setText(String.valueOf(Math.min(max, value(amount) + 100000)))), side());
                r.addView(button("Enchérir", true, v -> {
                    long a = value(amount);
                    if (a < min) note.setText("Offre minimum : " + money(min));
                    else if (a > s.optLong("bank")) note.setText("Solde bancaire insuffisant.");
                    else confirm((TextView) v, "Confirmer " + money(a), () -> cb.onAction("bid", String.valueOf(a)));
                }), side());
                if (s.optLong("bank") >= max) body.addView(button("Achat immédiat · " + money(max), false,
                        v -> confirm((TextView) v, "Confirmer l'achat", () -> cb.onAction("bid", String.valueOf(max)))), below());
            }
        }

        LinearLayout acts = row(null);
        if (!inside && (me || !locked)) acts.addView(button(owned ? "Entrer" : "Visiter", true, v -> cb.onAction("enter", "")), side());
        if (me) {
            acts.addView(button(locked ? "Ouvrir la porte" : "Fermer à clé", false, v -> cb.onAction("lock", "")), side());
            long back = h.optLong("price") / 100 * s.optInt("sellPct", 60) + h.optLong("safe");
            acts.addView(button("Vendre · " + money(back), false,
                    v -> confirm((TextView) v, "Confirmer la vente", () -> cb.onAction("sell", ""))), side());
            line("Coffre-fort : " + money(h.optLong("safe")), 0xFF1F2A24);
            if (inside) {
                EditText amount = amount("");
                LinearLayout r = row(amount);
                r.addView(button("Déposer", true, v -> { if (value(amount) > 0) cb.onAction("deposit", String.valueOf(value(amount))); }), side());
                r.addView(button("Retirer", false, v -> { if (value(amount) > 0) cb.onAction("withdraw", String.valueOf(value(amount))); }), side());
            } else line("Le coffre est à l'intérieur.", 0xFF6B665C);
        }
    }

    private void renderList() {
        title.setText("Immobilier");
        JSONArray a = s.optJSONArray("list");
        if (a == null || a.length() == 0) { line("Aucune maison pour le moment.", 0xFF6B665C); return; }
        for (int i = 0; i < a.length(); i++) {
            JSONArray r = a.optJSONArray(i);
            if (r == null) continue;
            String id = String.valueOf(r.optInt(0));
            boolean mine = r.optInt(5) == 1;
            String info = mine ? (r.optInt(4) == 1 ? "Fermée à clé" : "Ouverte") + " · à toi"
                    : r.optLong(7) > 0 ? "Enchère " + money(r.optLong(7)) + " · " + left(r.optLong(8))
                    : "Départ " + money(r.optLong(9, r.optLong(2)));
            TextView t = CwUi.text(getContext(), TYPES[type(r.optInt(1))] + " #" + id + "\n" + info + " · " + r.optInt(6) + " m",
                    13f, 0xFF1F2A24, CwUi.medium(getContext()));
            t.setBackground(CwUi.box(getContext(), 0xFFE4DCCB, 0));
            t.setPadding(d(12), d(8), d(12), d(8));
            LinearLayout row = row(t);
            row.addView(button("Localiser", false, v -> cb.onAction("gps", id)), side());
        }
    }

    // ---- petits outils ----
    private void confirm(TextView b, String label, Runnable run) {   // deux appuis
        if (b.getText().toString().equals(label)) run.run(); else b.setText(label);
    }

    private static int type(int t) { return t >= 0 && t < TYPES.length ? t : 0; }

    private String left(long end) {
        long x = Math.max(0, end - System.currentTimeMillis() / 1000 - skew);
        return x >= 3600 ? x / 3600 + " h " + (x % 3600) / 60 + " min" : x / 60 + " min";
    }

    private static String money(long v) { return String.format(java.util.Locale.FRANCE, "%,d $", v); }

    private static long value(EditText e) {
        try { return Long.parseLong(e.getText().toString()); } catch (NumberFormatException x) { return 0; }
    }

    private void line(String text, int color) {
        TextView t = CwUi.text(getContext(), text, 13f, color, CwUi.medium(getContext()));
        t.setPadding(0, d(4), 0, d(4));
        body.addView(t);
    }

    private TextView button(String label, boolean primary, OnClickListener l) {
        TextView t = pill(label);
        t.setBackground(CwUi.box(getContext(), primary ? 0xFF8C3F2E : 0xFFE4DCCB, 0));
        t.setTextColor(primary ? 0xFFF4EFE4 : 0xFF1F2A24);
        t.setOnClickListener(l);
        return t;
    }

    private TextView pill(String label) {
        TextView t = CwUi.text(getContext(), label, 12f, 0xFF1F2A24, CwUi.bold(getContext()));
        t.setBackground(CwUi.box(getContext(), 0xFFE4DCCB, 0));
        t.setGravity(Gravity.CENTER);
        t.setPadding(d(12), d(9), d(12), d(9));
        CwMotion.press(t);
        return t;
    }

    private EditText amount(String text) {
        EditText e = new EditText(getContext());
        e.setText(text);
        e.setHint("Montant");
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(9)});
        e.setTextSize(13f);
        e.setTextColor(0xFF1F2A24);
        e.setHintTextColor(0xFF6B665C);
        e.setBackground(CwUi.box(getContext(), 0xFFE4DCCB, 0));
        e.setPadding(d(12), d(9), d(12), d(9));
        return e;
    }

    /** Ligne ajoutee au contenu ; le premier element prend la largeur restante. */
    private LinearLayout row(View first) {
        LinearLayout r = box(getContext(), LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        if (first != null) r.addView(first, new LinearLayout.LayoutParams(0, -2, 1f));
        body.addView(r, below());
        return r;
    }

    private void select(TextView chip, boolean on) {
        chip.setBackground(CwUi.box(getContext(), on ? 0xFF1F2A24 : 0xFFE4DCCB, 0));
        chip.setTextColor(on ? 0xFFF4EFE4 : 0xFF1F2A24);
    }

    private LinearLayout.LayoutParams side() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = d(8);
        return p;
    }

    private LinearLayout.LayoutParams below() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = d(8);
        return p;
    }

    private static LinearLayout box(Context c, int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation);
        return l;
    }

    private int d(float v) { return CwUi.dp(getContext(), v); }
}
