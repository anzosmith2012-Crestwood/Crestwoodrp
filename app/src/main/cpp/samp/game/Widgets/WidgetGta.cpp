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
extern UI* pUI;

extern CNetGame *pNetGame;
extern CGame *pGame;

CWidgetGta* m_pWidgets[WidgetIDs::NUM_WIDGETS];

enum eWidgetState {
    STATE_NONE,
    STATE_DISABLED,
};

WidgetIDs GetWidgetTypeFromWidget(CWidgetGta* pWidget)
{
    for (int i = 0; i < NUM_WIDGETS; i++) {
        if (CTouchInterface::m_pWidgets[i] && pWidget == CTouchInterface::m_pWidgets[i]) {
            return static_cast<WidgetIDs>(i);
        }
    }
    return static_cast<WidgetIDs>(-1);
}

void SetWidgetFromId(int idWidget, CWidgetGta* pWidget)
{
    m_pWidgets[idWidget] = pWidget;
}

eWidgetState ProcessFixedWidget(CWidgetGta* pWidget)
{
    WidgetIDs widgetType = GetWidgetTypeFromWidget(pWidget);
    CPlayerPed *pPlayerPed = pGame->FindPlayerPed();
    if(!pPlayerPed) return STATE_NONE;

    switch(widgetType)
    {
        case -1: return STATE_NONE;
            break;

        case WidgetIDs::WIDGET_ATTACK:
            if (pPlayerPed->IsInPassengerDriveByMode()) {
                return STATE_NONE;
            }
            break;

        case WidgetIDs::WIDGET_BUTTON_SPRINT:
        case WidgetIDs::WIDGET_SPRINT:
            if (pPlayerPed->IsInVehicle() || pPlayerPed->IsInJetpackMode()) {
                return STATE_DISABLED;
            }
            break;

        case WidgetIDs::WIDGET_HORN:
        case WidgetIDs::WIDGET_NITRO:
            if (!pPlayerPed->IsInVehicle()) {
                return STATE_DISABLED;
            }
            break;

        case WidgetIDs::WIDGET_VEHICLE_SHOOT_LEFT:
        case WidgetIDs::WIDGET_VEHICLE_SHOOT_RIGHT:
            if (!pPlayerPed->IsInVehicle() || pPlayerPed->IsAPassenger()) {
                return STATE_DISABLED;
            }
            break;

        case WidgetIDs::WIDGET_CAM_TOGGLE:
            return STATE_NONE;
            break;

        case WidgetIDs::WIDGET_ROCKET:
            if (pNetGame) {
                if (!pPlayerPed->IsInVehicle()) {
                    return STATE_DISABLED;
                }
                else {
                    if (!pPlayerPed->GetGtaVehicle()) return STATE_NONE;
                    int model = pPlayerPed->GetGtaVehicle()->m_nModelIndex;
                    if (pPlayerPed->IsAPassenger()) {
                        return STATE_DISABLED;
                    }
                    switch (model) {
                        case 407:
                        case 425:
                        case 432:
                        case 447:
                        case 464:
                        case 465:
                        case 476:
                        case 520: return STATE_NONE;
                        default: return STATE_DISABLED;
                    }
                }
            }
            break;

        case WidgetIDs::WIDGET_DROP_CRANE:
        case WidgetIDs::WIDGET_CRANE_UP:
        case WidgetIDs::WIDGET_CRANE_DOWN:
            if (!pPlayerPed->IsInVehicle()) {
                return STATE_DISABLED;
            }
            break;

        case WidgetIDs::WIDGET_ACCELERATE:
        case WidgetIDs::WIDGET_BRAKE:
            if (!pPlayerPed->IsInVehicle() && !pPlayerPed->IsInJetpackMode()) {
                return STATE_DISABLED;
            }
            break;

        case WidgetIDs::WIDGET_ENTER_CAR:
            if (pNetGame) {
                CVehiclePool* pVehiclePool = pNetGame->GetVehiclePool();
                if (pVehiclePool) {
                    VEHICLEID vehicleId = pVehiclePool->FindNearestToLocalPlayerPed();
                    if (vehicleId == INVALID_VEHICLE_ID) {
                        return STATE_DISABLED;
                    }
                    else {
                        CVehicle* pVehicle = pVehiclePool->GetAt(vehicleId);
                        if (pVehicle) {
                            if (!pPlayerPed->IsInVehicle() && pPlayerPed->IsCrouching() && pVehicle->m_pVehicle->GetDistanceFromLocalPlayerPed() > 10.0f && !pPlayerPed->IsInJetpackMode()) {
                                return STATE_DISABLED;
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
        const char* libs[] = { VER_x32 ? "libGTASA.so" : "libGame.so", "libGame.so", "libGTASA.so" };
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
    if (!pWidget || !g_HudCustomControls.load() || !pNetGame) return false;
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
        case WIDGET_CAM_TOGGLE:   // [v31] bouton "changer de vue" retire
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
        case WIDGET_BUTTON_SWIM:   fx = 0.935f; fy = 0.840f; fs = 0.150f; break;
        case WIDGET_ENTER_CAR:     fx = 0.935f; fy = 0.600f; fs = 0.135f; break;
        case WIDGET_ATTACK:        fx = 0.845f; fy = 0.620f; fs = 0.135f; break;
        default: return;
    }
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    if (!pNetGame || ds.x <= 1.0f || ds.y <= 1.0f) return;
    CRect& r = ((CWidgetGta*)pWidget)->m_RectScreen;
    const float cx = ds.x * fx, cy = ds.y * fy;
    const float hw = (r.right >= r.left ? 0.5f : -0.5f) * ds.y * fs;
    const float hh = (r.bottom >= r.top ? 0.5f : -0.5f) * ds.y * fs;
    r.left = cx - hw; r.right = cx + hw;
    r.top = cy - hh;  r.bottom = cy + hh;
}

// [fix carre blanc] le bouton d'attaque d'origine se dessine en blanc : on dessine nous-memes son icone (EngineButton.cpp).
CRect g_cwAttackRect;
std::atomic<uint32_t> g_cwAttackSeen{0};
const char* Crestwood_AttackIcon() { return Crestwood_ButtonIcon(WIDGET_ATTACK); }

void (*CWidgetRegion__Draw)(void* thiz);
void CWidgetRegion__Draw_hook(void* thiz)
{
    if (Crestwood_IsReplacedWidget(thiz)) return;
    CWidgetRegion__Draw(thiz);
}

void (*CWidgetButton__Draw64)(void* thiz);
void CWidgetButton__Draw64_hook(void* thiz)
{
    if (Crestwood_IsReplacedWidget(thiz)) return;
    Crestwood_LayoutWidget(thiz);
    Crestwood_SkinWidget(thiz);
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
            if (hid >= 0 && hid < NUM_WIDGETS && !s_logged[hid]) { s_logged[hid] = true; Log("CWBTN masque : id=%d", hid); }
            return;
        }
    }
    // [v23v] boutons d'action a pied plus petits (dessin seulement, la zone tactile ne change pas)
    CWidgetGta* w = (CWidgetGta*)thiz;
    bool shrunk = false;
    CRect saved;
    if (pNetGame) {
        switch (Crestwood_WidgetId(thiz)) {
            case WIDGET_ATTACK:
            case WIDGET_SPRINT:
            case WIDGET_BUTTON_SPRINT:
            case WIDGET_BUTTON_CROUCH:
            case WIDGET_BUTTON_DIVE:
            case WIDGET_BUTTON_SWIM:
            case WIDGET_ENTER_CAR:
            case WIDGET_SWAP_WEAPONS: {
                saved = w->m_RectScreen;
                // bouton "sortir du vehicule" plus grand que les boutons a pied
                CPlayerPed* cwPed = pGame ? pGame->FindPlayerPed() : nullptr;
                const float k = (Crestwood_WidgetId(thiz) == WIDGET_ENTER_CAR && cwPed && cwPed->IsInVehicle()) ? 0.85f : 0.62f;
                float cx = (saved.left + saved.right) * 0.5f, cy = (saved.top + saved.bottom) * 0.5f;
                float hw = (saved.right - saved.left) * 0.5f * k, hh = (saved.bottom - saved.top) * 0.5f * k;
                w->m_RectScreen.left = cx - hw; w->m_RectScreen.right = cx + hw;
                w->m_RectScreen.top = cy - hh;  w->m_RectScreen.bottom = cy + hh;
                shrunk = true;
                break;
            }
            default: break;
        }
    }
    if (shrunk && Crestwood_WidgetId(thiz) == WIDGET_ATTACK) {
        g_cwAttackRect = w->m_RectScreen;
        g_cwAttackSeen.store(GetTickCount());
    } else {
        CWidgetButton__Draw64(thiz);
    }
    if (shrunk) w->m_RectScreen = saved;
}

void CWidgetGta::SetEnabled(bool bEnabled) {
    m_bEnabled = bEnabled;
}

bool (*CWidget__IsTouched)(uintptr_t *thiz, CVector2D *pVecOut);
bool CWidget__IsTouched_hook(uintptr_t *thiz, CVector2D *pVecOut) {
    return CWidget__IsTouched(thiz, pVecOut);
}

uintptr_t (*CWidget)(CWidgetButton* thiz, const char* name, uintptr_t* a3, int a4, uintptr_t* a5);
uintptr_t CWidget_hook(CWidgetButton* thiz, const char* name, uintptr_t*  a3, int a4, uintptr_t* a5)
{
    Log("New Widget: \"%s\" 0x%X", name, thiz-g_libGTASA);
    return CWidget(thiz, name, a3, a4, a5);
}

void (*CWidget__SetEnabled)(CWidgetGta* pWidget, bool bEnabled);
void CWidget__SetEnabled_hook(CWidgetGta* pWidget, bool bEnabled)
{
    if (Crestwood_IsReplacedWidget(pWidget)) {
        CWidget__SetEnabled(pWidget, false);
        pWidget->m_bEnabled = false;
        return;
    }
    WidgetIDs widgetType = GetWidgetTypeFromWidget(pWidget);

    if(widgetType == WidgetIDs::WIDGET_CAM_TOGGLE) {   // [v31] bouton "changer de vue" : toujours masque
        CWidget__SetEnabled(pWidget, false);
        pWidget->m_bEnabled = false;
        return;
    }

    if(pNetGame)
    {
        switch(ProcessFixedWidget(pWidget))
        {
            case STATE_NONE: break;
            case STATE_DISABLED:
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
    WidgetIDs widgetType = GetWidgetTypeFromWidget(thiz);

    if(widgetType == WidgetIDs::WIDGET_CAM_TOGGLE) {   // [v31] masque
        thiz->m_bEnabled = false;
        return;
    }

    if(pNetGame)
    {
        switch(ProcessFixedWidget(thiz))
        {
            case STATE_NONE: break;
            case STATE_DISABLED: return;
        }
    }
    CWidgetButton__Update(thiz);
    Crestwood_LayoutWidget(thiz);
    Crestwood_SkinWidget(thiz);   // [v15] icones Crestwood
}

eWidgetState ProcessFixedWidgetFromId(int iWidgetId)
{
    CPlayerPed *pPlayerPed = pGame->FindPlayerPed();
    if(!pPlayerPed || !pPlayerPed->m_pPed) return STATE_NONE;

    switch(iWidgetId)
    {
        case WIDGET_CAM_TOGGLE:
            return STATE_NONE;
            break;

        case WIDGET_VEHICLE_STEER_LEFT:
            if(!pPlayerPed->IsInVehicle() || pPlayerPed->IsAPassenger() || pPlayerPed->IsInJetpackMode())
                return STATE_DISABLED;
            break;
        case WIDGET_VEHICLE_STEER_RIGHT:
            if(!pPlayerPed->IsInVehicle() || pPlayerPed->IsAPassenger() || pPlayerPed->IsInJetpackMode())
                return STATE_DISABLED;
            break;
        case WIDGET_PED_MOVE:
            if(pPlayerPed->IsInVehicle())
            {
                return STATE_DISABLED;
            }
            break;
        case WIDGET_VEHICLE_STEER_ANALOG:
            if(!pPlayerPed->IsInVehicle() &&
               !pPlayerPed->IsInJetpackMode())
            {
                return STATE_DISABLED;
            }
            break;
        default:
            return STATE_NONE;
            break;
    }
    return STATE_NONE;
}

int (*CTouchInterface__IsTouched)(int iWidgetId, CVector2D *pVecOut, int nFrameCount);
int CTouchInterface__IsTouched_hook(int iWidgetId, CVector2D *pVecOut, int nFrameCount)
{
    if(iWidgetId == WIDGET_CAM_TOGGLE) {   // [v31] masque
        return 0;
    }
    // [Crestwood] carte / radar / menu natifs : jamais touches (plus de menu GTA San Andreas)
    if (pNetGame && (iWidgetId == WIDGET_MAP || iWidgetId == WIDGET_RADAR || iWidgetId == WIDGET_MENU)) return 0;

    if(pNetGame)
    {
        switch(ProcessFixedWidgetFromId(iWidgetId))
        {
            case STATE_NONE: break;
            case STATE_DISABLED:
                nFrameCount = 0;
                break;
        }
    }
    return CTouchInterface__IsTouched(iWidgetId, pVecOut, nFrameCount);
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
    CHook::InlineHook("_ZN7CWidget6UpdateEv", &CWidgetButton__Update_hook, &CWidgetButton__Update);
    CHook::InlineHook("_ZN13CWidgetButton4DrawEv", &CWidgetButton__Draw64_hook, &CWidgetButton__Draw64);   // [v15] icones
    CHook::InlineHook("_ZN7CWidget10SetEnabledEb", &CWidget__SetEnabled_hook, &CWidget__SetEnabled);
    CHook::InlineHook("_ZN15CTouchInterface9IsTouchedENS_9WidgetIDsEP9CVector2Di", &CTouchInterface__IsTouched_hook,
                      &CTouchInterface__IsTouched);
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
