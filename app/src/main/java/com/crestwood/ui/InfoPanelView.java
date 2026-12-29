package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import com.gta.game.R;

import java.text.NumberFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * [Crestwood v36] Panneau d'infos NATIF en haut a droite (remplace les pastilles HTML) :
 *   [lieu] [heure] [CrestCoins]
 *                    numero de compte
 *                    argent en poche
 *   etoiles de recherche (si recherche)
 * Tout est dessine dans une seule vue : un seul passage de dessin, seulement quand une valeur change.
 */
public class InfoPanelView extends View {
    private String location = "Los Santos", time = "00:00";
    private int coins = 0, account = 0, money = 0, wanted = 0;
    // [v47b] animations (memes couleurs) : l'argent defile vers la nouvelle valeur avec un petit "pop",
    //        le lieu apparait en fondu, les etoiles de recherche respirent
    private float shownMoney = 0;
    private int moneyFrom = 0;
    private long moneyAt = 0, locAt = 0;
    private boolean moneyInit = false;
    private boolean hasCoins = false;

    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sep = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Drawable icPin, icClock, icCoin, icId, icCash, icStar;
    private final NumberFormat nf = NumberFormat.getIntegerInstance(Locale.FRANCE);
    private final Runnable clockTick = new Runnable() {
        @Override public void run() { updateClock(); postDelayed(this, 5000); }
    };

    public InfoPanelView(Context c) { this(c, null); }
    public InfoPanelView(Context c, AttributeSet a) {
        super(c, a);
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        pill.setColor(0x6614181F);
        pillStroke.setStyle(Paint.Style.STROKE);
        pillStroke.setColor(0x55FFFFFF);
        sep.setColor(0x40FFFFFF);
        text.setTypeface(Fonts.bold(c));
        text.setColor(0xFFFFFFFF);
        text.setShadowLayer(3f, 0, 1f, 0x99000000);
        small.setTypeface(Fonts.bold(c));
        small.setColor(0xFFFFFFFF);
        small.setTextAlign(Paint.Align.RIGHT);
        small.setShadowLayer(3f, 0, 1f, 0xAA000000);
        int teal = 0xFF6FE3D2;
        icPin = tint(c, R.drawable.cw_ic_pin, 0xFFFFFFFF);
        icClock = tint(c, R.drawable.cw_ic_clock, 0xFFFFFFFF);
        icCoin = tint(c, R.drawable.cw_ic_coin, teal);
        icId = tint(c, R.drawable.cw_ic_id, 0xFFDDE3EA);
        icCash = tint(c, R.drawable.cw_ic_cash, 0xFFDDE3EA);
        icStar = tint(c, R.drawable.cw_ic_star, 0xFFFFD23F);
        updateClock();
    }

