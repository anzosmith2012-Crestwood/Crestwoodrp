// Bouton moteur natif (voir EngineButton.h). Fichier IDENTIQUE dans samp/ et samp32/.
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "EngineButton.h"
#include "gui/CharacterCreator.h"
#include "game/aimstuff.h"
#include "game/Widgets/TouchInterface.h"

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <string>
#include <mutex>

extern CGame* pGame;
extern CNetGame* pNetGame;
RwTexture* Crestwood_LoadApkTexture(const char* path);   // game/BrlTextureShader.cpp

#include "ButtonLayout.h"
#include "game/Widgets/TouchInterface.h"

namespace
{
    constexpr float kRadiusH = 0.060f;      // rayon = 7,4 % de la hauteur d'ecran (taille des pedales natives)
    constexpr float kHoldMove = 0.6f;       // appui long -> deplacer

    std::mutex s_mutex;
    bool  s_visible = false;
    float s_x = 0.0f, s_y = 0.0f, s_r = 0.0f;
    bool  s_down = false, s_moving = false, s_movedFar = false;
    int   s_finger = -1;
    float s_downX = 0.0f, s_downY = 0.0f, s_downT = 0.0f;
    float s_userX = -1.0f, s_userY = -1.0f;  // position choisie (fraction de l'ecran), -1 = automatique
    bool  s_loaded = false;
    std::atomic<bool> s_sendToggle{false};
    float s_pressAnim = 0.0f;

    float NowSec()
    {
        using namespace std::chrono;
        return (float)(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count() % 3600000) / 1000.0f;
    }

    void PosFile(char* out, size_t n) { snprintf(out, n, "%screstwood_engine_btn_v3.txt", g_pszStorage ? g_pszStorage : ""); }

    void LoadPos()
    {
        if (s_loaded) return;
        s_loaded = true;
        char path[512]; PosFile(path, sizeof path);
        FILE* f = fopen(path, "r");
        if (!f) return;
        float x = -1.0f, y = -1.0f;
        if (fscanf(f, "%f %f", &x, &y) == 2 && x > 0.0f && x < 1.0f && y > 0.0f && y < 1.0f) { s_userX = x; s_userY = y; }
        fclose(f);
    }

    void SavePos()
    {
        char path[512]; PosFile(path, sizeof path);
        FILE* f = fopen(path, "w");
        if (!f) return;
        fprintf(f, "%.4f %.4f\n", s_userX, s_userY);
        fclose(f);
    }

    bool DriverInfo(bool& engineOn)
    {
        engineOn = false;
        if (!pGame || !pNetGame) return false;
        if (CharacterCreator::IsVisible()) return false;
        if (pGame->IsGamePaused()) return false;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed || !ped->IsInVehicle() || ped->IsAPassenger()) return false;
        CVehicleGTA* v = ped->GetGtaVehicle();
        if (!v) return false;
        const int model = v->m_nModelIndex;
        if (model == 481 || model == 509 || model == 510) return false;   // velos : pas de moteur
        engineOn = v->m_nVehicleFlags.bEngineOn;
        return true;
    }

    // position automatique : au-dessus du bouton de frein natif (sinon colonne droite)
    void AutoPos(const ImVec2& ds, float r, float& x, float& y)
    {
        (void)r;
        x = ds.x * 0.823f; y = ds.y * 0.444f;
    }
}

extern CRect g_cwAttackRect;
extern std::atomic<uint32_t> g_cwAttackSeen;
const char* Crestwood_AttackIcon();

void CwDrawAttackButton()
{
    if (ButtonLayout::Editing()) return;
    const uint32_t seen = g_cwAttackSeen.load();
    if (!seen || GetTickCount() - seen > 150) return;   // widget masque : rien a dessiner
    RwTexture* tex = Crestwood_LoadApkTexture(Crestwood_AttackIcon());
    ImDrawList* dl = ImGui::GetForegroundDrawList();
    if (!tex || !tex->raster || !dl) return;
    const CRect r = g_cwAttackRect;
    const ImVec2 a(std::fmin(r.left, r.right), std::fmin(r.top, r.bottom));
    const ImVec2 b(std::fmax(r.left, r.right), std::fmax(r.top, r.bottom));
    float x, y, rad, alpha = 1.0f;
    ButtonLayout::Get(WIDGET_ATTACK, false, x, y, rad, alpha);
    dl->AddImage((ImTextureID)tex->raster, a, b, ImVec2(0, 0), ImVec2(1, 1), IM_COL32(255, 255, 255, (int)(alpha * 255)));
}

