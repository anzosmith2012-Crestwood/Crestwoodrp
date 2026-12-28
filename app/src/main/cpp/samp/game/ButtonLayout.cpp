// [Crestwood] Disposition des boutons de jeu (voir ButtonLayout.h). Fichiers IDENTIQUES dans samp/ et samp32/.
#include "main.h"
#include "gui/gui.h"
#include "game/game.h"
#include "game/Widgets/TouchInterface.h"
#include "ButtonLayout.h"

#include <atomic>
#include <cmath>
#include <cstdio>
#include <mutex>

RwTexture* Crestwood_LoadApkTexture(const char* path);   // game/BrlTextureShader.cpp

namespace
{
    enum { FOOT = 0, VEH = 1 };
    // x, y : fraction de l'ecran ; s : diametre / hauteur d'ecran
    struct Slot { const char* key; const char* label; const char* icon; int page; float x, y, s; };
    enum
    {
        S_ATTACK, S_AIM, S_SPRINT, S_ENTER, S_PASS,
        S_ACCEL, S_BRAKE, S_HORN, S_EXIT, S_NITRO, S_LEFT, S_RIGHT, S_SHOOT_L, S_SHOOT_R, S_ROCKET,
        S_COUNT
    };
    const Slot kDef[S_COUNT] = {
        { "attack", "Tir",       "models/buttons/bullet.webp",   FOOT, 0.905f, 0.700f, 0.155f },
        { "aim",    "Viser",     "models/buttons/aim.webp",      FOOT, 0.915f, 0.500f, 0.105f },
        { "sprint", "Courir",    "models/buttons/sprint.webp",   FOOT, 0.915f, 0.880f, 0.120f },
        { "enter",  "Monter",    "models/buttons/car.webp",      FOOT, 0.825f, 0.860f, 0.110f },
        { "pass",   "Passager",  "models/buttons/seats.webp",    FOOT, 0.825f, 0.660f, 0.095f },
        { "accel",  "Avancer",   "models/buttons/accel.webp",    VEH,  0.925f, 0.800f, 0.170f },
        { "brake",  "Freiner",   "models/buttons/brake.webp",    VEH,  0.815f, 0.840f, 0.140f },
        { "horn",   "Klaxon",    "models/buttons/horn.webp",     VEH,  0.815f, 0.630f, 0.095f },
        { "exit",   "Descendre", "models/buttons/car_exit.webp", VEH,  0.925f, 0.570f, 0.100f },
        { "nitro",  "Nitro",     "models/buttons/v_nitro.png",   VEH,  0.735f, 0.660f, 0.095f },
        { "left",   "Gauche",    "models/buttons/left.webp",     VEH,  0.075f, 0.740f, 0.150f },
        { "right",  "Droite",    "models/buttons/right.webp",    VEH,  0.185f, 0.740f, 0.150f },
        // helico / char : palonnier, tourelle, tirs
        { "shootl", "Rot. G",    "models/buttons/left.webp",     VEH,  0.075f, 0.560f, 0.110f },
        { "shootr", "Rot. D",    "models/buttons/right.webp",    VEH,  0.185f, 0.560f, 0.110f },
        { "rocket", "Arme veh.", "models/buttons/bullet.webp",   VEH,  0.815f, 0.430f, 0.095f },
    };

    struct Pos { float x, y, s; };
    Pos   s_pos[S_COUNT];
    float s_alpha = 0.75f;
    bool  s_loaded = false;
    std::atomic<bool> s_edit{false};
    int   s_page = FOOT, s_sel = S_ATTACK, s_drag = -1;
    std::recursive_mutex s_mutex;

    constexpr int kTools = 7;
    const char* kToolName[kTools] = { "Taille -", "Taille +", "Opacite -", "Opacite +", "Pied / Vehicule", "Defaut", "Terminer" };

