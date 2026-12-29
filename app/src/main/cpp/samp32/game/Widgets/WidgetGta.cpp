#include <atomic>
//
// Created by x1y2z on 03.02.2023.
//

#include "WidgetGta.h"
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "vendor/armhook/patch.h"
#include "WidgetRegionLook.h"
#include "TouchInterface.h"
#include "WidgetButton.h"
#include "game/Entity/CVehicleGTA.h"
#include "../../gui/gui.h"

extern CNetGame *pNetGame;
extern CGame *pGame;

CWidgetGta* m_pWidgets[WidgetIDs::NUM_WIDGETS];

enum eWidgetState {
    STATE_NONE,
    STATE_FIXED
};

WidgetIDs GetWidgetTypeFromWidget(CWidgetGta* pWidget)
{
    if(pWidget)
    {
        if(m_pWidgets[WidgetIDs::WIDGET_ATTACK] && pWidget == m_pWidgets[WidgetIDs::WIDGET_ATTACK]) return WidgetIDs::WIDGET_ATTACK;
        if(m_pWidgets[WidgetIDs::WIDGET_SPRINT] && pWidget == m_pWidgets[WidgetIDs::WIDGET_SPRINT]) return WidgetIDs::WIDGET_SPRINT;
        if(m_pWidgets[WidgetIDs::WIDGET_ACCELERATE] && pWidget == m_pWidgets[WidgetIDs::WIDGET_ACCELERATE]) return WidgetIDs::WIDGET_ACCELERATE;
        if(m_pWidgets[WidgetIDs::WIDGET_ENTER_CAR] && pWidget == m_pWidgets[WidgetIDs::WIDGET_ENTER_CAR]) return WidgetIDs::WIDGET_ENTER_CAR;
        if(m_pWidgets[WidgetIDs::WIDGET_BRAKE] && pWidget == m_pWidgets[WidgetIDs::WIDGET_BRAKE]) return WidgetIDs::WIDGET_BRAKE;
    }

    return static_cast<WidgetIDs>(-1);
}

void SetWidgetFromId(int idWidget, CWidgetGta* pWidget)
{
    m_pWidgets[idWidget] = pWidget;
}

void SetWidgetFromName(const char* name, CWidgetGta* pWidget)
{
    if(!strcmp("accelerate", name)) SetWidgetFromId(WidgetIDs::WIDGET_ACCELERATE, pWidget);
    if(!strcmp("hud_car", name)) SetWidgetFromId(WidgetIDs::WIDGET_ENTER_CAR, pWidget);
    if(!strcmp("brake", name)) SetWidgetFromId(WidgetIDs::WIDGET_BRAKE, pWidget);
}

eWidgetState ProcessFixedWidget(CWidgetGta* pWidget)
{
    WidgetIDs widgetType = GetWidgetTypeFromWidget(pWidget);

    CPlayerPed *pPlayerPed = pGame->FindPlayerPed();
    switch(widgetType)
    {
        case -1:
            return STATE_NONE;
        case WidgetIDs::WIDGET_ATTACK:
        case WidgetIDs::WIDGET_SPRINT:
            if(pPlayerPed->IsInVehicle() ||
               pPlayerPed->IsInJetpackMode())
            {
                return STATE_FIXED;
            }
            break;
        case WidgetIDs::WIDGET_ACCELERATE:
        case WidgetIDs::WIDGET_BRAKE:
            if(!pPlayerPed->IsInVehicle() &&
               !pPlayerPed->IsInJetpackMode())
            {
                return STATE_FIXED;
            }
            break;
        case WidgetIDs::WIDGET_ENTER_CAR:
            if(pPlayerPed->IsInJetpackMode()) return STATE_NONE;

            if(pNetGame)
            {
                CVehiclePool *pVehiclePool = pNetGame->GetVehiclePool();
                if(pVehiclePool)
                {
                    VEHICLEID vehicleId = pVehiclePool->FindNearestToLocalPlayerPed();
                    if(vehicleId == INVALID_VEHICLE_ID) return STATE_FIXED;

                    if(vehicleId != INVALID_VEHICLE_ID)
                    {
                        CVehicle *pVehicle = pVehiclePool->GetAt(vehicleId);
                        if(pVehicle)
                        {
                            if(!pPlayerPed->IsInVehicle() &&
                               pVehicle->m_pVehicle->GetDistanceFromLocalPlayerPed() > 10.0f)
                            {
                                return STATE_FIXED;
                            }
                        }
                    }
                }
            }
            break;
    }

    return STATE_NONE;
}


