package com.gta.game.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Studio de style Crestwood : editeur de vetements 100 % natif Android (plus de WebView).
 *
 * Protocole moteur <-> Java :
 *   moteur -> Java : open(json) / setState(json) / close()   (CJavaWrapper::ClothesPanelOpen/State/Close)
 *   Java -> moteur : Callback (option, genre, camera, enregistrer, annuler) -> SAMP.clothesCommand(type, key, value)
 * Les miniatures viennent de assets/clothes/south/ (catalogue.json).
 *
 * Le panneau est pose au-dessus du jeu ; seules ses zones (rail, panneau, camera) captent le tactile,
 * le reste de l'ecran laisse voir (et toucher) le personnage.
 */
public class NativeClothesPanel extends FrameLayout {

    public interface Callback {
        void onOption(String key, int value);
        void onGender(int gender);
        void onCamera(String action, int value);
        void onSave();
        void onCancel();
        /** Essai d'une tenue de faction : 0 = civil, 1 = police homme, 2 = police femme, sinon id du skin. */
        void onFaction(int code);
    }

    private static final String TAG = "CwClothes";

    // [v2] plus de bleu : blanc casse (charte noir & blanc de Crestwood)
    private static final int ACC = 0xFFF3F4F6;
    private static final int ACC_DARK = 0xFFD6D8DC;
    private static final int ACC_SOFT = 0x33FFFFFF;
    private static final int INK = 0xFF0B0B0D;
    private static final int WORN_DOT = 0xFFFFC94D;

    // onglet, titre, focus camera (0..100), zoom (100..450)
    private static final Object[][] TABS = {
            {"haut", "Hauts", 73, 240},
            {"bas", "Bas", 39, 235},
            {"chaussures", "Chaussures", 8, 155},
            {"sacs", "Sacs", 66, 270},
            {"tete", "Tête", 95, 140},
            {"bijoux", "Bijoux", 85, 175},
            {"cheveux", "Cheveux", 97, 140},
            {"visage", "Visage", 97, 140},
            {"tatouages", "Tatouages", 70, 260},
            {"police", "Uniforme", 70, 260},
            {"faction", "Faction", 70, 260},
    };

    // icones originales des categories (grille 24x24) ; 1er nombre : 0 = ligne brisee, 1 = cercle
    private static final Map<String, float[][]> ICONS = new HashMap<>();
    static {
        ICONS.put("haut", new float[][]{{0f, 8f, 4f, 3f, 7f, 5f, 11f, 7f, 10f, 7f, 20f, 17f, 20f, 17f, 10f, 19f, 11f, 21f, 7f, 16f, 4f, 14f, 6f, 10f, 6f, 8f, 4f}});
        ICONS.put("bas", new float[][]{{0f, 7f, 4f, 17f, 4f, 19f, 20f, 14f, 20f, 12f, 10f, 10f, 20f, 5f, 20f, 7f, 4f}});
        ICONS.put("chaussures", new float[][]{{0f, 3f, 9f, 8f, 9f, 11f, 13f, 18f, 14f, 21f, 16f, 21f, 18f, 3f, 18f, 3f, 9f}, {0f, 3f, 16f, 21f, 16f}});
        ICONS.put("sacs", new float[][]{{0f, 6f, 9f, 18f, 9f, 19f, 20f, 5f, 20f, 6f, 9f}, {0f, 9f, 9f, 9f, 6f, 10f, 4f, 14f, 4f, 15f, 6f, 15f, 9f}, {0f, 8f, 14f, 16f, 14f}});
        ICONS.put("tete", new float[][]{{0f, 4f, 15f, 5f, 10f, 8f, 7f, 12f, 6f, 16f, 7f, 18f, 10f, 19f, 15f, 4f, 15f}, {0f, 19f, 15f, 22f, 17f, 13f, 17f, 4f, 15f}});
        ICONS.put("bijoux", new float[][]{{1f, 12f, 15f, 5.5f}, {0f, 9f, 6f, 15f, 6f, 12f, 9.5f, 9f, 6f}});
        ICONS.put("cheveux", new float[][]{{0f, 5f, 20f, 4f, 12f, 6f, 7f, 10f, 4f, 15f, 4f, 19f, 8f, 20f, 13f, 19f, 20f}, {0f, 8f, 18f, 8f, 11f, 12f, 10f, 16f, 8f, 16f, 18f}});
        ICONS.put("visage", new float[][]{{1f, 12f, 12f, 8.5f}, {1f, 9f, 10f, 0.7f}, {1f, 15f, 10f, 0.7f}, {0f, 8.5f, 15f, 10.5f, 16.5f, 13.5f, 16.5f, 15.5f, 15f}});
        ICONS.put("tatouages", new float[][]{{0f, 12f, 3f, 14.5f, 9f, 21f, 9.5f, 16f, 14f, 17.5f, 20.5f, 12f, 17f, 6.5f, 20.5f, 8f, 14f, 3f, 9.5f, 9.5f, 9f, 12f, 3f}});
        ICONS.put("faction", new float[][]{{1f, 12f, 8f, 3.5f}, {0f, 5f, 21f, 6f, 16f, 9f, 13.5f, 15f, 13.5f, 18f, 16f, 19f, 21f}});
        ICONS.put("police", new float[][]{{0f, 12f, 3f, 20f, 6f, 19f, 14f, 16f, 18f, 12f, 21f, 8f, 18f, 5f, 14f, 4f, 6f, 12f, 3f}, {1f, 12f, 11f, 3f}});
    }

    private static final class TabIcon extends View {
        private final float[][] ops;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        TabIcon(Context c, float[][] ops, int color) {
            super(c);
            this.ops = ops;
            paint.setColor(color);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }
        @Override protected void onDraw(android.graphics.Canvas canvas) {
            if (ops == null) return;
            float side = Math.min(getWidth(), getHeight()) * 0.66f, k = side / 24f;
            canvas.translate((getWidth() - side) / 2f, (getHeight() - side) / 2f);
            canvas.scale(k, k);
            paint.setStrokeWidth(1.7f);
            for (float[] o : ops) {
                if (o[0] == 1f) { canvas.drawCircle(o[1], o[2], o[3], paint); continue; }
                android.graphics.Path path = new android.graphics.Path();
                path.moveTo(o[1], o[2]);
                for (int i = 3; i + 1 < o.length; i += 2) path.lineTo(o[i], o[i + 1]);
                canvas.drawPath(path, paint);
            }
        }
    }

    // corps : valeur envoyee au moteur (SkinBodies.h) + libelle
    // [v22f] seulement les 2 corps "Crestwood" (pack South / AVZ : 4 = homme skin 7, 3 = femme skin 12).
    //        Les corps 163 / 9 / 289 affichaient les skins d'origine du jeu (costume, etc.) : ils sont convertis.
    private static final int[] BODY_VALUES = {4, 3};
    private static final String[] BODY_LABELS = {"Homme", "Femme"};

