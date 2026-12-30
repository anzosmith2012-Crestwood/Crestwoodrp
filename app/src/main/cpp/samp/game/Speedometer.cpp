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

    enum Btn { B_ENGINE, B_LIGHTS, B_LOCK, B_BELT, B_MENU, B_COUNT };
    // x hauteur, depuis le centre. Le bouton portiere (B_EXIT) est retire (le jeu a deja son bouton natif) :
    // la ceinture prend sa place a gauche du compteur.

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

    // [speedo v2] carte ronde : arc lisse, grande vitesse, jauge d'essence, boutons ronds
    const char* kBtnLabel[B_COUNT] = { "Moteur", "Phares", "Verrou", "Ceinture", "Menu" };

    void DrawBtn(ImDrawList* dl, ImFont* font, int id, float x, float y, float r, bool on, bool locked)
    {
        const float rr = r * (1.0f - 0.08f * s_press[id]);
        const ImU32 accent = id == B_ENGINE ? Col(46, 204, 113, 1.0f) : id == B_LIGHTS ? Col(255, 196, 45, 1.0f)
                           : id == B_LOCK ? Col(255, 82, 82, 1.0f) : Col(59, 130, 255, 1.0f);
        const ImVec2 pa(x - rr * 1.15f, y - rr), pb(x + rr * 1.15f, y + rr);
        dl->AddRectFilled(pa, pb, Col(10, 14, 24, 0.80f), rr * 0.36f);
        dl->AddRectFilled(ImVec2(x - rr * 0.60f, y + rr * 0.68f), ImVec2(x + rr * 0.60f, y + rr * 0.84f), on ? accent : Col(255, 255, 255, 0.20f), rr * 0.08f);
        const ImU32 ico = on ? accent : Col(255, 255, 255, 0.96f);
        const float s = rr * 0.95f, t = std::fmax(1.5f, rr * 0.085f);
        switch (id)
        {
            case B_ENGINE: IcoEngine(dl, x, y, s, ico, t); break;
            case B_LIGHTS: IcoLights(dl, x, y, s, ico, t); break;
            case B_LOCK:   IcoLock(dl, x, y, s, ico, t, locked); break;
            case B_BELT:   IcoBelt(dl, x, y, s, ico, t); break;
            case B_MENU:
                for (int i = -1; i <= 1; ++i) dl->AddCircleFilled(ImVec2(x + i * rr * 0.36f, y), rr * 0.11f, ico, 10);
                break;
        }
        const float ls = r * 0.56f;
        const ImVec2 sz = font->CalcTextSizeA(ls, FLT_MAX, 0.0f, kBtnLabel[id]);
        dl->AddText(font, ls, ImVec2(x - sz.x * 0.5f + 1.0f, y + r + 3.0f), Col(0, 0, 0, 0.75f), kBtnLabel[id]);
        dl->AddText(font, ls, ImVec2(x - sz.x * 0.5f, y + r + 2.0f), Col(255, 255, 255, 0.85f), kBtnLabel[id]);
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
    {
        if (cmd - 1 == B_MENU)
        {
            CPlayerPed* me = pGame ? pGame->FindPlayerPed() : nullptr;
            CVehiclePool* pool = pNetGame->GetVehiclePool();
            if (me && pool && me->IsInVehicle())
            {
                char open[32];
                snprintf(open, sizeof open, "/interaction3dv %d", (int)pool->FindIDFromGtaPtr(me->GetGtaVehicle()));
                pNetGame->SendChatCommand(open);
            }
        }
        else pNetGame->SendChatCommand(cmd - 1 == B_ENGINE ? "/moteur" : cmd - 1 == B_LIGHTS ? kCmdLights : cmd - 1 == B_LOCK ? kCmdLock : kCmdBelt);
    }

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
    s_cx = ds.x * 0.5f; s_cy = H * 0.750f;
    const float R = H * 0.125f;
    s_r = H * 0.034f;

    s_kmh += (vi.kmh - s_kmh) * 0.30f;
    if (std::fabs(vi.kmh - s_kmh) < 0.4f) s_kmh = vi.kmh;
    const float frac = std::fmin(1.0f, std::fmax(0.0f, s_kmh / kMaxKmh));

    // ---- [speedo v3] tableau de bord : demi-arc a segments, vitesse en grand, essence dessous ----
    {
        const float cy = H * 0.845f, R = H * 0.170f, pi = 3.14159f;
        const int N = 32;
        for (int i = 0; i < N; ++i)
        {
            const float f = (float)i / (float)N;
            const float a = pi + pi * f, b = pi + pi * (f + 0.72f / (float)N);
            const bool lit = f < frac, red = f >= kRedZone;
            const ImU32 col = lit ? (red ? Col(255, 70, 80, 1.0f) : Col(0, 214, 255, 1.0f))
                                  : (red ? Col(255, 70, 80, 0.35f) : Col(10, 14, 24, 0.55f));
            const float in = R * (0.86f - 0.04f * f);
            const ImVec2 q[4] = { ImVec2(s_cx + std::cos(a) * in, cy + std::sin(a) * in), ImVec2(s_cx + std::cos(a) * R, cy + std::sin(a) * R),
                                  ImVec2(s_cx + std::cos(b) * R, cy + std::sin(b) * R), ImVec2(s_cx + std::cos(b) * in, cy + std::sin(b) * in) };
            dl->AddConvexPolyFilled(q, 4, col);
        }
        char num[8]; snprintf(num, sizeof num, "%d", s_kmh > 999.0f ? 999 : (int)(s_kmh + 0.5f));
        int n = 0; while (num[n]) ++n;
        const float h = H * 0.088f, w = h * 4.0f / 7.0f, st = w * 1.38f, tk = std::fmax(3.0f, h * 0.14f);
        const float x0 = s_cx - (st * (n - 1) + w) * 0.5f - h * 0.08f, y0 = H * 0.728f;
        for (int i = 0; i < n; ++i)
        {
            DrawDigit(dl, num[i] - '0', x0 + i * st + 2.0f, y0 + 3.0f, h, Col(0, 0, 0, 0.60f), tk);
            DrawDigit(dl, num[i] - '0', x0 + i * st, y0, h, Col(255, 255, 255, 1.0f), tk);
        }
        const float ks = H * 0.022f;
        const ImVec2 sz = font->CalcTextSizeA(ks, FLT_MAX, 0.0f, "KM/H");
        dl->AddText(font, ks, ImVec2(s_cx - sz.x * 0.5f, H * 0.825f), Col(0, 214, 255, 1.0f), "KM/H");
        const float fl = std::fmin(1.0f, std::fmax(0.0f, (float)s_fuel.load() / 100.0f));
        const float bw = H * 0.200f, bh = H * 0.010f, bx = s_cx - bw * 0.5f, by = H * 0.866f;
        IcoFuel(dl, bx - H * 0.024f, by, H * 0.030f, Col(255, 255, 255, 0.95f), std::fmax(1.4f, H * 0.0024f));
        for (int i = 0; i < 10; ++i)
        {
            const float sx = bx + bw * i / 10.0f;
            const bool lit = fl > i / 10.0f + 0.001f;
            dl->AddRectFilled(ImVec2(sx, by - bh * 0.5f), ImVec2(sx + bw * 0.082f, by + bh * 0.5f),
                              lit ? (fl < 0.15f ? Col(255, 70, 80, 1.0f) : Col(255, 255, 255, 0.95f)) : Col(10, 14, 24, 0.55f), 2.0f);
        }
    }

    // ---- boutons (le passager n'a que Ceinture et Menu) ----
    const bool belt = s_belt.load() != 0;
    const float gap = H * 0.092f;
    const int count = s_driver ? (int)B_COUNT : 2;
    int slot = 0;
    for (int i = 0; i < B_COUNT; ++i)
    {
        s_bShown[i] = s_driver || i == B_BELT || i == B_MENU;
        s_press[i] += ((s_down == i ? 1.0f : 0.0f) - s_press[i]) * 0.35f;
        if (!s_bShown[i]) continue;
        s_bx[i] = s_cx + (slot++ - (count - 1) * 0.5f) * gap;
        s_by[i] = H * 0.935f;
        const bool on = i == B_ENGINE ? vi.engine : i == B_LIGHTS ? vi.lights : i == B_LOCK ? vi.locked : i == B_BELT ? belt : false;
        DrawBtn(dl, font, i, s_bx[i], s_by[i], s_r, on, i == B_LOCK && vi.locked);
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
        if (inside) s_sendCmd.store(b + 1);
        return true;
    }
    return true;
}
