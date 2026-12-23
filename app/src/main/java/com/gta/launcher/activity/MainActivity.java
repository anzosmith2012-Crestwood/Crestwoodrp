package com.gta.launcher.activity;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.gta.game.R;
import com.gta.launcher.ui.IntroOverlay;
import com.rockstargames.oswrapper.DataInstaller;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    private static final String SERVER_HOST = "51.38.205.167";
    private static final int SERVER_PORT = 15118;
    private static final String LAUNCHER_PREFERENCES = "crestwood_launcher";
    private static final String SAVED_NICKNAME_KEY = "saved_nickname";
    private static final String LOADING_URL = "file:///android_asset/loading/index.html";
    private static int sRenderGoneCount = 0;   // [v19] recreations apres perte du moteur de rendu WebView

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Button startButton;
    private EditText firstInput;
    private EditText lastInput;
    private TextView authorText;
    private TextView connectionStatus;
    private FrameLayout updateOverlay;
    private WebView updateWebView;
    private volatile boolean dataReady;
    private volatile int lastUpdatePercent = -1;
    private volatile long lastProgressBytes = -1L;
    private volatile long lastProgressAtMs;
    private volatile long lastRenderedProgressAtMs;
    private ActivityResultLauncher<Intent> allFilesAccessLauncher;
    private ActivityResultLauncher<String> legacyStorageAccessLauncher;
    private boolean storageAccessRequestOpen;
    private IntroOverlay introOverlay;
    private boolean loadingPageLoaded;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Vocal de proximite (SampVoice) : autorisation du micro demandee des le launcher
        if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(new String[] { android.Manifest.permission.RECORD_AUDIO }, 7700); } catch (Exception ignored) { }
        }
        try {
            setFullScreenMode();
            setContentView(R.layout.main_activity);
            initViews();
            initializeStorageAccessLaunchers();
            setupClickListeners();
            initializeUpdateScreen();
            // Generique (image + nom du studio + musique) avant l'ecran de chargement et la page JOUER.
            introOverlay = IntroOverlay.showIfNeeded(this, this::onIntroFinished);
            if (introOverlay == null) {
                loadLoadingPage();
                startDataInstallation();
            }
        } catch (Exception error) {
            Log.e(TAG, "Falha criando o Launcher", error);
            finish();
        }
    }

    private void initViews() {
        startButton = findViewById(R.id.startButton);
        firstInput = findViewById(R.id.firstInput);
        lastInput = findViewById(R.id.lastInput);
        authorText = findViewById(R.id.authorText);
        connectionStatus = findViewById(R.id.connectionStatus);
        restoreAndPersistNickname();
        setStartEnabled(false);
        showHtmlHome();
    }

    /** Accueil HTML : les vues natives restent dessous et gardent la logique (pseudo, JOUER, liens). */
    private void showHtmlHome() {
        View bg = findViewById(R.id.homeBackground);
        if (bg == null) return;
        android.view.ViewGroup root = (android.view.ViewGroup) bg.getParent();
        WebView home = new WebView(this);
        home.getSettings().setJavaScriptEnabled(true);
        home.setBackgroundColor(Color.BLACK);
        home.addJavascriptInterface(new HomeBridge(), "AndroidHome");
        root.addView(home, new android.view.ViewGroup.LayoutParams(-1, -1));
        home.loadUrl("file:///android_asset/home/index.html");
    }

    private final class HomeBridge {
        @android.webkit.JavascriptInterface public String pseudo() {
            return getSharedPreferences(LAUNCHER_PREFERENCES, MODE_PRIVATE).getString(SAVED_NICKNAME_KEY, "");
        }
        @android.webkit.JavascriptInterface public void setPseudo(String f, String l) {
            runOnUiThread(() -> { firstInput.setText(f); lastInput.setText(l); });
        }
        @android.webkit.JavascriptInterface public void jouer() {
            runOnUiThread(() -> {
                if (startButton.isEnabled()) startButton.performClick();
                else Toast.makeText(MainActivity.this, "Préparation des données en cours…", Toast.LENGTH_SHORT).show();
            });
        }
        @android.webkit.JavascriptInterface public void lien(int i) {
            int[] ids = {R.id.planetButton, R.id.youtubeButton, R.id.discordButton};
            if (i >= 0 && i < ids.length) runOnUiThread(() -> findViewById(ids[i]).performClick());
        }
    }

    /** [v22] Prenom + Nom -> "Prenom_Nom" (lettres seulement, majuscule initiale, 24 car. max). */
    private static String cleanPart(CharSequence v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (Character.isLetter(c) && c < 0x250) sb.append(c);
        }
        if (sb.length() == 0) return "";
        String t = sb.toString().toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(t.charAt(0)) + t.substring(1);
    }

    private String buildNickname() {
        String f = cleanPart(firstInput == null ? "" : firstInput.getText());
        String l = cleanPart(lastInput == null ? "" : lastInput.getText());
        if (f.isEmpty() || l.isEmpty()) return "";
        String n = f + "_" + l;
        return n.length() > 24 ? n.substring(0, 24) : n;
    }

    private void restoreAndPersistNickname() {
        if (firstInput == null || lastInput == null) return;
        SharedPreferences preferences = getSharedPreferences(LAUNCHER_PREFERENCES, MODE_PRIVATE);
        String saved = preferences.getString(SAVED_NICKNAME_KEY, "");
        int us = saved.indexOf('_');
        if (us > 0 && us < saved.length() - 1) {
            firstInput.setText(saved.substring(0, us));
            lastInput.setText(saved.substring(us + 1).replace("_", ""));
        }
        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable value) {
                String n = buildNickname();
                if (!n.isEmpty()) {
                    getSharedPreferences(LAUNCHER_PREFERENCES, MODE_PRIVATE).edit()
                            .putString(SAVED_NICKNAME_KEY, n).apply();
                }
            }
        };
        firstInput.addTextChangedListener(watcher);
        lastInput.addTextChangedListener(watcher);
    }

    /** [v38] RAM : la WebView de l'ecran de mise a jour n'existe que pendant l'affichage de l'overlay. */
    private void createUpdateWebView() {
        updateWebView = new WebView(this);
        updateWebView.setBackgroundColor(Color.TRANSPARENT);
        updateWebView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        updateWebView.setVerticalScrollBarEnabled(false);
        updateWebView.setHorizontalScrollBarEnabled(false);
        WebSettings settings = updateWebView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);   // [v21] langue + reglement memorises
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        // [v22] le lecteur de musique est masque : la musique doit demarrer toute seule (sinon Android la bloque
        // tant que le joueur n'a pas appuye sur le bouton lecture, qui n'existe plus)
        settings.setMediaPlaybackRequiresUserGesture(false);
        updateWebView.addJavascriptInterface(new LauncherUpdateBridge(), "AndroidLoading");
        updateWebView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) { renderUpdateState(); }
            // [v19] moteur de rendu perdu : on recree l'ecran (2 fois max) au lieu de laisser Android fermer l'appli
            @Override public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                Log.e("Launcher", "[webview] moteur de rendu perdu");
                runOnUiThread(() -> {
                    try {
                        ViewGroup parent = (ViewGroup) view.getParent();
                        if (parent != null) parent.removeView(view);
                        view.destroy();
                    } catch (Throwable ignored) { }
                    if (!isFinishing() && sRenderGoneCount++ < 2) recreate();
                });
                return true;
            }
        });
        updateOverlay.addView(updateWebView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void releaseUpdateWebView() {
        WebView w = updateWebView;
        if (w == null) return;
        updateWebView = null;
        loadingPageLoaded = false;
        try {
            w.stopLoading();
            w.removeJavascriptInterface("AndroidLoading");
            ViewGroup par = (ViewGroup) w.getParent();
            if (par != null) par.removeView(w);
            w.destroy();
        } catch (Throwable ignored) { }
    }

    private void showUpdateOverlay() {
        if (updateOverlay == null) return;
        if (updateWebView == null) {
            createUpdateWebView();
            loadLoadingPage();
        }
        updateOverlay.setVisibility(View.VISIBLE);
    }

    private void initializeUpdateScreen() {
        updateOverlay = new FrameLayout(this);
        updateOverlay.setBackgroundColor(Color.rgb(5, 5, 6));
        createUpdateWebView();
        addContentView(updateOverlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        DataInstaller.setListener(new DataInstaller.Listener() {
            @Override public void onProgress(int percent, String phase, long done, long total) {
                long now = SystemClock.elapsedRealtime();
                boolean isFinal = percent >= 100 || (total > 0L && done >= total);
                boolean changedPercent = percent != lastUpdatePercent;
                boolean renderIntervalReached = now - lastRenderedProgressAtMs >= 350L;
                if (!isFinal && !changedPercent && !renderIntervalReached) return;
                long speed = 0L;
                if (phase != null && phase.startsWith("Téléchargement des") && lastProgressBytes >= 0L && done > lastProgressBytes && now > lastProgressAtMs) {
                    speed = (done - lastProgressBytes) * 1000L / (now - lastProgressAtMs);
                }
                lastUpdatePercent = percent;
                lastProgressBytes = done;
                lastProgressAtMs = now;
                lastRenderedProgressAtMs = now;
                final long reportedSpeed = speed;
                runOnUiThread(() -> evaluateUpdate("window.LoadingBridge&&LoadingBridge.setProgress(" + percent + "," + quoteJs(phase) + "," + done + "," + total + "," + reportedSpeed + ")"));
            }
            @Override public void onComplete(File root) {
                dataReady = DataInstaller.isInstallReady(MainActivity.this);
                runOnUiThread(() -> {
                    if (!dataReady) {
                        showRecoverableError("Installation incomplète. Appuyez sur JOUER pour réparer.");
                        return;
                    }
                    if (connectionStatus != null) connectionStatus.setText("Données à jour et validées");
                    showReadyThenHome();
                });
            }
            @Override public void onError(String message, Throwable error) {
                dataReady = false;
                runOnUiThread(() -> showRecoverableError(message));
            }
        });
    }

    private void onIntroFinished() {
        introOverlay = null;
        loadLoadingPage();
        startDataInstallation();
    }

    private void loadLoadingPage() {
        if (loadingPageLoaded || updateWebView == null) return;
        loadingPageLoaded = true;
        updateWebView.loadUrl(LOADING_URL);
    }

    private void initializeStorageAccessLaunchers() {
        allFilesAccessLauncher = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            storageAccessRequestOpen = false;
            startDataInstallation();
        });
        legacyStorageAccessLauncher = registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            storageAccessRequestOpen = false;
            startDataInstallation();
        });
    }

    private void startDataInstallation() {
        if (DataInstaller.hasSharedStorageAccess(this)) {
            storageAccessRequestOpen = false;
            evaluateUpdate("window.LoadingBridge&&LoadingBridge.storageAccessGranted()");
            DataInstaller.prepare(this);
            return;
        }
        setStartEnabled(false);
        evaluateUpdate("window.LoadingBridge&&LoadingBridge.storageAccessRequired()");
        if (storageAccessRequestOpen) return;
        storageAccessRequestOpen = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.parse("package:" + getPackageName()));
                allFilesAccessLauncher.launch(intent);
            } catch (Exception error) {
                storageAccessRequestOpen = false;
                Log.e(TAG, "Falha abrindo a autorização de armazenamento", error);
                evaluateUpdate("window.LoadingBridge&&LoadingBridge.error(" + quoteJs("Impossible d'ouvrir l'autorisation de stockage.") + ")");
            }
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            legacyStorageAccessLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
    }

    private void renderUpdateState() {
        if (!DataInstaller.hasSharedStorageAccess(this)) {
            evaluateUpdate("window.LoadingBridge&&LoadingBridge.storageAccessRequired()");
        } else if (DataInstaller.isReady() && DataInstaller.isInstallReady(this)) {
            dataReady = true;
            showReadyThenHome();
        } else if (!TextUtils.isEmpty(DataInstaller.getErrorMessage())) {
            showRecoverableError(DataInstaller.getErrorMessage());
        }
    }

    private void showReadyThenHome() {
        if (!dataReady || updateWebView == null) return;
        lastUpdatePercent = 100;
        updateWebView.evaluateJavascript("window.LoadingBridge&&LoadingBridge.ready()", value ->
                handler.postDelayed(this::hideUpdateScreen, 2500L));
    }

    private void showRecoverableError(String message) {
        dataReady = false;
        setStartEnabled(false);
        if (connectionStatus != null) connectionStatus.setText("Installation interrompue. Réparez les données pour continuer.");
        showUpdateOverlay();
        evaluateUpdate("window.LoadingBridge&&LoadingBridge.error(" + quoteJs(message) + ")");
    }

    private void hideUpdateScreen() {
        if (!dataReady || !DataInstaller.isInstallReady(this)) return;
        if (updateOverlay != null) updateOverlay.setVisibility(View.GONE);
        releaseUpdateWebView();   // [v38] libere la WebView (et la musique) pendant le jeu
        setStartEnabled(true);
    }

    private void beginDataRepair(String message) {
        if (!DataInstaller.hasSharedStorageAccess(this)) {
            startDataInstallation();
            return;
        }
        if (DataInstaller.isInstalling()) {
            Toast.makeText(this, "L'installation des données est toujours en cours.", Toast.LENGTH_SHORT).show();
            return;
        }
        dataReady = false;
        lastUpdatePercent = -1;
        lastProgressBytes = -1L;
        lastProgressAtMs = 0L;
        lastRenderedProgressAtMs = 0L;
        handler.removeCallbacksAndMessages(null);
        setStartEnabled(false);
        if (connectionStatus != null) connectionStatus.setText("Réparation des données du jeu...");
        showUpdateOverlay();
        DataInstaller.repair(this);
    }

    private void evaluateUpdate(String script) {
        if (updateWebView != null && updateOverlay != null && updateOverlay.getVisibility() == View.VISIBLE) {
            updateWebView.evaluateJavascript(script, null);
        }
    }

    private void setStartEnabled(boolean enabled) {
        if (startButton == null) return;
        startButton.setEnabled(enabled);
        startButton.setAlpha(enabled ? 1f : 0.55f);
        if (enabled) startButton.setText("JOUER");
    }

    private void startGame() {
        if (!dataReady || !DataInstaller.isInstallReady(this)) {
            beginDataRepair("Les données du jeu sont incomplètes. Réparation de l'installation...");
            return;
        }
        try {
            String nickname = buildNickname();
            if (TextUtils.isEmpty(nickname)) {
                Toast.makeText(this, "Entre ton prénom et ton nom (lettres uniquement)", Toast.LENGTH_LONG).show();
                if (firstInput != null) firstInput.requestFocus();
                return;
            }
            getSharedPreferences(LAUNCHER_PREFERENCES, MODE_PRIVATE).edit()
                    .putString(SAVED_NICKNAME_KEY, nickname).apply();
            writeServerSettings(nickname);
            startButton.setEnabled(false);
            startButton.setText("...");
            // 64 bits : moteur 2.11 (com.gta.game.SAMP, libGame.so) ; 32 bits : moteur 2.10 (com.gta.game32.SAMP, libGTASA.so)
            // (essai du moteur 2.10 en 64 bits abandonne le 31/10 : incompatible avec la data 2.11)
            Class<?> gameClass = android.os.Process.is64Bit() ? com.gta.game.SAMP.class : com.gta.game32.SAMP.class;
            if (!android.os.Process.is64Bit()) {
                com.gta.game32.CrashLog.bind(this);
                com.gta.game32.CrashLog.startSession("launcher");
                com.gta.game32.CrashLog.log("Lancement du client 32 bits, donnees : " + DataInstaller.getTargetDirectory(this));
            }
            Intent gameIntent = new Intent(this, gameClass);
            gameIntent.putExtra("nickname", nickname);
            gameIntent.putExtra("server_host", SERVER_HOST);
            gameIntent.putExtra("server_port", SERVER_PORT);
            startActivity(gameIntent);
        } catch (Exception error) {
            Log.e(TAG, "Falha iniciando jogo", error);
            setStartEnabled(true);
            Toast.makeText(this, "Não foi possível iniciar o jogo", Toast.LENGTH_LONG).show();
        }
    }

    private void writeServerSettings(String nickname) throws IOException {
        File base = DataInstaller.getTargetDirectory(this);
        if (base == null) throw new IOException("Diretório da data indisponível");
        File directory = new File(base, "SAMP");
        if (!directory.exists() && !directory.mkdirs() && !directory.exists()) {
            throw new IOException("Impossible de créer la configuration de SAMP");
        }
        try (FileWriter writer = new FileWriter(new File(directory, "settings.ini"), false)) {
            writer.write("[client]\n");
            writer.write("name=" + nickname.replace("\n", "").replace("\r", "") + "\n");
            writer.write("host=" + SERVER_HOST + "\n");
            writer.write("port=" + SERVER_PORT + "\n");
            // [gui] : la position du chat SA-MP ne sert qu'au client 32 bits (le 64 bits utilise le chat du HUD HTML) ;
            // on le decale a droite de la minimap HTML et sous le logo pour ne rien recouvrir.
            writer.write("password=\nversion=0.3.7\n\n[debug]\ndebug=false\nonline=true\n\n[gui]\nVoiceChatEnable=true\n"
                    + "ChatPosX=440\nChatPosY=120\nChatSizeX=760\nChatSizeY=210\nChatMaxMessages=6\n");
        }
    }

    private void setupClickListeners() {
        if (startButton != null) startButton.setOnClickListener(view -> {
            view.animate().scaleX(0.9f).scaleY(0.9f).setDuration(100).withEndAction(
                    () -> view.animate().scaleX(1f).scaleY(1f).setDuration(100).start()).start();
            startGame();
        });
        if (authorText != null) authorText.setOnClickListener(view -> openExternal("https://t.me/kuzia15"));
        View planet = findViewById(R.id.planetButton);
        View youtube = findViewById(R.id.youtubeButton);
        View discord = findViewById(R.id.discordButton);
        if (planet != null) planet.setOnClickListener(view -> openExternal("https://www.google.com"));
        if (youtube != null) youtube.setOnClickListener(view -> openExternal("https://www.youtube.com"));
        if (discord != null) discord.setOnClickListener(view -> openExternal("https://discord.com"));
    }

    private void openExternal(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception error) { Log.e(TAG, "Falha abrindo link", error); }
    }

    private static String quoteJs(String value) {
        if (value == null) return "\"\"";
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ") + "\"";
    }

    private void setFullScreenMode() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams params = getWindow().getAttributes();
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(params);
        }
        if (getSupportActionBar() != null) getSupportActionBar().hide();
    }

    public static void hideKeyboard(Activity activity) {
        InputMethodManager inputManager = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        View focus = activity.getCurrentFocus();
        if (inputManager != null && focus != null) inputManager.hideSoftInputFromWindow(focus.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS);
    }

    private final class LauncherUpdateBridge {
        @JavascriptInterface public void start() { DataInstaller.prepare(MainActivity.this); }
        @JavascriptInterface public void retry() { runOnUiThread(() -> beginDataRepair("Tentative de réparation des données du jeu...")); }
        // [v21] memoire native du premier lancement (cw.lang / cw.rules)
        @JavascriptInterface public String getPref(String key) {
            if (key == null || !key.matches("cw\\.[a-z]{1,12}")) return "";
            return getSharedPreferences("crestwood_welcome", MODE_PRIVATE).getString(key, "");
        }
        @JavascriptInterface public void setPref(String key, String value) {
            if (key == null || !key.matches("cw\\.[a-z]{1,12}") || value == null || value.length() > 32) return;
            getSharedPreferences("crestwood_welcome", MODE_PRIVATE).edit().putString(key, value).apply();
        }
    }

    @Override protected void onPause() {
        if (introOverlay != null) introOverlay.pause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (introOverlay != null) introOverlay.resume();
    }

    @Override protected void onDestroy() {
        if (introOverlay != null) { introOverlay.release(); introOverlay = null; }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