    private static final Map<String, String> LABELS = new HashMap<>();
    static {
        String[][] l = {
                {"skinTone", "Teint"}, {"face", "Visage"}, {"hairStyle", "Coupe"}, {"hairColor", "Couleur des cheveux"},
                {"eyebrowStyle", "Sourcils"}, {"eyebrowColor", "Couleur des sourcils"}, {"beardStyle", "Barbe"},
                {"beardColor", "Couleur de la barbe"}, {"makeupStyle", "Maquillage"}, {"makeupColor", "Teinte du maquillage"},
                {"topStyle", "Haut"}, {"topColor", "Couleur du haut"}, {"bottomStyle", "Bas"}, {"bottomColor", "Couleur du bas"},
                {"shoesStyle", "Chaussures"}, {"shoesColor", "Couleur des chaussures"}, {"hatStyle", "Chapeau"},
                {"hatColor", "Couleur du chapeau"}, {"glasseStyle", "Lunettes"}, {"glasseColor", "Couleur des lunettes"},
                {"maskStyle", "Masque"}, {"maskColor", "Couleur du masque"}, {"earStyle", "Boucles d'oreilles"},
                {"earColor", "Couleur des boucles"}, {"clockStyle", "Montre"}, {"clockColor", "Couleur de la montre"},
                {"necklaceStyle", "Collier"}, {"necklaceColor", "Couleur du collier"}, {"backpackStyle", "Sac à dos"},
                {"backpackColor", "Couleur du sac"}, {"tattooArmLeft", "Tatouage · bras gauche"},
                {"tattooArmRight", "Tatouage · bras droit"}, {"tattooLegLeft", "Tatouage · jambe gauche"},
                {"tattooLegRight", "Tatouage · jambe droite"}, {"tattooBack", "Tatouage · dos"},
                {"tattooFront", "Tatouage · torse"}, {"policeBelt", "Ceinturon"}, {"policeVest", "Gilet"},
                {"policeHat", "Casquette de service"},
                {"southTop", "Hauts"}, {"southBottom", "Bas"}, {"southShoes", "Chaussures"},
                {"southBackpack", "Sacs"}, {"southMask", "Masques"}, {"southEar", "Boucles d'oreilles"},
                {"southClock", "Montres"},
        };
        for (String[] p : l) LABELS.put(p[0], p[1]);
    }

    // tenues de faction a l'essai : {code envoye au serveur, libelle}
    private static final Object[][] FACTION_OUTFITS = {
            {1, "Police · homme"},
            {2, "Police · femme"},
            {250, "EMS · SAMU 1"},
            {275, "EMS · SAMU 2"},
            {286, "FBI"},
            {287, "Armée"},
            {147, "Gouvernement"},
            {0, "Revenir en civil"},
    };

    // ---- donnees ----
    private static final class Field {
        String key, label, tab;
        int min, max, val;
    }

    private static final class Item {
        String name, texture, type;
    }

    private static final class Group {
        int model;
        String key, tab;
        final List<Item> items = new ArrayList<>();
    }

    private static List<Group> sCatalogue;   // charge une fois (assets/clothes/south/catalogue.json)

    private final Callback cb;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Field> fields = new ArrayList<>();
    private final Map<String, Integer> pending = new HashMap<>();
    private int model = -1, gender = 0;
    private boolean canSwitchGender, supported;
    private boolean creation, finished;
    private String active = "haut";
    private String focusedKey = "";
    private long genderLockUntil;
    private boolean bodyMigrated;   // [v21] ancien corps (Homme II, Femme II...) -> Homme / Femme, une fois par ouverture
    private int zoom = 280;

    // valeurs portees a l'ouverture (bouton "Revenir a ma tenue")
    private final Map<String, Integer> initial = new HashMap<>();
    private String gridKey = "";

    // ---- vues ----
    private LinearLayout panel, left, tabRow, fieldsBox, bodyRow, selection;
    private ScrollView fieldsScroll;
    private GridView grid;
    private ScrollView topBar;
    private HorizontalScrollView slotsScroll, typeScroll;
    private LinearLayout typeRow;
    private String typeFilter = "";
    private LinearLayout topTabs, slotsRow;
    private final List<View> articleViews = new ArrayList<>();   // parties du panneau droit propres a un article du catalogue
    private TextView removeBtn, removeAllBtn, tabName, leftTitle, statusText, groupName, pieceName, pieceNumber, restoreBtn, creationBanner, cancelBtn, saveBtn;
    private final ItemAdapter adapter = new ItemAdapter();
    private final List<Object[]> gridItems = new ArrayList<>();   // {Group, index}

    public NativeClothesPanel(Context c, Callback cb) {
        super(c);
        this.cb = cb;
        setClickable(false);            // le vide laisse passer le tactile vers le jeu
        setFocusable(false);
        setVisibility(GONE);
        build();
        loadCatalogueAsync();
    }

    // =====================================================================
    // API appelee par SAMP (thread UI)
    // =====================================================================
    // ---- prix du magasin (memes valeurs que g_ClothPrice dans le gamemode) ----
    private boolean shopMode;

    private int money;
    private TextView cartText;

    public void setShopMode(boolean shop, int cash) { shopMode = shop; money = cash; }

    private static int priceOf(String key, int value) {
        int base = basePrice(key);
        if (base == 0) return 0;
        if (key.endsWith("Color")) return 40 + (value % 5) * 10;
        return base + ((value * 7) % 5) * (base / 10);
    }

    private static int basePrice(String key) {
        if (key.startsWith("police") || key.equals("skinTone") || key.equals("face")) return 0;
        if (key.startsWith("tattoo")) return 1000;
        if (key.endsWith("Color")) return 50;
        switch (key) {
            case "hairStyle": case "maskStyle": case "southMask": return 150;
            case "eyebrowStyle": return 60;
            case "beardStyle": return 80;
            case "makeupStyle": case "earStyle": case "southEar": return 100;
            case "topStyle": case "southTop": return 500;
            case "bottomStyle": case "southBottom": return 400;
            case "shoesStyle": case "southShoes": return 350;
            case "hatStyle": return 300;
            case "glasseStyle": return 200;
            case "necklaceStyle": return 600;
            case "clockStyle": case "southClock": return 800;
            case "backpackStyle": case "southBackpack": return 450;
            default: return 0;
        }
    }

    private int totalPrice() {
        int total = 0;
        for (Field f : fields) {
            Integer before = initial.get(f.key);
            int def = f.key.endsWith("Color") || f.key.equals("hairStyle") ? 1 : f.key.equals("bottomStyle") ? 3 : 0;
            if (before != null && f.val != before && f.val != 0 && f.val != def) total += priceOf(f.key, f.val);
        }
        return total;
    }

