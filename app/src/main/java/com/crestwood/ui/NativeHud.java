package com.crestwood.ui;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.constraintlayout.widget.ConstraintLayout;

import com.gta.game.R;

import org.json.JSONObject;

/**
 * [Crestwood v36] HUD natif (etape 1 de la sortie du HTML) : compteur + panneau d'infos.
 * Utilise par les DEUX activites (com.gta.game.SAMP 64 bits et com.gta.game32.SAMP 32 bits).
 *
 * Les valeurs arrivent du fil du jeu : elles sont gardees ici puis UNE seule mise a jour est postee
 * sur le fil de l'interface (pas de JSON, pas de evaluateJavascript a chaque image comme avant).
 * Le HUD natif suit la visibilite de la couche WebView du HUD : il se cache quand un panneau plein
 * ecran (banque, telephone, boutique...) remplace le HUD, et revient avec lui.
 */
public final class NativeHud {
    /**
     * Script injecte dans la page HTML du HUD : cache les parties devenues natives.
     * withSpeedoInfo = true  : compteur + panneau d'infos natifs aussi (32 bits, pas d'ImGui pour ca)
     * withSpeedoInfo = false : seule la minimap est native (64 bits : compteur et infos = ImGui, voir Speedometer.cpp / HudInfo.cpp)
     */
    public static String hideHtmlJs(boolean withSpeedoInfo) {
        return "(function(){var d=document.documentElement;if(d.classList.contains('cw-native-hud'))return;"
                + "d.classList.add('cw-native-hud');window.CwNativeHud=1;"
                + (withSpeedoInfo
                    ? "d.classList.add('cw-native-speedo');d.classList.add('cw-native-info32');"
                      + "var f=document.querySelector('.literal-speedometer-frame');if(f){try{f.src='about:blank';}catch(e){}f.remove();}"
                    : "")
                // minimap native : la minimap HTML ne calcule plus rien (sinon deux GPS en meme temps)
                + "window.Minimap={update:function(){}};var st=document.createElement('style');st.textContent='.info-pill.money,.literal-status-bars,.tc-combat,.tc-stick-zone,.tc-stick,.tc-pedals,.tc-steer,.tc-veh-actions,.minimap-frame,.mm-ring,.mm-ring-icons,.quick-actions,.cw18-chatpin,.wanted-row,.info-pill.time,.info-pill.account,.info-pill.coin,.info-pill.location,.weapon-panel,.ammo-row,.engine-toggle-button,.voice-talk-button{display:none!important}';document.head.appendChild(st);"
                // style en ligne : passe devant les feuilles du HUD HTML qui forcent leur affichage
                + "document.querySelectorAll('.info-pill.money,.literal-status-bars,.minimap-frame,.mm-ring,.mm-ring-icons,.quick-actions,.cw18-chatpin,.wanted-row,.info-pill.time,.info-pill.account,.info-pill.coin,.info-pill.location,.weapon-panel,.ammo-row,.animations-toggle-button,.engine-toggle-button,.voice-talk-button').forEach(function(e){e.style.setProperty('display','none','important');});"
                + "window.MinimapBridge={setBlips:function(){},setWaypoint:function(){},clearWaypoint:function(){},setZoom:function(){},distanceLeft:function(){return -1;}};"
                // option \"minimap masquee\" de la roue -> minimap native
                + "var sync=function(){try{window.SampHud&&SampHud.nativeMinimap&&SampHud.nativeMinimap(!document.body.classList.contains('cw-minimap-off'));}catch(e){}"
                + "try{window.SampHud&&SampHud.nativeChat&&SampHud.nativeChat(!document.body.classList.contains('cw-chat-off'));}catch(e){}};"
                + "sync();new MutationObserver(sync).observe(document.body,{attributes:true,attributeFilter:['class']});"
                + "try{window.crestwoodSyncTouchBounds&&window.crestwoodSyncTouchBounds();}catch(e){}})();";
    }

