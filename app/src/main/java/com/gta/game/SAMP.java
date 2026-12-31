package com.gta.game;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Rect;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.PixelCopy;
import android.view.SurfaceView;
import java.io.ByteArrayOutputStream;
import android.view.View;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebChromeClient;
import android.webkit.ConsoleMessage;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.widget.Toast;
import android.view.ViewGroup;
import com.rockstargames.oswrapper.GameThread;
import org.json.JSONObject;
import androidx.constraintlayout.widget.ConstraintLayout;

// TODO: ajuster ce package selon celui fourni par le .aar sampmobilecef-...-release.aar
import com.akazuki.sampmobilecef.CefJavaManager;
import com.akazuki.sampmobilecef.CefClientManager;

//import com.google.firebase.crashlytics.FirebaseCrashlytics;
import com.joom.paranoid.Obfuscate;
import com.gta.game.ui.AttachEdit;
import com.gta.game.ui.LoadingScreen;
import com.gta.game.ui.NativeClothesPanel;
import com.gta.game.ui.CrestwoodTopBanner;
import com.gta.game.ui.NativeGaragePanel;
import com.gta.game.ui.NativeIdPanel;
import com.gta.game.ui.NativeJobTablet;
import com.gta.game.ui.dialog.DialogManager;

@Obfuscate
public class SAMP extends GTASA implements HeightProvider.HeightListener {

    private static final String TAG = "SAMP";
    private static SAMP instance;

    private DialogManager mDialog;
    private HeightProvider mHeightProvider;

    private AttachEdit mAttachEdit;
    private LoadingScreen mLoadingScreen;
    // [WebView fluide] deux couches, comme CAMPINA : le HUD reste charge en permanence (hudMain) et les
    // panneaux (banque, garage, admin...) s'ouvrent dans une 2e WebView (hudPanel) au-dessus.
    // hudWebView = la couche active (celle qui recoit loadUrl / evaluateJavascript / modes tactiles).
    private HudWebView hudWebView;
    private HudWebView hudMain;
    private HudWebView hudPanel;
    private String hudMainUrl;
    private static final String HUD_PAGE = "file:///android_asset/hud/index.html";
    // [panneaux] fond = image du jeu reduite + floutee, rafraichie pendant qu'un panneau plein ecran est ouvert
    // (le flou CSS d'une WebView ne voit pas le jeu : il est dessine sur une autre surface, derriere)
    private android.widget.ImageView backdropView;
    private final android.graphics.Bitmap[] backdropBmp = new android.graphics.Bitmap[2];
    private int backdropIdx;
    private boolean backdropRunning;
    private boolean backdropBusy;
    private final android.os.Handler backdropHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable backdropTick = this::captureBackdrop;
    private static final long BACKDROP_INTERVAL_MS = 180;   // ~5 images / s : le jeu "vit" derriere le panneau
    private EditText chatInput;
    private boolean configOpen;
    private boolean pharmacyOpen;
    private boolean bankOpen;
    // Ecran de connexion HTML (assets/login/index.html), pilote par les dialogues "@auth" (ids 9520-9522)
    private boolean authOpen;
    // Inventaire HTML (assets/inventory/index.html), pilote par les dialogues "@inv" (ids 9530-9532)
    private boolean invOpen;
    private volatile boolean invReady;
    private volatile String pendingInvJson;
    private Runnable invWatchdog;
    // Panneau d'administration HTML (assets/admin/index.html), pilote par les dialogues "@admin" (ids 9540-9542)
    private boolean adminOpen;
    private volatile boolean adminReady;
    private volatile String pendingAdminJson;
    private Runnable adminWatchdog;
    // Vestiaire de faction HTML (assets/locker/index.html), pilote par les dialogues "@locker" (ids 9560-9562)
    private boolean lockerOpen;
    private volatile boolean lockerReady;
    private volatile String pendingLockerJson;
    private Runnable lockerWatchdog;
    // Actions de police HTML (assets/police/index.html), pilote par les dialogues "@police" (ids 9570-9572)
    private boolean policeOpen;
    private volatile boolean policeReady;
    private volatile String pendingPoliceJson;
    private Runnable policeWatchdog;
    // Boutique 24/7 HTML (assets/shop/index.html), pilotee par les dialogues "@shop" (ids 9590-9592)
    private boolean shopOpen;
    private volatile boolean shopReady;
    private volatile String pendingShopJson;
    private Runnable shopWatchdog;
    // Contrat de travail / agence pour l'emploi HTML (assets/job/index.html), dialogues "@job" (ids 9600-9602)
    private boolean jobOpen;
    private volatile boolean jobReady;
    private volatile String pendingJobJson;
    private Runnable jobWatchdog;
    // Carte : icones fixes ("@blips", id 9605) et destination GPS ("@gps", id 9606) envoyees par le serveur,
    // gardees ici pour etre rejouees quand la page du HUD ou de la carte est rechargee.
    // Interfaces joueur HTML (assets/ui/index.html) : interaction, vehicule, papiers, permis, tenues ("@ui", 9630-9632)
    private boolean uiOpen;
    // Services HTML (assets/svc/index.html) : station-service, location ("@svc", 9810-9812)
    private boolean svcOpen;
    // Panneau admin mappings / portails / points (assets/mapadmin, "@maps", 9830-9832)
    private boolean mapsOpen;
    // Enceinte JBL (assets/jbl, "@jbl", 9850-9852) + barre rapide du HUD ("@hotbar", 9840)
    private boolean jblOpen;
    private volatile boolean jblReady;
    private volatile String pendingJblJson;
    private Runnable jblWatchdog;
    private volatile String lastHotbarJson = null;
    private volatile boolean mapsReady;
    private volatile String pendingMapsJson;
    private Runnable mapsWatchdog;
    private volatile boolean svcReady;
    private volatile String pendingSvcJson;
    private Runnable svcWatchdog;
    private volatile boolean uiReady;
    private volatile String pendingUiJson;
    private Runnable uiWatchdog;
    // Panneau du gouvernement HTML (assets/gov/index.html) : dossier citoyen, caisse, TVA ("@gov", 9660-9662)
    private boolean govOpen;
    private volatile boolean govReady;
    private volatile String pendingGovJson;
    private Runnable govWatchdog;
    // Panneau de faction HTML (assets/faction/index.html) : tableau de bord, membres, calendrier ("@fac", 9680-9682)
    private boolean facOpen;
    private volatile boolean facReady;
    private volatile String pendingFacJson;
    private Runnable facWatchdog;
    // Panneau des gangs HTML (assets/gang/index.html) : classement, territoires, membres ("@gang", 9720-9722)
    private boolean gangOpen;
    private volatile boolean gangReady;
    private volatile String pendingGangJson;
    private Runnable gangWatchdog;
    // Peche (assets/fish/index.html) : "@fish", 9740-9742
    private boolean fishOpen;
    // Garage des vehicules (assets/garage/index.html) : "@garage", 9750-9752 ; marqueurs 3D "@marks" 9760
    private boolean garageOpen;
    private volatile boolean garageReady;
    private volatile String pendingGarageJson;
    private Runnable garageWatchdog;
    private volatile boolean fishReady;
    private volatile String pendingFishJson;
    private Runnable fishWatchdog;
    // Immobilier : maisons des joueurs (assets/house/index.html) : "@house", 9730-9732
    private boolean houseOpen;
    private volatile boolean houseReady;
    private volatile String pendingHouseJson;
    private Runnable houseWatchdog;
    // Menu RP HTML (assets/rp/index.html) : accueil, animations, factures, annonces, urgences, personnage ("@rp", 9690-9692)
    private boolean rpOpen;
    private long rpClosedAtMs;   // anti-boucle : un "ouvrir" serveur juste apres une fermeture par le joueur est ignore
    // Dialogue de PNJ (assets/npc/index.html) : location de BMX a l'aeroport... ("@npc", 9710 ouvrir / 9712 fermer)
    private boolean npcOpen;
    private boolean npcReady;
    private String pendingNpcJson;
    private boolean spawnOpen;
    private boolean spawnReady;
    private int spawnTries;
    private volatile boolean rpReady;
    // Telephone (assets/phone/index.html + net.js) : evenements serveur "@phone" 9700, actions /phoneact
    private volatile boolean phoneReady;
    private com.gta.game.ui.NativePhonePanel nativePhone;   // [natif] telephone
    private volatile String pendingRpJson;
    private Runnable rpWatchdog;
    // Support / reports HTML (assets/report/index.html) : "@report" 9640-9642 (joueur), "@reports" 9643 (panneau admin)
    private boolean reportOpen;
    private volatile boolean reportReady;
    private volatile String pendingReportJson;
    private Runnable reportWatchdog;
    // Objectifs de mission (panneau du HUD) : "@obj" 9650, rejoue quand le HUD est recharge
    private volatile String lastObjJson = null;
    private volatile String lastBlipsJson = null;
    private volatile String lastGpsJson = null;      // {"x":..,"y":..,"auto":0|1} ou null
    /** [natif] HUD Android (minimap ; + compteur et infos en 32 bits), voir com.crestwood.ui.NativeHud */
    private com.crestwood.ui.NativeHud nativeHud;
    private final com.crestwood.ui.NativeNotify nativeNotify = new com.crestwood.ui.NativeNotify(this);
    private static final boolean NATIVE_SPEEDO_INFO = false;   // 32 bits : compteur + infos natifs ; 64 bits : ImGui (Speedometer.cpp / HudInfo.cpp)
    private volatile float lastPosX = 0f, lastPosY = 0f;
    private volatile boolean hasLastPos = false;
    private volatile boolean authReady;
    // Redemande de l'ecran de connexion au serveur (le 1er dialogue peut arriver avant que le HUD soit pret)
    private boolean authBootstrapDone;
    private int authOpenAttempts;
    private volatile String pendingAuthJson;
    private final Handler authHandler = new Handler(Looper.getMainLooper());
    private Runnable authWatchdog;
    private volatile String pendingBankJson;
    private volatile boolean bankReady;
    private final Handler bankHandler = new Handler(Looper.getMainLooper());
    private Runnable bankWatchdog;
    // Magasin de vetements natif (NativeClothesPanel), pilote par le moteur (CharacterCreator)
    private boolean clothesPageOpen;
    // [natif] studio de style sans WebView (com.gta.game.ui.NativeClothesPanel)
    private NativeClothesPanel nativeClothes;
    private volatile int clothesMoney;
    private volatile String clothesOwned = "";
    private volatile boolean clothesShop;   // ouvert depuis un magasin : prix affiches
    // [natif] signature CRESTWOOD en haut de l'ecran (au-dessus du HUD, sous les panneaux)
    private CrestwoodTopBanner cwTopBanner;
    // [natif] GARAGE PRO sans WebView (com.gta.game.ui.NativeGaragePanel)
    private NativeGaragePanel nativeGarage;
    private NativeIdPanel nativeId;
    private NativeJobTablet nativeTablet;
    private volatile boolean clothesCreation;
    private boolean cameraOpen;
    private volatile int hudHunger = 100;
    private volatile int hudThirst = 100;
    /** [v15] carburant du vehicule (envoye par le serveur, dialogue "@hudv" 9516) */
    private volatile int hudFuel = 100;
    private volatile boolean gameSettingsApplied = false;
    private volatile String lastHudvJson = null;
    private volatile int pharmacyBalance = 0;
    private volatile String lastHudJson = "";
    private volatile long lastHudDispatchMs;
    // [v19] etat du joueur : 15 envois par seconde maximum vers la WebView (le moteur appelle a chaque image)
    private static final long HUD_MIN_INTERVAL_MS = 66L;
    // [v19b] commandes autorisees depuis la roue du HUD (familles / sous-menus)
    private static final java.util.Set<String> WHEEL_COMMANDS = new java.util.HashSet<>(java.util.Arrays.asList(
            "/besoins", "/niveau", "/loto", "/ceinture", "/rendrelocation", "/emploi", "/aide", "/papiers", "/garage", "/course", "/mairie", "/vmenu", "/sim",
            "/mdt", "/ems", "/fbi", "/armee", "/gouvernement", "/gfaction", "/arsenal", "/vestiaire", "/adminpanel", "/talkie", "/qg", "/registre", "/gang"));
    private volatile String pendingHudJson = null;
    private volatile boolean hudFlushPosted = false;
    private final Runnable hudFlush = () -> {
        hudFlushPosted = false;
        final String j = pendingHudJson;
        pendingHudJson = null;
        if (j != null) dispatchHudState(j, SystemClock.uptimeMillis());
    };
    // true des que le jeu est vivant (dialogue serveur recu ou HUD alimente) : l'ecran de chargement a ete ferme
    private volatile boolean loadingClosedByGame;

    private CefJavaManager mJavaManager;
    private CefClientManager mClientManager;

    public static SAMP getInstance() {
        return instance;
    }


    private void showLoadingScreen() {
        runOnUiThread(() -> { if (mLoadingScreen != null) mLoadingScreen.show(); });
    }

