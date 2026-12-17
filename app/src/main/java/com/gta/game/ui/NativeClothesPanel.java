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
 * Meme protocole que l'ancienne page assets/clothes/index.html :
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
    }

    private static final String TAG = "CwClothes";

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

    // ---- donnees ----
    private static final class Field {
        String key, label, tab;
        int min, max, val;
    }

    private static final class Item {
        String name, texture;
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
    private boolean creation, finished, original;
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
    private TextView tabName, leftTitle, statusText, groupName, pieceName, pieceNumber, restoreBtn, modeCollection, modeSettings, creationBanner, cancelBtn, saveBtn;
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
    public void open(String json, boolean creationMode) {
        finished = false;
        bodyMigrated = false;
        creation = creationMode;
        original = false;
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
        LayoutParams llp = new LayoutParams(Math.min(dp(250), Math.round(screen * 0.31f)), -1, Gravity.START);
        llp.setMargins(dp(10), dp(10), 0, dp(10));
        addView(left, llp);

        leftTitle = CwUi.text(c, "VÊTEMENTS", 12f, CwUi.TEXT, CwUi.bold(c));
        leftTitle.setSingleLine(true);
        leftTitle.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(leftTitle);

        grid = new GridView(c);
        grid.setNumColumns(3);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(6));
        grid.setVerticalSpacing(dp(6));
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(OVER_SCROLL_NEVER);
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            Group g = currentGroup();
            if (g == null || pos < 0 || pos >= g.items.size()) return;
            focusedKey = g.key;
            setOption(g.key, pos + 1);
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
        LayoutParams plp = new LayoutParams(Math.min(dp(270), Math.round(screen * 0.34f)), -1, Gravity.END);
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

        creationBanner = CwUi.text(c, "Choisis ta tenue de départ puis confirme.", 10f, 0xFFFFFFFF, CwUi.bold(c));
        creationBanner.setBackground(CwUi.box(c, CwUi.ACCENT, 0));
        creationBanner.setPadding(dp(8), dp(5), dp(8), dp(5));
        creationBanner.setVisibility(GONE);
        content.addView(creationBanner, marginTop(-1, -2, 6));

        // categories
        tabRow = new LinearLayout(c);
        tabRow.setOrientation(LinearLayout.VERTICAL);
        content.addView(tabRow, marginTop(-1, -2, 8));
        tabName = CwUi.text(c, "", 11f, CwUi.ACCENT, CwUi.bold(c));
        content.addView(tabName, marginTop(-1, -2, 2));

        // homme / femme
        bodyRow = new LinearLayout(c);
        bodyRow.setOrientation(LinearLayout.HORIZONTAL);
        content.addView(bodyRow, marginTop(-1, -2, 8));

        // collection / reglages (couleurs, visage...)
        LinearLayout modes = new LinearLayout(c);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        modeCollection = CwUi.chip(c, "ARTICLES", true);
        modeSettings = CwUi.chip(c, "RÉGLAGES", false);
        modeCollection.setOnClickListener(v -> { original = false; render(); });
        modeSettings.setOnClickListener(v -> { original = true; render(); });
        modes.addView(modeCollection, new LinearLayout.LayoutParams(0, dp(30), 1f));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(0, dp(30), 1f);
        ml.leftMargin = dp(6);
        modes.addView(modeSettings, ml);
        content.addView(modes, marginTop(-1, -2, 6));

        statusText = CwUi.text(c, "Chargement…", 11f, CwUi.MUTED, CwUi.medium(c));
        content.addView(statusText, marginTop(-1, -2, 8));

        // sous-categorie + article
        selection = new LinearLayout(c);
        selection.setOrientation(LinearLayout.VERTICAL);
        selection.addView(CwUi.eyebrow(c, "Sous-catégorie"));
        groupName = CwUi.text(c, "", 11.5f, CwUi.TEXT, CwUi.bold(c));
        selection.addView(selector(c, groupName, v -> stepGroup(-1), v -> stepGroup(1)), marginTop(-1, -2, 4));
        selection.addView(CwUi.eyebrow(c, "Article"), marginTop(-2, -2, 8));
        pieceNumber = CwUi.text(c, "", 11.5f, CwUi.TEXT, CwUi.bold(c));
        selection.addView(selector(c, pieceNumber, v -> step(-1), v -> step(1)), marginTop(-1, -2, 4));
        pieceName = CwUi.text(c, "", 9.5f, CwUi.MUTED, CwUi.regular(c));
        pieceName.setSingleLine(true);
        pieceName.setEllipsize(TextUtils.TruncateAt.END);
        selection.addView(pieceName, marginTop(-1, -2, 4));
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
        saveBtn.setOnClickListener(v -> save());
        cancelBtn = CwUi.ghostButton(c, "✕ QUITTER");
        cancelBtn.setTextSize(10.5f);
        cancelBtn.setOnClickListener(v -> cancel());
        foot.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(40), 1.35f));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(40), 1f);
        cl.leftMargin = dp(6);
        foot.addView(cancelBtn, cl);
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
        rot.setProgressTintList(android.content.res.ColorStateList.valueOf(CwUi.ACCENT));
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
    // Logique (identique a l'ancien clothes.js)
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
        int m = (model == 9 || model == 12) ? 9 : 7;
        for (Group g : cat) {
            if (g.model != m) continue;
            Field f = field(g.key);
            if (f != null && active.equals(f.tab)) out.add(g);
        }
        return out;
    }

    private Group currentGroup() {
        List<Group> gs = groups();
        for (Group g : gs) if (g.key.equals(focusedKey)) return g;
        return gs.isEmpty() ? null : gs.get(0);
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
        if (v < 1) v = n;
        if (v > n) v = 1;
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

    /** Remet la piece (ou les reglages de l'onglet) portee a l'ouverture du magasin. */
    private void restore() {
        List<String> keys = new ArrayList<>();
        Group g = currentGroup();
        if (!original && g != null) keys.add(g.key);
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
        if (!fields.isEmpty() && !hasTab(active)) active = fields.get(0).tab;

        // categories : icones sur des rangees de 5
        tabRow.removeAllViews();
        LinearLayout line = null;
        int count = 0;
        for (Object[] t : TABS) {
            final String tab = (String) t[0];
            if (!hasTab(tab)) continue;
            if (count % 5 == 0) {
                line = new LinearLayout(c);
                line.setOrientation(LinearLayout.HORIZONTAL);
                line.setWeightSum(5f);
                tabRow.addView(line, marginTop(-1, -2, count == 0 ? 0 : 5));
            }
            boolean on = tab.equals(active);
            FrameLayout b = new FrameLayout(c);
            b.setBackground(on ? CwUi.button(c, CwUi.ACCENT, 0xFF2F6BD6, 0) : CwUi.button(c, CwUi.BG_CARD, CwUi.BG_CARD_ON, CwUi.LINE));
            b.addView(new TabIcon(c, ICONS.get(tab), on ? 0xFFFFFFFF : CwUi.TEXT), new LayoutParams(-1, -1));
            b.setContentDescription((String) t[1]);
            b.setClickable(true);
            b.setOnClickListener(v -> { active = tab; focusedKey = ""; render(); focusCamera(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            if (count % 5 != 0) lp.leftMargin = dp(5);
            line.addView(b, lp);
            count++;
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

        // modes
        List<Group> gs = groups();
        boolean catalogue = !original && !gs.isEmpty();
        styleChip(modeCollection, catalogue);
        styleChip(modeSettings, !catalogue);

        boolean empty = fields.isEmpty();
        statusText.setVisibility(empty || !supported ? VISIBLE : GONE);
        statusText.setText(empty ? "Chargement…" : "Personnage non personnalisable. Choisis Homme ou Femme.");
        saveBtn.setEnabled(supported && !empty);
        cancelBtn.setVisibility(creation ? GONE : VISIBLE);

        selection.setVisibility(catalogue ? VISIBLE : GONE);
        grid.setVisibility(catalogue ? VISIBLE : GONE);
        fieldsScroll.setVisibility(catalogue ? GONE : VISIBLE);

        Object[] info = tabInfo(active);
        String tabTitle = info != null ? (String) info[1] : "Ta tenue";

        if (catalogue) {
            Group chosen = currentGroup();
            Field cf = field(chosen.key);
            int n = chosen.items.size();
            int sel = cf != null ? cf.val : 0;
            Item piece = (sel >= 1 && sel <= n) ? chosen.items.get(sel - 1) : null;
            leftTitle.setText(labelOfKey(chosen.key).toUpperCase(java.util.Locale.FRANCE) + " (" + n + ")");
            groupName.setText(labelOfKey(chosen.key));
            pieceNumber.setText((piece != null ? sel : 0) + " / " + n);
            pieceName.setText(piece != null ? pretty(piece.name) : "Aucun article");
            boolean changed = !gridKey.equals(chosen.model + ":" + chosen.key);
            gridKey = chosen.model + ":" + chosen.key;
            gridItems.clear();
            for (int i = 0; i < n; i++) gridItems.add(new Object[]{chosen, i});
            adapter.notifyDataSetChanged();
            if (changed) grid.setSelection(Math.max(0, sel - 1));
        } else {
            gridKey = "";
            leftTitle.setText(tabTitle.toUpperCase(java.util.Locale.FRANCE));
            renderFields(c);
        }
    }

    private String labelOfKey(String key) {
        String l = LABELS.get(key);
        return l != null ? l : key;
    }

    private void styleChip(TextView t, boolean on) {
        Context c = getContext();
        t.setTextColor(on ? 0xFF0B0B0D : CwUi.TEXT);
        t.setBackground(on ? CwUi.button(c, CwUi.TEXT, 0xFFD6D8DC, 0) : CwUi.button(c, CwUi.BG_CARD, CwUi.BG_CARD_ON, CwUi.LINE));
    }

    private void renderFields(Context c) {
        fieldsBox.removeAllViews();
        for (final Field f : fields) {
            if (!active.equals(f.tab) || f.key.startsWith("south")) continue;
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(CwUi.box(c, 0x10FFFFFF, CwUi.LINE));
            box.setPadding(dp(8), dp(6), dp(8), dp(6));
            box.addView(CwUi.text(c, labelOf(f), 10.5f, CwUi.TEXT, CwUi.medium(c)));
            TextView value = CwUi.text(c, f.val + " / " + f.max, 11f, CwUi.ACCENT, CwUi.bold(c));
            box.addView(selector(c, value, v -> setOption(f.key, f.val - 1), v -> setOption(f.key, f.val + 1)), marginTop(-1, -2, 4));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(6);
            fieldsBox.addView(box, lp);
        }
        if (fieldsBox.getChildCount() == 0) {
            TextView t = CwUi.text(c, "Aucun réglage pour cette catégorie.", 12f, CwUi.MUTED, CwUi.regular(c));
            t.setPadding(0, dp(10), 0, 0);
            fieldsBox.addView(t);
        }
    }

    // =====================================================================
    // Grille des pieces
    // =====================================================================
    private final class ItemAdapter extends BaseAdapter {
        @Override public int getCount() { return gridItems.size(); }
        @Override public Object getItem(int p) { return gridItems.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Context c = parent.getContext();
            FrameLayout cell;
            ImageView img;
            TextView num;
            if (convert instanceof FrameLayout) {
                cell = (FrameLayout) convert;
                img = (ImageView) cell.getChildAt(0);
                num = (TextView) cell.getChildAt(1);
            } else {
                cell = new FrameLayout(c);
                cell.setLayoutParams(new android.widget.AbsListView.LayoutParams(-1, dp(76)));
                img = new ImageView(c);
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(-1, -1);
                ip.setMargins(dp(4), dp(4), dp(4), dp(15));
                cell.addView(img, ip);
                num = CwUi.text(c, "", 10f, CwUi.TEXT, CwUi.bold(c));
                num.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
                np.bottomMargin = dp(2);
                cell.addView(num, np);
            }
            Object[] e = gridItems.get(pos);
            Group g = (Group) e[0];
            int idx = (Integer) e[1];
            Field f = field(g.key);
            boolean selected = f != null && f.val == idx + 1;
            cell.setBackground(CwUi.box(c, selected ? 0x2E3B82FF : 0x14FFFFFF, selected ? CwUi.ACCENT : CwUi.LINE));
            num.setText(String.valueOf(idx + 1));
            num.setTextColor(selected ? CwUi.ACCENT : CwUi.TEXT);
            try {
                Glide.with(c)
                        .load("file:///android_asset/clothes/south/" + g.items.get(idx).texture)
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