    private final Activity act;
    private final View root;
    private final SpeedoView speedo;
    private final InfoPanelView info;
    private final MinimapView minimap;
    private final ChatFeedView chat;
    private final QuickButtonsView quick;
    private volatile View hudLayer;
    private final boolean withSpeedoInfo;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // derniers etats (ecrits par le fil du jeu, lus sur le fil UI)
    private volatile float health = 100, armour, hunger = 100, thirst = 100, energy = 100, speed, vehHealth = 100, posX, posY;
    private volatile float camFx, camFy = 1, heading;
    private volatile boolean minimapOn = true;
    private volatile boolean chatOn = true, chatTyping;
    private volatile int kbHeight;
    private volatile int fuel = 100, money = Integer.MIN_VALUE, coins = Integer.MIN_VALUE, account, wanted;
    private volatile boolean inVehicle, dead, belt = true, gotState;
    private volatile String forcedLocation;
    private volatile boolean pending;
    private boolean lastShown;

    private final Runnable apply = new Runnable() {
        @Override public void run() { pending = false; applyNow(); }
    };
    private final Runnable watch = new Runnable() {
        @Override public void run() { syncVisibility(); pollState(); ui.postDelayed(this, 200); }
    };

    private NativeHud(Activity act, View root, View hudLayer, boolean withSpeedoInfo) {
        this.act = act;
        this.root = root;
        this.hudLayer = hudLayer;
        this.withSpeedoInfo = withSpeedoInfo;
        this.speedo = root.findViewById(R.id.cwSpeedo);
        this.info = root.findViewById(R.id.cwInfoPanel);
        this.minimap = root.findViewById(R.id.cwMinimap);
        this.chat = root.findViewById(R.id.cwChatFeed);
        this.quick = root.findViewById(R.id.cwQuick);
        if (!withSpeedoInfo) {   // 64 bits : compteur et infos sont dessines par le jeu (ImGui)
            if (speedo != null) speedo.setVisibility(View.GONE);
            if (info != null) info.setVisibility(View.GONE);
        }
        this.status = new CwStatusView(act);
        ((ViewGroup) root).addView(status, new FrameLayout.LayoutParams(-1, -1));
        applyChatLayout();
        applyQuickLayout();
        ui.postDelayed(() -> { applyChatLayout(); applyQuickLayout(); if (minimap != null) minimap.requestLayout(); }, 600);   // marges d'encoche : connues une fois la fenetre attachee
        ui.post(watch);
    }

