// Marqueurs 3D flottants (voir WorldMarkers.h). Dessin ImGui, projection monde -> ecran avec
// CSprite::CalcScreenCoors (meme fonction que PlayerTap). Fichier IDENTIQUE dans samp/ et samp32/.
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "WorldMarkers.h"
#include "gui/CharacterCreator.h"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

extern CGame* pGame;
extern CNetGame* pNetGame;

namespace
{
    struct Marker
    {
        int   type = 0;
        float x = 0.0f, y = 0.0f, z = 0.0f;
        char  label[32] = { 0 };
    };

    constexpr float kMaxDist   = 45.0f;   // au-dela : invisible
    constexpr float kFadeFrom  = 30.0f;   // fondu entre 30 et 45 m
    constexpr float kLabelDist = 9.0f;    // libelle affiche de pres
    constexpr size_t kMaxMarkers = 256;

    std::mutex          s_mutex;
    std::vector<Marker> s_markers;

    float NowSec()
    {
        using namespace std::chrono;
        return (float)(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count() % 3600000) / 1000.0f;
    }

    bool ToScreen(float x, float y, float z, ImVec2& out, float& depth)
    {
        CVector pos, scr;
        pos.x = x; pos.y = y; pos.z = z;
        ((void (*)(CVector*, CVector*, float*, float*, bool, bool))(g_libGTASA + (VER_x32 ? 0x005C57E8 + 1 : 0x5F449C)))(&pos, &scr, 0, 0, 0, 0);
        if (scr.z < 0.5f) return false;   // derriere la camera
        out = ImVec2(scr.x, scr.y);
        depth = scr.z;
        return true;
    }

    ImU32 Col(int r, int g, int b, float a)
    {
        if (a < 0.0f) a = 0.0f;
        if (a > 1.0f) a = 1.0f;
        return IM_COL32(r, g, b, (int)(a * 255.0f));
    }

    // Anneau au sol : vrai cercle 3D projete (donne l'ellipse en perspective)
    void GroundRing(ImDrawList* dl, const Marker& m, float radius, ImU32 col, float thick)
    {
        constexpr int N = 36;
        ImVec2 pts[N];
        int n = 0;
        for (int i = 0; i < N; i++)
        {
            const float a = (float)i / (float)N * 6.2831853f;
            float d;
            if (!ToScreen(m.x + std::cos(a) * radius, m.y + std::sin(a) * radius, m.z + 0.03f, pts[n], d)) return;
            n++;
        }
        dl->AddPolyline(pts, n, col, true, thick);
    }

    // T-shirt : pieces convexes (pas de chevauchement -> transparence uniforme) + contour
    void Shirt(ImDrawList* dl, ImVec2 c, float sx, float sy, float alpha)
    {
        auto P = [&](float x, float y) { return ImVec2(c.x + x * sx, c.y + y * sy); };
        const ImU32 fill = Col(255, 255, 255, 0.34f * alpha);
        const ImU32 line = Col(255, 255, 255, 0.92f * alpha);
        const ImDrawListFlags old = dl->Flags;
        dl->Flags &= ~ImDrawListFlags_AntiAliasedFill;   // pas de liseré entre les pieces
        const ImVec2 torso[4] = { P(-0.55f, -0.6f), P(0.55f, -0.6f), P(0.55f, 0.9f), P(-0.55f, 0.9f) };
        const ImVec2 shL[4]   = { P(-0.55f, -0.75f), P(-0.25f, -0.82f), P(0.0f, -0.6f), P(-0.55f, -0.6f) };
        const ImVec2 shR[4]   = { P(0.0f, -0.6f), P(0.25f, -0.82f), P(0.55f, -0.75f), P(0.55f, -0.6f) };
        const ImVec2 slL[4]   = { P(-0.55f, -0.75f), P(-0.55f, -0.25f), P(-0.78f, -0.05f), P(-1.02f, -0.36f) };
        const ImVec2 slR[4]   = { P(0.55f, -0.75f), P(1.02f, -0.36f), P(0.78f, -0.05f), P(0.55f, -0.25f) };
        dl->AddConvexPolyFilled(torso, 4, fill);
        dl->AddConvexPolyFilled(shL, 4, fill);
        dl->AddConvexPolyFilled(shR, 4, fill);
        dl->AddConvexPolyFilled(slL, 4, fill);
        dl->AddConvexPolyFilled(slR, 4, fill);
        dl->Flags = old;
        const ImVec2 outline[13] = {
            P(-0.25f, -0.82f), P(-0.55f, -0.75f), P(-1.02f, -0.36f), P(-0.78f, -0.05f), P(-0.55f, -0.25f),
            P(-0.55f, 0.9f), P(0.55f, 0.9f), P(0.55f, -0.25f), P(0.78f, -0.05f), P(1.02f, -0.36f),
            P(0.55f, -0.75f), P(0.25f, -0.82f), P(0.0f, -0.6f)
        };
        dl->AddPolyline(outline, 13, line, true, std::fmax(1.5f, sy * 0.07f));
    }

