package com.gta.game.ui;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Telephone Crestwood : etat + dessin, en Java pur (aucune classe Android).
 * Coordonnees = celles de l'ancienne page (telephone 250 x 517, ecran 230 x 500 en 10,9).
 * NativePhonePanel fournit le Canvas, les donnees du serveur et le clavier.
 */
public final class PhoneScreen {
    /** Surface de dessin. weight : 0 fin, 1 normal, 2 gras. align : 0 gauche, 1 centre, 2 droite. */
    public interface G {
        void rect(float x, float y, float w, float h, float r, int argb);
        void stroke(float x, float y, float w, float h, float r, float width, int argb);
        void image(String path, float x, float y, float w, float h, float r);   // recadrage "cover"
        void text(String s, float x, float baseline, float size, int argb, int weight, int align);
        float measure(String s, float size, int weight);
        void save();
        void clip(float x, float y, float w, float h, float r);
        void restore();
        /** Tout ce qui est dessine ensuite (jusqu'a restore) evite ce rectangle : le jeu reste visible. */
        void hole(float x, float y, float w, float h);
    }

    public interface Host {
        /** Photo de la zone du jeu visible dans le viseur (coordonnees telephone). */
        void shoot(float x, float y, float w, float h);
        /** Photos enregistrees, la plus recente en premier (chemins utilisables par G.image). */
        List<String> photos();
        void deletePhoto(String path);
        void action(String type, Map<String, String> args);
        void prompt(String id, String hint, String current, boolean numeric, int max);
        void saveWall(String wall);
        void changed();
        void talk(boolean on);
    }

    public static final class Call { public String name = "", st = ""; public long since; }

    // ---- donnees du serveur ----
    public String num = "";
    public boolean has = true, ready = false;
    public int unread;
    public long cash, bank;
    public final List<String[]> contacts = new ArrayList<>();  // id, nom, numero
    public final List<String[]> convs = new ArrayList<>();     // numero, dernier texte, ?, lu, non lus
    public final List<String[]> recents = new ArrayList<>();   // numero, type, date (s)
    public final List<String[]> msgs = new ArrayList<>();      // moi (1/0), texte
    public String convNum = "";
    public Call call;

    public static final String[] WALLS = {"aurore.jpg", "ocean.jpg", "sable.jpg", "nuit.jpg", "foret.jpg", "corail.jpg",
            "p1.png", "p2.png", "p3.png", "p4.png", "p5.png", "p6.png", "p7.png", "p10.png"};
    private static final String[][] APPS = {{"contacts", "Contacts"}, {"bank", "Banque"}, {"photos", "Photos"},
            {"calc", "Calculette"}, {"taxi", "Taxi"}};
    private static final String[][] DOCK = {{"tel", "Téléphone"}, {"msgs", "Messages"}, {"camera", "Appareil"}, {"config", "Réglages"}};
    /** Viseur de l'appareil photo. */
    private static final float VX = 10, VY = 84, VW = 230, VH = 300;
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFF8C8C8C, BLUE = 0xFF0A84FF, FIELD = 0xFF2C2C2E,
            CARD = 0xFF1C1C1E, KEY = 0xFF2B2B2B, DARK = 0xFF0D0D0D, RED = 0xFFFF453A, YELLOW = 0xFFFFD60A, BLACK = 0xFF000000;
    private static final float SX = 10, SY = 9, SW = 230, SH = 500, L = SX + 14, W = 202;

    private final Host host;
    private String page = "home", arg = "", tab = "clavier", dial = "", calc = "", toast = "", wall = WALLS[0];
    private long toastUntil;
    private float scroll, maxScroll, y;
    private boolean toBottom, shooting;
    private String camMode = "photo";
    private long flashUntil;
    private final Map<String, String> fields = new HashMap<>();

    private static final class Zone {
        final float x, y, w, h; final Runnable run; boolean repeat;
        boolean has(float px, float py) { return px >= x && px <= x + w && py >= y && py <= y + h; }
        Zone(float x, float y, float w, float h, Runnable run) { this.x = x; this.y = y; this.w = w; this.h = h; this.run = run; }
    }
    private final List<Zone> zones = new ArrayList<>();
    private float clipTop, clipBottom;

    public PhoneScreen(Host host) { this.host = host; }

    public void setWall(String w) { for (String s : WALLS) if (s.equals(w)) wall = w; }
    public void setField(String id, String value) { fields.put(id, value == null ? "" : value.trim()); host.changed(); }
    public void toast(String t) { toast = t; toastUntil = System.currentTimeMillis() + 3500; host.changed(); }