    /** Ajoute le HUD natif dans parent, juste SOUS la couche WebView du HUD (hudLayer). */
    public static NativeHud attach(Activity act, ViewGroup parent, View hudLayer, boolean withSpeedoInfo) {
        if (act == null || parent == null) return null;
        try {
            View v = LayoutInflater.from(act).inflate(R.layout.cw_native_hud, parent, false);
            ViewGroup.LayoutParams lp;
            if (parent instanceof ConstraintLayout) {
                ConstraintLayout.LayoutParams c = new ConstraintLayout.LayoutParams(0, 0);
                c.startToStart = ConstraintLayout.LayoutParams.PARENT_ID;
                c.endToEnd = ConstraintLayout.LayoutParams.PARENT_ID;
                c.topToTop = ConstraintLayout.LayoutParams.PARENT_ID;
                c.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
                lp = c;
            } else {
                lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            int at = hudLayer != null ? parent.indexOfChild(hudLayer) : -1;
            if (at < 0) at = parent.getChildCount();
            parent.addView(v, at, lp);
            return new NativeHud(act, v, hudLayer, withSpeedoInfo);
        } catch (Throwable t) {
            android.util.Log.e("CwNativeHud", "attach", t);
            return null;
        }
    }

    /** La couche WebView du HUD a ete recreee (rebuildWebLayers) : le HUD natif suit la nouvelle. */
    public void setHudLayer(View layer) {
        hudLayer = layer;
        try {   // la nouvelle couche WebView doit rester AU-DESSUS du HUD natif
            ViewGroup p = (ViewGroup) root.getParent();
            if (p != null && layer != null && layer.getParent() == p) {
                int li = p.indexOfChild(layer), ri = p.indexOfChild(root);
                if (ri > li) {
                    ViewGroup.LayoutParams lp = root.getLayoutParams();
                    p.removeView(root);
                    p.addView(root, li, lp);
                }
            }
        } catch (Throwable ignored) { }
        schedule();
    }

    // ---------------------------------------------------------------- entrees (n'importe quel fil)
    public void setPlayer(float health, float armour, float hunger, float thirst, float energy, boolean dead, boolean exhausted,
                          boolean inVehicle, float speed, float vehHealth, float posX, float posY,
                          float camFx, float camFy, float heading) {
        this.camFx = camFx;
        this.camFy = camFy;
        this.heading = heading;
        this.health = dead ? 0 : health;
        this.armour = armour;
        this.hunger = hunger;
        this.thirst = thirst;
        this.energy = exhausted ? 0 : energy;
        this.dead = dead;
        this.inVehicle = inVehicle;
        this.speed = speed;
        this.vehHealth = vehHealth;
        this.posX = posX;
        this.posY = posY;
        this.gotState = true;
        schedule();
    }

    public void setNeeds(int hunger, int thirst) { this.hunger = hunger; this.thirst = thirst; schedule(); }
    public void setFuel(int fuel) { this.fuel = fuel; schedule(); }
    public void setMoney(int money) { this.money = money; schedule(); }

    /** infos du serveur ("@hudv" 9516 et autres) : fuel, belt, veh, hunger, thirst, coin, account, wanted, location */
    public void setInfo(JSONObject o) {
        if (o == null) return;
        if (o.has("pid")) playerId = o.optInt("pid", -1);
        if (o.has("fuel")) fuel = o.optInt("fuel", fuel);
        if (o.has("belt")) belt = o.optInt("belt", 1) != 0 || o.optInt("veh", 1) == 0;
        if (o.has("hunger")) hunger = o.optInt("hunger", (int) hunger);
        if (o.has("thirst")) thirst = o.optInt("thirst", (int) thirst);
        if (o.has("coin")) coins = o.optInt("coin", 0);
        if (o.has("account")) account = o.optInt("account", account);
        if (o.has("accountId")) account = o.optInt("accountId", account);
        if (o.has("wanted")) wanted = o.optInt("wanted", 0);
        if (o.has("location")) forcedLocation = o.optString("location", "").replace('_', ' ');
        if (o.has("money")) money = o.optInt("money", money);
        schedule();
    }

    // ---------------------------------------------------------------- minimap (fil UI)
    public void setMinimapListener(final MinimapView.Listener l) { ui.post(() -> { if (minimap != null) minimap.setListener(l); }); }
    public void setBlips(final String json) { ui.post(() -> { if (minimap != null) minimap.setBlips(json); }); }
    public void setWaypoint(final float x, final float y, final boolean auto) { ui.post(() -> { if (minimap != null) minimap.setWaypoint(x, y, auto); }); }
    public void clearWaypoint() { ui.post(() -> { if (minimap != null) minimap.clearWaypoint(); }); }
    public void setMinimapOn(boolean on) { minimapOn = on; schedule(); }

    // ---------------------------------------------------------------- chat natif (fil de pastilles)
    public void addChat(final String nick, final String text, final int rgb) { ui.post(() -> { if (chat != null) chat.add(nick, text, rgb); }); }
    public void clearChat() { ui.post(() -> { if (chat != null) chat.clear(); }); }
    public void setChatListener(final ChatFeedView.Listener l) { ui.post(() -> { if (chat != null) chat.setListener(l); }); }
    /** option \"chat affiche\" de la roue */
    public void setChatOn(boolean on) { chatOn = on; ui.post(this::applyChatLayout); }
    /** clavier du chat ouvert / ferme (SAMP.nativeKeyboardState) : le fil se colle au-dessus du champ de saisie */
    public void setChatTyping(boolean typing) { chatTyping = typing; ui.post(this::applyChatLayout); }
    public void setKeyboardHeight(int px) { kbHeight = px; if (chatTyping) ui.post(this::applyChatLayout); }

    // ---------------------------------------------------------------- boutons rapides natifs
    private final CwStatusView status;
    private CwControls controls;
    private int playerId = -1;

    // ---------------------------------------------------------------- FLY / GOD (staff uniquement)
    public interface StaffListener { void onStaff(String command); }
    private android.widget.LinearLayout staffBar;
    private volatile boolean staff;

    public void setStaffListener(final StaffListener l) {
        ui.post(() -> {
            if (staffBar != null) return;
            android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
            float u = Math.min(dm.widthPixels, dm.heightPixels) / 1080f;
            staffBar = new android.widget.LinearLayout(act);
            for (final String name : new String[]{"FLY", "GOD"}) {
                android.widget.TextView t = new android.widget.TextView(act);
                t.setText(name);
                t.setTextColor(0xFFFFFFFF);
                t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 21 * u);
                t.setGravity(android.view.Gravity.CENTER);
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor(0xCC070B14);
                bg.setCornerRadius(17 * u);
                t.setBackground(bg);
                t.setOnClickListener(v -> l.onStaff("/cw" + name.toLowerCase(java.util.Locale.US)));
                android.widget.LinearLayout.LayoutParams p = new android.widget.LinearLayout.LayoutParams(Math.round(100 * u), Math.round(42 * u));
                if (staffBar.getChildCount() == 0) p.rightMargin = Math.round(12 * u);
                staffBar.addView(t, p);
            }
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP | android.view.Gravity.START);
            positionStaff(p);
            staffBar.setVisibility(staff ? View.VISIBLE : View.GONE);
            ((ViewGroup) root).addView(staffBar, p);
        });
    }

    /** FLY / GOD centres sous la minimap */
    private void positionStaff(FrameLayout.LayoutParams p) {
        android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
        float u = Math.min(dm.widthPixels, dm.heightPixels) / 1080f;
        float map = MinimapView.mapDiameter(dm);
        p.leftMargin = cutoutLeft() + Math.round(32 * u + (map * 1.25f - 212 * u) / 2f);
        p.topMargin = Math.round(32 * u + map * .82f + 10 * u);
    }

    /** la marge d'encoche n'est connue qu'apres l'attachement : on replace tout quand elle change */
    private int lastInset = -1;
    private void relayoutIfInsetChanged() {
        int inset = cutoutLeft();
        if (inset == lastInset || root.getRootWindowInsets() == null) return;
        lastInset = inset;
        applyQuickLayout();
        applyChatLayout();
        if (minimap != null) minimap.requestLayout();
        if (staffBar != null) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) staffBar.getLayoutParams();
            positionStaff(p);
            staffBar.setLayoutParams(p);
        }
    }

    /** le serveur met "admin" dans la liste de la roue seulement pour le staff */
    public void setStaff(boolean on) {
        staff = on;
        ui.post(() -> { if (staffBar != null) staffBar.setVisibility(staff ? View.VISIBLE : View.GONE); applyChatLayout(); });
    }

    public void setControlsListener(final CwControls.Listener l) { ui.post(() -> { if (controls == null) { controls = new CwControls((FrameLayout) root, l); schedule(); } }); }

    public void setQuickListener(final QuickButtonsView.Listener l) { ui.post(() -> { if (quick != null) quick.setListener(l); }); }

    private int cutoutLeft() {
        android.view.WindowInsets wi = root.getRootWindowInsets();
        return wi != null && wi.getDisplayCutout() != null ? wi.getDisplayCutout().getSafeInsetLeft() / 2 : 0;
    }

    private void applyQuickLayout() {
        if (quick == null) return;
        try {
            android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
            float u = Math.min(dm.widthPixels, dm.heightPixels) / 1080f;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) quick.getLayoutParams();
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            // a droite de la minimap, meme hauteur qu'elle
            float map = MinimapView.mapDiameter(dm);
            lp.leftMargin = cutoutLeft() + Math.round(32 * u + map * 1.25f + 12 * u);
            lp.topMargin = Math.round(32 * u);
            quick.setLayoutParams(lp);
        } catch (Throwable t) {
            android.util.Log.e("CwNativeHud", "quick", t);
        }
    }

    private void applyChatLayout() {
        if (chat == null) return;
        try {
            android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
            float u = Math.min(dm.widthPixels, dm.heightPixels) / 1080f;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) chat.getLayoutParams();
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            float map = MinimapView.mapDiameter(dm);
            float btn = (map * .82f - 24 * u) / 3f;
            lp.leftMargin = cutoutLeft() + Math.round(32 * u + map * 1.25f + 12 * u + btn + 12 * u);
            lp.topMargin = Math.round(32 * u);
            // meme hauteur que la minimap (+ FLY / GOD pour le staff), jamais plus bas, meme en saisie
            chat.setMaxHeight(map * .82f + (staff ? 52 * u : 0));
            lp.bottomMargin = 0;
            chat.setLayoutParams(lp);
            chat.setTyping(chatTyping);
            int want = chatOn ? View.VISIBLE : View.GONE;
            if (chat.getVisibility() != want) chat.setVisibility(want);
        } catch (Throwable t) {
            android.util.Log.e("CwNativeHud", "chat", t);
        }
    }

    private void schedule() {
        if (pending) return;
        pending = true;
        ui.post(apply);
    }

    // ---------------------------------------------------------------- fil UI
    private void applyNow() {
        if (speedo != null && withSpeedoInfo) {
            speedo.setStats(health, hunger, thirst, energy, armour);
            speedo.setDriving(speed, fuel, vehHealth);
            speedo.setBelt(belt);
        }
        if (minimap != null && gotState) {
            minimap.setStats(health, armour, thirst, hunger, energy);
            minimap.setPlayer(posX, posY, camFx, camFy, heading, inVehicle, speed);
        }
        if (info != null && withSpeedoInfo) {
            if (money != Integer.MIN_VALUE) info.setMoney(money);
            if (coins != Integer.MIN_VALUE) info.setCoins(coins);
            info.setAccount(account);
            info.setWanted(wanted);
            String loc = forcedLocation;
            info.setLocation(loc != null && !loc.isEmpty() ? loc : InfoPanelView.cityAt(posX, posY));
        }
        String place = forcedLocation != null && !forcedLocation.isEmpty() ? forcedLocation : InfoPanelView.cityAt(posX, posY);
        status.set(health, armour, hunger, thirst, money, playerId, wanted, gotState ? place : "");
        if (controls != null) controls.setDriving(inVehicle);
        pollState();
        syncVisibility();
    }

    private java.util.function.IntSupplier hudState;
    public void setHudState(java.util.function.IntSupplier s) { hudState = s; }
    private void pollState() {
        if (controls == null || hudState == null) return;
        try {
            int s = hudState.getAsInt();
            controls.setState((s & 1) != 0, (s >> 1) & 0x7FFF, (s & 0x10000) != 0);
        } catch (Throwable t) { hudState = null; }
    }

    private void syncVisibility() {
        relayoutIfInsetChanged();
        boolean hudVisible = hudLayer == null || (hudLayer.getVisibility() == View.VISIBLE && hudLayer.isAttachedToWindow());
        boolean show = gotState && hudVisible && !act.isFinishing();
        if (show != lastShown) {
            lastShown = show;
            root.setVisibility(show ? View.VISIBLE : View.GONE);
        }
        if (minimap != null) {
            int mw = minimapOn ? View.VISIBLE : View.GONE;
            if (minimap.getVisibility() != mw) minimap.setVisibility(mw);
        }
        if (speedo != null && withSpeedoInfo) {
            int want = show && inVehicle ? View.VISIBLE : View.GONE;
            if (speedo.getVisibility() != want) speedo.setVisibility(want);
        }
    }

    public void release() {
        ui.removeCallbacksAndMessages(null);
        try { ((ViewGroup) root.getParent()).removeView(root); } catch (Throwable ignored) { }
    }
}
