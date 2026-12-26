package com.gta.game.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Telephone natif (remplace assets/phone/index.html). Partage par les clients 64 et 32 bits. */
public final class NativePhonePanel extends View implements PhoneScreen.G, PhoneScreen.Host {
    public interface Callback { void onAction(String type, String json); }

    private final Callback callback;
    private final PhoneScreen screen;
    private final SharedPreferences prefs;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final Path path = new Path();
    private final Map<String, Bitmap> images = new HashMap<>();
    private final Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private Canvas canvas;
    private float scale = 1, left, top, downX, downY, lastY;
    private boolean dragging;
    private AlertDialog dialog;

    /** Sans reponse du serveur en 4 s, le telephone se referme (comme l'ancienne page). */
    private final Runnable noAnswer = () -> { if (isOpen() && !ready()) action("close", new HashMap<>()); };
    private final Runnable tick = new Runnable() {
        @Override public void run() { invalidate(); if (isOpen()) postDelayed(this, 1000); }
    };

    public NativePhonePanel(Context c, Callback cb) {
        super(c);
        callback = cb;
        prefs = c.getSharedPreferences("crestwood_phone_native", Context.MODE_PRIVATE);
        screen = new PhoneScreen(this);
        screen.setWall(prefs.getString("wall", ""));
        setVisibility(GONE);
    }

    public boolean isOpen() { return getVisibility() == VISIBLE; }
    private boolean ready() { return screen.ready; }

    public void open() {
        screen.reset();
        setVisibility(VISIBLE);
        bringToFront();
        removeCallbacks(noAnswer);
        removeCallbacks(tick);
        postDelayed(noAnswer, 4000);
        post(tick);
    }

    public void close() {
        removeCallbacks(noAnswer);
        removeCallbacks(tick);
        if (dialog != null) { dialog.dismiss(); dialog = null; }
        setVisibility(GONE);
        images.clear();
    }

    /** Evenement serveur "@phone" (dialogue 9700). */
    public void onNative(String raw) {
        try {
            JSONObject d = new JSONObject(raw);
            String ev = d.optString("ev", ""), num = d.optString("num", "");
            switch (ev) {
                case "sync": {
                    if (d.has("own") && d.optInt("own") == 0) { action("close", new HashMap<>()); return; }
                    removeCallbacks(noAnswer);
                    screen.ready = true;
                    screen.num = num;
                    screen.has = d.optInt("has") != 0;
                    screen.unread = d.optInt("unread");
                    screen.cash = d.optLong("cash");
                    screen.bank = d.optLong("bank");
                    fill(screen.contacts, d.optJSONArray("contacts"), 3);
                    JSONObject c = d.optJSONObject("call");
                    if (c != null && c.optInt("st") != 0) {
                        int st = c.optInt("st");
                        PhoneScreen.Call call = new PhoneScreen.Call();
                        call.name = c.optString("name", "").isEmpty() ? screen.nameOf(c.optString("num")) : c.optString("name");
                        call.st = st == 2 ? "incoming" : st == 3 ? "incall" : "ringing";
                        call.since = st == 3 ? c.optLong("since") * 1000 : System.currentTimeMillis();
                        screen.call = call;
                    }
                    break;
                }
                case "simnew":
                    screen.has = true;
                    if (!num.isEmpty()) screen.num = num;
                    screen.toast("Puce activée : " + PhoneScreen.fmt(screen.num));
                    action("sync", new HashMap<>());
                    break;
                case "convs": {
                    fill(screen.convs, d.optJSONArray("list"), 5);
                    int n = 0;
                    for (String[] c : screen.convs) if (!"1".equals(c[3])) n += Integer.parseInt(c[4].isEmpty() ? "0" : c[4]);
                    screen.unread = n;
                    break;
                }
                case "recents": fill(screen.recents, d.optJSONArray("list"), 3); break;
                case "conv":
                    screen.convNum = num;
                    fill(screen.msgs, d.optJSONArray("msgs"), 2);
                    screen.scrollToBottom();
                    action("convs", new HashMap<>());
                    break;
                case "sent": screen.toast("Message envoyé"); action("convs", new HashMap<>()); break;
                case "sms": {
                    String from = d.optString("from");
                    if (screen.isChatWith(from)) action("conv", one("num", from));
                    else {
                        String name = d.optString("name", "");
                        screen.toast((name.isEmpty() ? PhoneScreen.fmt(from) : name) + " : " + d.optString("text"));
                        action("convs", new HashMap<>());
                    }
                    break;
                }
                case "call":
                    if ("ended".equals(d.optString("st"))) {
                        screen.call = null;
                        screen.toast(d.optString("why", "Appel terminé"));
                        action("recents", new HashMap<>());
                    } else {
                        PhoneScreen.Call call = new PhoneScreen.Call();
                        call.name = d.optString("name", "").isEmpty() ? screen.nameOf(num) : d.optString("name");
                        call.st = d.optString("st");
                        call.since = System.currentTimeMillis();
                        screen.call = call;
                    }
                    break;
                case "sos": {
                    String st = d.optString("st");
                    String name = d.optString("name", "");
                    screen.toast("taken".equals(st) ? (name.isEmpty() ? "Un agent" : name) + " arrive"
                            : "done".equals(st) ? "Intervention clôturée"
                            : d.optInt("n") > 0 ? "Demande transmise (" + d.optInt("n") + " en service)" : "Personne en service pour le moment");
                    break;
                }
                case "wave":
                    screen.bank = d.optLong("bank", screen.bank);
                    screen.toast(("in".equals(d.optString("st")) ? "Reçu : " : "Envoyé : ") + PhoneScreen.money(d.optLong("amount")));
                    break;
                case "err":
                    screen.toast(d.optString("msg", "Erreur"));
                    if (screen.call != null && !"incall".equals(screen.call.st)) screen.call = null;
                    break;
                default: break;
            }
            invalidate();
        } catch (Exception e) {
            android.util.Log.e("CwPhone", "evenement", e);
        }
    }