    public void reset() {
        page = "home"; arg = ""; tab = "clavier"; dial = ""; calc = ""; toast = ""; scroll = 0;
        ready = false; call = null; fields.clear(); camMode = "photo"; shooting = false;
    }

    /** Remet la camera du jeu derriere le joueur quand on quitte l'appareil photo. */
    public void leaveCamera() {
        if (!camMode.equals("photo")) send("cam", "m", "off");
        camMode = "photo"; shooting = false;
    }
    private void setCamMode(String m) {
        if (m.equals(camMode)) return;
        camMode = m;
        send("cam", "m", m.equals("photo") ? "back" : m);
    }
    /** Fin de capture : ok = photo enregistree. */
    public void photoDone(boolean ok, String message) {
        shooting = false;
        if (ok) flashUntil = System.currentTimeMillis() + 150;
        else toast(message);
        host.changed();
    }
    /** Le doigt pose dans le viseur doit aller au jeu (tourner la vue). */
    public boolean passThrough(float px, float py) {
        if (!page.equals("camera") || call != null) return false;
        if (px < VX || px > VX + VW || py < VY || py > VY + VH) return false;
        for (Zone z : zones) if (z.repeat && z.has(px, py)) return false;
        return true;
    }
    /** Bouton a maintenir (deplacement de la camera) sous le doigt. */
    public Runnable repeatAt(float px, float py) {
        for (Zone z : zones) if (z.repeat && z.has(px, py)) return z.run;
        return null;
    }

    public void open(String p, String a) {
        if (page.equals("camera") && !p.equals("camera")) leaveCamera();
        page = p; arg = a == null ? "" : a; scroll = 0; toBottom = p.equals("chat"); fields.clear();
        if (p.equals("tel")) send("recents");
        if (p.equals("msgs")) send("convs");
        host.changed();
    }
    public void scrollToBottom() { toBottom = true; }
    public boolean isChatWith(String n) { return page.equals("chat") && arg.equals(n); }

    public void scrollBy(float dy) {
        scroll = Math.max(0, Math.min(maxScroll, scroll + dy));
        host.changed();
    }

    public boolean tap(float px, float py) {
        for (int i = zones.size() - 1; i >= 0; i--) {
            Zone z = zones.get(i);
            if (z.has(px, py)) {
                if (z.run != null) z.run.run();
                host.changed();
                return true;
            }
        }
        return false;
    }

    // ---- outils ----
    private void send(String type, String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        host.action(type, m);
    }
    private static String digits(String s) {
        String d = (s == null ? "" : s).replaceAll("\\D", "");
        return d.length() > 9 ? d.substring(0, 9) : d;
    }
    public static String fmt(String n) {
        String d = digits(n);
        return d.length() == 9 ? d.substring(0, 2) + " " + d.substring(2, 5) + " " + d.substring(5, 7) + " " + d.substring(7) : d;
    }
    public static String money(long v) {
        return String.valueOf(Math.max(0, v)).replaceAll("\\B(?=(\\d{3})+$)", " ") + " $";
    }
    public String nameOf(String n) {
        for (String[] c : contacts) if (c[2].equals(n)) return c[1];
        return fmt(n);
    }
    private static String date(long ms, String pattern) {
        return new java.text.SimpleDateFormat(pattern, java.util.Locale.FRANCE).format(new java.util.Date(ms));
    }
    private String field(String id) { String v = fields.get(id); return v == null ? "" : v; }

    private static String ellipsize(G g, String s, float size, int weight, float max) {
        if (g.measure(s, size, weight) <= max) return s;
        while (s.length() > 0 && g.measure(s + "…", size, weight) > max) s = s.substring(0, s.length() - 1);
        return s + "…";
    }
    private static List<String> wrap(G g, String s, float size, float max) {
        List<String> out = new ArrayList<>();
        String line = "";
        for (String word : s.split(" ")) {
            String t = line.isEmpty() ? word : line + " " + word;
            if (g.measure(t, size, 1) <= max) { line = t; continue; }
            if (!line.isEmpty()) out.add(line);
            line = word;
            while (g.measure(line, size, 1) > max && line.length() > 1) {
                int n = line.length();
                while (n > 1 && g.measure(line.substring(0, n), size, 1) > max) n--;
                out.add(line.substring(0, n));
                line = line.substring(n);
            }
        }
        out.add(line);
        return out;
    }

