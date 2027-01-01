package com.gta.game.ui;

import android.content.Context;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Support / report natif (remplace assets/report/). */
public final class NativeSupportPanel extends FrameLayout {
    public interface Callback {
        void onNew(int cat, int target, String text);
        void onMessage(String text);
        void onCancel();
        void onClose();
    }

    private static final String[] CATS = {"Question", "Bug", "Signaler un joueur", "Remboursement", "Autre"};

    private final Callback cb;
    private final TextView staff, note, ticket, cancel;
    private final LinearLayout form, chat, cats, thread;
    private final ScrollView scroll;
    private final EditText target, text, reply;
    private int cat, count = -1;

    public NativeSupportPanel(Context c, Callback callback) {
        super(c);
        CwMotion.attach(this);
        cb = callback;
        setClickable(true);
        setBackgroundColor(0x99000000);

        LinearLayout panel = box(c, LinearLayout.VERTICAL);
        panel.setBackground(CwUi.box(c, CwUi.BG_PANEL, CwUi.LINE));
        panel.setPadding(d(18), d(12), d(18), d(14));
        LayoutParams p = new LayoutParams(d(620), -1, Gravity.CENTER);
        p.setMargins(0, d(20), 0, d(20));
        addView(panel, p);

        LinearLayout head = box(c, LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = box(c, LinearLayout.VERTICAL);
        titles.addView(CwUi.text(c, "Support", 19f, CwUi.TEXT, CwUi.black(c)));
        staff = CwUi.text(c, "Connexion au support…", 11f, CwUi.MUTED, CwUi.bold(c));
        titles.addView(staff);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = CwUi.chip(c, "✕", false);
        close.setOnClickListener(v -> cb.onClose());
        head.addView(close);
        panel.addView(head);

        note = CwUi.text(c, "", 12f, CwUi.ACCENT, CwUi.bold(c));
        note.setPadding(0, d(6), 0, d(6));
        panel.addView(note);

        // nouveau report
        form = box(c, LinearLayout.HORIZONTAL);
        cats = box(c, LinearLayout.VERTICAL);
        form.addView(cats, new LinearLayout.LayoutParams(d(170), -1));
        LinearLayout right = box(c, LinearLayout.VERTICAL);
        right.setPadding(d(14), 0, 0, 0);
        target = input(c, "ID du joueur à signaler", 3);
        target.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        right.addView(target);
        text = input(c, "Explique ton problème en quelques mots…", 100);
        right.addView(text, gap(-1, 0, 1f));
        TextView send = CwUi.primaryButton(c, "Envoyer au staff");
        send.setPadding(d(16), d(11), d(16), d(11));
        send.setOnClickListener(v -> send());
        right.addView(send, gap(-1, -2, 0f));
        form.addView(right, new LinearLayout.LayoutParams(0, -1, 1f));
        panel.addView(form, new LinearLayout.LayoutParams(-1, 0, 1f));

        // conversation
        chat = box(c, LinearLayout.VERTICAL);
        ticket = CwUi.text(c, "", 12f, CwUi.MUTED, CwUi.bold(c));
        chat.addView(ticket);
        scroll = new ScrollView(c);
        thread = box(c, LinearLayout.VERTICAL);
        scroll.addView(thread);
        chat.addView(scroll, gap(-1, 0, 1f));
        LinearLayout compose = box(c, LinearLayout.HORIZONTAL);
        cancel = CwUi.ghostButton(c, "Fermer le report");
        cancel.setPadding(d(16), d(11), d(16), d(11));
        cancel.setOnClickListener(v -> {   // deux appuis pour confirmer
            if (cancel.getText().toString().startsWith("Confirmer")) cb.onCancel();
            else cancel.setText("Confirmer la fermeture");
        });
        compose.addView(cancel);
        reply = input(c, "Écris au staff…", 100);
        reply.setSingleLine(true);
        reply.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        reply.setOnEditorActionListener((v, a, e) -> { answer(); return true; });
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1f);
        rp.setMargins(d(8), 0, d(8), 0);
        compose.addView(reply, rp);
        TextView go = CwUi.primaryButton(c, "Envoyer");
        go.setPadding(d(16), d(11), d(16), d(11));
        go.setOnClickListener(v -> answer());
        compose.addView(go);
        chat.addView(compose, gap(-1, -2, 0f));
        panel.addView(chat, new LinearLayout.LayoutParams(-1, 0, 1f));

        form.setVisibility(GONE);
        chat.setVisibility(GONE);
        renderCats();
    }

