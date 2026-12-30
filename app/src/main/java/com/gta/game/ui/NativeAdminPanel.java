package com.gta.game.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;

/** Panneau admin natif : onglets Joueurs et Serveur. Factions, Monde et Staff : commandes natives. */
public final class NativeAdminPanel {
    public interface Listener {
        void command(String action, int id, String arg);
        void closed();
        void openWeb();
    }

    // action, libelle, niveau, question posee (vide = envoi direct), valeur proposee
    private static final String[][] ACTIONS = {
        {"goto","Aller vers","1","","","Te téléporter"}, {"spec","Observer","1","","","Mode spectateur"}, {"specoff","Arrêter l'observation","1","","","Revenir"},
        {"getinfo","Infos","1","","","Ping, argent, IP"}, {"respawn","Respawn","1","","","Le faire réapparaître"}, {"fixveh","Réparer véhicule","1","","","Son véhicule"},
        {"unfreeze","Dégeler","1","","","Débloquer"}, {"unmute","Rendre la parole","1","","","Débloque le chat"}, {"heal","Soigner","2","","","Vie + gilet"},
        {"bring","Amener","2","","","Le téléporter à toi"}, {"freeze","Geler","2","","","Bloquer"}, {"slap","Claque","2","","","Le soulever"}, {"mute","Rendre muet","2","","","Bloque le chat"},
        {"warn","Avertir","2","Raison","Règlement","3 = expulsion"}, {"sethp","Vie","2","0 à 100","100","0 à 100"}, {"armour","Gilet","2","0 à 100","100","0 à 100"},
        {"kick","Expulser","3","Raison","Comportement","Avec raison"}, {"jail","Prison","3","Minutes (1 à 60)","10","En minutes"}, {"unjail","Libérer","3","","","Sortir de prison"},
        {"disarm","Désarmer","3","Confirmer ?","","Retire les armes"}, {"kill","Tuer","3","Confirmer ?","","Mort immédiate"}, {"resetwarns","Effacer avertis.","3","","","Remet à 0"},
        {"setvw","Monde virtuel","3","0 à 9999","0","0 à 9999"}, {"setint","Intérieur","3","0 à 255","0","0 à 255"},
        {"setfaction","Faction","4","Numéro de faction puis grade (0 = retirer)","1 1","Toutes les factions"}, {"setrank","Grade de faction","4","Numéro du grade","1","Selon sa faction"},
        {"setgang","Gang","4","Gang (1 à 4, 0 = retirer) puis grade","1 1","CB, JB, SK, RV"}, {"setgangrank","Grade de gang","4","1 à 4","1","Recrue à Chef"},
        {"setskin","Skin","4","0 à 311","0","0 à 311"}, {"god","Invincible","4","","","Activer / couper"},
        {"ban","Bannir","5","Jours (0 = définitif) puis raison","0 Règlement","Avec durée"}, {"givegun","Donner une arme","5","ID et munitions","24 200","ID + balles"},
        {"jetpack","Jetpack","5","","","À pied seulement"}, {"delveh","Renvoyer véhicule","5","","","À son point"},
        {"makeadmin","Rôle staff","7","Niveau 0 à 10","0","Niveau 0 à 10"}, {"givemoney","Donner du liquide","8","Montant","1000","Liquide"},
        {"givebank","Argent en banque","8","Montant","5000","Compte bancaire"}
    };
    // action, libelle, niveau, question, valeur
    private static final String[][] SERVER = {
        {"/bureauemploi","Placer le bureau d'emploi","4","",""}, {"/supprbureau","Supprimer le bureau d'emploi","4","",""},
        {"/creerjob","Créer un job","4","",""}, {"/supprjob","Supprimer un job","4","",""},
        {"/garageadd","Placer un garage ici","6","Nom du garage","Garage central"}, {"/garagespawn","Sortie du garage (au volant)","6","Num\u00e9ro du garage","1"},
        {"/garagedel","Supprimer un garage","6","Num\u00e9ro du garage","1"}, {"/garages","Liste des garages","6","",""},
        {"/sauverveh","Sauvegarder véhicule","4","",""}, {"/supprveh","Supprimer véhicule","4","",""},
        {"announce","Annonce dans le chat","2","Message",""}, {"screen","Texte à l'écran","2","Message",""},
        {"clearchat","Effacer le chat","2","",""}, {"healall","Soigner tout le monde","4","",""},
        {"freezeall","Geler tout le monde","5","Confirmer ?",""}, {"unfreezeall","Dégeler tout le monde","5","",""},
        {"vehicle","Créer un véhicule","5","Nom ou numéro (400 à 611)","411"}, {"weather","Météo","5","0 à 45","1"},
        {"time","Heure","5","0 à 23","12"}, {"tpxyz","Aller à X Y Z","4","X Y Z","1481 -1771 18"},
        {"gmx","Redémarrer le serveur","9","Tous les joueurs seront déconnectés. Confirmer ?",""}
    };

