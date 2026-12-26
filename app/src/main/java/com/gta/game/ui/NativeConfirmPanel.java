package com.gta.game.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

/**
 * Carte de confirmation en bas de l'ecran (bouton rouge / bouton vert) pour les propositions des
 * autres joueurs. Hors de la carte, le tactile passe au jeu. Partagee par les clients 64 et 32 bits.
 */
public final class NativeConfirmPanel extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF card = new RectF(), no = new RectF(), yes = new RectF(), box = new RectF();
    private final float d;
    private StaticLayout body;
    private String title = "", text = "";
    private Runnable onYes, onNo;
    private long until, total = 30000;
    private int pressed;   // 1 = vert, -1 = rouge

    public NativeConfirmPanel(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        setVisibility(GONE);
    }

    /** Commandes de reponse {accepter, refuser} d'un message du serveur, ou null si ce n'est pas une proposition. */
    public static String[] commandsIn(String message) {
        String yes = null, no = null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?<![\\w/])/([a-zA-Z]+)").matcher(message);
        while (m.find()) {
            String c = m.group(1).toLowerCase(java.util.Locale.ROOT);
            if (c.equals("accepter") || c.equals("accepterdemande") || c.equals("oui")) yes = "/" + c;
            else if (c.equals("refuser") || c.equals("refuserdemande") || c.equals("non")) no = "/" + c;
            else return null;   // liste d'aide : plusieurs autres commandes
        }
        if (yes == null) return null;
        if (no == null) no = yes.equals("/oui") ? "/non" : yes.equals("/accepter") ? "/refuser" : "/refuserdemande";
        return new String[]{yes, no};
    }

    public void show(String newTitle, String newText, int seconds, Runnable accept, Runnable refuse) {
        title = newTitle;
        text = newText;
        onYes = accept;
        onNo = refuse;
        total = Math.max(5, seconds) * 1000L;
        until = System.currentTimeMillis() + total;
        pressed = 0;
        body = null;
        setVisibility(VISIBLE);
        bringToFront();
        setTranslationY(220 * d);
        animate().translationY(0).setDuration(240).start();
        invalidate();
    }

    private void hide() {
        onYes = onNo = null;
        setVisibility(GONE);
    }

    @Override protected void onDraw(Canvas c) {
        long left = until - System.currentTimeMillis();
        if (left <= 0) { post(this::hide); return; }   // expiree : le serveur l'abandonne de son cote
        float w = Math.min(380 * d, getWidth() - 24 * d);
        textPaint.setTextSize(13 * d);
        textPaint.setColor(0xFFD1D1D6);
        if (body == null || body.getWidth() != (int) (w - 32 * d))
            body = new StaticLayout(text, textPaint, (int) (w - 32 * d), Layout.Alignment.ALIGN_CENTER, 1f, 0f, false);
        float h = body.getHeight() + 108 * d;
        float x = (getWidth() - w) / 2, y = getHeight() - h - 12 * d;
        card.set(x, y, x + w, y + h);
        paint.setColor(0xF21C1C1E);
        c.drawRoundRect(card, 22 * d, 22 * d, paint);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(15 * d);
        paint.setColor(0xFFFFFFFF);
        c.drawText(title, x + w / 2, y + 26 * d, paint);
        c.save();
        c.translate(x + 16 * d, y + 36 * d);
        body.draw(c);
        c.restore();
        float by = y + h - 58 * d, bw = (w - 36 * d) / 2;
        no.set(x + 12 * d, by, x + 12 * d + bw, by + 44 * d);
        yes.set(no.right + 12 * d, by, no.right + 12 * d + bw, by + 44 * d);
        button(c, no, "Refuser", pressed == -1 ? 0xFFC62F27 : 0xFFFF453A);
        button(c, yes, "Accepter", pressed == 1 ? 0xFF1F9E44 : 0xFF30D158);
        box.set(x + 24 * d, y + h - 7 * d, x + 24 * d + (w - 48 * d) * left / total, y + h - 4 * d);
        paint.setColor(0x80FFFFFF);
        c.drawRoundRect(box, 2 * d, 2 * d, paint);
        postInvalidateDelayed(50);
    }

    private void button(Canvas c, RectF r, String label, int color) {
        paint.setColor(color);
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(15 * d);
        c.drawText(label, r.centerX(), r.centerY() + 5 * d, paint);
    }

    private int hit(float x, float y) {
        return yes.contains(x, y) ? 1 : no.contains(x, y) ? -1 : 0;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!card.contains(x, y)) return false;
                pressed = hit(x, y);
                break;
            case MotionEvent.ACTION_UP:
                Runnable r = pressed != 0 && hit(x, y) == pressed ? (pressed == 1 ? onYes : onNo) : null;
                pressed = 0;
                if (r != null) { hide(); r.run(); performClick(); }
                break;
            case MotionEvent.ACTION_CANCEL:
                pressed = 0;
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }
}