    float Clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }

    void Path(char* out, size_t n) { snprintf(out, n, "%screstwood_boutons.txt", g_pszStorage ? g_pszStorage : ""); }

    void Reset()
    {
        for (int i = 0; i < S_COUNT; i++) s_pos[i] = { kDef[i].x, kDef[i].y, kDef[i].s };
        s_alpha = 0.75f;
    }

    void Load()
    {
        if (s_loaded) return;
        s_loaded = true;
        Reset();
        char path[512]; Path(path, sizeof path);
        FILE* f = fopen(path, "r");
        if (!f) return;
        char key[24]; float x, y, s;
        while (fscanf(f, "%23s %f %f %f", key, &x, &y, &s) == 4)
        {
            if (!strcmp(key, "alpha")) { s_alpha = Clamp(x, 0.25f, 1.0f); continue; }
            for (int i = 0; i < S_COUNT; i++)
                if (!strcmp(key, kDef[i].key)) s_pos[i] = { Clamp(x, 0.02f, 0.98f), Clamp(y, 0.04f, 0.96f), Clamp(s, 0.06f, 0.28f) };
        }
        fclose(f);
    }

    void Save()
    {
        char path[512]; Path(path, sizeof path);
        FILE* f = fopen(path, "w");
        if (!f) return;
        fprintf(f, "alpha %.3f 0 0\n", s_alpha);
        for (int i = 0; i < S_COUNT; i++) fprintf(f, "%s %.4f %.4f %.4f\n", kDef[i].key, s_pos[i].x, s_pos[i].y, s_pos[i].s);
        fclose(f);
    }

    int SlotOf(int id, bool veh)
    {
        switch (id)
        {
            case WIDGET_ATTACK: return S_ATTACK;
            case WIDGET_ENTER_TARGETING:
            case WIDGET_EXIT_TARGETING: return S_AIM;
            case WIDGET_SPRINT:
            case WIDGET_BUTTON_SPRINT:
            case WIDGET_BUTTON_SWIM: return S_SPRINT;
            case WIDGET_ENTER_CAR: return veh ? S_EXIT : S_ENTER;
            case WIDGET_ACCELERATE: return S_ACCEL;
            case WIDGET_BRAKE: return S_BRAKE;
            case WIDGET_HORN: return S_HORN;
            case WIDGET_NITRO: return S_NITRO;
            case WIDGET_VEHICLE_STEER_LEFT: return S_LEFT;
            case WIDGET_VEHICLE_STEER_RIGHT: return S_RIGHT;
            case WIDGET_VEHICLE_SHOOT_LEFT:
            case WIDGET_VEHICLE_TURRET_LEFT: return S_SHOOT_L;
            case WIDGET_VEHICLE_SHOOT_RIGHT:
            case WIDGET_VEHICLE_TURRET_RIGHT: return S_SHOOT_R;
            case WIDGET_ROCKET:
            case WIDGET_CAR_SHOOT: return S_ROCKET;
            default: return -1;
        }
    }

    bool Fill(int i, float& x, float& y, float& r, float& alpha)
    {
        const ImVec2 ds = ImGui::GetIO().DisplaySize;
        if (i < 0 || ds.x <= 1.0f || ds.y <= 1.0f) return false;
        std::lock_guard<std::recursive_mutex> lock(s_mutex);
        Load();
        x = ds.x * s_pos[i].x; y = ds.y * s_pos[i].y; r = ds.y * s_pos[i].s * 0.5f; alpha = s_alpha;
        return true;
    }

    // barre d'outils en haut, au centre : rectangle du bouton n
    void ToolRect(int n, ImVec2& a, ImVec2& b)
    {
        const ImVec2 ds = ImGui::GetIO().DisplaySize;
        const float w = ds.x * 0.098f, h = ds.y * 0.085f, gap = ds.x * 0.004f;
        const float x0 = (ds.x - (w * kTools + gap * (kTools - 1))) * 0.5f;
        a = ImVec2(x0 + n * (w + gap), ds.y * 0.03f);
        b = ImVec2(a.x + w, a.y + h);
    }

    void Tool(int n)
    {
        Pos& p = s_pos[s_sel];
        switch (n)
        {
            case 0: p.s = Clamp(p.s - 0.01f, 0.06f, 0.28f); break;
            case 1: p.s = Clamp(p.s + 0.01f, 0.06f, 0.28f); break;
            case 2: s_alpha = Clamp(s_alpha - 0.1f, 0.25f, 1.0f); break;
            case 3: s_alpha = Clamp(s_alpha + 0.1f, 0.25f, 1.0f); break;
            case 4: s_page = 1 - s_page; s_sel = s_page == FOOT ? S_ATTACK : S_ACCEL; break;
            case 5: Reset(); break;
            case 6: Save(); s_edit = false; s_drag = -1; break;
        }
    }
}

