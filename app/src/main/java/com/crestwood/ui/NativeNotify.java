package com.crestwood.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.LinearLayout;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.graphics.Typeface;

import org.json.JSONObject;

import java.util.ArrayDeque;

/** Notifications a droite, sous l'argent (dialogue 9644), en natif. */
public final class NativeNotify {
    private static final class Note {
        String type, title, message;
        int duration, count = 1;
        boolean same(Note n) { return n != null && message.equals(n.message) && title.equals(n.title); }
    }

    private final Activity act;
    private final ArrayDeque<Note> queue = new ArrayDeque<>();
    private final Runnable hide = this::next;
    private LinearLayout card;
    private TextView icon, title, body;
    private View bar;
    private Note current;

    public NativeNotify(Activity act) { this.act = act; }

    /** Appelable depuis n'importe quel fil. */
    public void show(String payload) {
        final Note n = parse(payload);
        if (n != null) act.runOnUiThread(() -> push(n));
    }

    private void push(Note n) {
        if (act.isFinishing()) return;
        if (current == null) { display(n); return; }
        if (n.same(current)) { current.count++; display(current); return; }
        for (Note q : queue) if (q.same(n)) { q.count++; return; }
        boolean urgent = n.type.equals("denied") || n.type.equals("admin") || n.type.equals("restart");
        if (n.type.equals("restart")) queue.clear();
        if (urgent) queue.addFirst(n); else queue.addLast(n);
        while (queue.size() > 4) { if (urgent) queue.pollLast(); else queue.pollFirst(); }
    }

    private void next() {
        current = null;
        Note n = queue.pollFirst();
        if (n != null) display(n);
        else if (card != null) card.setVisibility(View.GONE);
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    /** Carte a droite de l'ecran, juste sous la pastille d'argent. */
    private void build() {
        ViewGroup root = act.findViewById(android.R.id.content);
        card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClipToOutline(true);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(10), dp(9), dp(12), dp(9));

        icon = new TextView(act);
        icon.setGravity(Gravity.CENTER);
        icon.setTextSize(14);
        icon.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));

        LinearLayout texts = new LinearLayout(act);
        texts.setOrientation(LinearLayout.VERTICAL);
        title = new TextView(act);
        title.setTextColor(Color.WHITE);
        title.setTextSize(12.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(title);
        body = new TextView(act);
        body.setTextColor(0xFFC3C8D2);
        body.setTextSize(11.5f);
        texts.addView(body);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(10);
        row.addView(texts, tlp);
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));

        bar = new View(act);
        card.addView(bar, new LinearLayout.LayoutParams(-1, dp(2)));

        int screenW = act.getResources().getDisplayMetrics().widthPixels;
        int screenH = act.getResources().getDisplayMetrics().heightPixels;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                Math.min(dp(270), Math.round(screenW * 0.34f)), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        lp.topMargin = Math.round(screenH * 0.19f);
        lp.rightMargin = Math.round(screenW * 0.075f);   // laisse le micro libre
        root.addView(card, lp);
        card.setVisibility(View.GONE);
    }

    private void display(Note n) {
        current = n;
        if (card == null) build();
        boolean denied = n.type.equals("denied") || n.type.equals("restart");
        boolean warn = n.type.equals("warning") || n.type.equals("admin");
        boolean ok = n.type.equals("success");
        int accent = ok ? 0xFF22C55E : denied ? 0xFFEF4444 : warn ? 0xFFF59E0B : 0xFF3B82F6;

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6141519);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        GradientDrawable round = new GradientDrawable();
        round.setShape(GradientDrawable.OVAL);
        round.setColor(accent);
        icon.setBackground(round);
        icon.setTextColor(Color.WHITE);
        icon.setText(ok ? "\u2713" : denied ? "\u2715" : warn ? "!" : "i");

        String head = n.title.isEmpty() ? "Information" : n.title;
        title.setText(n.count > 1 ? head + "  \u00d7" + n.count : head);
        body.setText(n.message);
        bar.setBackgroundColor(accent);
        bar.setPivotX(0f);

        boolean hidden = card.getVisibility() != View.VISIBLE;
        card.setVisibility(View.VISIBLE);
        card.bringToFront();
        if (hidden) {
            card.setAlpha(0f);
            card.setTranslationX(dp(60));
            card.animate().alpha(1f).translationX(0f).setDuration(220).start();
        }
        bar.animate().cancel();
        bar.setScaleX(1f);
        bar.animate().scaleX(0f).setDuration(n.duration).setInterpolator(new LinearInterpolator()).start();
        card.removeCallbacks(hide);
        card.postDelayed(hide, n.duration);
    }

    private static Note parse(String payload) {
        if (payload == null) return null;
        JSONObject o;
        try {
            o = new JSONObject(payload.trim());
        } catch (Exception e) {   // ancien format : type=..;message=..
            o = new JSONObject();
            for (String part : payload.split("[;&\\s]+")) {
                int i = part.indexOf('=');
                if (i > 0) try { o.put(part.substring(0, i), part.substring(i + 1)); } catch (Exception ignored) { }
            }
        }
        Note n = new Note();
        n.message = decode(o.optString("message", o.optString("text", o.optString("msg", ""))));
        if (n.message.isEmpty()) return null;
        if (n.message.length() > 260) n.message = n.message.substring(0, 258) + "\u2026";
        n.title = decode(o.optString("title", ""));
        String t = o.optString("type", o.optString("status", ""));
        n.type = t.equals("ok") ? "success" : t.equals("error") || t.equals("fail") || t.equals("negado") ? "denied" : t;
        int asked = Math.max(2500, Math.min(12000, o.optInt("duration", 6000)));
        n.duration = Math.min(10000, Math.max(asked, 2200 + (n.message.length() + n.title.length()) * 45));
        return n;
    }

    private static String decode(String s) {
        String raw = s.replaceAll("#([0-9A-Fa-f]{2})", "%$1");
        try { s = Uri.decode(raw); } catch (Exception ignored) { }
        return s.replaceAll("~[a-zA-Z]~", "").replaceAll("\\s+", " ").trim();
    }
}
