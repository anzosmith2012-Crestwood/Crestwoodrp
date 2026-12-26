package com.gta.game.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;

/** Carte d'identite native, aspect papier. La photo est un gros plan du visage pris par le jeu. */
public class NativeIdCard extends View {

    public interface Commands { void send(String command); }

    private static final float W = 1000f, H = 630f;
    private static NativeIdCard current;

    private final Activity activity;
    private final Commands commands;
    private final org.json.JSONObject d;
    private final boolean own;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final RectF photoBox = new RectF(50, 145, 330, 485);
    private final RectF photoButton = new RectF(190, 655, 490, 720);
    private final RectF closeButton = new RectF(520, 655, 820, 720);
    private Bitmap photo;
    private boolean busy;
    private float scale = 1f, ox, oy;

    /** data = JSON "view":"id" envoye par le serveur (Ui_ShowId). */
    public static void show(Activity a, Commands c, org.json.JSONObject data) {
        if (current != null) current.close();
        current = new NativeIdCard(a, c, data);
        a.addContentView(current, new ViewGroup.LayoutParams(-1, -1));
    }

    private NativeIdCard(Activity a, Commands c, org.json.JSONObject data) {
        super(a);
        activity = a;
        commands = c;
        d = data;
        own = data.optInt("own", 1) == 1;
        // la photo est gardee sur le telephone de son proprietaire : jamais la mienne sur la carte d'un autre
        photo = own ? decode(prefs().getString("photo", "")) : null;
    }

    private String value(String key) {
        String v = d.optString(key, "");
        return v.isEmpty() ? "—" : v.replace('_', ' ');
    }

    private SharedPreferences prefs() {
        return activity.getSharedPreferences("crestwood_hud_identity", Context.MODE_PRIVATE);
    }

    private static Bitmap decode(String url) {
        try {
            int comma = url.indexOf(',');
            if (!url.startsWith("data:image") || comma < 0) return null;
            byte[] b = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(b, 0, b.length);
        } catch (Throwable t) {
            return null;
        }
    }

    private void close() {
        handler.removeCallbacksAndMessages(null);
        if (busy) commands.send("/photoid 0");
        busy = false;
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        if (current == this) current = null;
        commands.send("/uiact close");
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Typeface face, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
        p.setTextSize(size);
        p.setTypeface(face);
        p.setTextAlign(align);
        c.drawText(s, x, y, p);
    }

    private void field(Canvas c, String label, String value, float x, float y, float size, float width) {
        text(c, label, x, y, 15, 0xFF4F6275, Typeface.SANS_SERIF, Paint.Align.LEFT);
        Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        p.setTypeface(bold);
        p.setTextSize(size);
        float w = p.measureText(value);
        text(c, value, x, y + size + 3, w > width ? size * width / w : size, 0xFF101820, bold, Paint.Align.LEFT);
    }

