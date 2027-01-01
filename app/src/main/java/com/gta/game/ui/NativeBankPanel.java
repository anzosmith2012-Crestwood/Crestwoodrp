package com.gta.game.ui;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Banque native (remplace assets/bank/). Le serveur reste seul juge du code, du solde et des operations.
 * Gauche : carte bancaire et actions. Droite : historique, ou pave numerique (code / montant).
 * Aucun clavier Android : tout se tape sur le pave integre.
 */
public final class NativeBankPanel extends FrameLayout {
    public interface Listener {
        void action(String type, long pin, long amount, long target);
        void closed();
    }

    private enum Step { REGISTER, LOGIN, HOME, AMOUNT, CONFIRM }

    private final Activity activity;
    private final Listener listener;
    private final LinearLayout left, right;
    private final TextView title, toast;

    private Step step = Step.LOGIN;
    private boolean authenticated, waiting;
    private String player = "", cardLast = "----";
    private long cash, balance;
    private JSONArray history = new JSONArray();
    private String pin = "", amount = "", target = "", operation = "";
    private boolean typingTarget;
    private final Runnable hideToast;

    public NativeBankPanel(Activity activity, Listener listener) {
        super(activity);
        CwMotion.attach(this);
        this.activity = activity;
        this.listener = listener;
        setClickable(true);                       // bloque le tactile vers le jeu
        setBackgroundColor(0x80000000);
        setVisibility(GONE);

        LinearLayout panel = column();
        panel.setBackground(CwUi.box(activity, 0xF20C0F16, CwUi.LINE));
        panel.setPadding(dp(16), dp(12), dp(16), dp(14));

        LinearLayout head = row();
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = column();
        names.addView(CwUi.eyebrow(activity, "Banque de Crestwood"));
        title = CwUi.text(activity, "", 16f, CwUi.TEXT, CwUi.black(activity));
        title.setPadding(0, dp(4), 0, 0);
        names.addView(title);
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView x = CwUi.ghostButton(activity, "\u2715");
        x.setOnClickListener(v -> close(true));
        head.addView(x, new LinearLayout.LayoutParams(dp(38), dp(34)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout body = row();
        left = column();
        right = column();
        body.addView(left, new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -1, 1.05f);
        rp.leftMargin = dp(14);
        body.addView(right, rp);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, 0, 1f);
        bp.topMargin = dp(10);
        panel.addView(body, bp);

        int sw = activity.getResources().getDisplayMetrics().widthPixels;
        int sh = activity.getResources().getDisplayMetrics().heightPixels;
        addView(panel, new LayoutParams(Math.min(dp(660), sw - dp(24)), Math.min(dp(380), sh - dp(16)), Gravity.CENTER));

        toast = CwUi.text(activity, "", 12.5f, Color.WHITE, CwUi.bold(activity));
        toast.setPadding(dp(16), dp(10), dp(16), dp(10));
        toast.setVisibility(GONE);
        LayoutParams tp = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tp.topMargin = dp(8);
        addView(toast, tp);
        hideToast = () -> toast.setVisibility(GONE);
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }

    /** Ouverture (dialogue 9500). */
    public void open(String json) {
        JSONObject o = parse(json);
        if (o == null) { listener.closed(); return; }     // ne jamais laisser le joueur fige
        apply(o);
        authenticated = false;
        waiting = false;
        pin = "";
        step = o.optBoolean("hasPin", false) ? Step.LOGIN : Step.REGISTER;
        setVisibility(VISIBLE);
        bringToFront();
        render();
        message(o);
    }

    /** Mise a jour (dialogue 9501) : solde, historique, message. */
    public void update(String json) {
        JSONObject o = parse(json);
        if (o == null || !isOpen()) return;
        apply(o);
        if (waiting) {
            waiting = false;
            pin = "";
            if (o.optBoolean("ok", false) && (step == Step.REGISTER || step == Step.LOGIN || step == Step.CONFIRM)) {
                authenticated = true;
                step = Step.HOME;
            }
        }
        render();
        message(o);
    }

    public void dismiss() {
        removeCallbacks(hideToast);
        toast.setVisibility(GONE);
        setVisibility(GONE);
    }

    /** Retour Android : revient a l'accueil, ou ferme la banque. */
    public void back() {
        if (authenticated && step != Step.HOME) go(Step.HOME);
        else close(true);
    }

    private void close(boolean notify) {
        dismiss();
        if (notify) listener.closed();
    }

    private static JSONObject parse(String json) {
        try { return new JSONObject(json); } catch (Exception e) { return null; }
    }

    private void apply(JSONObject o) {
        if (o.has("player")) player = o.optString("player").replace('_', ' ');
        if (o.has("cash")) cash = o.optLong("cash");
        if (o.has("balance")) balance = o.optLong("balance");
        if (o.has("cardLast")) cardLast = o.optString("cardLast");
        JSONArray h = o.optJSONArray("history");
        if (h != null) history = h;
    }

    private void message(JSONObject o) {
        String msg = o.optString("msg", "");
        if (!msg.isEmpty()) say(msg, o.optBoolean("ok", false));
    }

    private void say(String msg, boolean ok) {
        toast.setText(msg);
        toast.setBackground(CwUi.box(activity, ok ? 0xF2157F4C : 0xF2B03A3A, 0));
        toast.setVisibility(VISIBLE);
        toast.bringToFront();
        removeCallbacks(hideToast);
        postDelayed(hideToast, 2600);
    }

    private void go(Step s) {
        step = s;
        pin = "";
        waiting = false;
        render();
    }

    // ---- affichage ----
    private void render() {
        title.setText(player.isEmpty() ? "Bonjour" : "Bonjour, " + player);
        renderLeft();
        right.removeAllViews();
        if (step == Step.HOME) renderHistory();
        else renderPad();
    }

    private void renderLeft() {
        left.removeAllViews();

        LinearLayout card = column();
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF2F6FE4, 0xFF173A7A, 0xFF0D1B38});
        g.setCornerRadius(dp(16));
        card.setBackground(g);
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        TextView brand = CwUi.text(activity, "CRESTWOOD", 11f, 0xFFFFFFFF, CwUi.black(activity));
        brand.setLetterSpacing(0.3f);
        card.addView(brand);
        TextView number = CwUi.text(activity, "\u2022\u2022\u2022\u2022  \u2022\u2022\u2022\u2022  " + cardLast, 13f, 0xCCFFFFFF, CwUi.medium(activity));
        number.setPadding(0, dp(12), 0, dp(12));
        card.addView(number);
        card.addView(CwUi.text(activity, "Solde disponible", 9.5f, 0xB3FFFFFF, CwUi.medium(activity)));
        TextView solde = CwUi.text(activity, authenticated ? money(balance) : "\u2022\u2022\u2022\u2022\u2022\u2022", 23f, 0xFFFFFFFF, CwUi.black(activity));
        solde.setPadding(0, dp(3), 0, 0);
        card.addView(solde);
        left.addView(card, new LinearLayout.LayoutParams(-1, -2));

