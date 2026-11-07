package com.gta.game.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Signature CRESTWOOD en haut de l'ecran, en jeu (natif, pas de WebView) — meme style que le generique :
 *   ──── C R E S T W O O D ────
 *          ROLEPLAY · 21:47
 * Un reflet bleu traverse le logo toutes les 9 s. Ne capte jamais le tactile.
 */
public class CrestwoodTopBanner extends LinearLayout {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final TextView word;
    private final TextView sub;
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.FRANCE);
    private float shine = -1f;          // position du reflet (0..1), -1 = aucun
    private final Paint shinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean running;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            sub.setText("ROLEPLAY  ·  " + clock.format(new Date()));
            handler.postDelayed(this, 20_000L);
        }
    };

    private final Runnable sweep = new Runnable() {
        @Override public void run() {
            if (!running) return;
            final long start = System.currentTimeMillis();
            handler.post(new Runnable() {
                @Override public void run() {
                    if (!running) { shine = -1f; return; }
                    float p = (System.currentTimeMillis() - start) / 1100f;
                    shine = p > 1f ? -1f : p;
                    word.invalidate();
                    invalidate();
                    if (p <= 1f) handler.postDelayed(this, 33L);
                }
            });
            handler.postDelayed(this, 9_000L);
        }
    };

    public CrestwoodTopBanner(Context c) {
        super(c);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(rule(c, true), new LayoutParams(CwUi.dp(c, 34), Math.max(1, CwUi.dp(c, 1))));
        word = new TextView(c) {
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (shine < 0f) return;
                float w = getWidth();
                float x = -w * 0.4f + shine * w * 1.8f;
                shinePaint.setShader(new LinearGradient(x, 0, x + w * 0.35f, 0,
                        new int[]{0x003B82FF, 0xB3BFD6FF, 0x003B82FF}, null, Shader.TileMode.CLAMP));
                shinePaint.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_ATOP));
                canvas.drawRect(0, 0, w, getHeight(), shinePaint);
            }
        };
        word.setText("CRESTWOOD");
        word.setTextColor(0xF2FFFFFF);
        word.setTextSize(15f);
        word.setTypeface(CwUi.black(c));
        word.setLetterSpacing(0.42f);
        word.setIncludeFontPadding(false);
        word.setShadowLayer(CwUi.dp(c, 5), 0, CwUi.dp(c, 1), 0xCC000000);
        word.setLayerType(View.LAYER_TYPE_HARDWARE, null);   // SRC_ATOP limite le reflet aux lettres
        LayoutParams wl = new LayoutParams(-2, -2);
        wl.leftMargin = CwUi.dp(c, 10);
        wl.rightMargin = CwUi.dp(c, 4);   // la derniere lettre porte deja l'espacement
        row.addView(word, wl);
        row.addView(rule(c, false), new LayoutParams(CwUi.dp(c, 34), Math.max(1, CwUi.dp(c, 1))));
        addView(row);

        sub = CwUi.text(c, "ROLEPLAY", 7.5f, CwUi.ACCENT, CwUi.bold(c));
        sub.setLetterSpacing(0.45f);
        sub.setShadowLayer(CwUi.dp(c, 4), 0, CwUi.dp(c, 1), 0xCC000000);
        LayoutParams sl = new LayoutParams(-2, -2);
        sl.topMargin = CwUi.dp(c, 4);
        addView(sub, sl);
        setAlpha(0.94f);
    }

    private View rule(Context c, final boolean left) {
        View v = new View(c);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                left ? new int[]{0x003B82FF, 0xFF3B82FF} : new int[]{0xFF3B82FF, 0x003B82FF});
        v.setBackground(g);
        return v;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        handler.removeCallbacksAndMessages(null);
        handler.post(tick);
        handler.postDelayed(sweep, 2_500L);
        setTranslationY(-CwUi.dp(getContext(), 14));
        animate().translationY(0).setDuration(600).start();
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    /** Parametres de placement : en haut, centre (FrameLayout ou ConstraintLayout). */
    public static android.view.ViewGroup.LayoutParams topCenterParams(android.view.ViewGroup parent, Context c) {
        int top = CwUi.dp(c, 8);
        if (parent instanceof androidx.constraintlayout.widget.ConstraintLayout) {
            androidx.constraintlayout.widget.ConstraintLayout.LayoutParams lp =
                    new androidx.constraintlayout.widget.ConstraintLayout.LayoutParams(-2, -2);
            int id = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID;
            lp.topToTop = id; lp.startToStart = id; lp.endToEnd = id;
            lp.topMargin = top;
            return lp;
        }
        if (parent instanceof android.widget.FrameLayout) {
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = top;
            return lp;
        }
        android.view.ViewGroup.MarginLayoutParams lp = new android.view.ViewGroup.MarginLayoutParams(-2, -2);
        lp.topMargin = top;
        return lp;
    }
}