    private static final int PANEL = 0xFA0B1220, RAIL = 0xFF0F1A30, RAISED = 0x14FFFFFF, FIELD = 0xFF080E1A, LINE = 0x1FFFFFFF,
            SOFT = 0xFFC4C9D4, MUTED = 0xFFA0A0A0, ACCENT = 0xFF4891FF, ACCENT_SOFT = 0x334891FF, DANGER = 0xFFFF6370, GOLD = 0xFFFFB454;
    private static final String[] ROLES = {"Joueur", "Assistant", "Modérateur", "Modérateur+", "Administrateur", "Administrateur+",
            "Chef administrateur", "Gestionnaire", "Responsable", "Développeur", "Fondateur"};
    private static final String OTHERS = " goto spec bring freeze slap mute warn kick jail disarm kill ban makeadmin ", DANGERS = " mute warn kick jail disarm kill ban ";
    private LinearLayout tabs, side;
    private TextView role;
    private int me = -1;
    private int page;                 // 0 joueurs / serveur, 1 reports, 6 commandes
    private JSONObject repData = new JSONObject();
    private String draft = "", cmdQuery = "";
    private static final String[] REP_CATS = {"Question", "Bug", "Signalement", "Remboursement", "Autre"};
    private static final String[] REP_QUICK = {"Salut ! Je regarde ça tout de suite.", "J'arrive vers toi.",
            "Peux-tu me donner plus de détails ?", "C'est réglé de mon côté, tout est bon pour toi ?"};

    private final Activity activity;
    private final Listener listener;
    private Dialog dialog;
    private LinearLayout left, right;
    private TextView title, status;
    private EditText search;
    private JSONArray players = new JSONArray();
    private int lvl, sel = -1;
    private boolean server;
    private int catTab = 6;          // onglet de commandes affiche
    private JSONArray facs = new JSONArray();   // factions + grades envoyes par le serveur ("x":"fac")
    private static final String[] GANGS = {"Cold Blooded", "Jungle Boys", "Silent Killers", "Royal Vipers"};
    private static final String[] GANG_RANKS = {"Recrue", "Soldat", "Lieutenant", "Chef"};
    private static final String[] TAB_CATS = {"", "", "|Factions|Gangs|", "|Monde|Immobilier|Lieux|Garages|Mappings|PNJ|Pêche|Location de vélo|Véhicules|", "", "|Staff|"};

