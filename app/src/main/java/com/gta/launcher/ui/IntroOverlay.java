package com.gta.launcher.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.gta.game.R;

/**
 * Generique de lancement : image Crestwood + nom du studio + musique, affiche une fois
 * au demarrage du launcher, avant l'ecran de chargement / la page JOUER.
 * Un appui sur l'ecran passe le generique.
 */
public final class IntroOverlay {
    private static final String TAG = "IntroOverlay";

    // ---- Reglages faciles a modifier ----
    private static final long FADE_IN_IMAGE_MS = 1100L;   // apparition de l'image
    private static final long STUDIO_NAME_AT_MS = 1500L;  // apparition du nom du studio
    private static final long PRESENTS_AT_MS = 2700L;     // apparition de "présente"
    private static final long TOTAL_MS = 7500L;           // duree totale du generique
    private static final long FADE_OUT_MS = 1100L;        // fondu final (image + musique)
    private static final int MUSIC_START_MS = 0;          // point de depart dans la musique
    private static final float MUSIC_VOLUME = 0.9f;

    private static boolean shownThisProcess;

    private final Activity activity;
    private final Runnable onFinished;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private ImageView image;
    private LinearLayout textBox;
    private TextView presents;
    private TextView skipHint;
    private TextView copyright;
    private MediaPlayer player;
    private boolean finished;
    private boolean fadingOut;

    private IntroOverlay(Activity activity, Runnable onFinished) {
        this.activity = activity;
        this.onFinished = onFinished;
    }

    /** Retourne true si le generique est lance (onFinished sera appele a la fin), false sinon. */
    public static IntroOverlay showIfNeeded(Activity activity, Runnable onFinished) {
        if (shownThisProcess) return null;
        shownThisProcess = true;
        try {
            IntroOverlay intro = new IntroOverlay(activity, onFinished);
            intro.build();
            intro.start();
            return intro;
        } catch (Throwable error) {
            Log.e(TAG, "Generique impossible", error);
            return null;
        }
    }