    private void zone(float x, float zy, float w, float h, Runnable r) {
        float top = Math.max(zy, clipTop), bottom = Math.min(zy + h, clipBottom);
        if (bottom > top) zones.add(new Zone(x, top, w, bottom - top, r));
    }

    // ---- briques ----
    private void head(G g, String title, String back) {
        y += 4;
        g.text(back.equals("home") ? "‹ Accueil" : "‹ Retour", L - 4, y + 14, 12, BLUE, 1, 0);
        zone(L - 8, y - 4, 78, 28, () -> open(back, ""));
        y += 24;
        g.text(ellipsize(g, title, 24, 2, W), L, y + 23, 24, WHITE, 2, 0);
        y += 32;
    }
    private void button(G g, float x, float by, float w, String label, int fill, Runnable r) {
        g.rect(x, by, w, 31, 15.5f, fill);
        g.text(label, x + w / 2, by + 20, 12, WHITE, 2, 1);
        zone(x, by, w, 31, r);
    }
    private void btn(G g, String label, Runnable r) { y += 5; button(g, L, y, W, label, BLUE, r); y += 36; }
    private void inputAt(G g, float x, float iy, float w, String id, String hint, boolean numeric, int max) {
        g.rect(x, iy, w, 33, 12, FIELD);
        String v = field(id);
        g.text(ellipsize(g, v.isEmpty() ? hint : v, 13, 1, w - 18), x + 9, iy + 21, 13, v.isEmpty() ? GREY : WHITE, 1, 0);
        zone(x, iy, w, 33, () -> host.prompt(id, hint, v, numeric, max));
    }
    private void input(G g, String id, String hint, boolean numeric, int max) {
        y += 5; inputAt(g, L, y, W, id, hint, numeric, max); y += 38;
    }
    private void card(G g, String label, String value) {
        float h = value == null ? 42 : 68;
        g.rect(L, y, W, h, 14, CARD);
        g.text(label, L + 14, y + 25, 11, WHITE, 1, 0);
        if (value != null) g.text(value, L + 14, y + 52, 21, WHITE, 2, 0);
        y += h + 8;
    }
    private void row(G g, String img, String title, String sub, int color, Runnable r) {
        g.image("img/" + img, L + 4, y + 10, 28, 28, 0);
        g.text(ellipsize(g, title, 12, 1, W - 45), L + 41, y + 22, 12, color, 1, 0);
        g.text(ellipsize(g, sub, 10, 1, W - 45), L + 41, y + 36, 10, GREY, 1, 0);
        g.rect(L, y + 46, W, 1, 0, 0x14FFFFFF);
        zone(L, y, W, 47, r);
        y += 47;
    }
    private void keys(G g, String[] ks, int cols, float pad, java.util.function.Consumer<String> r) {
        float d = cols == 3 ? 46 : 44, gap = (W - pad * 2 - d * cols) / (cols - 1);
        for (int i = 0; i < ks.length; i++) {
            float kx = L + pad + (i % cols) * (d + gap), ky = y + (i / cols) * 53;
            final String k = ks[i];
            boolean op = cols == 4 && (i % 4 == 3);
            g.rect(kx, ky, d, d, d / 2, op ? 0xFFFF9F0A : 0xFF333336);
            g.text(k, kx + d / 2, ky + d / 2 + 7, 19, WHITE, 1, 1);
            zone(kx, ky, d, d, () -> r.accept(k));
        }
        y += ((ks.length + cols - 1) / cols) * 53 - 7;
    }

    // ---- pages ----
    private void page(G g) {
        switch (page) {
            case "home": home(g); break;
            case "tel": tel(g); break;
            case "urgence": urgence(g); break;
            case "contacts": contactsPage(g); break;
            case "contact": contact(g); break;
            case "msgs": msgsPage(g); break;
            case "chat": chat(g); break;
            case "bank": bankPage(g); break;
            case "calc": calcPage(g); break;
            case "taxi":
                head(g, "Taxi", "home");
                input(g, "dest", "Où vas-tu ?", false, 60);
                btn(g, "Appeler un taxi", () -> send("taxi", "text", field("dest").isEmpty() ? "Course" : field("dest")));
                btn(g, "Annuler", () -> send("soscancel"));
                break;
            case "config": config(g); break;
            case "photos": photosPage(g); break;
            case "photo": photoPage(g); break;
            default: break;
        }
    }

