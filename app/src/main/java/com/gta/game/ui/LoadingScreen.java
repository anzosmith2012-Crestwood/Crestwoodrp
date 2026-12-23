package com.gta.game.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Html;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.rockstargames.oswrapper.DataInstaller;

import java.util.Locale;

/** Ecran de chargement 100 % vues Android (sans WebView) : video en fond, progression, musique. */
public class LoadingScreen {
    private static final String TAG = "LoadingScreen";
    private static final String VIDEO = "common/cine.mp4";
    private static final String MUSIC = "loading/music/calme.mp3";
    private static final int BLUE = 0xFF2F7BFF;

    // Filet de securite : si le jeu ne ferme pas l'ecran (dialogue, spawn...), on le ferme tout seul apres 30 s.
    private static final long MAX_WAIT_MS = 30_000L;
    private static final long FADE_MS = 350L;
    private static final long MIN_FIRST_SHOW_MS = 5_000L;
    private static final long TIP_MS = 6_000L;
    private static final long SKIP_DELAY_MS = 12_000L;

    private static final String[] TIPS_FR = {
            "Le roleplay, c'est d'abord ton personnage : /me et /do d\u00e9crivent tes actions.",
            "Pense \u00e0 manger et \u00e0 boire : ta sant\u00e9 en d\u00e9pend.",
            "Tes v\u00e9hicules t'attendent : retrouve-les avec /garage.",
            "Une question, un souci ? /report pr\u00e9vient le staff.",
            "Les zones vertes sont prot\u00e9g\u00e9es : aucune violence.",
    };
    private static final String[] TIPS_EN = {
            "Roleplay starts with your character: /me and /do describe your actions.",
            "Remember to eat and drink: your health depends on it.",
            "Your vehicles are waiting: find them with /garage.",
            "A question or a problem? /report alerts the staff.",
            "Green zones are protected: no violence.",
    };

    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final long firstShownAt = SystemClock.elapsedRealtime();
    private final boolean english;

    private FrameLayout root;
    private TextureView video;
    private Surface surface;
    private MediaPlayer videoPlayer;
    private MediaPlayer musicPlayer;
    private TextView status;
    private TextView detail;
    private TextView percentView;
    private TextView tip;
    private ProgressBar bar;
    private Button retry;
    private Button skip;

    private boolean completed;
    private boolean hiding;
    private boolean minShowElapsed;
    private boolean destroyed;
    private int tipIndex;

    private final Runnable delayedHide = this::hide;
    private final Runnable showSkip = () -> { if (skip != null) skip.setVisibility(View.VISIBLE); };
    private final Runnable nextTip = new Runnable() {
        @Override public void run() {
            String[] tips = english ? TIPS_EN : TIPS_FR;
            if (tip != null) tip.setText(tips[tipIndex++ % tips.length]);
            handler.postDelayed(this, TIP_MS);
        }
    };

    public LoadingScreen(Activity activity) {
        this.activity = activity;
        english = "en".equals(activity.getSharedPreferences("crestwood_welcome", Context.MODE_PRIVATE)
                .getString("cw.lang", "fr"));
        buildViews();
        startMedia();
        handler.post(nextTip);

        DataInstaller.setListener(new DataInstaller.Listener() {
            @Override public void onProgress(final int percent, final String phase, final long done, final long total) {
                runOnUiThread(() -> showProgress(percent, phase, done, total));
            }
            @Override public void onComplete(java.io.File dir) {
                runOnUiThread(() -> {
                    completed = true;
                    // Data prete : on reste affiche (connexion au serveur) jusqu'a ce que le jeu appelle hide().
                    showConnecting();
                });
            }
            @Override public void onError(final String message, Throwable error) {
                runOnUiThread(() -> showError(message));
            }
        });
        DataInstaller.prepare(activity);
    }

    // ---------------------------------------------------------------- interface

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    private TextView text(float sizeSp, int color) {
        TextView t = new TextView(activity);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setShadowLayer(8f, 0f, 2f, 0xCC000000);
        return t;
    }

