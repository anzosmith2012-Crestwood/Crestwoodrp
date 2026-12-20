// Barre d'objets rapides native (voir Hotbar.h).
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "Hotbar.h"
#include "gui/CharacterCreator.h"

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>

extern CGame* pGame;
extern CNetGame* pNetGame;
extern UI* pUI;
RwTexture* Crestwood_LoadApkTexture(const char* path);   // game/BrlTextureShader.cpp

namespace
{
    constexpr int   kSlots    = 6;
    constexpr float kSlotH    = 0.108f;   // cote d'un emplacement (fraction de la hauteur d'ecran)
    constexpr float kGapH     = 0.012f;
    constexpr float kBottomH  = 0.985f;   // bas de la barre
    constexpr float kRaiseVeh = 0.205f;   // remontee quand on est en vehicule (au-dessus du compteur)
    constexpr float kGridOffH = 0.49f;    // bouton grille : decalage horizontal depuis le centre (x hauteur)
    constexpr float kGridRH   = 0.055f;
    constexpr float kLockSec  = 0.6f;     // anti double-utilisation

    struct Slot { std::string id; int count = 0; bool Empty() const { return id.empty() || count <= 0; } };

    std::mutex s_mutex;
    Slot  s_slots[kSlots];
    bool  s_show = true;        // "show" du serveur
    bool  s_open = true;        // replie / deplie (bouton grille)
    bool  s_wasVeh = false;

    // geometrie calculee au rendu, relue par OnTouch
    struct Rect { float x0 = 0, y0 = 0, x1 = 0, y1 = 0; };
    Rect  s_slotRect[kSlots];
    bool  s_slotsVisible = false;
    float s_gridX = 0, s_gridY = 0, s_gridR = 0;
    bool  s_gridVisible = false;

    // toucher en cours : 0..5 = emplacement, 100 = grille, -1 = rien
    int   s_downTarget = -1;
    int   s_finger = -1;
    float s_pressAnim[kSlots + 1] = {};
    float s_lockUntil = 0.0f;
    std::atomic<int> s_sendSlot{0};   // 1..6 -> /hotbar n a envoyer depuis le fil de rendu

    float NowSec()
    {
        using namespace std::chrono;
        return (float)(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count() % 3600000) / 1000.0f;
    }

    ImU32 Col(int r, int g, int b, float a)
    {
        if (a < 0.0f) a = 0.0f;
        if (a > 1.0f) a = 1.0f;
        return IM_COL32(r, g, b, (int)(a * 255.0f));
    }

    // "eau_kirene" -> "Eau", "gilet_tactique" -> "Gilet" (secours si l'icone n'existe pas)
    void HotbarLabel(const std::string& id, char* out, size_t n)
    {
        size_t i = 0;
        for (; i < id.size() && i + 1 < n && id[i] != '_'; ++i) out[i] = id[i];
        out[i] = 0;
        if (out[0] >= 'a' && out[0] <= 'z') out[0] = (char)(out[0] - 32);
        if (i > 7) out[7] = 0;
    }

    void Parse(const char* s)
    {
        Slot tmp[kSlots];
        bool show = true;
        if (!s) s = "";
        const char* p = std::strstr(s, "\"slots\"");
        if (p && (p = std::strchr(p, '[')))
        {
            ++p;
            int i = 0;
            while (*p && i < kSlots)
            {
                while (*p && *p != '[' && *p != ']') ++p;
                if (*p != '[') break;           // fin du tableau externe
                ++p;
                while (*p && *p != '"' && *p != ']') ++p;
                std::string id;
                if (*p == '"') { ++p; while (*p && *p != '"') id += *p++; if (*p == '"') ++p; }
                while (*p && *p != ',' && *p != ']') ++p;
                int n = 0;
                if (*p == ',') { ++p; n = std::atoi(p); }
                while (*p && *p != ']') ++p;
                if (*p == ']') ++p;
                tmp[i].id = id; tmp[i].count = n; ++i;
            }
        }
        p = std::strstr(s, "\"show\"");
        if (p && (p = std::strchr(p, ':')))
        {
            ++p;
            while (*p == ' ') ++p;
            show = !(*p == '0' || *p == 'f');
        }
        std::lock_guard<std::mutex> lock(s_mutex);
        for (int i = 0; i < kSlots; ++i) s_slots[i] = tmp[i];
        s_show = show;
    }