    private void icon(G g, String id, float x, float iy, float size) {
        g.image("img/ios/" + id + ".png", x, iy, size, size, size * 0.23f);
    }
    private void app(G g, String id, String label, float x, float ay) {
        icon(g, id, x, ay, 42);
        if (label != null) g.text(label, x + 21, ay + 54, 9, WHITE, 1, 1);
        if (id.equals("msgs") && unread > 0) {
            g.rect(x + 31, ay - 5, 16, 16, 8, 0xFFFF3B30);
            g.text(String.valueOf(unread), x + 39, ay + 7, 9, WHITE, 2, 1);
        }
        zone(x - 4, ay - 4, 50, label == null ? 50 : 62, () -> {
            if (id.equals("camera")) openCamera(); else open(id, "");
        });
    }
    public void openCamera() { open("camera", ""); }

    private void home(G g) {
        long now = System.currentTimeMillis();
        y += 6;
        g.rect(SX + 16, y, SW - 32, 92, 22, 0x59000000);
        g.text(date(now, "EEEE d MMMM"), SX + SW / 2, y + 22, 11, 0xFFE5E5EA, 2, 1);
        g.text(date(now, "HH:mm"), SX + SW / 2, y + 74, 50, WHITE, 0, 1);
        y += 112;
        float gap = (SW - 32 - 4 * 42) / 3;
        for (int i = 0; i < APPS.length; i++)
            app(g, APPS[i][0], APPS[i][1], SX + 16 + (i % 4) * (42 + gap), y + (i / 4) * 68);
        // dock
        float dy = SY + SH - 90;
        g.rect(SX + 8, dy, SW - 16, 62, 24, 0x52FFFFFF);
        for (int i = 0; i < DOCK.length; i++) app(g, DOCK[i][0], null, SX + 16 + i * (42 + gap), dy + 10);
    }

    // ---- appareil photo : le jeu est visible dans le viseur ----
    private void camBtn(G g, String label, float x, float by, String mode) {
        g.rect(x, by, 30, 30, 15, 0x99000000);
        g.text(label, x + 15, by + 20, 14, WHITE, 2, 1);
        zone(x, by, 30, 30, () -> send("cam", "m", mode));
        if (!zones.isEmpty()) zones.get(zones.size() - 1).repeat = !mode.equals("land");
    }
    private void camera(G g) {
        g.text("‹ Accueil", SX + 14, SY + 58, 12, WHITE, 1, 0);
        zone(SX, SY + 40, 90, 30, () -> open("home", ""));
        g.stroke(VX + VW / 3, VY, 0.01f, VH, 0, 0.5f, 0x40FFFFFF);
        g.stroke(VX + 2 * VW / 3, VY, 0.01f, VH, 0, 0.5f, 0x40FFFFFF);
        g.stroke(VX, VY + VH / 3, VW, 0.01f, 0, 0.5f, 0x40FFFFFF);
        g.stroke(VX, VY + 2 * VH / 3, VW, 0.01f, 0, 0.5f, 0x40FFFFFF);
        if (!camMode.equals("photo")) {
            float by = VY + VH - 38, x = VX + 12;
            camBtn(g, "‹", x, by, "left");
            camBtn(g, "›", x + 36, by, "right");
            camBtn(g, "+", VX + VW - 78, by, "in");
            camBtn(g, "−", VX + VW - 42, by, "out");
            if (camMode.equals("drone")) {
                camBtn(g, "▲", VX + VW - 42, by - 72, "up");
                camBtn(g, "▼", VX + VW - 42, by - 36, "down");
            }
        }
        String[][] modes = {{"photo", "PHOTO"}, {"selfie", "SELFIE"}, {"drone", "DRONE"}};
        for (int i = 0; i < 3; i++) {
            final String m = modes[i][0];
            float cx = SX + SW / 2 + (i - 1) * 60;
            g.text(modes[i][1], cx, VY + VH + 22, 10, camMode.equals(m) ? YELLOW : WHITE, 2, 1);
            zone(cx - 30, VY + VH + 6, 60, 26, () -> setCamMode(m));
        }
        float cx = SX + SW / 2, by = VY + VH + 40;
        g.stroke(cx - 29, by, 58, 58, 29, 3, WHITE);
        g.rect(cx - 23, by + 6, 46, 46, 23, shooting ? GREY : WHITE);
        zone(cx - 32, by - 3, 64, 64, () -> {
            if (shooting) return;
            shooting = true;
            host.shoot(VX, VY, VW, VH);
        });
        List<String> ph = host.photos();
        if (ph.isEmpty()) g.rect(SX + 22, by + 10, 38, 38, 9, FIELD);
        else g.image(ph.get(0), SX + 22, by + 10, 38, 38, 9);
        zone(SX + 18, by + 6, 46, 46, () -> open("photos", ""));
        g.rect(SX + SW - 60, by + 10, 38, 38, 19, FIELD);
        g.text("⟲", SX + SW - 41, by + 36, 20, WHITE, 1, 1);
        zone(SX + SW - 64, by + 6, 46, 46, () -> setCamMode(camMode.equals("selfie") ? "photo" : "selfie"));
        if (System.currentTimeMillis() < flashUntil) { g.rect(VX, VY, VW, VH, 0, 0xCCFFFFFF); host.changed(); }
    }