    private Button button(String label) {
        Button b = new Button(activity);
        b.setText(label);
        b.setTextColor(0xFFFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(BLUE);
        bg.setCornerRadius(dp(22));
        b.setBackground(bg);
        b.setPadding(dp(20), 0, dp(20), 0);
        b.setVisibility(View.GONE);
        return b;
    }

    private void buildViews() {
        root = new FrameLayout(activity);
        root.setBackgroundColor(0xFF050814);
        root.setClickable(true); // le joueur ne touche pas le jeu a travers l'ecran

        video = new TextureView(activity);
        video.setAlpha(0f); // visible seulement a la premiere image : ni flash, ni icone "play"
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
                surface = new Surface(texture);
                startVideo();
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) { cropVideo(); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                releaseVideo();
                if (surface != null) { surface.release(); surface = null; }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) { }
        });
        root.addView(video, new FrameLayout.LayoutParams(-1, -1));

        View shade = new View(activity);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF2050814, 0x66050814, 0x33050814}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(36), 0, dp(36), dp(20));

        TextView title = text(38, 0xFFFFFFFF);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD_ITALIC);
        title.setText(Html.fromHtml("CREST<font color='#2F7BFF'>WOOD</font>"));
        column.addView(title);

        TextView subtitle = text(11, 0xFFC9D4EA);
        subtitle.setLetterSpacing(0.6f);
        subtitle.setText("ROLEPLAY");
        column.addView(subtitle);

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.BOTTOM);
        row.setPadding(0, dp(18), 0, dp(6));
        status = text(14, 0xFFFFFFFF);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setText(english ? "Preparing\u2026" : "Pr\u00e9paration\u2026");
        row.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));
        percentView = text(20, 0xFFFFFFFF);
        percentView.setTypeface(Typeface.DEFAULT, Typeface.BOLD_ITALIC);
        row.addView(percentView);
        column.addView(row, new LinearLayout.LayoutParams(-1, -2));

        bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(BLUE));
        bar.setIndeterminateTintList(ColorStateList.valueOf(BLUE));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
        column.addView(bar, new LinearLayout.LayoutParams(-1, dp(6)));

        detail = text(11, 0xFFC9D4EA);
        column.addView(detail);

        tip = text(12, 0xFFFFFFFF);
        tip.setPadding(0, dp(10), 0, 0);
        column.addView(tip);

        root.addView(column, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        LinearLayout actions = new LinearLayout(activity);
        retry = button(english ? "RETRY" : "R\u00c9ESSAYER");
        retry.setOnClickListener(v -> {
            retry.setVisibility(View.GONE);
            status.setText(english ? "Preparing\u2026" : "Pr\u00e9paration\u2026");
            detail.setText("");
            DataInstaller.repair(activity);
        });
        skip = button(english ? "ENTER THE GAME" : "ENTRER EN JEU");
        skip.setOnClickListener(v -> hide(true));
        actions.addView(retry, new LinearLayout.LayoutParams(-2, dp(44)));
        actions.addView(skip, new LinearLayout.LayoutParams(-2, dp(44)));
        FrameLayout.LayoutParams top = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        top.setMargins(0, dp(20), dp(28), 0);
        root.addView(actions, top);

        activity.addContentView(root, new ViewGroup.LayoutParams(-1, -1));
    }

    // ---------------------------------------------------------------- etats

    private void showProgress(int percent, String phase, long done, long total) {
        if (root == null || completed) return;
        int p = Math.max(0, Math.min(100, percent));
        retry.setVisibility(View.GONE);
        bar.setIndeterminate(false);
        bar.setProgress(p);
        percentView.setText(p + " %");
        status.setText(phase == null ? "" : phase);
        detail.setText(total > 0
                ? String.format(Locale.FRANCE, "%.0f / %.0f Mo", done / 1048576.0, total / 1048576.0)
                : "");
    }

    private void showConnecting() {
        if (root == null) return;
        retry.setVisibility(View.GONE);
        bar.setIndeterminate(true);
        percentView.setText("");
        status.setText(english ? "Connecting to the server" : "Connexion au serveur");
        detail.setText(english ? "Loading the world\u2026" : "Chargement du monde\u2026");
        handler.removeCallbacks(delayedHide);
        handler.postDelayed(delayedHide, MAX_WAIT_MS);
        handler.removeCallbacks(showSkip);
        handler.postDelayed(showSkip, SKIP_DELAY_MS);
    }

    private void showError(String message) {
        if (root == null) return;
        bar.setIndeterminate(false);
        percentView.setText("");
        status.setText(english ? "Installation paused" : "Installation en pause");
        detail.setText(message == null ? "" : message);
        retry.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------------- video et musique

    private void startMedia() {
        startVideo();
        if (musicPlayer != null) return;
        MediaPlayer mp = new MediaPlayer();
        try (AssetFileDescriptor afd = activity.getAssets().openFd(MUSIC)) {
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setLooping(true);
            mp.setVolume(0.6f, 0.6f);
            mp.setOnPreparedListener(MediaPlayer::start);
            mp.prepareAsync();
            musicPlayer = mp;
        } catch (Exception e) {
            Log.w(TAG, "musique indisponible : " + e);
            mp.release();
        }
    }

    private void startVideo() {
        if (surface == null || videoPlayer != null) return;
        MediaPlayer mp = new MediaPlayer();
        try (AssetFileDescriptor afd = activity.getAssets().openFd(VIDEO)) {
            mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener((p, w, h) -> cropVideo());
            mp.setOnInfoListener((p, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && video != null) video.setAlpha(1f);
                return false;
            });
            mp.setOnPreparedListener(MediaPlayer::start);
            mp.prepareAsync();
            videoPlayer = mp;
        } catch (Exception e) {
            Log.w(TAG, "video indisponible : " + e);
            mp.release();
        }
    }

    /** La video remplit l'ecran sans etre deformee. */
    private void cropVideo() {
        if (videoPlayer == null || video == null) return;
        float vw = video.getWidth(), vh = video.getHeight();
        float w = videoPlayer.getVideoWidth(), h = videoPlayer.getVideoHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float scale = Math.max(vw / w, vh / h);
        Matrix m = new Matrix();
        m.setScale(w * scale / vw, h * scale / vh, vw / 2f, vh / 2f);
        video.setTransform(m);
    }

    private void releaseVideo() {
        if (videoPlayer != null) { videoPlayer.release(); videoPlayer = null; }
        if (video != null) video.setAlpha(0f);
    }

    private void releaseMedia() {
        releaseVideo();
        if (musicPlayer != null) { musicPlayer.release(); musicPlayer = null; }
    }

    // ---------------------------------------------------------------- affichage

    private void runOnUiThread(Runnable action) {
        if (!destroyed) activity.runOnUiThread(action);
    }

    public void hide() { hide(false); }

    private void hide(boolean force) {
        if (root == null || root.getVisibility() != View.VISIBLE || hiding) return;
        if (!force && !minShowElapsed) {
            final long remaining = MIN_FIRST_SHOW_MS - (SystemClock.elapsedRealtime() - firstShownAt);
            if (remaining > 0) {
                handler.removeCallbacks(delayedHide);
                handler.postDelayed(delayedHide, remaining);
                return;
            }
        }
        minShowElapsed = true;
        handler.removeCallbacksAndMessages(null);
        hiding = true;
        root.animate().alpha(0f).setDuration(FADE_MS).withEndAction(() -> {
            hiding = false;
            if (root == null) return;
            releaseMedia(); // libere la video et la musique pendant le jeu
            root.setVisibility(View.GONE);
            root.setAlpha(1f);
        }).start();
    }

    public void show() {
        if (root == null) return;
        if (hiding) { // un fondu est en cours : on l'annule et on reste affiche
            root.animate().cancel();
            hiding = false;
            root.setAlpha(1f);
        } else if (root.getVisibility() == View.VISIBLE) {
            return;
        }
        root.setVisibility(View.VISIBLE);
        skip.setVisibility(View.GONE);
        startMedia();
        handler.removeCallbacks(nextTip);
        handler.post(nextTip);
        if (completed) showConnecting();
    }

    public void destroy() {
        destroyed = true;
        handler.removeCallbacksAndMessages(null);
        releaseMedia();
        if (root != null && root.getParent() instanceof ViewGroup) {
            ((ViewGroup) root.getParent()).removeView(root);
        }
        root = null;
    }
}