    private void updateSaveLabel() {
        int total = shopMode && !creation ? totalPrice() : 0;
        saveBtn.setText(total > 0 ? "\u2713 PAYER $" + total : "\u2713 CONFIRMER");
        if (cartText == null) return;
        cartText.setVisibility(shopMode && !creation ? VISIBLE : GONE);
        StringBuilder b = new StringBuilder("Ton argent : $" + money + "\nTon panier");
        for (Field f : fields) {
            Integer before = initial.get(f.key);
            int def = f.key.endsWith("Color") || f.key.equals("hairStyle") ? 1 : f.key.equals("bottomStyle") ? 3 : 0;
            if (before != null && f.val != before && f.val != 0 && f.val != def && basePrice(f.key) > 0)
                b.append("\n\u2022 ").append(labelOf(f)).append(" n\u00b0").append(f.val).append("  $").append(priceOf(f.key, f.val));
        }
        b.append("\nTotal : $").append(total);
        cartText.setText(b);
        cartText.setTextColor(total > money ? 0xFFFF5555 : CwUi.TEXT);
    }

    public void open(String json, boolean creationMode) {
        finished = false;
        bodyMigrated = false;
        creation = creationMode;
        focusedKey = "";
        pending.clear();
        initial.clear();
        gridKey = "";
        creationBanner.setVisibility(creation ? VISIBLE : GONE);
        cancelBtn.setVisibility(creation ? GONE : VISIBLE);
        setVisibility(VISIBLE);
        setAlpha(0f);
        animate().alpha(1f).setDuration(180).start();
        panel.setTranslationX(dp(40));
        panel.animate().translationX(0).setDuration(220).start();
        left.setTranslationX(-dp(40));
        left.animate().translationX(0).setDuration(220).start();
        setState(json);
        focusCamera();
    }

    public boolean isOpen() {
        return getVisibility() == VISIBLE;
    }

    public void close() {
        finished = true;
        if (getVisibility() != VISIBLE) return;
        animate().alpha(0f).setDuration(140).withEndAction(() -> setVisibility(GONE)).start();
    }