    private static void fill(java.util.List<String[]> out, JSONArray in, int n) {
        out.clear();
        if (in == null) return;
        for (int i = 0; i < in.length(); i++) {
            JSONArray row = in.optJSONArray(i);
            if (row == null) continue;
            String[] v = new String[n];
            for (int k = 0; k < n; k++) v[k] = row.optString(k, "");
            out.add(v);
        }
    }

    private static Map<String, String> one(String k, String v) {
        Map<String, String> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    // ---- PhoneScreen.Host ----
    @Override public void action(String type, Map<String, String> args) {
        callback.onAction(type, new JSONObject(args).toString());
    }
    @Override public void saveWall(String wall) { prefs.edit().putString("wall", wall).apply(); }
    @Override public void changed() { invalidate(); }

    @Override public void prompt(String id, String hint, String current, boolean numeric, int max) {
        EditText e = new EditText(getContext());
        e.setText(current);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setSelection(e.length());
        e.setInputType(numeric ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        dialog = new AlertDialog.Builder(getContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setView(e)
                .setPositiveButton("OK", (d, w) -> screen.setField(id, e.getText().toString()))
                .setNegativeButton("Annuler", null)
                .show();
        e.requestFocus();
    }

    // ---- dessin ----
    @Override protected void onDraw(Canvas c) {
        float h = getHeight(), w = getWidth(), d = getResources().getDisplayMetrics().density;
        scale = Math.min((h - 12 * d) / 517f, (w - 80 * d) / 250f);
        left = (w - 250 * scale) / 2;
        top = (h - 517 * scale) / 2;
        if (!screen.ready) return;   // visible seulement si le serveur confirme le telephone
        canvas = c;
        c.save();
        c.translate(left, top);
        c.scale(scale, scale);
        screen.draw(this);
        c.restore();
        canvas = null;
    }

    @Override public void rect(float x, float y, float w, float h, float r, int argb) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(argb);
        box.set(x, y, x + w, y + h);
        canvas.drawRoundRect(box, r, r, paint);
    }
    @Override public void stroke(float x, float y, float w, float h, float r, float width, int argb) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(argb);
        box.set(x, y, x + w, y + h);
        canvas.drawRoundRect(box, r, r, paint);
        paint.setStyle(Paint.Style.FILL);
    }
    private Bitmap load(String name) {
        if (images.containsKey(name)) return images.get(name);
        Bitmap b = null;
        try (InputStream in = getContext().getAssets().open("phone/" + name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            if (name.startsWith("wall/")) o.inSampleSize = 2;
            b = BitmapFactory.decodeStream(in, null, o);
        } catch (Exception e) {
            android.util.Log.w("CwPhone", "image absente : " + name);
        }
        images.put(name, b);
        return b;
    }
    @Override public void image(String name, float x, float y, float w, float h, float r) {
        Bitmap b = load(name);
        if (b == null) return;
        float ratio = w / h;
        int sw = b.getWidth(), sh = b.getHeight();
        if (sw > sh * ratio) sw = Math.round(sh * ratio); else sh = Math.round(sw / ratio);
        int sx = (b.getWidth() - sw) / 2, sy = (b.getHeight() - sh) / 2;
        box.set(x, y, x + w, y + h);
        if (r > 0) { canvas.save(); clip(x, y, w, h, r); }
        paint.setColor(0xFF000000);
        canvas.drawBitmap(b, new Rect(sx, sy, sx + sw, sy + sh), box, paint);
        if (r > 0) canvas.restore();
    }
    private void font(float size, int weight) {
        paint.setTextSize(size);
        paint.setTypeface(weight == 2 ? Typeface.DEFAULT_BOLD : weight == 0 ? light : Typeface.DEFAULT);
    }
    @Override public void text(String s, float x, float baseline, float size, int argb, int weight, int align) {
        font(size, weight);
        paint.setColor(argb);
        paint.setTextAlign(align == 1 ? Paint.Align.CENTER : align == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
        canvas.drawText(s, x, baseline, paint);
    }
    @Override public float measure(String s, float size, int weight) {
        font(size, weight);
        return paint.measureText(s);
    }
    @Override public void save() { canvas.save(); }
    @Override public void restore() { canvas.restore(); }
    @Override public void clip(float x, float y, float w, float h, float r) {
        path.reset();
        box.set(x, y, x + w, y + h);
        path.addRoundRect(box, r, r, Path.Direction.CW);
        canvas.clipPath(path);
    }

    // ---- tactile : hors du telephone, le jeu garde la main ----
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - left) / scale, y = (e.getY() - top) / scale;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!screen.ready || x < 0 || x > 290 || y < 0 || y > 517 || (x > 250 && y > 44)) return false;
                downX = e.getX(); downY = lastY = e.getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.hypot(e.getX() - downX, e.getY() - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) dragging = true;
                if (dragging) screen.scrollBy((lastY - e.getY()) / scale);
                lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) { screen.tap(x, y); performClick(); }
                return true;
            default:
                return true;
        }
    }
    @Override public boolean performClick() { return super.performClick(); }
}