    private void drawPhoto(Canvas c, RectF box, int alpha) {
        if (photo == null) return;
        float ratio = box.width() / box.height();
        int sh = photo.getHeight(), sw = Math.min(photo.getWidth(), Math.round(sh * ratio));
        sh = Math.min(sh, Math.round(sw / ratio));
        int sx = (photo.getWidth() - sw) / 2, sy = (photo.getHeight() - sh) / 2;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Color.BLACK);
        p.setAlpha(alpha);
        c.drawBitmap(photo, new Rect(sx, sy, sx + sw, sy + sh), box, p);
        p.setAlpha(255);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xC0000000);
        scale = Math.min(getWidth() * 0.9f / W, getHeight() * 0.82f / H);
        ox = (getWidth() - W * scale) / 2f;
        oy = (getHeight() - H * scale) / 2f - 30 * scale;
        c.save();
        c.translate(ox, oy);
        c.scale(scale, scale);
        Typeface bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);

        // corps de la carte : bords arrondis, fond clair, lignes de securite
        RectF card = new RectF(0, 0, W, H);
        Path clip = new Path();
        clip.addRoundRect(card, 36, 36, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        c.drawColor(0xFFEAF1EC);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1f);
        for (int i = 0; i < 26; i++) {
            Path wave = new Path();
            float base = i * 27f;
            wave.moveTo(0, base);
            for (int x = 20; x <= W; x += 20) wave.lineTo(x, base + (float) Math.sin(x / 70.0 + i * 0.6) * 16f);
            p.setColor(i % 2 == 0 ? 0x2A1E6E55 : 0x221F4F9A);
            c.drawPath(wave, p);
        }
        for (int r = 30; r <= 170; r += 14) { p.setColor(0x1A8A6A1E); c.drawCircle(660, 340, r, p); }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF173A6B);
        c.drawRect(0, 0, W, 108, p);
        p.setColor(0xFFC9A44A);
        c.drawRect(0, 108, W, 116, p);
        c.restore();

        // en-tete : embleme, republique, devise
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3f);
        p.setColor(0xFFC9A44A);
        c.drawCircle(70, 54, 36, p);
        text(c, "CW", 70, 65, 30, 0xFFC9A44A, bold, Paint.Align.CENTER);
        text(c, "RÉPUBLIQUE DE CRESTWOOD", 125, 48, 31, Color.WHITE, bold, Paint.Align.LEFT);
        text(c, "Unité · Travail · Prospérité", 125, 82, 19, 0xFFD5DEEC, Typeface.SANS_SERIF, Paint.Align.LEFT);
        text(c, "CNI", 960, 58, 40, Color.WHITE, bold, Paint.Align.RIGHT);
        text(c, "CARTE NATIONALE D'IDENTITÉ", 960, 88, 17, 0xFFD5DEEC, Typeface.SANS_SERIF, Paint.Align.RIGHT);

        // photo
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFD3DDD8);
        c.drawRoundRect(photoBox, 14, 14, p);
        drawPhoto(c, photoBox, 255);
        if (photo == null) text(c, own ? "Touche pour ta photo" : "Photo non disponible", photoBox.centerX(), photoBox.centerY(), 20, 0xFF5F6F69, Typeface.SANS_SERIF, Paint.Align.CENTER);

        // puce et photo secondaire
        p.setColor(0xFFD7B65C);
        c.drawRoundRect(new RectF(870, 140, 955, 205), 12, 12, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f);
        p.setColor(0xFF8F7228);
        c.drawLine(870, 172, 955, 172, p);
        c.drawLine(898, 140, 898, 205, p);
        c.drawLine(927, 140, 927, 205, p);
        drawPhoto(c, new RectF(870, 225, 955, 330), 80);

        field(c, "N° DE LA CARTE", "CW" + d.optInt("num", 0), 360, 145, 26, 470);
        field(c, "NOM", value("nom").toUpperCase(java.util.Locale.FRANCE), 360, 197, 32, 480);
        field(c, "PRÉNOMS", value("prenom"), 360, 256, 28, 480);
        String birth = d.optString("birth", "");
        field(c, birth.isEmpty() ? "ÂGE" : "DATE DE NAISSANCE", birth.isEmpty() ? d.optInt("age", 0) + " ans" : birth, 360, 311, 24, 250);
        field(c, "SEXE", value("sexe"), 640, 311, 24, 100);
        field(c, "LIEU DE NAISSANCE", value("origine"), 360, 362, 24, 260);
        field(c, "NATIONALITÉ", "Crestwoodienne", 640, 362, 24, 240);
        field(c, "DÉLIVRÉE LE", value("issued"), 360, 413, 24, 250);
        field(c, "EXPIRE LE", value("exp"), 640, 413, 24, 240);
        text(c, "Autorité : Service de l'état civil de Crestwood", 360, 478, 17, 0xFF4F6275, Typeface.SANS_SERIF, Paint.Align.LEFT);

        text(c, "SIGNATURE DU TITULAIRE", 790, 420, 14, 0xFF4F6275, Typeface.SANS_SERIF, Paint.Align.LEFT);
        drawSignature(c, 790, 428, 180, 58);

        // bande de lecture
        String id = "CW" + d.optInt("num", 0);
        String who = (value("nom") + "<<" + value("prenom")).toUpperCase(java.util.Locale.ROOT).replace(' ', '<');
        String pad = "<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<<";
        text(c, ("I<CRW" + id + pad).substring(0, 36), 50, 550, 30, 0xFF101820, Typeface.MONOSPACE, Paint.Align.LEFT);
        text(c, (who + pad).substring(0, 36), 50, 592, 30, 0xFF101820, Typeface.MONOSPACE, Paint.Align.LEFT);

        // boutons sous la carte
        if (own) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF2C2C30);
            c.drawRoundRect(photoButton, 18, 18, p);
            text(c, photo == null ? "Prendre ma photo" : "Refaire la photo", photoButton.centerX(), photoButton.centerY() + 9, 26, Color.WHITE, bold, Paint.Align.CENTER);
        }
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF2C2C30);
        c.drawRoundRect(closeButton, 18, 18, p);
        text(c, "Fermer", closeButton.centerX(), closeButton.centerY() + 9, 26, Color.WHITE, bold, Paint.Align.CENTER);
        c.restore();
    }

    private void drawSignature(Canvas c, float x, float y, float w, float h) {
        String raw = NativeIdPanel.signatureFor(activity, d.optString("key", ""));
        if (raw.startsWith("sigv1:")) {
            String[] parts = raw.split(":", 4);
            if (parts.length == 4) {
                try {
                    float k = Math.min(w / Float.parseFloat(parts[1]), h / Float.parseFloat(parts[2]));
                    Path path = new Path();
                    for (String stroke : parts[3].split(";")) {
                        boolean first = true;
                        for (String point : stroke.trim().split("\\.")) {
                            String[] xy = point.split(",");
                            if (xy.length != 2) continue;
                            float px = x + Integer.parseInt(xy[0]) * k, py = y + Integer.parseInt(xy[1]) * k;
                            if (first) path.moveTo(px, py); else path.lineTo(px, py);
                            first = false;
                        }
                    }
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2.5f);
                    p.setColor(0xFF132238);
                    c.drawPath(path, p);
                    return;
                } catch (NumberFormatException ignored) { }
            }
        }
        Bitmap image = decode(raw);
        if (image != null) {
            c.drawBitmap(image, null, new RectF(x, y, x + w, y + h), p);
            return;
        }
        text(c, value("prenom"), x, y + 42, 32, 0xFF132238, Typeface.create(Typeface.SERIF, Typeface.ITALIC), Paint.Align.LEFT);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP && !busy) {
            float x = (e.getX() - ox) / scale, y = (e.getY() - oy) / scale;
            if (closeButton.contains(x, y)) close();
            else if (own && (photoButton.contains(x, y) || photoBox.contains(x, y))) takePhoto();
        }
        return true;
    }

    private static SurfaceView findGame(View v) {
        if (v instanceof SurfaceView) return (SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                SurfaceView s = findGame(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    /** Le serveur place la camera devant le visage, on capture le centre de l'image, puis on la rend. */
    private void takePhoto() {
        final SurfaceView game = findGame(activity.findViewById(android.R.id.content));
        if (game == null || android.os.Build.VERSION.SDK_INT < 24) {
            Toast.makeText(activity, "Photo impossible sur ce téléphone.", Toast.LENGTH_SHORT).show();
            return;
        }
        busy = true;
        setAlpha(0f);
        commands.send("/photoid");
        handler.postDelayed(() -> {
            Rect frame = game.getHolder().getSurfaceFrame();
            int h = Math.round(frame.height() * 0.55f), w = Math.round(h * (photoBox.width() / photoBox.height()));
            if (w < 2 || h < 2 || w > frame.width()) { finishPhoto(null); return; }
            Rect src = new Rect((frame.width() - w) / 2, (frame.height() - h) / 2, (frame.width() + w) / 2, (frame.height() + h) / 2);
            Bitmap shot = Bitmap.createBitmap(280, 340, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(game, src, shot, result -> finishPhoto(result == PixelCopy.SUCCESS ? shot : null), handler);
            } catch (Throwable t) {
                finishPhoto(null);
            }
        }, 1400);
    }

    private void finishPhoto(Bitmap shot) {
        if (!busy) return;
        busy = false;
        commands.send("/photoid 0");
        if (shot != null) {
            photo = shot;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            shot.compress(Bitmap.CompressFormat.JPEG, 85, out);
            prefs().edit().putString("photo", "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)).apply();
        } else {
            Toast.makeText(activity, "Capture impossible, réessaie.", Toast.LENGTH_SHORT).show();
        }
        setAlpha(1f);
        invalidate();
    }
}