    private float dp(float value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                activity.getResources().getDisplayMetrics());
    }

    private void build() {
        root = new FrameLayout(activity);
        root.setBackgroundColor(Color.BLACK);
        root.setClickable(true);
        root.setFocusable(true);
        root.setOnClickListener(view -> fadeOutAndFinish(350L));

        image = new ImageView(activity);
        image.setImageResource(R.drawable.crestwood_intro);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setAlpha(0f);
        image.setScaleX(1.0f);
        image.setScaleY(1.0f);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        textBox = new LinearLayout(activity);
        textBox.setOrientation(LinearLayout.VERTICAL);
        textBox.setGravity(Gravity.CENTER_HORIZONTAL);
        textBox.setAlpha(0f);

        TextView studio = new TextView(activity);
        studio.setText(R.string.intro_studio_name);
        studio.setTextColor(Color.WHITE);
        studio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        studio.setTypeface(Typeface.DEFAULT_BOLD);
        studio.setLetterSpacing(0.35f);
        studio.setGravity(Gravity.CENTER);
        studio.setShadowLayer(dp(6), 0f, dp(1), Color.BLACK);
        textBox.addView(studio, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        presents = new TextView(activity);
        presents.setText(R.string.intro_presents);
        presents.setTextColor(Color.argb(210, 255, 255, 255));
        presents.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        presents.setLetterSpacing(0.25f);
        presents.setGravity(Gravity.CENTER);
        presents.setAlpha(0f);
        presents.setShadowLayer(dp(5), 0f, dp(1), Color.BLACK);
        LinearLayout.LayoutParams presentsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presentsParams.topMargin = (int) dp(4);
        textBox.addView(presents, presentsParams);

        FrameLayout.LayoutParams textParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        textParams.bottomMargin = (int) dp(34);
        root.addView(textBox, textParams);

        copyright = new TextView(activity);
        copyright.setText(R.string.intro_copyright);
        copyright.setTextColor(Color.argb(170, 255, 255, 255));
        copyright.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        copyright.setLetterSpacing(0.08f);
        copyright.setGravity(Gravity.CENTER);
        copyright.setAlpha(0f);
        copyright.setShadowLayer(dp(4), 0f, dp(1), Color.BLACK);
        FrameLayout.LayoutParams copyrightParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        copyrightParams.bottomMargin = (int) dp(10);
        root.addView(copyright, copyrightParams);

        skipHint = new TextView(activity);
        skipHint.setText(R.string.intro_skip);
        skipHint.setTextColor(Color.argb(120, 255, 255, 255));
        skipHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        skipHint.setAlpha(0f);
        FrameLayout.LayoutParams skipParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        skipParams.rightMargin = (int) dp(16);
        skipParams.bottomMargin = (int) dp(10);
        root.addView(skipHint, skipParams);

        activity.addContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void start() {
        startMusic();

        image.animate().alpha(1f).setDuration(FADE_IN_IMAGE_MS).start();
        // Leger zoom lent sur toute la duree pour donner de la vie a l'image.
        image.animate().scaleX(1.07f).scaleY(1.07f).setDuration(TOTAL_MS)
                .setInterpolator(new DecelerateInterpolator(1.0f)).start();

        handler.postDelayed(() -> {
            if (!finished) {
                textBox.animate().alpha(1f).setDuration(900L).start();
                copyright.animate().alpha(1f).setDuration(900L).start();
            }
        }, STUDIO_NAME_AT_MS);
        handler.postDelayed(() -> {
            if (!finished) presents.animate().alpha(1f).setDuration(800L).start();
        }, PRESENTS_AT_MS);
        handler.postDelayed(() -> {
            if (!finished) skipHint.animate().alpha(1f).setDuration(600L).start();
        }, 1200L);

        handler.postDelayed(() -> fadeOutAndFinish(FADE_OUT_MS), Math.max(1000L, TOTAL_MS - FADE_OUT_MS));
    }

    private void startMusic() {
        try {
            player = MediaPlayer.create(activity, R.raw.crestwood_intro);
            if (player == null) return;
            player.setVolume(MUSIC_VOLUME, MUSIC_VOLUME);
            player.setLooping(false);
            if (MUSIC_START_MS > 0) player.seekTo(MUSIC_START_MS);
            player.start();
        } catch (Throwable error) {
            Log.e(TAG, "Musique du generique indisponible", error);
            releasePlayer();
        }
    }

    private void fadeOutAndFinish(long durationMs) {
        if (finished || fadingOut) return;
        fadingOut = true;
        root.animate().alpha(0f).setDuration(durationMs).withEndAction(this::finish).start();
        fadeMusic(durationMs);
    }

    private void fadeMusic(final long durationMs) {
        final MediaPlayer current = player;
        if (current == null) return;
        final long startedAt = System.currentTimeMillis();
        final Runnable step = new Runnable() {
            @Override public void run() {
                if (finished || player != current) return;
                float progress = Math.min(1f, (System.currentTimeMillis() - startedAt) / (float) durationMs);
                try { current.setVolume(MUSIC_VOLUME * (1f - progress), MUSIC_VOLUME * (1f - progress)); }
                catch (Throwable ignored) { return; }
                if (progress < 1f) handler.postDelayed(this, 40L);
            }
        };
        handler.post(step);
    }

    private void finish() {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        try {
            ViewGroup parent = root == null ? null : (ViewGroup) root.getParent();
            if (parent != null) parent.removeView(root);
        } catch (Throwable ignored) { }
        if (onFinished != null) onFinished.run();
    }

    private void releasePlayer() {
        MediaPlayer current = player;
        player = null;
        if (current == null) return;
        try { current.stop(); } catch (Throwable ignored) { }
        try { current.release(); } catch (Throwable ignored) { }
    }

    public void pause() {
        try { if (player != null && player.isPlaying()) player.pause(); } catch (Throwable ignored) { }
    }

    public void resume() {
        try { if (player != null && !finished && !player.isPlaying()) player.start(); } catch (Throwable ignored) { }
    }

    public void release() {
        if (finished) return;
        finished = true;
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
    }
}
