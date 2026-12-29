// Compteur de vitesse natif (voir Speedometer.h).
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "Speedometer.h"
#include "gui/CharacterCreator.h"

#include <atomic>
#include <cfloat>
#include <cmath>
#include <cstdio>
#include <mutex>

extern CGame* pGame;
extern CNetGame* pNetGame;
void HudPad_SetControl(int control, bool pressed);   // game/pad.cpp (6 = klaxon, 10 = monter/descendre)
RwTexture* Crestwood_LoadApkTexture(const char* path);   // game/BrlTextureShader.cpp

namespace
{
    // ---- commandes serveur des boutons (a adapter si ton serveur utilise d'autres noms) ----
    constexpr const char* kCmdLock   = "/lock";
    constexpr const char* kCmdBelt   = "/ceinture";
    constexpr const char* kCmdLights = "/phares";

    constexpr float kMaxKmh   = 220.0f;   // fin de l'echelle de l'arc
    constexpr float kRedZone  = 0.78f;    // part de l'arc affichee en rouge
    constexpr int   kTicks    = 30;
    constexpr float kCenterY  = 0.855f;   // centre des chiffres (fraction de la hauteur)
    constexpr float kBtnY     = 0.915f;
    constexpr float kBtnR     = 0.030f;

    enum Btn { B_EXIT, B_LOCK, B_LIGHTS, B_HORN, B_BELT, B_COUNT };
    // x hauteur, depuis le centre. Le bouton portiere (B_EXIT) est retire (le jeu a deja son bouton natif) :
    // la ceinture prend sa place a gauche du compteur.
    constexpr float kBtnOffX[B_COUNT] = { -0.250f, -0.180f, 0.180f, 0.250f, -0.250f };

    std::mutex s_mutex;
    std::atomic<int> s_fuel{100};
    std::atomic<int> s_belt{0};

    bool  s_visible = false, s_driver = false;
    float s_cx = 0, s_cy = 0, s_r = 0;
    float s_bx[B_COUNT], s_by[B_COUNT];
    bool  s_bOn[B_COUNT] = {};
    bool  s_bShown[B_COUNT] = {};
    int   s_down = -1, s_finger = -1;
    float s_press[B_COUNT] = {};
    float s_kmh = 0.0f;
    std::atomic<int> s_sendCmd{0};   // 1 lock, 2 belt, 3 lights (envoye depuis le fil de rendu)

    ImU32 Col(int r, int g, int b, float a)
    {
        if (a < 0.0f) a = 0.0f;
        if (a > 1.0f) a = 1.0f;
        return IM_COL32(r, g, b, (int)(a * 255.0f));
    }

    struct VehInfo { bool engine = false, lights = false, locked = false, driver = false; float kmh = 0.0f; };

