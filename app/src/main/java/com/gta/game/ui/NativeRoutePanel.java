package com.gta.game.ui;

import android.app.Activity;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Police routiere native (remplace assets/routiere/). Theme orange. Le serveur re-verifie chaque action. */
public final class NativeRoutePanel extends FrameLayout {
    public interface Listener { void action(String id); }
    private NativeRouteMenu menu;

    private static final int ACCENT = 0xFFF97316, DARK = 0xFA17100A;
    private static final String[] TABS = {"Contr\u00f4le", "Vitesse", "Intervention", "Balisage"};
    private static final String[][] TILES = {
        {"radar|Radar|V\u00e9hicules proches|n", "recherches|Recherch\u00e9s|Personnes signal\u00e9es|n", "effectifs|Effectifs|Agents en ligne|n", "mdt|MDT police|Fiches et amendes|n"},
        {"flash60|60|Ville \u00b7 km/h|n", "flash90|90|Route \u00b7 km/h|n", "flash120|120|Voie rapide \u00b7 km/h|n", "flashoff|Retirer|Mon radar|d"},
        {"controle|Contr\u00f4ler|Permis, amendes, plaque|n", "amende|Amende|Choisir un motif|n", "immobiliser|Immobiliser|Bloquer ou lib\u00e9rer|n", "restituer|Rendre|Le permis|n", "suspendre|Suspendre|Le permis|c", "fourriere|Fourri\u00e8re|Mise en fourri\u00e8re|c"},
        {"herse|Herse|Cr\u00e8ve les pneus|n", "barriere|Barri\u00e8re|Bloque la voie|n", "cone|C\u00f4ne|Signale un danger|n", "retirer|Retirer|Le plus proche|d", "toutretirer|Tout retirer|Mes objets|d"}};

    private final Activity activity;
    private final Listener listener;
    private final LinearLayout tabs, grid;
    private final TextView who;
    private int page;

