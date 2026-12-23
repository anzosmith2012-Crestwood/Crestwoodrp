package com.gta.launcher.ui;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/** Ouverture de l'application : trailer + chargement (partie "intro" de assets/spawn/index.html). */
public final class IntroOverlay {
    private static final long FAILSAFE_MS = 40_000L;
    private static boolean shownThisProcess;

    private final Runnable onFinished;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WebView web;
    private boolean finished;

    private IntroOverlay(Runnable onFinished) { this.onFinished = onFinished; }

    public static IntroOverlay showIfNeeded(Activity activity, Runnable onFinished) {
        if (shownThisProcess) return null;
        shownThisProcess = true;
        try {
            IntroOverlay intro = new IntroOverlay(onFinished);
            intro.start(activity);
            return intro;
        } catch (Throwable error) {
            Log.e("IntroOverlay", "Intro impossible", error);
            return null;
        }
    }

    private void start(Activity activity) {
        web = new WebView(activity);
        web.setBackgroundColor(Color.BLACK);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(new Bridge(), "AndroidIntro");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                finish();
                return true;
            }
        });
        activity.addContentView(web, new ViewGroup.LayoutParams(-1, -1));
        web.loadUrl("file:///android_asset/spawn/index.html");
        handler.postDelayed(this::finish, FAILSAFE_MS);
    }

    private final class Bridge {
        @JavascriptInterface public void done() { handler.post(IntroOverlay.this::finish); }
    }

    private void destroy() {
        handler.removeCallbacksAndMessages(null);
        WebView w = web;
        web = null;
        if (w == null) return;
        ViewGroup parent = (ViewGroup) w.getParent();
        if (parent != null) parent.removeView(w);
        w.destroy();
    }

    private void finish() {
        if (finished) return;
        finished = true;
        destroy();
        if (onFinished != null) onFinished.run();
    }

    public void pause() { if (web != null) web.onPause(); }

    public void resume() { if (web != null) web.onResume(); }

    public void release() {
        finished = true;
        destroy();
    }
}