    private void renderCats() {
        cats.removeAllViews();
        for (int i = 0; i < CATS.length; i++) {
            final int k = i;
            TextView chip = CwUi.chip(getContext(), CATS[i], i == cat);
            chip.setOnClickListener(v -> { cat = k; renderCats(); });
            cats.addView(chip, gap(-1, -2, 0f));
        }
        target.setVisibility(cat == 2 ? VISIBLE : GONE);
    }

    private static String clean(EditText e) { return e.getText().toString().replaceAll("\\s+", " ").trim(); }

    private void send() {
        String t = clean(text), id = clean(target);
        if (t.length() < 3) { note.setText("Écris au moins 3 caractères."); return; }
        if (cat == 2 && !id.matches("\\d{1,3}")) { note.setText("Indique l'ID du joueur."); return; }
        cb.onNew(cat, cat == 2 ? Integer.parseInt(id) : -1, t);
    }

    private void answer() {
        String t = clean(reply);
        if (t.isEmpty()) return;
        reply.setText("");
        cb.onMessage(t);
    }

    public void apply(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (o.has("loading")) return;
            int n = o.optInt("staff");
            staff.setText(n > 0 ? n + " staff en ligne" : "Aucun staff en ligne pour le moment");
            note.setText(o.optString("msg"));
            boolean open = o.optInt("open") == 1;
            form.setVisibility(open ? GONE : VISIBLE);
            chat.setVisibility(open ? VISIBLE : GONE);
            if (!open) {
                if (count >= 0) { text.setText(""); target.setText(""); }
                count = -1;
                return;
            }
            String tg = o.optString("tg"), by = o.optString("by");
            ticket.setText("Report #" + o.optInt("id") + (tg.isEmpty() ? "" : " · contre " + tg)
                    + (o.optInt("st") == 2 ? " · pris en charge par " + by : " · en attente du staff"));
            cancel.setText("Fermer le report");
            JSONArray msgs = o.optJSONArray("msgs");
            int size = msgs == null ? 0 : msgs.length();
            thread.removeAllViews();
            for (int i = 0; i < size; i++) bubble(msgs.getJSONObject(i));
            if (size != count) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            count = size;
        } catch (Exception e) {
            android.util.Log.e("CwSupport", "json", e);
        }
    }

    private void bubble(JSONObject m) {
        Context c = getContext();
        int from = m.optInt("f");   // 0 moi, 1 staff, 2 systeme
        String who = from == 2 ? "" : (from == 0 ? "Toi" : m.optString("n", "Staff")) + "  " + m.optString("h") + "\n";
        TextView b = CwUi.text(c, who + m.optString("t"), 13f, from == 2 ? CwUi.MUTED : CwUi.TEXT, CwUi.medium(c));
        if (from != 2) b.setBackground(CwUi.box(c, from == 0 ? CwUi.ACCENT_DARK : CwUi.BG_CARD, 0));
        b.setPadding(d(12), d(7), d(12), d(7));
        b.setMaxWidth(d(380));
        LinearLayout.LayoutParams p = gap(-2, -2, 0f);
        p.gravity = from == 0 ? Gravity.END : from == 1 ? Gravity.START : Gravity.CENTER_HORIZONTAL;
        thread.addView(b, p);
    }

    private EditText input(Context c, String hint, int max) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(13f);
        e.setTextColor(CwUi.TEXT);
        e.setHintTextColor(CwUi.MUTED);
        e.setBackground(CwUi.box(c, CwUi.BG_CARD, CwUi.LINE));
        e.setPadding(d(12), d(9), d(12), d(9));
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        return e;
    }

    private LinearLayout.LayoutParams gap(int w, int h, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.topMargin = d(6);
        return p;
    }

    private static LinearLayout box(Context c, int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation);
        return l;
    }

    private int d(float v) { return CwUi.dp(getContext(), v); }
}