    bool ReadVehicle(VehInfo& vi)
    {
        if (!pGame || !pNetGame) return false;
        if (CharacterCreator::IsVisible()) return false;
        if (pGame->IsGamePaused()) return false;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed || !ped->IsInVehicle()) return false;
        CVehicleGTA* v = ped->GetGtaVehicle();
        if (!v) return false;
        vi.driver = !ped->IsAPassenger();
        vi.engine = v->m_nVehicleFlags.bEngineOn;
        vi.lights = v->m_nVehicleFlags.bLightsOn;
        vi.locked = (v->m_nDoorLock == CARLOCK_LOCKED || v->m_nDoorLock == CARLOCK_LOCKED_PLAYER_INSIDE);
        const CVector& ms = v->m_vecMoveSpeed;
        vi.kmh = std::sqrt(ms.x * ms.x + ms.y * ms.y + ms.z * ms.z) * 180.0f;
        return true;
    }

    // ---------------------------------------------------------------- icones vectorielles
    void IcoExit(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddRect(ImVec2(x - s * 0.62f, y - s * 0.55f), ImVec2(x - s * 0.02f, y + s * 0.55f), c, s * 0.08f, 15, t);
        d->AddLine(ImVec2(x - s * 0.15f, y), ImVec2(x + s * 0.65f, y), c, t);
        d->AddLine(ImVec2(x + s * 0.65f, y), ImVec2(x + s * 0.38f, y - s * 0.26f), c, t);
        d->AddLine(ImVec2(x + s * 0.65f, y), ImVec2(x + s * 0.38f, y + s * 0.26f), c, t);
    }
    void IcoLock(ImDrawList* d, float x, float y, float s, ImU32 c, float t, bool closed)
    {
        d->AddRectFilled(ImVec2(x - s * 0.42f, y - s * 0.05f), ImVec2(x + s * 0.42f, y + s * 0.52f), c, s * 0.10f);
        const float sx = closed ? 0.0f : s * 0.30f;
        d->PathArcTo(ImVec2(x + sx, y - s * 0.05f), s * 0.28f, 3.14159f, 6.28318f, 16);
        d->PathStroke(c, false, t);
        d->AddLine(ImVec2(x - s * 0.28f + sx, y - s * 0.05f), ImVec2(x - s * 0.28f + sx, y + (closed ? 0.0f : -s * 0.05f)), c, t);
        d->AddLine(ImVec2(x + s * 0.28f + sx, y - s * 0.05f), ImVec2(x + s * 0.28f + sx, y + (closed ? 0.0f : -s * 0.05f)), c, t);
    }
    void IcoLights(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->PathArcTo(ImVec2(x + s * 0.05f, y), s * 0.42f, -1.5708f, 1.5708f, 14);
        d->PathLineTo(ImVec2(x + s * 0.05f, y - s * 0.42f));
        d->PathStroke(c, true, t);
        for (int i = -1; i <= 1; ++i)
            d->AddLine(ImVec2(x - s * 0.12f, y + i * s * 0.24f), ImVec2(x - s * 0.62f, y + i * s * 0.30f), c, t);
    }
    void IcoHorn(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        const ImVec2 p[4] = { ImVec2(x - s * 0.55f, y - s * 0.16f), ImVec2(x - s * 0.20f, y - s * 0.16f), ImVec2(x + s * 0.10f, y - s * 0.40f), ImVec2(x + s * 0.10f, y + s * 0.40f) };
        d->AddConvexPolyFilled(p, 4, c);
        d->AddLine(ImVec2(x - s * 0.20f, y + s * 0.16f), ImVec2(x - s * 0.55f, y + s * 0.16f), c, t);
        d->AddLine(ImVec2(x - s * 0.55f, y - s * 0.16f), ImVec2(x - s * 0.55f, y + s * 0.16f), c, t);
        d->AddLine(ImVec2(x - s * 0.20f, y + s * 0.16f), ImVec2(x + s * 0.10f, y + s * 0.40f), c, t);
        d->PathArcTo(ImVec2(x + s * 0.10f, y), s * 0.32f, -0.9f, 0.9f, 10);
        d->PathStroke(c, false, t);
        d->PathArcTo(ImVec2(x + s * 0.10f, y), s * 0.52f, -0.8f, 0.8f, 10);
        d->PathStroke(c, false, t);
    }
    void IcoBelt(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddCircle(ImVec2(x, y - s * 0.28f), s * 0.17f, c, 14, t);
        d->AddLine(ImVec2(x - s * 0.34f, y - s * 0.12f), ImVec2(x + s * 0.40f, y + s * 0.50f), c, t * 1.6f);
        d->AddLine(ImVec2(x - s * 0.34f, y - s * 0.12f), ImVec2(x - s * 0.34f, y + s * 0.50f), c, t);
        d->AddRectFilled(ImVec2(x + s * 0.10f, y + s * 0.34f), ImVec2(x + s * 0.44f, y + s * 0.56f), c, s * 0.05f);
    }
    void IcoEngine(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddRect(ImVec2(x - s * 0.40f, y - s * 0.22f), ImVec2(x + s * 0.34f, y + s * 0.34f), c, s * 0.08f, 15, t);
        d->AddLine(ImVec2(x - s * 0.40f, y + s * 0.06f), ImVec2(x - s * 0.62f, y + s * 0.06f), c, t);
        d->AddLine(ImVec2(x + s * 0.34f, y + s * 0.06f), ImVec2(x + s * 0.56f, y + s * 0.06f), c, t);
        d->AddLine(ImVec2(x - s * 0.18f, y - s * 0.22f), ImVec2(x - s * 0.18f, y - s * 0.42f), c, t);
        d->AddLine(ImVec2(x - s * 0.28f, y - s * 0.42f), ImVec2(x + s * 0.12f, y - s * 0.42f), c, t);
    }
    void IcoInfo(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddCircle(ImVec2(x, y), s * 0.46f, c, 20, t);
        d->AddCircleFilled(ImVec2(x, y - s * 0.20f), t * 0.75f, c, 8);
        d->AddLine(ImVec2(x, y - s * 0.04f), ImVec2(x, y + s * 0.24f), c, t);
    }
    void IcoFuel(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddRect(ImVec2(x - s * 0.34f, y - s * 0.42f), ImVec2(x + s * 0.12f, y + s * 0.42f), c, s * 0.06f, 15, t);
        d->AddLine(ImVec2(x - s * 0.34f, y - s * 0.12f), ImVec2(x + s * 0.12f, y - s * 0.12f), c, t);
        d->AddLine(ImVec2(x + s * 0.12f, y - s * 0.20f), ImVec2(x + s * 0.40f, y - s * 0.02f), c, t);
        d->AddLine(ImVec2(x + s * 0.40f, y - s * 0.02f), ImVec2(x + s * 0.40f, y + s * 0.28f), c, t);
    }

    const char* BtnTex(int id, bool locked)
    {
        switch (id)
        {
            case B_EXIT:   return "models/buttons/exit.webp";
            case B_LOCK:   return locked ? "models/buttons/lock.webp" : "models/buttons/unlock.webp";
            case B_LIGHTS: return "models/buttons/lights.webp";
            case B_HORN:   return "models/buttons/horn.webp";
            case B_BELT:   return "models/buttons/belt.webp";
        }
        return nullptr;
    }

    // [HUD v51] boutons plats : carre arrondi sombre et filet fin ; actif = fond blanc, pictogramme noir.
    void DrawBtn(ImDrawList* dl, int id, float x, float y, float r, bool on, bool locked)
    {
        const float pa = s_press[id];
        const float rr = r * (1.0f - 0.07f * pa);
        const ImVec2 a(x - rr, y - rr), b(x + rr, y + rr);
        dl->AddRectFilled(a, b, on ? Col(244, 245, 247, 0.96f) : Col(16, 18, 22, 0.62f + 0.25f * pa), rr * 0.42f);
        if (!on) dl->AddRect(a, b, Col(255, 255, 255, 0.16f + 0.50f * pa), rr * 0.42f, 15, std::fmax(1.0f, rr * 0.045f));
        const ImU32 ico = on ? Col(16, 18, 22, 1.0f) : Col(255, 255, 255, 0.94f);
        const float s = rr * 0.98f, t = std::fmax(1.5f, rr * 0.085f);
        switch (id)
        {
            case B_EXIT:   IcoExit(dl, x, y, s, ico, t); break;
            case B_LOCK:   IcoLock(dl, x, y, s, ico, t, locked); break;
            case B_LIGHTS: IcoLights(dl, x, y, s, ico, t); break;
            case B_HORN:   IcoHorn(dl, x, y, s, ico, t); break;
            case B_BELT:   IcoBelt(dl, x, y, s, ico, t); break;
        }
    }

    // [HUD v51] chiffres du compteur : traits droits a pans coupes, legerement penches (grille 4 x 7).
    void DrawDigit(ImDrawList* d, int n, float x, float y, float h, ImU32 c, float t)
    {
        static const char* kGlyph[10] = {
            "10 30 41 46 37 17 06 01 10", "02 20 27", "01 10 30 41 42 07 47", "01 10 30 41 42 33 13|33 44 46 37 17 06",
            "30 04 05 45|30 37", "40 00 03 33 44 46 37 17 06", "40 10 01 06 17 37 46 44 33 03", "00 40 41 17",
            "10 30 41 42 33 13 02 01 10|13 04 06 17 37 46 44 33", "44 14 03 01 10 30 41 46 37 07"
        };
        const float u = h / 7.0f;
        for (const char* p = kGlyph[n]; ; p += 2)
        {
            if (*p == ' ') ++p;
            if (*p == 0 || *p == '|')
            {
                d->PathStroke(c, false, t);
                if (*p == 0) break;
                ++p;
            }
            const float gx = (float)(p[0] - '0'), gy = (float)(p[1] - '0');
            d->PathLineTo(ImVec2(x + gx * u + (7.0f - gy) * u * 0.16f, y + gy * u));
        }
    }
}

