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
    public interface Callback {
        void onAction(String type, String json);
        /** Capture de la zone du jeu (pixels de la vue). Le resultat revient par onPhoto. */
        void onCapture(int left, int top, int width, int height, int viewWidth, int viewHeight);
        /** Micro pendant un appel. */
        void onTalk(boolean on);
    }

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
    private java.util.List<String> photoList;
    private Runnable held;
    private boolean wantCamera;
    private final Runnable repeat = new Runnable() {
        @Override public void run() { if (held != null && isOpen()) { held.run(); postDelayed(this, 220); } }
    };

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
        wantCamera = false;
        setVisibility(VISIBLE);
        // le telephone glisse depuis la droite
        setTranslationX(320 * getResources().getDisplayMetrics().density);
        animate().translationX(0).setDuration(260).start();
        bringToFront();
        removeCallbacks(noAnswer);
        removeCallbacks(tick);
        postDelayed(noAnswer, 4000);
        post(tick);
    }

    public void close() {
        removeCallbacks(noAnswer);
        removeCallbacks(tick);
        removeCallbacks(repeat);
        held = null;
        screen.setMic(false);
        screen.leaveCamera();
        animate().cancel();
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
                    if (wantCamera) { wantCamera = false; screen.openCamera(); }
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
            if (screen.call == null || !"incall".equals(screen.call.st)) screen.setMic(false);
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

    /** Ouvre directement l'appareil photo (des que le serveur a confirme le telephone). */
    public void showCamera() {
        if (screen.ready) screen.openCamera(); else wantCamera = true;
        invalidate();
    }

    // ---- photos (fichiers prives de l'application) ----
    private java.io.File photoDir() {
        java.io.File d = new java.io.File(getContext().getFilesDir(), "cw_photos");
        d.mkdirs();
        return d;
    }
    @Override public java.util.List<String> photos() {
        if (photoList != null) return photoList;
        photoList = new java.util.ArrayList<>();
        String[] names = photoDir().list();
        if (names == null) return photoList;
        java.util.Arrays.sort(names, java.util.Collections.reverseOrder());
        for (String n : names) photoList.add("file:" + n);
        return photoList;
    }
    @Override public void deletePhoto(String path) {
        new java.io.File(photoDir(), path.substring(5)).delete();
        images.remove(path);
        photoList = null;
    }
    @Override public void shoot(float x, float y, float w, float h) {
        callback.onCapture(Math.round(left + x * scale), Math.round(top + y * scale),
                Math.round(w * scale), Math.round(h * scale), getWidth(), getHeight());
    }
    /** Reponse de la capture : "capturing", "captured" (url data:...;base64) ou "error". */
    public void onPhoto(String status, String url, String message) {
        post(() -> {
            if ("capturing".equals(status)) return;
            boolean ok = false;
            if ("captured".equals(status)) {
                try (java.io.OutputStream out = new java.io.FileOutputStream(
                        new java.io.File(photoDir(), System.currentTimeMillis() + ".jpg"))) {
                    out.write(android.util.Base64.decode(url.substring(url.indexOf(',') + 1), android.util.Base64.DEFAULT));
                    ok = true;
                } catch (Exception e) {
                    android.util.Log.e("CwPhone", "photo", e);
                }
                photoList = null;
                java.util.List<String> all = photos();
                while (all.size() > 24) deletePhotoAndRefresh(all.get(all.size() - 1), all);
            }
            screen.photoDone(ok, message.isEmpty() ? "Impossible d'enregistrer la photo." : message);
        });
    }
    private void deletePhotoAndRefresh(String path, java.util.List<String> all) {
        new java.io.File(photoDir(), path.substring(5)).delete();
        images.remove(path);
        all.remove(path);
    }

    // ---- PhoneScreen.Host ----
    @Override public void action(String type, Map<String, String> args) {
        callback.onAction(type, new JSONObject(args).toString());
    }
    @Override public void saveWall(String wall) { prefs.edit().putString("wall", wall).apply(); }
    @Override public void changed() { invalidate(); }
    @Override public void talk(boolean on) { callback.onTalk(on); }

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
        scale = Math.min(h * 0.76f / 517f, w * 0.36f / 250f);
        left = w - 250 * scale - 16 * d;   // en bas a droite de l'ecran
        top = h - 517 * scale - 8 * d;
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
        try (InputStream in = name.startsWith("file:")
                ? new java.io.FileInputStream(new java.io.File(photoDir(), name.substring(5)))
                : getContext().getAssets().open("phone/" + name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            if (name.startsWith("wall/") || name.startsWith("file:")) o.inSampleSize = 2;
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
    @SuppressWarnings("deprecation")
    @Override public void hole(float x, float y, float w, float h) {
        box.set(x, y, x + w, y + h);
        canvas.clipRect(box, android.graphics.Region.Op.DIFFERENCE);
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
                boolean onPhone = x >= -3 && x <= 253 && y >= 0 && y <= 517;
                boolean onClose = x >= -42 && x < -3 && y >= 0 && y <= 44;
                if (!screen.ready || (!onPhone && !onClose) || screen.passThrough(x, y)) return false;
                downX = e.getX(); downY = lastY = e.getY();
                dragging = false;
                removeCallbacks(repeat);
                held = screen.repeatAt(x, y);
                if (held != null) post(repeat);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (held != null) return true;
                if (!dragging && Math.hypot(e.getX() - downX, e.getY() - downY) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) dragging = true;
                if (dragging) screen.scrollBy((lastY - e.getY()) / scale);
                lastY = e.getY();
                return true;
            case MotionEvent.ACTION_UP:
                if (held != null) { held = null; removeCallbacks(repeat); return true; }
                if (!dragging) { screen.tap(x, y); performClick(); }
                return true;
            case MotionEvent.ACTION_CANCEL:
                held = null;
                removeCallbacks(repeat);
                return true;
            default:
                return true;
        }
    }
    @Override public boolean performClick() { return super.performClick(); }
}