    // ---- galerie ----
    private void photosPage(G g) {
        head(g, "Photos", "home");
        List<String> ph = host.photos();
        if (ph.isEmpty()) card(g, "Aucune photo pour le moment", null);
        float w = (W - 8) / 3;
        for (int i = 0; i < ph.size(); i++) {
            final String p = ph.get(i);
            float x = L + (i % 3) * (w + 4), iy = y + (i / 3) * (w + 4);
            g.image(p, x, iy, w, w, 6);
            zone(x, iy, w, w, () -> open("photo", p));
        }
        y += ((ph.size() + 2) / 3) * (w + 4);
    }
    private void photoPage(G g) {
        head(g, "Photo", "photos");
        g.image(arg, L, y, W, W * VH / VW, 14);
        y += W * VH / VW + 4;
        btn(g, "Supprimer", () -> { host.deletePhoto(arg); open("photos", ""); });
    }

    private void tel(G g) {
        head(g, "Téléphone", "home");
        String[][] tabs = {{"clavier", "Clavier"}, {"recents", "Récents"}, {"sos", "Urgences"}};
        float tw = (W - 10) / 3;
        y += 5;
        for (int i = 0; i < 3; i++) {
            final String k = tabs[i][0];
            button(g, L + i * (tw + 5), y, tw, tabs[i][1], tab.equals(k) ? BLUE : FIELD, () -> { tab = k; scroll = 0; });
        }
        y += 36;
        if (tab.equals("recents")) {
            for (String[] r : recents) {
                final String n = r[0];
                int type = parse(r[1]);
                String kind = type == 0 ? "Sortant · " : type == 1 ? "Entrant · " : "Manqué · ";
                row(g, "user.png", nameOf(n), kind + date(parseLong(r[2]) * 1000, "HH:mm"), type > 1 ? RED : WHITE, () -> call(n));
            }
            if (recents.isEmpty()) card(g, "Aucun appel", null);
        } else if (tab.equals("sos")) {
            input(g, "sosText", "Explique la situation", false, 64);
            btn(g, "Police (17)", () -> sos("police"));
            btn(g, "SAMU (15)", () -> sos("medic"));
            btn(g, "Dépannage (18)", () -> sos("mech"));
            btn(g, "Annuler ma demande", () -> { send("soscancel"); toast("Demande annulée"); });
        } else {
            g.text(fmt(dial), SX + SW / 2, y + 26, 24, WHITE, 1, 1);
            y += 34;
            keys(g, new String[]{"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"}, 3, 14,
                    k -> { if (dial.length() < 9) dial += k; });
            y += 12;
            g.image("img/call.png", SX + SW / 2 - 25, y - 4, 50, 50, 0);
            zone(SX + SW / 2 - 25, y - 4, 50, 50, () -> call(dial));
            g.text("⌫", SX + SW / 2 + 62, y + 28, 22, WHITE, 1, 1);
            zone(SX + SW / 2 + 40, y - 4, 44, 50, () -> { if (!dial.isEmpty()) dial = dial.substring(0, dial.length() - 1); });
            y += 46;
        }
    }
    private void call(String n) { String d = digits(n); if (d.equals("911")) open("urgence", ""); else if (!d.isEmpty()) send("call", "num", d); }
    private void urgence(G g) {
        head(g, "Urgences 911", "tel");
        input(g, "sosText", "Explique la situation", false, 64);
        btn(g, "Police", () -> sos("police"));
        btn(g, "EMS (ambulance)", () -> sos("medic"));
        btn(g, "Pompiers", () -> sos("fire"));
        btn(g, "Annuler ma demande", () -> { send("soscancel"); toast("Demande annulée"); });
    }
    private void sos(String svc) {
        String t = field("sosText");
        send("sos", "svc", svc, "text", t.isEmpty() ? "Besoin d'aide" : t);
    }