void Speedometer::SetServerData(int fuel, int belt)
{
    if (fuel >= 0) s_fuel.store(fuel > 100 ? 100 : fuel);
    if (belt >= 0) s_belt.store(belt ? 1 : 0);
}

void Speedometer::Render(ImGuiRenderer* renderer)
{
    (void)renderer;
    const int cmd = s_sendCmd.exchange(0);
    if (cmd && pNetGame)
        pNetGame->SendChatCommand(cmd == 1 ? kCmdLock : cmd == 2 ? kCmdBelt : kCmdLights);

    VehInfo vi;
    const bool inVeh = ReadVehicle(vi);
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    std::lock_guard<std::mutex> lock(s_mutex);
    s_visible = inVeh && ds.x > 2.0f && ds.y > 2.0f;
    if (!s_visible) { s_down = -1; s_kmh = 0.0f; HudPad_SetControl(6, false); return; }
    s_driver = vi.driver;

    ImDrawList* dl = ImGui::GetForegroundDrawList();
    ImFont* font = ImGui::GetFont();
    if (!dl || !font) return;

    const float H = ds.y;
    s_cx = ds.x * 0.5f; s_cy = H * kCenterY;
    const float R = H * 0.125f;
    s_r = H * kBtnR;

    s_kmh += (vi.kmh - s_kmh) * 0.30f;
    if (std::fabs(vi.kmh - s_kmh) < 0.4f) s_kmh = vi.kmh;
    const float frac = std::fmin(1.0f, std::fmax(0.0f, s_kmh / kMaxKmh));

    // ---- arc a graduations ----
    const float a0 = 3.14159f * 0.80f, a1 = 3.14159f * 2.20f;
    const float tickIn = R * 0.86f;
    for (int i = 0; i < kTicks; ++i)
    {
        const float f = (float)i / (float)(kTicks - 1);
        const float ang = a0 + (a1 - a0) * f;
        const float ca = std::cos(ang), sa = std::sin(ang);
        const bool lit = f <= frac + 0.001f && s_kmh > 0.5f;
        const bool red = f >= kRedZone;
        const bool major = (i % 5 == 0);
        const float in = major ? R * 0.80f : tickIn;
        ImU32 c;
        if (lit) c = red ? Col(255, 82, 70, 1.0f) : Col(255, 255, 255, 0.96f);
        else     c = red ? Col(255, 82, 70, 0.34f) : Col(255, 255, 255, 0.26f);
        dl->AddLine(ImVec2(s_cx + ca * in, s_cy + sa * in), ImVec2(s_cx + ca * R, s_cy + sa * R), c, std::fmax(2.0f, R * (major ? 0.048f : 0.036f)));
    }

    // ---- vitesse (3 chiffres, zeros de tete attenues) ----
    int sp = (int)(s_kmh + 0.5f);
    if (sp > 999) sp = 999;
    char buf[8]; snprintf(buf, sizeof buf, "%03d", sp);
    const float dh = H * 0.070f, dw = dh * 4.0f / 7.0f, step = dw * 1.42f, th = std::fmax(3.0f, dh * 0.135f);
    const float tx = s_cx - (step * 2.0f + dw) * 0.5f - dh * 0.08f, ty = s_cy - dh * 0.55f;
    bool lead = true;
    for (int i = 0; i < 3; ++i)
    {
        if (lead && buf[i] != '0') lead = false;
        const bool dim = lead && i < 2;
        DrawDigit(dl, buf[i] - '0', tx + i * step + 2.0f, ty + 2.0f, dh, Col(0, 0, 0, 0.45f), th);
        DrawDigit(dl, buf[i] - '0', tx + i * step, ty, dh, Col(255, 255, 255, dim ? 0.22f : 1.0f), th);
    }
    {
        const float ks = H * 0.028f;
        const ImVec2 ksz = font->CalcTextSizeA(ks, FLT_MAX, 0.0f, "KM/H");
        dl->AddText(font, ks, ImVec2(s_cx - ksz.x * 0.5f, s_cy + dh * 0.66f), Col(255, 255, 255, 0.62f), "KM/H");
    }

    // ---- rangee d'etat ----
    {
        const float y = H * 0.972f, s = H * 0.030f, t = std::fmax(1.4f, s * 0.07f);
        const float gap = H * 0.052f;
        float x = s_cx - gap * 2.0f - H * 0.010f;
        const ImU32 off = Col(255, 255, 255, 0.55f);
        IcoInfo(dl, x, y, s, off, t);                                                         x += gap;
        IcoEngine(dl, x, y, s, vi.engine ? Col(120, 255, 160, 1.0f) : Col(255, 90, 90, 0.9f), t); x += gap;
        IcoLights(dl, x, y, s, vi.lights ? Col(255, 214, 90, 1.0f) : off, t);                  x += gap;
        IcoLock(dl, x, y, s * 0.9f, vi.locked ? Col(255, 90, 90, 1.0f) : off, t, vi.locked);   x += gap * 0.9f;
        IcoFuel(dl, x, y, s, off, t);
        // jauge de carburant
        const float f = std::fmin(1.0f, std::fmax(0.0f, (float)s_fuel.load() / 100.0f));
        const float bx = x + s * 0.75f, bw = H * 0.060f, bh = std::fmax(3.0f, H * 0.008f);
        dl->AddRectFilled(ImVec2(bx, y - bh * 0.5f), ImVec2(bx + bw, y + bh * 0.5f), Col(255, 255, 255, 0.25f), bh);
        dl->AddRectFilled(ImVec2(bx, y - bh * 0.5f), ImVec2(bx + bw * f, y + bh * 0.5f), f < 0.15f ? Col(255, 82, 70, 1.0f) : Col(255, 255, 255, 0.95f), bh);
    }

    // ---- boutons ----
    const bool belt = s_belt.load() != 0;
    for (int i = 0; i < B_COUNT; ++i)
    {
        s_bShown[i] = (i == B_BELT) || (i != B_EXIT && s_driver);   // portiere retiree ; ceinture visible aussi pour les passagers
        s_bx[i] = s_cx + H * kBtnOffX[i];
        s_by[i] = H * kBtnY;
        s_press[i] += ((s_down == i ? 1.0f : 0.0f) - s_press[i]) * 0.35f;
        if (!s_bShown[i]) continue;
        const bool on = (i == B_LOCK) ? vi.locked : (i == B_LIGHTS) ? vi.lights : (i == B_BELT) ? belt : false;
        s_bOn[i] = on;
        DrawBtn(dl, i, s_bx[i], s_by[i], s_r, on, i == B_LOCK && vi.locked);
    }
}

