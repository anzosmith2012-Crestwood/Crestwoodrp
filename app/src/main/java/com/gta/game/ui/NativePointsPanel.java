package com.gta.game.ui;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/** Panneau admin "Mappings et points" en vues Android (remplace assets/mapadmin). Donnees : dialogue "@maps". */
public final class NativePointsPanel {

    public interface Listener {
        void command(String action, String arg);   // -> /mapact <action> <arg>
        void closed();
    }

    private static final String[] TABS = {"Mappings", "Entrées / sorties", "Points", "Intérieurs"};
    private static final String[] TYPES = {"Tous", "Banque", "Supérette 24/7", "Pompe à essence", "Location", "Siège d'emploi"};

    private final Activity activity;
    private final Listener listener;
    private Dialog dialog;
    private LinearLayout tabs, bar, list;
    private ScrollView scroll;
    private TextView status;
    private int view, filter, newType = 1, newJob = 0;
    private String typedName = "";

    public NativePointsPanel(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    public boolean isOpen() { return dialog != null && dialog.isShowing(); }

    public void show(String json) {
        if (activity.isFinishing()) return;
        if (!isOpen()) build();
        update(json);
    }

    public void dismiss() {
        if (dialog != null) {
            try { dialog.dismiss(); } catch (Exception ignored) { }
            dialog = null;
        }
    }

    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }

    private static GradientDrawable box(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        return g;
    }

    private GradientDrawable gradient(int top, int bottom, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        g.setCornerRadius(radius);
        return g;
    }

    private GradientDrawable blue() { return gradient(0xFF4B8FFF, 0xFF2F74F0, dp(11)); }

    /** Onglet ou filtre : pastille arrondie comme sur la page d'origine. */
    private Button pill(String label, boolean on, boolean chip, Runnable action) {
        Button b = button(label, false, action);
        GradientDrawable g = box(on ? (chip ? Color.WHITE : 0xFF1C2B4A) : (chip ? 0x0CFFFFFF : 0), dp(16));
        if (on && !chip) g.setStroke(dp(1), 0x663B82FF);
        else if (chip) g.setStroke(dp(1), 0x29FFFFFF);
        b.setBackground(g);
        b.setTextColor(on ? (chip ? 0xFF111111 : Color.WHITE) : 0xFF8C94A0);
        return b;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String label, boolean main, Runnable action) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(main ? Color.WHITE : 0xFFD3D8DF);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        GradientDrawable g = main ? blue() : box(0x0CFFFFFF, dp(11));
        if (!main) g.setStroke(dp(1), 0x29FFFFFF);
        b.setBackground(g);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(p);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    /** Suppression en deux touches. */
    private Button delete(Runnable action) {
        final boolean[] armed = {false};
        final Button[] b = new Button[1];
        b[0] = button("Supprimer", false, () -> {
            if (armed[0]) { armed[0] = false; action.run(); return; }
            armed[0] = true;
            b[0].setText("Confirmer ?");
            b[0].postDelayed(() -> { armed[0] = false; b[0].setText("Supprimer"); }, 2500);
        });
        b[0].setTextColor(Color.WHITE);
        b[0].setBackground(gradient(0xFFF0585E, 0xFFD23A40, dp(11)));
        return b[0];
    }