    // ---- main d'interaction 3D (magasins de vetements) ----
    constexpr float    kHandDist2D  = 1.6f;   // distance au point (a plat) pour voir la main (<= portee serveur)
    constexpr float    kHandDistZ   = 2.2f;
    constexpr uint32_t kHandCooldownMs = 900;

    struct HandState
    {
        bool  visible = false;
        float x = 0.0f, y = 0.0f, r = 0.0f;   // position / rayon a l'ecran (image precedente)
        bool  down = false;
        int   finger = -1;
        float downX = 0.0f, downY = 0.0f;
        uint32_t lastSendMs = 0;
        uint32_t pressMs = 0;
    };
    std::mutex s_handMutex;
    HandState  s_hand;

    uint32_t NowMs()
    {
        using namespace std::chrono;
        return (uint32_t)duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
    }

    // Joueur local a pied : position (false sinon)
    bool LocalFootPos(CVector& out)
    {
        if (!pGame) return false;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed || ped->IsInVehicle()) return false;
        out = ped->m_pPed->GetPosition();
        return true;
    }

    // Icone "main" : pastille noire, contour bleu Crestwood, main blanche (paume + 4 doigts + pouce)
    void Hand(ImDrawList* dl, ImVec2 c, float r, float alpha, bool pressed)
    {
        const float k = pressed ? 0.9f : 1.0f;
        r *= k;
        dl->AddCircleFilled(ImVec2(c.x, c.y + r * 0.08f), r * 1.08f, Col(0, 0, 0, 0.35f * alpha), 40);
        dl->AddCircleFilled(c, r, Col(10, 12, 18, 0.92f * alpha), 40);
        dl->AddCircle(c, r, Col(59, 130, 255, alpha), 40, std::fmax(2.0f, r * 0.12f));
        const ImU32 w = Col(255, 255, 255, alpha);
        const float u = r / 10.0f;   // unite de dessin
        // paume
        dl->AddRectFilled(ImVec2(c.x - 3.6f * u, c.y - 0.6f * u), ImVec2(c.x + 3.4f * u, c.y + 5.4f * u), w, 2.4f * u);
        // doigts (index -> auriculaire)
        const float fx[4] = { -3.3f, -1.5f, 0.3f, 2.1f };
        const float top[4] = { -6.2f, -7.0f, -6.6f, -5.4f };
        for (int i = 0; i < 4; i++)
            dl->AddRectFilled(ImVec2(c.x + fx[i] * u, c.y + top[i] * u), ImVec2(c.x + (fx[i] + 1.5f) * u, c.y + 1.0f * u), w, 0.75f * u);
        // pouce
        const ImVec2 th[4] = { ImVec2(c.x - 3.6f * u, c.y + 0.4f * u), ImVec2(c.x - 6.2f * u, c.y - 1.6f * u),
                               ImVec2(c.x - 5.0f * u, c.y - 2.9f * u), ImVec2(c.x - 2.6f * u, c.y - 1.2f * u) };
        dl->AddConvexPolyFilled(th, 4, w);
        // onde "appuyer"
        const float pulse = std::fmod(NowSec() * 1.2f, 1.0f);
        dl->AddCircle(c, r * (1.05f + 0.35f * pulse), Col(59, 130, 255, 0.55f * (1.0f - pulse) * alpha), 40, std::fmax(1.5f, r * 0.06f));
    }

    void DrawMarkerLabel(ImGuiRenderer* renderer, ImDrawList* dl, ImVec2 at, const char* text, float alpha)
    {
        if (!renderer || !text || !text[0]) return;
        const float fs = UISettings::fontSize() * 0.62f;
        ImVec2 ts = renderer->calculateTextSize(text, fs);
        ImVec2 a(at.x - ts.x / 2.0f - 8.0f, at.y);
        dl->AddRectFilled(a, ImVec2(a.x + ts.x + 16.0f, a.y + ts.y + 8.0f), Col(8, 12, 22, 0.72f * alpha), 6.0f);
        renderer->drawText(ImVec2(a.x + 8.0f, a.y + 4.0f), ImColor(255, 255, 255, (int)(255 * alpha)), text, false, fs);
    }
}