    private static Drawable tint(Context c, int id, int color) {
        Drawable d = c.getDrawable(id);
        if (d != null) { d = d.mutate(); d.setTint(color); }
        return d;
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); removeCallbacks(clockTick); post(clockTick); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(clockTick); super.onDetachedFromWindow(); }

    // ---------------------------------------------------------------- donnees
    public void setMoney(int v) {
        if (!moneyInit) { moneyInit = true; money = v; shownMoney = v; invalidate(); return; }
        if (money != v) { moneyFrom = Math.round(shownMoney); money = v; moneyAt = SystemClock.uptimeMillis(); invalidate(); }
    }
    public void setCoins(int v) { if (!hasCoins || coins != v) { coins = v; hasCoins = true; invalidate(); } }
    public void setAccount(int v) { if (v > 0 && account != v) { account = v; invalidate(); } }
    public void setWanted(int v) { v = Math.max(0, Math.min(6, v)); if (wanted != v) { wanted = v; invalidate(); } }
    public void setLocation(String v) {
        if (v == null || v.isEmpty() || v.equals(location)) return;
        boolean first = "Los Santos".equals(location) && locAt == 0 && !moneyInit;
        location = v;
        if (!first) locAt = SystemClock.uptimeMillis();
        invalidate();
    }

    private void updateClock() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Africa/Abidjan"));
        String t = String.format(Locale.FRANCE, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
        if (!t.equals(time)) { time = t; invalidate(); }
    }

    // ---------------------------------------------------------------- taille
    @Override protected void onMeasure(int wSpec, int hSpec) {
        int h = Math.min(getResources().getDisplayMetrics().heightPixels, getResources().getDisplayMetrics().widthPixels);
        setMeasuredDimension(Math.round(h * 0.9f), Math.round(h * 0.22f));
    }

    // ---------------------------------------------------------------- dessin (aligne a droite)
    // [v49] style "capture" : une pastille  [horloge] 19:07 | [pin] Los Santos  puis une pastille argent  $ 705 478 $
    //       (fond sombre quasi opaque, coins tres arrondis), puis les etoiles de recherche.
    @Override protected void onDraw(Canvas cv) {
        final float W = getWidth(), H = getHeight();
        final float ph = H * 0.25f;              // hauteur d'une pastille
        final float pad = ph * 0.42f, ic = ph * 0.50f, gap = ph * 0.16f;
        pill.setColor(0xE6131316);
        text.setTextSize(ph * 0.42f);
        long now = SystemClock.uptimeMillis();

        // --- pastille 1 : heure | lieu
        float tw1 = text.measureText(time), tw2 = text.measureText(location);
        float w1 = pad + ic + gap + tw1 + pad + 1f + pad + ic + gap + tw2 + pad;
        float left = W - w1;
        rect.set(left, 0, W, ph);
        cv.drawRoundRect(rect, ph / 2f, ph / 2f, pill);
        Paint.FontMetrics fm = text.getFontMetrics();
        float base = ph / 2f - (fm.ascent + fm.descent) / 2f, cy = ph / 2f;
        float x = left + pad;
        drawIcon(cv, icClock, x + ic / 2f, cy, ic);
        x += ic + gap;
        cv.drawText(time, x, base, text);
        x += tw1 + pad;
        cv.drawRect(x, ph * 0.24f, x + Math.max(1f, ph * 0.035f), ph * 0.76f, sep);
        x += 1f + pad;
        float la = locAt == 0 ? 1f : Math.min(1f, (now - locAt) / 350f);   // le lieu apparait en fondu
        int save = cv.saveLayerAlpha(x - 2, 0, W, ph, Math.round(255 * la));
        drawIcon(cv, icPin, x + ic / 2f, cy, ic);
        cv.drawText(location, x + ic + gap, base, text);
        cv.restoreToCount(save);
        if (la < 1f) postInvalidateOnAnimation();

        // --- pastille 2 : argent (defile vers la nouvelle valeur + petit "pop")
        float mk = moneyAt == 0 ? 1f : Math.min(1f, (now - moneyAt) / 600f);
        float ease = 1f - (1f - mk) * (1f - mk) * (1f - mk);
        shownMoney = mk >= 1f ? money : moneyFrom + (money - moneyFrom) * ease;
        String amount = nf.format(Math.round(shownMoney)) + " $";
        text.setTextSize(ph * 0.46f);
        Paint.FontMetrics fm2 = text.getFontMetrics();
        float dollarW = text.measureText("$");
        float amountW = text.measureText(amount);
        float w2 = pad + dollarW + gap * 1.6f + amountW + pad;
        float top2 = ph + ph * 0.26f;
        float pop = mk < 1f ? 1f + 0.10f * (float) Math.sin(mk * Math.PI) : 1f;
        cv.save();
        if (pop != 1f) cv.scale(pop, pop, W, top2 + ph / 2f);
        rect.set(W - w2, top2, W, top2 + ph);
        text.setShadowLayer(ph * 0.12f, 0, ph * 0.05f, 0xCC000000);   // argent sans fond
        float base2 = top2 + ph / 2f - (fm2.ascent + fm2.descent) / 2f;
        text.setColor(0xFF2BB4FF);
        cv.drawText("$", W - w2 + pad, base2, text);
        text.setColor(0xFFFFFFFF);
        cv.drawText(amount, W - w2 + pad + dollarW + gap * 1.6f, base2, text);
        cv.restore();
        text.clearShadowLayer();
        text.setTextSize(ph * 0.42f);
        if (mk < 1f) postInvalidateOnAnimation();

        // --- etoiles de recherche
        if (wanted > 0 && icStar != null) {
            float s = ph * 0.52f, lineY = top2 + ph + ph * 0.7f, rx = W - pad * 0.3f;
            for (int i = 0; i < wanted; i++) {
                float cx = rx - s / 2f - i * (s * 1.1f);
                icStar.setBounds(Math.round(cx - s / 2f), Math.round(lineY - s * 0.8f), Math.round(cx + s / 2f), Math.round(lineY + s * 0.2f));
                float br = 1f + 0.12f * (float) Math.sin((now / 260.0) + i * 0.6);
                cv.save(); cv.scale(br, br, cx, lineY - s * 0.3f);
                icStar.draw(cv);
                cv.restore();
            }
            postInvalidateDelayed(90);
        }
    }

    private static void drawIcon(Canvas cv, Drawable icon, float cx, float cy, float size) {
        if (icon == null) return;
        icon.setBounds(Math.round(cx - size / 2f), Math.round(cy - size / 2f), Math.round(cx + size / 2f), Math.round(cy + size / 2f));
        icon.draw(cv);
    }

    /** Ville / region de San Andreas d'apres la position (meme decoupage que les zones de ville SA-MP). */
    public static String cityAt(float x, float y) {
        if (x >= 44.6f && x <= 2997.06f && y >= -2892.97f && y <= -768.03f) return "Los Santos";
        if (x >= 869.46f && x <= 2997.06f && y >= 596.35f && y <= 2993.87f) return "Las Venturas";
        if (x >= -2997.47f && x <= -1213.91f && y >= -1115.58f && y <= 1659.68f) return "San Fierro";
        if (x >= -1213.91f && x <= 2997.06f && y >= -768.03f && y <= 596.35f) return "Red County";
        if (x >= -1213.91f && x <= 44.6f && y >= -2892.97f && y <= -768.03f) return "Flint County";
        if (x >= -2997.47f && x <= -1213.91f && y >= -2892.97f && y <= -1115.58f) return "Whetstone";
        if (x >= -480.53f && x <= 869.46f && y >= 596.35f && y <= 2993.87f) return "Bone County";
        if (x >= -2997.47f && x <= -480.53f && y >= 1659.68f && y <= 2993.87f) return "Tierra Robada";
        if (x >= -1213.91f && x <= -242.98f && y >= 596.35f && y <= 1659.68f) return "Tierra Robada";
        return "San Andreas";
    }
}