    public void setState(String json) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONObject o = new JSONObject(json);
            JSONArray arr = o.optJSONArray("fields");
            if (arr == null) return;
            int nextModel = o.optInt("model", -1);
            if (nextModel != model) { pending.clear(); initial.clear(); }
            model = nextModel;
            gender = o.optInt("gender", 0);
            canSwitchGender = o.optBoolean("canSwitchGender", false);
            supported = o.optBoolean("supported", false);
            // [v22f] corps retires (0 = 163, 1 = 9, 2 = 289) : on passe sur le corps Crestwood du meme genre
            if (!bodyMigrated && !finished && canSwitchGender && (gender == 0 || gender == 1 || gender == 2)) {
                bodyMigrated = true;
                final int target = gender == 1 ? 3 : 4;
                genderLockUntil = System.currentTimeMillis() + 1600;
                pending.clear();
                gender = target;
                ui.post(() -> { if (!finished && cb != null) cb.onGender(target); });
                ui.postDelayed(this::render, 1650);
            }
            fields.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.getJSONObject(i);
                Field x = new Field();
                x.key = f.optString("key");
                x.label = f.optString("label");
                x.tab = f.optString("tab");
                x.min = f.optInt("min", 0);
                x.max = f.optInt("max", 0);
                x.val = f.optInt("val", 0);
                Integer p = pending.get(x.key);
                if (p != null) {
                    if (p == x.val) pending.remove(x.key); else x.val = p;
                }
                if (!initial.containsKey(x.key)) initial.put(x.key, x.val);
                fields.add(x);
            }
        } catch (Exception e) {
            Log.e(TAG, "etat invalide : " + e.getMessage());
            return;
        }
        render();
    }

    // =====================================================================
    // Construction des vues
    // =====================================================================
    private int dp(float v) { return CwUi.dp(getContext(), v); }

    private void build() {
        Context c = getContext();
        int screen = c.getResources().getDisplayMetrics().widthPixels;

        // ---- panneau gauche : grille numerotee ----
        left = new LinearLayout(c);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        left.setPadding(dp(10), dp(10), dp(10), dp(10));
        left.setClickable(true);
        LayoutParams llp = new LayoutParams(Math.min(dp(340), Math.round(screen * 0.42f)), -1, Gravity.START);
        llp.setMargins(dp(90), dp(10), 0, dp(10));
        addView(left, llp);

        leftTitle = CwUi.text(c, "VÊTEMENTS", 12f, CwUi.TEXT, CwUi.bold(c));
        leftTitle.setSingleLine(true);
        leftTitle.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(leftTitle);

        typeRow = new LinearLayout(c);
        typeScroll = new HorizontalScrollView(c);
        typeScroll.setHorizontalScrollBarEnabled(false);
        typeScroll.addView(typeRow, new ViewGroup.LayoutParams(-2, -2));
        left.addView(typeScroll, marginTop(-1, -2, 6));

        grid = new GridView(c);
        grid.setNumColumns(4);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(6));
        grid.setVerticalSpacing(dp(6));
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(OVER_SCROLL_NEVER);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            Group g = currentGroup();
            // case 0 = "Retirer" (valeur 0) ; case k = article k
            if (g == null || pos < 0 || pos >= gridItems.size()) return;
            focusedKey = g.key;
            setOption(g.key, (Integer) gridItems.get(pos)[1] + 1);
        });
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, 0, 1f);
        gl.topMargin = dp(8);
        left.addView(grid, gl);

        fieldsScroll = new ScrollView(c);
        fieldsScroll.setVerticalScrollBarEnabled(false);
        fieldsScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        fieldsBox = new LinearLayout(c);
        fieldsBox.setOrientation(LinearLayout.VERTICAL);
        fieldsScroll.addView(fieldsBox, new ViewGroup.LayoutParams(-1, -2));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, 0, 1f);
        fl.topMargin = dp(8);
        left.addView(fieldsScroll, fl);

        // ---- panneau droit ----
        panel = new LinearLayout(c);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));
        panel.setClickable(true);   // capte le tactile de toute sa surface
        LayoutParams plp = new LayoutParams(Math.min(dp(240), Math.round(screen * 0.27f)), -1, Gravity.END);
        plp.setMargins(0, dp(10), dp(10), dp(10));
        addView(panel, plp);

        ScrollView bodyScrollV = new ScrollView(c);
        bodyScrollV.setVerticalScrollBarEnabled(false);
        bodyScrollV.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout content = new LinearLayout(c);
        content.setOrientation(LinearLayout.VERTICAL);
        bodyScrollV.addView(content, new ViewGroup.LayoutParams(-1, -2));
        panel.addView(bodyScrollV, new LinearLayout.LayoutParams(-1, 0, 1f));

        content.addView(CwUi.text(c, "MAGASIN DE VÊTEMENTS", 13f, CwUi.TEXT, CwUi.black(c)));
        content.addView(CwUi.text(c, "Habille ton personnage Crestwood.", 9.5f, CwUi.MUTED, CwUi.regular(c)), marginTop(-1, -2, 2));

        creationBanner = CwUi.text(c, "Choisis ta tenue de départ puis confirme.", 10f, INK, CwUi.bold(c));
        creationBanner.setBackground(CwUi.box(c, ACC, 0));
        creationBanner.setPadding(dp(8), dp(5), dp(8), dp(5));
        creationBanner.setVisibility(GONE);
        content.addView(creationBanner, marginTop(-1, -2, 6));

        // [v2] categories : barre horizontale en haut de l'ecran (Hauts, Bas, Chaussures, Sacs, Tete, Bijoux...)
        topTabs = new LinearLayout(c);
        topTabs.setOrientation(LinearLayout.VERTICAL);
        topBar = new ScrollView(c);
        topBar.setVerticalScrollBarEnabled(false);
        topBar.setOverScrollMode(OVER_SCROLL_NEVER);
        topBar.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        topBar.setPadding(dp(6), dp(5), dp(6), dp(5));
        topBar.setClipToPadding(false);
        topBar.setClickable(true);
        topBar.addView(topTabs, new ViewGroup.LayoutParams(-2, -2));
        LayoutParams tlp = new LayoutParams(dp(74), -1, Gravity.START);
        tlp.setMargins(dp(10), dp(10), 0, dp(10));
        addView(topBar, tlp);
        tabName = CwUi.text(c, "", 11f, ACC, CwUi.bold(c));

        // homme / femme
        bodyRow = new LinearLayout(c);
        bodyRow.setOrientation(LinearLayout.HORIZONTAL);
        content.addView(bodyRow, marginTop(-1, -2, 8));

        statusText = CwUi.text(c, "Chargement…", 11f, CwUi.MUTED, CwUi.medium(c));
        content.addView(statusText, marginTop(-1, -2, 8));

        // sous-categorie + article
        selection = new LinearLayout(c);
        selection.setOrientation(LinearLayout.VERTICAL);
        selection.addView(CwUi.eyebrow(c, "Emplacements"));
        groupName = CwUi.text(c, "", 11.5f, CwUi.TEXT, CwUi.bold(c));
        slotsRow = new LinearLayout(c);
        slotsRow.setOrientation(LinearLayout.HORIZONTAL);
        slotsScroll = new HorizontalScrollView(c);
        slotsScroll.setHorizontalScrollBarEnabled(false);
        slotsScroll.setOverScrollMode(OVER_SCROLL_NEVER);
        slotsScroll.addView(slotsRow, new ViewGroup.LayoutParams(-2, -2));
        selection.addView(slotsScroll, marginTop(-1, -2, 4));
        TextView articleEyebrow = CwUi.eyebrow(c, "Article");
        selection.addView(articleEyebrow, marginTop(-2, -2, 8));
        articleViews.add(articleEyebrow);
        pieceNumber = CwUi.text(c, "", 11.5f, CwUi.TEXT, CwUi.bold(c));
        View pieceSelector = selector(c, pieceNumber, v -> step(-1), v -> step(1));
        selection.addView(pieceSelector, marginTop(-1, -2, 4));
        articleViews.add(pieceSelector);
        pieceName = CwUi.text(c, "", 9.5f, CwUi.MUTED, CwUi.regular(c));
        pieceName.setSingleLine(true);
        pieceName.setEllipsize(TextUtils.TruncateAt.END);
        selection.addView(pieceName, marginTop(-1, -2, 4));
        articleViews.add(pieceName);
        // [retirer] enlever l'article porte (sous-categorie) ou tous ceux de la categorie
        LinearLayout removeRow = new LinearLayout(c);
        removeRow.setOrientation(LinearLayout.HORIZONTAL);
        removeBtn = CwUi.ghostButton(c, "✕ RETIRER");
        removeBtn.setTextSize(10f);
        removeBtn.setOnClickListener(v -> removeCurrent());
        removeAllBtn = CwUi.ghostButton(c, "TOUT RETIRER");
        removeAllBtn.setTextSize(10f);
        removeAllBtn.setOnClickListener(v -> removeAllInTab());
        removeRow.addView(removeBtn, new LinearLayout.LayoutParams(0, dp(34), 1f));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(0, dp(34), 1f);
        rl.leftMargin = dp(6);
        removeRow.addView(removeAllBtn, rl);
        selection.addView(removeRow, marginTop(-1, -2, 8));
        articleViews.add(removeRow);
        content.addView(selection, marginTop(-1, -2, 8));

        restoreBtn = CwUi.ghostButton(c, "REVENIR À MA TENUE");
        restoreBtn.setTextSize(10f);
        restoreBtn.setOnClickListener(v -> restore());
        content.addView(restoreBtn, marginTop(-1, dp(34), 8));

        // pied fixe : confirmer / quitter + rotation
        LinearLayout foot = new LinearLayout(c);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        saveBtn = CwUi.primaryButton(c, "✓ CONFIRMER");
        saveBtn.setTextSize(10.5f);
        saveBtn.setTextColor(INK);
        saveBtn.setBackground(CwUi.button(c, ACC, ACC_DARK, 0));
        saveBtn.setOnClickListener(v -> save());
        cancelBtn = CwUi.ghostButton(c, "✕ QUITTER");
        cancelBtn.setTextSize(10.5f);
        cancelBtn.setOnClickListener(v -> cancel());
        foot.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(40), 1.35f));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(40), 1f);
        cl.leftMargin = dp(6);
        foot.addView(cancelBtn, cl);
        cartText = CwUi.text(c, "", 10f, CwUi.TEXT, CwUi.bold(c));
        content.addView(cartText, marginTop(-1, -2, 8));
        panel.addView(foot, marginTop(-1, -2, 8));
        panel.addView(buildCamera(c), marginTop(-1, -2, 6));
    }

    private View selector(Context c, TextView value, OnClickListener prevClick, OnClickListener nextClick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(CwUi.box(c, 0x14FFFFFF, CwUi.LINE));
        TextView prev = CwUi.ghostButton(c, "‹");
        TextView next = CwUi.ghostButton(c, "›");
        prev.setTextSize(18f);
        next.setTextSize(18f);
        prev.setOnClickListener(prevClick);
        next.setOnClickListener(nextClick);
        value.setGravity(Gravity.CENTER);
        value.setSingleLine(true);
        value.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(prev, new LinearLayout.LayoutParams(dp(36), dp(34)));
        row.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(next, new LinearLayout.LayoutParams(dp(36), dp(34)));
        return row;
    }

    private View buildCamera(Context c) {
        LinearLayout cam = new LinearLayout(c);
        cam.setOrientation(LinearLayout.VERTICAL);
        cam.addView(CwUi.eyebrow(c, "Rotation du personnage"));
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView out = CwUi.ghostButton(c, "−");
        TextView in = CwUi.ghostButton(c, "+");
        out.setTextSize(16f);
        in.setTextSize(16f);
        out.setOnClickListener(v -> { zoom = Math.min(450, zoom + 25); camera("zoom", zoom); });
        in.setOnClickListener(v -> { zoom = Math.max(100, zoom - 25); camera("zoom", zoom); });
        SeekBar rot = new SeekBar(c);
        rot.setMax(360);
        rot.setProgressTintList(android.content.res.ColorStateList.valueOf(ACC));
        rot.setThumbTintList(android.content.res.ColorStateList.valueOf(CwUi.TEXT));
        rot.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x40FFFFFF));
        rot.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) camera("rotate", p); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        row.addView(out, new LinearLayout.LayoutParams(dp(32), dp(30)));
        row.addView(rot, new LinearLayout.LayoutParams(0, dp(30), 1f));
        row.addView(in, new LinearLayout.LayoutParams(dp(32), dp(30)));
        cam.addView(row, marginTop(-1, -2, 4));
        return cam;
    }

    private LinearLayout.LayoutParams marginTop(int w, int h, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.topMargin = dp(topDp);
        return lp;
    }

    // =====================================================================
    // Logique (ex-clothes.js, porte en Java)
    // =====================================================================
    private boolean hasTab(String tab) {
        for (Field f : fields) if (tab.equals(f.tab)) return true;
        return false;
    }

    private Field field(String key) {
        for (Field f : fields) if (f.key.equals(key)) return f;
        return null;
    }

    private List<Group> groups() {
        List<Group> out = new ArrayList<>();
        List<Group> cat = sCatalogue;
        if (cat == null) return out;
        // 280 / 246 = policiers homme / femme (uniformes 271 / 272 du catalogue)
        int m = model == 280 ? 271 : model == 246 ? 272 : (model == 9 || model == 12) ? 9 : 7;
        for (Group g : cat) {
            if (g.model != m) continue;
            Field f = field(g.key);
            if (f != null && active.equals(f.tab)) out.add(g);
        }
        return out;
    }

    /**
     * [fusion] Emplacement unique de la categorie : soit un groupe du catalogue (grille d'articles),
     * soit un reglage (style + couleur : chapeau, lunettes, bas de base...). Les deux sont melanges
     * dans la meme rangee d'emplacements : plus d'onglets ARTICLES / REGLAGES.
     */
    private static final class Slot {
        String key;
        Group group;                                  // non nul = article du catalogue
        final List<Field> fields = new ArrayList<>();  // reglages (style, puis couleur)
    }

    // Reglages "de base" dont le libelle serait identique a celui d'un groupe du catalogue.
    private static final Map<String, String> SLOT_LABELS = new HashMap<>();
    static {
        SLOT_LABELS.put("topStyle", "Haut de base");
        SLOT_LABELS.put("bottomStyle", "Bas de base");
        SLOT_LABELS.put("shoesStyle", "Chaussures de base");
        SLOT_LABELS.put("earStyle", "Boucles de base");
        SLOT_LABELS.put("clockStyle", "Montre de base");
        SLOT_LABELS.put("maskStyle", "Masque de base");
        SLOT_LABELS.put("backpackStyle", "Sac de base");
    }

    private Field fieldOf(List<Field> list, String key) {
        for (Field f : list) if (f.key.equals(key)) return f;
        return null;
    }

    private List<Slot> slots() {
        List<Slot> out = new ArrayList<>();
        for (Group g : groups()) {
            Slot sl = new Slot();
            sl.key = g.key;
            sl.group = g;
            out.add(sl);
        }
        List<Field> rest = new ArrayList<>();
        for (Field f : fields) {
            boolean inCatalogue = false;
            for (Slot sl : out) if (sl.key.equals(f.key)) inCatalogue = true;
            if (active.equals(f.tab) && !inCatalogue && !f.key.startsWith("south")) rest.add(f);
        }
        for (Field f : rest) {
            if (f.key.endsWith("Color") && fieldOf(rest, f.key.substring(0, f.key.length() - 5) + "Style") != null) continue;
            Slot sl = new Slot();
            sl.key = f.key;
            sl.fields.add(f);
            if (f.key.endsWith("Style")) {
                Field col = fieldOf(rest, f.key.substring(0, f.key.length() - 5) + "Color");
                if (col != null) sl.fields.add(col);
            }
            out.add(sl);
        }
        return out;
    }

    private Slot currentSlot(List<Slot> list) {
        for (Slot sl : list) if (sl.key.equals(focusedKey)) return sl;
        return list.isEmpty() ? null : list.get(0);
    }

    private String slotLabel(Slot sl) {
        if (sl.group != null) return labelOfKey(sl.key);
        String l = SLOT_LABELS.get(sl.key);
        return l != null ? l : labelOf(sl.fields.get(0));
    }

    private Group currentGroup() {
        Slot sl = currentSlot(slots());
        return sl == null ? null : sl.group;
    }

    private Object[] tabInfo(String tab) {
        for (Object[] t : TABS) if (t[0].equals(tab)) return t;
        return null;
    }

    private void setOption(String key, int value) {
        if (finished) return;
        Field f = field(key);
        if (f == null) return;
        value = Math.max(f.min, Math.min(f.max, value));
        f.val = value;
        pending.put(key, value);
        if (cb != null) cb.onOption(key, value);
        render();
    }

    private void step(int dir) {
        Group g = currentGroup();
        if (g == null || g.items.isEmpty()) return;
        Field f = field(g.key);
        if (f == null) return;
        int n = g.items.size();
        int v = f.val + dir;
        if (v < 0) v = n;     // 0 = aucun article (retire)
        if (v > n) v = 0;
        focusedKey = g.key;
        setOption(g.key, v);
    }

    private void stepGroup(int dir) {
        List<Group> gs = groups();
        Group g = currentGroup();
        if (g == null || gs.size() < 2) return;
        int i = (gs.indexOf(g) + dir + gs.size()) % gs.size();
        focusedKey = gs.get(i).key;
        render();
    }

    /** Retire l'article porte dans la sous-categorie courante (valeur 0 = rien de porte). */
    private void removeCurrent() {
        Group g = currentGroup();
        if (g == null) return;
        Field f = field(g.key);
        if (f != null && f.val != 0) { focusedKey = g.key; setOption(g.key, 0); }
    }

    /** Retire tous les articles portes de la categorie (onglet) courante. */
    private void removeAllInTab() {
        for (Group g : groups()) {
            Field f = field(g.key);
            if (f != null && f.val != 0) setOption(g.key, 0);
        }
    }

    /** Remet la piece (ou les reglages de l'onglet) portee a l'ouverture du magasin. */
    private void restore() {
        List<String> keys = new ArrayList<>();
        Slot sl = currentSlot(slots());
        if (sl != null && sl.group != null) keys.add(sl.group.key);
        else if (sl != null) { for (Field f : sl.fields) keys.add(f.key); }
        else for (Field f : fields) if (active.equals(f.tab)) keys.add(f.key);
        for (String k : keys) {
            Field f = field(k);
            Integer v = initial.get(k);
            if (f != null && v != null && v != f.val) setOption(k, v);
        }
    }

    private void camera(String action, int value) {
        if (!finished && cb != null) cb.onCamera(action, value);
    }

    private void focusCamera() {
        Object[] t = tabInfo(active);
        if (t == null) return;
        zoom = (Integer) t[3];
        camera("focus", (Integer) t[2]);
        camera("zoom", zoom);
    }

    private void cancel() {
        if (finished || creation) return;
        finished = true;
        if (cb != null) cb.onCancel();
    }

    private void save() {
        if (finished || !supported || fields.isEmpty()) return;
        finished = true;
        if (cb != null) cb.onSave();
    }

    private static String pretty(String name) {
        if (name == null) return "";
        String[] parts = name.replace('_', ' ').trim().split("\\s+");
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return b.toString();
    }

    private String labelOf(Field f) {
        String l = LABELS.get(f.key);
        return l != null ? l : (f.label == null || f.label.isEmpty() ? f.key : f.label);
    }

    private void render() {
        Context c = getContext();
        if (!fields.isEmpty() && !"faction".equals(active) && !hasTab(active)) active = fields.get(0).tab;

        // categories : barre du haut, pastille doree si un article est porte dans l'onglet
        topTabs.removeAllViews();
        for (Object[] t : TABS) {
            final String tab = (String) t[0];
            if (!hasTab(tab) && !("faction".equals(tab) && !creation)) continue;
            boolean on = tab.equals(active);
            FrameLayout tabCell = new FrameLayout(c);
            tabCell.setBackground(on ? CwUi.button(c, ACC, ACC_DARK, 0) : CwUi.button(c, 0x00000000, CwUi.BG_CARD_ON, 0));
            LinearLayout col = new LinearLayout(c);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.addView(new TabIcon(c, ICONS.get(tab), on ? INK : CwUi.TEXT), new LinearLayout.LayoutParams(dp(26), dp(24)));
            TextView lbl = CwUi.text(c, (String) t[1], 9f, on ? INK : CwUi.MUTED, CwUi.bold(c));
            lbl.setSingleLine(true);
            lbl.setGravity(Gravity.CENTER);
            col.addView(lbl, new LinearLayout.LayoutParams(-2, -2));
            tabCell.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            if (wornInTab(tab)) {
                View dot = new View(c);
                dot.setBackground(CwUi.box(c, WORN_DOT, 0));
                FrameLayout.LayoutParams dp0 = new FrameLayout.LayoutParams(dp(6), dp(6), Gravity.TOP | Gravity.END);
                dp0.setMargins(0, dp(5), dp(6), 0);
                tabCell.addView(dot, dp0);
            }
            tabCell.setClickable(true);
            tabCell.setContentDescription((String) t[1]);
            tabCell.setOnClickListener(v -> { active = tab; focusedKey = ""; render(); focusCamera(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(62), dp(44));
            if (topTabs.getChildCount() > 0) lp.topMargin = dp(4);
            topTabs.addView(tabCell, lp);
        }
        Object[] current = tabInfo(active);
        tabName.setText(current != null ? (String) current[1] : "");

        // corps
        bodyRow.removeAllViews();
        boolean locked = !canSwitchGender || System.currentTimeMillis() < genderLockUntil;
        for (int i = 0; i < BODY_VALUES.length; i++) {
            final int value = BODY_VALUES[i];
            boolean on = value == gender;
            TextView chip = CwUi.chip(c, BODY_LABELS[i], on);
            chip.setEnabled(!locked || on);
            chip.setOnClickListener(v -> {
                if (finished || value == gender || !canSwitchGender || System.currentTimeMillis() < genderLockUntil) return;
                genderLockUntil = System.currentTimeMillis() + 1600;
                pending.clear();
                gender = value;
                if (cb != null) cb.onGender(value);
                render();
                ui.postDelayed(this::render, 1650);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(30), 1f);
            if (i > 0) lp.leftMargin = dp(6);
            bodyRow.addView(chip, lp);
        }

        if ("faction".equals(active)) { renderFaction(c); return; }

        // [fusion] un seul mode : articles du catalogue et reglages dans la meme rangee d'emplacements
        List<Slot> ss = slots();
        Slot chosenSlot = currentSlot(ss);
        boolean hasSlots = chosenSlot != null;
        boolean catalogue = hasSlots && chosenSlot.group != null;
        List<Group> gs = groups();

        boolean empty = fields.isEmpty();
        statusText.setVisibility(empty || !supported ? VISIBLE : GONE);
        statusText.setText(empty ? "Chargement…" : "Personnage non personnalisable. Choisis Homme ou Femme.");
        saveBtn.setEnabled(supported && !empty);
        updateSaveLabel();
        cancelBtn.setVisibility(creation ? GONE : VISIBLE);

        selection.setVisibility(hasSlots ? VISIBLE : GONE);
        for (View av : articleViews) av.setVisibility(catalogue ? VISIBLE : GONE);
        grid.setVisibility(catalogue ? VISIBLE : GONE);
        typeScroll.setVisibility(catalogue ? VISIBLE : GONE);
        fieldsScroll.setVisibility(catalogue ? GONE : VISIBLE);

        Object[] info = tabInfo(active);
        String tabTitle = info != null ? (String) info[1] : "Ta tenue";

        if (catalogue) {
            Group chosen = chosenSlot.group;
            Field cf = field(chosen.key);
            int n = chosen.items.size();
            int sel = cf != null ? cf.val : 0;
            Item piece = (sel >= 1 && sel <= n) ? chosen.items.get(sel - 1) : null;
            leftTitle.setText(labelOfKey(chosen.key).toUpperCase(java.util.Locale.FRANCE) + " (" + n + ")");
            groupName.setText(labelOfKey(chosen.key));
            pieceNumber.setText((piece != null ? sel : 0) + " / " + n);
            pieceName.setText(piece != null ? pretty(piece.name) : "Aucun article");
            // boutons Retirer : actifs seulement si quelque chose est porte
            boolean wornHere = piece != null;
            boolean wornAny = false;
            for (Group g2 : gs) { Field f2 = field(g2.key); if (f2 != null && f2.val != 0) { wornAny = true; break; } }
            removeBtn.setEnabled(wornHere);
            removeBtn.setAlpha(wornHere ? 1f : 0.4f);
            removeAllBtn.setEnabled(wornAny);
            removeAllBtn.setAlpha(wornAny ? 1f : 0.4f);
            removeAllBtn.setVisibility(gs.size() > 1 ? VISIBLE : GONE);
            renderSlots(c, ss, chosenSlot);
            boolean changed = !gridKey.equals(chosen.model + ":" + chosen.key);
            gridKey = chosen.model + ":" + chosen.key;
            gridItems.clear();
            gridItems.add(new Object[]{chosen, -1});   // 1re case : "Retirer"
            renderTypes(c, chosen);
            for (int i = 0; i < n; i++)
                if (typeFilter.isEmpty() || typeFilter.equals(chosen.items.get(i).type)) gridItems.add(new Object[]{chosen, i});
            adapter.notifyDataSetChanged();
            if (changed) grid.setSelection(0);
        } else {
            gridKey = "";
            leftTitle.setText((hasSlots ? slotLabel(chosenSlot) : tabTitle).toUpperCase(java.util.Locale.FRANCE));
            if (hasSlots) renderSlots(c, ss, chosenSlot); else slotsRow.removeAllViews();
            renderFields(c, chosenSlot);
        }
    }

    /** Categorie "Faction" : un bouton par tenue. Le choix ferme le magasin et le serveur habille le joueur. */
    private void renderFaction(Context c) {
        gridKey = "";
        statusText.setVisibility(GONE);
        selection.setVisibility(GONE);
        grid.setVisibility(GONE);
        typeScroll.setVisibility(GONE);
        fieldsScroll.setVisibility(VISIBLE);
        saveBtn.setEnabled(supported && !fields.isEmpty());
        cancelBtn.setVisibility(VISIBLE);
        leftTitle.setText("VÊTEMENTS DE FACTION");
        fieldsBox.removeAllViews();
        for (Object[] outfit : FACTION_OUTFITS) {
            final int code = (Integer) outfit[0];
            TextView b = CwUi.ghostButton(c, (String) outfit[1]);
            b.setTextSize(11f);
            b.setOnClickListener(v -> {
                if (finished || cb == null) return;
                finished = true;
                cb.onFaction(code);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(38));
            lp.bottomMargin = dp(6);
            fieldsBox.addView(b, lp);
        }
    }

    /** Sous-categories (T-shirts, Sweats...) au-dessus de la grille. */
    private void renderTypes(Context c, Group g) {
        List<String> types = new ArrayList<>();
        for (Item it : g.items)
            if (it.type != null && !it.type.isEmpty() && !types.contains(it.type)) types.add(it.type);
        if (!types.contains(typeFilter)) typeFilter = "";
        types.add(0, "");
        typeRow.removeAllViews();
        if (types.size() < 3) return;
        for (final String t : types) {
            TextView chip = CwUi.chip(c, t.isEmpty() ? "Tout" : t, t.equals(typeFilter));
            chip.setPadding(dp(10), 0, dp(10), 0);
            chip.setOnClickListener(v -> { typeFilter = t; gridKey = ""; render(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(28));
            lp.rightMargin = dp(5);
            typeRow.addView(chip, lp);
        }
    }

    private boolean wornInTab(String tab) {
        for (Field f : fields) if (tab.equals(f.tab) && f.key.startsWith("south") && f.val != 0) return true;
        return false;
    }

    /** Apercu 3D de l'article s'il existe, sinon sa texture. */
    private static String previewUrl(Context c, int model, String texture) {
        String thumb = "thumbs/" + model + "/" + texture.substring(0, texture.lastIndexOf('.')) + ".webp";
        try (InputStream probe = c.getAssets().open("clothes/" + thumb)) {
            return "file:///android_asset/clothes/" + thumb;
        } catch (java.io.IOException e) {
            return "file:///android_asset/clothes/south/" + texture;
        }
    }

    /** Emplacements de la categorie : une case par sous-categorie, miniature de l'article porte et croix pour le retirer. */
    private void renderSlots(Context c, List<Slot> list, final Slot chosenSlot) {
        slotsRow.removeAllViews();
        for (final Slot entry : list) {
            if (entry.group == null) { addSettingSlot(c, entry, entry == chosenSlot); continue; }
            final Group sg = entry.group;
            final Group chosen = chosenSlot.group;
            Field sf = field(sg.key);
            int sv = sf != null ? sf.val : 0;
            boolean cur = sg == chosen;
            boolean worn = sv >= 1 && sv <= sg.items.size();
            FrameLayout slot = new FrameLayout(c);
            slot.setBackground(CwUi.box(c, cur ? ACC_SOFT : 0x14FFFFFF, cur ? ACC : CwUi.LINE));
            slot.setClickable(true);
            slot.setOnClickListener(v -> { focusedKey = sg.key; render(); });
            ImageView si = new ImageView(c);
            si.setScaleType(ImageView.ScaleType.FIT_CENTER);
            FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -1);
            ip.setMargins(dp(5), dp(5), dp(5), dp(17));
            slot.addView(si, ip);
            if (worn) {
                try {
                    Glide.with(c).load(previewUrl(c, sg.model, sg.items.get(sv - 1).texture))
                            .override(dp(96)).diskCacheStrategy(DiskCacheStrategy.RESOURCE).dontAnimate().into(si);
                } catch (Throwable t) { si.setImageDrawable(null); }
            } else {
                try { Glide.with(c).clear(si); } catch (Throwable ignored) {}
                si.setImageDrawable(null);
                TextView plus = CwUi.text(c, "+", 20f, CwUi.MUTED, CwUi.bold(c));
                plus.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-1, -1);
                pp.bottomMargin = dp(12);
                slot.addView(plus, pp);
            }
            TextView lab = CwUi.text(c, labelOfKey(sg.key), 8.5f, cur ? ACC : CwUi.MUTED, CwUi.bold(c));
            lab.setSingleLine(true);
            lab.setEllipsize(TextUtils.TruncateAt.END);
            lab.setGravity(Gravity.CENTER);
            FrameLayout.LayoutParams lp2 = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            lp2.setMargins(dp(3), 0, dp(3), dp(4));
            slot.addView(lab, lp2);
            if (worn) {
                TextView x = CwUi.text(c, "✕", 9f, CwUi.TEXT, CwUi.bold(c));
                x.setGravity(Gravity.CENTER);
                x.setBackground(CwUi.box(c, INK, CwUi.LINE));
                x.setClickable(true);
                x.setContentDescription("Retirer");
                x.setOnClickListener(v -> { focusedKey = sg.key; setOption(sg.key, 0); });
                FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
                xp.setMargins(0, dp(2), dp(2), 0);
                slot.addView(x, xp);
            }
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(60), dp(66));
            if (slotsRow.getChildCount() > 0) sl.leftMargin = dp(5);
            slotsRow.addView(slot, sl);
        }
    }

    /** Case d'un reglage (style + couleur) dans la rangee d'emplacements : valeur courante au centre. */
    private void addSettingSlot(Context c, final Slot sl, boolean cur) {
        Field f = sl.fields.get(0);
        boolean worn = f.val > f.min || (f.min > 0 && f.val > 0);
        FrameLayout slot = new FrameLayout(c);
        slot.setBackground(CwUi.box(c, cur ? ACC_SOFT : 0x14FFFFFF, cur ? ACC : CwUi.LINE));
        slot.setClickable(true);
        slot.setOnClickListener(v -> { focusedKey = sl.key; render(); });
        TextView val = CwUi.text(c, f.val + "/" + f.max, 11f, cur ? ACC : CwUi.TEXT, CwUi.bold(c));
        val.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams vp = new FrameLayout.LayoutParams(-1, -1);
        vp.bottomMargin = dp(12);
        slot.addView(val, vp);
        TextView lab = CwUi.text(c, slotLabel(sl), 8.5f, cur ? ACC : CwUi.MUTED, CwUi.bold(c));
        lab.setSingleLine(true);
        lab.setEllipsize(TextUtils.TruncateAt.END);
        lab.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams lp2 = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        lp2.setMargins(dp(3), 0, dp(3), dp(4));
        slot.addView(lab, lp2);
        if (worn && f.min == 0) {
            TextView x = CwUi.text(c, "✕", 9f, CwUi.TEXT, CwUi.bold(c));
            x.setGravity(Gravity.CENTER);
            x.setBackground(CwUi.box(c, INK, CwUi.LINE));
            x.setClickable(true);
            x.setContentDescription("Retirer");
            x.setOnClickListener(v -> { focusedKey = sl.key; setOption(sl.key, 0); });
            FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
            xp.setMargins(0, dp(2), dp(2), 0);
            slot.addView(x, xp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(60), dp(66));
        if (slotsRow.getChildCount() > 0) lp.leftMargin = dp(5);
        slotsRow.addView(slot, lp);
    }

    private String labelOfKey(String key) {
        String l = LABELS.get(key);
        return l != null ? l : key;
    }

    private void renderFields(Context c, Slot sl) {
        fieldsBox.removeAllViews();
        if (sl != null) for (final Field f : sl.fields) {
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(CwUi.box(c, 0x10FFFFFF, CwUi.LINE));
            box.setPadding(dp(8), dp(6), dp(8), dp(6));
            box.addView(CwUi.text(c, labelOf(f), 10.5f, CwUi.TEXT, CwUi.medium(c)));
            TextView value = CwUi.text(c, f.val + " / " + f.max, 11f, ACC, CwUi.bold(c));
            box.addView(selector(c, value, v -> setOption(f.key, f.val - 1), v -> setOption(f.key, f.val + 1)), marginTop(-1, -2, 4));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            fieldsBox.addView(box, lp);
        }
        if (fieldsBox.getChildCount() == 0) {
            TextView t = CwUi.text(c, "Rien à personnaliser dans cette catégorie.", 12f, CwUi.MUTED, CwUi.regular(c));
            t.setPadding(0, dp(10), 0, 0);
            fieldsBox.addView(t);
        }
    }

    // =====================================================================
    // Grille des pieces
    // =====================================================================
    /** Vignette decoupee a la forme du vetement (haut, bas, chaussures, chapeau). */
    private static final class ShapeImage extends ImageView {
        String key = "";
        private final android.graphics.Path path = new android.graphics.Path();
        ShapeImage(Context c) { super(c); }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            String k = key.toLowerCase(java.util.Locale.ROOT);
            float[] p = k.contains("top") ? new float[]{35,5, 65,5, 98,30, 85,50, 74,42, 74,95, 26,95, 26,42, 15,50, 2,30}
                    : k.contains("bottom") ? new float[]{25,5, 75,5, 82,95, 58,95, 50,35, 42,95, 18,95}
                    : k.contains("shoes") ? new float[]{10,35, 40,35, 55,55, 92,65, 95,82, 8,82}
                    : k.contains("hat") ? new float[]{15,65, 20,35, 40,20, 62,22, 75,40, 98,68, 75,75}
                    : null;
            int save = canvas.save();
            if (p != null) {
                path.reset();
                for (int i = 0; i < p.length; i += 2) {
                    float x = p[i] * getWidth() / 100f, y = p[i + 1] * getHeight() / 100f;
                    if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                path.close();
                canvas.clipPath(path);
            }
            super.onDraw(canvas);
            canvas.restoreToCount(save);
        }
    }

    private final class ItemAdapter extends BaseAdapter {
        @Override public int getCount() { return gridItems.size(); }
        @Override public Object getItem(int p) { return gridItems.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Context c = parent.getContext();
            FrameLayout cell;
            ImageView img;
            TextView num, none;
            if (convert instanceof FrameLayout) {
                cell = (FrameLayout) convert;
                img = (ImageView) cell.getChildAt(0);
                num = (TextView) cell.getChildAt(1);
                none = (TextView) cell.getChildAt(2);
            } else {
                cell = new FrameLayout(c);
                cell.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(96)));
                img = new ShapeImage(c);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -1);
                ip.setMargins(dp(4), dp(4), dp(4), dp(28));
                cell.addView(img, ip);
                num = CwUi.text(c, "", 10f, CwUi.TEXT, CwUi.bold(c));
                num.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
                np.bottomMargin = dp(2);
                cell.addView(num, np);
                none = CwUi.text(c, "✕", 24f, CwUi.MUTED, CwUi.bold(c));
                none.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(-1, -1);
                xp.bottomMargin = dp(26);
                cell.addView(none, xp);
            }
            Object[] e = gridItems.get(pos);
            Group g = (Group) e[0];
            int idx = (Integer) e[1];
            Field f = field(g.key);
            boolean isNone = idx < 0;
            boolean selected = f != null && f.val == idx + 1;   // "Retirer" : idx = -1 -> valeur 0
            cell.setBackground(CwUi.box(c, selected ? ACC_SOFT : 0x14FFFFFF, selected ? ACC : CwUi.LINE));
            num.setText(isNone ? "RETIRER" : "N\u00b0" + (idx + 1) + (shopMode && !creation ? "\n$" + priceOf(g.key, idx + 1) : ""));
            ((ShapeImage) img).key = g.key;
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.invalidate();
            num.setTextSize(isNone ? 8.5f : 10f);
            num.setTextColor(selected ? ACC : CwUi.TEXT);
            none.setVisibility(isNone ? VISIBLE : GONE);
            none.setTextColor(selected ? ACC : CwUi.MUTED);
            if (isNone) {
                try { Glide.with(c).clear(img); } catch (Throwable ignored) {}
                img.setImageDrawable(null);
                return cell;
            }
            // miniature 3D si elle existe, sinon l'image d'origine
            String tex = g.items.get(idx).texture;
            String thumb = "thumbs/" + g.model + "/" + tex.substring(0, tex.lastIndexOf('.')) + ".webp";
            try (InputStream probe = c.getAssets().open("clothes/" + thumb)) {
                ((ShapeImage) img).key = "";   // pas de decoupe sur un rendu 3D
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            } catch (java.io.IOException ioEx) {
                thumb = "south/" + tex;
            }
            try {
                Glide.with(c)
                        .load("file:///android_asset/clothes/" + thumb)
                        .override(dp(96))
                        .diskCacheStrategy(DiskCacheStrategy.RESOURCE)
                        .dontAnimate()
                        .into(img);
            } catch (Throwable t) {
                img.setImageDrawable(null);
            }
            return cell;
        }
    }

    // =====================================================================
    // Catalogue (assets/clothes/south/catalogue.json)
    // =====================================================================
    private void loadCatalogueAsync() {
        if (sCatalogue != null) return;
        final Context app = getContext().getApplicationContext();
        new Thread(() -> {
            List<Group> out = new ArrayList<>();
            try (InputStream in = app.getAssets().open("clothes/south/catalogue.json")) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                JSONArray arr = new JSONArray(buf.toString("UTF-8"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Group g = new Group();
                    g.model = o.optInt("model");
                    g.key = o.optString("key");
                    g.tab = o.optString("tab");
                    JSONArray items = o.optJSONArray("items");
                    if (items != null) {
                        for (int j = 0; j < items.length(); j++) {
                            JSONObject io = items.getJSONObject(j);
                            Item it = new Item();
                            it.name = io.optString("name");
                            it.texture = io.optString("texture");
                            it.type = io.optString("type");
                            g.items.add(it);
                        }
                    }
                    out.add(g);
                }
            } catch (Exception e) {
                Log.e(TAG, "catalogue illisible : " + e.getMessage());
            }
            ui.post(() -> {
                sCatalogue = out;
                if (isOpen()) render();
            });
        }, "cw-clothes-catalogue").start();
    }
}