bool ButtonLayout::Get(int widgetId, bool inVehicle, float& x, float& y, float& r, float& alpha)
{
    return Fill(SlotOf(widgetId, inVehicle), x, y, r, alpha);
}

bool ButtonLayout::GetPassenger(float& x, float& y, float& r, float& alpha) { return Fill(S_PASS, x, y, r, alpha); }

bool ButtonLayout::Editing() { return s_edit.load(); }

void ButtonLayout::ToggleEditor()
{
    std::lock_guard<std::recursive_mutex> lock(s_mutex);
    Load();
    if (s_edit) Save();
    s_drag = -1;
    s_edit = !s_edit;
}

void ButtonLayout::Render(ImGuiRenderer* renderer)
{
    if (!s_edit || !renderer) return;
    std::lock_guard<std::recursive_mutex> lock(s_mutex);
    ImDrawList* dl = ImGui::GetForegroundDrawList();
    if (!dl) return;
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    const float fs = UISettings::fontSize() * 0.55f;
    auto text = [&](float cx, float cy, const char* t) {
        const ImVec2 ts = renderer->calculateTextSize(t, fs);
        renderer->drawText(ImVec2(cx - ts.x * 0.5f, cy - ts.y * 0.5f), ImColor(255, 255, 255, 240), t, true, fs);
    };
    dl->AddRectFilled(ImVec2(0, 0), ds, IM_COL32(0, 0, 0, 120));
    for (int i = 0; i < S_COUNT; i++)
    {
        if (kDef[i].page != s_page) continue;
        float x, y, r, al;
        if (!Fill(i, x, y, r, al)) continue;
        RwTexture* tex = Crestwood_LoadApkTexture(kDef[i].icon);
        if (tex && tex->raster)
            dl->AddImage((ImTextureID)tex->raster, ImVec2(x - r, y - r), ImVec2(x + r, y + r), ImVec2(0, 0), ImVec2(1, 1), IM_COL32(255, 255, 255, (int)(al * 255)));
        dl->AddCircle(ImVec2(x, y), r, i == s_sel ? IM_COL32(80, 160, 255, 255) : IM_COL32(255, 255, 255, 90), 48, i == s_sel ? 5.0f : 2.0f);
        text(x, y + r + fs * 0.5f, kDef[i].label);
    }
    for (int n = 0; n < kTools; n++)
    {
        ImVec2 a, b; ToolRect(n, a, b);
        dl->AddRectFilled(a, b, n == kTools - 1 ? IM_COL32(40, 110, 230, 240) : IM_COL32(20, 25, 35, 230), 12.0f);
        text((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f, kToolName[n]);
    }
    text(ds.x * 0.5f, ds.y * 0.16f, "Glisse un bouton pour le deplacer");
}

bool ButtonLayout::OnTouch(int type, int finger, int x, int y)
{
    if (!s_edit) return false;
    std::lock_guard<std::recursive_mutex> lock(s_mutex);
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    // type : 2 = appui, 3 = deplacement, 1 = relachement
    if (type == 2)
    {
        for (int n = 0; n < kTools; n++)
        {
            ImVec2 a, b; ToolRect(n, a, b);
            if (x >= a.x && x <= b.x && y >= a.y && y <= b.y) { Tool(n); return true; }
        }
        for (int i = 0; i < S_COUNT; i++)
        {
            float bx, by, r, al;
            if (kDef[i].page != s_page || !Fill(i, bx, by, r, al)) continue;
            if (std::hypot(x - bx, y - by) <= r) { s_sel = i; s_drag = finger; break; }
        }
    }
    else if (type == 3 && finger == s_drag && ds.x > 1.0f)
    {
        s_pos[s_sel].x = Clamp(x / ds.x, 0.02f, 0.98f);
        s_pos[s_sel].y = Clamp(y / ds.y, 0.04f, 0.96f);
    }
    else if (type == 1 && finger == s_drag) s_drag = -1;
    return true;   // en mode edition, aucune touche ne va au jeu
}