    private LinearLayout line() {
        LinearLayout l = new LinearLayout(activity);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private View scrollable(LinearLayout content) {
        HorizontalScrollView h = new HorizontalScrollView(activity);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(content);
        return h;
    }

    private void build() {
        dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(gradient(0xF51A212E, 0xF5101318, dp(16)));
        root.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout head = line();
        TextView title = text("Mappings & points", 18, 0xFFEEF1F5);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        head.addView(button("✕", false, () -> { dismiss(); listener.closed(); }));
        root.addView(head);

        status = text("", 11, 0xFFAAAAAA);
        root.addView(status);
        tabs = line();
        root.addView(scrollable(tabs));
        bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.VERTICAL);
        root.addView(bar);
        scroll = new ScrollView(activity);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> { dialog = null; listener.closed(); });   // touche retour
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            w.getDecorView().setSystemUiVisibility(activity.getWindow().getDecorView().getSystemUiVisibility());
        }
        dialog.show();
        if (w != null) {
            w.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            int width = activity.getResources().getDisplayMetrics().widthPixels;
            int height = activity.getResources().getDisplayMetrics().heightPixels;
            w.setLayout(Math.min(width * 96 / 100, dp(820)), height * 94 / 100);
        }
    }

    private void update(String json) {
        if (!isOpen()) return;
        try {
            JSONObject d = new JSONObject(json);
            int previous = view;
            view = d.optInt("view", 0);
            filter = d.optInt("filter", 0);
            JSONArray c = d.optJSONArray("counts");
            String msg = d.optString("msg", "");
            if (!msg.isEmpty()) {
                status.setText(msg);
                status.setTextColor(d.optInt("ok", 1) == 1 ? 0xFF7CE6A0 : 0xFFFF8A95);
            } else if (c != null) {
                status.setText(c.optInt(0) + " points · " + c.optInt(1) + " banques · " + c.optInt(2) + " 24/7 · "
                        + c.optInt(3) + " pompes · " + c.optInt(4) + " locations · " + c.optInt(5) + " emplois");
                status.setTextColor(0xFFAAAAAA);
            }
            tabs.removeAllViews();
            for (int i = 0; i < TABS.length; i++) {
                final int tab = i;
                tabs.addView(pill(TABS[i], i == view, false, () -> listener.command("view", tab + " 0")));
            }
            buildBar(d.optJSONArray("jobs"), c);
            buildList(d.optJSONArray("list"));
            if (previous != view) scroll.scrollTo(0, 0);
        } catch (Exception e) {
            status.setText("Données illisibles : " + e.getMessage());
        }
    }

    private EditText nameField(String hint) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setText(typedName);
        e.setSingleLine(true);
        e.setTextSize(13);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF888888);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(30)});
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        return e;
    }

    private String takeName(EditText e) {
        String s = java.text.Normalizer.normalize(e.getText().toString(), java.text.Normalizer.Form.NFD)
                .replaceAll("[^A-Za-z0-9 ./-]", "").trim();
        e.setText("");
        typedName = "";
        return s;
    }

    private Spinner spinner(String[] items, int selected, java.util.function.IntConsumer onPick) {
        Spinner s = new Spinner(activity);
        ArrayAdapter<String> a = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
        if (selected >= 0 && selected < items.length) s.setSelection(selected);
        s.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) { onPick.accept(pos); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        return s;
    }

    private void buildBar(JSONArray jobs, JSONArray counts) {
        bar.removeAllViews();
        if (view == 1) {
            LinearLayout l = line();
            EditText name = nameField("Nom du portail");
            l.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            l.addView(button("Nouveau : entrée ici", true, () -> listener.command("pnew", takeName(name))));
            bar.addView(l);
        } else if (view == 3) {
            bar.addView(button("Tout placer sur les bâtiments suggérés", true, () -> listener.command("ipall", "")));
        } else if (view == 2) {
            LinearLayout chips = line();
            for (int i = 0; i < TYPES.length; i++) {
                final int t = i;
                String n = counts != null ? " (" + counts.optInt(i) + ")" : "";
                chips.addView(pill(TYPES[i] + n, i == filter, true, () -> listener.command("view", "2 " + t)));
            }
            bar.addView(scrollable(chips));
            if (filter > 0) newType = filter;

            final String[] jobNames = new String[jobs == null ? 0 : jobs.length()];
            final int[] jobIds = new int[jobNames.length];
            for (int i = 0; i < jobNames.length; i++) {
                JSONArray j = jobs.optJSONArray(i);
                jobIds[i] = j.optInt(0);
                jobNames[i] = j.optString(1) + (j.optInt(2) == 1 ? " (déjà posé)" : "");
            }
            LinearLayout l = line();
            EditText name = nameField("Nom (optionnel)");
            Spinner job = spinner(jobNames, newJob, pos -> newJob = pos);
            String[] types = new String[TYPES.length - 1];
            System.arraycopy(TYPES, 1, types, 0, types.length);
            l.addView(spinner(types, newType - 1, pos -> {
                newType = pos + 1;
                job.setVisibility(newType == 5 ? View.VISIBLE : View.GONE);
                name.setVisibility(newType == 5 ? View.GONE : View.VISIBLE);
            }));
            l.addView(job);
            job.setVisibility(newType == 5 ? View.VISIBLE : View.GONE);
            name.setVisibility(newType == 5 ? View.GONE : View.VISIBLE);
            l.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            l.addView(button("Poser ici", true, () -> {
                int sub = (newType == 5 && newJob >= 0 && newJob < jobIds.length) ? jobIds[newJob] : 0;
                listener.command("ptnew", newType + " " + sub + " " + takeName(name));
            }));
            bar.addView(l);
        }
    }

    private void row(String title, String sub, Button... actions) {
        LinearLayout r = line();
        r.setBackground(box(0x0CFFFFFF, dp(4)));
        r.setPadding(dp(10), dp(6), dp(8), dp(6));
        LinearLayout info = new LinearLayout(activity);
        info.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 13, Color.WHITE);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        info.addView(t);
        info.addView(text(sub, 10, 0xFF8E8E8E));
        r.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout a = line();
        for (Button b : actions) a.addView(b);
        r.addView(actions.length > 2 ? scrollable(a) : a, actions.length > 2 ? new LinearLayout.LayoutParams(0, -2, 2) : new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(6);
        list.addView(r, p);
    }

    private void buildList(JSONArray items) {
        list.removeAllViews();
        if (items == null || items.length() == 0) {
            list.addView(text("Rien à afficher.", 12, 0xFF999999));
            return;
        }
        for (int i = 0; i < items.length(); i++) {
            JSONArray it = items.optJSONArray(i);
            if (it == null) continue;
            final String id = String.valueOf(it.optInt(0));
            if (view == 0) {
                row(it.optString(1), it.optInt(2) + " objets · arrivée " + (it.optInt(3) == 1 ? "réglée" : "auto"),
                        button("Aller", true, () -> listener.command("maptp", id)),
                        button("Arrivée ici", false, () -> listener.command("maparr", id)));
            } else if (view == 1) {
                row(it.optString(1), "entrée " + (it.optInt(2) == 1 ? "✓" : "✗") + " · sortie " + (it.optInt(3) == 1 ? "✓" : "✗"),
                        button("Entrée ici", false, () -> listener.command("pout", id)),
                        button("Sortie ici", false, () -> listener.command("pin", id)),
                        button("→ Entrée", false, () -> listener.command("ptpout", id)),
                        button("→ Sortie", false, () -> listener.command("ptpin", id)),
                        delete(() -> listener.command("pdel", id)));
            } else if (view == 3) {
                String sub = it.optString(2) + " · intérieur " + it.optInt(3) + (it.optInt(5) == 1 ? " · placé ✓" : " · non placé");
                Button here = button("Placer ici", true, () -> listener.command("ipre", id));
                if (it.optInt(4) == 1) row(it.optString(1), sub, button("Aller", false, () -> listener.command("ipgo", id)), here);
                else row(it.optString(1), sub, here);
            } else {
                int type = it.optInt(1);
                row(it.optString(2), (type > 0 && type < TYPES.length ? TYPES[type] : "?") + " · " + it.optInt(3) + ", " + it.optInt(4),
                        button("Aller", true, () -> listener.command("pttp", id)),
                        delete(() -> listener.command("ptdel", id)));
            }
        }
    }
}
