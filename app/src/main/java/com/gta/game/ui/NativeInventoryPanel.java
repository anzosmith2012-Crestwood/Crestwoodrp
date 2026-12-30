package com.gta.game.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;

/** Inventaire natif (dialogues "@inv"). Actions envoyees par /invact. Tailles en dp : rien ne deborde. */
public final class NativeInventoryPanel {
    public interface Listener { void command(String line); void closed(); }

    private static final int PANEL = 0xFA070B14, CARD = 0x0FFFFFFF, LINE = 0x14FFFFFF,
            MUTED = 0xFF8793A8, ACCENT = 0xFF4891FF, DANGER = 0xFFFF6370;
    private final Activity a;
    private final Listener l;
    private Dialog dialog;
    private JSONObject data = new JSONObject(), cat = new JSONObject();
    private LinearLayout tabs, hotbar, detail;
    private TextView ring;
    private ScrollView pop;
    private GridLayout grid;
    private TextView info, status;
    private int tab, amount = 1, cols = 4, cell;
    private String sel = "";

    public NativeInventoryPanel(Activity activity, Listener listener) {
        a = activity;
        l = listener;
        try (InputStream in = a.getAssets().open("inventory/catalog.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            cat = new JSONObject(out.toString("UTF-8"));
        } catch (Exception e) { android.util.Log.e("Crestwood", "inventory/catalog.json", e); }
    }

    public boolean isOpen() { return dialog != null && dialog.isShowing(); }
    public void dismiss() {
        if (dialog != null) { try { dialog.dismiss(); } catch (Exception ignored) { } dialog = null; }
    }

    public void show(String json) {
        if (a.isFinishing()) return;
        try {
            JSONObject d = new JSONObject(json);
            // mise a jour partielle : on garde les champs absents
            for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) { String k = it.next(); data.put(k, d.get(k)); }
            if (!isOpen()) build();
            render();
            String msg = d.optString("msg");
            status.setText(msg);
            status.setTextColor(d.optInt("ok", 1) == 1 ? 0xFF7CE6A0 : DANGER);
        } catch (Exception e) { android.util.Log.e("Crestwood", "inventaire", e); }
    }

