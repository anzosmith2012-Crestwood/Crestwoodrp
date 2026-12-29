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

    private static final int PANEL = 0xF215171C, CARD = 0xFF22252C, LINE = 0xFF2A2E37,
            MUTED = 0xFF9AA0AC, ACCENT = 0xFF3B82FF, DANGER = 0xFFFF6370;
    private final Activity a;
    private final Listener l;
    private Dialog dialog;
    private JSONObject data = new JSONObject(), cat = new JSONObject();
    private LinearLayout tabs, hotbar, detail;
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
        int sw = a.getResources().getDisplayMetrics().widthPixels, sh = a.getResources().getDisplayMetrics().heightPixels;
        int w = Math.min(sw * 94 / 100, dp(860)), h = Math.min(sh * 92 / 100, dp(520));
        int detailW = Math.max(dp(180), w * 34 / 100);
        cols = Math.max(3, (w - detailW - dp(24)) / dp(82));
        cell = (w - detailW - dp(24)) / cols - dp(6);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.setBackground(box(PANEL, LINE));

        LinearLayout head = new LinearLayout(a);
        head.setGravity(Gravity.CENTER_VERTICAL);
        tabs = new LinearLayout(a);
        head.addView(tabs);
        info = text("", 12, MUTED);
        info.setSingleLine(true);
        info.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.setGravity(Gravity.END);
        head.addView(info, lp(0, -2, 1, dp(6)));
        head.addView(button("\u2715", CARD, Color.WHITE, () -> { dismiss(); l.closed(); }), lp(dp(36), dp(34), 0, 0));
        root.addView(head);

        LinearLayout body = new LinearLayout(a);
        grid = new GridLayout(a);
        grid.setColumnCount(cols);
        ScrollView s1 = new ScrollView(a);
        s1.addView(grid);
        body.addView(s1, lp(0, -1, 1, 0));
        detail = new LinearLayout(a);
        detail.setOrientation(LinearLayout.VERTICAL);
        ScrollView s2 = new ScrollView(a);
        s2.addView(detail);
        body.addView(s2, lp(detailW, -1, 0, dp(4)));
        root.addView(body, lp(-1, 0, 1, 0));

        status = text("", 11, MUTED);
        status.setSingleLine(true);
        root.addView(status);
        hotbar = new LinearLayout(a);
        root.addView(hotbar);

        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> { dialog = null; l.closed(); });
        dialog.show();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(w, h);
        }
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
        String[] names = {"Sac", "Au sol", "V\u00eatements"};
        for (int i = 0; i < names.length; i++) {
            final int t = i;
            tabs.addView(button(names[i], i == tab ? ACCENT : CARD, Color.WHITE, () -> {
                tab = t; sel = ""; amount = 1; render();
                if (t == 1) l.command("/invact refresh");
            }), lp(-2, dp(34), 0, dp(2)));
        }
        info.setText(String.format(java.util.Locale.FRANCE, "%.1f / %.0f kg   \u00b7   %d $",
                data.optInt("w") / 1000f, data.optInt("wmax", 50000) / 1000f, data.optLong("cash")));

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
        if (detail.getChildCount() == 0)
            title(grid.getChildCount() == 0 ? "Rien ici." : "Touche un objet.", "");

        hotbar.removeAllViews();
        JSONArray slots = data.optJSONArray("slots");
        for (int k = 0; k < 5; k++) {
            final int slot = k + 1;
            String id = slots == null ? "" : slots.optString(k);
            final boolean assign = tab == 0 && !sel.isEmpty();
            hotbar.addView(button(slot + "  " + (id.isEmpty() ? "\u2014" : item(id).optString("name", id)), CARD,
                    id.isEmpty() ? MUTED : Color.WHITE, () -> {
                        if (assign) l.command("/invact slot " + slot + " " + (id.equals(sel) ? "none" : sel));
                    }), lp(0, dp(34), 1, dp(2)));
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
        TextView hint = text("Touche une case 1-5 en bas pour l'y placer.", 10, MUTED);
        hint.setPadding(dp(4), dp(4), dp(4), 0);
        detail.addView(hint);
    }
}