// ---------------------------------------------------------------------------
// [Crestwood] Controles tactiles v2 : quand le HUD HTML active ses propres controles
// (setVehicleControl id 20 -> g_HudCustomControls), les boutons tactiles natifs de
// San Andreas (joystick, tir, visee, sprint, saut, conduite...) sont masques ET
// desactives : ils ne sont plus dessines et ne reagissent plus au toucher.
// La camera (WIDGET_LOOK / SHOOT_LOOK) et WIDGET_CAM_TOGGLE restent natifs.
// ---------------------------------------------------------------------------
#include <atomic>
#include <dlfcn.h>
extern std::atomic<bool> g_HudCustomControls;

static CWidgetGta** Crestwood_WidgetArray()
{
    static CWidgetGta** s_arr = nullptr;
    static bool s_tried = false;
    if (!s_tried) {
        s_tried = true;
        const char* libs[] = { "libGTASA.so" };
        for (const char* name : libs) {
            void* h = dlopen(name, RTLD_NOLOAD | RTLD_LAZY);
            if (!h) continue;
            s_arr = (CWidgetGta**)dlsym(h, "_ZN15CTouchInterface10m_pWidgetsE");
            if (s_arr) break;
        }
    }
    return s_arr;
}

static int Crestwood_WidgetId(const void* pWidget)
{
    CWidgetGta** arr = Crestwood_WidgetArray();
    if (!arr || !pWidget) return -1;
    for (int i = 0; i < NUM_WIDGETS; i++) {
        if (arr[i] == pWidget) return i;
    }
    return -1;
}

// [Crestwood] direction choisie dans les parametres : false = fleches natives, true = joystick du HUD
std::atomic<bool> g_cwSteerAnalog{false};

// Le bouton nitro n'est montre que si le vehicule conduit a un nitro (composants 1008 a 1010).
static bool Crestwood_VehicleHasNitro()
{
    CPlayerPed* ped = pGame ? pGame->FindPlayerPed() : nullptr;
    if (!ped || !ped->IsInVehicle()) return false;
    auto* veh = ped->GetGtaVehicle();
    if (!veh) return false;
    if (veh->m_nNitroBoosts > 0) return true;
    for (int i = 0; i < 15; i++) {
        const int up = veh->m_anUpgrades[i];
        if (up >= 1008 && up <= 1010) return true;
    }
    return false;
}

bool Crestwood_IsReplacedWidget(const void* pWidget)
{
    if (pWidget && pNetGame) {
        const int cid = Crestwood_WidgetId(pWidget);
        if (cid == WIDGET_NITRO && !Crestwood_VehicleHasNitro()) return true;
        if (g_cwSteerAnalog.load() &&
            (cid == WIDGET_VEHICLE_STEER_LEFT || cid == WIDGET_VEHICLE_STEER_RIGHT || cid == WIDGET_VEHICLE_STEER_ANALOG)) return true;
    }
    // saut et accroupi retires (double appui sur course / joystick)
    if (pWidget && pNetGame) {
        const int hid = Crestwood_WidgetId(pWidget);
        if (hid == WIDGET_BUTTON_CROUCH || hid == WIDGET_BUTTON_DIVE) return true;
    }
    // frein a main retire de l'ecran
    if (pWidget && pNetGame && Crestwood_WidgetId(pWidget) == WIDGET_HANDBRAKE) return true;
    if (!pWidget || !pNetGame) return false;
    switch (Crestwood_WidgetId(pWidget)) {
        // a pied
        case WIDGET_PED_MOVE:
        case WIDGET_THUMB_CIRCLE:
        case WIDGET_SPRINT:
        case WIDGET_BUTTON_SPRINT:
        case WIDGET_BUTTON_CROUCH:
        case WIDGET_BUTTON_DIVE:
        case WIDGET_BUTTON_SWIM:
        case WIDGET_ENTER_CAR:
        // armes
        case WIDGET_ATTACK:
        case WIDGET_ENTER_TARGETING:
        case WIDGET_EXIT_TARGETING:
        case WIDGET_SWAP_WEAPONS:
        case WIDGET_VC_SHOOT:
        case WIDGET_VC_SHOOT_ALT:
        // vehicule
        case WIDGET_ACCELERATE:
        case WIDGET_BRAKE:
        case WIDGET_HANDBRAKE:
        case WIDGET_VEHICLE_STEER_LEFT:
        case WIDGET_VEHICLE_STEER_RIGHT:
        case WIDGET_VEHICLE_STEER_ANALOG:
        case WIDGET_HORN:
        case WIDGET_NITRO:
        case WIDGET_CAR_SHOOT:
        case WIDGET_VEHICLE_SHOOT_LEFT:
        case WIDGET_VEHICLE_SHOOT_RIGHT:
        case WIDGET_HYDRAULICS:
        case WIDGET_AUTO_HYDRAULICS:
            return true;
        default:
            return false;
    }
}

