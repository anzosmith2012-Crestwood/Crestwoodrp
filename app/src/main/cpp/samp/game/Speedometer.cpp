// Compteur de vitesse natif (voir Speedometer.h).
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "Speedometer.h"
#include "gui/CharacterCreator.h"
#include "SpeedometerArt.h"

#include <map>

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

    enum Btn { B_ENGINE, B_LIGHTS, B_LOCK, B_BELT, B_COUNT };
    // x hauteur, depuis le centre. Le bouton portiere (B_EXIT) est retire (le jeu a deja son bouton natif) :
    // la ceinture prend sa place a gauche du compteur.

    std::mutex s_mutex;
    std::atomic<int> s_fuel{100};
    std::atomic<int> s_belt{0};
    std::atomic<int> s_lockMsg{-1};               // dernier etat du verrou envoye par le serveur
    std::map<const void*, bool> s_lockState;       // par vehicule (le proprietaire le voit toujours "ouvert" cote jeu)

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
        const int lm = s_lockMsg.exchange(-1);
        if (lm >= 0) s_lockState[v] = lm != 0;
        const auto it = s_lockState.find(v);
        if (it != s_lockState.end()) vi.locked = it->second;
        vi.kmh = std::sqrt(ms.x * ms.x + ms.y * ms.y + ms.z * ms.z) * 180.0f;
        return true;
    }

    // ---------------------------------------------------------------- [speedo v4] dessin des formes
    void Fill(ImDrawList* d, const SpeedoArt::Shape& sh, float x, float y, float s, ImU32 c)
    {
        const ImDrawListFlags old = d->Flags;
        d->Flags &= ~ImDrawListFlags_AntiAliasedFill;   // pas de coutures entre les triangles
        auto P = [&](int i) { return ImVec2(x + sh.xy[i * 2] * s, y + sh.xy[i * 2 + 1] * s); };
        for (int i = 0; i < sh.nTri; ++i)
            d->AddTriangleFilled(P(sh.tri[i * 3]), P(sh.tri[i * 3 + 1]), P(sh.tri[i * 3 + 2]), c);
        d->Flags = old;
        ImVec2 pts[256];
        for (int r = 0, v = 0; r < sh.nRing; v += sh.ring[r], ++r)   // bord lisse
        {
            const int n = sh.ring[r] > 256 ? 256 : sh.ring[r];
            for (int i = 0; i < n; ++i) pts[i] = P(v + i);
            d->AddPolyline(pts, n, c, true, 1.0f);
        }
    }

    const char* kBtnLabel[B_COUNT] = { "Moteur", "Phares", "Verrou", "Ceinture" };

    void DrawBtn(ImDrawList* dl, ImFont* font, int id, float x, float y, float r, bool on, bool locked)
    {
        const float pr = s_press[id];
        const float rr = r * (1.0f - 0.08f * pr);
        const int cr = id == B_ENGINE ? 46 : id == B_LIGHTS ? 255 : id == B_LOCK ? 255 : 0;
        const int cg = id == B_ENGINE ? 230 : id == B_LIGHTS ? 196 : id == B_LOCK ? 82 : 214;
        const int cb = id == B_ENGINE ? 128 : id == B_LIGHTS ? 45 : id == B_LOCK ? 82 : 255;

        // fondu noir : dense au centre, de plus en plus transparent vers le bord
        for (int i = 0; i < 9; ++i)
            dl->AddCircleFilled(ImVec2(x, y), rr * (1.22f - 0.075f * i), Col(6, 8, 14, 0.13f + 0.02f * pr), 40);
        if (on)
        {
            for (int i = 3; i >= 1; --i) dl->AddCircle(ImVec2(x, y), rr, Col(cr, cg, cb, 0.10f), 40, rr * 0.11f * i);
            dl->AddCircle(ImVec2(x, y), rr, Col(cr, cg, cb, 0.95f), 40, std::fmax(1.6f, rr * 0.065f));
        }
        else dl->AddCircle(ImVec2(x, y), rr, Col(255, 255, 255, 0.20f + 0.45f * pr), 40, std::fmax(1.0f, rr * 0.04f));

        const SpeedoArt::Shape& ico = id == B_ENGINE ? SpeedoArt::ENGINE : id == B_LIGHTS ? SpeedoArt::LIGHTS
                                    : id == B_LOCK ? (locked ? SpeedoArt::LOCK : SpeedoArt::UNLOCK) : SpeedoArt::BELT;
        Fill(dl, ico, x, y, rr * 0.56f, on ? Col(cr, cg, cb, 1.0f) : Col(255, 255, 255, 0.92f));

        const float ls = r * 0.46f;
        const ImVec2 sz = font->CalcTextSizeA(ls, FLT_MAX, 0.0f, kBtnLabel[id]);
        dl->AddText(font, ls, ImVec2(x - sz.x * 0.5f + 1.0f, y + r + 5.0f), Col(0, 0, 0, 0.80f), kBtnLabel[id]);
        dl->AddText(font, ls, ImVec2(x - sz.x * 0.5f, y + r + 4.0f), Col(255, 255, 255, on ? 1.0f : 0.72f), kBtnLabel[id]);
    }

}

