package com.crestwood.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayDeque;

/** Notifications du bas de l'ecran (dialogue 9644) en natif. */
public final class NativeNotify {
    private static final class Note {
        String type, title, message;
        int duration, count = 1;
        boolean same(Note n) { return n != null && message.equals(n.message) && title.equals(n.title); }
    }

    private final Activity act;
    private final ArrayDeque<Note> queue = new ArrayDeque<>();
    private final Runnable hide = this::next;
    private TextView card;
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
        else if (card != null) card.setVisibility(TextView.GONE);
    }

    private void display(Note n) {
        current = n;
        float d = act.getResources().getDisplayMetrics().density;
        if (card == null) {
            card = new TextView(act);
            card.setTextColor(Color.WHITE);
            card.setTextSize(13);
            card.setMaxWidth(Math.round(420 * d));
            int h = Math.round(16 * d), v = Math.round(10 * d);
            card.setPadding(h, v, h, v);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            lp.bottomMargin = Math.round(24 * d);
            ((ViewGroup) act.findViewById(android.R.id.content)).addView(card, lp);
        }
        int accent = n.type.equals("success") ? 0xFF3DBE6C
                : n.type.equals("denied") || n.type.equals("restart") ? 0xFFE5484D
                : n.type.equals("warning") || n.type.equals("admin") ? 0xFFF5A524 : 0xFF4C9AFF;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6121418);
        bg.setCornerRadius(10 * d);
        bg.setStroke(Math.round(2 * d), accent);
        card.setBackground(bg);
        String text = n.title.isEmpty() ? n.message : n.title + "\n" + n.message;
        card.setText(n.count > 1 ? text + "  \u00d7" + n.count : text);
        card.setVisibility(TextView.VISIBLE);
        card.bringToFront();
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
        return s.replaceAll("\\s+", " ").trim();
    }
}