// ---------------------------------------------------------------------------
// [v15] Icones Crestwood des boutons natifs (assets/models/buttons/*.png, styles fournis par Anzo) :
// voiture (entrer), poing / balle (attaque selon l'arme), basket (sprint), saut, accroupi.
// Les textures d'origine sont gardees et remises si l'option "Boutons Crestwood" est coupee.
// ---------------------------------------------------------------------------
RwTexture* Crestwood_LoadApkTexture(const char* path);
std::atomic<bool> g_cwCustomButtons{true};   // Icônes Crestwood activées par défaut sur 32 et 64 bits
static RwTexture* s_cwOrigTex[NUM_WIDGETS];
static bool s_cwOrigSaved[NUM_WIDGETS];

static const char* Crestwood_ButtonIcon(int id)
{
    // [v42] nouvelle planche de boutons Crestwood (assets/models/buttons/*.webp, 256x256, fond transparent)
    switch (id) {
        case WIDGET_ENTER_CAR: {
            CPlayerPed* p = pGame ? pGame->FindPlayerPed() : nullptr;
            return (p && p->IsInVehicle()) ? "models/buttons/car_exit.webp" : "models/buttons/car.webp";
        }
        case WIDGET_ATTACK: {
            CPlayerPed* ped = pGame ? pGame->FindPlayerPed() : nullptr;
            const int w = ped ? (int)ped->GetCurrentWeapon() : 0;
            return (w >= 22 && w <= 38) ? "models/buttons/bullet.webp" : "models/buttons/fist.webp";
        }
        case WIDGET_BUTTON_SPRINT:
        case WIDGET_BUTTON_SWIM: return "models/buttons/sprint.webp";
        case WIDGET_ENTER_TARGETING:
        case WIDGET_EXIT_TARGETING: return "models/buttons/aim.webp";
        case WIDGET_BUTTON_CROUCH: return "models/buttons/crouch.webp";
        case WIDGET_BUTTON_DIVE: return "models/buttons/jump.png";
        case WIDGET_ACCELERATE: return "models/buttons/accel.webp";
        case WIDGET_BRAKE: return "models/buttons/brake.webp";
        case WIDGET_HORN: return "models/buttons/horn.webp";
        case WIDGET_HANDBRAKE: return "models/buttons/handbrake.webp";
        case WIDGET_VEHICLE_STEER_LEFT: return "models/buttons/left.webp";
        case WIDGET_VEHICLE_STEER_RIGHT: return "models/buttons/right.webp";
        case WIDGET_CAM_TOGGLE: return "models/buttons/camera.webp";
        case WIDGET_NITRO: return "models/buttons/nitro.webp";
        case WIDGET_CAR_SHOOT: return "models/buttons/shoot.webp";
        case WIDGET_VEHICLE_SHOOT_LEFT: return "models/buttons/shoot_left.webp";
        case WIDGET_VEHICLE_SHOOT_RIGHT: return "models/buttons/shoot_right.webp";
        default: return nullptr;
    }
}

void Crestwood_SkinWidget(void* pWidget)
{
    if (!pWidget) return;
    const int id = Crestwood_WidgetId(pWidget);
    if (id < 0 || id >= NUM_WIDGETS) return;
    const char* icon = Crestwood_ButtonIcon(id);
    if (!icon) return;
    CWidgetGta* w = (CWidgetGta*)pWidget;
    RwTexture* tex = Crestwood_LoadApkTexture(icon);
    if (!tex) return;
    if (w->m_Sprite.m_pTexture == tex) return;
    if (!s_cwOrigSaved[id]) { s_cwOrigTex[id] = w->m_Sprite.m_pTexture; s_cwOrigSaved[id] = true; }
    w->m_Sprite.m_pTexture = tex;
}