    private void contactsPage(G g) {
        head(g, "Contacts", "home");
        card(g, "Mon numéro", num.isEmpty() ? "—" : fmt(num));
        input(g, "cName", "Nom", false, 24);
        input(g, "cNum", "Numéro", true, 12);
        btn(g, "Ajouter", () -> {
            String name = field("cName"), n = digits(field("cNum"));
            if (name.isEmpty() || n.length() < 2) { toast("Nom et numéro requis"); return; }
            send("addc", "num", n, "name", name);
            fields.clear();
            send("sync");
        });
        for (String[] c : contacts) {
            final String n = c[2];
            row(g, "user.png", c[1], fmt(n), WHITE, () -> open("contact", n));
        }
    }
    private void contact(G g) {
        head(g, nameOf(arg), "contacts");
        card(g, "Numéro", fmt(arg));
        btn(g, "Appeler", () -> call(arg));
        btn(g, "Message", () -> conv(arg));
        for (String[] c : contacts) {
            if (!c[2].equals(arg)) continue;
            final String id = c[0];
            btn(g, "Supprimer", () -> { send("delc", "id", id); open("contacts", ""); send("sync"); });
            break;
        }
    }
    private void conv(String n) { send("conv", "num", n); open("chat", n); }

    private void msgsPage(G g) {
        head(g, "Messages", "home");
        input(g, "newNum", "Nouveau numéro", true, 12);
        btn(g, "Écrire", () -> { String n = digits(field("newNum")); if (!n.isEmpty()) conv(n); });
        for (String[] c : convs) {
            final String n = c[0];
            String extra = parse(c[3]) == 0 && parse(c[4]) > 0 ? " (" + c[4] + ")" : "";
            row(g, "user.png", nameOf(n) + extra, c[1], WHITE, () -> conv(n));
        }
    }
    private void chat(G g) {
        head(g, nameOf(arg), "msgs");
        btn(g, "Appeler", () -> call(arg));
        if (!convNum.equals(arg)) return;
        for (String[] m : msgs) {
            boolean me = parse(m[0]) != 0;
            List<String> lines = wrap(g, m[1], 12, W * 0.82f - 18);
            float w = 0;
            for (String l : lines) w = Math.max(w, g.measure(l, 12, 1));
            w += 18;
            float h = lines.size() * 15 + 14, x = me ? L + W - w : L;
            y += 4;
            g.rect(x, y, w, h, 11, me ? 0xFF056E5A : 0xFF262626);
            for (int i = 0; i < lines.size(); i++) g.text(lines.get(i), x + 9, y + 18 + i * 15, 12, WHITE, 1, 0);
            y += h;
        }
    }
    private void sendBar(G g) {
        float by = SY + SH - 26 - 40;   // au-dessus de la barre d'accueil
        g.rect(SX, by - 2, SW, 68, 0, DARK);
        clipBottom = SY + SH;
        inputAt(g, L, by + 3, W - 32, "sms", "Message", false, 96);
        g.image("img/send.png", L + W - 24, by + 7, 24, 24, 0);
        zone(L + W - 30, by, 36, 40, () -> {
            String t = field("sms");
            if (t.isEmpty()) return;
            send("sms", "num", arg, "text", t);
            fields.remove("sms");
            send("conv", "num", arg);
        });
    }

    private void bankPage(G g) {
        head(g, "Banque", "home");
        card(g, "Compte bancaire", money(bank));
        card(g, "Liquide", money(cash));
        input(g, "wNum", "Numéro du destinataire", true, 12);
        input(g, "wAmt", "Montant", true, 7);
        btn(g, "Envoyer (CrestPay)", () -> {
            String n = digits(field("wNum")), a = digits(field("wAmt"));
            if (n.isEmpty() || parseLong(a) <= 0) { toast("Numéro et montant requis"); return; }
            send("wave", "num", n, "amount", a.length() > 7 ? a.substring(0, 7) : a);
        });
    }

    private void calcPage(G g) {
        head(g, "Calculatrice", "home");
        g.text(calc.isEmpty() ? "0" : calc, SX + SW / 2, y + 26, 24, WHITE, 1, 1);
        y += 34;
        keys(g, new String[]{"C", "(", ")", "/", "7", "8", "9", "*", "4", "5", "6", "-", "1", "2", "3", "+", "0", ".", "⌫", "="}, 4, 0, k -> {
            if (k.equals("C")) calc = "";
            else if (k.equals("⌫")) { if (!calc.isEmpty()) calc = calc.substring(0, calc.length() - 1); }
            else if (k.equals("=")) calc = compute(calc);
            else if (calc.length() < 18) calc += k;
        });
    }

