package com.gta.game.ui;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Dialogue de PNJ natif (remplace assets/npc/index.html) : bandes cinema + bulle en bas. */
public final class NativeNpcPanel extends FrameLayout {
    public interface Callback { void onChoose(String id); }

    private final Callback callback;
    private final LinearLayout box, choices;
    private final TextView name, role, text;
    private String full = "";
    private int shown;
    private boolean answered;

    private final Runnable typing = new Runnable() {
        @Override public void run() {
            shown = Math.min(full.length(), shown + 2);
            text.setText(full.substring(0, shown));
            if (shown < full.length()) postDelayed(this, 22);
            else choices.setVisibility(View.VISIBLE);
        }
    };

    public NativeNpcPanel(Context c, Callback cb) {
        super(c);
        CwMotion.attach(this);
        callback = cb;
        setClickable(true); // bloque les touches vers le jeu pendant le dialogue
        int screenH = c.getResources().getDisplayMetrics().heightPixels;
        int screenW = c.getResources().getDisplayMetrics().widthPixels;
        int bar = Math.round(screenH * 0.09f);
        for (int g : new int[]{Gravity.TOP, Gravity.BOTTOM}) {
            View v = new View(c);
            v.setBackgroundColor(Color.argb(158, 0, 0, 0));
            addView(v, new LayoutParams(-1, bar, g));
        }

        box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        int p = CwUi.dp(c, 14);
        box.setPadding(p, p, p, p);

        LinearLayout who = new LinearLayout(c);
        who.setGravity(Gravity.CENTER_VERTICAL);
        name = CwUi.text(c, "", 16f, CwUi.TEXT, CwUi.black(c));
        role = CwUi.eyebrow(c, "");
        role.setPadding(CwUi.dp(c, 10), 0, 0, 0);
        who.addView(name);
        who.addView(role);
        box.addView(who);

        text = CwUi.text(c, "", 13f, CwUi.TEXT, CwUi.medium(c));
        text.setMinLines(2);
        text.setPadding(0, CwUi.dp(c, 8), 0, CwUi.dp(c, 10));
        box.addView(text);

        choices = new LinearLayout(c);
        box.addView(choices, new LinearLayout.LayoutParams(-1, -2));

        LayoutParams lp = new LayoutParams(Math.min(Math.round(screenW * 0.92f), CwUi.dp(c, 620)), -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = bar + CwUi.dp(c, 10);
        addView(box, lp);
        // toucher la bulle affiche toute la replique d'un coup
        box.setOnClickListener(v -> {
            if (shown >= full.length()) return;
            removeCallbacks(typing);
            shown = full.length();
            text.setText(full);
            choices.setVisibility(View.VISIBLE);
        });
        setVisibility(View.GONE);
    }

    public boolean isOpen() { return getVisibility() == View.VISIBLE; }

    /** Retourne false si le JSON est inutilisable. */
    public boolean open(String json) {
        try {
            JSONObject d = new JSONObject(json);
            String n = d.optString("name");
            if (n.isEmpty()) return false;
            removeCallbacks(typing);
            answered = false;
            name.setText(n);
            String r = d.optString("role");
            role.setText(r.toUpperCase());
            role.setVisibility(r.isEmpty() ? View.GONE : View.VISIBLE);
            choices.removeAllViews();
            JSONArray list = d.optJSONArray("choices");
            if (list == null || list.length() == 0) addChoice("cancel", "Fermer", "");
            else for (int i = 0; i < list.length(); i++) {
                JSONObject o = list.getJSONObject(i);
                addChoice(o.optString("id", "cancel"), o.optString("label"), o.optString("sub"));
            }
            choices.setVisibility(View.INVISIBLE);
            full = d.optString("text");
            shown = 0;
            text.setText("");
            setVisibility(View.VISIBLE);
            post(typing);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void addChoice(final String id, String label, String sub) {
        Context c = getContext();
        String s = sub.isEmpty() ? label : label + "  ·  " + sub;
        TextView b = "cancel".equals(id) ? CwUi.ghostButton(c, s) : CwUi.primaryButton(c, s);
        b.setPadding(CwUi.dp(c, 8), CwUi.dp(c, 13), CwUi.dp(c, 8), CwUi.dp(c, 13));
        b.setOnClickListener(v -> {
            if (answered) return;
            answered = true;
            callback.onChoose(id);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (choices.getChildCount() > 0) lp.leftMargin = CwUi.dp(c, 8);
        choices.addView(b, lp);
    }

    public void close() {
        removeCallbacks(typing);
        setVisibility(View.GONE);
    }
}