    bool OnFoot(bool& inVehicle)
    {
        inVehicle = false;
        if (!pGame || !pNetGame) return false;
        if (CharacterCreator::IsVisible()) return false;
        if (pGame->IsGamePaused()) return false;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed) return false;
        inVehicle = ped->IsInVehicle();
        return true;
    }

    void DrawGridIcon(ImDrawList* dl, float cx, float cy, float r, ImU32 a, ImU32 b)
    {
        const float s = r * 0.34f, g = r * 0.07f, rr = r * 0.08f;
        dl->AddRectFilled(ImVec2(cx - s - g, cy - s - g), ImVec2(cx - g, cy - g), a, rr);
        dl->AddRectFilled(ImVec2(cx + g, cy - s - g), ImVec2(cx + s + g, cy - g), b, rr);
        dl->AddRectFilled(ImVec2(cx - s - g, cy + g), ImVec2(cx - g, cy + s + g), a, rr);
        dl->AddRectFilled(ImVec2(cx + g, cy + g), ImVec2(cx + s + g, cy + s + g), a, rr);
    }
}

void Hotbar::Set(const char* json) { Parse(json); }

void Hotbar::Render(ImGuiRenderer* renderer)
{
    (void)renderer;
    // un appui a ete vu par OnTouch (fil tactile) : la commande part sur le fil du jeu
    const int send = s_sendSlot.exchange(0);
    if (send > 0 && pNetGame)
    {
        char cmd[24]; snprintf(cmd, sizeof cmd, "/hotbar %d", send);
        pNetGame->SendChatCommand(cmd);
    }

    bool inVeh = false;
    const bool ok = OnFoot(inVeh);
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    std::lock_guard<std::mutex> lock(s_mutex);
    s_slotsVisible = false; s_gridVisible = false;
    if (!ok || !s_show || ds.x < 2.0f || ds.y < 2.0f) { s_downTarget = -1; return; }
    // clavier du jeu ouvert : la barre (dessinee au premier plan) recouvrirait les touches
    if (pUI && pUI->keyboard() && pUI->keyboard()->visible()) { s_downTarget = -1; return; }

    // en montant dans un vehicule, la barre se replie ; le bouton grille la rouvre
    if (inVeh && !s_wasVeh) s_open = false;
    if (!inVeh && s_wasVeh) s_open = true;
    s_wasVeh = inVeh;

    ImDrawList* dl = ImGui::GetForegroundDrawList();
    if (!dl) return;

    const float H = ds.y;
    const float slot = H * kSlotH, gap = H * kGapH;
    const float total = slot * kSlots + gap * (kSlots - 1);
    const float x0 = ds.x * 0.5f - total * 0.5f;
    const float bottom = H * (kBottomH - (inVeh ? kRaiseVeh : 0.0f));
    const float top = bottom - slot;
    const float now = NowSec();

    // ---- bouton grille ----
    s_gridR = H * kGridRH;
    s_gridX = ds.x * 0.5f + H * kGridOffH;
    s_gridY = H * 0.915f;
    s_gridVisible = !inVeh;   // au volant : plus de bouton grille (la barre y est repliee)
    if (!inVeh)
    {
        float& pa = s_pressAnim[kSlots];
        pa += ((s_downTarget == 100 ? 1.0f : 0.0f) - pa) * 0.35f;
        const float r = s_gridR * (1.0f - 0.08f * pa);
        dl->AddCircleFilled(ImVec2(s_gridX, s_gridY), r, Col(18, 20, 26, 0.62f), 40);
        dl->AddCircle(ImVec2(s_gridX, s_gridY), r, Col(255, 255, 255, s_open ? 0.38f : 0.14f), 40, std::fmax(1.5f, r * 0.04f));
        DrawGridIcon(dl, s_gridX, s_gridY, r, Col(235, 238, 245, 0.92f), Col(70, 205, 190, 0.95f));
    }

    if (!s_open) return;
    s_slotsVisible = true;

    for (int i = 0; i < kSlots; ++i)
    {
        const float ax = x0 + i * (slot + gap);
        const ImVec2 a(ax, top), b(ax + slot, bottom);
        s_slotRect[i] = { a.x, a.y, b.x, b.y };

        float& pa = s_pressAnim[i];
        pa += ((s_downTarget == i ? 1.0f : 0.0f) - pa) * 0.35f;
        const float inset = slot * 0.04f * pa;
        const ImVec2 ia(a.x + inset, a.y + inset), ib(b.x - inset, b.y - inset);
        const float rad = slot * 0.14f;
        const Slot& sl = s_slots[i];

        dl->AddRectFilled(ia, ib, Col(18, 20, 26, sl.Empty() ? 0.46f : 0.66f), rad);
        dl->AddRect(ia, ib, pa > 0.05f ? Col(255, 210, 63, 0.85f) : Col(255, 255, 255, sl.Empty() ? 0.12f : 0.26f), rad, 15, std::fmax(1.2f, slot * 0.02f));

        // numero (haut gauche)
        char num[4]; snprintf(num, sizeof num, "%d", i + 1);
        ImFont* font = ImGui::GetFont();
        const float nf = slot * 0.22f;
        dl->AddText(font, nf, ImVec2(a.x + slot * 0.09f, a.y + slot * 0.05f), Col(255, 255, 255, sl.Empty() ? 0.45f : 0.85f), num);

        const float cx = (a.x + b.x) * 0.5f, cy = (a.y + b.y) * 0.5f;
        if (sl.Empty())
        {
            const float L = slot * 0.13f, th = std::fmax(1.5f, slot * 0.025f);
            const ImU32 pc = Col(255, 255, 255, 0.35f);
            dl->AddLine(ImVec2(cx - L, cy), ImVec2(cx + L, cy), pc, th);
            dl->AddLine(ImVec2(cx, cy - L), ImVec2(cx, cy + L), pc, th);
            continue;
        }

        // icone de l'objet (assets/inventory/items/<id>.png) ; sinon nom court
        char path[160]; snprintf(path, sizeof path, "inventory/items/%s.png", sl.id.c_str());
        RwTexture* tex = Crestwood_LoadApkTexture(path);
        const float ic = slot * 0.62f;
        if (tex && tex->raster)
        {
            dl->AddImage((ImTextureID)tex->raster, ImVec2(cx - ic * 0.5f, cy - ic * 0.5f + slot * 0.03f), ImVec2(cx + ic * 0.5f, cy + ic * 0.5f + slot * 0.03f));
        }
        else
        {
            char lab[16]; HotbarLabel(sl.id, lab, sizeof lab);
            const float lf = slot * 0.24f;
            const ImVec2 sz = font->CalcTextSizeA(lf, 10000.0f, 0.0f, lab);
            dl->AddText(font, lf, ImVec2(cx - sz.x * 0.5f, cy - sz.y * 0.5f), Col(255, 255, 255, 0.9f), lab);
        }
        // quantite (bas droite)
        if (sl.count > 1)
        {
            char q[12]; snprintf(q, sizeof q, "x%d", sl.count);
            const float qf = slot * 0.21f;
            const ImVec2 sz = font->CalcTextSizeA(qf, 10000.0f, 0.0f, q);
            const ImVec2 qp(b.x - sz.x - slot * 0.08f, b.y - sz.y - slot * 0.05f);
            dl->AddText(font, qf, ImVec2(qp.x + 1.0f, qp.y + 1.0f), Col(0, 0, 0, 0.7f), q);
            dl->AddText(font, qf, qp, Col(255, 214, 90, 1.0f), q);
        }
    }
    (void)now;
}