    public NativeRoutePanel(Activity activity, Listener listener) {
        super(activity);
        CwMotion.attach(this);
        this.activity = activity;
        this.listener = listener;
        setClickable(true);
        setBackgroundColor(0x99000000);
        setVisibility(GONE);

        FrameLayout panel = new FrameLayout(activity);
        panel.setBackground(CwUi.box(activity, DARK, ACCENT));
        panel.setClipToOutline(true);
        ImageView back = image("fond.jpg");
        back.setScaleType(ImageView.ScaleType.CENTER_CROP);
        panel.addView(back, new LayoutParams(-1, -1));
        android.view.View shade = new android.view.View(activity);
        shade.setBackgroundColor(0x8C0A0706);
        panel.addView(shade, new LayoutParams(-1, -1));

        LinearLayout body = box(LinearLayout.HORIZONTAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(12));

        LinearLayout side = box(LinearLayout.VERTICAL);
        side.setGravity(Gravity.CENTER_HORIZONTAL);
        side.setBackground(CwUi.box(activity, 0xD917100A, 0x44F97316));
        side.setPadding(dp(8), dp(8), dp(8), dp(8));
        side.addView(image("logo.png"), new LinearLayout.LayoutParams(dp(58), dp(58)));
        who = CwUi.text(activity, "", 10f, CwUi.MUTED, CwUi.medium(activity));
        who.setGravity(Gravity.CENTER);
        side.addView(who);
        tabs = box(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, 0, 1f);
        tp.topMargin = dp(8);
        side.addView(tabs, tp);
        body.addView(side, new LinearLayout.LayoutParams(dp(128), -1));

        LinearLayout main = box(LinearLayout.VERTICAL);
        LinearLayout head = box(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(CwUi.text(activity, "POLICE ROUTI\u00c8RE", 20f, 0xFFFFFFFF, CwUi.black(activity)),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView help = CwUi.primaryButton(activity, "RENFORT");
        help.setBackground(CwUi.box(activity, 0xFFDC2626, 0));
        help.setOnClickListener(v -> run("renfort"));
        head.addView(help, new LinearLayout.LayoutParams(dp(108), dp(34)));
        TextView x = CwUi.ghostButton(activity, "\u2715");
        x.setOnClickListener(v -> close());
        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(dp(38), dp(34));
        xp.leftMargin = dp(8);
        head.addView(x, xp);
        main.addView(head);
        grid = box(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, 0, 1f);
        gp.topMargin = dp(10);
        main.addView(grid, gp);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -1, 1f);
        mp.leftMargin = dp(12);
        body.addView(main, mp);
        panel.addView(body, new LayoutParams(-1, -1));

        int w = Math.min(dp(660), activity.getResources().getDisplayMetrics().widthPixels - dp(24));
        int h = Math.min(dp(330), activity.getResources().getDisplayMetrics().heightPixels - dp(16));
        addView(panel, new LayoutParams(w, h, Gravity.CENTER));
    }

    private ImageView image(String file) {
        ImageView v = new ImageView(activity);
        try (java.io.InputStream in = activity.getAssets().open("routiere/img/" + file)) {
            v.setImageBitmap(android.graphics.BitmapFactory.decodeStream(in));
        } catch (java.io.IOException ignored) { }
        return v;
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }

    public void open(String name) {
        who.setText(name == null ? "" : name.replace('_', ' '));
        page = 0;
        render();
        setVisibility(VISIBLE);
        bringToFront();
    }

    public void close() { setVisibility(GONE); }

    private void interaction() {
        close();
        if (menu == null) {
            menu = new NativeRouteMenu(activity, listener);
            activity.addContentView(menu, NativeRouteMenu.place(activity));
        }
        menu.setVisibility(VISIBLE);
        menu.bringToFront();
    }

    private void run(String id) {
        close();
        listener.action(id);
    }

    private void render() {
        tabs.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            final int n = i;
            TextView t = CwUi.text(activity, TABS[i], 11.5f, 0xFFFFFFFF, CwUi.bold(activity));
            t.setGravity(Gravity.CENTER);
            t.setBackground(CwUi.box(activity, i == page ? ACCENT : 0x14FFFFFF, 0));
            t.setOnClickListener(v -> {
                if (n == 2) { interaction(); return; }     // Intervention : petit menu, jeu visible
                page = n;
                render();
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1f);
            if (i > 0) p.topMargin = dp(6);
            tabs.addView(t, p);
        }
        grid.removeAllViews();
        String[] list = TILES[page];
        int columns = list.length > 4 ? 4 : 2;
        LinearLayout line = null;
        for (int i = 0; i < ((list.length + columns - 1) / columns) * columns; i++) {
            if (i % columns == 0) {
                line = box(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1f);
                if (i > 0) p.topMargin = dp(8);
                grid.addView(line, p);
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i % columns > 0) p.leftMargin = dp(8);
            line.addView(i < list.length ? tile(list[i].split("\\|")) : new android.view.View(activity), p);
        }
    }

    private LinearLayout tile(String[] d) {
        LinearLayout t = box(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        boolean red = !d[3].equals("n");
        t.setBackground(CwUi.box(activity, red ? 0xD97F1D1D : 0xD9251A10, red ? 0x66F87171 : 0x66F97316));
        TextView title = CwUi.text(activity, d[1], 15f, 0xFFFFFFFF, CwUi.black(activity));
        TextView sub = CwUi.text(activity, d[2], 10f, 0xFFD6C3B0, CwUi.medium(activity));
        sub.setPadding(0, dp(5), 0, 0);
        int size = TILES[page].length > 4 ? dp(28) : dp(44);
        t.addView(image(d[0] + ".png"), new LinearLayout.LayoutParams(size, size));
        title.setPadding(0, dp(6), 0, 0);
        t.addView(title);
        t.addView(sub);
        final boolean[] armed = {false};
        t.setOnClickListener(v -> {
            if (d[3].equals("c") && !armed[0]) {        // double appui pour les sanctions
                armed[0] = true;
                sub.setText("Touche encore");
                t.postDelayed(() -> { armed[0] = false; sub.setText(d[2]); }, 3000);
                return;
            }
            run(d[0]);
        });
        return t;
    }

    private void add(LinearLayout parent, LinearLayout child, int height, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, height);
        p.topMargin = top;
        parent.addView(child, p);
    }

    private LinearLayout box(int orientation) {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(orientation);
        return l;
    }

    private int dp(float v) { return CwUi.dp(activity, v); }
}