void Speedometer::SetServerData(int fuel, int belt, int lock)
{
    if (lock >= 0) s_lockMsg.store(lock ? 1 : 0);
    if (fuel >= 0) s_fuel.store(fuel > 100 ? 100 : fuel);
    if (belt >= 0) s_belt.store(belt ? 1 : 0);
}

void Speedometer::Render(ImGuiRenderer* renderer)
{
    (void)renderer;
    const int cmd = s_sendCmd.exchange(0);
    if (cmd && pNetGame)
    {
        pNetGame->SendChatCommand(cmd - 1 == B_ENGINE ? "/moteur" : cmd - 1 == B_LIGHTS ? kCmdLights : cmd - 1 == B_LOCK ? kCmdLock : kCmdBelt);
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
    s_r = H * 0.040f;

    s_kmh += (vi.kmh - s_kmh) * 0.30f;
    if (std::fabs(vi.kmh - s_kmh) < 0.4f) s_kmh = vi.kmh;
    const float frac = std::fmin(1.0f, std::fmax(0.0f, s_kmh / kMaxKmh));

    // ---- [speedo v3] tableau de bord : demi-arc a segments, vitesse en grand, essence dessous ----
    {
        const float cy = H * 0.842f, R = H * 0.182f, pi = 3.14159f;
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
        const float h = H * (n > 2 ? 0.068f : 0.080f), st = h * 0.86f;
        const float x0 = s_cx - st * (n - 1) * 0.5f, y0 = H * 0.815f - h;
        for (int i = 0; i < n; ++i)
        {
            const SpeedoArt::Shape& g = *SpeedoArt::kDigit[num[i] - '0'];
            Fill(dl, g, x0 + i * st + 2.0f, y0 + 3.0f, h, Col(0, 0, 0, 0.45f));
            Fill(dl, g, x0 + i * st, y0, h, Col(255, 255, 255, 1.0f));
        }
        const float ks = H * 0.022f;
        const ImVec2 sz = font->CalcTextSizeA(ks, FLT_MAX, 0.0f, "KM/H");
        dl->AddText(font, ks, ImVec2(s_cx - sz.x * 0.5f, H * 0.823f), Col(0, 214, 255, 1.0f), "KM/H");
        const float fl = std::fmin(1.0f, std::fmax(0.0f, (float)s_fuel.load() / 100.0f));
        const float bw = H * 0.200f, bh = H * 0.010f, bx = s_cx - bw * 0.5f + H * 0.018f, by = H * 0.852f;
        Fill(dl, SpeedoArt::FUEL, bx - H * 0.024f, by, H * 0.016f, Col(255, 255, 255, 0.95f));
        for (int i = 0; i < 10; ++i)
        {
            const float sx = bx + bw * i / 10.0f;
            const bool lit = fl > i / 10.0f + 0.001f;
            dl->AddRectFilled(ImVec2(sx, by - bh * 0.5f), ImVec2(sx + bw * 0.082f, by + bh * 0.5f),
                              lit ? (fl < 0.15f ? Col(255, 70, 80, 1.0f) : Col(255, 255, 255, 0.95f)) : Col(10, 14, 24, 0.55f), 2.0f);
        }
    }

    // ---- boutons (le passager n'a que Ceinture), centres sous le compteur ----
    const bool belt = s_belt.load() != 0;
    const float gap = H * 0.112f;
    const int count = s_driver ? (int)B_COUNT : 1;
    int slot = 0;
    for (int i = 0; i < B_COUNT; ++i)
    {
        s_bShown[i] = s_driver || i == B_BELT;
        s_press[i] += ((s_down == i ? 1.0f : 0.0f) - s_press[i]) * 0.35f;
        if (!s_bShown[i]) continue;
        s_bx[i] = s_cx + (slot++ - (count - 1) * 0.5f) * gap;
        s_by[i] = H * 0.925f;
        const bool on = i == B_ENGINE ? vi.engine : i == B_LIGHTS ? vi.lights : i == B_LOCK ? vi.locked : belt;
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