    private int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int fill, int line) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), line);
        return g;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);   // ignore l'agrandissement de police du telephone
        t.setTextColor(color);
        return t;
    }

    private TextView button(String s, int fill, int color, Runnable r) {
        TextView b = text(s, 12, color);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(dp(8), dp(7), dp(8), dp(7));
        b.setBackground(box(fill, LINE));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private static LinearLayout.LayoutParams lp(int w, int h, float weight, int m) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(m, m, m, m);
        return p;
    }

    private void build() {
        dialog = new Dialog(a, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        // taille reelle de l'ecran (le dialogue passe en plein ecran plus bas)
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int sw = dm.widthPixels, sh = dm.heightPixels;
        cols = 5;
        // la case tient a la fois en hauteur (5 lignes) et en largeur (5 colonnes + barre rapide)
        cell = Math.min(sh * 135 / 1000, Math.min((sh - dp(100)) / 5 - dp(6), (sw * 74 / 100 - dp(40)) / 6 - dp(6)));

        FrameLayout root = new FrameLayout(a);
        GradientDrawable fond = new GradientDrawable();
        fond.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        fond.setGradientRadius(sw * 0.6f);
        fond.setGradientCenter(0.4f, 0.4f);
        fond.setColors(new int[]{0xF517294A, 0xFA070B14});
        root.setBackground(fond);
        decor(root, "broken_glass_effect.png", sh / 2, Gravity.TOP | Gravity.START, 0.5f);
        decor(root, "effect_paint.png", sh * 55 / 100, Gravity.TOP | Gravity.END, 0.35f);
        decor(root, "person_female.png", sh * 78 / 100, Gravity.BOTTOM | Gravity.START, 1f);

        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout side = new LinearLayout(a);
        side.setOrientation(LinearLayout.VERTICAL);
        TextView tip = text("\u24d8 Conseils d\u2019inventaire\nTouche un objet pour l\u2019utiliser, le donner ou le jeter.", 10, 0xFF9AA6BB);
        tip.setPadding(dp(10), dp(10), dp(10), dp(10));
        tip.setBackground(box(0x0CFFFFFF, 0));
        side.addView(tip);
        info = text("", 11, Color.WHITE);
        info.setPadding(dp(10), dp(6), dp(10), dp(6));
        info.setBackground(box(0x88000000, 0));
        side.addView(info, lp(-1, -2, 0, dp(3)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(sw * 19 / 100, -2);
        sp.rightMargin = dp(8);
        row.addView(side, sp);

        LinearLayout bag = new LinearLayout(a);
        bag.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ring = text("", 11, Color.WHITE);
        ring.setGravity(Gravity.CENTER);
        head.addView(ring, lp(dp(52), dp(52), 0, 0));
        tabs = new LinearLayout(a);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(tabs, lp(-2, -2, 0, dp(8)));
        bag.addView(head);
        grid = new GridLayout(a);
        grid.setColumnCount(cols);
        ScrollView s1 = new ScrollView(a);
        s1.addView(grid);
        bag.addView(s1, new LinearLayout.LayoutParams(-2, (cell + dp(6)) * 5));
        row.addView(bag);

        LinearLayout quick = new LinearLayout(a);
        quick.setOrientation(LinearLayout.VERTICAL);
        TextView label = text("RAPIDE", 10, MUTED);
        label.setSingleLine(true);
        label.setGravity(Gravity.CENTER);
        quick.addView(label, new LinearLayout.LayoutParams(-1, dp(52)));
        hotbar = new LinearLayout(a);
        hotbar.setOrientation(LinearLayout.VERTICAL);
        quick.addView(hotbar);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2, -2);
        hp.leftMargin = dp(12);
        row.addView(quick, hp);
        root.addView(row, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        status = text("", 11, MUTED);
        root.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));

        detail = new LinearLayout(a);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setPadding(dp(8), dp(8), dp(8), dp(8));
        pop = new ScrollView(a);
        pop.setBackground(box(0xFA0F1A30, 0));
        pop.addView(detail);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(dp(180), -1, Gravity.START);   // ne cache pas la barre rapide
        pp.setMargins(dp(8), dp(52), 0, dp(8));
        root.addView(pop, pp);

        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.END);
        cp.setMargins(0, dp(10), dp(14), 0);
        root.addView(button("\u2715", 0x14FFFFFF, Color.WHITE, () -> { dismiss(); l.closed(); }), cp);

        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> { dialog = null; l.closed(); });
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams at = win.getAttributes();
                at.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                win.setAttributes(at);
            }
            win.getDecorView().setPadding(0, 0, 0, 0);
            win.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            win.setLayout(-1, -1);
        }
    }

    private void decor(FrameLayout root, String file, int height, int gravity, float alpha) {
        ImageView v = new ImageView(a);
        v.setImageBitmap(bitmap("inventory/skin/" + file));
        v.setAdjustViewBounds(true);
        v.setAlpha(alpha);
        root.addView(v, new FrameLayout.LayoutParams(-2, height, gravity));
    }

    /** Anneau de poids : bleu, rouge au-dela de 90 %. */
    private void poids(float part) {
        android.graphics.drawable.LayerDrawable d = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                arc(0x18FFFFFF, 1f), arc(part > 0.9f ? 0xFFFF5A5A : 0xFF3B8CFF, part)});
        ring.setBackground(d);
    }

    private android.graphics.drawable.Drawable arc(int color, float part) {
        android.graphics.drawable.shapes.ArcShape shape = new android.graphics.drawable.shapes.ArcShape(-90, 360 * Math.min(1f, part));
        android.graphics.drawable.ShapeDrawable s = new android.graphics.drawable.ShapeDrawable(shape);
        s.getPaint().setAntiAlias(true);
        s.getPaint().setStyle(android.graphics.Paint.Style.STROKE);
        s.getPaint().setStrokeWidth(dp(4));
        s.getPaint().setColor(color);
        return new android.graphics.drawable.InsetDrawable(s, dp(3));
    }

    private JSONObject item(String id) {
        JSONObject items = cat.optJSONObject("items");
        JSONObject o = items == null ? null : items.optJSONObject(id);
        return o == null ? new JSONObject() : o;
    }

    private Bitmap bitmap(String path) {
        try (InputStream in = a.getAssets().open(path)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 2;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (IOException e) { return null; }
    }

    private View tile(String key, Bitmap icon, String label, String qty) {
        FrameLayout f = new FrameLayout(a);
        f.setBackground(box(CARD, key.equals(sel) ? ACCENT : LINE));
        ImageView img = new ImageView(a);
        img.setImageBitmap(icon);
        img.setPadding(dp(8), dp(6), dp(8), dp(18));
        f.addView(img, new FrameLayout.LayoutParams(-1, -1));
        TextView n = text(label, 10, Color.WHITE);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        n.setGravity(Gravity.CENTER);
        n.setPadding(dp(3), 0, dp(3), dp(3));
        f.addView(n, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        TextView q = text(qty, 10, MUTED);
        q.setPadding(dp(5), dp(2), dp(5), 0);
        f.addView(q, new FrameLayout.LayoutParams(-2, -2, Gravity.END));
        f.setOnClickListener(v -> { sel = key; amount = 1; render(); });
        return f;
    }

    private void add(View v) {
        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = cell;
        p.height = cell;
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        grid.addView(v, p);
    }

    private String clothTexture(JSONArray c) {
        JSONObject all = cat.optJSONObject("clothes");
        int model = c.optInt(2) != 0 ? 9 : 7;
        JSONArray list = all == null ? null : all.optJSONArray(model + "_" + c.optInt(0));
        return list == null ? "" : list.optString(c.optInt(1) - 1);
    }

    private void render() {
        if (grid == null) return;
        tabs.removeAllViews();
        LinearLayout titre = new LinearLayout(a);
        titre.setOrientation(LinearLayout.VERTICAL);
        LinearLayout ligne = new LinearLayout(a);
        ligne.setGravity(Gravity.CENTER_VERTICAL);
        TextView h1 = text(tab == 0 ? "Inventaire" : tab == 1 ? "Au sol" : "V\u00eatements", 20, Color.WHITE);
        h1.setTypeface(Typeface.DEFAULT_BOLD);
        h1.setOnClickListener(v -> { tab = 0; sel = ""; render(); });
        ligne.addView(h1);
        JSONArray sol = data.optJSONArray("ground");
        ligne.addView(button("\uD83D\uDDD1 " + (sol == null ? 0 : sol.length()), tab == 1 ? ACCENT : CARD, Color.WHITE, () -> {
            tab = tab == 1 ? 0 : 1; sel = ""; amount = 1; render();
            if (tab == 1) l.command("/invact refresh");
        }), lp(-2, dp(30), 0, dp(4)));
        ligne.addView(button("V\u00eatements", tab == 2 ? ACCENT : CARD, Color.WHITE, () -> {
            tab = tab == 2 ? 0 : 2; sel = ""; render();
        }), lp(-2, dp(30), 0, dp(2)));
        titre.addView(ligne);
        titre.addView(text("Ton sac : tes objets et affaires de la ville.", 10, MUTED));
        tabs.addView(titre);
        float kg = data.optInt("w") / 1000f, max = data.optInt("wmax", 50000) / 1000f;
        ring.setText(String.format(java.util.Locale.FRANCE, "%.1f\n/%.0f kg", kg, max));
        poids(max > 0 ? kg / max : 0);
        info.setText(String.format(java.util.Locale.FRANCE, "%,d $", data.optLong("cash")));

        grid.removeAllViews();
        detail.removeAllViews();
        JSONArray items = data.optJSONArray("items"), ground = data.optJSONArray("ground"), clothes = data.optJSONArray("clothes");
        if (tab == 0 && items != null) for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            String id = it.optString("id");
            add(tile(id, bitmap("inventory/items/" + id + ".png"), item(id).optString("name", id), "x" + it.optInt("qty")));
            if (id.equals(sel)) details(id, it.optInt("qty"));
        }
        if (tab == 1 && ground != null) for (int i = 0; i < ground.length(); i++) {
            JSONArray g = ground.optJSONArray(i);
            String id = g.optString(1), key = "g" + g.optInt(0);
            add(tile(key, bitmap("inventory/items/" + id + ".png"), item(id).optString("name", id), "x" + g.optInt(2)));
            if (key.equals(sel)) {
                title(item(id).optString("name", id), "");
                wide(button("Ramasser", ACCENT, Color.WHITE, () -> { l.command("/invact pick " + g.optInt(0)); sel = ""; }));
            }
        }
        if (tab == 2 && clothes != null) for (int i = 0; i < clothes.length(); i++) {
            JSONArray c = clothes.optJSONArray(i);
            String tex = clothTexture(c), key = "c" + c.optInt(0) + "_" + c.optInt(1);
            Bitmap b = bitmap("clothes/thumbs/" + (c.optInt(2) != 0 ? 9 : 7) + "/" + tex.replaceAll("\\.[^.]+$", "") + ".webp");
            if (b == null) b = bitmap("clothes/south/" + tex);
            add(tile(key, b, "N\u00b0 " + c.optInt(1), ""));
            if (key.equals(sel)) {
                title("V\u00eatement n\u00b0 " + c.optInt(1), "");
                wide(button("Porter", ACCENT, Color.WHITE, () -> l.command("/invact wear " + c.optInt(0) + " " + c.optInt(1))));
            }
        }
        pop.setVisibility(detail.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        while (grid.getChildCount() < 25) {
            TextView vide = text("+", 18, 0x30FFFFFF);
            vide.setGravity(Gravity.CENTER);
            vide.setBackground(box(0x0AFFFFFF, 0x0DFFFFFF));
            add(vide);
        }

        hotbar.removeAllViews();
        JSONArray slots = data.optJSONArray("slots");
        for (int k = 0; k < 5; k++) {
            final int slot = k + 1;
            String id = slots == null ? "" : slots.optString(k);
            final boolean assign = tab == 0 && !sel.isEmpty();
            FrameLayout q = new FrameLayout(a);
            GradientDrawable bord = box(0, 0);
            bord.setStroke(dp(1), assign ? ACCENT : 0x35FFFFFF, dp(4), dp(3));
            q.setBackground(bord);
            if (!id.isEmpty()) {
                ImageView img = new ImageView(a);
                img.setImageBitmap(bitmap("inventory/items/" + id + ".png"));
                img.setPadding(dp(7), dp(7), dp(7), dp(7));
                q.addView(img, new FrameLayout.LayoutParams(-1, -1));
            }
            TextView num = text(String.valueOf(slot), 9, MUTED);
            num.setPadding(dp(4), 0, 0, dp(2));
            q.addView(num, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM));
            q.setOnClickListener(v -> {
                if (assign) l.command("/invact slot " + slot + " " + (id.equals(sel) ? "none" : sel));
            });
            hotbar.addView(q, lp(cell, cell, 0, dp(3)));
        }
    }

    private void title(String name, String desc) {
        TextView t = text(name, 15, Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(4), dp(4), dp(4), dp(4));
        detail.addView(t);
        if (!desc.isEmpty()) {
            TextView d = text(desc, 11, MUTED);
            d.setPadding(dp(4), 0, dp(4), dp(6));
            detail.addView(d);
        }
    }

    private void wide(View v) { detail.addView(v, lp(-1, -2, 0, dp(3))); }

    private void details(String id, int owned) {
        JSONObject it = item(id);
        amount = Math.max(1, Math.min(amount, Math.min(owned, 99)));
        title(it.optString("name", id), it.optString("desc"));
        LinearLayout q = new LinearLayout(a);
        q.setGravity(Gravity.CENTER_VERTICAL);
        q.addView(button("\u2212", CARD, Color.WHITE, () -> { amount--; render(); }), lp(dp(40), -2, 0, 0));
        TextView n = text(String.valueOf(amount), 15, Color.WHITE);
        n.setGravity(Gravity.CENTER);
        q.addView(n, lp(0, -2, 1, 0));
        q.addView(button("+", CARD, Color.WHITE, () -> { amount++; render(); }), lp(dp(40), -2, 0, 0));
        wide(q);
        String use = it.optString("use");
        if (!use.isEmpty() && !use.equals("\u2014"))
            wide(button(use, ACCENT, Color.WHITE, () -> l.command("/invact use " + id + " 1")));
        wide(button("Jeter", CARD, DANGER, () -> l.command("/invact drop " + id + " " + amount)));
        JSONArray near = data.optJSONArray("near");
        if (near != null) for (int i = 0; i < near.length(); i++) {
            JSONArray p = near.optJSONArray(i);
            wide(button("Donner \u00e0 " + p.optString(1), CARD, Color.WHITE,
                    () -> l.command("/invact give " + id + " " + amount + " " + p.optInt(0))));
        }
        TextView hint = text("Touche une case 1-5 \u00e0 droite pour l'y placer.", 10, MUTED);
        hint.setPadding(dp(4), dp(4), dp(4), 0);
        detail.addView(hint);
    }
}
