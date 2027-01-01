package com.gta.game.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Vestiaire de faction natif (remplace assets/locker/). Le serveur re-verifie faction et distance. */
public final class NativeLockerPanel extends FrameLayout {
    public interface Callback {
        void onAction(String type, String arg);
        void onClose();
    }

    private final Callback callback;
    private final LinearLayout content;
    private JSONObject data = new JSONObject();
    private int female, belt, vest, hat, variant;

    public NativeLockerPanel(Context c, Callback cb) {
        super(c);
        CwMotion.attach(this);
        callback = cb;
        setClickable(true);

        ScrollView scroll = new ScrollView(c);
        scroll.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(d(16), d(12), d(16), d(14));
        scroll.addView(content);
        // panneau a droite : le personnage reste visible a gauche
        int w = Math.round(c.getResources().getDisplayMetrics().widthPixels * 0.40f);
        LayoutParams lp = new LayoutParams(w, -1, Gravity.END);
        lp.setMargins(0, d(12), d(12), d(12));
        addView(scroll, lp);
        setVisibility(View.GONE);
    }

    public boolean isOpen() { return getVisibility() == View.VISIBLE; }

    /** Ouvre ou met a jour. Retourne false si le JSON est inutilisable. */
    public boolean open(String json) {
        try {
            data = new JSONObject(json);
            female = data.optInt("female");
            belt = data.optInt("belt", 1);
            vest = data.optInt("vest", 1);
            hat = data.optInt("hat");
            if (data.optInt("variant", -1) >= 0) variant = data.optInt("variant");
            else if (!isOpen()) variant = 0;
            setVisibility(View.VISIBLE);
            render();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void close() { setVisibility(View.GONE); }

    private void render() {
        Context c = getContext();
        content.removeAllViews();
        boolean police = data.optInt("police", 1) != 0;
        boolean uniform = data.optInt("uniform") != 0;

        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(CwUi.text(c, "Vestiaire " + data.optString("facName", "Police"), 16f, CwUi.TEXT, CwUi.black(c)),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = CwUi.chip(c, "✕", false);
        close.setOnClickListener(v -> callback.onClose());
        head.addView(close);
        content.addView(head, spaced());
        content.addView(CwUi.eyebrow(c, "Grade : " + data.optString("rankName", "—") + "  ·  "
                + (uniform ? "En tenue de service" : "Tenue civile")), spaced());

        String msg = data.optString("msg");
        if (!msg.isEmpty()) content.addView(CwUi.text(c, msg, 12f, data.optInt("ok") != 0 ? 0xFF4ADE80 : 0xFFF87171, CwUi.bold(c)), spaced());

        if (police) {
            LinearLayout g = row();
            g.addView(choice("Homme", female == 0, () -> female = 0), cell());
            g.addView(choice("Femme", female == 1, () -> female = 1), cell());
            section("Modèle", g);

            JSONArray pieces = data.optJSONArray(female == 1 ? "piecesF" : "pieces");
            if (pieces != null && pieces.length() == 5) {
                // chaque piece de la faction se choisit separement
                pieceSections(pieces);
                if (female == 0) {
                    LinearLayout b = row();
                    int on = uniform && data.optInt("female") == 0 ? data.optInt("belt") : -1;
                    b.addView(choice("Aucune", on == 0, () -> callback.onAction("piece", "5 0 0")), cell());
                    b.addView(choice("Ceinture", on == 1, () -> callback.onAction("piece", "5 1 0")), cell());
                    section("Ceinture", b);
                }
            } else {
            int variants = data.optInt(female == 1 ? "variantsF" : "variants", data.optInt("variants"));
            if (variant >= variants) variant = 0;
            if (variants > 0) {
                LinearLayout r = null;
                LinearLayout box = column();
                for (int i = 0; i < variants; i++) {
                    if (i % 3 == 0) { r = row(); box.addView(r, spaced()); }
                    final int k = i;
                    r.addView(choice("Tenue " + (i + 1), variant == i, () -> { variant = k; vest = 1; hat = 1; }), cell());
                }
                section("Uniforme", box);
            }

            LinearLayout eq = row();
            eq.addView(choice("Ceinture", belt == 1, () -> belt = 1 - belt), cell());
            eq.addView(choice("Gilet", vest == 1, () -> vest = 1 - vest), cell());
            eq.addView(choice("Béret / casquette", hat == 1, () -> hat = 1 - hat), cell());
            section("Équipement", eq);

            LinearLayout pre = row();
            pre.addView(preset("Patrouille", 1, 1, 0), cell());
            pre.addView(preset("Cérémonie", 1, 0, 1), cell());
            pre.addView(preset("Complète", 1, 1, 1), cell());
            pre.addView(preset("Sobre", 0, 0, 0), cell());
            content.addView(pre, spaced());

            TextView wear = CwUi.primaryButton(c, uniform ? "METTRE À JOUR LA TENUE" : "ENFILER LA TENUE DE SERVICE");
            wear.setPadding(d(8), d(12), d(8), d(12));
            wear.setOnClickListener(v -> callback.onAction("wear", female + " " + belt + " " + vest + " " + hat + " " + variant));
            content.addView(wear, spaced());
            }
        } else {
            // autres factions : liste des tenues envoyee par le serveur [[index, skin], ...]
            JSONArray outfits = data.optJSONArray("outfits");
            LinearLayout box = column();
            if (outfits != null) for (int i = 0; i < outfits.length(); i++) {
                JSONArray o = outfits.optJSONArray(i);
                if (o == null) continue;
                final int index = o.optInt(0);
                box.addView(choice("Tenue " + (index + 1), data.optInt("worn", -1) == index,
                        () -> callback.onAction("wear", String.valueOf(index))), spaced());
            }
            if (box.getChildCount() == 0) box.addView(CwUi.text(c, "Aucune tenue pour ta faction.", 12f, CwUi.MUTED, CwUi.medium(c)));
            section("Tenues", box);
        }

        if (uniform) {
            TextView civil = CwUi.ghostButton(c, "REPRENDRE MA TENUE CIVILE");
            civil.setPadding(d(8), d(11), d(8), d(11));
            civil.setOnClickListener(v -> callback.onAction("civil", ""));
            content.addView(civil, spaced());
        }

        JSONArray gear = data.optJSONArray("gear");
        if (gear != null && gear.length() > 0) {
            LinearLayout box = column();
            LinearLayout r = null;
            for (int i = 0; i < gear.length(); i++) {
                JSONArray e = gear.optJSONArray(i);
                if (e == null) continue;
                if (r == null || r.getChildCount() == 2) { r = row(); box.addView(r, spaced()); }
                final String key = e.optString(0);
                String info = e.optString(2);
                TextView b = CwUi.chip(c, info.isEmpty() ? e.optString(1) : e.optString(1) + "\n" + info, false);
                b.setOnClickListener(v -> callback.onAction("gear", key));
                r.addView(b, cell());
            }
            section("Armurerie", box);
            int stock = data.optInt("stock", -1);
            if (stock >= 0) content.addView(CwUi.text(c, "Munitions de la faction : " + stock, 11f, CwUi.MUTED, CwUi.medium(c)), spaced());
        }
    }

    private void pieceSections(JSONArray pieces) {
        String[] titles = {"Hauts", "Bas", "Chaussures", "Gilets", "Chapeaux"};
        JSONArray cur = data.optJSONArray("cur");
        for (int s = 0; s < 5; s++) {
            JSONArray list = pieces.optJSONArray(s);
            if (list == null || list.length() == 0) continue;
            final int slot = s;
            int worn = female == data.optInt("female") && cur != null && cur.length() == 5 ? cur.optInt(s, -1) : -1;
            LinearLayout box = column();
            LinearLayout r = null;
            // gilet et chapeau peuvent etre retires (0)
            int extra = s >= 3 ? 1 : 0;
            for (int i = 0; i < list.length() + extra; i++) {
                final int num = i < extra ? 0 : list.optInt(i - extra);
                if (i % 4 == 0) { r = row(); box.addView(r, spaced()); }
                r.addView(choice(num == 0 ? "Aucun" : "N° " + num, worn == num,
                        () -> callback.onAction("piece", slot + " " + num + " " + female)), cell());
            }
            while (r.getChildCount() < 4) r.addView(new View(getContext()), cell());
            section(titles[s], box);
        }
    }

    private TextView choice(String label, boolean on, Runnable action) {
        TextView t = CwUi.chip(getContext(), label, on);
        t.setOnClickListener(v -> { action.run(); if (isOpen()) render(); });
        return t;
    }

    private TextView preset(String label, int b, int v, int h) {
        return choice(label, belt == b && vest == v && hat == h, () -> { belt = b; vest = v; hat = h; });
    }

    private void section(String title, View body) {
        content.addView(CwUi.eyebrow(getContext(), title), spaced());
        content.addView(body, spaced());
    }

    private int d(float v) { return CwUi.dp(getContext(), v); }

    private LinearLayout row() { return new LinearLayout(getContext()); }

    private LinearLayout column() {
        LinearLayout l = row();
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams spaced() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = d(7);
        return lp;
    }

    private LinearLayout.LayoutParams cell() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        lp.setMargins(d(2), 0, d(2), 0);
        return lp;
    }
}