void WorldMarkers::Set(const char* data)
{
    std::vector<Marker> next;
    if (data)
    {
        std::string all(data);
        size_t pos = 0;
        while (pos < all.size() && next.size() < kMaxMarkers)
        {
            size_t end = all.find(';', pos);
            if (end == std::string::npos) end = all.size();
            std::string item = all.substr(pos, end - pos);
            pos = end + 1;
            Marker m;
            char label[32] = { 0 };
            int n = sscanf(item.c_str(), "%d,%f,%f,%f,%31[^;]", &m.type, &m.x, &m.y, &m.z, label);
            if (n < 4 || m.type <= 0) continue;
            strncpy(m.label, label, sizeof(m.label) - 1);
            next.push_back(m);
        }
    }
    std::lock_guard<std::mutex> lock(s_mutex);
    s_markers.swap(next);
}

void WorldMarkers::Render(ImGuiRenderer* renderer)
{
    std::vector<Marker> list;
    {
        std::lock_guard<std::mutex> lock(s_mutex);
        if (s_markers.empty()) return;
        list = s_markers;
    }
    if (!pGame) return;
    ImDrawList* dl = ImGui::GetBackgroundDrawList();
    if (!dl) return;

    const float t = NowSec();
    CVector me;
    const bool onFoot = LocalFootPos(me) && !CharacterCreator::IsVisible();   // pas de main pendant l'essayage
    bool  handShown = false;
    float handX = 0.0f, handY = 0.0f, handR = 0.0f, bestD = 1e9f;
    for (const Marker& m : list)
    {
        // main d'interaction : magasin de vetements (type 1) tout pres du joueur
        if (m.type == 1 && onFoot)
        {
            const float dx = me.x - m.x, dy = me.y - m.y;
            const float d2 = std::sqrt(dx * dx + dy * dy);
            if (d2 < kHandDist2D && std::fabs(me.z - m.z) < kHandDistZ && d2 < bestD)
            {
                ImVec2 hc, hb, hu;
                float dh, db, du;
                const float bob = std::sin(t * 2.4f) * 0.05f;
                if (ToScreen(m.x, m.y, m.z + 1.85f + bob, hc, dh) && ToScreen(m.x, m.y, m.z, hb, db) && ToScreen(m.x, m.y, m.z + 1.0f, hu, du))
                {
                    const float ppmH = std::fabs(hb.y - hu.y);
                    bestD = d2;
                    handShown = true;
                    handX = hc.x; handY = hc.y;
                    handR = std::fmax(UISettings::fontSize() * 1.25f, std::fmin(ppmH * 0.26f, UISettings::fontSize() * 2.6f));
                }
            }
        }
    }
    for (const Marker& m : list)
    {
        ImVec2 base;
        float depth;
        if (!ToScreen(m.x, m.y, m.z, base, depth)) continue;
        if (depth > kMaxDist) continue;
        float alpha = depth <= kFadeFrom ? 1.0f : 1.0f - (depth - kFadeFrom) / (kMaxDist - kFadeFrom);

        // pixels par metre a cette distance (projection d'un point 1 m plus haut)
        ImVec2 up;
        float d2;
        if (!ToScreen(m.x, m.y, m.z + 1.0f, up, d2)) continue;
        const float ppm = std::fabs(base.y - up.y);
        if (ppm < 2.0f) continue;

        if (m.type == 1)
        {
            // t-shirt : flotte a ~1 m du sol, monte/descend et tourne sur lui-meme
            const float bob = std::sin(t * 2.0f) * 0.08f;
            ImVec2 c;
            float dc;
            if (!ToScreen(m.x, m.y, m.z + 0.95f + bob, c, dc)) continue;
            float spin = std::cos(t * 1.6f);
            float sx = ppm * 0.42f * (0.25f + 0.75f * std::fabs(spin));
            float sy = ppm * 0.42f;
            // ombre douce au sol
            dl->AddCircleFilled(base, ppm * 0.3f, Col(0, 0, 0, 0.18f * alpha), 24);
            GroundRing(dl, m, 0.45f, Col(255, 255, 255, 0.35f * alpha), std::fmax(1.0f, ppm * 0.025f));
            Shirt(dl, c, sx, sy, alpha);
            if (depth < kLabelDist) DrawMarkerLabel(renderer, dl, ImVec2(c.x, c.y + sy * 1.15f), m.label[0] ? m.label : "Vetements", alpha);
        }
        else
        {
            // epingle : anneau qui respire au sol + tige + boule
            const float pulse = 0.5f + 0.5f * std::sin(t * 3.0f);
            GroundRing(dl, m, 0.55f, Col(255, 255, 255, 0.85f * alpha), std::fmax(1.5f, ppm * 0.05f));
            GroundRing(dl, m, 0.55f + 0.25f * pulse, Col(255, 255, 255, 0.35f * (1.0f - pulse) * alpha), std::fmax(1.0f, ppm * 0.03f));
            ImVec2 top, ball;
            float dt, db;
            const float bob = std::sin(t * 2.2f) * 0.05f;
            if (!ToScreen(m.x, m.y, m.z + 0.55f + bob, top, dt)) continue;
            if (!ToScreen(m.x, m.y, m.z + 0.72f + bob, ball, db)) continue;
            dl->AddLine(base, top, Col(255, 255, 255, 0.9f * alpha), std::fmax(1.5f, ppm * 0.05f));
            const float br = std::fmax(3.0f, ppm * 0.14f);
            dl->AddCircleFilled(ball, br, Col(255, 255, 255, 0.95f * alpha), 24);
            dl->AddCircleFilled(ImVec2(ball.x - br * 0.3f, ball.y - br * 0.3f), br * 0.35f, Col(255, 255, 255, alpha), 12);
            if (m.type == 2)
                dl->AddCircle(ball, br * 1.6f, Col(0, 245, 225, 0.55f * alpha * pulse), 24, std::fmax(1.0f, ppm * 0.02f));
            if (depth < kLabelDist) DrawMarkerLabel(renderer, dl, ImVec2(ball.x, ball.y - br - UISettings::fontSize() * 1.2f), m.label[0] ? m.label : (m.type == 2 ? "Garage" : ""), alpha);
        }
    }

    bool pressed = false;
    {
        std::lock_guard<std::mutex> lock(s_handMutex);
        s_hand.visible = handShown;
        s_hand.x = handX; s_hand.y = handY; s_hand.r = handR;
        if (!handShown) s_hand.down = false;
        pressed = s_hand.down;
    }
    if (handShown)
    {
        ImDrawList* fg = ImGui::GetForegroundDrawList();
        if (fg)
        {
            Hand(fg, ImVec2(handX, handY), handR, 1.0f, pressed);
            if (renderer)
            {
                const char* txt = "Appuie pour entrer";
                const float fs = UISettings::fontSize() * 0.55f;
                ImVec2 ts = renderer->calculateTextSize(txt, fs);
                ImVec2 a(handX - ts.x / 2.0f - 7.0f, handY + handR * 1.25f);
                fg->AddRectFilled(a, ImVec2(a.x + ts.x + 14.0f, a.y + ts.y + 6.0f), Col(8, 12, 22, 0.78f), 6.0f);
                renderer->drawText(ImVec2(a.x + 7.0f, a.y + 3.0f), ImColor(255, 255, 255, 255), txt, false, fs);
            }
        }
    }
}