    private void config(G g) {
        head(g, "Réglages", "home");
        card(g, "Mon numéro", num.isEmpty() ? "—" : fmt(num));
        if (!has) btn(g, "Pas de puce : GPS vers le 24/7", () -> send("shopgps"));
        y += 12;
        g.text("Fond d'écran", L + 4, y + 16, 17, WHITE, 2, 0);
        y += 32;
        float x0 = L + (W - 198) / 2;
        for (int i = 0; i < WALLS.length; i++) {
            final String w = WALLS[i];
            float x = x0 + (i % 3) * 69, wy = y + (i / 3) * 119;
            g.image("wall/" + w, x, wy, 60, 110, 9);
            if (w.equals(wall)) g.stroke(x + 1, wy + 1, 58, 108, 9, 2, BLUE);
            zone(x, wy, 60, 110, () -> { wall = w; host.saveWall(w); });
        }
        y += ((WALLS.length + 2) / 3) * 119;
    }

    private boolean micOn;

    /** Ouvre ou coupe le micro pendant un appel. */
    public void setMic(boolean on) {
        if (micOn == on) return;
        micOn = on;
        host.talk(on);
        host.changed();
    }

    private void callOverlay(G g) {
        g.rect(SX, SY, SW, SH, 0, 0xF2101014);
        zone(SX, SY, SW, SH, null);   // bloque les touches en dessous
        float cx = SX + SW / 2;
        g.image("img/user.png", cx - 28, SY + 90, 56, 56, 0);
        g.text(ellipsize(g, call.name, 17, 2, SW - 30), cx, SY + 174, 17, WHITE, 2, 1);
        String sub = call.st.equals("incoming") ? "Appel entrant" : call.st.equals("ringing") ? "Appel en cours…" : duration(System.currentTimeMillis() - call.since);
        g.text(sub, cx, SY + 198, 12, 0xFF999999, 1, 1);
        boolean in = call.st.equals("incoming");
        float by = SY + SH - 110;
        if (call.st.equals("incall")) button(g, L, by - 46, W, micOn ? "Micro activé (couper)" : "Activer le micro", BLUE, () -> setMic(!micOn));
        if (in) {
            g.image("img/call.png", cx - 62, by, 50, 50, 0);
            zone(cx - 62, by, 50, 50, () -> send("accept"));
        }
        float hx = in ? cx + 12 : cx - 25;
        g.image("img/finishCall.png", hx, by, 50, 50, 0);
        zone(hx, by, 50, 50, () -> { setMic(false); send(in ? "decline" : "hangup"); call = null; });
    }

