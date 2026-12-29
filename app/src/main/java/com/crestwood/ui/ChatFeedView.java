package com.crestwood.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * [Crestwood natif] Fil du chat NATIF (remplace #cwChat du HUD HTML) : lignes sur un voile transparent,
 * pseudo colore + texte, codes couleur SA-MP {RRGGBB}. Les messages les plus recents sont en bas,
 * les plus anciens sont coupes en haut (comme le fil HTML). Toucher une pastille = ouvrir la saisie
 * (clavier Android), voir Listener. Les toucher qui tombent a cote des pastilles passent au jeu.
 * Dimensions : meme unite que le HUD HTML (u = hauteur de l'ecran / 842).
 */
public class ChatFeedView extends View {
    public interface Listener { void onChatTap(); }

    private static final int MAX_LINES = 60;
    private static final Pattern COLOR = Pattern.compile("\\{([0-9a-fA-F]{6})\\}");

    private static final class Line {
        StaticLayout layout;
        float w, h;
    }

    private final ArrayList<Line> lines = new ArrayList<>();
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float u, maxW, padX, padY, gap, radius;
    private final int slop;
    private float maxH;

    private Listener listener;
    private boolean typing;
    private float downX, downY;
    private boolean tracking;

    public ChatFeedView(Context c) { this(c, null); }

    public ChatFeedView(Context c, AttributeSet a) {
        super(c, a);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        u = Math.min(dm.widthPixels, dm.heightPixels) / 842f;
        maxW = 440 * u;   // ne passe plus sous le logo
        maxH = 228 * u;
        padX = 9 * u;
        padY = 3 * u;
        gap = 3 * u;
        radius = 14 * u;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        textPaint.setTextSize(21 * u);
        textPaint.setTypeface(Fonts.medium(c));
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setShadowLayer(3 * u, 0, 1.2f * u, 0xE6000000);   // lisible sur fond clair
        setWillNotDraw(false);
    }

    public void setListener(Listener l) { listener = l; }

    /** le fil ne descend jamais plus bas que la minimap / FLY-GOD */
    public void setMaxHeight(float px) {
        if (maxH != px) { maxH = px; requestLayout(); invalidate(); }
    }

    /** Saisie ouverte : meme place (en haut, comme le HUD v49), fond un peu plus sombre. */
    public void setTyping(boolean on) {
        if (typing != on) { typing = on; invalidate(); }
    }

    public void clear() { lines.clear(); invalidate(); }

    /** nick vide = message systeme (la couleur rgb colore alors tout le texte). rgb = 0xRRGGBB. */
    public void add(String nick, String text, int rgb) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int base = 0xFF000000 | (rgb & 0xFFFFFF);
        String t = text == null ? "" : text;
        if (nick != null && !nick.isEmpty()) {
            int s = sb.length();
            sb.append(nick.replace('_', ' '));
            sb.setSpan(new ForegroundColorSpan(base), s, sb.length(), 0);
            sb.setSpan(new StyleSpan(Typeface.BOLD), s, sb.length(), 0);
            sb.append(" : ");
            appendColored(sb, t, 0xFFFFFFFF);
        } else {
            appendColored(sb, t, (rgb & 0xFFFFFF) == 0xFFFFFF ? 0xFFFFFFFF : base);
        }
        if (sb.length() == 0) return;
        int inner = Math.max(1, (int) (maxW - 2 * padX));
        StaticLayout layout = StaticLayout.Builder.obtain(sb, 0, sb.length(), textPaint, inner)
                .setIncludePad(false).setLineSpacing(0f, 1.1f).build();
        float widest = 0;
        for (int i = 0; i < layout.getLineCount(); i++) widest = Math.max(widest, layout.getLineWidth(i));
        Line l = new Line();
        l.layout = layout;
        l.w = Math.min(maxW, widest + 2 * padX);
        l.h = layout.getHeight() + 2 * padY;
        lines.add(l);
        while (lines.size() > MAX_LINES) lines.remove(0);
        invalidate();
    }

    private static void appendColored(SpannableStringBuilder sb, String text, int color) {
        Matcher m = COLOR.matcher(text);
        int last = 0;
        int cur = color;
        while (m.find()) {
            if (m.start() > last) appendSpan(sb, text.substring(last, m.start()), cur);
            cur = 0xFF000000 | Integer.parseInt(m.group(1), 16);
            last = m.end();
        }
        if (last < text.length()) appendSpan(sb, text.substring(last), cur);
    }

    private static void appendSpan(SpannableStringBuilder sb, String s, int color) {
        int a = sb.length();
        sb.append(s);
        sb.setSpan(new ForegroundColorSpan(color), a, sb.length(), 0);
    }

    @Override protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension((int) Math.ceil(maxW), (int) Math.ceil(maxH));
    }

    private float total() {
        float t = 0;
        for (Line l : lines) t += l.h;
        if (lines.size() > 1) t += gap * (lines.size() - 1);
        return t;
    }

    private float startY(float total) {
        float h = getHeight();
        return Math.min(0f, h - total);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (lines.isEmpty()) return;
        float h = getHeight();
        float y = startY(total());
                canvas.save();
        canvas.clipRect(0, 0, getWidth(), h);
        for (Line l : lines) {
            if (y + l.h > 0 && y < h) {
                rect.set(0, y, l.w, y + l.h);
                bg.setColor(typing ? 0x8C000000 : 0x38000000);   // voile leger
                canvas.drawRoundRect(rect, radius, radius, bg);
                canvas.save();
                canvas.translate(padX, y + padY);
                l.layout.draw(canvas);
                canvas.restore();
            }
            y += l.h + gap;
        }
        canvas.restore();
    }

    /** Vrai si le doigt est sur une pastille (sinon le toucher passe au jeu). */
    private boolean onBubble(float x, float y) {
        float total = total();
        float top = Math.max(0f, startY(total));
        float bottom = Math.min((float) getHeight(), startY(total) + total);
        return !lines.isEmpty() && x >= 0 && x <= maxW && y >= top && y <= bottom;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (typing || !onBubble(e.getX(), e.getY())) return false;
                downX = e.getX();
                downY = e.getY();
                tracking = true;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (tracking && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) tracking = false;
                return true;
            case MotionEvent.ACTION_UP:
                if (tracking) {
                    tracking = false;
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                return true;
            default:
                return false;
        }
    }

    @Override public boolean performClick() {
        super.performClick();
        if (listener != null) listener.onChatTap();
        return true;
    }
}