bool WorldMarkers::OnTouch(int type, int finger, int x, int y)
{
    // type : 2 = appui, 3 = deplacement, 1 = relachement
    bool fire = false;
    {
        std::lock_guard<std::mutex> lock(s_handMutex);
        HandState& h = s_hand;
        const float fx = (float)x, fy = (float)y;
        if (type == 2)
        {
            if (!h.visible || h.down) return false;
            if (std::hypot(fx - h.x, fy - h.y) > h.r * 1.35f) return false;
            h.down = true;
            h.finger = finger;
            h.downX = fx; h.downY = fy;
            h.pressMs = NowMs();
            return true;
        }
        if (!h.down) return false;
        const bool mine = (finger == h.finger) || std::hypot(fx - h.downX, fy - h.downY) < h.r * 2.0f;
        if (!mine) return false;
        if (type == 3) return true;
        if (type == 1)
        {
            h.down = false;
            const bool inside = std::hypot(fx - h.x, fy - h.y) <= h.r * 2.0f || (fx == 0.0f && fy == 0.0f);
            if (inside && NowMs() - h.lastSendMs > kHandCooldownMs)
            {
                h.lastSendMs = NowMs();
                fire = true;
            }
        }
    }
    if (fire && pNetGame) pNetGame->SendChatCommand("/interagir");
    return true;
}