bool Hotbar::OnTouch(int type, int finger, int x, int y)
{
    std::lock_guard<std::mutex> lock(s_mutex);
    const float fx = (float)x, fy = (float)y;
    auto hit = [&]() -> int
    {
        if (s_gridVisible && std::hypot(fx - s_gridX, fy - s_gridY) <= s_gridR * 1.15f) return 100;
        if (s_slotsVisible)
            for (int i = 0; i < kSlots; ++i)
                if (fx >= s_slotRect[i].x0 && fx <= s_slotRect[i].x1 && fy >= s_slotRect[i].y0 && fy <= s_slotRect[i].y1) return i;
        return -1;
    };

    // type : 2 = appui, 3 = deplacement, 1 = relachement
    if (type == 2)
    {
        if (s_downTarget != -1) return false;
        const int t = hit();
        if (t < 0) return false;
        s_downTarget = t; s_finger = finger;
        return true;
    }
    if (s_downTarget == -1) return false;
    if (finger != s_finger && type != 1) return false;
    if (type == 3) return true;
    if (type == 1)
    {
        const int target = s_downTarget;
        const bool inside = (hit() == target);
        s_downTarget = -1; s_finger = -1;
        if (inside)
        {
            if (target == 100) s_open = !s_open;
            else if (target >= 0 && target < kSlots && !s_slots[target].Empty())
            {
                const float now = NowSec();
                if (now >= s_lockUntil || s_lockUntil - now > 5.0f)
                {
                    s_lockUntil = now + kLockSec;
                    s_sendSlot.store(target + 1);
                }
            }
        }
        return true;
    }
    return true;
}
