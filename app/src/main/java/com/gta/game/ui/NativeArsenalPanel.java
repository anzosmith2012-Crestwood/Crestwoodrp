package com.gta.game.ui;

import android.app.Activity;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;

/** Arsenal natif (remplace assets/arsenal/index.html). Le serveur reste seul juge de ce qui est donne. */
public final class NativeArsenalPanel extends FrameLayout {
    public interface Listener {
        void take(String item);
        void closed();
    }

    private static final String[] NAMES = {"Pistolet (PT)", "Taser", "Lampe torche", "Glock 19", "Pistolet AP", "SMG MK2", "AUG", "Carabine sp\u00e9ciale", "Carabine sp\u00e9ciale MK2", "Gilet pare-balles", "Boisson \u00e9nergisante", "Menottes", "Radio", "Adr\u00e9naline"};
    private static final int FIRST_GEAR = 9;

    private final Activity activity;
    private final Listener listener;
    private final GridLayout grid;
    private final TextView subtitle, weapons, gear, info;
    private final int cardWidth;
    private boolean showGear;

    public NativeArsenalPanel(Activity activity, Listener listener) {
        super(activity);
        CwMotion.attach(this);
        this.activity = activity;
        this.listener = listener;
        setClickable(true);
        setBackgroundColor(0xB3000000);
        setVisibility(GONE);

        int w = Math.min(dp(700), activity.getResources().getDisplayMetrics().widthPixels - dp(24));
        int h = Math.min(dp(390), activity.getResources().getDisplayMetrics().heightPixels - dp(16));
        cardWidth = (w - dp(32) - dp(8) * 5) / 5;

        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(CwUi.box(activity, 0xFA0A0F1C, 0x553B82F6));
        panel.setPadding(dp(16), dp(12), dp(16), dp(10));

        LinearLayout head = new LinearLayout(activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(CwUi.text(activity, "ARSENAL", 20f, 0xFFFFFFFF, CwUi.black(activity)));
        subtitle = CwUi.text(activity, "", 11f, CwUi.MUTED, CwUi.medium(activity));
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        weapons = tab("Armes", false);
        gear = tab("\u00c9quipements", true);
        head.addView(weapons, new LinearLayout.LayoutParams(dp(96), dp(34)));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(124), dp(34));
        gp.leftMargin = dp(6);
        head.addView(gear, gp);
        TextView x = CwUi.ghostButton(activity, "\u2715");
        x.setOnClickListener(v -> close());
        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(dp(38), dp(34));
        xp.leftMargin = dp(14);
        head.addView(x, xp);
        panel.addView(head);

        grid = new GridLayout(activity);
        grid.setColumnCount(5);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(grid);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, 0, 1f);
        sp.topMargin = dp(10);
        panel.addView(scroll, sp);

        info = CwUi.text(activity, "", 10.5f, CwUi.MUTED, CwUi.medium(activity));
        info.setPadding(0, dp(8), 0, 0);
        panel.addView(info);
        addView(panel, new LayoutParams(w, h, Gravity.CENTER));
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }

    public void open(String who) {
        subtitle.setText(who == null || who.isEmpty() ? "Armurerie de service" : who.replace('_', ' '));
        showGear = false;
        render();
        setVisibility(VISIBLE);
        bringToFront();
    }

    public void close() {
        if (!isOpen()) return;
        setVisibility(GONE);
        listener.closed();
    }

    private TextView tab(String label, boolean forGear) {
        TextView t = CwUi.text(activity, label, 11.5f, 0xFFFFFFFF, CwUi.bold(activity));
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> { showGear = forGear; render(); });
        return t;
    }

    private void render() {
        weapons.setBackground(CwUi.box(activity, showGear ? 0x14FFFFFF : 0xFF2563EB, 0));
        gear.setBackground(CwUi.box(activity, showGear ? 0xFF2563EB : 0x14FFFFFF, 0));
        info.setText("Munitions fournies avec l'arme. Les armes sont reprises \u00e0 la fin du service.");
        grid.removeAllViews();
        int from = showGear ? FIRST_GEAR : 0, to = showGear ? NAMES.length : FIRST_GEAR;
        for (int i = from; i < to; i++) addCard(i, i - from);
    }

    private void addCard(int index, int position) {
        final String name = NAMES[index];
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(CwUi.box(activity, 0xFF121A2B, 0x22FFFFFF));
        card.setPadding(dp(8), dp(8), dp(8), dp(8));

        ImageView image = new ImageView(activity);
        GradientDrawable tile = new GradientDrawable();
        tile.setColor(0xFF0C1221);
        tile.setCornerRadius(dp(10));
        image.setBackground(tile);
        image.setPadding(dp(4), dp(4), dp(4), dp(4));
        try (InputStream in = activity.getAssets().open("arsenal/img/" + index + ".jpg")) {
            image.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (java.io.IOException ignored) { }
        card.addView(image, new LinearLayout.LayoutParams(-1, dp(58)));

        TextView label = CwUi.text(activity, name, 10.5f, CwUi.TEXT, CwUi.bold(activity));
        label.setGravity(Gravity.CENTER);
        label.setLines(2);
        label.setPadding(0, dp(6), 0, dp(4));
        card.addView(label, new LinearLayout.LayoutParams(-1, -2));

        TextView take = CwUi.primaryButton(activity, "PRENDRE");
        take.setTextSize(10f);
        take.setOnClickListener(v -> {
            take.setEnabled(false);            // evite les demandes en rafale
            info.setText("Demande envoy\u00e9e : " + name);
            listener.take(name);
            take.postDelayed(() -> take.setEnabled(true), 1500);
        });
        card.addView(take, new LinearLayout.LayoutParams(-1, dp(28)));

        GridLayout.LayoutParams p = new GridLayout.LayoutParams();
        p.width = cardWidth;
        if (position % 5 != 0) p.leftMargin = dp(8);
        if (position >= 5) p.topMargin = dp(8);
        grid.addView(card, p);
    }

    private int dp(float v) { return CwUi.dp(activity, v); }
}