    private void hideLoadingScreen() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (mLoadingScreen != null) mLoadingScreen.hide();
            }
        });
    }

    public void setPauseState(boolean pause) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (pause) {
                    mDialog.hideWithoutReset();
                    mAttachEdit.hideWithoutReset();
                } else {
                    if (mDialog.isShow)
                        mDialog.showWithOldContent();
                    if (mAttachEdit.isShow)
                        mAttachEdit.showWithoutReset();
                }

                if (mJavaManager != null && mJavaManager.isShow()) {
                    if (pause)
                        mJavaManager.hideBrowserView();
                    else
                        mJavaManager.showBrowserView();
                }
            }
        });
    }

    public void exitGame() {
        //FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(false);
        finishAndRemoveTask();
        System.exit(0);
    }

    /** Dernier etat d'interaction recu du serveur : rejoue quand la page du HUD est rechargee (retour de la banque, du telephone...). */
    private volatile String lastInteractJson = null;

    public void showDialog(int dialogId, int dialogTypeId, byte[] bArr, byte[] bArr2, byte[] bArr3, byte[] bArr4) {
        // Textes du serveur : UTF-8 s'ils sont valides, sinon Windows-1252 (accents francais Latin-1 des .pwn)
        final String caption = decodeSamp(bArr);
        final String content = decodeSamp(bArr2);
        final String leftBtnText = decodeSamp(bArr3);
        final String rightBtnText = decodeSamp(bArr4);
        // Proposition d'un autre joueur (fenetre Accepter / Refuser) : carte vert / rouge en bas de l'ecran
        if (dialogTypeId == 0 && isOffer(caption, leftBtnText, rightBtnText)) {
            final int offerId = dialogId;
            showOffer(plain(caption), plain(content), 60,
                    () -> mDialog.sendDialogResponse(1, offerId, -1, new byte[0]),
                    () -> mDialog.sendDialogResponse(0, offerId, -1, new byte[0]));
            return;
        }
        // Interaction tactile : le serveur signale qu'un point d'interaction est proche (id 9510, titre
        // "@interact", contenu JSON {"show":1,"id":"bank","label":"Banque"} ou {"show":0}).
        // Rien n'est affiche en dialogue : l'icone de main du HUD apparait ou disparait.
        // [v15] infos HUD du serveur (id 9516, titre "@hudv", JSON {"fuel":72,"gz":1,"gzn":"Mairie","belt":0,"veh":1})
        if (dialogId == 9516) {
            final String hv = content == null ? "{}" : content.replace("\u0000", "").trim();
            try {
                JSONObject o = new JSONObject(hv.isEmpty() ? "{}" : hv);
                if (nativeHud != null) nativeHud.setInfo(o);
                if (o.has("fuel")) hudFuel = Math.max(0, Math.min(100, o.optInt("fuel", 100)));
                setSpeedoData(o.has("fuel") ? hudFuel : -1, o.has("belt") ? (o.optInt("belt", 0) != 0 ? 1 : 0) : -1,
                        o.has("lock") ? (o.optInt("lock", 0) != 0 ? 1 : 0) : -1);
                // [natif] panneau d'infos ImGui : ID du compte, CrestCoins, recherche, lieu
                if (o.has("location") || o.has("zone")) {
                    hudForcedLocation = o.optString(o.has("location") ? "location" : "zone", "").replace('_', ' ');
                    hudLastLocSent = null;
                }
                int hAcc = o.has("account") ? o.optInt("account", -1) : o.optInt("accountId", -1);
                int hCoin = o.has("coin") ? o.optInt("coin", -1) : o.optInt("diamonds", -1);
                int hWanted = o.has("wanted") ? o.optInt("wanted", 0) : -1;
                if (hAcc > 0 || hCoin >= 0 || hWanted >= 0) setHudInfoData(hAcc, hCoin, hWanted, null);
                // [v19] faim / soif envoyees par le serveur (module VIE RP) : sinon updateHudState les remet a 100
                if (o.has("hunger")) hudHunger = Math.max(0, Math.min(100, o.optInt("hunger", 100)));
                if (o.has("thirst")) hudThirst = Math.max(0, Math.min(100, o.optInt("thirst", 100)));
            } catch (Exception ignored) { }
            if (looksJson(hv)) {
                lastHudvJson = hv;
                hudJs("window.HudApp && HudApp.updateHudInfo && HudApp.updateHudInfo(" + hv + ")");
            }
            return;
        }
        // [v15] joueurs a cacher (admins invisibles) : id 9517, titre "@hide", contenu "3,7" (vide = personne)
        // [v23y] controle de version : le serveur envoie 9523 ; cette appli (V23) repond, sinon elle serait expulsee
        if (dialogId == 9523) {
            runOnUiThread(() -> { try { sendChatInput("/cwver 23"); } catch (Throwable t) { Log.w(TAG, "cwver", t); } });
            return;
        }
        // etiquettes de pseudo ("@tags") : donnee interne, ne jamais l'afficher au joueur
        if (dialogId == 9518) return;
        if (dialogId == 9517) {
            final String ids = content == null ? "" : content.replace("\u0000", "").replaceAll("[^0-9,]", "");
            try { setHiddenPlayers(ids); } catch (Throwable t) { Log.w(TAG, "setHiddenPlayers indisponible", t); }
            return;
        }
        if (dialogId == 9510) {
            final String capInteract = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capInteract.startsWith("@interact")) {
                final String interactJson = content == null ? "{}" : content.replace("\u0000", "").trim();
                lastInteractJson = interactJson;
                hudJs("window.HudBridge && HudBridge.setInteract && HudBridge.setInteract(" + JSONObject.quote(interactJson) + ")");
                return;
            }
        }
        // Armurerie native : 9940 (ouvrir), 9941 (mise a jour), 9942 (fermer)
        if (dialogId >= 9940 && dialogId <= 9942) {
            handleGunShopDialog(dialogId, content);
            return;
        }
        // Boutique : ids 9590 (ouvrir), 9591 (mise a jour), 9592 (fermer), titre "@shop", contenu JSON.
        if (dialogId >= 9590 && dialogId <= 9592) {
            final String capShop = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean shopJson = looksJson(content);
            if (capShop.startsWith("@shop") || shopJson) {
                handleShopDialog(dialogId, content);
                return;
            }
        }
        // Emplois : ids 9600 (ouvrir), 9601 (mise a jour), 9602 (fermer), titre "@job", contenu JSON.
        if (dialogId >= 9600 && dialogId <= 9602) {
            final String capJob = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean jobJson = looksJson(content);
            if (capJob.startsWith("@job") || jobJson) {
                handleJobDialog(dialogId, content);
                return;
            }
        }
        // Lieu d'apparition : id 9777, titre "@spawn" (page assets/spawn/index.html, image a 4 vignettes).
        // Le gamemode envoie "@cwpage" avec l'id 9861 (CWS_DIALOG), partage avec "@taser".
        if (dialogId == 9873 || (dialogId == 9861 && caption.contains("@cwpage"))) {
            openCwPage(content);
            return;
        }
        if (dialogId == 9777) {
            cwSpawnJson = content;
            handleSpawnDialog();
            return;
        }
        // PNJ : ids 9710 (ouvrir) / 9712 (fermer), titre "@npc", contenu JSON (nom, texte, choix).
        if (dialogId == 9710 || dialogId == 9712) {
            handleNpcDialog(dialogId, content);
            return;
        }
        // Telephone : id 9700, titre "@phone", contenu JSON {"ev":...} (appels, SMS, CrestPay, urgences)
        // Morphologie : id 9705, titre "@morphui", contenu JSON {"h","b","v"}
        if (dialogId == 9705) {
            final String morphJson = content.replace("\u0000", "").trim();
            runOnUiThread(() -> openMorphPanel(morphJson));
            return;
        }
        if (dialogId == 9700) {
            handlePhoneDialog(content);
            return;
        }
        // Menu RP : ids 9690 (ouvrir), 9691 (mise a jour), 9692 (fermer), titre "@rp", contenu JSON.
        if (dialogId >= 9690 && dialogId <= 9692) {
            final String capRp = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capRp.startsWith("@rp") || looksJson(content)) {
                handleRpDialog(dialogId, content);
                return;
            }
        }
        // Immobilier : maisons des joueurs : ids 9730 (ouvrir), 9731 (mise a jour), 9732 (fermer), titre "@house", contenu JSON.
        if (dialogId >= 9730 && dialogId <= 9732) {
            final String capHouse = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capHouse.startsWith("@house") || looksJson(content)) {
                handleHouseDialog(dialogId, content);
                return;
            }
        }
        // Garage : ids 9750 (ouvrir), 9751 (mise a jour), 9752 (fermer), titre "@garage", contenu JSON.
        if (dialogId >= 9750 && dialogId <= 9752) {
            final String capGar = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capGar.startsWith("@garage") || looksJson(content)) {
                handleGarageDialog(dialogId, content);
                return;
            }
        }
        // Marqueurs 3D flottants : id 9760, titre "@marks", liste JSON [{"t":1,"x":..,"y":..,"z":..,"n":"..."}]
        if (dialogId == 9760 || dialogId == 9761) {
            handleWorldMarkers(content, dialogId == 9761);   // 9761 = suite de la liste (envoi en plusieurs morceaux)
            return;
        }
        // Peche : ids 9740 (ouvrir), 9741 (mise a jour), 9742 (fermer), titre "@fish", contenu JSON.
        if (dialogId >= 9740 && dialogId <= 9742) {
            final String capFish = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capFish.startsWith("@fish") || looksJson(content)) {
                handleFishDialog(dialogId, content);
                return;
            }
        }
        // Panneau des gangs : ids 9720 (ouvrir), 9721 (mise a jour), 9722 (fermer), titre "@gang", contenu JSON.
        if (dialogId >= 9720 && dialogId <= 9722) {
            final String capGang = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capGang.startsWith("@gang") || looksJson(content)) {
                handleGangDialog(dialogId, content);
                return;
            }
        }
        // Panneau de faction : ids 9680 (ouvrir), 9681 (mise a jour), 9682 (fermer), titre "@fac", contenu JSON.
        if (dialogId >= 9680 && dialogId <= 9682) {
            final String capFac = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capFac.startsWith("@fac") || looksJson(content)) {
                handleFacDialog(dialogId, content);
                return;
            }
        }
        // Panneau du gouvernement : ids 9660 (ouvrir), 9661 (mise a jour), 9662 (fermer), titre "@gov", contenu JSON.
        if (dialogId >= 9660 && dialogId <= 9662) {
            final String capGov = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capGov.startsWith("@gov") || looksJson(content)) {
                handleGovDialog(dialogId, content);
                return;
            }
        }
        // Services : ids 9810 (ouvrir), 9811 (mise a jour), 9812 (fermer), titre "@svc", contenu JSON.
        if (dialogId >= 9810 && dialogId <= 9812) {
            handleSvcDialog(dialogId, content);
            return;
        }
        // Barre d'objets rapides du HUD : id 9840, titre "@hotbar", contenu JSON (jamais affiche comme dialogue).
        // [v23] canal generique du HUD : id 9860, titre "@hud", JSON {"m":"mdt"|"craft"|...} -> pages integrees
        // au HUD (cw23.js). Aucune WebView en plus : affichage instantane.
        if (dialogId == 9860) {
            hudJs("window.CwBus && CwBus(" + JSONObject.quote(extractJson(content)) + ")");
            return;
        }
        // Son du taser : id 9861, titre "@taser" (jamais affiche comme dialogue).
        if (dialogId == 9861 && caption.contains("@taser")) {
            runOnUiThread(() -> {
                android.media.MediaPlayer mp = android.media.MediaPlayer.create(this, getResources().getIdentifier("taser", "raw", getPackageName()));
                if (mp == null) return;
                mp.setOnCompletionListener(android.media.MediaPlayer::release);
                mp.start();
            });
            return;
        }
        if (dialogId == 9840) {
            final String hot = extractJson(content);
            lastHotbarJson = hot;
            setHotbarData(hot);   // [natif] hotbar ImGui
            return;
        }
        // Enceinte JBL : ids 9850 (ouvrir), 9851 (mise a jour), 9852 (fermer), titre "@jbl".
        if (dialogId >= 9850 && dialogId <= 9852) {
            handleJblDialog(dialogId, content);
            return;
        }
        // Panneau admin mappings / portails / points : ids 9830 (ouvrir), 9831 (mise a jour), 9832 (fermer), titre "@maps".
        if (dialogId >= 9830 && dialogId <= 9832) {
            handleMapsDialog(dialogId, content);
            return;
        }
        // Interfaces joueur : ids 9630 (ouvrir), 9631 (mise a jour), 9632 (fermer), titre "@ui", contenu JSON.
        if (dialogId >= 9630 && dialogId <= 9632) {
            final String capUi = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean uiJson = looksJson(content);
            if (capUi.startsWith("@ui") || uiJson) {
                handleUiDialog(dialogId, content);
                return;
            }
        }
        // Support : 9640 (ouvrir), 9641 (mise a jour), 9642 (fermer) "@report" ; 9643 "@reports" (panneau admin) ;
        // 9644 "@note" (notification du HUD) ; 9650 "@obj" (objectifs de mission). Contenu JSON, rien n'est affiche en dialogue.
        if ((dialogId >= 9640 && dialogId <= 9644) || dialogId == 9650) {
            final String capRep = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean repJson = looksJson(content);
            if (capRep.startsWith("@report") || capRep.startsWith("@note") || capRep.startsWith("@obj") || repJson) {
                handleSupportDialog(dialogId, content);
                return;
            }
        }
        // Carte : icones fixes (9605 "@blips", liste JSON) et GPS (9606 "@gps", {"x","y"} ou {"clear":1}).
        if (dialogId == 9605 || dialogId == 9606) {
            final String capMap = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capMap.startsWith("@blips") || capMap.startsWith("@gps")) {
                handleMapDialog(dialogId, content == null ? "" : content.replace("\u0000", "").trim());
                return;
            }
        }
        // Connexion / inscription : dialogues speciaux ids 9520 (ouvrir), 9521 (reponse du serveur), 9522 (fermer),
        // titre "@auth", contenu JSON. Rien n'est affiche en dialogue : on pilote assets/login/index.html.
        // Portrait du personnage (slot) : le serveur place la camera de face puis envoie ce dialogue
        if (dialogId == 9530 && caption.startsWith("@portrait")) {
            capturePortrait(content.replace("\u0000", "").trim());
            return;
        }
        if (dialogId >= 9520 && dialogId <= 9522) {
            final String capAuth = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean authJson = looksJson(content);
            if (capAuth.startsWith("@auth") || authJson) {
                Log.i(TAG, "[auth] dialogue " + dialogId + " intercepte");
                handleAuthDialog(dialogId, content);
                return;
            }
            Log.w(TAG, "[auth] dialogue " + dialogId + " NON intercepte, titre='" + caption + "'");
        }
        // Administration : ids 9540 (ouvrir), 9541 (mise a jour), 9542 (fermer), titre "@admin", contenu JSON.
        if (dialogId >= 9540 && dialogId <= 9542) {
            final String capAdm = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean admJson = looksJson(content);
            if (capAdm.startsWith("@admin") || admJson) {
                handleAdminDialog(dialogId, content);
                return;
            }
        }
        // Actions de police : ids 9570 (ouvrir), 9571 (mise a jour), 9572 (fermer), titre "@police", contenu JSON.
        if (dialogId >= 9570 && dialogId <= 9572) {
            final String capPolice = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean policeJson = looksJson(content);
            if (capPolice.startsWith("@police") || policeJson) {
                handlePoliceDialog(dialogId, content);
                return;
            }
        }
        // Vestiaire de faction : ids 9560 (ouvrir), 9561 (mise a jour), 9562 (fermer), titre "@locker", contenu JSON.
        if (dialogId >= 9560 && dialogId <= 9562) {
            final String capLocker = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean lockerJson = looksJson(content);
            if (capLocker.startsWith("@locker") || lockerJson) {
                handleLockerDialog(dialogId, content);
                return;
            }
        }
        // [natif] Tablette job : ids 9890 (ouvrir), 9891 (mise a jour), 9892 (fermer), titre "@tablet", JSON
        if (dialogId >= 9890 && dialogId <= 9892) {
            final String capTab = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capTab.startsWith("@tablet") || looksJson(content)) {
                handleTabletDialog(dialogId, content == null ? "{}" : content.replace("\u0000", "").trim());
                return;
            }
        }
        // [natif] Etat civil : id 9880, titre "@idform", JSON -> formulaire + signature au doigt (NativeIdPanel)
        if (dialogId == 9880) {
            final String capIdf = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capIdf.startsWith("@idform") || looksJson(content)) {
                handleIdForm(content == null ? "{}" : content.replace("\u0000", "").trim());
                return;
            }
        }
        // [natif] menu 3D d'interaction joueur : id 9636, titre "@inter3d", texte "id|nom|police|gouv"
        if (dialogId == 9636) {
            final String capInter = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            if (capInter.startsWith("@inter3d")) {
                String rawInter = content == null ? "" : content.replace("\u0000", "").trim();
                try {
                    onInteract3D(rawInter);
                } catch (UnsatisfiedLinkError e) {
                    Log.e(TAG, "[inter3d] natif indisponible : " + e.getMessage());
                }
                return;
            }
        }
        // Vetements : ids 9550 (appliquer l'apparence sauvegardee), 9551 (ouvrir l'editeur), 9552 (fermer),
        // titre "@clothes", contenu JSON. Rien n'est affiche en dialogue : le panneau natif prend le relais.
        if (dialogId >= 9550 && dialogId <= 9554) {
            final String capCloth = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean clothJson = looksJson(content);
            if (capCloth.startsWith("@clothes") || clothJson) {
                String rawCloth = content == null ? "{}" : content.replace("\u0000", "").trim();
                int cs = rawCloth.indexOf('{');
                int ce = rawCloth.lastIndexOf('}');
                final String clothPayload = (cs >= 0 && ce > cs) ? rawCloth.substring(cs, ce + 1) : "{}";
                final int clothId = dialogId;
                if (clothId == 9551) {
                    clothesCreation = clothPayload.replace(" ", "").contains("\"first\":1");
                    clothesShop = clothPayload.replace(" ", "").contains("\"shop\":1");
                    try {
                        org.json.JSONObject shopData = new org.json.JSONObject(clothPayload);
                        clothesMoney = shopData.optInt("money", 0);
                        clothesOwned = shopData.optString("own", "");
                    } catch (org.json.JSONException ignored) {}
                }
                try {
                    onClothesDialog(clothId, clothPayload);
                } catch (UnsatisfiedLinkError e) {
                    Log.e(TAG, "[clothes] natif indisponible : " + e.getMessage());
                }
                return;
            }
        }
        // Inventaire : ids 9530 (ouvrir), 9531 (mise a jour), 9532 (fermer), titre "@inv", contenu JSON.
        if (dialogId >= 9530 && dialogId <= 9532) {
            final String capInv = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean invJson = looksJson(content);
            if (capInv.startsWith("@inv") || invJson) {
                handleInvDialog(dialogId, content);
                return;
            }
        }
        // Banque : le serveur envoie l'etat en JSON dans un dialogue special (ids 9500-9502,
        // titre "@bank"). On ne l'affiche pas : il va a la page assets/bank/index.html.
        if (dialogId >= 9500 && dialogId <= 9502) {
            // titre nettoye (codes couleur, caracteres nuls, espaces) + secours : contenu JSON
            final String capClean = caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim();
            final boolean looksJson = looksJson(content);
            if (capClean.startsWith("@bank") || looksJson) {
                Log.i(TAG, "[bank] dialogue " + dialogId + " intercepte, titre='" + capClean + "', "
                        + (content == null ? 0 : content.length()) + " car.");
                handleBankDialog(dialogId, content);
                return;
            }
            Log.w(TAG, "[bank] dialogue " + dialogId + " NON intercepte, titre='" + caption + "'");
        }
        // Canal de donnees "@xxx" + JSON non gere par cette appli (ex. "@store") : jamais affiche au joueur.
        if (caption.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").trim().startsWith("@") && looksJson(content)) {
            android.util.Log.w("SAMP", "dialogue de donnees ignore : " + dialogId + " " + caption);
            return;
        }
        // Le dialogue de connexion du serveur (login/inscription) s'affiche DERRIERE l'ecran de chargement :
        // sans cette ligne le joueur ne pouvait jamais le voir, donc jamais arriver au spawn.
        loadingClosedByGame = true;
        hideLoadingScreen();
        runOnUiThread(() -> { this.mDialog.show(dialogId, dialogTypeId, caption, content, leftBtnText, rightBtnText); });
    }
    /** Contenu JSON d'un dialogue special ? (un texte qui commence par un code couleur SA-MP {RRGGBB} n'en est pas un) */
    private static boolean looksJson(String c) {
        if (c == null) return false;
        String t = c.replace("\u0000", "").trim();
        return t.startsWith("{") && !t.matches("(?s)^\\{[0-9A-Fa-f]{6}\\}.*");
    }

    private static String decodeSamp(byte[] b) {
        if (b == null) return "";
        try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (Exception e) {
            try {
                return new String(b, "windows-1252");
            } catch (Exception e2) {
                return new String(b);
            }
        }
    }

    private void showEditObject() {
        runOnUiThread(() -> mAttachEdit.show());
    }

    private void hideEditObject() {
        runOnUiThread(() -> mAttachEdit.hide());
    }


    @Override
    public void onCreate(Bundle savedInstanceState) {
        Log.i(TAG, "**** onCreate");
        super.onCreate(savedInstanceState);
        // [Crestwood] resolution appliquee AVANT la creation de la surface : le HUD natif prend ses dimensions au lancement.
        cwStartScale = getSharedPreferences("display_settings", MODE_PRIVATE).getInt("cw_res_scale", 100);
        if (cwStartScale < 100) applyResolutionScale(String.valueOf(cwStartScale));
        requestMaxRefreshRate();   // [v28] ecran 90/120 Hz : sans ca Android garde le jeu a 60 Hz
        startThermalGuard();       // [v30] le telephone chauffe -> 60 FPS + distance reduite
        // Vocal de proximite : on demande le micro des le lancement du jeu (sinon SampVoice ne peut pas enregistrer)
        requestMicPermission();

        mDialog     = new DialogManager(this);
        mAttachEdit = new AttachEdit(this);
        mLoadingScreen = new LoadingScreen(this);
        instance = this;
        initializeChatInput();
        initializeHudWebView();

        ViewGroup rootFrame = (ViewGroup) getWindow().getDecorView().findViewById(android.R.id.content);
        // CEF : les fonctions JNI (initJava...) n'existent qu'en armeabi-v7a (libSAMPMobileCef.a est 32-bit).
        // En arm64 le constructeur de CefClientManager lance un UnsatisfiedLinkError -> crash. On l'isole.
        try {
            mJavaManager = new CefJavaManager((FrameLayout) rootFrame, getInstance());
            mClientManager = new CefClientManager(getInstance());
            mJavaManager.setClientManager(mClientManager);
            mClientManager.setJavaManager(mJavaManager);
        } catch (Throwable t) {
            Log.w(TAG, "CEF indisponible sur cette ABI, ignoré : " + t);
            mJavaManager = null;
            mClientManager = null;
        }

        try {
            setNativeStoragePath(GetGameBaseDirectory());
            initializeSAMP();
        } catch (UnsatisfiedLinkError e5) {
            Log.e(TAG, e5.getMessage());
        }
    }

    private native void setNativeStoragePath(String path);
    private native void initializeSAMP();
    private native void openChatInput();
    // [Crestwood] ferme le clavier natif (le HUD referme le chat)
    private native void closeChatInput();

    // [Crestwood] clavier ouvert : les boutons Android du HUD ne recoivent plus les touches
    private volatile boolean cwKbOpen = false;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (cwKbOpen && !androidInputActive) {   // le champ Android doit recevoir les touches
            if (getView() != null) return getView().onTouchEvent(ev);
        }
        return super.dispatchTouchEvent(ev);
    }


    /** [Crestwood] appele par le natif quand le clavier de jeu s'ouvre / se ferme : le HUD HTML suit. */
    private void nativeKeyboardState(final boolean open) {
        cwKbOpen = open;
        final com.crestwood.ui.NativeHud nh = nativeHud;
        if (nh != null) nh.setChatTyping(open);   // [natif] le fil du chat se colle au-dessus du champ de saisie
        final String js = "window.CwHudChat&&CwHudChat.nativeState&&CwHudChat.nativeState(" + open + ")";
        runOnUiThread(() -> {
            try { if (hudPanel != null) hudPanel.evaluateJavascript(js, null); } catch (Throwable ignored) { }
            try { if (hudMain != null) hudMain.evaluateJavascript(js, null); } catch (Throwable ignored) { }
            try { if (hudWebView != null && hudWebView != hudPanel && hudWebView != hudMain) hudWebView.evaluateJavascript(js, null); } catch (Throwable ignored) { }
        });
    }
    private native void sendChatInput(String input);
    /** Clavier Android -> widget natif qui l'a demande (chat, champs ImGui, creation du personnage). */
    private native void sendKeyboardInput(String input);
    private native void cancelKeyboardInput();
    private native void updateKeyboardInput(String input);
    /** [Crestwood] touches du HUD -> touches SA-MP (1 gauche 2 droite 3 accel 4 frein 5 frein a main 6 klaxon 7 sprint 8 saut 9 accroupi 10 monter/descendre, 0 = tout relacher) */
    private native void setVehicleControl(int control, boolean pressed);
    /** [Crestwood] joystick du HUD : x / y de -128 a 128, active = doigt pose sur le joystick */
    private native void setHudStick(int x, int y, boolean active);

    // [Crestwood] animations gerees par l'APK (assets/animifps -> files/animifps ; voir cpp/.../game/CwAnim.h)
    private native void setHudAnimDir(String dir);
    private native void playHudAnim(String key);
    private native void stopHudAnim();
    private volatile boolean hudAnimReady;
    private volatile boolean hudAnimUnavailable;

    /** Copie les .ifp de l'APK dans files/animifps (une seule fois) et donne le dossier au moteur. */
    private synchronized void ensureHudAnimFiles() {
        if (hudAnimReady) return;
        try {
            java.io.File dir = new java.io.File(getFilesDir(), "animifps");
            if (!dir.exists()) dir.mkdirs();
            String[] names = getAssets().list("animifps");
            if (names != null) {
                for (String n : names) {
                    if (!n.toLowerCase(java.util.Locale.ROOT).endsWith(".ifp")) continue;
                    java.io.File out = new java.io.File(dir, n);
                    if (out.exists() && out.length() > 0) continue;
                    try (java.io.InputStream in = getAssets().open("animifps/" + n);
                         java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                        byte[] buf = new byte[65536];
                        int r;
                        while ((r = in.read(buf)) > 0) fos.write(buf, 0, r);
                    }
                }
            }
            setHudAnimDir(dir.getAbsolutePath());
            hudAnimReady = true;
        } catch (UnsatisfiedLinkError e) {
            hudAnimUnavailable = true;
            Log.e(TAG, "setHudAnimDir indisponible : " + e.getMessage());
        } catch (Throwable t) {
            Log.e(TAG, "ensureHudAnimFiles", t);
        }
    }

    /** [Crestwood] marqueurs 3D flottants : "type,x,y,z,libelle;..." (game/WorldMarkers.cpp) */
    private native void setWorldMarkers(String data);
    private native void setGpsWorld(String data);   // [v20] GPS 3D dans le monde
    private volatile boolean hudStickUnavailable;
    // [Crestwood] vocal SampVoice : true tant que le bouton micro du HUD est maintenu
    private native void setVoiceTalk(boolean talk);
    private native int cwHudState();   // vehicule proche + arme en main (HUD)
    // [v15] parametres en jeu -> moteur (game/CwSettings.cpp) et joueurs caches (admins invisibles)
    private native void applyGameSetting(int key, int value);
    /** [v30] etat thermique Android (0..6) -> moteur (game/CwSettings.cpp) */
    private native void setThermalStatus(int status);
    private com.gta.game.ThermalGuard thermalGuard;
    private native void setHiddenPlayers(String data);
    private native void setVehiclePreviews(String slots);   // photos 3D du garage
    private native void openClothesTest();
    /** Dialogues "@clothes" du serveur (ids 9550 appliquer, 9551 ouvrir l'editeur, 9552 fermer, 9553/9554 apparence d'un autre joueur : appliquer/retirer). */
    private native void onClothesDialog(int dialogId, String json);
    /** Reponse du serveur au tap sur un joueur : ouvre le menu d'interaction natif dans le monde 3D. */
    private native void onInteract3D(String data);
    private native void setHotbarData(String json);
    private native void setSpeedoData(int fuel, int belt, int lock);
    private native void setHudInfoData(int account, int coins, int wanted, String location);   // [natif] panneau d'infos ImGui (HudInfo.cpp)

    // [natif] lieu du panneau d'infos : le serveur ("location") prime ; sinon la ville d'apres la position
    private volatile String hudForcedLocation = null;
    private String hudLastLocSent = null;
    private void pushHudLocation(float x, float y) {
        String loc = hudForcedLocation;
        if (loc == null || loc.isEmpty()) loc = com.crestwood.ui.InfoPanelView.cityAt(x, y);
        if (loc != null && !loc.equals(hudLastLocSent)) {
            hudLastLocSent = loc;
            try { setHudInfoData(-1, -1, -1, loc); } catch (Throwable ignored) { }
        }
    }
    /** Commandes du panneau HTML des vetements : 0 option (key, value), 1 genre, 2 enregistrer, 3 annuler, 4 page indisponible. */
    private native void clothesCommand(int type, String key, int value);

    @Override
    public void onStart() {
        Log.i(TAG, "**** onStart");
        super.onStart();
    }

    @Override
    public void onRestart() {
        Log.i(TAG, "**** onRestart");
        super.onRestart();
    }

    @Override
    public void onResume() {
        Log.i(TAG, "**** onResume");
        super.onResume();
        cwWebAudio(false);
        if (hudPanel != null) hudPanel.onResume();
        if (hudMain != null) hudMain.onResume();
        if (hudPanel != null && hudWebView == hudPanel && hudPanel.isFullscreenPage()) startBackdrop();
        if (hudWebView != null) {
            hudWebView.setVisibility(View.VISIBLE);
            hudWebView.evaluateJavascript("window.HudBridge && HudBridge.setVisible(true)", null);
        }
    }


    // [v23] coupe / relance la musique des pages web (connexion, chargement) quand on quitte / revient dans le jeu
    private void cwWebAudio(boolean pause) {
        final String js = pause ? "window.__cwAudioPause&&window.__cwAudioPause()" : "window.__cwAudioResume&&window.__cwAudioResume()";
        try { if (hudPanel != null) hudPanel.evaluateJavascript(js, null); } catch (Throwable ignored) { }
        try { if (hudMain != null) hudMain.evaluateJavascript(js, null); } catch (Throwable ignored) { }
        try { if (hudWebView != null && hudWebView != hudPanel && hudWebView != hudMain) hudWebView.evaluateJavascript(js, null); } catch (Throwable ignored) { }
    }

    @Override
    public void onPause() {
        mayaStop();
        Log.i(TAG, "**** onPause");
        cwWebAudio(true);
        if (hudWebView != null) {
            hudWebView.evaluateJavascript("window.HudBridge && HudBridge.setVisible(false)", null);
            if (hudPanel != null) hudPanel.onPause();
            if (hudMain != null) hudMain.onPause();
            stopBackdrop();
        }
        super.onPause();
    }

    @Override
    public void onStop() {
        Log.i(TAG, "**** onStop");
        super.onStop();
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "**** onDestroy");
        if (mayaTts != null) { mayaTts.shutdown(); mayaTts = null; }
        try { if (thermalGuard != null) { thermalGuard.stop(); thermalGuard = null; } } catch (Throwable ignored) { }   // [v30]
        try { if (mHeightProvider != null) mHeightProvider.dismiss(); } catch (Throwable ignored) { }   // [v22d]
        if (hudWebView != null) {
            stopBackdrop();
            for (HudWebView v : new HudWebView[] { hudPanel, hudMain }) {
                if (v == null) continue;
                v.setMirror(null);
                v.loadUrl("about:blank");
                v.removeJavascriptInterface("AndroidHUD");
                v.destroy();
            }
            hudWebView = null; hudMain = null; hudPanel = null;
        }
        try { if (nativeHud != null) { nativeHud.release(); nativeHud = null; } } catch (Throwable ignored) { }
        super.onDestroy();
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void initializeChatInput() {
        chatInput = new EditText(this);
        chatInput.setSingleLine(true);
        chatInput.setHint("\u00c9crire un message\u2026");
        chatInput.setTextColor(Color.WHITE);
        chatInput.setHintTextColor(Color.LTGRAY);
        GradientDrawable chatBg = new GradientDrawable();
        chatBg.setColor(0xF014161B);
        chatBg.setCornerRadius(dp(14));
        chatBg.setStroke(dp(1), 0x33FFFFFF);
        chatInput.setBackground(chatBg);
        chatInput.addTextChangedListener(new TextWatcher() {   // texte en cours de frappe -> widget natif (creation du personnage)
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable e) {
                if (!androidInputActive) return;
                try { updateKeyboardInput(e.toString()); } catch (Throwable ignored) { }
            }
        });
        chatInput.setTextSize(16);
        chatInput.setPadding(dp(14), 0, dp(14), 0);
        chatInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        chatInput.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        chatInput.setVisibility(View.GONE);
        chatInput.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_SEND || enter) {
                submitChatInput();
                return true;
            }
            return false;
        });
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM);
        params.leftMargin = dp(18);
        params.rightMargin = dp(18);
        params.bottomMargin = dp(12);
        addContentView(chatInput, params);
    }

    // ---- Clavier Android pour les widgets natifs (appele par le code natif : CJavaWrapper::ShowAndroidInput) ----
    private boolean androidInputActive = false;   // le champ sert au clavier natif (et non au chat Java de secours)
    private boolean androidInputKbSeen = false;   // le clavier systeme s'est affiche : sa fermeture = annulation

    public void showAndroidInput() {
        runOnUiThread(() -> {
            if (chatInput == null) return;
            androidInputActive = true;
            androidInputKbSeen = false;
            chatInput.setText("");
            liftChatInput(0);
            chatInput.setVisibility(View.VISIBLE);
            chatInput.requestFocus();
            chatInput.postDelayed(() -> {
                if (!androidInputActive) return;
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(chatInput, InputMethodManager.SHOW_IMPLICIT);
            }, 60);
        });
    }

    public void hideAndroidInput() {
        runOnUiThread(this::closeAndroidInput);
    }

    private void closeAndroidInput() {
        androidInputActive = false;
        androidInputKbSeen = false;
        if (chatInput == null) return;
        chatInput.setText("");
        chatInput.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
    }

    /** Remonte le champ au-dessus du clavier (la fenetre est en adjustNothing : on suit la hauteur mesuree). */
    private void liftChatInput(int keyboardHeightPx) {
        if (chatInput == null) return;
        android.view.ViewGroup.LayoutParams lp = chatInput.getLayoutParams();
        if (lp instanceof FrameLayout.LayoutParams) {
            ((FrameLayout.LayoutParams) lp).bottomMargin = keyboardHeightPx + dp(8);
            chatInput.setLayoutParams(lp);
        }
    }

    private void showChatInput() {
        runOnUiThread(() -> {
            if (chatInput == null) return;
            chatInput.setVisibility(View.VISIBLE);
            chatInput.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(chatInput, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void submitChatInput() {
        if (chatInput == null) return;
        String value = chatInput.getText().toString().trim();
        if (androidInputActive) {   // saisie demandee par un widget natif : on lui renvoie le texte (le natif ajoute lui-meme le marqueur des commandes)
            closeAndroidInput();
            try { sendKeyboardInput(value); } catch (Throwable t) { Log.w(TAG, "sendKeyboardInput", t); }
            return;
        }
        chatInput.setText("");
        chatInput.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(chatInput.getWindowToken(), 0);
        // [v30] commande TAPEE au clavier : marqueur (octet 1) lu par le serveur (les boutons du HUD n'en ont pas)
        if (value.startsWith("/")) value = value + "\u0001";
        if (!value.isEmpty()) sendChatInput(value);
    }

    // parent des couches WebView (ConstraintLayout de game.xml) et position du HUD dedans
    private android.view.ViewGroup hudParent;
    private int hudIndex = -1;

    private void initializeHudWebView() {
        HudWebView fromLayout = findViewById(R.id.hudWebView);
        if (fromLayout != null) {
            hudParent = (android.view.ViewGroup) fromLayout.getParent();
            hudIndex = hudParent.indexOfChild(fromLayout);
        }
        if (fromLayout == null && hudParent == null) return;
        hudMain = buildWebLayer(fromLayout, hudIndex);
        if (!PANEL_DESTROY_ON_CLOSE) {   // [v38] sinon la couche panneau est creee a la demande (ensurePanelLayer)
            hudPanel = buildWebLayer(null, hudParent.indexOfChild(hudMain) + 1);
            hudPanel.setMirror(hudMain);
            hudPanel.setVisibility(View.GONE);
            hudPanel.loadUrl("about:blank");   // prechauffe le moteur de rendu du panneau
        }
        hudWebView = hudMain;
        attachNativeHud();
        try {
            cwTopBanner = new CrestwoodTopBanner(this);
            hudParent.addView(cwTopBanner, hudPanel != null ? hudParent.indexOfChild(hudPanel) : hudParent.indexOfChild(hudMain) + 1, CrestwoodTopBanner.topCenterParams(hudParent, this));
            cwTopBanner.setVisibility(View.GONE);   // visible quand le HUD est affiche
        } catch (Throwable t) {
            Log.e(TAG, "[banner] " + t.getMessage());
            cwTopBanner = null;
        }
        navigate(HUD_PAGE);
    }

    private android.view.ViewGroup.LayoutParams fullScreenParams() {
        if (hudParent instanceof androidx.constraintlayout.widget.ConstraintLayout) {
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp =
                    new androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(0, 0);
            int id = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
            lp.topToTop = id; lp.bottomToBottom = id; lp.startToStart = id; lp.endToEnd = id;
            return lp;
        }
        return new android.view.ViewGroup.LayoutParams(-1, -1);
    }

    /** [natif] ajoute (ou recale apres rebuildWebLayers) le HUD Android juste sous la couche WebView du HUD. */
    private void attachNativeHud() {
        try {
            if (nativeHud != null) { nativeHud.setHudLayer(hudMain); return; }
            if (hudParent == null || hudMain == null) return;
            nativeHud = com.crestwood.ui.NativeHud.attach(this, hudParent, hudMain, NATIVE_SPEEDO_INFO);
            if (nativeHud == null) return;
            nativeHud.setMinimapListener(new com.crestwood.ui.MinimapView.Listener() {
                @Override public void onMinimapTap() {
                    openInteractionPage("map/index.html");   // grande carte Crestwood (glisser, pincer, GPS)
                }
                @Override public void onGpsRoute(String data) {
                    String d = data == null ? "" : data;
                    if (d.length() > 60000) d = d.substring(0, 60000);
                    if (!d.isEmpty() && !d.matches("[0-9.,;\\-]*")) return;
                    try { setGpsWorld(d); } catch (UnsatisfiedLinkError e) { Log.w(TAG, "setGpsWorld indisponible"); }
                }
                @Override public void onGpsArrived() { lastGpsJson = null; }
            });
            // [natif] boutons rapides : on "clique" le bouton HTML cache correspondant, donc exactement le meme comportement qu'avant
            nativeHud.setQuickListener(which -> {
                if (which == com.crestwood.ui.QuickButtonsView.MENU) { openCwWheel(); return; }
                final String slot = which == com.crestwood.ui.QuickButtonsView.PHONE ? "phone" : "inventory";
                hudJs("window.SampHud&&SampHud.menuAction('" + slot + "')");
            });
            nativeHud.setStaffListener(this::sendHudCommand);
            nativeHud.setStaff((","+cwWheel+",").contains(",admin,"));
            nativeHud.setHudState(this::cwHudState);
            nativeHud.setControlsListener(new com.crestwood.ui.CwControls.Listener() {
                @Override public void onKey(String control, boolean pressed) {
                    if ("mic".equals(control)) { try { setVoiceTalk(pressed); } catch (Throwable t) { Log.w(TAG, "micro", t); } return; }
                    dispatchVehicleControl("{\"control\":\"" + control + "\",\"pressed\":" + pressed + "}");
                }
                @Override public void onStick(int x, int y, boolean active) {
                    try { setHudStick(x, y, active); } catch (Throwable t) { Log.w(TAG, "stick", t); }
                }
            });
            // [natif] fil du chat : toucher une pastille ouvre la saisie (clavier Android)
            nativeHud.setChatListener(() -> runOnUiThread(() -> { try { openChatInput(); } catch (Throwable t) { Log.w(TAG, "chat", t); } }));
        } catch (Throwable t) {
            Log.e(TAG, "[hud natif] " + t);
            nativeHud = null;
        }
    }

    /** Une couche WebView transparente, acceleree materiellement, avec tous les ponts JS. */
    @SuppressLint("SetJavaScriptEnabled")
    private HudWebView buildWebLayer(HudWebView existing, int index) {
        final HudWebView hudWebView;
        if (existing != null) {
            hudWebView = existing;
        } else {
            hudWebView = new HudWebView(this);
            int at = Math.max(0, Math.min(index, hudParent.getChildCount()));
        // [v25] telephone de l'appli ouvert -> telephone en main en jeu (on peut marcher), range a la fermeture
        HudWebView.phoneListener = open -> sendHudCommand(open ? "/telmain 1" : "/telmain 0");
            hudParent.addView(hudWebView, at, fullScreenParams());
        }
        hudWebView.setBackgroundColor(Color.TRANSPARENT);
        // [v22f] pas de calque materiel : il copiait tout le HUD dans une image plein ecran a chaque mise a jour
        // (memoire + latence du clavier / des pages). La WebView est deja accelere par le GPU.
        hudWebView.setLayerType(View.LAYER_TYPE_NONE, null);

        // Configuration WebView indispensable pour le rendu des pages HTML (login, HUD, etc.)
        WebSettings ws = hudWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        // supprimé : API AppCache retirée du SDK

        hudWebView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                // [fluide] seules les erreurs / avertissements JS vont dans le journal (avant : chaque console.log)
                ConsoleMessage.MessageLevel lvl = m.messageLevel();
                if (lvl == ConsoleMessage.MessageLevel.ERROR || lvl == ConsoleMessage.MessageLevel.WARNING) {
                    Log.w("HUD-JS", m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                }
                return true;
            }
        });
        hudWebView.setWebViewClient(new WebViewClient() {
            // Si le processus de rendu de la WebView meurt (page lourde, manque de memoire), on evite
            // de fermer toute l'application : on recharge simplement le HUD.
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                Log.e(TAG, "[webview] processus de rendu perdu (crash=" + (detail != null && detail.didCrash()) + ")");
                runOnUiThread(() -> {
                    rpOpen = false; rpReady = false; reportOpen = false; reportReady = false; configOpen = false;
                    // une WebView dont le moteur de rendu est mort n'est plus utilisable : on recree les deux couches
                    rebuildWebLayers();
                });
                return true;
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                Log.e(TAG, "[webview] erreur " + (request != null ? request.getUrl() : "?")
                        + " : " + (error != null ? error.getDescription() : "?"));
            }
            @Override public void onPageFinished(WebView view, String url) {
                Log.i(TAG, "[webview] page chargee : " + url);
                if (view instanceof HudWebView && url != null && url.equals(((HudWebView) view).loadedUrl)) ((HudWebView) view).pageFinished = true;
                // [v20] champs de saisie des panneaux (admin, banque, police...) : le clavier s'ouvre au toucher
                if (url != null && !url.startsWith("about:") && !url.contains("/hud/index.html")) {
                    if (view instanceof HudWebView) ((HudWebView) view).evaluateLocal(PANEL_KEYBOARD_JS);
                    else view.evaluateJavascript(PANEL_KEYBOARD_JS, null);
                }
                // [natif] panneau d'infos haut-droite dessine par le jeu (64 bits) : on masque les pastilles HTML
                if (url != null && url.contains("/hud/index.html")) {
                    final String nativeInfoJs = "document.documentElement.classList.add('cw-native-info')";
                    if (view instanceof HudWebView) ((HudWebView) view).evaluateLocal(nativeInfoJs);
                    else view.evaluateJavascript(nativeInfoJs, null);
                }
                // [natif] minimap (et compteur / infos en 32 bits) dessines par Android : on masque les parties HTML
                if (url != null && url.contains("/hud/index.html") && nativeHud != null) {
                    final String hideJs = com.crestwood.ui.NativeHud.hideHtmlJs(NATIVE_SPEEDO_INFO);
                    if (view instanceof HudWebView) ((HudWebView) view).evaluateLocal(hideJs);
                    else view.evaluateJavascript(hideJs, null);
                }
                if (cwOpenHudEditor && url != null && url.contains("/hud/index.html")) {
                    cwOpenHudEditor = false;
                    final String editJs = "window.HudApp&&HudApp.openHudEditorFromNative()";
                    if (view instanceof HudWebView) ((HudWebView) view).evaluateLocal(editJs);
                    else view.evaluateJavascript(editJs, null);
                }
                deliverPendingPanelJson(view, url);
            }
        });
        WebSettings settings = hudWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setAllowContentAccess(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setLoadWithOverviewMode(false);
        settings.setUseWideViewPort(false);
        // La musique de l'ecran de connexion doit pouvoir demarrer sans toucher l'ecran
        settings.setMediaPlaybackRequiresUserGesture(false);
        // [fluide] taille de texte fixe (le zoom systeme cassait la mise en page) + moteur de rendu prioritaire
        settings.setTextZoom(100);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            hudWebView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true);
        }
        // [v22d] setOffscreenPreRaster retire : trop de memoire graphique (plantages Redmi / Xiaomi)
        settings.setBlockNetworkImage(false);
        settings.setLoadsImagesAutomatically(true);
        hudWebView.addJavascriptInterface(new HudAndroidBridge(hudWebView), "AndroidHUD");
        // [v21] hauteur du clavier mesuree a part (fenetre en adjustNothing : le jeu ne bouge plus, le clavier sort tout de suite)
        if (mHeightProvider == null) {
            try { mHeightProvider = new HeightProvider(this).init(getWindow().getDecorView()).setHeightListener(this); }
            catch (Throwable t) { Log.w(TAG, "HeightProvider indisponible", t); }
        }
        hudWebView.addJavascriptInterface(new SampAuthBridge(), "SampAuth");
        hudWebView.addJavascriptInterface(new SampInvBridge(), "SampInv");
        hudWebView.addJavascriptInterface(new SampAdminBridge(), "SampAdmin");
        hudWebView.addJavascriptInterface(new SampLockerBridge(), "SampLocker");
        hudWebView.addJavascriptInterface(new SampPoliceBridge(), "SampPolice");
        hudWebView.addJavascriptInterface(new SampShopBridge(), "SampShop");
        hudWebView.addJavascriptInterface(new SampJobBridge(), "SampJob");
        hudWebView.addJavascriptInterface(new SampUiBridge(), "SampUi");
        hudWebView.addJavascriptInterface(new SampSvcBridge(), "SampSvc");
        hudWebView.addJavascriptInterface(new SampMapsBridge(), "SampMaps");
        hudWebView.addJavascriptInterface(new SampJblBridge(), "SampJbl");
        hudWebView.addJavascriptInterface(new SampGovBridge(), "SampGov");
        hudWebView.addJavascriptInterface(new SampFactionBridge(), "SampFaction");
        hudWebView.addJavascriptInterface(new SampGangBridge(), "SampGang");
        hudWebView.addJavascriptInterface(new SampFishBridge(), "SampFish");
        hudWebView.addJavascriptInterface(new SampGarageBridge(), "SampGarage");
        hudWebView.addJavascriptInterface(new SampHouseBridge(), "SampHouse");
        hudWebView.addJavascriptInterface(new SampRpBridge(), "SampRp");
        hudWebView.addJavascriptInterface(new SampNpcBridge(), "SampNpc");
        hudWebView.addJavascriptInterface(new SampSpawnBridge(), "SampSpawn");
        hudWebView.addJavascriptInterface(new SampPhoneBridge(), "SampPhone");
        hudWebView.addJavascriptInterface(new SampReportBridge(), "SampReport");
        hudWebView.addJavascriptInterface(new SampHudBridge(hudWebView), "SampHud");
        hudWebView.addJavascriptInterface(new SampCwBridge(), "Android");
        hudWebView.addJavascriptInterface(new SampBankBridge(), "SampBank");
        hudWebView.setVisibility(View.VISIBLE);
        return hudWebView;
    }


    /** [v20] envoie a une page de panneau les donnees arrivees pendant son chargement (ou a sa reouverture depuis le cache). */
    private void deliverPendingPanelJson(WebView view, String url) {
        String invJson = pendingInvJson;
        if (invJson != null && url != null && url.endsWith("inventory/index.html")) {
            pendingInvJson = null;
            view.evaluateJavascript("window.InvApp && InvApp.openFromNative(" + JSONObject.quote(invJson) + ")", null);
        }
        String admJson = pendingAdminJson;
        if (admJson != null && url != null && url.endsWith("admin/index.html")) {
            pendingAdminJson = null;
            view.evaluateJavascript("window.AdminApp && AdminApp.openFromNative(" + JSONObject.quote(admJson) + ")", null);
        }
        String policeJson = pendingPoliceJson;
        if (policeJson != null && url != null && url.endsWith("police/index.html")) {
            pendingPoliceJson = null;
            view.evaluateJavascript("window.PoliceApp && PoliceApp.openFromNative(" + JSONObject.quote(policeJson) + ")", null);
        }
        String shopJson = pendingShopJson;
        if (shopJson != null && url != null && url.endsWith("shop/index.html")) {
            pendingShopJson = null;
            view.evaluateJavascript("window.ShopApp && ShopApp.openFromNative(" + JSONObject.quote(shopJson) + ")", null);
        }
        String jobJson = pendingJobJson;
        if (jobJson != null && url != null && url.endsWith("job/index.html")) {
            pendingJobJson = null;
            view.evaluateJavascript("window.JobApp && JobApp.openFromNative(" + JSONObject.quote(jobJson) + ")", null);
        }
        String facJsonPending = pendingFacJson;
        if (facJsonPending != null && url != null && url.endsWith("faction/index.html")) {
            pendingFacJson = null;
            view.evaluateJavascript("window.FacApp && FacApp.openFromNative(" + JSONObject.quote(facJsonPending) + ")", null);
        }
        String houseJsonPending = pendingHouseJson;
        if (houseJsonPending != null && url != null && url.endsWith("house/index.html")) {
            pendingHouseJson = null;
            view.evaluateJavascript("window.HouseApp && HouseApp.openFromNative(" + JSONObject.quote(houseJsonPending) + ")", null);
        }
        String garageJsonPending = pendingGarageJson;
        if (garageJsonPending != null && url != null && url.endsWith("garage/index.html")) {
            pendingGarageJson = null;
            view.evaluateJavascript("window.GarageApp && GarageApp.openFromNative(" + JSONObject.quote(garageJsonPending) + ")", null);
        }
        String fishJsonPending = pendingFishJson;
        if (fishJsonPending != null && url != null && url.endsWith("fish/index.html")) {
            pendingFishJson = null;
            view.evaluateJavascript("window.FishApp && FishApp.openFromNative(" + JSONObject.quote(fishJsonPending) + ")", null);
        }
        String gangJsonPending = pendingGangJson;
        if (gangJsonPending != null && url != null && url.endsWith("gang/index.html")) {
            pendingGangJson = null;
            view.evaluateJavascript("window.GangApp && GangApp.openFromNative(" + JSONObject.quote(gangJsonPending) + ")", null);
        }
        String govJsonPending = pendingGovJson;
        if (govJsonPending != null && url != null && url.endsWith("gov/index.html")) {
            pendingGovJson = null;
            view.evaluateJavascript("window.GovApp && GovApp.openFromNative(" + JSONObject.quote(govJsonPending) + ")", null);
        }
        String mapsJsonPending = pendingMapsJson;
        if (mapsJsonPending != null && url != null && url.endsWith("mapadmin/index.html")) {
            pendingMapsJson = null;
            view.evaluateJavascript("window.MapAdmin && MapAdmin.openFromNative(" + JSONObject.quote(mapsJsonPending) + ")", null);
        }
        String svcJsonPending = pendingSvcJson;
        if (svcJsonPending != null && url != null && url.endsWith("svc/index.html")) {
            pendingSvcJson = null;
            view.evaluateJavascript("window.SvcApp && SvcApp.openFromNative(" + JSONObject.quote(svcJsonPending) + ")", null);
        }
        String uiJsonPending = pendingUiJson;
        if (uiJsonPending != null && url != null && url.endsWith("ui/index.html")) {
            pendingUiJson = null;
            view.evaluateJavascript("window.UiApp && UiApp.openFromNative(" + JSONObject.quote(uiJsonPending) + ")", null);
        }
        if (url != null && (url.endsWith("hud/index.html") || url.endsWith("map/index.html"))) {
            replayMapState();
        }
        String repJson = pendingReportJson;
        if (repJson != null && url != null && url.endsWith("report/index.html")) {
            pendingReportJson = null;
            view.evaluateJavascript("window.ReportApp && ReportApp.openFromNative(" + JSONObject.quote(repJson) + ")", null);
        }
        final String hotJson = lastHotbarJson;
        if (hotJson != null && url != null && url.endsWith("hud/index.html")) {
            view.evaluateJavascript("void 0", null);
        }
        String jblJsonPending = pendingJblJson;
        if (jblJsonPending != null && url != null && url.endsWith("jbl/index.html")) {
            pendingJblJson = null;
            view.evaluateJavascript("window.JblApp && JblApp.openFromNative(" + JSONObject.quote(jblJsonPending) + ")", null);
        }
        final String objJson = lastObjJson;
        if (objJson != null && url != null && url.endsWith("hud/index.html")) {
            view.evaluateJavascript("window.ObjTracker && ObjTracker.set(" + JSONObject.quote(objJson) + ")", null);
        }
        String lockerJson = pendingLockerJson;
        if (lockerJson != null && url != null && url.endsWith("locker/index.html")) {
            pendingLockerJson = null;
            view.evaluateJavascript("window.LockerApp && LockerApp.openFromNative(" + JSONObject.quote(lockerJson) + ")", null);
        }
        String authJson = pendingAuthJson;
        if (authJson != null && url != null && url.endsWith("login/index.html")) {
            pendingAuthJson = null;
            view.evaluateJavascript("window.DXAuth && DXAuth.openFromNative(" + JSONObject.quote(authJson) + ")", null);
        }
        String json = pendingBankJson;
        if (json != null && url != null && url.endsWith("bank/index.html")) {
            pendingBankJson = null;
            view.evaluateJavascript("window.BankApp && BankApp.openFromNative(" + JSONObject.quote(json) + ")", null);
        }
    }

    /**
     * Navigation entre le HUD et les panneaux SANS recharger le HUD (avant : chaque fermeture de panneau
     * rechargeait hud/index.html = ecran vide + minimap reconstruite = saccade).
     */
    private void navigate(String url) {
        if (hudMain == null || url == null) return;
        if (nativePhone != null && nativePhone.isOpen()) {
            nativePhone.close();
            HudWebView.notifyPhone(false);
        }
        if (url.equals(HUD_PAGE)) {
            boolean fromPanel = hudWebView != hudMain;
            hudWebView = hudMain;
            if (hudPanel != null && hudPanel.getVisibility() != View.GONE) {
                hudPanel.setVisibility(View.GONE);
                hudPanel.resetHudMode();
                hudPanel.setTouchBounds(null);
                hudPanel.hideKeyboard();
                if (hudPanel.loadedUrl != null && isCacheablePage(hudPanel.loadedUrl)) {
                    // [v20] la page reste chargee (cachee) : la prochaine ouverture du meme panneau est instantanee
                    hudPanel.evaluateLocal(PAGE_PAUSE_JS);
                } else if (PANEL_DESTROY_ON_CLOSE) {
                    releasePanelLayer();   // [v38] la WebView du panneau est detruite (RAM) ; le HUD reste intact
                } else {
                    hudPanel.loadUrl("about:blank");   // libere la page (musique, timers) ; le HUD reste intact
                    hudPanel.loadedUrl = null;
                }
            }
            if (fromPanel) schedulePanelPrewarm();
            hudMain.resetHudMode();
            hudMain.setVisibility(View.VISIBLE);
            if (cwTopBanner != null) cwTopBanner.setVisibility(View.VISIBLE);
            stopBackdrop();
            if (HUD_PAGE.equals(hudMainUrl)) {
                if (fromPanel) onHudShownAgain();
                return;
            }
            hudMainUrl = HUD_PAGE;
            hudMain.loadUrl(HUD_PAGE);
            return;
        }
        if (url.startsWith("about:")) {   // (avant : navigate(url) se rappelait lui-meme a l'infini)
            if (hudPanel != null) { hudPanel.loadUrl(url); hudPanel.loadedUrl = null; hudPanel.setVisibility(View.GONE); }
            if (PANEL_DESTROY_ON_CLOSE) releasePanelLayer();
            hudWebView = hudMain;
            hudMain.setVisibility(View.VISIBLE);
            stopBackdrop();
            return;
        }
        if (ensurePanelLayer() == null) { hudMainUrl = url; hudMain.loadUrl(url); return; }
        if (hudWebView == hudMain) {
            // les modes (plein ecran, telephone, camera) viennent d'etre regles sur la couche HUD : on les deplace
            hudPanel.copyModeFrom(hudMain);
            hudMain.resetHudMode();
        }
        hudWebView = hudPanel;
        hudPanel.setFocusable(true);              // [v20] les champs du panneau peuvent recevoir le clavier
        hudPanel.setFocusableInTouchMode(true);
        hudPanel.setVisibility(View.VISIBLE);
        if (url.equals(hudPanel.loadedUrl) && isCacheablePage(url)) {
            // [v20] deja chargee : affichage immediat (si elle charge encore -prechauffage-, onPageFinished livrera)
            if (hudPanel.pageFinished) reusePanelPage(hudPanel, url);
        } else {
            hudPanel.loadedUrl = url;
            hudPanel.pageFinished = false;
            hudPanel.loadUrl(url);
        }
        hudMain.setVisibility(View.INVISIBLE);   // reste charge (pas de rechargement a la fermeture)
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.GONE);
        // fond flou seulement pour les panneaux plein ecran (pas les vetements / la camera / le telephone)
        if (hudPanel.isFullscreenPage()) startBackdrop(); else stopBackdrop();
    }



    // ---------------- [v38] RAM : une seule WebView permanente (le HUD) ----------------
    // La couche "panneau" n'existe plus en permanence : elle est creee a l'ouverture d'un panneau
    // (banque, inventaire, telephone...) et DETRUITE a la fermeture (la memoire du moteur de rendu est rendue).
    // Mettre a false pour revenir a l'ancien comportement (couche gardee + cache de pages).
    private static final boolean PANEL_DESTROY_ON_CLOSE = true;

    private HudWebView ensurePanelLayer() {
        if (hudPanel != null) return hudPanel;
        if (hudParent == null || hudMain == null) return null;
        android.view.View anchor = (cwTopBanner != null && cwTopBanner.getParent() == hudParent) ? cwTopBanner : hudMain;
        int at = hudParent.indexOfChild(anchor) + 1;
        HudWebView p = buildWebLayer(null, at);
        p.setMirror(hudMain);
        p.setVisibility(View.GONE);
        hudPanel = p;
        Log.i(TAG, "[webview] couche panneau creee");
        return p;
    }

    private void releasePanelLayer() {
        final HudWebView old = hudPanel;
        if (old == null) return;
        hudPanel = null;
        if (hudWebView == old) hudWebView = hudMain;
        old.setMirror(null);
        old.setVisibility(View.GONE);
        // destruction decalee : on peut etre appele depuis un pont JS de cette meme page
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            try {
                old.stopLoading();
                old.loadUrl("about:blank");
                android.view.ViewParent par = old.getParent();
                if (par instanceof android.view.ViewGroup) ((android.view.ViewGroup) par).removeView(old);
                old.removeJavascriptInterface("AndroidHUD");
                old.destroy();
                Log.i(TAG, "[webview] couche panneau detruite");
            } catch (Throwable t) {
                Log.w(TAG, "[webview] destruction du panneau : " + t);
            }
        }, 120L);
    }

    // ---------------- [v20] cache des pages de panneau ----------------
    // Avant : chaque ouverture = loadUrl complet (HTML + CSS + polices + JS) puis about:blank a la fermeture.
    // Maintenant la derniere page de panneau reste chargee (cachee, medias en pause) : rouvrir le meme panneau
    // ne recharge rien, on lui renvoie juste ses donnees. Desactive sur les telephones a petite memoire.
    private static final java.util.Map<String, String> PAGE_BRIDGE = new java.util.HashMap<>();
    static {
        String[][] b = {
            {"inventory", "SampInv"}, {"admin", "SampAdmin"}, {"police", "SampPolice"}, {"report", "SampReport"},
            {"shop", "SampShop"}, {"jbl", "SampJbl"}, {"mapadmin", "SampMaps"}, {"svc", "SampSvc"}, {"ui", "SampUi"},
            {"gov", "SampGov"}, {"phone", "SampPhone"}, {"npc", "SampNpc"}, {"spawn", "SampSpawn"}, {"rp", "SampRp"}, {"faction", "SampFaction"},
            {"house", "SampHouse"}, {"fish", "SampFish"}, {"garage", "SampGarage"}, {"gang", "SampGang"},
            {"job", "SampJob"}, {"locker", "SampLocker"}, {"bank", "SampBank"}, {"map", ""}, {"service", ""}
        };
        for (String[] e : b) PAGE_BRIDGE.put(e[0], e[1]);
    }
    private static final String PAGE_PAUSE_JS = "(function(){try{document.querySelectorAll('audio,video').forEach(function(m){try{m.pause()}catch(e){}});"
            + "if(document.activeElement&&document.activeElement.blur)document.activeElement.blur();window.dispatchEvent(new Event('cw:pagehide'))}catch(e){}})()";
    /** Toucher un champ de saisie (ou focus par le script) = clavier Android, dans toutes les pages de panneau. */
    static final String PANEL_KEYBOARD_JS = "(function(){if(window.__cwKb)return;window.__cwKb=1;"
            + "window.addEventListener('cw:pageshow',function(){try{document.documentElement.classList.toggle('cw-re');}catch(e){}});"
            + "function ok(el){if(!el)return false;if(el.closest&&el.closest('[data-kb=\\\"off\\\"]'))return false;if(el.isContentEditable)return true;var t=(el.tagName||'').toLowerCase();"
            + "if(t==='textarea')return !el.readOnly&&!el.disabled;if(t!=='input')return false;var y=(el.type||'text').toLowerCase();"
            + "return !el.readOnly&&!el.disabled&&['text','search','email','number','password','tel','url'].indexOf(y)>=0;}"
            + "function show(){try{if(window.AndroidHUD&&AndroidHUD.showAndroidKeyboard)AndroidHUD.showAndroidKeyboard();}catch(e){}}"
            + "document.addEventListener('focusin',function(e){if(ok(e.target))show();},true);"
            + "document.addEventListener('pointerup',function(e){var el=e.target&&e.target.closest?e.target.closest('input,textarea,[contenteditable]'):null;"
            + "if(ok(el)){if(document.activeElement!==el){try{el.focus();}catch(x){}}show();}},true);})()";
    private Boolean pageCacheOn;
    private boolean pageCacheEnabled() {
        if (PANEL_DESTROY_ON_CLOSE) return false;   // [v38] panneau detruit a la fermeture : ni cache ni prechauffage
        if (pageCacheOn == null) {
            boolean ok = true;
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
                if (am != null && (am.isLowRamDevice() || am.getMemoryClass() < 160)) ok = false;
                // [v22d] telephones a 3 Go ou moins : pas de pages gardees en memoire
                if (am != null) {
                    android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    if (mi.totalMem > 0 && mi.totalMem < 3500L * 1024L * 1024L) ok = false;   // [v22f] 3 Go et moins
                }
            } catch (Throwable ignored) { }
            pageCacheOn = ok;
            Log.i(TAG, "[webview] cache des pages " + (ok ? "actif" : "desactive (memoire)"));
        }
        return pageCacheOn;
    }
    private static String pageKey(String url) {
        final String p = "file:///android_asset/";
        if (url == null || url.indexOf('?') >= 0 || !url.startsWith(p) || !url.endsWith("/index.html")) return null;
        String k = url.substring(p.length(), url.length() - "/index.html".length());
        return k.indexOf('/') >= 0 ? null : k;
    }
    private boolean isCacheablePage(String url) {
        String k = pageKey(url);
        return k != null && PAGE_BRIDGE.containsKey(k) && pageCacheEnabled();
    }
    private void reusePanelPage(final HudWebView view, final String url) {
        Log.i(TAG, "[webview] page reutilisee : " + url);
        view.evaluateLocal("window.dispatchEvent(new Event('cw:pageshow'))");
        deliverPendingPanelJson(view, url);
        final String bridge = PAGE_BRIDGE.get(pageKey(url));
        if (bridge != null && !bridge.isEmpty()) {
            view.evaluateLocal("try{window." + bridge + "&&" + bridge + ".ready&&" + bridge + ".ready()}catch(e){}");
        }
    }
    private boolean panelPrewarmDone;
    /** Prechauffe l'inventaire (panneau le plus ouvert) dans la couche cachee, une fois apres la connexion. */
    private void schedulePanelPrewarm() {
        if (panelPrewarmDone || hudPanel == null || !pageCacheEnabled()) return;
        panelPrewarmDone = true;
        authHandler.postDelayed(() -> {
            if (hudPanel == null || isFinishing()) return;
            if (hudPanel.getVisibility() == View.GONE && hudPanel.loadedUrl == null && hudWebView == hudMain) {
                hudPanel.loadedUrl = "file:///android_asset/inventory/index.html";
                hudPanel.pageFinished = false;
                hudPanel.loadUrl(hudPanel.loadedUrl);
                Log.i(TAG, "[webview] inventaire prechauffe");
            }
        }, 4000);
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // memoire basse : la page cachee est liberee (elle sera rechargee a la prochaine ouverture)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && hudPanel != null
                && hudPanel.getVisibility() == View.GONE && hudPanel.loadedUrl != null) {
            hudPanel.loadUrl("about:blank");
            hudPanel.loadedUrl = null;
        }
    }

    // ---------------- fond flou des panneaux ----------------
    private void ensureBackdrop() {
        if (backdropView != null || hudMain == null) return;
        android.view.ViewParent parent = hudMain.getParent();
        if (!(parent instanceof android.view.ViewGroup)) return;
        android.view.ViewGroup group = (android.view.ViewGroup) parent;
        backdropView = new android.widget.ImageView(this);
        backdropView.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        backdropView.setClickable(false);
        backdropView.setFocusable(false);
        backdropView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        backdropView.setVisibility(View.GONE);
        // assombrit legerement le jeu pour que le texte des panneaux reste lisible
        backdropView.setColorFilter(0x66000000, android.graphics.PorterDuff.Mode.SRC_ATOP);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            backdropView.setRenderEffect(null);
        }
        // juste SOUS le HUD (donc sous les panneaux), au-dessus de la surface du jeu
        group.addView(backdropView, group.indexOfChild(hudMain), hudParent != null ? fullScreenParams() : new FrameLayout.LayoutParams(-1, -1));
    }

    // Desactive : aucun flou/bloom ni capture du jeu derriere les pages HTML.
    // La WebView reste transparente et acceleree materiellement.
    private void startBackdrop() {
        stopBackdrop();
    }

    private void stopBackdrop() {
        backdropRunning = false;
        backdropHandler.removeCallbacks(backdropTick);
        if (backdropView != null) {
            backdropView.setVisibility(View.GONE);
            backdropView.setImageDrawable(null);
        }
    }

    private void captureBackdrop() {
        if (!backdropRunning || backdropView == null) return;
        if (backdropBusy) { backdropHandler.postDelayed(backdropTick, BACKDROP_INTERVAL_MS); return; }
        View gv = findViewById(R.id.viewGame);
        if (!(gv instanceof SurfaceView) || gv.getWidth() <= 0 || gv.getHeight() <= 0
                || !((SurfaceView) gv).getHolder().getSurface().isValid()) {
            backdropHandler.postDelayed(backdropTick, 500);
            return;
        }
        // image 10x plus petite : copie rapide, et l'agrandissement la rend deja floue (anciens Android)
        final int div = android.os.Build.VERSION.SDK_INT >= 31 ? 6 : 10;
        final int w = Math.max(16, gv.getWidth() / div), h = Math.max(9, gv.getHeight() / div);
        final int slot = backdropIdx ^ 1;   // double tampon : on n'ecrit jamais dans l'image affichee
        android.graphics.Bitmap bmp = backdropBmp[slot];
        if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != h) {
            bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
            backdropBmp[slot] = bmp;
        }
        final android.graphics.Bitmap target = bmp;
        backdropBusy = true;
        try {
            android.view.PixelCopy.request((SurfaceView) gv, target, result -> {
                backdropBusy = false;
                if (!backdropRunning || backdropView == null) return;
                if (result == android.view.PixelCopy.SUCCESS) {
                    backdropIdx = slot;
                    backdropView.setImageBitmap(target);
                    if (backdropView.getVisibility() != View.VISIBLE) backdropView.setVisibility(View.VISIBLE);
                }
                backdropHandler.postDelayed(backdropTick, BACKDROP_INTERVAL_MS);
            }, backdropHandler);
        } catch (Throwable error) {
            backdropBusy = false;
            Log.w(TAG, "[panneau] capture du jeu impossible : " + error);
            backdropRunning = false;
        }
    }

    private void rebuildWebLayers() {
        if (isFinishing()) return;
        for (HudWebView v : new HudWebView[] { hudPanel, hudMain }) {
            if (v == null) continue;
            try {
                v.setMirror(null);
                android.view.ViewParent parent = v.getParent();
                if (parent instanceof android.view.ViewGroup) ((android.view.ViewGroup) parent).removeView(v);
                v.destroy();
            } catch (Throwable error) {
                Log.e(TAG, "[webview] destruction", error);
            }
        }
        stopBackdrop();
        if (backdropView != null && backdropView.getParent() instanceof android.view.ViewGroup) {
            ((android.view.ViewGroup) backdropView.getParent()).removeView(backdropView);
        }
        backdropView = null;
        hudWebView = null; hudMain = null; hudPanel = null; hudMainUrl = null;
        initializeHudWebView();
    }

    /** Le HUD redevient visible apres un panneau : on lui renvoie l'etat qui a pu changer. */
    private void onHudShownAgain() {
        if (hudMain == null) return;
        replayMapState();
        applyWheel();
        final String hot = lastHotbarJson;
        if (hot != null) hudMain.evaluateJavascript("void 0", null);
        final String obj = lastObjJson;
        if (obj != null) hudMain.evaluateJavascript("window.ObjTracker && ObjTracker.set(" + JSONObject.quote(obj) + ")", null);
        hudMain.evaluateJavascript("window.HudBridge && HudBridge.setVisible && HudBridge.setVisible(true)", null);
    }

    private String payloadValue(String payload) {
        if (payload == null) return "";
        String marker = "\"value\":\"";
        int start = payload.indexOf(marker);
        if (start < 0) return "";
        start += marker.length();
        int end = payload.indexOf('\"', start);
        return end > start ? payload.substring(start, end) : "";
    }

    private void applyGameSurfaceLayout(int bufferWidth, int bufferHeight) {
        View game = findViewById(R.id.viewGame);
        if (game == null || bufferWidth <= 0 || bufferHeight <= 0) return;
        android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
        // Le buffer de rendu (résolution) peut être plus petit que l'écran : la vue doit alors être AGRANDIE pour remplir
        // l'écran (le compositeur étire la surface). Avant, le scale était plafonné à 1 -> la vue restait en petit
        // rectangle centré avec des bords blancs autour.
        float scale = Math.min((float) metrics.widthPixels / bufferWidth, (float) metrics.heightPixels / bufferHeight);
        int viewWidth = Math.max(1, Math.round(bufferWidth * scale));
        int viewHeight = Math.max(1, Math.round(bufferHeight * scale));
        ConstraintLayout.LayoutParams params = new ConstraintLayout.LayoutParams(viewWidth, viewHeight);
        params.leftToLeft = ConstraintLayout.LayoutParams.PARENT_ID;
        params.rightToRight = ConstraintLayout.LayoutParams.PARENT_ID;
        params.topToTop = ConstraintLayout.LayoutParams.PARENT_ID;
        params.bottomToBottom = ConstraintLayout.LayoutParams.PARENT_ID;
        game.setLayoutParams(params);
        if (game instanceof android.view.SurfaceView) ((android.view.SurfaceView) game).getHolder().setFixedSize(bufferWidth, bufferHeight);
        GameThread.INSTANCE.setFixedSurfaceSize(bufferWidth, bufferHeight);
    }

    private void applyResolution(String value) {
        try {
            String[] parts = value.toLowerCase().split("x");
            if (parts.length != 2) return;
            int width = Integer.parseInt(parts[0].trim());
            int height = Integer.parseInt(parts[1].trim());
            if (width >= 640 && height >= 360) {
                applyGameSurfaceLayout(width, height);
                getSharedPreferences("display_settings", MODE_PRIVATE).edit()
                        .putString("resolution", value).apply();
            }
        } catch (Exception ignored) { }
    }

    private void applyResolutionScale(String value) {
        try {
            int percent = Math.max(50, Math.min(100, Integer.parseInt(value.trim())));
            android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
            int width = Math.max(640, Math.round(metrics.widthPixels * percent / 100f));
            int height = Math.max(360, Math.round(metrics.heightPixels * percent / 100f));
            applyGameSurfaceLayout(width, height);
            getSharedPreferences("display_settings", MODE_PRIVATE).edit()
                    .putInt("resolution_scale", percent).apply();
        } catch (Exception ignored) { }
    }

    private void applyAspect(String value) {
        try {
            String[] parts = value.split(":");
            if (parts.length != 2) return;
            float ratio = Float.parseFloat(parts[0]) / Float.parseFloat(parts[1]);
            android.util.DisplayMetrics metrics = getResources().getDisplayMetrics();
            int screenWidth = metrics.widthPixels;
            int screenHeight = metrics.heightPixels;
            int width = screenWidth;
            int height = Math.round(width / ratio);
            if (height > screenHeight) {
                height = screenHeight;
                width = Math.round(height * ratio);
            }
            applyGameSurfaceLayout(width, height);
            getSharedPreferences("display_settings", MODE_PRIVATE).edit()
                    .putString("aspect", value).apply();
        } catch (Exception ignored) { }
    }

    private void openConfig() {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            configOpen = true;
            hudWebView.setWheelOpen(false);
            hudWebView.setFullscreenPage(true);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/config/index.html?s=" + android.net.Uri.encode(gameSettingsJson()));
        });
    }

    private void openInteractionPage(final String assetPath) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            configOpen = true;
            pharmacyOpen = false;
            hudWebView.setWheelOpen(false);
            hudWebView.setPhonePage(false);
            hudWebView.setFullscreenPage(true);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/" + assetPath);
        });
    }

    /** Appele par Hotbar.cpp : toucher le telephone dans la barre l'ouvre. */
    public void openPhoneFromHotbar() {
        openPhonePage();
    }

    private void openPhonePage() {
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            navigate(HUD_PAGE);   // ferme les autres pages ; le HUD reste affiche derriere le telephone
            configOpen = true;
            pharmacyOpen = false;
            hudWebView.setWheelOpen(false);
            if (nativePhone == null) {
                nativePhone = new com.gta.game.ui.NativePhonePanel(this, new com.gta.game.ui.NativePhonePanel.Callback() {
                    @Override public void onAction(String type, String json) { new SampPhoneBridge().action(type, json); }
                    @Override public void onCapture(int l, int t, int w, int h, int vw, int vh) { captureGameRegion(l, t, w, h, vw, vh); }
                    @Override public void onTalk(boolean on) {
                        if (on) requestMicPermission();
                        try { setVoiceTalk(on); } catch (Throwable e) { Log.e(TAG, "vocal appel", e); }
                    }
                });
                addContentView(nativePhone, new android.view.ViewGroup.LayoutParams(-1, -1));
            }
            nativePhone.open();
            HudWebView.notifyPhone(true);   // le personnage sort son telephone (/telmain)
            sendHudCommand("/phoneact sync");
        });
    }

    public void openPharmacy(final int balance, final int hunger, final int thirst) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            pharmacyOpen = true;
            configOpen = false;
            pharmacyBalance = Math.max(0, balance);
            hudHunger = Math.max(0, Math.min(100, hunger));
            hudThirst = Math.max(0, Math.min(100, thirst));
            hudWebView.setWheelOpen(false);
            hudWebView.setFullscreenPage(true);
            hudWebView.setVisibility(View.VISIBLE);
            String url = "file:///android_asset/pharmacy/index.html?balance=" + Math.max(0, balance) + "&hunger=" + Math.max(0, hunger) + "&thirst=" + Math.max(0, thirst);
            navigate(url);
        });
    }

    private void closePharmacy() {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            pharmacyOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            sendChatInput("/farmclose");
        });
    }

    // ---- Inventaire (page assets/inventory/index.html) ----
    private void handleInvDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (isFinishing()) return;
            if (dialogId == 9532) {            // fermeture demandee par le serveur
                if (invPanel != null) invPanel.dismiss();
                invOpen = false;
                return;
            }
            if (authOpen || (dialogId == 9531 && !invOpen)) return;
            if (invPanel == null) invPanel = new com.gta.game.ui.NativeInventoryPanel(this, new com.gta.game.ui.NativeInventoryPanel.Listener() {
                @Override public void command(String line) { sendHudCommand(line); }
                @Override public void closed() {
                    invOpen = false;
                    sendChatInput("/invact close x 0");
                }
            });
            invOpen = true;
            invPanel.show(json);
        });
    }

    private com.gta.game.ui.NativeInventoryPanel invPanel;

    private void openInvPage(String json) {
        if (hudWebView == null || authOpen) return;
        if (invOpen && invReady) {
            hudWebView.evaluateJavascript("window.InvApp && InvApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[inv] ouverture de l'inventaire");
        invOpen = true;
        invReady = false;
        configOpen = true;
        bankOpen = false;
        pharmacyOpen = false;
        pendingInvJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/inventory/index.html");
        if (invWatchdog != null) authHandler.removeCallbacks(invWatchdog);
        invWatchdog = () -> {
            if (invOpen && !invReady) {
                Log.e(TAG, "[inv] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeInvPage(true);
            }
        };
        authHandler.postDelayed(invWatchdog, 5000);
    }

    private void closeInvPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (invPanel != null) invPanel.dismiss();
            if (hudWebView == null) return;
            boolean wasOpen = invOpen;
            if (invWatchdog != null) { authHandler.removeCallbacks(invWatchdog); invWatchdog = null; }
            invOpen = false;
            invReady = false;
            configOpen = false;
            pendingInvJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/invact close x 0");
        });
    }

    private final class SampInvBridge {
        // JS -> serveur : /invact <use|drop> <objet> <quantite>
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String item = o.optString("item", "").replaceAll("[^a-z_]", "");
                long qty = Math.max(1L, Math.min(99L, o.optLong("qty", 1)));
                if (item.length() > 23) return;
                switch (t) {
                    case "refresh":   // [v2] inventaire : actualiser (sol / joueurs proches)
                        sendHudCommand("/invact refresh");
                        return;
                    case "pick": {    // ramasser l'objet au sol n
                        long gid = Math.max(0L, Math.min(9999L, o.optLong("gid", -1)));
                        sendHudCommand("/invact pick " + gid);
                        return;
                    }
                    case "slot": {    // emplacement rapide 1..5 <- objet (ou vide)
                        long slot = Math.max(1L, Math.min(5L, o.optLong("slot", 1)));
                        sendHudCommand("/invact slot " + slot + " " + (item.isEmpty() ? "none" : item));
                        return;
                    }
                    case "give": {    // donner a un joueur proche
                        long to = Math.max(0L, Math.min(999L, o.optLong("to", -1)));
                        if (item.isEmpty()) return;
                        sendHudCommand("/invact give " + item + " " + qty + " " + to);
                        return;
                    }
                    case "wear": {    // vetement de la garde-robe
                        long slot = Math.max(39L, Math.min(45L, o.optLong("slot", 39)));
                        long num = Math.max(1L, Math.min(255L, o.optLong("num", 1)));
                        sendHudCommand("/invact wear " + slot + " " + num);
                        return;
                    }
                    case "use": case "drop":
                        if (item.isEmpty()) return;
                        sendHudCommand("/invact " + t + " " + item + " " + qty);
                        return;
                    default:
                        return;
                }
            } catch (Exception e) {
                Log.e(TAG, "inv action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeInvPage(true);
        }

        @JavascriptInterface public void ready() {
            invReady = true;
            Log.i(TAG, "[inv] page affichee");
        }
    }

    // ---- Administration (page assets/admin/index.html) ----
    private void handleAdminDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (!adminWeb) { showNativeAdmin(dialogId, json); return; }
            if (dialogId == 9542) {            // fermeture demandee par le serveur
                closeAdminPage(false);
            } else if (dialogId == 9540) {     // ouverture (/adminpanel)
                openAdminPage(json);
            } else if (adminOpen) {            // 9541 : mise a jour (joueurs, message)
                hudWebView.evaluateJavascript("window.AdminApp && AdminApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private boolean adminWeb;   // true = l'ancien panneau web a ete demande (onglets pas encore natifs)
    private com.gta.game.ui.NativeAdminPanel adminPanel;

    private void showNativeAdmin(final int dialogId, final String json) {
        if (dialogId == 9542) {
            if (adminPanel != null) adminPanel.dismiss();
            adminOpen = false;
            return;
        }
        if (authOpen || (dialogId == 9541 && !adminOpen)) return;
        if (adminPanel == null) adminPanel = new com.gta.game.ui.NativeAdminPanel(this, new com.gta.game.ui.NativeAdminPanel.Listener() {
            @Override public void command(String action, int id, String arg) {
                if (action.startsWith("/")) {      // boutons jobs / vehicules : on ferme le panneau puis on envoie
                    adminOpen = false;
                    adminPanel.dismiss();
                    sendChatInput("/adminact close 0");
                    String extra = arg.replaceAll("[\\p{Cntrl}\"\\\\%]", " ").trim();
                    sendHudCommand(extra.isEmpty() ? action : action + " " + extra);
                    return;
                }
                String value = arg.replaceAll("[\\p{Cntrl}\"\\\\%]", " ").trim();
                if (value.length() > 90) value = value.substring(0, 90);
                sendHudCommand("/adminact " + action + " " + id + (value.isEmpty() ? "" : " " + value));
            }
            @Override public void closed() {
                adminOpen = false;
                sendChatInput("/adminact close 0");
            }
            @Override public void openWeb() {
                adminOpen = false;
                adminWeb = true;
                sendChatInput("/adminpanel");
            }
        });
        adminOpen = true;
        adminPanel.show(json);
    }

    private void openAdminPage(String json) {
        if (hudWebView == null || authOpen) return;
        if (adminOpen && adminReady) {
            hudWebView.evaluateJavascript("window.AdminApp && AdminApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[admin] ouverture du panneau admin");
        adminOpen = true;
        adminReady = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingAdminJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/admin/index.html");
        if (adminWatchdog != null) authHandler.removeCallbacks(adminWatchdog);
        adminWatchdog = () -> {
            if (adminOpen && !adminReady) {
                Log.e(TAG, "[admin] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeAdminPage(true);
            }
        };
        authHandler.postDelayed(adminWatchdog, 5000);
    }

    private void closeAdminPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = adminOpen;
            adminWeb = false;   // la prochaine ouverture repasse en natif
            if (adminPanel != null) adminPanel.dismiss();
            if (adminWatchdog != null) { authHandler.removeCallbacks(adminWatchdog); adminWatchdog = null; }
            adminOpen = false;
            adminReady = false;
            configOpen = false;
            pendingAdminJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/adminact close 0");
        });
    }

    private final class SampAdminBridge {
        // JS -> serveur : /adminact <action> <id> <texte>. Le serveur re-verifie le niveau a chaque action.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (t.isEmpty() || t.length() > 12) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                long id = Math.max(0L, Math.min(9999L, o.optLong("id", 0)));
                String arg = o.optString("arg", "")
                        .replaceAll("[\\p{Cntrl}\"\\\\%]", " ")
                        .trim();
                if (arg.length() > 90) arg = arg.substring(0, 90);
                sendHudCommand("/adminact " + t + " " + id + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "admin action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeAdminPage(true);
        }

        @JavascriptInterface public void ready() {
            adminReady = true;
            Log.i(TAG, "[admin] page affichee");
        }
    }

    // ---- Actions de police (page assets/police/index.html) ----
    // Le bouton "Police" du HUD (icone bouclier) apparait quand un policier est a cote d'un joueur ; un appui
    // envoie /interagir, le serveur ouvre alors cette page (dialogue 9570) avec la cible la plus proche.
    private void handlePoliceDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9572 && policeDialog != null) { policeDialog.dismiss(); policeDialog = null; }
            if (dialogId == 9572) {            // fermeture demandee par le serveur (cible perdue, menotte...)
                closePolicePage(false);
            } else if (dialogId == 9570) {     // ouverture
                showPoliceActions(json);
            } else if (policeOpen) {           // 9571 : mise a jour (etat de la cible, vue, message)
                hudWebView.evaluateJavascript("window.PoliceApp && PoliceApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private android.app.Dialog policeDialog;

    /** Actions sur le joueur vise (petite main) dans une fenetre au style Crestwood. */
    private void showPoliceActions(final String json) {
        if (policeDialog != null) policeDialog.dismiss();
        final String[] labels = {"Menotter", "Retirer les menottes", "Escorter", "Arr\u00eater l'escorte", "Identit\u00e9, papiers, fouille..."};
        final String[] cmds = {"cuff", "uncuff", "drag", "undrag"};
        policeDialog = com.gta.game.ui.CwDialog.list(this, "Actions de police", labels, i -> {
            if (i < cmds.length) {
                sendChatInput("/policeact " + cmds[i]);
                sendChatInput("/policeact close");
            } else {
                openPolicePage(json);
            }
        }, () -> sendChatInput("/policeact close"));
    }

    private void openPolicePage(String json) {
        if (hudWebView == null || authOpen || adminOpen || lockerOpen) return;
        if (policeOpen && policeReady) {
            hudWebView.evaluateJavascript("window.PoliceApp && PoliceApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[police] ouverture du menu d'actions");
        policeOpen = true;
        policeReady = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingPoliceJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/police/index.html");
        if (policeWatchdog != null) authHandler.removeCallbacks(policeWatchdog);
        policeWatchdog = () -> {
            if (policeOpen && !policeReady) {
                Log.e(TAG, "[police] la page ne s'est pas affichee a temps -> fermeture de secours");
                closePolicePage(true);
            }
        };
        authHandler.postDelayed(policeWatchdog, 5000);
    }

    private void closePolicePage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = policeOpen;
            if (policeWatchdog != null) { authHandler.removeCallbacks(policeWatchdog); policeWatchdog = null; }
            policeOpen = false;
            policeReady = false;
            configOpen = false;
            pendingPoliceJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/policeact close");
        });
    }

    private boolean cwPageOpen;
    private volatile String cwSpawnJson = "{}";

    /** Pages Crestwood ouvertes par le serveur (dialogue 9873 "@cwpage"). */
    private void openCwPage(final String json) {
        runOnUiThread(() -> {
            try {
                JSONObject o = new JSONObject(json);
                String p = o.optString("p", "");
                if (p.equals("roue")) {
                    cwWheel = o.optString("items", "").replaceAll("[^a-z,]", "");
                    applyWheel();
                    return;
                }
                if (hudWebView == null || authOpen || !p.matches("cw_mdt|ems|fbi|armee|gouv|gfaction|arsenal|talkie|routiere")) return;
                if (p.equals("talkie")) { openTalkie(); return; }
                cwPageOpen = true;
                configOpen = true;
                hudWebView.setWheelOpen(false);
                hudWebView.setPhonePage(false);
                hudWebView.setFullscreenPage(true);
                hudWebView.setVisibility(View.VISIBLE);
                navigate("file:///android_asset/" + p + "/index.html?moi=" + android.net.Uri.encode(o.optString("moi")));
            } catch (Exception e) {
                Log.e(TAG, "page Crestwood", e);
            }
        });
    }

    private volatile String cwWheel = "";

    private void openCwWheel() {
        runOnUiThread(() -> com.crestwood.ui.CwWheelView.show(this, cwWheel,
                action -> hudJs("window.SampHud&&SampHud.menuAction('" + action + "')")));
    }

    /** Entrees "Groupe" de la roue, selon la faction / le gang envoyes par le serveur. */
    private void applyWheel() {
        if (nativeHud != null) nativeHud.setStaff(("," + cwWheel + ",").contains(",admin,"));
        if (hudMain != null) hudMain.evaluateJavascript("window.cwSys && cwSys('" + cwWheel + "')", null);
    }

    private com.gta.game.ui.NativeTalkie talkie;

    /** Talkie en bas de l'ecran : le reste du jeu reste visible et jouable. */
    private void openTalkie() {
        if (talkie != null) return;
        requestMicPermission();
        talkie = new com.gta.game.ui.NativeTalkie(this, new com.gta.game.ui.NativeTalkie.Callback() {
            public void onPtt(boolean down) {
                if (down && !hasMicPermission()) { requestMicPermission(); return; }
                sendHudCommand(down ? "/cwsys talkie ptt " : "/cwsys talkie stop ");
                try { setVoiceTalk(down); } catch (Throwable e) { Log.e(TAG, "vocal talkie", e); }
                setTalkieAnim(down);
            }
            public void onFreq(int f10) { sendHudCommand("/cwsys talkie freq " + f10); }
            public void onSos() { sendHudCommand("/cwsys talkie sos "); }
            public void onClose() { closeTalkie(); }
        });
        addContentView(talkie, talkie.bottomParams());
        talkie.sendFreq();
    }

    private boolean talkieAnimOn;

    /** "Parler a la radio 2" tant que le bouton du talkie est enfonce. */
    private void setTalkieAnim(boolean talking) {
        if (hudAnimUnavailable || talking == talkieAnimOn) return;
        try {
            if (talking) {
                ensureHudAnimFiles();
                if (!hudAnimReady) return;
                playHudAnim("radinho2");
            } else {
                stopHudAnim();
            }
            talkieAnimOn = talking;
        } catch (UnsatisfiedLinkError e) {
            hudAnimUnavailable = true;
            Log.e(TAG, "animation talkie", e);
        }
    }

    private void closeTalkie() {
        if (talkie == null) return;
        talkie.stop();
        ((android.view.ViewGroup) talkie.getParent()).removeView(talkie);
        talkie = null;
    }

    private void closeCwPage() {
        runOnUiThread(() -> {
            if (hudWebView == null || !cwPageOpen) return;
            cwPageOpen = false;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
        });
    }

    private final class SampCwBridge {
        @JavascriptInterface public void action(String page, String type, String arg) {
            if ("fermer".equals(type)) { closeCwPage(); return; }
            String p = page == null ? "" : page.replaceAll("[^a-z_]", "");
            String t = type == null ? "" : type.replaceAll("[^a-z_]", "");
            String a = arg == null ? "" : arg.replaceAll("[\\r\\n\\t%{}\"\\\\]", " ").trim();
            if (a.length() > 80) a = a.substring(0, 80);
            if (!p.isEmpty() && !t.isEmpty()) sendHudCommand("/cwsys " + p + " " + t + " " + a);
        }
    }

    private final class SampPoliceBridge {
        // JS -> serveur : /policeact <action> [arguments numeriques]. Le serveur re-verifie faction, grade,
        // distance et etat de la cible a chaque action : seule une liste blanche d'actions est transmise.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                switch (t) {
                    case "refresh": case "id": case "papers": case "search":
                    case "cuff": case "uncuff": case "drag": case "undrag":
                    case "licwd": case "licret": case "charge": case "fine": case "arrest":
                        break;
                    default:
                        return;
                }
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^0-9 ]", "").trim();
                if (arg.length() > 20) arg = arg.substring(0, 20);
                sendHudCommand("/policeact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "police action", e);
            }
        }

        @JavascriptInterface public void close() {
            closePolicePage(true);
        }

        @JavascriptInterface public void ready() {
            policeReady = true;
            runOnUiThread(() -> { if (policeWatchdog != null) { authHandler.removeCallbacks(policeWatchdog); policeWatchdog = null; } });
            Log.i(TAG, "[police] page affichee");
        }
    }

    // ---- Carte : icones fixes + GPS (minimap du HUD et page assets/map/index.html) ----
    private void handleMapDialog(final int dialogId, final String raw) {
        if (dialogId == 9605) {
            int s0 = raw.indexOf('['), s1 = raw.lastIndexOf(']');
            try {
                lastBlipsJson = new org.json.JSONArray((s0 >= 0 && s1 > s0) ? raw.substring(s0, s1 + 1) : "[]").toString();
            } catch (Exception e) {
                Log.e(TAG, "[blips] JSON invalide", e);
                return;
            }
        } else {
            try {
                int s0 = raw.indexOf('{'), s1 = raw.lastIndexOf('}');
                JSONObject o = new JSONObject((s0 >= 0 && s1 > s0) ? raw.substring(s0, s1 + 1) : "{}");
                if (o.has("x") && o.has("y")) {
                    JSONObject g = new JSONObject();
                    g.put("x", o.getDouble("x"));
                    g.put("y", o.getDouble("y"));
                    g.put("auto", 0);
                    lastGpsJson = g.toString();
                } else {
                    lastGpsJson = null;
                }
            } catch (Exception e) {
                Log.e(TAG, "[gps] JSON invalide", e);
                return;
            }
        }
        replayMapState();
    }

    /** Pousse les icones, le GPS et la position connus vers la page affichee (HUD ou carte). */
    private void replayMapState() {
        final String blips = lastBlipsJson;
        final String gps = lastGpsJson;
        final com.crestwood.ui.NativeHud nh = nativeHud;
        if (nh != null) {   // [natif] minimap Android : icones + point GPS
            if (blips != null) nh.setBlips(blips);
            if (gps != null) {
                try { JSONObject g = new JSONObject(gps); nh.setWaypoint((float) g.optDouble("x"), (float) g.optDouble("y"), g.optInt("auto", 0) == 1); } catch (Exception ignored) { }
            } else {
                nh.clearWaypoint();
            }
        }
        StringBuilder js = new StringBuilder();
        if (blips != null) {
            js.append("window.MinimapBridge && MinimapBridge.setBlips(").append(blips).append(");");
            js.append("window.MapApp && MapApp.setBlips && MapApp.setBlips(").append(blips).append(");");
        }
        if (gps != null) {
            js.append("(function(g){window.MinimapBridge && MinimapBridge.setWaypoint(g.x, g.y, g.auto === 1);")
              .append("window.MapApp && MapApp.setGps && MapApp.setGps(g.x, g.y);})(").append(gps).append(");");
        } else {
            js.append("window.MinimapBridge && MinimapBridge.clearWaypoint();");
            js.append("window.MapApp && MapApp.clearGps && MapApp.clearGps();");
        }
        if (hasLastPos) {
            js.append("window.MapApp && MapApp.setPlayer(").append(lastPosX).append(",").append(lastPosY).append(");");
        }
        final String script = js.toString();
        runOnUiThread(() -> {
            if (hudWebView != null && !isFinishing()) hudWebView.evaluateJavascript(script, null);
        });
    }

    // ---- Support / reports (page assets/report/index.html + onglet Reports du panneau admin) ----
    private void handleSupportDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        if (dialogId == 9650) {                        // objectifs de mission
            boolean show = json.contains("\"show\":1");
            lastObjJson = show ? json : null;
            hudJs("window.ObjTracker && ObjTracker.set(" + JSONObject.quote(json) + ")");
            return;
        }
        if (dialogId == 9644) {                        // notification en bas de l'ecran
            nativeNotify.show(json);
            hudJs("window.ReportApp && ReportApp.onNote && ReportApp.onNote(" + JSONObject.quote(json) + ")");
            return;
        }
        if (dialogId == 9643) {                        // panneau admin : liste des reports + conversation
            runOnUiThread(() -> {
                if (adminOpen && hudWebView != null && !isFinishing()) {
                    hudWebView.evaluateJavascript("window.AdminApp && AdminApp.onReports && AdminApp.onReports(" + JSONObject.quote(json) + ")", null);
                }
            });
            return;
        }
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9642) {
                closeReportPage(false);
            } else if (dialogId == 9640) {
                openReportPage(json);
            } else if (reportOpen) {
                hudWebView.evaluateJavascript("window.ReportApp && ReportApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openReportPage(String json) {
        if (hudWebView == null || authOpen) return;
        if (reportOpen && reportReady) {
            hudWebView.evaluateJavascript("window.ReportApp && ReportApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (reportOpen) {                              // page en cours de chargement : on garde le dernier etat
            pendingReportJson = json;
            return;
        }
        Log.i(TAG, "[report] ouverture du support");
        reportOpen = true;
        reportReady = false;
        adminOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingReportJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/report/index.html");
        if (reportWatchdog != null) authHandler.removeCallbacks(reportWatchdog);
        reportWatchdog = () -> {
            if (reportOpen && !reportReady) {
                Log.e(TAG, "[report] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeReportPage(true);
            }
        };
        authHandler.postDelayed(reportWatchdog, 5000);
    }

    private void closeReportPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = reportOpen;
            if (reportWatchdog != null) { authHandler.removeCallbacks(reportWatchdog); reportWatchdog = null; }
            reportOpen = false;
            reportReady = false;
            configOpen = false;
            pendingReportJson = null;
            hudWebView.hideKeyboard();
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/repact hide");
        });
    }

    /** Texte libre d'un message de support : une ligne, sans guillemet / antislash / %, 100 caracteres max. */
    private static String cleanSupportText(String value) {
        if (value == null) return "";
        String v = value.replaceAll("[\\p{Cntrl}\"\\\\%]", " ").replaceAll("\\s+", " ").trim();
        return v.length() > 100 ? v.substring(0, 100).trim() : v;
    }

    private final class SampReportBridge {
        // JS -> serveur : /repact new <categorie> <id> <texte> | msg <texte> | cancel | open
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "new": {
                        long cat = Math.max(0L, Math.min(4L, o.optLong("cat", 4)));
                        long target = Math.max(-1L, Math.min(999L, o.optLong("target", -1)));
                        String text = cleanSupportText(o.optString("text", ""));
                        if (text.isEmpty()) return;
                        sendHudCommand("/repact new " + cat + " " + target + " " + text);
                        break;
                    }
                    case "msg": {
                        String text = cleanSupportText(o.optString("text", ""));
                        if (!text.isEmpty()) sendHudCommand("/repact msg " + text);
                        break;
                    }
                    case "cancel":
                    case "open":
                        sendHudCommand("/repact " + t);
                        break;
                    default:
                        break;
                }
            } catch (Exception e) {
                Log.e(TAG, "report action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeReportPage(true);
        }

        @JavascriptInterface public void showKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.showKeyboard(); });
        }

        @JavascriptInterface public void hideKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.hideKeyboard(); });
        }

        @JavascriptInterface public void ready() {
            reportReady = true;
            runOnUiThread(() -> {
                if (reportWatchdog != null) { authHandler.removeCallbacks(reportWatchdog); reportWatchdog = null; }
                // etat arrive pendant le chargement de la page
                String pending = pendingReportJson;
                pendingReportJson = null;
                if (pending != null && reportOpen && hudWebView != null) {
                    hudWebView.evaluateJavascript("window.ReportApp && ReportApp.openFromNative(" + JSONObject.quote(pending) + ")", null);
                }
            });
            Log.i(TAG, "[report] page affichee");
        }
    }

    // ---- Armurerie (vue native com.crestwood.ui.GunShopView) ----
    private com.crestwood.ui.GunShopView gunShop;

    private void handleGunShopDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (isFinishing()) return;
            if (dialogId == 9942) { closeGunShop(false); return; }
            if (dialogId == 9941) { if (gunShop != null) gunShop.update(json); return; }
            if (authOpen) return;
            if (adminOpen) closeAdminPage(true);
            if (gunShop == null) {
                gunShop = new com.crestwood.ui.GunShopView(this, new com.crestwood.ui.GunShopView.Callback() {
                    @Override public void onAction(String command) { sendHudCommand("/gunact " + command); }
                    @Override public void onClose() { closeGunShop(true); }
                });
                addContentView(gunShop, new android.view.ViewGroup.LayoutParams(-1, -1));
            }
            gunShop.open(json);
        });
    }

    private void closeGunShop(boolean notifyServer) {
        if (gunShop == null || !gunShop.isOpen()) return;
        gunShop.close();
        if (notifyServer) sendHudCommand("/gunact close");
    }

    // ---- Boutique 24/7 (page assets/shop/index.html) ----
    private static String extractJson(String raw) {
        String tmp = raw == null ? "{}" : raw;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        return (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
    }

    private com.gta.game.ui.NativeShopPanel nativeShop;
    private com.gta.game.ui.NativeFuelPanel nativeFuel;

    private void handleShopDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (isFinishing() || authOpen || adminOpen) return;
            if (dialogId == 9592) {
                if (nativeShop != null) nativeShop.close();
                return;
            }
            if (nativeShop == null) {
                nativeShop = new com.gta.game.ui.NativeShopPanel(this, new com.gta.game.ui.NativeShopPanel.Callback() {
                    public void onBuy(String item, int qty, String pay) { sendHudCommand("/shopact buy " + item + " " + qty + " " + pay); }
                    public void onClose() { nativeShop.close(); sendHudCommand("/shopact close "); }
                });
                addContentView(nativeShop, new android.widget.FrameLayout.LayoutParams(-1, -1));
            }
            if (dialogId == 9590 || nativeShop.isOpen()) nativeShop.open(json);
        });
    }

    /** Vue "fuel" : page native. Retourne false pour la location, qui reste sur la page web. */
    private boolean handleFuel(int dialogId, String json) {
        if (dialogId == 9812) {
            if (nativeFuel != null) nativeFuel.close();
            return false;
        }
        if (!"fuel".equals(safeView(json))) return false;
        if (authOpen || adminOpen) return true;
        if (nativeFuel == null) {
            nativeFuel = new com.gta.game.ui.NativeFuelPanel(this, new com.gta.game.ui.NativeFuelPanel.Callback() {
                public void onFill(int percent, String pay) { sendHudCommand("/svcact fill " + percent + " " + pay); }
                public void onClose() { nativeFuel.close(); sendHudCommand("/svcact close "); }
            });
            addContentView(nativeFuel, new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        if (dialogId == 9810 || nativeFuel.isOpen()) nativeFuel.open(json);
        return true;
    }

    private static String safeView(String json) {
        try { return new org.json.JSONObject(json).optString("view"); } catch (Exception e) { return ""; }
    }

    private void openShopPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        if (shopOpen && shopReady) {
            hudWebView.evaluateJavascript("window.ShopApp && ShopApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[shop] ouverture de la boutique");
        shopOpen = true;
        shopReady = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingShopJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/shop/index.html");
        if (shopWatchdog != null) authHandler.removeCallbacks(shopWatchdog);
        shopWatchdog = () -> {
            if (shopOpen && !shopReady) {
                Log.e(TAG, "[shop] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeShopPage(true);
            }
        };
        authHandler.postDelayed(shopWatchdog, 5000);
    }

    private void closeShopPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = shopOpen;
            if (shopWatchdog != null) { authHandler.removeCallbacks(shopWatchdog); shopWatchdog = null; }
            shopOpen = false;
            shopReady = false;
            configOpen = false;
            pendingShopJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/shopact close");
        });
    }

    private final class SampShopBridge {
        // JS -> serveur : /shopact buy <article> <quantite> <cash|card> | refresh. Le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (!t.equals("buy") && !t.equals("refresh")) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^a-z0-9_ ]", "").trim();
                if (arg.length() > 48) arg = arg.substring(0, 48);
                sendHudCommand("/shopact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "shop action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeShopPage(true);
        }

        @JavascriptInterface public void ready() {
            shopReady = true;
            Log.i(TAG, "[shop] page affichee");
        }
    }

    // ---- Enceinte JBL (page assets/jbl/index.html) ----
    private void handleJblDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9852) {
                closeJblPage(false);
            } else if (dialogId == 9850) {
                openJblPage(json);
            } else if (jblOpen) {
                hudWebView.evaluateJavascript("window.JblApp && JblApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openJblPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (jblOpen && jblReady && curUrl != null && curUrl.endsWith("jbl/index.html")) {
            hudWebView.evaluateJavascript("window.JblApp && JblApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        jblOpen = true;
        jblReady = false;
        mapsOpen = false;
        svcOpen = false;
        uiOpen = false;
        shopOpen = false;
        invOpen = false;
        bankOpen = false;
        configOpen = true;
        pendingJblJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/jbl/index.html");
        if (jblWatchdog != null) authHandler.removeCallbacks(jblWatchdog);
        jblWatchdog = () -> { if (jblOpen && !jblReady) closeJblPage(true); };
        authHandler.postDelayed(jblWatchdog, 5000);
    }

    private void closeJblPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = jblOpen;
            if (jblWatchdog != null) { authHandler.removeCallbacks(jblWatchdog); jblWatchdog = null; }
            jblOpen = false;
            jblReady = false;
            configOpen = false;
            pendingJblJson = null;
            hudWebView.hideKeyboard();
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/jblact close");
        });
    }

    private final class SampJblBridge {
        // JS -> serveur : /jblact take | play <lien> | stop | drop | store. Le serveur verifie l'objet et le lien.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (!t.equals("take") && !t.equals("play") && !t.equals("stop") && !t.equals("drop") && !t.equals("store")) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9:/._?=&%~+#@!,;-]", "");
                if (arg.length() > 110) return;   // trop long pour une commande SA-MP
                sendHudCommand("/jblact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "jbl action", e);
            }
        }
        @JavascriptInterface public void close() { closeJblPage(true); }
        @JavascriptInterface public void showKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.showKeyboard(); });
        }
        @JavascriptInterface public void hideKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.hideKeyboard(); });
        }
        @JavascriptInterface public void ready() {
            jblReady = true;
            runOnUiThread(() -> { if (jblWatchdog != null) { authHandler.removeCallbacks(jblWatchdog); jblWatchdog = null; } });
        }
    }

    // ---- Panneau admin : mappings, portails, points (page assets/mapadmin/index.html) ----
    private void handleMapsDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9832) {
                closeMapsPage(false);
            } else if (dialogId == 9830) {
                openMapsPage(json);
            } else if (mapsOpen) {
                hudWebView.evaluateJavascript("window.MapAdmin && MapAdmin.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openMapsPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (mapsOpen && mapsReady && curUrl != null && curUrl.endsWith("mapadmin/index.html")) {
            hudWebView.evaluateJavascript("window.MapAdmin && MapAdmin.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        mapsOpen = true;
        mapsReady = false;
        svcOpen = false;
        uiOpen = false;
        shopOpen = false;
        invOpen = false;
        bankOpen = false;
        configOpen = true;
        pendingMapsJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/mapadmin/index.html");
        if (mapsWatchdog != null) authHandler.removeCallbacks(mapsWatchdog);
        mapsWatchdog = () -> { if (mapsOpen && !mapsReady) closeMapsPage(true); };
        authHandler.postDelayed(mapsWatchdog, 5000);
    }

    private void closeMapsPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = mapsOpen;
            if (mapsWatchdog != null) { authHandler.removeCallbacks(mapsWatchdog); mapsWatchdog = null; }
            mapsOpen = false;
            mapsReady = false;
            configOpen = false;
            pendingMapsJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/mapact close");
        });
    }

    private final class SampMapsBridge {
        // JS -> serveur : /mapact <action> <arguments>. Le serveur verifie le niveau admin et tout le reste.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                switch (t) {
                    case "view": case "maptp": case "maparr": case "pnew": case "pout": case "pin": case "ptpout":
                    case "ptpin": case "pdel": case "ptnew": case "ptdel": case "pttp": case "ipre": case "ipgo": case "ipall":
                        break;
                    default:
                        return;
                }
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9 ./-]", "").trim();
                if (arg.length() > 48) arg = arg.substring(0, 48);
                sendHudCommand("/mapact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "maps action", e);
            }
        }
        @JavascriptInterface public void close() { closeMapsPage(true); }
        @JavascriptInterface public void showKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.showKeyboard(); });
        }
        @JavascriptInterface public void hideKeyboard() {
            runOnUiThread(() -> { if (hudWebView != null) hudWebView.hideKeyboard(); });
        }
        @JavascriptInterface public void ready() {
            mapsReady = true;
            runOnUiThread(() -> { if (mapsWatchdog != null) { authHandler.removeCallbacks(mapsWatchdog); mapsWatchdog = null; } });
        }
    }

    // ---- Services : station-service, location (page assets/svc/index.html) ----
    private void handleSvcDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (handleFuel(dialogId, json)) return;
            if (dialogId == 9812) {
                closeSvcPage(false);
            } else if (dialogId == 9810) {
                openSvcPage(json);
            } else if (svcOpen) {
                hudWebView.evaluateJavascript("window.SvcApp && SvcApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openSvcPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (svcOpen && svcReady && curUrl != null && curUrl.endsWith("svc/index.html")) {
            hudWebView.evaluateJavascript("window.SvcApp && SvcApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        svcOpen = true;
        svcReady = false;
        uiOpen = false;
        shopOpen = false;
        invOpen = false;
        bankOpen = false;
        configOpen = true;
        pendingSvcJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/svc/index.html");
        if (svcWatchdog != null) authHandler.removeCallbacks(svcWatchdog);
        svcWatchdog = () -> { if (svcOpen && !svcReady) closeSvcPage(true); };
        authHandler.postDelayed(svcWatchdog, 5000);
    }

    private void closeSvcPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = svcOpen;
            if (svcWatchdog != null) { authHandler.removeCallbacks(svcWatchdog); svcWatchdog = null; }
            svcOpen = false;
            svcReady = false;
            configOpen = false;
            pendingSvcJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/svcact close");
        });
    }

    private final class SampSvcBridge {
        // JS -> serveur : /svcact <fill PCT cash|bank | rent MODELE cash|bank | rentend>. Le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (!t.equals("fill") && !t.equals("rent") && !t.equals("rentend")) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^a-z0-9 ]", "").trim();
                if (arg.length() > 20) arg = arg.substring(0, 20);
                sendHudCommand("/svcact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "svc action", e);
            }
        }
        @JavascriptInterface public void close() { closeSvcPage(true); }
        @JavascriptInterface public void ready() { svcReady = true; }
    }

    // ---- Interfaces joueur (page assets/ui/index.html) ----
    private void handleUiDialog(final int dialogId, final String rawJson) {
        // [natif] carte d'identite
        try {
            final org.json.JSONObject card = new org.json.JSONObject(extractJson(rawJson));
            if ("id".equals(card.optString("view"))) {
                runOnUiThread(() -> com.gta.game.ui.NativeIdCard.show(SAMP.this, command -> sendHudCommand(command), card));
                return;
            }
        } catch (org.json.JSONException ignored) { }
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9632) {
                closeUiPage(false);
            } else if (dialogId == 9630) {
                openUiPage(json);
            } else if (uiOpen) {
                hudWebView.evaluateJavascript("window.UiApp && UiApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openUiPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (uiOpen && uiReady && curUrl != null && curUrl.endsWith("ui/index.html")) {
            hudWebView.evaluateJavascript("window.UiApp && UiApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[ui] ouverture d'une interface joueur");
        uiOpen = true;
        uiReady = false;
        govOpen = false;
        facOpen = false;
        gangOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingUiJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/ui/index.html");
        if (uiWatchdog != null) authHandler.removeCallbacks(uiWatchdog);
        uiWatchdog = () -> {
            if (uiOpen && !uiReady) {
                Log.e(TAG, "[ui] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeUiPage(true);
            }
        };
        authHandler.postDelayed(uiWatchdog, 5000);
    }

    private void closeUiPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = uiOpen;
            if (uiWatchdog != null) { authHandler.removeCallbacks(uiWatchdog); uiWatchdog = null; }
            uiOpen = false;
            uiReady = false;
            configOpen = false;
            pendingUiJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/uiact close");
        });
    }

    private final class SampUiBridge {
        // JS -> serveur : /uiact <action>. Le serveur re-verifie distance, faction et vehicule.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z_]", "");
                if (t.isEmpty() || t.length() > 16) return;
                sendHudCommand("/uiact " + t);
            } catch (Exception e) {
                Log.e(TAG, "ui action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeUiPage(true);
        }

        /** Signature (PNG data URL) dessinee par ce joueur au guichet, affichee sur SA carte. */
        @JavascriptInterface public String signature(String key) {
            try { return NativeIdPanel.signatureFor(SAMP.this, key); } catch (Throwable t) { return ""; }
        }

        /** Photo d'identite prise avec l'appareil du HUD (meme stockage que la carte locale). */
        @JavascriptInterface public String photo() {
            try { return identityPrefs().getString("photo", ""); } catch (Throwable t) { return ""; }
        }

        @JavascriptInterface public void ready() {
            uiReady = true;
            Log.i(TAG, "[ui] page affichee");
        }
    }

    // ---- Panneau du gouvernement (page assets/gov/index.html) ----
    private void handleGovDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9662) {
                closeGovPage(false);
            } else if (dialogId == 9660) {
                openGovPage(json);
            } else if (govOpen) {
                hudWebView.evaluateJavascript("window.GovApp && GovApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openGovPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (govOpen && govReady && curUrl != null && curUrl.endsWith("gov/index.html")) {
            hudWebView.evaluateJavascript("window.GovApp && GovApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[gov] ouverture du panneau du gouvernement");
        govOpen = true;
        govReady = false;
        facOpen = false;
        gangOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingGovJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/gov/index.html");
        if (govWatchdog != null) authHandler.removeCallbacks(govWatchdog);
        govWatchdog = () -> {
            if (govOpen && !govReady) {
                Log.e(TAG, "[gov] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeGovPage(true);
            }
        };
        authHandler.postDelayed(govWatchdog, 5000);
    }

    private void closeGovPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = govOpen;
            if (govWatchdog != null) { authHandler.removeCallbacks(govWatchdog); govWatchdog = null; }
            govOpen = false;
            govReady = false;
            pendingGovJson = null;
            String curUrl = hudWebView.getUrl();
            // une autre page a pu s'ouvrir entre-temps : on ne la ferme pas
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("gov/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/govact close");
        });
    }

    private final class SampGovBridge {
        // JS -> serveur : /govact <action> [argument]. Liste blanche d'actions ; le serveur re-verifie
        // faction, grade, distance du citoyen et montants a chaque action.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh":
                        arg = "";
                        break;
                    case "licgive": case "lictake": case "subsidy": case "tax":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    case "announce":
                        arg = o.optString("arg", "").replaceAll("[\\r\\n\\t%\"\\\\{}]", " ").replaceAll("\\s+", " ").trim();
                        if (arg.length() > 100) arg = arg.substring(0, 100);
                        break;
                    default:
                        return;
                }
                sendHudCommand("/govact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "gov action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeGovPage(true);
        }

        @JavascriptInterface public void ready() {
            govReady = true;
            runOnUiThread(() -> { if (govWatchdog != null) { authHandler.removeCallbacks(govWatchdog); govWatchdog = null; } });
            Log.i(TAG, "[gov] page affichee");
        }
    }

    // ---- Propositions (serrer la main, facture, mariage, invitation...) ----
    private com.gta.game.ui.NativeConfirmPanel confirmPanel;

    private static String plain(String s) {
        return s == null ? "" : s.replace("\u0000", "").replaceAll("\\{[0-9A-Fa-f]{6}\\}", "").replaceAll("~[a-z]~", "").trim();
    }

    private static boolean isOffer(String caption, String left, String right) {
        String l = plain(left).toLowerCase(java.util.Locale.ROOT), r = plain(right).toLowerCase(java.util.Locale.ROOT);
        return !plain(caption).startsWith("@") && (r.equals("refuser") || r.equals("non"))
                && (l.equals("accepter") || l.equals("acheter") || l.equals("oui"));
    }

    /** Message du serveur (sans pseudo) qui demande /accepter, /accepterdemande ou /oui. */
    private void offerFromChat(byte[] nickBytes, byte[] textBytes) {
        if ((nickBytes != null && nickBytes.length > 0) || textBytes == null) return;
        String text = plain(decodeSamp(textBytes));
        final String[] cmd = com.gta.game.ui.NativeConfirmPanel.commandsIn(text);
        if (cmd == null) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d{1,3}) ?s\\)").matcher(text);
        int seconds = m.find() ? Integer.parseInt(m.group(1)) : 30;
        String shown = text.replaceAll("(?i)[.,:]?\\s*(tape[sz]? )?/(accepter(demande)?|oui)\\b.*$", "").trim();
        showOffer("Proposition", shown.isEmpty() ? text : shown, seconds,
                () -> sendChatInput(cmd[0]), () -> sendChatInput(cmd[1]));
    }

    private void showOffer(String title, String text, int seconds, Runnable yes, Runnable no) {
        runOnUiThread(() -> {
            if (isFinishing()) return;
            if (confirmPanel == null) {
                confirmPanel = new com.gta.game.ui.NativeConfirmPanel(this);
                addContentView(confirmPanel, new android.view.ViewGroup.LayoutParams(-1, -1));
            }
            confirmPanel.show(title, text, seconds, yes, no);
        });
    }

    // ---- Telephone : evenements du serveur (dialogue 9700 "@phone") ----
    private void handlePhoneDialog(final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (nativePhone != null && nativePhone.isOpen()) {
                nativePhone.onNative(json);
                return;
            }
            String url = hudWebView.getUrl();
            if (phoneReady && url != null && url.contains("phone/index.html")) {
                hudWebView.evaluateJavascript("window.PhoneNet && PhoneNet.onNative(" + JSONObject.quote(json) + ")", null);
                return;
            }
            // telephone ferme : notification sur le HUD (appel entrant avec decrocher / refuser, SMS, CrestPay recu)
            try {
                JSONObject o = new JSONObject(json);
                String ev = o.optString("ev", "");
                JSONObject n = new JSONObject();
                if ("call".equals(ev) && "incoming".equals(o.optString("st"))) {
                    n.put("type", "call"); n.put("status", "incoming");
                    n.put("name", o.optString("name", "")); n.put("from", o.optString("num", ""));
                } else if ("sms".equals(ev)) {
                    n.put("type", "message"); n.put("name", o.optString("name", ""));
                    n.put("from", o.optString("from", "")); n.put("text", o.optString("text", ""));
                } else if ("wave".equals(ev) && "in".equals(o.optString("st"))) {
                    String nm = o.optString("name", "");
                    n.put("type", "bank_txn"); n.put("label", nm.isEmpty() ? o.optString("num", "") : nm); n.put("amount", o.optInt("amount", 0));
                } else {
                    return;
                }
                if (url != null && url.contains("hud/index.html")) {
                    hudWebView.evaluateJavascript("window.HudApp && HudApp.showPhoneNotification && HudApp.showPhoneNotification(" + n + ")", null);
                }
            } catch (Exception e) {
                Log.e(TAG, "phone event", e);
            }
        });
    }

    /** Texte libre du telephone : ni retour a la ligne ni guillemets droits (JSON / SQL du serveur). */
    private static String phoneText(String s, int max) {
        if (s == null) return "";
        String t = s.replaceAll("[\\r\\n\\t]", " ").replace('"', '”').replace('\'', '’').replace('\\', '/')
                .replace('{', '(').replace('}', ')').replaceAll("\\s+", " ").trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private final class SampPhoneBridge {
        // [v21] memoire du telephone (phone/store.js) : copie dans les SharedPreferences
        @JavascriptInterface public void saveStore(String json) {
            if (json == null || json.length() > 400000) return;
            getSharedPreferences("crestwood_phone_store", MODE_PRIVATE).edit().putString("state", json).apply();
        }
        @JavascriptInterface public String loadStore() {
            return getSharedPreferences("crestwood_phone_store", MODE_PRIVATE).getString("state", "");
        }
        // JS -> serveur : /phoneact <action> [arguments]. Le serveur re-verifie (telephone possede, numero, solde...).
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String num = o.optString("num", "").replaceAll("[^0-9]", "");
                if (num.length() > 9) num = num.substring(0, 9);
                String cmd;
                switch (t) {
                    case "sync": case "convs": case "recents": case "accept": case "decline": case "hangup": case "soscancel": case "shopgps":
                        cmd = t;
                        break;
                    case "conv": case "call":
                        if (num.isEmpty()) return;
                        cmd = t + " " + num;
                        break;
                    case "sms": {
                        String text = phoneText(o.optString("text", ""), 96);
                        if (num.isEmpty() || text.isEmpty()) return;
                        cmd = "sms " + num + " " + text;
                        break;
                    }
                    case "addc": {
                        String name = phoneText(o.optString("name", ""), 24);
                        if (num.isEmpty() || name.isEmpty()) return;
                        cmd = "addc " + num + " " + name;
                        break;
                    }
                    case "delc": {
                        String id = o.optString("id", "").replaceAll("[^0-9]", "");
                        if (id.isEmpty() || id.length() > 9) return;
                        cmd = "delc " + id;
                        break;
                    }
                    case "sos": {
                        String svc = o.optString("svc", "").replaceAll("[^a-z]", "");
                        String text = phoneText(o.optString("text", ""), 64);
                        if (svc.isEmpty() || svc.length() > 8 || text.isEmpty()) return;
                        cmd = "sos " + svc + " " + text;
                        break;
                    }
                    case "taxi": {
                        String text = phoneText(o.optString("text", ""), 64);
                        if (text.isEmpty()) return;
                        cmd = "taxi " + text;
                        break;
                    }
                    case "wave": {
                        String amount = o.optString("amount", "").replaceAll("[^0-9]", "");
                        if (num.isEmpty() || amount.isEmpty() || amount.length() > 7) return;
                        cmd = "wave " + num + " " + amount;
                        break;
                    }
                    case "pos": case "ig":
                        cmd = t;
                        break;
                    case "gps":
                        if (!o.has("x") || !o.has("y")) return;
                        cmd = "gps " + o.optInt("x") + " " + o.optInt("y");
                        break;
                    case "uber": {
                        String sub = o.optString("sub", "").replaceAll("[^a-z]", "");
                        String arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9_]", "");
                        if (sub.isEmpty() || sub.length() > 12 || arg.length() > 12) return;
                        cmd = arg.isEmpty() ? "uber " + sub : "uber " + sub + " " + arg;
                        break;
                    }
                    case "camera":
                        openPhoneCamera();
                        return;
                    case "cam": {
                        String m = o.optString("m", "").replaceAll("[^a-z]", "");
                        if (m.isEmpty() || m.length() > 7) return;
                        cmd = "cam " + m;
                        break;
                    }
                    case "close":
                        closeConfig();
                        return;
                    default:
                        return;
                }
                sendHudCommand("/phoneact " + cmd);
            } catch (Exception e) {
                Log.e(TAG, "phone action", e);
            }
        }

        @JavascriptInterface public void ready() {
            phoneReady = true;
            sendHudCommand("/phoneact sync");
        }
    }

    // ---- Menu RP (page assets/rp/index.html) ----
    private void handleRpDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9692) {
                closeRpPage(false);
            } else if (dialogId == 9690) {
                // anti-figeage : si le joueur vient de fermer la page RP, on ignore une reouverture automatique du serveur
                if (!rpOpen && System.currentTimeMillis() - rpClosedAtMs < 2000) {
                    Log.i(TAG, "[rp] reouverture serveur ignoree (page fermee par le joueur)");
                    return;
                }
                openRpPage(json);
            } else if (rpOpen) {
                hudWebView.evaluateJavascript("window.RpApp && RpApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openRpPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (rpOpen && rpReady && curUrl != null && curUrl.endsWith("rp/index.html")) {
            hudWebView.evaluateJavascript("window.RpApp && RpApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (rpOpen && !rpReady && curUrl != null && curUrl.endsWith("rp/index.html")) {
            pendingRpJson = json; // la page charge encore : elle prendra ce JSON a ready()
            return;
        }
        Log.i(TAG, "[rp] ouverture du menu RP");
        rpOpen = true;
        rpReady = false;
        facOpen = false;
        gangOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingRpJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/rp/index.html");
        if (rpWatchdog != null) authHandler.removeCallbacks(rpWatchdog);
        rpWatchdog = () -> {
            if (rpOpen && !rpReady) {
                Log.e(TAG, "[rp] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeRpPage(true);
            }
        };
        authHandler.postDelayed(rpWatchdog, 5000);
    }

    private void closeRpPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = rpOpen;
            rpClosedAtMs = System.currentTimeMillis();
            if (rpWatchdog != null) { authHandler.removeCallbacks(rpWatchdog); rpWatchdog = null; }
            rpOpen = false;
            rpReady = false;
            pendingRpJson = null;
            String curUrl = hudWebView.getUrl();
            // une autre page a pu s'ouvrir entre-temps : on ne la ferme pas
            if (curUrl == null || !curUrl.endsWith("rp/index.html")) {
                if (notifyServer && wasOpen) sendChatInput("/rpact close");
                return;
            }
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/rpact close");
        });
    }

    // ---- Dialogue de PNJ (page assets/npc/index.html) ----
    // La camera du jeu est deja sur le visage du PNJ (serveur) : la page est transparente,
    // seule la bulle de dialogue en bas de l'ecran est dessinee.
    private void handleNpcDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9712) closeNpcPage(false);
            else openNpcPage(json);
        });
    }

    private void openNpcPage(String json) {
        if (hudWebView == null) return;
        if (authOpen || adminOpen) {
            // Le serveur a deja fige le joueur pour ce dialogue : on lui rend la main au lieu de rester silencieux.
            sendHudCommand("/npcact close");
            return;
        }
        String curUrl = hudWebView.getUrl();
        if (npcOpen && curUrl != null && curUrl.endsWith("npc/index.html")) {
            if (npcReady) hudWebView.evaluateJavascript("window.NpcApp && NpcApp.open(" + JSONObject.quote(json) + ")", null);
            else pendingNpcJson = json;
            return;
        }
        Log.i(TAG, "[npc] ouverture du dialogue");
        npcOpen = true;
        npcReady = false;
        pendingNpcJson = json;
        configOpen = true;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/npc/index.html");
        // Securite : si la page ne s'affiche pas, on rend la main au joueur (sinon il resterait fige).
        authHandler.postDelayed(() -> {
            if (npcOpen && !npcReady) {
                Log.e(TAG, "[npc] la page ne s'est pas affichee a temps -> fermeture");
                closeNpcPage(true);
            }
        }, 5000);
    }

    private void closeNpcPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = npcOpen;
            npcOpen = false;
            npcReady = false;
            pendingNpcJson = null;
            String curUrl = hudWebView.getUrl();
            if (curUrl != null && curUrl.endsWith("npc/index.html")) {
                configOpen = false;
                hudWebView.setFullscreenPage(false);
                hudWebView.setPhonePage(false);
                hudWebView.setVisibility(View.VISIBLE);
                navigate("file:///android_asset/hud/index.html");
            }
            if (notifyServer && wasOpen) sendHudCommand("/npcact close");
        });
    }

    private final class SampNpcBridge {
        // JS -> serveur : /npcact <choix>. Le serveur re-verifie tout (distance, argent...).
        @JavascriptInterface public void choose(String id) {
            String c = id == null ? "" : id.replaceAll("[^a-z0-9_]", "");
            if (c.isEmpty() || c.length() > 16) c = "cancel";
            final String cmd = "/npcact " + c;
            runOnUiThread(() -> {
                // la page se ferme tout de suite ; le serveur rend la camera et peut en rouvrir une autre
                npcOpen = false;
                npcReady = false;
                String curUrl = hudWebView == null ? null : hudWebView.getUrl();
                if (hudWebView != null && curUrl != null && curUrl.endsWith("npc/index.html")) {
                    configOpen = false;
                    hudWebView.setFullscreenPage(false);
                    navigate("file:///android_asset/hud/index.html");
                }
                sendHudCommand(cmd);
            });
        }

        @JavascriptInterface public void close() {
            closeNpcPage(true);
        }

        @JavascriptInterface public void ready() {
            npcReady = true;
            final String pend = pendingNpcJson;
            pendingNpcJson = null;
            runOnUiThread(() -> {
                if (pend != null && hudWebView != null) hudWebView.evaluateJavascript("window.NpcApp && NpcApp.open(" + JSONObject.quote(pend) + ")", null);
            });
        }
    }

    // ---- Choix du lieu d'apparition (page assets/spawn/index.html) ----
    private void handleSpawnDialog() {
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (spawnOpen) return;
            if (authOpen || adminOpen) {
                // la page de connexion se ferme juste a ce moment : on reessaie un peu plus tard
                if (spawnTries++ < 12) {
                    authHandler.postDelayed(this::handleSpawnDialog, 600);
                } else {
                    spawnTries = 0;
                    sendHudCommand("/spawnpick 3");
                }
                return;
            }
            spawnTries = 0;
            Log.i(TAG, "[spawn] ouverture du choix de lieu");
            spawnOpen = true;
            spawnReady = false;
            configOpen = true;
            hudWebView.setWheelOpen(false);
            hudWebView.setPhonePage(false);
            hudWebView.setFullscreenPage(true);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/spawn/index.html");
            // Securite : si la page ne s'affiche pas, on choisit l'aeroport (sinon le joueur resterait bloque).
            authHandler.postDelayed(() -> {
                if (spawnOpen && !spawnReady) {
                    Log.e(TAG, "[spawn] la page ne s'est pas affichee a temps -> aeroport");
                    closeSpawnPage(3);
                }
            }, 5000);
        });
    }

    private void closeSpawnPage(final int pick) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = spawnOpen;
            spawnOpen = false;
            spawnReady = false;
            String curUrl = hudWebView.getUrl();
            if (wasOpen || (curUrl != null && curUrl.endsWith("spawn/index.html"))) {
                configOpen = false;
                hudWebView.setFullscreenPage(false);
                hudWebView.setPhonePage(false);
                hudWebView.setVisibility(View.VISIBLE);
                navigate("file:///android_asset/hud/index.html");
            }
            if (wasOpen) sendHudCommand("/spawnpick " + pick);
        });
    }

    private void capturePortrait(final String name) {
        runOnUiThread(() -> {
            View gv = findViewById(R.id.viewGame);
            if (!(gv instanceof android.view.SurfaceView) || gv.getHeight() <= 0) return;
            android.view.SurfaceView game = (android.view.SurfaceView) gv;
            android.graphics.Rect f = game.getHolder().getSurfaceFrame();
            int h = f.height(), w = Math.min(f.width(), Math.round(h * 0.6f)), x = (f.width() - w) / 2;
            if (w <= 0) return;
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(480, 800, android.graphics.Bitmap.Config.ARGB_8888);
            try {
                android.view.PixelCopy.request(game, new android.graphics.Rect(x, 0, x + w, h), bmp, result -> {
                    if (result != android.view.PixelCopy.SUCCESS) return;
                    try (java.io.FileOutputStream out = openFileOutput("portrait.jpg", MODE_PRIVATE)) {
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out);
                        getSharedPreferences("portrait", MODE_PRIVATE).edit().putString("name", name).apply();
                    } catch (java.io.IOException e) { Log.w(TAG, "[portrait] " + e); }
                }, new android.os.Handler(android.os.Looper.getMainLooper()));
            } catch (Throwable t) { Log.w(TAG, "[portrait] " + t); }
        });
    }

    private final class SampSpawnBridge {
        @JavascriptInterface public String portraitName() {
            return getSharedPreferences("portrait", MODE_PRIVATE).getString("name", "");
        }
        @JavascriptInterface public String portrait() {
            try (java.io.FileInputStream in = openFileInput("portrait.jpg")) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                return "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
            } catch (java.io.IOException e) { return ""; }
        }
        @JavascriptInterface public void choose(int n) {
            closeSpawnPage(n < 0 || n > 4 ? 3 : n);
        }
        @JavascriptInterface public void ready() {
            spawnReady = true;
            runOnUiThread(() -> {
                if (hudWebView != null) hudWebView.evaluateJavascript("window.SpawnApp && SpawnApp.open(" + JSONObject.quote(cwSpawnJson) + ")", null);
            });
        }
    }

    private final class SampRpBridge {
        // JS -> serveur : /rpact <action> [argument]. Liste blanche d'actions ; le serveur re-verifie tout
        // (distance, argent, faction, service...).
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg;
                switch (t) {
                    case "refresh": case "animstop": case "soscancel": case "descoff":
                        arg = "";
                        break;
                    case "view": case "anim":
                        arg = o.optString("arg", "").replaceAll("[^a-z0-9]", "");
                        if (arg.length() > 12) arg = arg.substring(0, 12);
                        break;
                    case "pay":
                        arg = o.optString("arg", "").replaceAll("[^a-z0-9 ]", "").trim();
                        if (arg.length() > 20) arg = arg.substring(0, 20);
                        break;
                    case "refuse": case "cancel": case "addel": case "sostake": case "sosdone": case "fight":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    case "lawbackup": case "lawbackupend": case "lawbarrier": case "lawbarrierdel":
                        arg = "";
                        break;
                    case "lawclear": case "lawgps": case "lawnotedel":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    case "lawwanted": case "lawnote": case "lawalert":
                        // centrale des forces de l'ordre : texte libre nettoye (le serveur re-verifie la faction)
                        arg = o.optString("arg", "").replaceAll("[\\r\\n\\t%\"\\\\{}']", " ").replaceAll("\\s+", " ").trim();
                        if (arg.length() > 100) arg = arg.substring(0, 100);
                        break;
                    case "promouse": case "promoadd": case "promodel":
                        // codes promo : lettres, chiffres, _ et espaces seulement
                        arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9_ ]", "").replaceAll("\\s+", " ").trim();
                        if (arg.length() > 60) arg = arg.substring(0, 60);
                        break;
                    case "bill": case "ad": case "sos": case "desc":
                        arg = o.optString("arg", "").replaceAll("[\\r\\n\\t%\"\\\\{}']", " ").replaceAll("\\s+", " ").trim();
                        if (arg.length() > 100) arg = arg.substring(0, 100);
                        break;
                    case "go":
                        arg = o.optString("arg", "").replaceAll("[^a-z]", "");
                        if (arg.length() > 8) arg = arg.substring(0, 8);
                        // Raccourcis geres par l'application (pas besoin du serveur)
                        if (arg.equals("map") || arg.equals("phone") || arg.equals("settings")) {
                            final String local = arg;
                            runOnUiThread(() -> {
                                closeRpPage(true);
                                if (local.equals("map")) openInteractionPage("map/index.html");
                                else if (local.equals("phone")) openPhonePage();
                                else openConfig();
                            });
                            return;
                        }
                        if (arg.equals("report")) {
                            runOnUiThread(() -> { rpOpen = false; openReportPage("{\"loading\":1}"); sendHudCommand("/repact open"); sendHudCommand("/rpact close"); });
                            return;
                        }
                        // l'autre page va s'ouvrir : on libere la page RP sans recharger le HUD
                        runOnUiThread(() -> { rpOpen = false; rpReady = false; });
                        break;
                    default:
                        return;
                }
                sendHudCommand("/rpact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "rp action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeRpPage(true);
        }

        @JavascriptInterface public void ready() {
            rpReady = true;
            final String pend = pendingRpJson;
            pendingRpJson = null;
            runOnUiThread(() -> {
                if (rpWatchdog != null) { authHandler.removeCallbacks(rpWatchdog); rpWatchdog = null; }
                if (pend != null && hudWebView != null) hudWebView.evaluateJavascript("window.RpApp && RpApp.openFromNative(" + JSONObject.quote(pend) + ")", null);
            });
            Log.i(TAG, "[rp] page affichee");
        }
    }

    // ---- Panneau de faction (page assets/faction/index.html) ----
    private void handleFacDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9682) {
                closeFacPage(false);
            } else if (dialogId == 9680) {
                openFacPage(json);
            } else if (facOpen) {
                hudWebView.evaluateJavascript("window.FacApp && FacApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openFacPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (facOpen && facReady && curUrl != null && curUrl.endsWith("faction/index.html")) {
            hudWebView.evaluateJavascript("window.FacApp && FacApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[faction] ouverture du panneau de faction");
        facOpen = true;
        facReady = false;
        gangOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingFacJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/faction/index.html");
        if (facWatchdog != null) authHandler.removeCallbacks(facWatchdog);
        facWatchdog = () -> {
            if (facOpen && !facReady) {
                Log.e(TAG, "[faction] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeFacPage(true);
            }
        };
        authHandler.postDelayed(facWatchdog, 5000);
    }

    private void closeFacPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = facOpen;
            if (facWatchdog != null) { authHandler.removeCallbacks(facWatchdog); facWatchdog = null; }
            facOpen = false;
            facReady = false;
            pendingFacJson = null;
            String curUrl = hudWebView.getUrl();
            // une autre page a pu s'ouvrir entre-temps : on ne la ferme pas
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("faction/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/facact close");
        });
    }

    private final class SampFactionBridge {
        // JS -> serveur : /facact <action> [argument]. Liste blanche d'actions ; le serveur re-verifie
        // faction, grade, distance du citoyen et montants a chaque action.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh":
                        arg = "";
                        break;
                    case "view":
                        arg = o.optString("arg", "").replaceAll("[^a-z]", "");
                        if (arg.length() > 8) arg = arg.substring(0, 8);
                        break;
                    case "deposit": case "withdraw": case "evdel":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    case "promote": case "demote": case "kick":
                        arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9_\\[\\].$@=()]", "");
                        if (arg.length() > 24) arg = arg.substring(0, 24);
                        break;
                    case "evadd":
                        arg = o.optString("arg", "").replaceAll("[\\r\\n\\t%\"\\\\{}']", " ").replaceAll("\\s+", " ").trim();
                        if (arg.length() > 70) arg = arg.substring(0, 70);
                        break;
                    default:
                        return;
                }
                sendHudCommand("/facact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "faction action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeFacPage(true);
        }

        @JavascriptInterface public void ready() {
            facReady = true;
            runOnUiThread(() -> { if (facWatchdog != null) { authHandler.removeCallbacks(facWatchdog); facWatchdog = null; } });
            Log.i(TAG, "[faction] page affichee");
        }
    }

    // ---- Immobilier : maisons des joueurs (page assets/house/index.html) ----
    private void handleHouseDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9732) {
                closeHousePage(false);
            } else if (dialogId == 9730) {
                openHousePage(json);
            } else if (houseOpen) {
                hudWebView.evaluateJavascript("window.HouseApp && HouseApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openHousePage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (houseOpen && houseReady && curUrl != null && curUrl.endsWith("house/index.html")) {
            hudWebView.evaluateJavascript("window.HouseApp && HouseApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (houseOpen && !houseReady && curUrl != null && curUrl.endsWith("house/index.html")) {
            pendingHouseJson = json;
            return;
        }
        Log.i(TAG, "[house] ouverture de la page");
        houseOpen = true;
        houseReady = false;
        facOpen = false;
        gangOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingHouseJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/house/index.html");
        if (houseWatchdog != null) authHandler.removeCallbacks(houseWatchdog);
        houseWatchdog = () -> {
            if (houseOpen && !houseReady) {
                Log.e(TAG, "[house] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeHousePage(true);
            }
        };
        authHandler.postDelayed(houseWatchdog, 5000);
    }

    private void closeHousePage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = houseOpen;
            if (houseWatchdog != null) { authHandler.removeCallbacks(houseWatchdog); houseWatchdog = null; }
            houseOpen = false;
            houseReady = false;
            pendingHouseJson = null;
            String curUrl = hudWebView.getUrl();
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("house/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/houseact close");
        });
    }

    private final class SampHouseBridge {
        // JS -> serveur : /houseact <action> [argument]. Liste blanche ; le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh": case "buy": case "sell": case "lock": case "enter":
                        arg = "";
                        break;
                    case "view":
                        arg = o.optString("arg", "").replaceAll("[^a-z]", "");
                        if (arg.length() > 10) arg = arg.substring(0, 10);
                        break;
                    case "gps": case "deposit": case "withdraw": case "bid":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    default:
                        return;
                }
                sendHudCommand("/houseact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "house action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeHousePage(true);
        }

        @JavascriptInterface public void ready() {
            houseReady = true;
            final String pend = pendingHouseJson;
            runOnUiThread(() -> {
                if (houseWatchdog != null) { authHandler.removeCallbacks(houseWatchdog); houseWatchdog = null; }
                if (pend != null && hudWebView != null) {
                    pendingHouseJson = null;
                    hudWebView.evaluateJavascript("window.HouseApp && HouseApp.openFromNative(" + JSONObject.quote(pend) + ")", null);
                }
            });
            Log.i(TAG, "[house] page affichee");
        }
    }

    // ---- Peche (page assets/fish/index.html) ----
    private void handleFishDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9742) {
                closeFishPage(false);
            } else if (dialogId == 9740) {
                openFishPage(json);
            } else if (fishOpen) {
                hudWebView.evaluateJavascript("window.FishApp && FishApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openFishPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (fishOpen && fishReady && curUrl != null && curUrl.endsWith("fish/index.html")) {
            hudWebView.evaluateJavascript("window.FishApp && FishApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (fishOpen && !fishReady && curUrl != null && curUrl.endsWith("fish/index.html")) {
            pendingFishJson = json;
            return;
        }
        Log.i(TAG, "[fish] ouverture de la page");
        fishOpen = true;
        fishReady = false;
        facOpen = false;
        gangOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingFishJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/fish/index.html");
        if (fishWatchdog != null) authHandler.removeCallbacks(fishWatchdog);
        fishWatchdog = () -> {
            if (fishOpen && !fishReady) {
                Log.e(TAG, "[fish] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeFishPage(true);
            }
        };
        authHandler.postDelayed(fishWatchdog, 5000);
    }

    private void closeFishPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = fishOpen;
            if (fishWatchdog != null) { authHandler.removeCallbacks(fishWatchdog); fishWatchdog = null; }
            fishOpen = false;
            fishReady = false;
            pendingFishJson = null;
            String curUrl = hudWebView.getUrl();
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("fish/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/fishact close");
        });
    }

    private final class SampFishBridge {
        // JS -> serveur : /fishact <action> [argument]. Liste blanche ; le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh": case "buyrod": case "cast": case "cancel": case "sell":
                        arg = "";
                        break;
                    case "hook":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 9) arg = arg.substring(0, 9);
                        break;
                    default:
                        return;
                }
                sendHudCommand("/fishact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "fish action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeFishPage(true);
        }

        @JavascriptInterface public void ready() {
            fishReady = true;
            final String pend = pendingFishJson;
            runOnUiThread(() -> {
                if (fishWatchdog != null) { authHandler.removeCallbacks(fishWatchdog); fishWatchdog = null; }
                if (pend != null && hudWebView != null) {
                    pendingFishJson = null;
                    hudWebView.evaluateJavascript("window.FishApp && FishApp.openFromNative(" + JSONObject.quote(pend) + ")", null);
                }
            });
            Log.i(TAG, "[fish] page affichee");
        }
    }

    // ---- Tablette job (NativeJobTablet) ----
    private NativeJobTablet ensureNativeTablet() {
        if (nativeTablet != null) return nativeTablet;
        android.view.ViewGroup parent = hudParent;
        if (parent == null && hudMain != null && hudMain.getParent() instanceof android.view.ViewGroup) parent = (android.view.ViewGroup) hudMain.getParent();
        if (parent == null) return null;
        nativeTablet = new NativeJobTablet(this, new NativeJobTablet.Callback() {
            @Override public void onAction(String cmd) {
                if (cmd == null || !cmd.matches("[a-z]{3,8}( [0-9]{1,7})?")) return;
                sendHudCommand("/tabact " + cmd);
            }
            @Override public void onClose() { closeNativeTablet(true); }
        });
        parent.addView(nativeTablet, fullScreenParams());
        nativeTablet.setElevation(dp(33));
        return nativeTablet;
    }

    private void closeNativeTablet(boolean notifyServer) {
        if (nativeTablet == null || !nativeTablet.isOpen()) return;
        nativeTablet.close();
        configOpen = false;
        if (hudMain != null) hudMain.setVisibility(View.VISIBLE);
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.VISIBLE);
        if (notifyServer) sendHudCommand("/tabact close");
    }

    private void handleTabletDialog(final int dialogId, final String raw) {
        int js = raw.indexOf('{'), je = raw.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? raw.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (isFinishing()) return;
            if (dialogId == 9892) { closeNativeTablet(false); return; }
            NativeJobTablet t = null;
            try { t = ensureNativeTablet(); } catch (Throwable e) { Log.e(TAG, "[tablet] panneau natif : " + e.getMessage()); }
            if (t == null) return;
            if (dialogId == 9891 && t.isOpen()) { t.update(json); return; }
            if (authOpen || adminOpen) return;
            configOpen = true;
            if (hudMain != null) hudMain.setVisibility(View.INVISIBLE);
            if (cwTopBanner != null) cwTopBanner.setVisibility(View.GONE);
            t.open(json);
            t.bringToFront();
        });
    }

    // ---- Etat civil : carte nationale d'identite (formulaire natif + signature) ----
    private NativeIdPanel ensureNativeId() {
        if (nativeId != null) return nativeId;
        android.view.ViewGroup parent = hudParent;
        if (parent == null && hudMain != null && hudMain.getParent() instanceof android.view.ViewGroup) parent = (android.view.ViewGroup) hudMain.getParent();
        if (parent == null) return null;
        nativeId = new NativeIdPanel(this, new NativeIdPanel.Callback() {
            @Override public void onSubmit(int age, String origin) {
                String ori = origin == null ? "" : origin.replaceAll("[^A-Za-z0-9_\\-]", "");
                if (ori.length() < 2) return;
                if (ori.length() > 24) ori = ori.substring(0, 24);
                sendHudCommand("/idsign " + Math.max(16, Math.min(90, age)) + " " + ori);
                closeNativeId();
            }
            @Override public void onClose() { closeNativeId(); }
        });
        parent.addView(nativeId, fullScreenParams());
        nativeId.setElevation(dp(34));
        return nativeId;
    }

    private void closeNativeId() {
        if (nativeId == null || !nativeId.isOpen()) return;
        nativeId.close();
        configOpen = false;
        if (hudMain != null) hudMain.setVisibility(View.VISIBLE);
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.VISIBLE);
    }

    private void handleIdForm(final String raw) {
        int js = raw.indexOf('{'), je = raw.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? raw.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (isFinishing() || authOpen || adminOpen) return;
            NativeIdPanel p = null;
            try { p = ensureNativeId(); } catch (Throwable t) { Log.e(TAG, "[idform] panneau natif : " + t.getMessage()); }
            if (p == null) return;
            configOpen = true;
            if (hudMain != null) hudMain.setVisibility(View.INVISIBLE);
            if (cwTopBanner != null) cwTopBanner.setVisibility(View.GONE);
            p.open(json);
            p.bringToFront();
        });
    }

    // ---- Garage (page assets/garage/index.html) ----
    /** Cree (une fois) le garage natif, au-dessus du HUD. */
    private static final boolean USE_NATIVE_GARAGE = false;
    private NativeGaragePanel ensureNativeGarage() {
        if (nativeGarage != null) return nativeGarage;
        android.view.ViewGroup parent = hudParent;
        if (parent == null && hudMain != null && hudMain.getParent() instanceof android.view.ViewGroup) parent = (android.view.ViewGroup) hudMain.getParent();
        if (parent == null) return null;
        nativeGarage = new NativeGaragePanel(this, new NativeGaragePanel.Callback() {
            @Override public void onPreviews(String slots) {
                try { setVehiclePreviews(slots); } catch (Throwable t) { Log.w(TAG, "apercus 3D indisponibles", t); }
            }
            @Override public void onAction(String command) {
                // liste blanche : action [id] [mot] [nombre] ; le serveur re-verifie tout
                if (command == null || !command.matches("[a-z]{2,10}( [0-9]{1,9})?( [A-Za-z0-9_\\-]{1,16})?( [0-9]{1,9})?")) return;
                sendHudCommand("/garact " + command);
            }
            @Override public void onClose() { closeNativeGarage(true); }
        });
        parent.addView(nativeGarage, fullScreenParams());
        nativeGarage.setElevation(dp(32));
        return nativeGarage;
    }

    private void closeNativeGarage(boolean notifyServer) {
        if (nativeGarage == null || !nativeGarage.isOpen()) return;
        nativeGarage.close();
        garageOpen = false;
        configOpen = false;
        if (hudMain != null) hudMain.setVisibility(View.VISIBLE);
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.VISIBLE);
        if (notifyServer) sendHudCommand("/garact close");
    }

    private void handleGarageDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (isFinishing()) return;
            // [natif] GARAGE PRO : panneau Android, la page HTML ne sert plus que de secours
            NativeGaragePanel ng = null;
            // [v21] nouveau garage HTML (assets/garage) : le panneau natif reste en secours (USE_NATIVE_GARAGE)
            if (USE_NATIVE_GARAGE) { try { ng = ensureNativeGarage(); } catch (Throwable t) { Log.e(TAG, "[garage] panneau natif : " + t.getMessage()); } }
            if (ng != null) {
                if (dialogId == 9752) { closeNativeGarage(false); return; }
                if (dialogId == 9750 || !ng.isOpen()) {
                    if (dialogId != 9750) return;
                    if (authOpen || adminOpen) return;
                    garageOpen = true;
                    configOpen = true;
                    if (hudMain != null) hudMain.setVisibility(View.INVISIBLE);
                    if (cwTopBanner != null) cwTopBanner.setVisibility(View.GONE);
                    ng.bringToFront();
                    ng.open(json);
                } else {
                    ng.update(json);
                }
                return;
            }
            if (hudWebView == null) return;
            if (dialogId == 9752) {
                closeGaragePage(false);
            } else if (dialogId == 9750) {
                openGaragePage(json);
            } else if (garageOpen) {
                hudWebView.evaluateJavascript("window.GarageApp && GarageApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openGaragePage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (garageOpen && garageReady && curUrl != null && curUrl.endsWith("garage/index.html")) {
            hudWebView.evaluateJavascript("window.GarageApp && GarageApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (garageOpen && !garageReady && curUrl != null && curUrl.endsWith("garage/index.html")) {
            pendingGarageJson = json;
            return;
        }
        Log.i(TAG, "[garage] ouverture de la page");
        garageOpen = true;
        garageReady = false;
        fishOpen = false;
        facOpen = false;
        gangOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingGarageJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/garage/index.html");
        if (garageWatchdog != null) authHandler.removeCallbacks(garageWatchdog);
        garageWatchdog = () -> {
            if (garageOpen && !garageReady) {
                Log.e(TAG, "[garage] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeGaragePage(true);
            }
        };
        authHandler.postDelayed(garageWatchdog, 5000);
    }

    private void closeGaragePage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (nativeGarage != null && nativeGarage.isOpen()) { closeNativeGarage(notifyServer); return; }
            if (hudWebView == null) return;
            boolean wasOpen = garageOpen;
            if (garageWatchdog != null) { authHandler.removeCallbacks(garageWatchdog); garageWatchdog = null; }
            garageOpen = false;
            garageReady = false;
            pendingGarageJson = null;
            String curUrl = hudWebView.getUrl();
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("garage/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/garact close");
        });
    }

    private final class SampGarageBridge {
        // [v21] toutes les actions du garage : "action [id] [mot] [nombre]" (meme liste blanche que le panneau natif)
        @JavascriptInterface public void cmd(String command) {
            if (command == null) return;
            final String c = command.trim();
            if (!c.matches("[a-z]{2,10}( [0-9]{1,9})?( [A-Za-z0-9_\\-]{1,16})?( [0-9]{1,9})?")) return;
            sendHudCommand("/garact " + c);
        }
        // JS -> serveur : /garact <action> [argument]. Liste blanche ; le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh":
                        arg = "";
                        break;
                    case "take": case "store": case "sell": case "gps":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.isEmpty() || arg.length() > 9) return;
                        break;
                    default:
                        return;
                }
                sendHudCommand("/garact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "garage action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeGaragePage(true);
        }

        @JavascriptInterface public void ready() {
            garageReady = true;
            final String pend = pendingGarageJson;
            runOnUiThread(() -> {
                if (garageWatchdog != null) { authHandler.removeCallbacks(garageWatchdog); garageWatchdog = null; }
                if (pend != null && hudWebView != null) {
                    pendingGarageJson = null;
                    hudWebView.evaluateJavascript("window.GarageApp && GarageApp.openFromNative(" + JSONObject.quote(pend) + ")", null);
                }
            });
            Log.i(TAG, "[garage] page affichee");
        }
    }

    // ---- Marqueurs 3D flottants (dessines par le moteur : game/WorldMarkers.cpp) ----
    private final StringBuilder worldMarkersAll = new StringBuilder();

    private void handleWorldMarkers(final String rawJson, final boolean append) {
        try {
            String raw = rawJson == null ? "[]" : rawJson.trim();
            int i = raw.indexOf('[');
            int j = raw.lastIndexOf(']');
            org.json.JSONArray arr = new org.json.JSONArray(i >= 0 && j > i ? raw.substring(i, j + 1) : "[]");
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < arr.length() && k < 512; k++) {
                JSONObject m = arr.optJSONObject(k);
                if (m == null) continue;
                String label = m.optString("n", "").replaceAll("[,;\\r\\n]", " ");
                if (label.length() > 30) label = label.substring(0, 30);
                sb.append(m.optInt("t", 0)).append(',')
                  .append((float) m.optDouble("x", 0)).append(',')
                  .append((float) m.optDouble("y", 0)).append(',')
                  .append((float) m.optDouble("z", 0)).append(',')
                  .append(label).append(';');
            }
            synchronized (worldMarkersAll) {
                if (!append) worldMarkersAll.setLength(0);
                worldMarkersAll.append(sb);
                setWorldMarkers(worldMarkersAll.toString());
            }
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "setWorldMarkers indisponible : " + e.getMessage());
        } catch (Exception e) {
            Log.e(TAG, "marqueurs 3D", e);
        }
    }

    // ---- Gangs + guerre des territoires (page assets/gang/index.html) ----
    private void handleGangDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9722) {
                closeGangPage(false);
            } else if (dialogId == 9720) {
                openGangPage(json);
            } else if (gangOpen) {
                hudWebView.evaluateJavascript("window.GangApp && GangApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openGangPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        String curUrl = hudWebView.getUrl();
        if (gangOpen && gangReady && curUrl != null && curUrl.endsWith("gang/index.html")) {
            hudWebView.evaluateJavascript("window.GangApp && GangApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        if (gangOpen && !gangReady && curUrl != null && curUrl.endsWith("gang/index.html")) {
            pendingGangJson = json; // la page charge encore
            return;
        }
        Log.i(TAG, "[gang] ouverture du panneau des gangs");
        gangOpen = true;
        gangReady = false;
        facOpen = false;
        govOpen = false;
        uiOpen = false;
        shopOpen = false;
        jobOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingGangJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/gang/index.html");
        if (gangWatchdog != null) authHandler.removeCallbacks(gangWatchdog);
        gangWatchdog = () -> {
            if (gangOpen && !gangReady) {
                Log.e(TAG, "[gang] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeGangPage(true);
            }
        };
        authHandler.postDelayed(gangWatchdog, 5000);
    }

    private void closeGangPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = gangOpen;
            if (gangWatchdog != null) { authHandler.removeCallbacks(gangWatchdog); gangWatchdog = null; }
            gangOpen = false;
            gangReady = false;
            pendingGangJson = null;
            String curUrl = hudWebView.getUrl();
            // une autre page a pu s'ouvrir entre-temps : on ne la ferme pas
            if (!wasOpen && (curUrl == null || !curUrl.endsWith("gang/index.html"))) return;
            configOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/gangact close");
        });
    }

    private final class SampGangBridge {
        // JS -> serveur : /gangact <action> [argument]. Liste blanche ; le serveur re-verifie gang, grade et position.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                String arg;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                switch (t) {
                    case "refresh": case "quit":
                        arg = "";
                        break;
                    case "gps": case "attack": case "hq": case "invite":
                        arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                        if (arg.length() > 4) arg = arg.substring(0, 4);
                        break;
                    case "promote": case "demote": case "kick":
                        arg = o.optString("arg", "").replaceAll("[^A-Za-z0-9_\\[\\].$@=()]", "");
                        if (arg.length() > 24) arg = arg.substring(0, 24);
                        if (arg.isEmpty()) return;
                        break;
                    default:
                        return;
                }
                sendHudCommand("/gangact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "gang action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeGangPage(true);
        }

        @JavascriptInterface public void ready() {
            gangReady = true;
            final String pend = pendingGangJson;
            runOnUiThread(() -> {
                if (gangWatchdog != null) { authHandler.removeCallbacks(gangWatchdog); gangWatchdog = null; }
                if (pend != null && hudWebView != null) {
                    pendingGangJson = null;
                    hudWebView.evaluateJavascript("window.GangApp && GangApp.openFromNative(" + JSONObject.quote(pend) + ")", null);
                }
            });
            Log.i(TAG, "[gang] page affichee");
        }
    }

    // ---- Emplois : contrat de travail + agence (page assets/job/index.html) ----
    private void handleJobDialog(final int dialogId, final String rawJson) {
        final String json = extractJson(rawJson);
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9602) {
                closeJobPage(false);
            } else if (dialogId == 9600) {
                openJobPage(json);
            } else if (jobOpen) {
                hudWebView.evaluateJavascript("window.JobApp && JobApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openJobPage(String json) {
        if (hudWebView == null || authOpen || adminOpen) return;
        if (jobOpen && jobReady) {
            hudWebView.evaluateJavascript("window.JobApp && JobApp.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[job] ouverture du contrat / de l'agence");
        jobOpen = true;
        jobReady = false;
        shopOpen = false;
        lockerOpen = false;
        hideLockerPanel();
        policeOpen = false;
        configOpen = true;
        invOpen = false;
        bankOpen = false;
        pharmacyOpen = false;
        pendingJobJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/job/index.html");
        if (jobWatchdog != null) authHandler.removeCallbacks(jobWatchdog);
        jobWatchdog = () -> {
            if (jobOpen && !jobReady) {
                Log.e(TAG, "[job] la page ne s'est pas affichee a temps -> fermeture de secours");
                closeJobPage(true);
            }
        };
        authHandler.postDelayed(jobWatchdog, 5000);
    }

    private void closeJobPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = jobOpen;
            if (jobWatchdog != null) { authHandler.removeCallbacks(jobWatchdog); jobWatchdog = null; }
            jobOpen = false;
            jobReady = false;
            configOpen = false;
            pendingJobJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/jobact close");
        });
    }

    private final class SampJobBridge {
        // JS -> serveur : /jobact <sign|start|stop|resign|gps|list|refresh> [id]. Le serveur re-verifie tout.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (!t.equals("sign") && !t.equals("start") && !t.equals("stop") && !t.equals("resign")
                        && !t.equals("gps") && !t.equals("list") && !t.equals("refresh")) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = o.optString("arg", "").replaceAll("[^0-9]", "");
                if (arg.length() > 3) arg = arg.substring(0, 3);
                sendHudCommand("/jobact " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "job action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeJobPage(true);
        }

        @JavascriptInterface public void ready() {
            jobReady = true;
            Log.i(TAG, "[job] page affichee");
        }
    }

    // ---- Vestiaire de faction (page assets/locker/index.html) ----
    private void handleLockerDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) return;
            if (dialogId == 9562) {            // fermeture demandee par le serveur
                closeLockerPage(false);
            } else if (dialogId == 9560) {     // ouverture (icone de main "Vestiaire" ou /vestiaire)
                openLockerPage(json);
            } else if (lockerOpen) {           // 9561 : mise a jour (tenue, message)
                openLockerPage(json);
            }
        });
    }

    private com.gta.game.ui.NativeLockerPanel lockerPanel;

    private void openLockerPage(String json) {
        if (authOpen || adminOpen) return;
        if (lockerPanel == null) {
            lockerPanel = new com.gta.game.ui.NativeLockerPanel(this, new com.gta.game.ui.NativeLockerPanel.Callback() {
                @Override public void onAction(String type, String arg) {
                    sendHudCommand("/lockeract " + type + (arg.isEmpty() ? "" : " " + arg));
                }
                @Override public void onClose() { closeLockerPage(true); }
            });
            addContentView(lockerPanel, new android.view.ViewGroup.LayoutParams(-1, -1));
        }
        lockerOpen = lockerPanel.open(json);
        if (lockerOpen) lockerPanel.bringToFront();
    }

    private void hideLockerPanel() {
        if (lockerPanel != null) lockerPanel.close();
    }

    private void closeLockerPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            boolean wasOpen = lockerOpen;
            lockerOpen = false;
            hideLockerPanel();
            if (notifyServer && wasOpen) sendChatInput("/lockeract close");
        });
    }

    private final class SampLockerBridge {
        // JS -> serveur : /lockeract <wear|civil|refresh> [femme ceinture gilet casquette]. Le serveur re-verifie faction et distance.
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z]", "");
                if (!t.equals("wear") && !t.equals("civil") && !t.equals("refresh") && !t.equals("gear")) return;   // [v24] gear = armurerie
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String arg = t.equals("gear") ? o.optString("arg", "").replaceAll("[^a-z]", "")
                                              : o.optString("arg", "").replaceAll("[^0-9 ]", "").trim();
                if (arg.length() > 12) arg = arg.substring(0, 12);
                sendHudCommand("/lockeract " + t + (arg.isEmpty() ? "" : " " + arg));
            } catch (Exception e) {
                Log.e(TAG, "locker action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeLockerPage(true);
        }

        @JavascriptInterface public void ready() {
            lockerReady = true;
            Log.i(TAG, "[locker] page affichee");
        }
    }

    // ---- Connexion (page assets/login/index.html) ----
    private void handleAuthDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        // Le serveur parle : l'ecran de chargement ne doit plus masquer la page de connexion
        loadingClosedByGame = true;
        hideLoadingScreen();
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) {
                Log.e(TAG, "[auth] WebView indisponible, ouverture impossible");
                return;
            }
            if (dialogId == 9522) {            // fermeture demandee par le serveur (connexion reussie)
                closeAuthPage();
            } else if (dialogId == 9520) {     // ouverture
                openAuthPage(json);
            } else if (authOpen) {             // 9521 : reponse (succes / erreur / changement d'onglet)
                hudWebView.evaluateJavascript("window.DXAuth && DXAuth.handleResponse(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openAuthPage(String json) {
        if (hudWebView == null) return;
        if (authOpen && authReady) {
            // deja affichee : on reapplique seulement l'onglet / le pseudo
            hudWebView.evaluateJavascript("window.DXAuth && DXAuth.openFromNative(" + JSONObject.quote(json) + ")", null);
            return;
        }
        Log.i(TAG, "[auth] ouverture de la page de connexion");
        authOpen = true;
        authReady = false;
        configOpen = true;
        bankOpen = false;
        pharmacyOpen = false;
        pendingAuthJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/login/index.html");

        // Garde-fou : si la page ne s affiche pas en 6 s, on la ferme pour ne pas laisser un ecran vide
        // (le serveur peut la rouvrir : voir Auth_OnRequestClass).
        cancelAuthWatchdog();
        authWatchdog = () -> {
            if (authOpen && !authReady) {
                Log.e(TAG, "[auth] la page ne s'est pas affichee a temps -> fermeture de secours");
                Toast.makeText(SAMP.this, "Ecran de connexion indisponible, reessaie.", Toast.LENGTH_SHORT).show();
                closeAuthPage();
                requestAuthOpenLater(2000);
            }
        };
        authHandler.postDelayed(authWatchdog, 6000);
    }

    /** Si la page de connexion n'est pas ouverte, demande au serveur (/authact open) de l'envoyer ; 5 essais max. */
    private void requestAuthOpenLater(long delayMs) {
        authHandler.postDelayed(() -> {
            if (authOpen || authOpenAttempts >= 30 || isFinishing()) return;
            authOpenAttempts++;
            Log.i(TAG, "[auth] ecran de connexion absent -> demande au serveur (essai " + authOpenAttempts + "/30)");
            sendHudCommand("/authact open");
            sendHudCommand("/cwdev " + deviceRamMb());   // [v25] le serveur adapte le nombre d'objets de mapping a la RAM
            requestAuthOpenLater(4000);
        }, delayMs);
    }

    private void cancelAuthWatchdog() {
        if (authWatchdog != null) {
            authHandler.removeCallbacks(authWatchdog);
            authWatchdog = null;
        }
    }

    private void closeAuthPage() {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            cancelAuthWatchdog();
            authOpen = false;
            authReady = false;
            configOpen = false;
            pendingAuthJson = null;
            hudWebView.hideKeyboard();
            hudWebView.setInteractive(false);   // anti-figeage : ne laisse aucun etat tactile de la page de connexion
            hudWebView.setTouchBounds(null);
            hudWebView.setWheelOpen(false);
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            // recharger le HUD arrete aussi la musique de la page de connexion
            navigate("file:///android_asset/hud/index.html");
        });
    }

    private final class SampAuthBridge {
        // JS -> serveur : /authact <type> <arguments...>
        // Les champs sont deja valides cote page (pseudo, e-mail, mot de passe sans espace ni / \).
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.toLowerCase().replaceAll("[^a-z]", "");
                if (t.isEmpty() || t.equals("openlink")) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                String user = cleanAuthToken(o.optString("username", ""), 24);
                String command;
                switch (t) {
                    case "login":
                        command = "/authact login " + user + " " + cleanAuthToken(o.optString("password", ""), 100);
                        break;
                    case "register": {
                        // [v19] code promo facultatif (lettres/chiffres, 15 max) en 4e argument
                        String promo = o.optString("promo", "").toUpperCase().replaceAll("[^A-Z0-9]", "");
                        if (promo.length() > 15) promo = promo.substring(0, 15);
                        command = "/authact register " + user + " " + cleanAuthToken(o.optString("email", ""), 63)
                                + " " + cleanAuthToken(o.optString("password", ""), 100) + (promo.length() >= 3 ? " " + promo : "");
                        break;
                    }
                    case "promocheck": {
                        // [v19] verifie un code promo depuis l'onglet Inscription (affiche les recompenses)
                        String code = o.optString("code", "").toUpperCase().replaceAll("[^A-Z0-9]", "");
                        if (code.length() < 3) return;
                        if (code.length() > 15) code = code.substring(0, 15);
                        command = "/authact promocheck " + code;
                        break;
                    }
                    case "requestrecoverycode":
                        command = "/authact code " + user;
                        break;
                    case "identity": {
                        // [v13] identite du personnage : /authact identity jj/mm/aaaa 0|1 Origine_Avec_Tirets_Bas
                        String birth = o.optString("birth", "").replaceAll("[^0-9/]", "");
                        if (birth.length() > 10) birth = birth.substring(0, 10);
                        String gender = String.valueOf(o.optInt("gender", -1));
                        if (!gender.equals("0") && !gender.equals("1")) return;
                        String origin = o.optString("origin", "").replaceAll("[^A-Za-z_-]", "");
                        if (origin.length() > 22) origin = origin.substring(0, 22);
                        if (birth.isEmpty() || origin.isEmpty()) return;
                        command = "/authact identity " + birth + " " + gender + " " + origin;
                        break;
                    }
                    case "recover":
                        command = "/authact recover " + user + " " + cleanAuthToken(o.optString("code", ""), 18)
                                + " " + cleanAuthToken(o.optString("newPassword", ""), 100);
                        break;
                    default:
                        return;
                }
                // Le chat SA-MP limite une commande a 128 caracteres : au-dela le serveur la tronquerait
                if (command.length() > 127) {
                    runOnUiThread(() -> Toast.makeText(SAMP.this, "Donnees trop longues (pseudo + mot de passe).", Toast.LENGTH_SHORT).show());
                    return;
                }
                sendHudCommand(command);
            } catch (Exception e) {
                Log.e(TAG, "auth action", e);
            }
        }

        // Appele par login/app.js quand la page est bien affichee (annule le garde-fou)
        @JavascriptInterface public void ready() {
            authReady = true;
            runOnUiThread(() -> cancelAuthWatchdog());
            Log.i(TAG, "[auth] page affichee");
        }
    }

    /** Un seul argument de commande : ni espace ni caractere de controle, longueur bornee. */
    private static String cleanAuthToken(String value, int max) {
        if (value == null) return "";
        String v = value.replaceAll("[\\s\\x00-\\x1F\\x7F]", "");
        return v.length() > max ? v.substring(0, max) : v;
    }

    // ---- Banque (page assets/bank/index.html) ----
    private void handleBankDialog(final int dialogId, final String rawJson) {
        String tmp = rawJson == null ? "{}" : rawJson;
        int js = tmp.indexOf('{');
        int je = tmp.lastIndexOf('}');
        final String json = (js >= 0 && je > js) ? tmp.substring(js, je + 1) : "{}";
        runOnUiThread(() -> {
            if (hudWebView == null || isFinishing()) {
                Log.e(TAG, "[bank] WebView indisponible, ouverture impossible");
                return;
            }
            if (dialogId == 9502) {            // fermeture demandee par le serveur
                closeBankPage(false);
            } else if (dialogId == 9500) {     // ouverture
                openBankPage(json);
            } else if (bankOpen) {             // 9501 : mise a jour (solde, historique, message)
                hudWebView.evaluateJavascript("window.BankApp && BankApp.onUpdateFromNative(" + JSONObject.quote(json) + ")", null);
            }
        });
    }

    private void openBankPage(String json) {
        if (hudWebView == null) return;
        Log.i(TAG, "[bank] ouverture de la page banque");
        bankOpen = true;
        bankReady = false;
        configOpen = true;
        pharmacyOpen = false;
        pendingBankJson = json;
        hudWebView.setWheelOpen(false);
        hudWebView.setPhonePage(false);
        hudWebView.setFullscreenPage(true);
        hudWebView.setVisibility(View.VISIBLE);
        navigate("file:///android_asset/bank/index.html");

        // Garde-fou : si la page n'a pas confirme son affichage en 5 s, on la ferme et on previent le
        // serveur (/bankact close) pour que le joueur ne reste JAMAIS fige (TogglePlayerControllable).
        cancelBankWatchdog();
        bankWatchdog = () -> {
            if (bankOpen && !bankReady) {
                Log.e(TAG, "[bank] la page ne s'est pas affichee a temps -> fermeture de secours");
                Toast.makeText(SAMP.this, "Banque indisponible, reessaie.", Toast.LENGTH_SHORT).show();
                closeBankPage(true);
            }
        };
        bankHandler.postDelayed(bankWatchdog, 5000);
    }

    private void cancelBankWatchdog() {
        if (bankWatchdog != null) {
            bankHandler.removeCallbacks(bankWatchdog);
            bankWatchdog = null;
        }
    }

    private void closeBankPage(final boolean notifyServer) {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            boolean wasOpen = bankOpen;
            cancelBankWatchdog();
            bankOpen = false;
            bankReady = false;
            configOpen = false;
            pendingBankJson = null;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
            if (notifyServer && wasOpen) sendChatInput("/bankact close 0 0 0");
        });
    }

    private final class SampBankBridge {
        // JS -> serveur : /bankact <type> <pin> <montant> <cible>
        @JavascriptInterface public void action(String type, String json) {
            try {
                String t = type == null ? "" : type.replaceAll("[^a-z_]", "");
                if (t.isEmpty()) return;
                JSONObject o = new JSONObject(json == null || json.isEmpty() ? "{}" : json);
                long pin = Math.max(0L, Math.min(9999L, o.optLong("pin", 0)));
                long amount = Math.max(0L, Math.min(2000000000L, o.optLong("amount", 0)));
                long target = Math.max(0L, Math.min(1000L, o.optLong("target", 0)));
                sendHudCommand("/bankact " + t + " " + pin + " " + amount + " " + target);
            } catch (Exception e) {
                Log.e(TAG, "bank action", e);
            }
        }

        @JavascriptInterface public void close() {
            closeBankPage(true);
        }

        // Appele par bank.js quand la page est bien affichee (annule le garde-fou)
        @JavascriptInterface public void ready() {
            bankReady = true;
            runOnUiThread(() -> cancelBankWatchdog());
            Log.i(TAG, "[bank] page affichee");
        }
    }

    // ---- Vetements (panneau natif) ----
    // Appelees par le code natif (CJavaWrapper::ClothesPanelOpen / State / Close).
    /** Extract packaged models only into this application's private cache. */
    // [v14] modeles d'objets remplaces au demarrage (assets/models/<nom>/model.dff|txd|col), appele par le natif
    public synchronized String prepareCustomModel(String name) {
        if (name == null || !name.matches("[a-z0-9_]{1,24}")) return null;
        java.io.File dir = new java.io.File(getCacheDir(), "crestwood-models-v1/" + name);
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        try {
            for (String file : new String[]{"model.dff", "model.col", "materials.txt"}) {
                java.io.File target = new java.io.File(dir, file);
                if (target.isFile() && target.length() > 0) continue;
                java.io.File temp = new java.io.File(dir, file + ".tmp");
                if (file.equals("model.col")) {   // collision facultative
                    try { getAssets().open("models/" + name + "/" + file).close(); } catch (java.io.IOException missing) { continue; }
                }
                try (java.io.InputStream input = getAssets().open("models/" + name + "/" + file);
                     java.io.FileOutputStream output = new java.io.FileOutputStream(temp)) {
                    byte[] buffer = new byte[65536]; int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                }
                if (!temp.renameTo(target)) throw new java.io.IOException("Cannot install model " + file);
            }
            return dir.getAbsolutePath();
        } catch (java.io.IOException e) {
            Log.e(TAG, "[models] Echec de preparation de " + name, e);
            return null;
        }
    }

    public synchronized String prepareClothesModel(String gender) {
        if (!"male".equals(gender) && !"female".equals(gender)
                && !"male_police".equals(gender) && !"female_police".equals(gender)) return null;

        // [fix corps] Les corps homme/femme de l'APK sont TOUJOURS prioritaires : ils s'appliquent meme si un
        // skin ou un pack du dossier data remplace deja le corps du jeu. AVANT : le dossier
        // /storage/emulated/0/data/clothes/south/ passait en premier, donc un ancien corps ou un corps
        // incomplet laisse dans data masquait celui de l'APK (corps invisible / pieces manquantes).
        // Le dossier data ne sert plus que de repli si les fichiers de l'APK sont absents.
        java.io.File dir = new java.io.File(getCacheDir(), "crestwood-clothes-v1/" + gender + "skin");
        if (dir.isDirectory() || dir.mkdirs()) {
            try {
                // Cache invalide a chaque mise a jour de l'APK : un ancien corps copie ne peut plus survivre.
                long stampValue = 0L;
                try {
                    stampValue = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
                } catch (Exception ignored) { }
                java.io.File stamp = new java.io.File(dir, ".apkstamp");
                boolean fresh = false;
                if (stamp.isFile()) {
                    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(stamp))) {
                        fresh = String.valueOf(stampValue).equals(r.readLine());
                    } catch (java.io.IOException ignored) { }
                }
                for (String extension : new String[]{"dff", "txd"}) {
                    String name = gender + "." + extension;
                    java.io.File target = new java.io.File(dir, name);
                    if (fresh && target.isFile() && target.length() > 0) continue;
                    java.io.File temp = new java.io.File(dir, name + ".tmp");
                    try (java.io.InputStream input = getAssets().open("clothes/south/" + gender + "skin/" + name);
                         java.io.FileOutputStream output = new java.io.FileOutputStream(temp)) {
                        byte[] buffer = new byte[65536]; int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                        output.getFD().sync();
                    }
                    if (target.exists() && !target.delete()) throw new java.io.IOException("Cannot replace clothing model");
                    if (!temp.renameTo(target)) throw new java.io.IOException("Cannot install clothing model");
                }
                try (java.io.FileWriter w = new java.io.FileWriter(stamp, false)) { w.write(String.valueOf(stampValue)); }
                // Fichiers .dff / .txd parasites (anciens packs) : le natif ne doit voir QUE le corps de l'APK.
                java.io.File[] extra = dir.listFiles();
                if (extra != null) {
                    for (java.io.File f : extra) {
                        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                        if ((n.endsWith(".dff") || n.endsWith(".txd")) && !n.equals(gender + ".dff") && !n.equals(gender + ".txd")) {
                            //noinspection ResultOfMethodCallIgnored
                            f.delete();
                        }
                    }
                }
                Log.i(TAG, "[clothes] corps " + gender + " depuis l'APK: " + dir.getAbsolutePath());
                return dir.getAbsolutePath();
            } catch (java.io.IOException e) {
                Log.e(TAG, "[clothes] Corps APK indisponible (" + gender + "), repli dossier data", e);
            }
        }

        // Repli : pack partage /storage/emulated/0/data/clothes/south/<gender>skin/ (si l'APK n'a pas le corps).
        java.io.File sharedSouth = new java.io.File(
                android.os.Environment.getExternalStorageDirectory(), "data/clothes/south/" + gender + "skin");
        java.io.File sharedDff = new java.io.File(sharedSouth, gender + ".dff");
        java.io.File sharedTxd = new java.io.File(sharedSouth, gender + ".txd");
        if (sharedSouth.isDirectory() && sharedDff.isFile() && sharedDff.length() > 0
                && sharedTxd.isFile() && sharedTxd.length() > 0) {
            Log.w(TAG, "[clothes] South model repli DATA: " + sharedSouth.getAbsolutePath());
            return sharedSouth.getAbsolutePath();
        }
        return null;
    }

    public byte[] loadClothesTexture(String path) {
        if (path == null || !(path.startsWith("south/") || path.startsWith("models/") || path.startsWith("inventory/items/"))
                || path.contains("..") || path.contains("\\") || path.startsWith("/")) return null;
        // South : recherche prioritaire dans /storage/emulated/0/data/clothes/south/.
        // Les modeles d'objets models/ restent dans les assets APK.
        try {
            java.io.InputStream source = null;
            if (path.startsWith("south/")) {
                java.io.File southRoot = new java.io.File(
                        android.os.Environment.getExternalStorageDirectory(), "data/clothes");
                java.io.File candidate = new java.io.File(southRoot, path);
                String rootPath = southRoot.getCanonicalPath() + java.io.File.separator;
                if (candidate.getCanonicalPath().startsWith(rootPath) && candidate.isFile() && candidate.canRead()) {
                    source = new java.io.FileInputStream(candidate);
                }
            }
            if (source == null) {
                source = getAssets().open(path.startsWith("south/") ? "clothes/" + path : path);
            }
            try (java.io.InputStream input = source) {
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap bitmap = android.graphics.BitmapFactory.decodeStream(input, null, options);
                if (bitmap == null) return null;
                int w = bitmap.getWidth(), h = bitmap.getHeight();
                // [v41] image minuscule (ex. clear.png 2x2) : agrandie a 16x16, sinon le jeu la refuse et la piece du corps reste blanche
                if (w < 16 || h < 16) {
                    Bitmap big = Bitmap.createScaledBitmap(bitmap, Math.max(16, w), Math.max(16, h), false);
                    if (big != bitmap) bitmap.recycle();
                    bitmap = big; w = bitmap.getWidth(); h = bitmap.getHeight();
                }
                // [taches blanches] telephones < 4 Go : textures du corps et des habits en 256 px (4x moins de memoire),
                // sinon le plafond est atteint, les textures suivantes sont refusees et la peau reste blanche.
                android.app.ActivityManager.MemoryInfo ram = new android.app.ActivityManager.MemoryInfo();
                ((android.app.ActivityManager) getSystemService(android.content.Context.ACTIVITY_SERVICE)).getMemoryInfo(ram);
                int maxSide = (path.startsWith("south/") && ram.totalMem < 4L * 1024 * 1024 * 1024) ? 256 : 512;
                if (w > maxSide || h > maxSide) {
                    float scale = (float) maxSide / Math.max(w, h);
                    Bitmap resized = Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
                    if (resized != bitmap) bitmap.recycle();
                    bitmap = resized; w = bitmap.getWidth(); h = bitmap.getHeight();
                }
                int[] pixels = new int[w * h];
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
                bitmap.recycle();
                byte[] rgba = new byte[4 + pixels.length * 4];
                rgba[0] = (byte) w; rgba[1] = (byte) (w >> 8);
                rgba[2] = (byte) h; rgba[3] = (byte) (h >> 8);
                for (int i = 0, px = 4; i < pixels.length; i++) {
                    int color = pixels[i];
                    rgba[px++] = (byte) (color >> 16); rgba[px++] = (byte) (color >> 8);
                    rgba[px++] = (byte) color; rgba[px++] = (byte) (color >>> 24);
                }
                return rgba;
            }
        } catch (java.io.IOException | RuntimeException e) {
            Log.e(TAG, "[clothes] Falha ao carregar " + path + " (DATA/asset)", e);
            return null;
        }
    }

    public void clothesOpen(final String json) {
        runOnUiThread(() -> openClothesPage(json));
    }

    public void clothesState(final String json) {
        runOnUiThread(() -> {
            if (!clothesPageOpen) return;
            if (nativeClothes != null) nativeClothes.setState(json);
        });
    }

    public void clothesClose() {
        runOnUiThread(this::closeClothesPage);
    }

    /** Cree (une fois) le studio de style natif, pose au-dessus du HUD. */
    private NativeClothesPanel ensureNativeClothes() {
        if (nativeClothes != null) return nativeClothes;
        android.view.ViewGroup parent = hudParent;
        if (parent == null && hudMain != null && hudMain.getParent() instanceof android.view.ViewGroup) parent = (android.view.ViewGroup) hudMain.getParent();
        if (parent == null) return null;
        nativeClothes = new NativeClothesPanel(this, new NativeClothesPanel.Callback() {
            @Override public void onOption(String key, int value) {
                if (key == null || !key.matches("[A-Za-z]{1,24}")) return;
                sendClothesCommand(0, key, value);
            }
            @Override public void onGender(int gender) { sendClothesCommand(1, "", (gender >= 0 && gender <= 4) ? gender : 0); }
            @Override public void onCamera(String action, int value) {
                if ("rotate".equals(action) || "focus".equals(action) || "zoom".equals(action)) sendClothesCommand(5, action, value);
            }
            @Override public void onSave() { sendClothesCommand(2, "", 0); closeClothesPage(); }
            @Override public void onCancel() { sendClothesCommand(3, "", 0); closeClothesPage(); }
        });
        parent.addView(nativeClothes, fullScreenParams());
        nativeClothes.setElevation(dp(30));
        return nativeClothes;
    }

    private void openClothesPage(String json) {
        if (isFinishing()) return;
        // Magasin de vetements 100 % natif (plus de page HTML / WebView).
        NativeClothesPanel panel = null;
        try { panel = ensureNativeClothes(); } catch (Throwable t) { Log.e(TAG, "[clothes] panneau natif : " + t.getMessage()); }
        if (panel == null) {
            // Vue Android indisponible : le moteur C++ (ImGui) prend le relais.
            Log.e(TAG, "[clothes] panneau natif indisponible -> panneau du moteur");
            sendClothesCommand(4, "", 0);
            return;
        }
        Log.i(TAG, "[clothes] ouverture du studio natif" + (clothesCreation ? " (creation)" : ""));
        clothesPageOpen = true;
        configOpen = true;
        if (hudMain != null) hudMain.setVisibility(View.INVISIBLE);   // HUD masque : on voit le personnage
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.GONE);
        panel.bringToFront();
        panel.setShopMode(clothesShop, clothesMoney, clothesOwned);
        panel.open(json, clothesCreation);
    }

    private com.gta.game.ui.NativeMorphPanel nativeMorph;

    private void openMorphPanel(String json) {
        if (isFinishing()) return;
        if (nativeMorph == null) {
            android.view.ViewGroup parent = hudParent;
            if (parent == null && hudMain != null && hudMain.getParent() instanceof android.view.ViewGroup) parent = (android.view.ViewGroup) hudMain.getParent();
            if (parent == null) return;
            nativeMorph = new com.gta.game.ui.NativeMorphPanel(this, new com.gta.game.ui.NativeMorphPanel.Callback() {
                @Override public void onChange(int h, int b, int v, int s) { sendChatInput("/morphset " + h + " " + b + " " + v + " " + s); }
                @Override public void onClose() {
                    sendChatInput("/morphclose");
                    if (hudMain != null) hudMain.setVisibility(View.VISIBLE);
                }
            });
            parent.addView(nativeMorph, fullScreenParams());
            nativeMorph.setElevation(dp(30));
        }
        if (hudMain != null) hudMain.setVisibility(View.INVISIBLE);
        nativeMorph.open(json);
    }

    private void closeClothesPage() {
        if (!clothesPageOpen) return;
        clothesPageOpen = false;
        configOpen = false;
        clothesCreation = false;
        if (nativeClothes != null && nativeClothes.isOpen()) nativeClothes.close();
        if (hudMain != null) hudMain.setVisibility(View.VISIBLE);
        if (cwTopBanner != null) cwTopBanner.setVisibility(View.VISIBLE);
        hudWebView = hudMain;
    }

    private void sendClothesCommand(int type, String key, int value) {
        try {
            clothesCommand(type, key == null ? "" : key, value);
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "[clothes] natif indisponible : " + e.getMessage());
        }
    }

    private void closeConfig() {
        runOnUiThread(() -> {
            if (hudWebView == null) return;
            if (authOpen) return;
            clothesPageOpen = false;
            invOpen = false;
            adminOpen = false;
            lockerOpen = false;
            hideLockerPanel();
            policeOpen = false;
            shopOpen = false;
            jobOpen = false;
            uiOpen = false;
            govOpen = false;
            facOpen = false;
            gangOpen = false;
            fishOpen = false;
            garageOpen = false;
            houseOpen = false;
            rpOpen = false;
            reportOpen = false;
            configOpen = false;
            pharmacyOpen = false;
            bankOpen = false;
            cameraOpen = false;
            hudWebView.setFullscreenPage(false);
            hudWebView.setPhonePage(false);
            hudWebView.setVisibility(View.VISIBLE);
            navigate("file:///android_asset/hud/index.html");
        });
    }

    @Override
    public void onBackPressed() {
        // Dialogue SA-MP ouvert (page assets/dialog) : retour = bouton droit
        if (mDialog != null && mDialog.onBackPressed()) {
            return;
        }
        if (authOpen) {
            // la connexion est obligatoire : le bouton retour ne ferme pas la page
            return;
        }
        // [v18] panneaux natifs : tablette job, etat civil
        if (nativeTablet != null && nativeTablet.isOpen()) { closeNativeTablet(true); return; }
        if (nativeId != null && nativeId.isOpen()) { closeNativeId(); return; }
        if (gunShop != null && gunShop.isOpen()) { closeGunShop(true); return; }
        if (adminOpen) {
            closeAdminPage(true);
            return;
        }
        if (reportOpen) {
            closeReportPage(true);
            return;
        }
        if (policeOpen) {
            closePolicePage(true);
            return;
        }
        if (lockerOpen) {
            closeLockerPage(true);
            return;
        }
        if (shopOpen) {
            closeShopPage(true);
            return;
        }
        if (jobOpen) {
            closeJobPage(true);
            return;
        }
        if (uiOpen) {
            closeUiPage(true);
            return;
        }
        if (svcOpen) {
            closeSvcPage(true);
            return;
        }
        if (mapsOpen) {
            closeMapsPage(true);
            return;
        }
        if (jblOpen) {
            closeJblPage(true);
            return;
        }
        if (govOpen) {
            closeGovPage(true);
            return;
        }
        if (houseOpen) {
            closeHousePage(true);
            return;
        }
        if (fishOpen) {
            closeFishPage(true);
            return;
        }
        if (garageOpen) {
            closeGaragePage(true);
            return;
        }
        if (gangOpen) {
            closeGangPage(true);
            return;
        }
        if (facOpen) {
            closeFacPage(true);
            return;
        }
        if (rpOpen) {
            closeRpPage(true);
            return;
        }
        if (invOpen) {
            closeInvPage(true);
            return;
        }
        if (bankOpen) {
            closeBankPage(true);
            return;
        }
        if (clothesPageOpen) {
            sendClothesCommand(3, "", 0); // retour = ANNULER
            closeClothesPage();
            return;
        }
        if (cameraOpen) {
            closePhoneCamera();
            return;
        }
        if (pharmacyOpen) {
            closePharmacy();
            return;
        }
        if (configOpen) {
            closeConfig();
            return;
        }
        super.onBackPressed();
    }

    private final StringBuilder hudSb = new StringBuilder(420);   // [v19b] reutilise (appele 10x/s par le natif)
    public void updateHudState(float health, float armour, float thirst, float hunger, float energy, boolean dead, boolean running, boolean exhausted, boolean inVehicle, float speed, float vehHealth, boolean handbrake,
                               float posX, float posY, float camFx, float camFy, float heading) {
        lastPosX = posX;
        lastPosY = posY;
        hasLastPos = true;
        final com.crestwood.ui.NativeHud nh = nativeHud;
        if (nh != null) nh.setPlayer(health, armour, hudHunger, hudThirst, energy, dead, exhausted, inVehicle, speed, vehHealth, posX, posY, camFx, camFy, heading);
        pushHudLocation(posX, posY);
        // [v19b] valeurs arrondies : a l'arret le JSON est identique d'une image a l'autre, et
        // updateHudState(json) ne le renvoie plus a la WebView (au lieu de 10 evaluateJavascript/s pour rien)
        final StringBuilder sb = hudSb;
        sb.setLength(0);
        sb.append("{\"health\":").append(Math.round(health))
          .append(",\"armour\":").append(Math.round(armour))
          .append(",\"thirst\":").append(hudThirst)
          .append(",\"hunger\":").append(hudHunger)
          .append(",\"energy\":").append(Math.round(energy))
          .append(",\"dead\":").append(dead)
          .append(",\"running\":").append(running)
          .append(",\"exhausted\":").append(exhausted)
          .append(",\"inVehicle\":").append(inVehicle)
          .append(",\"speed\":").append(Math.round(speed))
          .append(",\"vehHealth\":").append(Math.round(vehHealth))
          .append(",\"fuel\":").append(hudFuel)
          .append(",\"handbrake\":").append(handbrake)
          .append(",\"posX\":").append(Math.round(posX * 10f) / 10f)
          .append(",\"posY\":").append(Math.round(posY * 10f) / 10f)
          .append(",\"camFx\":").append(Math.round(camFx * 100f) / 100f)
          .append(",\"camFy\":").append(Math.round(camFy * 100f) / 100f)
          .append(",\"heading\":").append(Math.round(heading * 10f) / 10f)
          .append('}');
        final String json = sb.toString();
        updateHudState(json);
    }

    /** Argent en poche (appele par le natif a chaque changement). */
    private volatile int hudMoney = Integer.MIN_VALUE;
    public void updateHudMoney(final int money) {
        hudMoney = money;
        if (nativeHud != null) nativeHud.setMoney(money);
        hudJs("window.HudApp && HudApp.updateHudInfo && HudApp.updateHudInfo({money:" + money + "})");
    }

    public void updateHudState(final String json) {
        if (hudWebView == null || json == null || isFinishing()) return;
        // L'ecran de chargement reste affiche jusqu'a la reponse du serveur (dialogue de connexion) :
        // l'etat du moteur seul ne prouve pas que la connexion est etablie.
        if (!gameSettingsApplied) {          // [v15] le jeu tourne : on applique les parametres enregistres
            gameSettingsApplied = true;
            applySavedGameSettings();
        }
        final long now = SystemClock.uptimeMillis();
        if (json.equals(lastHudJson) && now - lastHudDispatchMs < 250L) return;
        if (now - lastHudDispatchMs < HUD_MIN_INTERVAL_MS) {
            // trop tot : on garde le dernier etat et on l'envoie a la fin de l'intervalle (rien n'est perdu)
            pendingHudJson = json;
            if (!hudFlushPosted) {
                hudFlushPosted = true;
                authHandler.postDelayed(hudFlush, Math.max(1L, HUD_MIN_INTERVAL_MS - (now - lastHudDispatchMs)));
            }
            return;
        }
        dispatchHudState(json, now);
    }

    private void dispatchHudState(final String json, final long now) {
        lastHudJson = json;
        lastHudDispatchMs = now;
        runOnUiThread(() -> {
            if (hudWebView != null && !isFinishing()) {
                hudWebView.evaluateJavascript("(function(j){window.HudBridge && HudBridge.setPlayerState(j);"
                        + "if (window.MapApp && j.posX !== undefined) MapApp.setPlayer(j.posX, j.posY);})(" + json + ")", null);
            }
        });
    }

    public void updateHudNeeds(final int hunger, final int thirst) {
        hudHunger = Math.max(0, Math.min(100, hunger));
        hudThirst = Math.max(0, Math.min(100, thirst));
        if (nativeHud != null) nativeHud.setNeeds(hudHunger, hudThirst);
        String json = "{\"hunger\":" + hudHunger + ",\"thirst\":" + hudThirst + "}";
        updateHudState(json);
        runOnUiThread(() -> {
            if (pharmacyOpen && hudWebView != null) {
                hudWebView.evaluateJavascript("window.PharmacyBridge && PharmacyBridge.setState(" + json.replace("hunger", "hunger").replace("thirst", "thirst") + ")", null);
            }
        });
    }

    public void updatePharmacyState(final int balance, final int hunger, final int thirst) {
        pharmacyBalance = Math.max(0, balance);
        hudHunger = Math.max(0, Math.min(100, hunger));
        hudThirst = Math.max(0, Math.min(100, thirst));
        runOnUiThread(() -> {
            if (!pharmacyOpen || hudWebView == null) return;
            String json = "{\"balance\":" + Math.max(0, balance) + ",\"hunger\":" + Math.max(0, hunger) + ",\"thirst\":" + Math.max(0, thirst) + "}";
            hudWebView.evaluateJavascript("window.PharmacyBridge && PharmacyBridge.setState(" + json + ")", null);
        });
    }

    private String payloadField(final String payload, final String field) {
        try {
            JSONObject object = new JSONObject(payload == null ? "{}" : payload);
            return object.optString(field, "");
        } catch (Exception ignored) {
            return "";
        }
    }

    private final class HudAndroidBridge {
        private final HudWebView owner;
        HudAndroidBridge(HudWebView owner) { this.owner = owner; }
        /** [Crestwood] animation jouee par le client (le gamemode n'intervient plus). Cles = commandes de crp_animationsv2. */
        @JavascriptInterface
        public void playAnim(final String key) {
            if (hudAnimUnavailable || key == null || key.length() == 0 || key.length() > 24) return;
            try {
                ensureHudAnimFiles();
                if (hudAnimReady) playHudAnim(key);
            } catch (UnsatisfiedLinkError e) {
                hudAnimUnavailable = true;
                Log.e(TAG, "playHudAnim indisponible : " + e.getMessage());
            } catch (Throwable t) {
                Log.e(TAG, "playAnim", t);
            }
        }

        @JavascriptInterface
        public void stopAnim() {
            if (hudAnimUnavailable) return;
            try {
                stopHudAnim();
            } catch (UnsatisfiedLinkError e) {
                hudAnimUnavailable = true;
            } catch (Throwable t) {
                Log.e(TAG, "stopAnim", t);
            }
        }

        /** [Crestwood] joystick du HUD (appel direct, sans JSON : jusqu'a 60 fois / seconde). */
        @JavascriptInterface
        public int getSteerAnalog() {
            return getSharedPreferences("display_settings", MODE_PRIVATE).getInt("cw_steer_analog", 0);
        }

        @JavascriptInterface
        public void padStick(int x, int y, boolean active) {
            if (hudStickUnavailable) return;
            try {
                setHudStick(x, y, active);
            } catch (UnsatisfiedLinkError e) {
                hudStickUnavailable = true;
                Log.e(TAG, "setHudStick indisponible : " + e.getMessage());
            } catch (Throwable t) {
                Log.e(TAG, "padStick", t);
            }
        }

        @JavascriptInterface
        public void onHudAction(final String action, final String payload) {
            if ("perf:log".equals(action)) {   // [v30] sonde de mesure du HUD (assets/hud/perf-probe.js) -> crestwood_log.txt
                try { com.gta.game32.CrashLog.log("[HUD] " + (payload == null ? "" : (payload.length() > 300 ? payload.substring(0, 300) : payload))); } catch (Throwable ignored) { }
                return;
            }
            if ("chat:open".equals(action)) {
                runOnUiThread(() -> openChatInput());
                return;
            }
            if ("chat:close".equals(action)) {
                runOnUiThread(() -> { try { closeChatInput(); } catch (UnsatisfiedLinkError ignored) { } });
                return;
            }
            if ("config:open".equals(action)) {
                openConfig();
                return;
            }
            if ("phone:open".equals(action)) {
                openPhonePage();
                return;
            }
            if ("camera:open".equals(action)) {
                openPhoneCamera();
                return;
            }
            if ("blazer:open".equals(action)) {
                openInteractionPage("blazer/index.html");
                return;
            }
            if ("map:open".equals(action)) {
                openInteractionPage("map/index.html");
                return;
            }
            if ("map:gps".equals(action)) {
                // payload {"x":..,"y":..} = point choisi sur la carte (efface a l'arrivee), {"clear":1} = effacer
                try {
                    JSONObject o = new JSONObject(payload == null || payload.isEmpty() ? "{}" : payload);
                    if (o.has("x") && o.has("y")) {
                        JSONObject g = new JSONObject();
                        g.put("x", o.getDouble("x"));
                        g.put("y", o.getDouble("y"));
                        g.put("auto", 1);
                        lastGpsJson = g.toString();
                    } else {
                        lastGpsJson = null;
                        sendHudCommand(CMD_MAP);   // /gps : le serveur remet le GPS de la mission en cours s'il y en a une
                    }
                } catch (Exception e) {
                    Log.e(TAG, "map:gps", e);
                }
                closeConfig();
                return;
            }
            if ("gps:arrived".equals(action)) {
                lastGpsJson = null;
                return;
            }
            if ("settings:hudedit".equals(action)) {
                cwOpenHudEditor = true;
                closeConfig();
                // Le HUD reste charge : onPageFinished ne repasse pas, on ouvre l'editeur tout de suite.
                runOnUiThread(() -> {
                    if (cwOpenHudEditor && hudMain != null && hudMain.pageFinished) {
                        cwOpenHudEditor = false;
                        hudMain.evaluateLocal("window.HudApp&&HudApp.openHudEditorFromNative()");
                    }
                });
                return;
            }
            if ("settings:buttonedit".equals(action)) {
                closeConfig();
                // meme traitement que la commande locale, sans rien taper
                runOnUiThread(() -> sendChatInput("/boutons"));
                return;
            }
            if ("settings:close".equals(action)) {
                closeConfig();
                return;
            }
            if ("settings:aspect".equals(action)) {
                applyAspect(payloadValue(payload));
                return;
            }
            if ("settings:resolution".equals(action)) {
                applyResolution(payloadValue(payload));
                return;
            }
            if ("settings:resolution-scale".equals(action)) {
                applyResolutionScale(payloadValue(payload));
                return;
            }
            if ("settings:fps".equals(action) || "settings:toggle".equals(action) || "settings:slider".equals(action)) {
                getSharedPreferences("display_settings", MODE_PRIVATE).edit()
                        .putString(action, payload == null ? "" : payload).apply();
                return;
            }
            if ("pharmacy:close".equals(action)) {
                closePharmacy();
                return;
            }
            if ("pharmacy:buy".equals(action)) {
                String item = payloadField(payload, "item");
                if (!item.isEmpty()) runOnUiThread(() -> sendChatInput("/farmbuy " + item));
                return;
            }
            if ("vehicle:mode".equals(action)) {
                boolean active = payload != null && payload.contains("\"active\":true");
                if (owner != null) owner.setVehicleMode(active);
                return;
            }
            if ("vehicle:control".equals(action)) {
                dispatchVehicleControl(payload);
                return;
            }
            if ("settings:set".equals(action)) {      // [v15] page Parametres (style GTA V)
                applyGameSettingPref(payloadField(payload, "key"), payloadField(payload, "value"), true);
                return;
            }
            if ("settings:reset".equals(action)) {
                android.util.DisplayMetrics resetMetrics = getResources().getDisplayMetrics();
                if (cwStartScale >= 100) applyGameSurfaceLayout(Math.max(640, resetMetrics.widthPixels), Math.max(360, resetMetrics.heightPixels));
                getSharedPreferences("display_settings", MODE_PRIVATE).edit().clear().apply();
                for (String k : GAME_SETTING_KEYS) applyGameSettingPref(k, String.valueOf(gameSettingDefault(k)), false);
                return;
            }
            if (owner != null) {
                if ("wheel:open".equals(action)) owner.setWheelOpen(true);
                if ("wheel:close".equals(action) || "wheel:select".equals(action)) owner.setWheelOpen(false);
            }
            Log.d(TAG, "HUD action=" + action + " payload=" + payload);
        }
    }


    // ------------------------------------------------------------------
    // Caméra du téléphone Crestwood (capture de l'écran de jeu -> galerie Photos du téléphone)
    // ------------------------------------------------------------------
    private void openPhoneCamera() {
        runOnUiThread(() -> {
            // l'appareil photo est une application du telephone : aucune autre page n'est chargee
            if (nativePhone == null || !nativePhone.isOpen()) openPhonePage();
            if (nativePhone != null) nativePhone.showCamera();
        });
    }

    /** Ferme la caméra et revient sur le téléphone (la page Photos s'ouvre si une photo a été prise). */
    private void closePhoneCamera() {
        runOnUiThread(() -> {
            cameraOpen = false;
            sendHudCommand("/phoneact cam off");   // remet la camera du jeu derriere le joueur (fin du selfie)
            openPhonePage();
        });
    }

    /** Appele par le moteur (Chat::addMessage) : message du chat vers le chat HTML du HUD. */
    public void hudChatMessage(final byte[] nickBytes, final byte[] textBytes, final int rgb) {
        offerFromChat(nickBytes, textBytes);
        try {
            final String nick = nickBytes == null ? "" : new String(nickBytes, java.nio.charset.StandardCharsets.UTF_8);
            final String text = textBytes == null ? "" : new String(textBytes, java.nio.charset.StandardCharsets.UTF_8);
            if (nativeHud != null) { nativeHud.addChat(nick, text, rgb); return; }   // [natif] fil de chat Android
            JSONObject o = new JSONObject();
            o.put("n", nick);
            o.put("t", text);
            o.put("c", String.format("#%06X", rgb & 0xFFFFFF));
            hudJs("window.HudApp && HudApp.addChatMessage && HudApp.addChatMessage(" + JSONObject.quote(o.toString()) + ")");
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------
    // [v15] Parametres du jeu (page assets/config) : enregistres dans "display_settings" et appliques
    // au moteur (game/CwSettings.cpp) a chaque changement et au demarrage de la partie.
    // ------------------------------------------------------------------
    private static final String[] GAME_SETTING_KEYS = {"fps_counter", "fps_limit", "draw_dist", "post_fx", "voice_btn", "cw_buttons", "res_scale", "gfx_preset", "hud_scale", "shadows", "fog", "adaptive", "steer_analog"};

    /** [Crestwood] ouvrir l'editeur de HUD au prochain chargement de la page HUD. */
    private volatile boolean cwOpenHudEditor;
    /** [Crestwood] echelle de resolution utilisee depuis le lancement. */
    private int cwStartScale = 100;

    private int gameSettingDefault(String key) {
        switch (key) {
            case "fps_counter": return 0;
            case "fps_limit": return 60;
            case "draw_dist": return 100;
            case "post_fx": return 1;
            case "voice_btn": return 1;
            case "cw_buttons": return 0;   // [31/10] desactive par defaut
            case "res_scale": return 100;
            case "gfx_preset": return 2;
            case "hud_scale": return 100;
            case "shadows": return 1;
            case "fog": return 1;
            case "adaptive": return 1;   // [v30] qualite automatique
            default: return 0;
        }
    }

    private String gameSettingsJson() {
        SharedPreferences sp = getSharedPreferences("display_settings", MODE_PRIVATE);
        JSONObject o = new JSONObject();
        try {
            for (String k : GAME_SETTING_KEYS) o.put(k, sp.getInt("cw_" + k, gameSettingDefault(k)));
            o.put("aspect", sp.getString("aspect", "16:9"));
            android.util.DisplayMetrics m = getResources().getDisplayMetrics();
            o.put("screen", m.widthPixels + "x" + m.heightPixels);
        } catch (Exception ignored) { }
        return o.toString();
    }

    private void applyGameSettingPref(String key, String rawValue, boolean save) {
        if (key == null || key.isEmpty()) return;
        int value;
        try { value = Integer.parseInt(rawValue == null ? "" : rawValue.trim()); } catch (Exception e) { return; }
        if (save) getSharedPreferences("display_settings", MODE_PRIVATE).edit().putInt("cw_" + key, value).apply();
        try {
            switch (key) {
                case "fps_counter": applyGameSetting(1, value); break;
                case "fps_limit": applyGameSetting(2, value); break;
                case "draw_dist": applyGameSetting(3, CW_DRAW_DIST); break;   // [v27] meme distance pour tous
                case "post_fx": applyGameSetting(4, value); break;
                case "voice_btn": applyGameSetting(5, value); break;
                case "cw_buttons": applyGameSetting(6, value); break;
                case "shadows": applyGameSetting(7, value); break;   // [v28]
                case "fog": applyGameSetting(8, value); break;       // [v28]
                case "adaptive": applyGameSetting(9, value); break;  // [v30] qualite automatique (moniteur FPS)
                case "steer_analog": applyGameSetting(10, value); break;
                case "res_scale": break;   // appliquee au prochain lancement (voir onCreate) : en direct, le HUD natif se decalait
                case "hud_scale": hudJs("window.HudApp && HudApp.setHudScale && HudApp.setHudScale(" + value + ")"); break;
                default: break;
            }
        } catch (Throwable t) {
            Log.w(TAG, "[settings] " + key + " non applique", t);
        }
    }

    /** Applique les parametres enregistres (une fois, quand la partie tourne). */
    /** [v27] distance d'affichage (LOD) IMPOSEE a tous les joueurs : les gros mappings MTA s'affichent pareil pour tout le monde. */
    private static final int CW_DRAW_DIST = 100;   // [v28] 130 % chargeait trop la memoire (plantages sur les gros mappings)

    private void applySavedGameSettings() {
        SharedPreferences sp = getSharedPreferences("display_settings", MODE_PRIVATE);
        try { applyGameSetting(3, CW_DRAW_DIST); } catch (Throwable ignored) { }
        try { if (thermalGuard != null) thermalGuard.resend(); } catch (Throwable ignored) { }   // [v30] la lib native est prete
        for (String k : GAME_SETTING_KEYS) {
            if ("gfx_preset".equals(k) || "draw_dist".equals(k)) continue;
            // la limite FPS / la distance / l'echelle ne sont forcees que si le joueur les a changees
            if (("fps_limit".equals(k) || "draw_dist".equals(k) || "res_scale".equals(k) || "post_fx".equals(k) || "shadows".equals(k) || "fog".equals(k)) && !sp.contains("cw_" + k)) continue;
            applyGameSettingPref(k, String.valueOf(sp.getInt("cw_" + k, gameSettingDefault(k))), false);
        }
    }

    private void hudJs(final String script) {
        runOnUiThread(() -> {
            if (hudWebView != null && !isFinishing()) hudWebView.evaluateJavascript(script, null);
        });
    }

    private void cameraStatus(String status, String url, String message) {
        if (nativePhone != null && nativePhone.isOpen()) { nativePhone.onPhoto(status, url == null ? "" : url, message == null ? "" : message); return; }
        hudJs("window.HudApp && HudApp.rgCameraNativeStatus("
                + JSONObject.quote(status) + "," + JSONObject.quote(url == null ? "" : url) + ","
                + JSONObject.quote(message == null ? "" : message) + ")");
    }

    /** Copie la zone demandée (coordonnées CSS du HUD) depuis la SurfaceView du jeu. */
    private void captureGameRegion(final int left, final int top, final int width, final int height, final int innerW, final int innerH) {
        runOnUiThread(() -> {
            View gameView = findViewById(R.id.viewGame);
            if (!(gameView instanceof SurfaceView) || hudWebView == null || innerW <= 0 || innerH <= 0 || width <= 0 || height <= 0) {
                cameraStatus("error", "", "Impossible de capturer l'image.");
                return;
            }
            final SurfaceView game = (SurfaceView) gameView;
            Rect frame = game.getHolder().getSurfaceFrame();
            int surfaceW = frame.width();
            int surfaceH = frame.height();
            if (surfaceW <= 0 || surfaceH <= 0 || game.getWidth() <= 0 || game.getHeight() <= 0) {
                cameraStatus("error", "", "Le jeu n'est pas prêt.");
                return;
            }
            float sx = hudWebView.getWidth() / (float) innerW;
            float sy = hudWebView.getHeight() / (float) innerH;
            float fx0 = (left * sx - game.getLeft()) / game.getWidth();
            float fy0 = (top * sy - game.getTop()) / game.getHeight();
            float fx1 = ((left + width) * sx - game.getLeft()) / game.getWidth();
            float fy1 = ((top + height) * sy - game.getTop()) / game.getHeight();
            int x0 = Math.max(0, Math.min(surfaceW - 1, Math.round(fx0 * surfaceW)));
            int y0 = Math.max(0, Math.min(surfaceH - 1, Math.round(fy0 * surfaceH)));
            int x1 = Math.max(x0 + 2, Math.min(surfaceW, Math.round(fx1 * surfaceW)));
            int y1 = Math.max(y0 + 2, Math.min(surfaceH, Math.round(fy1 * surfaceH)));
            final Rect src = new Rect(x0, y0, x1, y1);
            int outW = Math.min(src.width(), 640);
            int outH = Math.max(1, Math.round(outW * (src.height() / (float) src.width())));
            final Bitmap bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            cameraStatus("capturing", "", "");
            try {
                PixelCopy.request(game, src, bitmap, result -> {
                    if (result != PixelCopy.SUCCESS) {
                        bitmap.recycle();
                        cameraStatus("error", "", "Capture impossible, réessaie.");
                        return;
                    }
                    new Thread(() -> {
                        try {
                            ByteArrayOutputStream out = new ByteArrayOutputStream();
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 72, out);
                            bitmap.recycle();
                            String url = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                            cameraStatus("captured", url, "");
                        } catch (Throwable t) {
                            cameraStatus("error", "", "Impossible d'enregistrer la photo.");
                        }
                    }, "hud-photo").start();
                }, new Handler(Looper.getMainLooper()));
            } catch (Throwable t) {
                Log.e(TAG, "PixelCopy failed", t);
                cameraStatus("error", "", "Capture impossible sur cet appareil.");
            }
        });
    }

    // ------------------------------------------------------------------
    // Pont natif du HUD Crestwood (window.SampHud côté JavaScript)
    // ------------------------------------------------------------------

    /**
     * Commandes de chat envoyées au serveur par les boutons du HUD.
     * ADAPTE CES VALEURS aux commandes réelles de ton gamemode PAWN ("" = ne rien envoyer).
     */
    private static final String CMD_ENGINE = "/moteur";
    private static final String CMD_INTERACT = "/interagir";
    private static final String CMD_VEHICLE_LOCK = "/lock";
    private static final String CMD_ANIMATIONS = "/anim";
    private static final String CMD_INVENTORY = "/inventaire";
    private static final String CMD_MAP = "/gps";
    private static final String CMD_STORE = "/boutique";
    private static final String CMD_AUDIO = "";
    private static final String CMD_CALL_ACCEPT = "/phoneact accept";
    private static final String CMD_CALL_REJECT = "/phoneact decline";
    /** Les actions "système" (boutique, objectifs, documents, Faggio...) passent par "/hudaction <action> <données>". */
    private static final String CMD_SYSTEM = "/hudaction";

    /** [v30] Chauffe du telephone (Android 10+) -> moteur : 60 FPS max et distance reduite, voir game/CwSettings.cpp. */
    private void startThermalGuard() {
        try {
            thermalGuard = new com.gta.game.ThermalGuard(this, st -> { try { setThermalStatus(st); } catch (Throwable ignored) { } });
            thermalGuard.start();
        } catch (Throwable t) {
            com.gta.game32.CrashLog.log("ThermalGuard : " + t);
        }
    }

    /** [v28] Demande le mode d'affichage le plus rapide (120 / 90 Hz) a la resolution actuelle. Le jeu est deja limite a 120 FPS. */
    private void requestMaxRefreshRate() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 23) return;
            android.view.Display d = getWindowManager().getDefaultDisplay();
            android.view.Display.Mode cur = d.getMode(), best = cur;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate() + 0.5f) best = m;
            }
            android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            lp.preferredRefreshRate = best.getRefreshRate();
            getWindow().setAttributes(lp);
            com.gta.game32.CrashLog.log("Ecran : " + Math.round(best.getRefreshRate()) + " Hz demandes (mode " + best.getModeId() + ")");
        } catch (Throwable t) {
            com.gta.game32.CrashLog.log("Taux de rafraichissement non modifiable : " + t);
        }
    }

    /** [v25] RAM totale du telephone en Mo (0 si inconnue). */
    private int deviceRamMb() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return (int) (mi.totalMem / (1024L * 1024L));
        } catch (Throwable t) { return 0; }
    }

    private void sendHudCommand(final String command) {
        if (command == null || command.trim().isEmpty()) return;
        runOnUiThread(() -> sendChatInput(command.trim()));
    }

    private SharedPreferences identityPrefs() {
        return getSharedPreferences("crestwood_hud_identity", MODE_PRIVATE);
    }

    // ---- Micro (vocal SampVoice) : autorisation Android RECORD_AUDIO ----
    private boolean hasMicPermission() {
        if (android.os.Build.VERSION.SDK_INT < 23) return true;
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private void requestMicPermission() {
        if (android.os.Build.VERSION.SDK_INT < 23 || hasMicPermission()) return;
        try {
            requestPermissions(new String[] { android.Manifest.permission.RECORD_AUDIO }, 7701);
        } catch (Exception e) {
            Log.e(TAG, "micro", e);
        }
    }

    private android.speech.tts.TextToSpeech mayaTts;
    private boolean mayaReady;
    private String mayaPending;

    private void mayaSpeak(String text) {
        mayaPending = text;
        if (mayaTts == null) {
            mayaTts = new android.speech.tts.TextToSpeech(getApplicationContext(), status -> runOnUiThread(() -> {
                if (status != android.speech.tts.TextToSpeech.SUCCESS || mayaTts == null) return;
                mayaTts.setLanguage(java.util.Locale.FRANCE);
                mayaTts.setPitch(1.12f);
                mayaReady = true;
                if (mayaPending != null) mayaSpeak(mayaPending);
            }));
            return;
        }
        if (!mayaReady) return;
        mayaPending = null;
        mayaTts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "maya");
    }

    private void mayaStop() {
        mayaPending = null;
        if (mayaTts != null) mayaTts.stop();
    }

    private final class SampHudBridge {
        private final HudWebView owner;
        SampHudBridge(HudWebView owner) { this.owner = owner; }
        // Bouton micro du HUD (vocal de proximite) : appuyer = parler, relacher = couper
        @JavascriptInterface public void voiceTalk(boolean on) {
            if (on && !hasMicPermission()) {
                runOnUiThread(() -> requestMicPermission());
                return;
            }
            try { setVoiceTalk(on); } catch (Throwable e) { Log.e(TAG, "voiceTalk", e); }
        }

        // Voix de Maya (tutoriel) : synthese vocale francaise du telephone
        @JavascriptInterface public void speak(String text) {
            if (text != null) runOnUiThread(() -> mayaSpeak(text));
        }

        @JavascriptInterface public void stopSpeak() {
            runOnUiThread(() -> mayaStop());
        }

        @JavascriptInterface public boolean voiceAllowed() {
            return hasMicPermission();
        }

        /** [natif] option \"minimap masquee\" de la roue : la minimap Android suit. */
        @JavascriptInterface public void nativeMinimap(boolean on) {
            final com.crestwood.ui.NativeHud nh = nativeHud;
            if (nh != null) nh.setMinimapOn(on);
        }

        /** [natif] option \"chat affiche\" de la roue : le fil Android suit. */
        @JavascriptInterface public void nativeChat(boolean on) {
            final com.crestwood.ui.NativeHud nh = nativeHud;
            if (nh != null) nh.setChatOn(on);
        }

        @JavascriptInterface public void ready() {
            SharedPreferences launcher = getSharedPreferences("crestwood_launcher", MODE_PRIVATE);
            String nick = launcher.getString("saved_nickname", "");
            JSONObject info = new JSONObject();
            try {
                if (nick != null && !nick.isEmpty()) info.put("name", nick);
                info.put("ready", 1);
            } catch (Exception ignored) { }
            hudJs("window.HudApp && HudApp.openFromNative(" + info + ")");
            if (hudMoney != Integer.MIN_VALUE) {
                hudJs("window.HudApp && HudApp.updateHudInfo && HudApp.updateHudInfo({money:" + hudMoney + "})");
            }
            if (!authBootstrapDone) {
                authBootstrapDone = true;
                runOnUiThread(() -> requestAuthOpenLater(2500));
            }
            final String objNow = lastObjJson;
            if (objNow != null) hudJs("window.ObjTracker && ObjTracker.set(" + JSONObject.quote(objNow) + ")");
            final String hotNow = lastHotbarJson;
            if (hotNow != null) hudJs("void 0");
            final String hudvNow = lastHudvJson;   // [v15] zone verte / ceinture / carburant
            if (hudvNow != null) hudJs("window.HudApp && HudApp.updateHudInfo && HudApp.updateHudInfo(" + hudvNow + ")");
            final String pendingInteract = lastInteractJson;
            if (pendingInteract != null) {
                hudJs("window.HudBridge && HudBridge.setInteract && HudBridge.setInteract(" + JSONObject.quote(pendingInteract) + ")");
            }
        }

        @JavascriptInterface public void setTouchBounds(String raw) {
            if (owner != null) owner.setTouchBounds(raw);
        }

        @JavascriptInterface public void setInteractionState(boolean chatOpen, boolean menuOpen) {
            if (owner != null) owner.setInteractive(chatOpen || menuOpen);
        }

        @JavascriptInterface public void setHudEditorOpen(boolean open) {
            if (owner != null) owner.setInteractive(open);
        }

        @JavascriptInterface public void setIdentityOpen(boolean open) {
            if (owner != null) owner.setInteractive(open);
        }

        @JavascriptInterface public void setIdentitySigning(boolean signing) {
            if (owner != null) owner.setInteractive(signing);
        }

        /** [v20] itineraire GPS calcule par la minimap -> chevrons 3D + balise d'arrivee dessines par le moteur. */
        @JavascriptInterface public void setGpsRoute(String data) {
            String d = data == null ? "" : data;
            if (d.length() > 60000) d = d.substring(0, 60000);
            if (!d.isEmpty() && !d.matches("[0-9.,;\\-]*")) return;
            try { setGpsWorld(d); } catch (UnsatisfiedLinkError e) { Log.w(TAG, "setGpsWorld indisponible"); }
        }

        @JavascriptInterface public void showAndroidKeyboard() {
            runOnUiThread(() -> { if (owner != null) owner.showKeyboard(); });
        }

        @JavascriptInterface public void hideAndroidKeyboard() {
            runOnUiThread(() -> { if (owner != null) owner.hideKeyboard(); });
        }

        @JavascriptInterface public void sendChatMessage(String message) {
            if (message == null) return;
            final String clean = message.trim();
            if (!clean.isEmpty()) runOnUiThread(() -> sendChatInput(clean));
        }

        @JavascriptInterface public void menuAction(String action) {
            if (action == null) return;
            // [v19b] roue compacte : "cmd:/xxx" = commande serveur (liste blanche, rien d'autre ne passe)
            if (action.startsWith("cmd:")) {
                final String c = action.substring(4).trim();
                if (WHEEL_COMMANDS.contains(c)) sendHudCommand(c);
                else Log.d(TAG, "commande de roue refusee: " + c);
                return;
            }
            switch (action) {
                case "phone": openPhonePage(); break;
                case "settings": openConfig(); break;
                case "garage": sendHudCommand("/garage"); break;   // [v15b] roue -> garage (partout)
                // [v18] nouvelles entrees de la roue
                case "jobs": sendHudCommand("/emploi"); break;      // bureau d'emploi
                case "wheel": openCwWheel(); break;
                case "papers": sendHudCommand("/papiers"); break;     // carte d'identite (ou GPS vers l'etat civil)
                case "anims": sendHudCommand(CMD_ANIMATIONS); break;
                case "quests": sendHudCommand("/quetes"); break;
                case "inventory": sendHudCommand(CMD_INVENTORY); break;
                case "map": openInteractionPage("map/index.html"); break;
                case "audio": sendHudCommand(CMD_AUDIO); break;
                // casque du menu rotatif : support / report (la page s'ouvre tout de suite, le serveur la remplit)
                case "report": runOnUiThread(() -> { openReportPage("{\"loading\":1}"); sendHudCommand("/repact open"); }); break;
                case "store": sendHudCommand(CMD_STORE); break;
                case "records": openInteractionPage("blazer/index.html"); break;
                // bouton RP du HUD : ouvre la tablette RP (le serveur la remplit)
                case "rp": runOnUiThread(() -> { openRpPage("{\"v\":\"hub\",\"loading\":1}"); sendHudCommand("/rpact open"); }); break;
                case "clothes": runOnUiThread(() -> { try { openClothesTest(); } catch (UnsatisfiedLinkError e) { Toast.makeText(SAMP.this, "Vêtements indisponibles sur cette version.", Toast.LENGTH_SHORT).show(); } }); break;
                default: Log.d(TAG, "menuAction inconnue: " + action);
            }
        }

        @JavascriptInterface public void systemAction(String action, String payload) {
            if (action == null || action.isEmpty()) return;
            if ("close".equals(action)) return;
            sendHudCommand(CMD_SYSTEM + " " + action + (payload == null || payload.isEmpty() ? "" : " " + payload));
        }

        @JavascriptInterface public void engineAction(String action) { sendHudCommand(CMD_ENGINE); }
        /** Tap sur l'icone de main : le serveur choisit lui-meme la cible la plus proche (banque, vehicule...). */
        @JavascriptInterface public void interactAction() { sendHudCommand(CMD_INTERACT); }
        @JavascriptInterface public void vehicleLockAction() { sendHudCommand(CMD_VEHICLE_LOCK); }
        @JavascriptInterface public void openAnimations() { sendHudCommand(CMD_ANIMATIONS); }

        @JavascriptInterface public void radioAction(String action, String value) {
            if (action == null || action.isEmpty()) return;
            sendHudCommand("/radioact " + action + (value == null || value.isEmpty() ? "" : " " + value));
        }

        /** Fleches de l'arme du HUD : arme precedente / suivante (touches SA-MP natives, voir game/pad.cpp). */
        @JavascriptInterface public void weaponAction(String action) {
            if ("next".equals(action)) dispatchVehicleControl("{\"control\":\"weaponNext\",\"pressed\":true}");
            else if ("prev".equals(action)) dispatchVehicleControl("{\"control\":\"weaponPrev\",\"pressed\":true}");
        }

        @JavascriptInterface public void phoneCallAction(String action, String phone) {
            // notification d'appel du HUD : decrocher ouvre le telephone sur l'ecran d'appel (rendu par la synchro)
            boolean accept = "accept".equals(action);
            sendHudCommand(accept ? CMD_CALL_ACCEPT : CMD_CALL_REJECT);
            if (accept) openPhonePage();
        }

        /** Camera du telephone : back (camera normale), selfie, left/right (tourner), in/out (zoom). */
        @JavascriptInterface public void phoneCamMode(String mode) {
            String m = mode == null ? "" : mode.replaceAll("[^a-z]", "");
            if (m.isEmpty() || m.length() > 7) return;
            sendHudCommand("/phoneact cam " + m);
        }

        // ---- Carte d'identité : stockage local (SharedPreferences) ----
        @JavascriptInterface public void openNativeIdCard(String name, String number, String sex, String date) {
            sendHudCommand("/papiers");   // le serveur renvoie la carte complete
        }

        @JavascriptInterface public void saveIdentityPhoto(String value) {
            identityPrefs().edit().putString("photo", value == null ? "" : value).apply();
        }

        @JavascriptInterface public void saveIdentitySignature(String value) {
            identityPrefs().edit().putString("signature", value == null ? "" : value).apply();
        }

        @JavascriptInterface public void requestIdentityAssets() {
            SharedPreferences prefs = identityPrefs();
            String photo = prefs.getString("photo", "");
            String signature = prefs.getString("signature", "");
            try {
                if (!photo.isEmpty()) {
                    JSONObject event = new JSONObject().put("type", "photo").put("value", photo);
                    hudJs("window.HudApp && HudApp.receiveIdentityEvent(" + event + ")");
                }
                if (!signature.isEmpty()) {
                    hudJs("window.HudApp && HudApp.receiveIdentityEvent(" + new JSONObject().put("type", "signature_start").put("chunks", 1) + ")");
                    hudJs("window.HudApp && HudApp.receiveIdentityEvent(" + new JSONObject().put("type", "signature_chunk").put("idx", 0).put("value", signature) + ")");
                    hudJs("window.HudApp && HudApp.receiveIdentityEvent(" + new JSONObject().put("type", "signature_end") + ")");
                }
            } catch (Exception ignored) { }
        }

        // ---- Caméra (carte d'identité et téléphone) ----
        @JavascriptInterface public void openRgCamera() { }
        @JavascriptInterface public void closeRgCamera() { }

        @JavascriptInterface public void captureRgPhoto(int left, int top, int width, int height, int innerWidth, int innerHeight) {
            captureGameRegion(left, top, width, height, innerWidth, innerHeight);
        }

        /** Le déplacement du cadre pilote la caméra du jeu : non branché côté moteur natif pour l'instant. */
        @JavascriptInterface public void adjustRgCamera(int dx, int dy) { }

        /** Appelé par le HUD quand la caméra du téléphone se ferme (photo prise ou annulée). */
        @JavascriptInterface public void phoneCameraDone(boolean saved) { closePhoneCamera(); }
    }

    private void dispatchVehicleControl(String payload) {
        try {
            JSONObject data = new JSONObject(payload == null ? "{}" : payload);
            String control = data.optString("control", "");
            boolean pressed = data.optBoolean("pressed", false);
            int id;
            switch (control) {
                case "left": id = 1; break;
                case "right": id = 2; break;
                case "accelerate": id = 3; break;
                case "brake": id = 4; break;
                case "handbrake": id = 5; break;
                case "horn": id = 6; break;
                case "sprint": id = 7; break;
                case "jump": id = 8; break;
                case "crouch": id = 9; break;
                case "enter": id = 10; break;
                case "fire": id = 11; break;
                case "aim": id = 12; break;
                case "weaponNext": id = 13; break;
                case "weaponPrev": id = 14; break;
                case "passenger": id = 15; break;
                case "camera": id = 16; break;
                case "customControls": id = 20; break;
                case "release": id = 0; break;
                default: return;
            }
            setVehicleControl(id, pressed);
        } catch (Throwable t) {
            Log.e(TAG, "dispatchVehicleControl", t);
        }
    }

    /** [v21] clavier ouvert / ferme : la page remonte juste ce qu'il faut pour que le champ reste visible. */
    private static final String KB_LIFT_JS = "(function(kb){try{var b=document.body;if(!b)return;var el=document.activeElement;"
            + "var t=el&&(el.tagName||'').toLowerCase();var typing=el&&(t==='input'||t==='textarea'||el.isContentEditable);"
            + "if(kb>0&&typing){var r=el.getBoundingClientRect();var lim=window.innerHeight-kb-10;var d=r.bottom>lim?Math.min(Math.max(0,r.top-8),r.bottom-lim):0;"
            + "if(d>0){b.style.transition='transform .14s ease-out';b.style.transform='translateY(-'+Math.round(d)+'px)';return;}}"
            + "b.style.transform='';}catch(e){}})(";
    private int lastKbCss = -1;

    @Override
    public void onHeightChanged(int orientation, int height) {
        if (nativeHud != null) nativeHud.setKeyboardHeight(height);
        if (androidInputActive) {
            if (height > 0) { androidInputKbSeen = true; runOnUiThread(() -> liftChatInput(height)); }
            else if (androidInputKbSeen) {   // clavier ferme (retour) sans envoyer : on annule la saisie
                runOnUiThread(() -> {
                    if (!androidInputActive) return;
                    closeAndroidInput();
                    try { cancelKeyboardInput(); } catch (Throwable t) { Log.w(TAG, "cancelKeyboardInput", t); }
                });
            }
        }
        final float d = Math.max(1f, getResources().getDisplayMetrics().density);
        final int css = Math.max(0, Math.round(height / d));
        if (css == lastKbCss) return;
        lastKbCss = css;
        runOnUiThread(() -> {
            String js = KB_LIFT_JS + css + ")";
            if (hudMain != null) hudMain.evaluateJavascript(js, null);
            if (hudPanel != null && hudPanel != hudMain) hudPanel.evaluateJavascript(js, null);
        });
    }
}