// Point de visee : a pied avec une arme a feu (sniper et lance-roquettes gardent leur lunette)
static void CwDrawAimDot()
{
    if (ButtonLayout::Editing() || !pGame || !pNetGame || pGame->IsGamePaused()) return;
    if (CharacterCreator::IsVisible()) return;
    CPlayerPed* ped = pGame->FindPlayerPed();
    if (!ped || !ped->m_pPed || ped->IsInVehicle()) return;
    const int w = (int)ped->GetCurrentWeapon();
    if (w < 22 || w > 38 || (w >= 34 && w <= 36)) return;
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    ImDrawList* dl = ImGui::GetForegroundDrawList();
    if (!dl || ds.x <= 1.0f || ds.y <= 1.0f) return;
    // le point suit le tir : 20 m devant le personnage, a hauteur de l'arme
    const CMatrix& m = ped->m_pPed->GetMatrix();
    CVector aim, scr;
    aim.x = m.m_pos.x + m.m_forward.x * 20.0f;
    aim.y = m.m_pos.y + m.m_forward.y * 20.0f;
    aim.z = m.m_pos.z + 0.6f;
    ImVec2 c;
    const int cam = (int)GameGetLocalPlayerCameraMode();
    if (cam == 53 || cam == 55) {
        // mode visee : les balles vont au viseur du jeu (voir DrawCrosshair_hook)
        const float k = ds.x / ds.y - 4.0f / 3.0f;
        c = ImVec2(ds.x * (0.530f - k * 0.01125f), ds.y * (0.400f + k * 0.03600f));
    } else {
        ((void (*)(CVector*, CVector*, float*, float*, bool, bool))(g_libGTASA + (VER_x32 ? 0x005C57E8 + 1 : 0x5F449C)))(&aim, &scr, 0, 0, 0, 0);
        if (scr.z < 0.5f || scr.x < 0.0f || scr.x > ds.x || scr.y < 0.0f || scr.y > ds.y) return;
        c = ImVec2(scr.x, scr.y);
    }
    const float r = std::fmax(3.0f, ds.y * 0.006f);
    dl->AddCircleFilled(c, r + 1.5f, IM_COL32(0, 0, 0, 160), 20);
    dl->AddCircleFilled(c, r, IM_COL32(255, 255, 255, 255), 20);
}

void EngineButton::Render(ImGuiRenderer* renderer)
{
    CwDrawAimDot();
    CwDrawAttackButton();
    // l'appui a ete vu par OnTouch (fil tactile) : la commande part sur le fil du jeu
    if (s_sendToggle.exchange(false) && pNetGame) pNetGame->SendChatCommand("/moteur");

    // [HUD v3] plus de bouton fixe : une pastille "Demarrer" flotte sur le vehicule, moteur coupe
    float wx = 0.0f, wy = 0.0f, wz = 0.0f;
    bool engineOn = false;
    bool show = DriverInfo(engineOn) && !engineOn;
    if (show)
    {
        const CVector p = pGame->FindPlayerPed()->GetGtaVehicle()->GetPosition();
        wx = p.x; wy = p.y; wz = p.z + 1.25f;
    }
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    ImVec2 at(0.0f, 0.0f);
    if (show)
    {
        CVector pos, scr;
        pos.x = wx; pos.y = wy; pos.z = wz;
        ((void (*)(CVector*, CVector*, float*, float*, bool, bool))(g_libGTASA + (VER_x32 ? 0x005C57E8 + 1 : 0x5F449C)))(&pos, &scr, 0, 0, 0, 0);
        show = scr.z >= 0.5f && ds.x > 1.0f && ds.y > 1.0f;
        at = ImVec2(scr.x, scr.y);
    }

    std::lock_guard<std::mutex> lock(s_mutex);
    s_visible = show;
    if (!show) { s_down = false; return; }
    s_r = ds.y * 0.055f;
    // toujours entierement a l'ecran
    s_x = std::fmin(ds.x - s_r * 2.0f, std::fmax(s_r * 2.0f, at.x));
    s_y = std::fmin(ds.y * 0.62f, std::fmax(ds.y * 0.14f, at.y));

    ImDrawList* dl = ImGui::GetForegroundDrawList();
    if (!dl) return;
    const ImVec2 c(s_x, s_y);
    // disque sombre en fondu (meme style que les autres boutons)
    for (int i = 0; i < 12; ++i)
        dl->AddCircleFilled(c, s_r * (1.35f - 0.065f * i), IM_COL32(20, 8, 10, 40), 48);
    const ImU32 col = s_down ? IM_COL32(47, 107, 255, 255) : IM_COL32(255, 255, 255, 255);
    const float t = std::fmax(2.0f, s_r * 0.12f);
    dl->PathArcTo(c, s_r * 0.42f, -1.047f, 4.189f, 32);
    dl->PathStroke(col, 0, t);
    dl->AddLine(ImVec2(s_x, s_y - s_r * 0.58f), ImVec2(s_x, s_y - s_r * 0.05f), col, t);
    if (renderer)
    {
        const std::string label = "D\xC3\xA9marrer";
        const float fs = UISettings::fontSize() * 0.75f;
        const ImVec2 ts = renderer->calculateTextSize(label, fs);
        renderer->drawText(ImVec2(s_x - ts.x * 0.5f + 1.0f, s_y + s_r * 1.1f + 1.0f), ImColor(0, 0, 0, 180), label, false, fs);
        renderer->drawText(ImVec2(s_x - ts.x * 0.5f, s_y + s_r * 1.1f), ImColor(255, 255, 255, 255), label, false, fs);
    }
}

bool EngineButton::OnTouch(int type, int finger, int x, int y)
{
    std::lock_guard<std::mutex> lock(s_mutex);
    const float fx = (float)x, fy = (float)y;
    // type : 2 = appui, 3 = deplacement, 1 = relachement
    if (type == 2)
    {
        if (!s_visible || s_down) return false;
        if (std::hypot(fx - s_x, fy - s_y) > s_r * 1.5f) return false;
        s_down = true;
        s_finger = finger;
        return true;
    }
    if (!s_down || finger != s_finger) return false;
    if (type == 1)
    {
        if (std::hypot(fx - s_x, fy - s_y) <= s_r * 2.0f) s_sendToggle.store(true);
        s_down = false;
        s_finger = -1;
    }
    return true;
}