// [Crestwood] rangement des boutons de conduite (fractions de l'ecran : centre x, centre y, cote / hauteur)
static void Crestwood_LayoutWidget(void* pWidget)
{
    float fx, fy, fs;
    switch (Crestwood_WidgetId(pWidget)) {
        // conduite : direction a gauche (au-dessus des jauges), pedales a droite
        case WIDGET_VEHICLE_STEER_LEFT:  fx = 0.085f; fy = 0.720f; fs = 0.130f; break;
        case WIDGET_VEHICLE_STEER_RIGHT: fx = 0.180f; fy = 0.720f; fs = 0.130f; break;
        case WIDGET_ACCELERATE: fx = 0.930f; fy = 0.820f; fs = 0.140f; break;
        case WIDGET_BRAKE:      fx = 0.840f; fy = 0.840f; fs = 0.120f; break;
        case WIDGET_HORN:       fx = 0.840f; fy = 0.660f; fs = 0.090f; break;
        // a pied
        case WIDGET_SPRINT:
        case WIDGET_BUTTON_SPRINT:
        case WIDGET_BUTTON_SWIM:   fx = 0.935f; fy = 0.840f; fs = 0.095f; break;
        case WIDGET_ENTER_CAR:     fx = 0.935f; fy = 0.600f; fs = (pGame && pGame->FindPlayerPed() && pGame->FindPlayerPed()->IsInVehicle()) ? 0.115f : 0.086f; break;
        case WIDGET_ATTACK:        fx = 0.845f; fy = 0.620f; fs = 0.086f; break;
        // [HUD v2] bouton vue camera : en bas a gauche, au-dessus du coeur
        case WIDGET_CAM_TOGGLE:    fx = 0.932f; fy = 0.278f; fs = 0.095f; break;
        default: return;
    }
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    if (!pNetGame || ds.x <= 1.0f || ds.y <= 1.0f) return;
    CRect& r = ((CWidgetGta*)pWidget)->m_RectScreen;
    // [HUD v3] camera : meme colonne que les boutons de droite, sous l'argent et l'arme
    const bool cam = Crestwood_WidgetId(pWidget) == WIDGET_CAM_TOGGLE;
    const float cx = cam ? ds.x - ds.y * (130.0f / 1080.0f) : ds.x * fx, cy = ds.y * fy;
    const float hw = (r.right >= r.left ? 0.5f : -0.5f) * ds.y * fs;
    const float hh = (r.bottom >= r.top ? 0.5f : -0.5f) * ds.y * fs;
    r.left = cx - hw; r.right = cx + hw;
    r.top = cy - hh;  r.bottom = cy + hh;
}

void (*CWidgetRegion__Draw)(void* thiz);
void CWidgetRegion__Draw_hook(void* thiz)
{
    if (Crestwood_IsReplacedWidget(thiz)) return;
    CWidgetRegion__Draw(thiz);
}

void (*CWidgetButton__Draw32)(void* thiz);
void CWidgetButton__Draw32_hook(void* thiz)
{
    if (Crestwood_IsReplacedWidget(thiz)) return;
    Crestwood_LayoutWidget(thiz);
    Crestwood_SkinWidget(thiz);   // [v15] icones Crestwood
    // icone pas encore chargee : ne rien dessiner plutot que le sprite blanc d'origine
    {
        const int iid = Crestwood_WidgetId(thiz);
        const char* icon = (pNetGame && iid >= 0 && iid < NUM_WIDGETS) ? Crestwood_ButtonIcon(iid) : nullptr;
        if (icon && !Crestwood_LoadApkTexture(icon)) return;
    }
    // a pied : seuls les boutons qui ont une icone Crestwood sont dessines (plus de carre blanc)
    if (pNetGame) {
        const int hid = Crestwood_WidgetId(thiz);
        CPlayerPed* p = pGame ? pGame->FindPlayerPed() : nullptr;
        // a pied ET en vehicule (plus de carre blanc ni d'icones de tir sur le scooter)
        if (p && hid != WIDGET_VEHICLE_STEER_ANALOG && (hid < 0 || !Crestwood_ButtonIcon(hid))) {
            static bool s_logged[NUM_WIDGETS];
            if (hid >= 0 && hid < NUM_WIDGETS && !s_logged[hid]) { s_logged[hid] = true; FLog("CWBTN masque : id=%d", hid); }
            return;
        }
    }
    CWidgetButton__Draw32(thiz);
}

