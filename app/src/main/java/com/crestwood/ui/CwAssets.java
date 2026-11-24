package com.crestwood.ui;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.util.LruCache;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * [Crestwood v47] PAGES PROTEGEES.
 * A la compilation (app/build.gradle.kts, "cwEncryptAssets"), les .html .js .css .json des pages sont
 * chiffres dans l'APK : "CWX1" + IV (16 octets) + AES/CTR. Quelqu'un qui ouvre l'APK ne voit que du bruit.
 * Ici on les dechiffre a la volee pour les WebViews (shouldInterceptRequest) et pour le code Java
 * qui lit un fichier de page (open()). Un fichier NON chiffre (compilation avec
 * -Pcrestwood.protectPages=false) est servi tel quel : rien ne casse.
 */
public final class CwAssets {
    private static final String TAG = "CwAssets";
    private static final String PREFIX = "/android_asset/";
    private static SecretKeySpec sKey;
    private static final LruCache<String, byte[]> sCache = new LruCache<String, byte[]>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String k, byte[] v) { return v.length; }
    };
    private static Context sApp;

    private CwAssets() { }

    private static synchronized SecretKeySpec key() throws Exception {
        if (sKey == null) {
            // meme graine que dans app/build.gradle.kts (cwEncryptAssets)
            String seed = "Crest" + "wood" + ":" + "pa" + "ges" + ":" + "v47" + ":" + "a9F3k" + "Q7zLm2X";
            byte[] d = MessageDigest.getInstance("SHA-256").digest(seed.getBytes(StandardCharsets.UTF_8));
            byte[] k = new byte[16];
            System.arraycopy(d, 0, k, 0, 16);
            sKey = new SecretKeySpec(k, "AES");
        }
        return sKey;
    }

    public static boolean isProtected(byte[] raw) {
        return raw != null && raw.length >= 20 && raw[0] == 'C' && raw[1] == 'W' && raw[2] == 'X' && raw[3] == '1';
    }

    /** contenu en clair (dechiffre si besoin) */
    public static byte[] decode(byte[] raw) {
        if (!isProtected(raw)) return raw;
        try {
            Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new IvParameterSpec(raw, 4, 16));
            return c.doFinal(raw, 20, raw.length - 20);
        } catch (Exception e) {
            Log.e(TAG, "dechiffrement impossible", e);
            return new byte[0];
        }
    }

    private static byte[] readAll(Context c, String path) throws IOException {
        try (InputStream in = c.getAssets().open(path)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(4096, in.available()));
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /** Pour le code Java qui lit un fichier de page (ex. clothes/south/catalogue.json). */
    public static InputStream open(Context c, String path) throws IOException {
        return new ByteArrayInputStream(decode(readAll(c, path)));
    }

    private static String mime(String ext) {
        switch (ext) {
            case "html": case "htm": return "text/html";
            case "js": return "application/javascript";
            case "css": return "text/css";
            case "json": return "application/json";
            default: return null;
        }
    }

    /**
     * A appeler depuis WebViewClient.shouldInterceptRequest pour TOUTES les WebViews de l'appli.
     * Retourne null (chargement normal) pour tout ce qui n'est pas une page chiffree.
     */
    public static WebResourceResponse intercept(Context ctx, WebResourceRequest req) {
        try {
            if (req == null || req.getUrl() == null) return null;
            Uri u = req.getUrl();
            if (!"file".equalsIgnoreCase(u.getScheme())) return null;
            String p = u.getPath();
            if (p == null || !p.startsWith(PREFIX)) return null;
            String rel = p.substring(PREFIX.length());
            int dot = rel.lastIndexOf('.');
            if (dot < 0) return null;
            String m = mime(rel.substring(dot + 1).toLowerCase());
            if (m == null) return null;
            if (sApp == null && ctx != null) sApp = ctx.getApplicationContext();
            Context c = sApp != null ? sApp : ctx;
            if (c == null) return null;
            byte[] data = sCache.get(rel);
            if (data == null) {
                byte[] raw;
                try { raw = readAll(c, rel); } catch (IOException missing) { return null; }
                if (!isProtected(raw)) return null;         // page en clair : chargement normal
                data = decode(raw);
                sCache.put(rel, data);
            }
            Map<String, String> h = new HashMap<>();
            h.put("Access-Control-Allow-Origin", "*");
            h.put("Cache-Control", "no-cache");
            return new WebResourceResponse(m, "UTF-8", 200, "OK", h, new ByteArrayInputStream(data));
        } catch (Throwable t) {
            Log.w(TAG, "intercept", t);
            return null;
        }
    }
}