bool Speedometer::OnTouch(int type, int finger, int x, int y)
{
    std::lock_guard<std::mutex> lock(s_mutex);
    const float fx = (float)x, fy = (float)y;
    auto hit = [&]() -> int
    {
        if (!s_visible) return -1;
        for (int i = 0; i < B_COUNT; ++i)
            if (s_bShown[i] && std::hypot(fx - s_bx[i], fy - s_by[i]) <= s_r * 1.2f) return i;
        return -1;
    };

    // type : 2 = appui, 3 = deplacement, 1 = relachement
    if (type == 2)
    {
        if (s_down != -1) return false;
        const int b = hit();
        if (b < 0) return false;
        s_down = b; s_finger = finger;
        if (b == B_HORN) HudPad_SetControl(6, true);       // klaxon : maintenu tant que le doigt reste
        return true;
    }
    if (s_down == -1) return false;
    if (finger != s_finger && type != 1) return false;
    if (type == 3) return true;
    if (type == 1)
    {
        const int b = s_down;
        const bool inside = (hit() == b);
        s_down = -1; s_finger = -1;
        if (b == B_HORN) { HudPad_SetControl(6, false); return true; }
        if (inside)
        {
            switch (b)
            {
                case B_EXIT:   HudPad_SetControl(10, true); break;
                case B_LOCK:   s_sendCmd.store(1); break;
                case B_BELT:   s_sendCmd.store(2); break;
                case B_LIGHTS: s_sendCmd.store(3); break;
            }
        }
        return true;
    }
    return true;
}