        TextView liquide = CwUi.text(activity, "Liquide sur toi : " + money(cash), 11.5f, CwUi.MUTED, CwUi.bold(activity));
        liquide.setPadding(dp(2), dp(10), 0, dp(10));
        left.addView(liquide);

        if (!authenticated) return;
        LinearLayout actions = row();
        String[][] list = {{"withdraw", "Retirer"}, {"deposit", "D\u00e9poser"}, {"transfer", "Virement"}};
        for (int i = 0; i < list.length; i++) {
            final String id = list[i][0];
            boolean on = id.equals(operation) && step != Step.HOME;
            TextView b = CwUi.chip(activity, list[i][1], on);
            b.setOnClickListener(v -> {
                operation = id;
                amount = "";
                target = "";
                typingTarget = id.equals("transfer");
                go(Step.AMOUNT);
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1f);
            if (i > 0) p.leftMargin = dp(8);
            actions.addView(b, p);
        }
        left.addView(actions, new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderHistory() {
        right.addView(CwUi.eyebrow(activity, "Derni\u00e8res op\u00e9rations"));
        LinearLayout list = column();
        for (int i = 0; i < history.length(); i++) {
            JSONObject it = history.optJSONObject(i);
            if (it == null) continue;
            long value = it.optLong("amount");
            LinearLayout line = row();
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBackground(CwUi.box(activity, CwUi.BG_CARD, 0));
            line.setPadding(dp(12), dp(9), dp(12), dp(9));
            LinearLayout info = column();
            info.addView(CwUi.text(activity, it.optString("desc", "Op\u00e9ration"), 12f, CwUi.TEXT, CwUi.bold(activity)));
            TextView date = CwUi.text(activity, it.optString("date"), 9.5f, CwUi.MUTED, CwUi.medium(activity));
            date.setPadding(0, dp(3), 0, 0);
            info.addView(date);
            line.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            line.addView(CwUi.text(activity, (value >= 0 ? "+ " : "- ") + money(Math.abs(value)), 12.5f,
                    value >= 0 ? 0xFF4ADE80 : 0xFFF87171, CwUi.black(activity)));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(6);
            list.addView(line, p);
        }
        if (list.getChildCount() == 0) {
            TextView none = CwUi.text(activity, "Aucune op\u00e9ration r\u00e9cente", 12f, CwUi.MUTED, CwUi.medium(activity));
            none.setPadding(0, dp(16), 0, 0);
            list.addView(none);
        }
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list, new ViewGroup.LayoutParams(-1, -2));
        right.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
    }

    private void renderPad() {
        final boolean isAmount = step == Step.AMOUNT;
        String heading = step == Step.REGISTER ? "Cr\u00e9e ton code \u00e0 4 chiffres"
                : step == Step.LOGIN ? "Entre ton code secret"
                : step == Step.CONFIRM ? "Code pour valider " + money(number(amount))
                : operation.equals("transfer") ? "Virement" : operation.equals("deposit") ? "Montant \u00e0 d\u00e9poser" : "Montant \u00e0 retirer";
        right.addView(CwUi.eyebrow(activity, heading));

        if (isAmount && operation.equals("transfer")) {
            LinearLayout fields = row();
            TextView id = CwUi.chip(activity, target.isEmpty() ? "ID joueur" : "ID " + target, typingTarget);
            TextView sum = CwUi.chip(activity, amount.isEmpty() ? "Montant" : money(number(amount)), !typingTarget);
            id.setOnClickListener(v -> { typingTarget = true; render(); });
            sum.setOnClickListener(v -> { typingTarget = false; render(); });
            fields.addView(id, new LinearLayout.LayoutParams(0, dp(36), 1f));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(36), 1.4f);
            sp.leftMargin = dp(8);
            fields.addView(sum, sp);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
            fp.topMargin = dp(8);
            right.addView(fields, fp);
        } else {
            String shown = isAmount ? money(number(amount))
                    : "\u25CF \u25CF \u25CF \u25CF".substring(0, Math.max(0, pin.length() * 2 - 1))
                    + (pin.length() > 0 && pin.length() < 4 ? " " : "")
                    + "\u25CB \u25CB \u25CB \u25CB".substring(pin.length() * 2 > 7 ? 7 : pin.length() * 2);
            TextView display = CwUi.text(activity, shown, 20f, CwUi.TEXT, CwUi.black(activity));
            display.setGravity(Gravity.CENTER);
            right.addView(display, new LinearLayout.LayoutParams(-1, dp(44)));
        }

        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", isAmount ? "TOUT" : "C", "0", "\u232B"};
        LinearLayout pad = column();
        for (int r = 0; r < 4; r++) {
            LinearLayout line = row();
            for (int c = 0; c < 3; c++) {
                final String k = keys[r * 3 + c];
                TextView b = CwUi.chip(activity, k, false);
                b.setTextSize(15f);
                b.setPadding(0, 0, 0, 0);
                b.setOnClickListener(v -> press(k));
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f);
                if (c > 0) p.leftMargin = dp(6);
                line.addView(b, p);
            }
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1f);
            if (r > 0) p.topMargin = dp(6);
            pad.addView(line, p);
        }
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, 0, 1f);
        pp.topMargin = dp(6);
        right.addView(pad, pp);

        TextView ok = CwUi.primaryButton(activity, waiting ? "PATIENTE\u2026" : isAmount ? "CONTINUER" : "VALIDER");
        ok.setEnabled(!waiting);
        ok.setOnClickListener(v -> validate());
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-1, dp(40));
        op.topMargin = dp(8);
        right.addView(ok, op);
    }

    private void press(String k) {
        if (waiting) return;
        boolean isAmount = step == Step.AMOUNT;
        String value = !isAmount ? pin : typingTarget ? target : amount;
        if (k.equals("C")) value = "";
        else if (k.equals("\u232B")) value = value.isEmpty() ? "" : value.substring(0, value.length() - 1);
        else if (k.equals("TOUT")) {
            if (!typingTarget) value = String.valueOf(operation.equals("deposit") ? cash : balance);
        } else if (value.length() < (!isAmount ? 4 : typingTarget ? 3 : 10)) value += k;

        if (!isAmount) pin = value;
        else if (typingTarget) target = value;
        else amount = value;
        render();
        if (step == Step.LOGIN && pin.length() == 4) validate();
    }

    private void validate() {
        if (waiting) return;
        if (step == Step.AMOUNT) {
            if (operation.equals("transfer") && target.isEmpty()) { say("Entre l'ID du joueur", false); return; }
            if (number(amount) <= 0) {
                if (typingTarget) { typingTarget = false; render(); return; }
                say("Entre un montant", false);
                return;
            }
            go(Step.CONFIRM);
            return;
        }
        if (pin.length() != 4) { say("Le code fait 4 chiffres", false); return; }
        waiting = true;
        String type = step == Step.REGISTER ? "register_pin" : step == Step.LOGIN ? "verify_pin" : operation;
        boolean money = step == Step.CONFIRM;
        listener.action(type, number(pin), money ? number(amount) : 0, money ? number(target) : 0);
        render();
        // sans reponse du serveur, on rend la main
        postDelayed(() -> { if (waiting && isOpen()) { waiting = false; pin = ""; render(); } }, 5000);
    }

    // ---- outils ----
    private static long number(String s) {
        try { return s.isEmpty() ? 0 : Math.min(2000000000L, Long.parseLong(s)); } catch (NumberFormatException e) { return 0; }
    }

    private static String money(long v) {
        return String.format(java.util.Locale.US, "%,d", v).replace(',', ' ') + " $";
    }

    private int dp(float v) { return CwUi.dp(activity, v); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }
}