    // ---- dessin complet ----
    public void draw(G g) {
        zones.clear();
        clipTop = 0; clipBottom = SY + SH + 8;

        boolean cam = page.equals("camera");

        // bouton fermer (a gauche du telephone)
        g.rect(-38, 8, 28, 28, 14, 0x99000000);
        g.text("×", -24, 28, 18, WHITE, 1, 1);
        zone(-42, 4, 36, 36, () -> { leaveCamera(); send("close"); });

        g.save();
        if (cam && call == null) g.hole(VX, VY, VW, VH);
        // boutons lateraux puis cadre titane
        g.rect(-2.5f, 92, 5, 24, 2, 0xFF6E6A66);
        g.rect(-2.5f, 132, 5, 44, 2, 0xFF6E6A66);
        g.rect(-2.5f, 184, 5, 44, 2, 0xFF6E6A66);
        g.rect(247.5f, 148, 5, 66, 2, 0xFF6E6A66);
        g.rect(247.5f, 312, 5, 42, 2, 0xFF57534F);
        g.rect(0, 0, 250, 517, 44, 0xFF8A8682);
        g.rect(1.5f, 1.5f, 247, 514, 42.5f, 0xFF4A4744);
        g.rect(3.5f, 3.5f, 243, 510, 41, BLACK);
        g.clip(SX, SY, SW, SH, 36);
        if (page.equals("home")) g.image("wall/" + wall, SX, SY, SW, SH, 0);
        else g.rect(SX, SY, SW, SH, 0, cam ? BLACK : DARK);
        g.restore();

        g.save();
        g.clip(SX, SY, SW, SH, 36);
        if (cam) {
            clipTop = 0; clipBottom = SY + SH;
            camera(g);
        } else {
        boolean chat = page.equals("chat");
        float top = SY + 46, bottom = SY + SH - 26 - (chat ? 42 : 0);
        g.save();
        g.clip(SX, top, SW, bottom - top, 0);
        clipTop = top; clipBottom = bottom;
        if (toBottom) {   // passe a vide pour mesurer, puis dessin directement en bas de la conversation
            y = top;
            g.save(); g.clip(0, 0, 0, 0, 0); page(g); g.restore();
            scroll = Math.max(0, y - bottom);
            zones.removeIf(z -> z.y >= top);
        }
        y = top - scroll;
        page(g);
        g.restore();
        maxScroll = Math.max(0, y + scroll - bottom);
        if (scroll > maxScroll) {   // on redessine au bon endroit a l'image suivante
            scroll = maxScroll;
            host.changed();
        }
        if (toBottom && (!chat || convNum.equals(arg))) toBottom = false;
        clipTop = 0; clipBottom = SY + SH;
        if (chat) sendBar(g);
        }

        if (call != null) callOverlay(g);
        clipTop = 0; clipBottom = SY + SH;

        if (System.currentTimeMillis() < toastUntil) {
            List<String> lines = wrap(g, toast, 11, SW - 38);
            g.rect(SX + 10, SY + 38, SW - 20, lines.size() * 14 + 17, 16, 0xF72C2C2E);
            for (int i = 0; i < lines.size(); i++) g.text(lines.get(i), SX + 19, SY + 56 + i * 14, 11, WHITE, 1, 0);
        }

        // barre d'etat, ilot et barre d'accueil
        g.text(date(System.currentTimeMillis(), "HH:mm"), SX + 34, SY + 25, 11, WHITE, 2, 1);
        for (int i = 0; i < 4; i++) g.rect(174 + i * 5, SY + 24 - i * 2.5f, 3, 3 + i * 2.5f, 1, WHITE);
        g.text("5G", 204, SY + 27, 9, WHITE, 2, 1);
        g.stroke(214, SY + 17, 19, 10, 3, 1, 0x99FFFFFF);
        g.rect(216, SY + 19, 14, 6, 1.5f, WHITE);
        g.rect(234.5f, SY + 20, 1.5f, 4, 1, 0x99FFFFFF);
        g.rect(88, SY + 10, 74, 22, 11, BLACK);
        g.rect(146, SY + 17, 8, 8, 4, 0xFF15151C);
        g.rect(SX + 70, SY + SH - 11, SW - 140, 4, 2, WHITE);
        zone(SX + 60, SY + SH - 22, SW - 120, 24, () -> { if (call == null) open("home", ""); });
        g.restore();
    }

    private static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(java.util.Locale.FRANCE, "%02d:%02d", s / 60, s % 60);
    }
    private static int parse(String s) { return (int) parseLong(s); }
    private static long parseLong(String s) {
        try { return (long) Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    // ---- calculatrice (remplace Function(...) du JavaScript) ----
    private int at;
    private String expr;
    String compute(String e) {
        expr = e.replace(" ", ""); at = 0;
        try {
            double v = sum();
            if (at != expr.length() || Double.isNaN(v) || Double.isInfinite(v)) return "";
            v = Math.round(v * 1e6) / 1e6;
            return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
        } catch (Exception ex) { return ""; }
    }
    private double sum() {
        double v = product();
        while (at < expr.length() && (expr.charAt(at) == '+' || expr.charAt(at) == '-'))
            v = expr.charAt(at++) == '+' ? v + product() : v - product();
        return v;
    }
    private double product() {
        double v = factor();
        while (at < expr.length() && (expr.charAt(at) == '*' || expr.charAt(at) == '/'))
            v = expr.charAt(at++) == '*' ? v * factor() : v / factor();
        return v;
    }
    private double factor() {
        char c = expr.charAt(at);
        if (c == '-') { at++; return -factor(); }
        if (c == '+') { at++; return factor(); }
        if (c == '(') { at++; double v = sum(); if (expr.charAt(at++) != ')') throw new IllegalStateException(); return v; }
        int start = at;
        while (at < expr.length() && (Character.isDigit(expr.charAt(at)) || expr.charAt(at) == '.')) at++;
        return Double.parseDouble(expr.substring(start, at));
    }
}