void CWidgetGta::SetEnabled(bool bEnabled) {
    m_bEnabled = bEnabled;
}

bool (*CWidget__IsTouched)(uintptr_t *thiz, CVector2D *pVecOut);
bool CWidget__IsTouched_hook(uintptr_t *thiz, CVector2D *pVecOut) {
//    if(*thiz == CWidgetGta::pWidgets[WIDGET_POSITION_HORN]) {
//        return true;
//    }
//    if(!CHUD::bIsShow)
//        return false;


    return CWidget__IsTouched(thiz, pVecOut);
}

uintptr_t (*CWidget)(CWidgetButton* thiz, const char* name, uintptr_t* a3, int a4, uintptr_t* a5);
uintptr_t CWidget_hook(CWidgetButton* thiz, const char* name, uintptr_t*  a3, int a4, uintptr_t* a5)
{
    FLog("New Widget: \"%s\" 0x%X", name, thiz-g_libGTASA);

    SetWidgetFromName(name, thiz);
    return CWidget(thiz, name, a3, a4, a5);
}

void (*CWidget__SetEnabled)(CWidgetGta* pWidget, bool bEnabled);
void CWidget__SetEnabled_hook(CWidgetGta* pWidget, bool bEnabled)
{
    if (Crestwood_IsReplacedWidget(pWidget)) {   // [v31] bouton vue camera toujours masque
        CWidget__SetEnabled(pWidget, false);
        pWidget->m_bEnabled = false;
        return;
    }
    if(pNetGame)
    {
        switch(ProcessFixedWidget(pWidget))
        {
            case STATE_NONE: break;
            case STATE_FIXED:
                bEnabled = false;
                break;
        }
    }

    CWidget__SetEnabled(pWidget, bEnabled);
}

void (*CWidgetButton__Update)(CWidgetButton* thiz);
void CWidgetButton__Update_hook(CWidgetButton* thiz) {
    if (Crestwood_IsReplacedWidget(thiz)) {
        ((CWidgetGta*)thiz)->m_bEnabled = false;
        return;
    }
    if(pNetGame)
    {
        switch(ProcessFixedWidget(thiz))
        {
            case STATE_NONE: break;
            case STATE_FIXED: return;
        }
    }

    CWidgetButton__Update(thiz);
    Crestwood_LayoutWidget(thiz);
    Crestwood_SkinWidget(thiz);   // [v15] icones Crestwood
}

// [Crestwood] Toucher la minimap / la carte ouvrait le menu natif de GTA San Andreas (carte, pause) : desactive.
// Le widget natif de la carte ne repond plus jamais au toucher (le HUD HTML a sa propre minimap).
bool CWidgetMap__IsTouched_hook(void* thiz, CVector2D* pVecOut)
{
    return false;
}

void CWidgetGta::InjectHooks() {
    CHook::Redirect("_ZN10CWidgetMap9IsTouchedEP9CVector2D", &CWidgetMap__IsTouched_hook);   // [Crestwood] plus de menu GTA natif
    CHook::InlineHook("_ZN13CWidgetRegion4DrawEv", &CWidgetRegion__Draw_hook, &CWidgetRegion__Draw);
    CHook::InlineHook("_ZN13CWidgetButton4DrawEv", &CWidgetButton__Draw32_hook, &CWidgetButton__Draw32);
    CHook::InstallPLT(g_libGTASA + (VER_x32 ? 0x00671424 : 0x842408), &CWidgetButton__Update_hook, &CWidgetButton__Update);
    CHook::InlineHook("_ZN13CWidgetButtonC2EPKcRK14WidgetPositionjj10HIDMapping", &CWidget_hook, &CWidget);
    CHook::InlineHook("_ZN7CWidget10SetEnabledEb", &CWidget__SetEnabled_hook, &CWidget__SetEnabled);
}

void CWidgetGta::SetTexture(const char *name) {
    m_Sprite.m_pTexture = CUtil::LoadTextureFromDB("mobile", name);
}

bool CWidgetGta::IsReleased(CVector2D *pVecOut) {
    return CHook::CallFunction<bool>(g_libGTASA + (VER_x32 ? 0x002B3484 + 1 : 0x372794), this, pVecOut);
}

bool CWidgetGta::IsTouched(CVector2D *pVecOut) {
    return CHook::CallFunction<bool>(g_libGTASA + (VER_x32 ? 0x002B3324 + 1 : 0x3725D0), this, pVecOut);
}