    public NativeAdminPanel(Activity a, Listener l) { activity = a; listener = l; }
    public boolean isOpen() { return dialog != null && dialog.isShowing(); }
    public void dismiss() { if (dialog != null) { try { dialog.dismiss(); } catch (Exception ignored) { } dialog = null; } }

    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }

    private GradientDrawable box(int fill, int line, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius > 0 ? Math.max(radius, 10) : 0));
        if (line != 0) g.setStroke(dp(1), line);
        return g;
    }

    private Button button(String label, int fill, int line, int color, Runnable r) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 11);
        b.setTextColor(color);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setBackground(box(fill, line, 4));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(dp(30));
        b.setPadding(dp(10), dp(6), dp(10), dp(6));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private static LinearLayout.LayoutParams margins(LinearLayout.LayoutParams p, int m) { p.setMargins(m, m, m, m); return p; }

    private View divider() {
        View v = new View(activity);
        v.setBackgroundColor(LINE);
        return v;
    }

    private LinearLayout card() {
        LinearLayout c = column();
        c.setBackground(box(RAISED, LINE, 4));
        c.setPadding(dp(12), dp(9), dp(12), dp(9));
        return c;
    }

    private TextView avatar(String name) {
        StringBuilder ini = new StringBuilder();
        for (String part : name.split("[_\\s.]+")) if (!part.isEmpty() && ini.length() < 2) ini.append(part.charAt(0));
        TextView t = text(ini.toString().toUpperCase(), 13);
        t.setTextColor(ACCENT);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setBackground(box(ACCENT_SOFT, 0, 4));
        return t;
    }

    private TextView text(String s, int sp) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, Math.max(10, sp - 1));
        t.setTextColor(Color.WHITE);
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private void build() {
        dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout root = new LinearLayout(activity);
        root.setBackground(box(PANEL, 0x1FFFFFFF, 16));
        root.setClipToOutline(true);

        LinearLayout rail = column();
        rail.setBackgroundColor(RAIL);
        LinearLayout brand = column();
        brand.setPadding(dp(14), dp(10), dp(14), dp(10));
        TextView name = text("Crestwood", 17);
        name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        brand.addView(name);
        TextView sub = text("Administration", 11);
        sub.setTextColor(MUTED);
        brand.addView(sub);
        rail.addView(brand);
        rail.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        tabs = column();
        tabs.setPadding(0, dp(6), dp(6), dp(6));
        ScrollView ts = new ScrollView(activity);
        ts.addView(tabs);
        rail.addView(ts);
        root.addView(rail, new LinearLayout.LayoutParams(Math.min(dp(150), activity.getResources().getDisplayMetrics().widthPixels * 19 / 100), -1));

        LinearLayout main = column();
        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(6), dp(10), dp(6));
        title = text("", 13);
        title.setTextColor(SOFT);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        role = text("", 11);
        role.setTextColor(GOLD);
        role.setPadding(dp(10), dp(3), dp(10), dp(3));
        role.setBackground(box(0, GOLD, 4));
        head.addView(role);
        head.addView(button("↻", RAISED, LINE, SOFT, () -> { listener.command("refresh", 0, ""); listener.command("replist", 0, ""); }), margins(new LinearLayout.LayoutParams(dp(38), dp(38)), dp(3)));
        head.addView(button("✕", RAISED, LINE, SOFT, () -> { dismiss(); listener.closed(); }), margins(new LinearLayout.LayoutParams(dp(38), dp(38)), dp(3)));
        main.addView(head);
        main.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        status = text("", 11);
        status.setPadding(dp(14), 0, dp(14), 0);
        status.setVisibility(View.GONE);
        main.addView(status);

        LinearLayout body = new LinearLayout(activity);
        body.setPadding(dp(14), dp(10), dp(14), dp(10));
        side = column();
        search = new EditText(activity);
        search.setHint("Rechercher un joueur ou un ID");
        search.setTextColor(0xFFECEEF2);
        search.setHintTextColor(MUTED);
        search.setTextSize(13);
        search.setSingleLine(true);
        search.setBackground(box(FIELD, LINE, 10));
        search.setPadding(dp(12), dp(9), dp(12), dp(9));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { renderList(); }
            public void afterTextChanged(Editable e) { }
        });
        side.addView(search);
        left = column();
        ScrollView s1 = new ScrollView(activity);
        s1.addView(left);
        side.addView(s1);
        body.addView(side, new LinearLayout.LayoutParams(0, -1, 38));
        right = column();
        ScrollView s2 = new ScrollView(activity);
        s2.addView(right);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -1, 62);
        rp.leftMargin = dp(12);
        body.addView(s2, rp);
        main.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(main, new LinearLayout.LayoutParams(0, -1, 1));

        android.widget.FrameLayout fond = new android.widget.FrameLayout(activity);
        fond.setBackgroundColor(0x99050810);
        android.util.DisplayMetrics m = new android.util.DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        fond.addView(root, new android.widget.FrameLayout.LayoutParams(
                Math.min(m.widthPixels * 86 / 100, dp(1040)), m.heightPixels * 88 / 100, Gravity.CENTER));
        dialog.setContentView(fond);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> { dialog = null; listener.closed(); });
        dialog.show();
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                android.view.WindowManager.LayoutParams at = w.getAttributes();
                at.layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setAttributes(at);
            }
            w.getDecorView().setPadding(0, 0, 0, 0);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            w.setLayout(-1, -1);
        }
    }

    private void renderTabs() {
        tabs.removeAllViews();
        String[] names = {"Joueurs", "Reports", "Factions", "Monde", "Serveur", "Staff", "Commandes"};
        for (int i = 0; i < names.length; i++) {
            final int t = i;
            boolean on = page == 6 ? i == catTab : page != 0 ? i == page : (server ? i == 4 : i == 0);
            LinearLayout line = new LinearLayout(activity);
            View mark = new View(activity);
            mark.setBackgroundColor(on ? ACCENT : 0);
            line.addView(mark, new LinearLayout.LayoutParams(dp(3), -1));
            Button b = button(names[i], on ? RAISED : 0, 0, on ? 0xFFECEEF2 : MUTED, () -> {
                if (t == 0 || t == 4) { page = 0; server = t == 4; render(); }
                else if (t == 1) { page = 1; server = false; render(); listener.command("replist", 0, ""); }
                else { page = 6; server = false; catTab = t; cmdQuery = ""; render(); }
            });
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.leftMargin = dp(5);
            line.addView(b, bp);
            tabs.addView(line, margins(new LinearLayout.LayoutParams(-1, -2), dp(1)));
        }
    }

    public void show(String json) {
        if (activity.isFinishing()) return;
        try {
            JSONObject d = new JSONObject(json);
            boolean fresh = !isOpen();
            if (fresh) build();
            if ("fac".equals(d.optString("x"))) {
                facs = d.getJSONArray("fac");
                if (page == 0 || (page == 6 && catTab == 2)) render();
            }
            if (d.has("players")) {   // les envois partiels ("x":...) concernent les onglets web
                players = d.getJSONArray("players");
                lvl = d.optInt("lvl", lvl);
                if (sel < 0) sel = d.optInt("me", -1);
                int c = d.optInt("count");
                title.setText(c + (c > 1 ? " joueurs en ligne" : " joueur en ligne"));
                role.setText(d.optString("role", "") + " · niv. " + lvl);
                me = d.optInt("me", me);
                render();
            }
            if (!d.optString("msg", "").isEmpty()) {
                status.setText(d.optString("msg"));
                status.setVisibility(View.VISIBLE);
                status.setTextColor(d.optInt("ok", 1) == 1 ? 0xFF7CE6A0 : 0xFFFF8A95);
            }
            // "replist" fait aussi envoyer les factions et les gangs par le serveur
            if (fresh) listener.command("replist", 0, "");
        } catch (Exception e) {
            if (status != null) status.setText("Données illisibles : " + e.getMessage());
        }
    }

    private void render() {
        renderTabs();
        side.setVisibility(server || page == 6 ? View.GONE : View.VISIBLE);
        search.setVisibility(page == 0 ? View.VISIBLE : View.GONE);
        if (page == 1) { renderReports(); return; }
        if (page == 6) { renderCommands(); return; }
        renderList();
        renderActions();
    }

    private void renderList() {
        if (left == null || page != 0) return;
        left.removeAllViews();
        String q = search.getText().toString().toLowerCase();
        for (int i = 0; i < players.length(); i++) {
            JSONObject p = players.optJSONObject(i);
            if (p == null) continue;
            final int id = p.optInt("id");
            String n = p.optString("n");
            if (!n.toLowerCase().contains(q) && !String.valueOf(id).equals(q)) continue;
            boolean on = id == sel;
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            row.setBackground(box(on ? RAISED : 0, on ? 0x1FFFFFFF : 0, 4));
            row.addView(avatar(n), new LinearLayout.LayoutParams(dp(34), dp(34)));
            LinearLayout info = column();
            info.setPadding(dp(10), 0, 0, 0);
            TextView t = text(n + (id == me ? " (toi)" : ""), 13);
            t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            info.addView(t);
            TextView sub = text("ID " + id + " · " + p.optInt("p") + " ms", 10);
            sub.setTextColor(MUTED);
            info.addView(sub);
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            if (p.optInt("l") > 0) {
                TextView tag = text("Niv. " + p.optInt("l"), 10);
                tag.setTextColor(GOLD);
                tag.setPadding(dp(6), dp(2), dp(6), dp(2));
                tag.setBackground(box(0, GOLD, 4));
                row.addView(tag);
            }
            row.setOnClickListener(v -> { sel = id; render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(4);
            left.addView(row, lp);
        }
    }

    private void bar(LinearLayout parent, String label, int value, int color) {
        LinearLayout c = column();
        int v = Math.max(0, Math.min(100, value));
        TextView t = text(label + " · " + v + "%", 10);
        t.setTextColor(MUTED);
        c.addView(t);
        LinearLayout track = new LinearLayout(activity);
        track.setBackground(box(FIELD, 0, 3));
        track.setWeightSum(100);
        View fill = new View(activity);
        fill.setBackground(box(color, 0, 3));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(6), v));
        c.addView(track, new LinearLayout.LayoutParams(-1, dp(6)));
        parent.addView(c, margins(new LinearLayout.LayoutParams(0, -2, 1), dp(5)));
    }

    private void renderActions() {
        if (page != 0) return;
        right.removeAllViews();
        JSONObject who = null;
        for (int i = 0; i < players.length(); i++) {
            JSONObject p = players.optJSONObject(i);
            if (p != null && p.optInt("id") == sel) who = p;
        }
        if (!server) {
            if (who == null) {
                TextView t = text("Choisis un joueur dans la liste pour afficher les actions.", 13);
                t.setTextColor(MUTED);
                right.addView(t);
                return;
            }
            LinearLayout head = card();
            LinearLayout line = new LinearLayout(activity);
            line.addView(avatar(who.optString("n")), new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout info = column();
            info.setPadding(dp(12), 0, 0, 0);
            TextView n = text(who.optString("n"), 16);
            n.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            info.addView(n);
            int l = Math.max(0, Math.min(10, who.optInt("l")));
            TextView sub = text("ID " + sel + " · " + who.optInt("p") + " ms · " + ROLES[l], 11);
            sub.setTextColor(MUTED);
            info.addView(sub);
            JSONObject f = faction(who.optInt("f"));
            if (f != null) {
                JSONArray rk = f.optJSONArray("rk");
                String grade = rk == null ? "" : rk.optString(who.optInt("r") - 1);
                TextView fl = text(f.optString("n") + (grade.isEmpty() ? "" : " \u00b7 " + grade), 11);
                fl.setTextColor(GOLD);
                info.addView(fl);
            }
            line.addView(info);
            head.addView(line);
            LinearLayout bars = new LinearLayout(activity);
            bar(bars, "Vie", who.optInt("h"), DANGER);
            bar(bars, "Gilet", who.optInt("a"), 0xFFABABAB);
            head.addView(bars);
            right.addView(head);
        }
        LinearLayout acts = card();
        TextView h = text(server ? "Serveur" : "Actions", 13);
        h.setTextColor(SOFT);
        h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        acts.addView(h);
        LinearLayout row = null;
        android.util.DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int cols = dm.widthPixels / dm.density < 780 ? 2 : 3;
        int n = 0;
        for (String[] a : server ? SERVER : ACTIONS) {
            int need = Integer.parseInt(a[2]);
            boolean self = !server && sel == me && OTHERS.contains(" " + a[0] + " ");
            boolean locked = lvl < need || self;
            boolean danger = DANGERS.contains(" " + a[0] + " ");
            if (n % cols == 0) { row = new LinearLayout(activity); acts.addView(row); }
            n++;
            String sub = lvl < need ? "Niveau " + need + " · " + ROLES[need] : (a.length > 5 ? a[5] : "");
            Button b = button("", danger ? 0 : FIELD, danger ? DANGER : LINE, danger ? DANGER : 0xFFECEEF2, () -> run(a, server ? 0 : sel));
            android.text.SpannableString label = new android.text.SpannableString(a[1] + (sub.isEmpty() ? "" : "\n" + sub));
            if (!sub.isEmpty()) {
                label.setSpan(new android.text.style.RelativeSizeSpan(0.82f), a[1].length(), label.length(), 0);
                label.setSpan(new android.text.style.ForegroundColorSpan(MUTED), a[1].length(), label.length(), 0);
            }
            b.setText(label);
            b.setEnabled(!locked);
            b.setAlpha(locked ? 0.38f : 1f);
            row.addView(b, margins(new LinearLayout.LayoutParams(0, -1, 1), dp(4)));
        }
        while (row != null && n++ % cols != 0) row.addView(new View(activity), margins(new LinearLayout.LayoutParams(0, 1, 1), dp(4)));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, -2);
        if (!server) ap.topMargin = dp(10);
        right.addView(acts, ap);
    }

    public void reports(String json) {
        if (!isOpen()) return;
        try {
            repData = new JSONObject(json);
            String msg = repData.optString("msg", "");
            if (!msg.isEmpty()) {
                status.setText(msg);
                status.setTextColor(repData.optInt("ok", 1) == 1 ? 0xFF7CE6A0 : DANGER);
                status.setVisibility(View.VISIBLE);
            }
            if (page == 1) renderReports();
        } catch (Exception e) {
            status.setText("Reports illisibles : " + e.getMessage());
            status.setVisibility(View.VISIBLE);
        }
    }

    private static String category(int c) { return c >= 0 && c < REP_CATS.length ? REP_CATS[c] : "Autre"; }

    private Button action(String label, int fill, int color, Runnable r) {
        return button(label, fill, fill == FIELD ? LINE : (fill == 0 ? color : fill), color, r);
    }

    private void renderReports() {
        left.removeAllViews();
        right.removeAllViews();
        JSONArray list = repData.optJSONArray("reports");
        final int view = repData.optInt("view", -1);
        if (list == null || list.length() == 0) {
            left.addView(text("Aucun report ouvert. Tout est calme !", 12));
        } else for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            if (r == null) continue;
            final int id = r.optInt("id");
            String state = r.optInt("st") == 2 ? r.optString("by", "Pris") : "Attente";
            int unread = r.optInt("u");
            Button b = button("#" + r.optInt("num") + "  " + r.optString("n") + " (" + id + ")" + (unread > 0 ? "  •" + unread : "")
                    + "\n" + category(r.optInt("c")) + " · " + r.optInt("m") + " min · " + state,
                    id == view ? RAISED : 0, id == view ? 0x1FFFFFFF : 0, 0xFFECEEF2, () -> { draft = ""; listener.command("repview", id, ""); });
            b.setGravity(Gravity.START);
            left.addView(b, margins(new LinearLayout.LayoutParams(-1, -2), dp(2)));
        }
        JSONObject t = repData.optJSONObject("thread");
        if (t == null || t.optInt("id") != view) {
            right.addView(text("Choisis un report dans la liste pour lire et répondre.", 13));
            return;
        }
        final int id = t.optInt("id");
        boolean claimed = t.optInt("st") == 2;
        LinearLayout head = card();
        TextView who = text(t.optString("n") + " (ID " + id + ")", 15);
        who.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.addView(who);
        TextView info = text(category(t.optInt("c")) + (t.optString("tg").isEmpty() ? "" : " · signale " + t.optString("tg"))
                + (claimed ? " · pris en charge par " + t.optString("by") : " · en attente"), 11);
        info.setTextColor(MUTED);
        head.addView(info);
        LinearLayout row = new LinearLayout(activity);
        Button[] acts = {
            action(claimed ? "Reprendre" : "Prendre en charge", ACCENT, Color.WHITE, () -> listener.command("repclaim", id, "")),
            action("Aller vers", FIELD, Color.WHITE, () -> listener.command("goto", id, "")),
            action("Amener", FIELD, Color.WHITE, () -> listener.command("bring", id, "")),
            action("Fermer", 0, DANGER, () -> confirm("Fermer le report #" + t.optInt("num") + " ?", "Le joueur sera prévenu.", () -> listener.command("repclose", id, "")))
        };
        for (Button b : acts) row.addView(b, margins(new LinearLayout.LayoutParams(0, -1, 1), dp(3)));
        head.addView(row);
        right.addView(head);

        LinearLayout thread = card();
        JSONArray msgs = t.optJSONArray("msgs");
        if (msgs != null) for (int i = 0; i < msgs.length(); i++) {
            JSONObject m = msgs.optJSONObject(i);
            if (m == null) continue;
            int f = m.optInt("f");
            TextView line = text((f == 2 ? "" : m.optString("n") + "  " + m.optString("h") + "\n") + m.optString("t"), 12);
            line.setTextColor(f == 2 ? MUTED : 0xFFECEEF2);
            line.setBackground(box(f == 1 ? ACCENT_SOFT : FIELD, 0, 6));
            line.setPadding(dp(8), dp(5), dp(8), dp(5));
            thread.addView(line, margins(new LinearLayout.LayoutParams(-1, -2), dp(2)));
        }
        for (String q : REP_QUICK) thread.addView(action(q, FIELD, SOFT, () -> listener.command("repreply", id, q)), margins(new LinearLayout.LayoutParams(-1, -2), dp(2)));
        LinearLayout reply = new LinearLayout(activity);
        EditText in = field("Répondre au joueur…", draft);
        in.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { draft = s.toString(); }
            public void afterTextChanged(Editable e) { }
        });
        reply.addView(in, new LinearLayout.LayoutParams(0, -2, 1));
        reply.addView(action("Envoyer", ACCENT, Color.WHITE, () -> {
            String v = in.getText().toString().trim();
            if (v.isEmpty()) return;
            in.setText("");
            listener.command("repreply", id, v);
        }));
        thread.addView(reply);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(10);
        right.addView(thread, p);
    }

    private EditText field(String hint, String value) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setText(value);
        e.setSingleLine(true);
        e.setTextSize(13);
        e.setTextColor(0xFFECEEF2);
        e.setHintTextColor(MUTED);
        e.setBackground(box(FIELD, LINE, 10));
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        return e;
    }

    private void confirm(String title, String message, Runnable yes) {
        CwDialog.confirm(activity, title, message, yes);
    }

    /** Liste deroulante au style Crestwood. */
    private final class Picker extends TextView {
        private String[] items = {};
        private int index;
        private Runnable changed;
        Picker(String title, String[] labels) {
            super(activity);
            setTextColor(0xFFECEEF2);
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 12);
            setSingleLine(true);
            setBackground(box(FIELD, LINE, 10));
            setPadding(dp(10), dp(9), dp(10), dp(9));
            setItems(labels);
            setOnClickListener(v -> CwDialog.list(activity, title, items, this::select, null));
        }
        void setItems(String[] labels) { items = labels; select(0); }
        void select(int i) {
            index = items.length == 0 ? 0 : Math.max(0, Math.min(i, items.length - 1));
            setText(items.length == 0 ? "" : items[index] + "  \u25be");
            if (changed != null) changed.run();
        }
        int position() { return index; }
    }

    private void renderCommands() {
        right.removeAllViews();
        EditText find = field("Rechercher une commande (ex : faction, argent, maison...)", cmdQuery);
        right.addView(find);
        LinearLayout results = column();
        right.addView(results);
        find.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { cmdQuery = s.toString(); fillCommands(results); }
            public void afterTextChanged(Editable e) { }
        });
        fillCommands(results);
    }

    private JSONArray commands() throws Exception {
        try (java.io.InputStream in = activity.getAssets().open("admin/commands.json")) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return new JSONArray(out.toString("UTF-8"));
        }
    }

    /** La liste des grades suit la faction choisie. */
    private void followFaction(Picker fac, Picker grade) {
        fac.changed = () -> {
            JSONArray option = ((JSONArray) fac.getTag()).optJSONArray(fac.position());
            JSONObject f = option == null ? null : faction(option.optInt(0));
            String[] labels = f == null ? new String[]{"-"} : ranks(f);
            JSONArray values = new JSONArray();
            for (int i = 0; i < labels.length; i++) values.put(new JSONArray().put(f == null ? "" : String.valueOf(i + 1)));
            grade.setTag(values);
            grade.setItems(labels);
        };
        fac.changed.run();
    }

    private void fillCommands(LinearLayout results) {
        results.removeAllViews();
        if (catTab == 5 && me >= 0) {
            LinearLayout mine = card();
            mine.addView(text("Mon r\u00f4le : " + ROLES[Math.max(0, Math.min(lvl, ROLES.length - 1))] + " (niv. " + lvl + ")", 13));
            String[] roles = new String[ROLES.length - 1];
            for (int r = 1; r < ROLES.length; r++) roles[r - 1] = r + " \u00b7 " + ROLES[r];
            Picker choix = new Picker("R\u00f4le", roles);
            choix.select(Math.max(0, Math.min(lvl, ROLES.length - 1) - 1));
            mine.addView(choix);
            mine.addView(action("Me donner ce r\u00f4le", ACCENT, Color.WHITE, () -> {
                String line = "/makeadmin " + me + " " + (choix.position() + 1);
                confirm("Changer ton r\u00f4le ?", line, () -> listener.command("cmd", 0, line));
            }));
            results.addView(mine);
        }
        try {
            JSONArray all = commands();
            String q = cmdQuery.toLowerCase(), cat = "";
            for (int i = 0; i < all.length(); i++) {
                JSONObject c = all.getJSONObject(i);
                String name = c.getString("c");
                if (catTab < TAB_CATS.length && !TAB_CATS[catTab].contains("|" + c.optString("cat") + "|")) continue;
                if (!(name + " " + c.optString("d") + " " + c.optString("cat")).toLowerCase().contains(q)) continue;
                if (!cat.equals(c.optString("cat"))) {
                    cat = c.optString("cat");
                    TextView h = text(cat, 13);
                    h.setTextColor(SOFT);
                    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    h.setPadding(0, dp(10), 0, 0);
                    results.addView(h);
                }
                int need = c.optInt("lvl");
                boolean locked = lvl < need;
                LinearLayout box = card();
                TextView title = text(name + "   · Niv. " + need + "\n" + c.optString("d"), 12);
                box.addView(title);
                LinearLayout form = column();
                LinearLayout formRow = null;
                JSONArray params = c.optJSONArray("p");
                final int count = params == null ? 0 : params.length();
                final View[] inputs = new View[count];
                for (int k = 0; k < count; k++) {
                    JSONObject p = params.getJSONObject(k);
                    JSONArray sel = p.optJSONArray("sel");
                    final boolean isFac = facs.length() > 0 && "ID faction".equals(p.optString("ph"));
                    final boolean isRank = facs.length() > 0 && name.equals("/setfaction") && "Grade".equals(p.optString("ph"));
                    if (isFac) {
                        sel = new JSONArray();
                        if (name.equals("/setfaction")) sel.put(new JSONArray().put("0").put("Aucune (retirer)"));
                        for (int j = 0; j < facs.length(); j++) {
                            JSONObject f = facs.getJSONObject(j);
                            sel.put(new JSONArray().put(f.optString("id")).put(f.optInt("id") + " \u00b7 " + f.optString("n")));
                        }
                    } else if (isRank) sel = new JSONArray().put(new JSONArray().put("").put("Grade"));
                    if (sel != null) {
                        String[] labels = new String[sel.length()];
                        for (int j = 0; j < labels.length; j++) labels[j] = sel.getJSONArray(j).getString(1);
                        Picker s = new Picker(isRank ? "Grade" : "Choisir", labels);
                        s.setTag(sel);
                        inputs[k] = s;
                        if (isRank && k > 0 && inputs[k - 1] instanceof Picker) followFaction((Picker) inputs[k - 1], s);
                    } else {
                        EditText e = field(p.optString("ph"), "");
                        e.setTag(p);
                        inputs[k] = e;
                    }
                    if (k % 2 == 0) { formRow = new LinearLayout(activity); form.addView(formRow); }
                    formRow.addView(inputs[k], new LinearLayout.LayoutParams(0, -2, 1));
                }
                boolean danger = c.optBoolean("danger");
                Button run = action("Exécuter", danger ? 0 : ACCENT, danger ? DANGER : Color.WHITE, () -> {
                    StringBuilder line = new StringBuilder(name);
                    for (View v : inputs) {
                        String value;
                        if (v instanceof Picker) {
                            JSONArray option = ((JSONArray) v.getTag()).optJSONArray(((Picker) v).position());
                            value = option == null ? "" : option.optString(0);
                        } else {
                            value = ((EditText) v).getText().toString().trim();
                            JSONObject p = (JSONObject) v.getTag();
                            if (value.isEmpty() && p.optBoolean("opt")) continue;
                            if (value.isEmpty()) { ((EditText) v).setError("Remplis : " + p.optString("ph")); return; }
                        }
                        line.append(' ').append(value);
                    }
                    if (danger) confirm("Exécuter " + name + " ?", line.toString(), () -> listener.command("cmd", 0, line.toString()));
                    else listener.command("cmd", 0, line.toString());
                });
                run.setEnabled(!locked);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-2, -2);
                rl.gravity = Gravity.END;
                form.addView(run, rl);
                box.addView(form);
                box.setAlpha(locked ? 0.38f : 1f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(5);
                results.addView(box, lp);
            }
        } catch (Exception e) {
            results.addView(text("Liste des commandes illisible : " + e.getMessage(), 12));
        }
    }

    private JSONObject faction(int id) {
        for (int i = 0; i < facs.length(); i++) {
            JSONObject f = facs.optJSONObject(i);
            if (f != null && f.optInt("id") == id) return f;
        }
        return null;
    }

    private interface Choice { void on(int index); }

    private void choose(String title, String[] labels, Choice c) {
        CwDialog.list(activity, title, labels, c::on, null);
    }

    private static String[] numbered(String[] names) {
        String[] out = new String[names.length];
        for (int i = 0; i < names.length; i++) out[i] = (i + 1) + " \u00b7 " + names[i];
        return out;
    }

    private static String[] ranks(JSONObject f) {
        JSONArray rk = f.optJSONArray("rk");
        String[] names = new String[rk == null ? 0 : rk.length()];
        for (int i = 0; i < names.length; i++) names[i] = rk.optString(i);
        return numbered(names);
    }

    /** Liste de valeurs toutes pretes {valeur, libelle} ; "Autre..." ouvre la saisie libre. */
    private void presets(String[] a, int id, String[][] list) {
        String[] labels = new String[list.length + 1];
        for (int i = 0; i < list.length; i++) labels[i] = list[i][1];
        labels[list.length] = "Autre\u2026";
        choose(a[1], labels, i -> {
            if (i == list.length) ask(a, id);
            else listener.command(a[0], id, list[i][0]);
        });
    }

    private static String[][] same(String... values) {
        String[][] out = new String[values.length][];
        for (int i = 0; i < values.length; i++) out[i] = new String[]{values[i], values[i]};
        return out;
    }

    /** true = l'action a sa propre liste de choix. */
    private boolean pick(String[] a, int id) {
        String k = a[0];
        if (k.equals("setfaction") || k.equals("setrank")) {
            if (facs.length() == 0) {
                listener.command("replist", 0, "");
                status.setText("Chargement des factions\u2026 r\u00e9essaie dans un instant.");
                status.setVisibility(View.VISIBLE);
                return true;
            }
            if (k.equals("setrank")) {
                JSONObject who = null;
                for (int i = 0; i < players.length(); i++) {
                    JSONObject p = players.optJSONObject(i);
                    if (p != null && p.optInt("id") == id) who = p;
                }
                JSONObject f = who == null ? null : faction(who.optInt("f"));
                if (f == null) {
                    status.setText("Ce joueur n'est dans aucune faction : utilise le bouton Faction.");
                    status.setTextColor(DANGER);
                    status.setVisibility(View.VISIBLE);
                } else choose(f.optString("n") + " : choisir le grade", ranks(f), r -> listener.command(k, id, String.valueOf(r + 1)));
                return true;
            }
            String[] labels = new String[facs.length() + 1];
            labels[0] = "Retirer de sa faction";
            for (int i = 0; i < facs.length(); i++) {
                JSONObject f = facs.optJSONObject(i);
                labels[i + 1] = f.optInt("id") + " \u00b7 " + f.optString("n") + "  (" + f.optInt("on") + " en ligne)";
            }
            choose("Choisir la faction", labels, i -> {
                if (i == 0) { listener.command(k, id, "0"); return; }
                JSONObject f = facs.optJSONObject(i - 1);
                choose(f.optString("n") + " : choisir le grade", ranks(f), r -> listener.command(k, id, f.optInt("id") + " " + (r + 1)));
            });
        } else if (k.equals("setgang")) {
            String[] labels = new String[GANGS.length + 1];
            labels[0] = "Retirer du gang";
            System.arraycopy(numbered(GANGS), 0, labels, 1, GANGS.length);
            choose("Choisir le gang", labels, g -> {
                if (g == 0) listener.command(k, id, "0");
                else choose(GANGS[g - 1] + " : choisir le grade", numbered(GANG_RANKS), r -> listener.command(k, id, g + " " + (r + 1)));
            });
        } else if (k.equals("setgangrank")) {
            choose("Grade de gang", numbered(GANG_RANKS), r -> listener.command(k, id, String.valueOf(r + 1)));
        } else if (k.equals("makeadmin")) {
            String[] labels = new String[ROLES.length];
            for (int i = 0; i < ROLES.length; i++) labels[i] = i + " \u00b7 " + ROLES[i];
            choose("R\u00f4le staff", labels, i -> listener.command(k, id, String.valueOf(i)));
        } else if (k.equals("warn") || k.equals("kick")) {
            presets(a, id, same("Non-respect du r\u00e8glement", "Insultes", "Freekill (DM)", "Triche", "Spam", "Non-RP"));
        } else if (k.equals("ban")) {
            presets(a, id, new String[][]{{"1 Insultes", "1 jour \u00b7 Insultes"}, {"3 Freekill", "3 jours \u00b7 Freekill"},
                    {"7 Non-respect du r\u00e8glement", "7 jours \u00b7 R\u00e8glement"}, {"30 Triche", "30 jours \u00b7 Triche"}, {"0 Triche", "D\u00e9finitif \u00b7 Triche"}});
        } else if (k.equals("jail")) {
            presets(a, id, new String[][]{{"5", "5 minutes"}, {"10", "10 minutes"}, {"20", "20 minutes"}, {"30", "30 minutes"}, {"60", "60 minutes"}});
        } else if (k.equals("sethp") || k.equals("armour")) {
            presets(a, id, same("100", "75", "50", "25", "0"));
        } else if (k.equals("givemoney") || k.equals("givebank")) {
            presets(a, id, same("1000", "5000", "10000", "50000", "100000"));
        } else if (k.equals("givegun")) {
            presets(a, id, new String[][]{{"24 200", "Desert Eagle"}, {"25 100", "Fusil \u00e0 pompe"}, {"29 300", "MP5"}, {"31 500", "M4"},
                    {"30 500", "AK-47"}, {"34 50", "Sniper"}, {"3 1", "Matraque"}});
        } else if (k.equals("weather")) {
            presets(a, id, new String[][]{{"1", "Ensoleill\u00e9"}, {"7", "Nuageux"}, {"8", "Orage"}, {"9", "Brouillard"}});
        } else if (k.equals("time")) {
            presets(a, id, new String[][]{{"6", "06 h \u00b7 Matin"}, {"12", "12 h \u00b7 Midi"}, {"18", "18 h \u00b7 Soir"}, {"0", "00 h \u00b7 Nuit"}});
        } else return false;
        return true;
    }

    private void run(String[] a, int id) {
        if (!pick(a, id)) ask(a, id);
    }

    private void ask(String[] a, int id) {
        if (a[3].isEmpty()) listener.command(a[0], id, "");
        else if (a[3].endsWith("?")) confirm(a[1], a[3], () -> listener.command(a[0], id, ""));
        else CwDialog.input(activity, a[1], a[3], a[4], v -> listener.command(a[0], id, v));
    }
}
