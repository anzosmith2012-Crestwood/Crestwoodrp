// [Crestwood] Voir CwAnim.h
#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <cstdint>
#include <string>
#include <vector>
#include <set>
#include <mutex>
#include <chrono>
#include <cmath>
#include <dlfcn.h>
#include <strings.h>
#include <cctype>
#include <functional>
#include <android/log.h>

#include <map>
#include "../main.h"
#include "game.h"
#include "../net/netgame.h"
#include "playerped.h"
#include "scripting.h"
#include "RW/rwcore.h"
#include "RW/stream.h"
#include "../vendor/armhook/patch.h"
#include "CwAnim.h"
#include "CwAnimTable.h"
#include "CwPoseTable.h"
#include "Animation/AnimBlendFrameData.h"

extern CGame* pGame;
extern CNetGame* pNetGame;

#define CWA_TAG "CwAnim"
#define CWA_LOG(...) __android_log_print(ANDROID_LOG_INFO, CWA_TAG, __VA_ARGS__)

namespace {

std::mutex g_mtx;
std::string g_dir;
std::set<std::string> g_loaded;   // fichiers .ifp deja charges dans le moteur
std::set<std::string> g_failed;   // fichiers en echec (on n'insiste pas : evite les boucles / plantages)

typedef void  (*LoadAnimFile_t)(RwStream*, bool, const char (*)[32]);
typedef void* (*GetAnimationBlock_t)(const char*);
LoadAnimFile_t      s_LoadAnimFile = nullptr;
GetAnimationBlock_t s_GetBlock = nullptr;
bool                s_resolved = false;

bool Resolve()
{
    if (s_resolved) return s_LoadAnimFile && s_GetBlock;
    s_resolved = true;
    void* h = CHook::lib ? CHook::lib : dlopen("libGTASA.so", RTLD_NOLOAD | RTLD_NOW);
    if (!h) { CWA_LOG("libGTASA introuvable"); return false; }
    s_LoadAnimFile = (LoadAnimFile_t)dlsym(h, "_ZN12CAnimManager12LoadAnimFileEP8RwStreambPA32_Kc");
    s_GetBlock     = (GetAnimationBlock_t)dlsym(h, "_ZN12CAnimManager17GetAnimationBlockEPKc");
    CWA_LOG("symboles moteur : LoadAnimFile=%p GetAnimationBlock=%p", (void*)s_LoadAnimFile, (void*)s_GetBlock);
    return s_LoadAnimFile && s_GetBlock;
}

// nom de bloc unique, 15 caracteres max (MAX_ANIM_BLOCK_NAME = 16)
std::string BlockName(const std::string& file)
{
    std::string n = "cw_";
    for (char c : file) { if (n.size() >= 15) break; n += (char)tolower((unsigned char)c); }
    return n;
}

bool ReadAll(const std::string& path, std::vector<uint8_t>& out)
{
    out.clear();
    FILE* f = fopen(path.c_str(), "rb");
    if (!f) return false;
    fseek(f, 0, SEEK_END);
    long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (n < 40 || n > 16L * 1024 * 1024) { fclose(f); return false; }
    out.resize((size_t)n);
    bool ok = fread(out.data(), 1, out.size(), f) == out.size();
    fclose(f);
    return ok;
}

// Charge assets/animifps/<file>.ifp dans le moteur (thread du jeu uniquement). Renvoie le nom de bloc.
bool EnsureIfp(const std::string& file, std::string& block)
{
    block = BlockName(file);
    if (g_loaded.count(file)) return true;
    if (g_failed.count(file)) return false;
    if (!Resolve()) { g_failed.insert(file); return false; }

    // deja enregistre par le moteur (ne devrait pas arriver) : on ne recharge pas
    if (s_GetBlock(block.c_str())) { g_loaded.insert(file); return true; }

    std::string dir;
    { std::lock_guard<std::mutex> l(g_mtx); dir = g_dir; }
    if (dir.empty()) { CWA_LOG("dossier des .ifp non defini"); return false; }

    std::vector<uint8_t> d;
    if (!ReadAll(dir + "/" + file + ".ifp", d)) { CWA_LOG("%s.ifp illisible", file.c_str()); g_failed.insert(file); return false; }

    // en-tete ANP3 / ANP2 : 'ANP3' | taille | nom du bloc (24) | nb d'animations
    if (memcmp(d.data(), "ANP3", 4) != 0 && memcmp(d.data(), "ANP2", 4) != 0) { CWA_LOG("%s.ifp : format non pris en charge", file.c_str()); g_failed.insert(file); return false; }
    uint32_t sz = 0; memcpy(&sz, d.data() + 4, 4);
    if ((size_t)sz + 8 > d.size()) { CWA_LOG("%s.ifp : taille incoherente", file.c_str()); g_failed.insert(file); return false; }
    d.resize((size_t)sz + 8);                       // octets en trop apres le bloc (ex. fortnite3.ifp)
    memset(d.data() + 8, 0, 24);                    // on remplace le nom interne par un nom unique
    memcpy(d.data() + 8, block.c_str(), block.size());

    RwMemory mem{};
    mem.start = d.data();
    mem.length = (RwUInt32)d.size();
    RwStream* st = RwStreamOpen(rwSTREAMMEMORY, rwSTREAMREAD, &mem);
    if (!st) { CWA_LOG("%s.ifp : flux memoire impossible", file.c_str()); g_failed.insert(file); return false; }
    s_LoadAnimFile(st, false, nullptr);
    RwStreamClose(st, nullptr);

    if (!s_GetBlock(block.c_str())) { CWA_LOG("%s.ifp : bloc %s non enregistre", file.c_str(), block.c_str()); g_failed.insert(file); return false; }
    g_loaded.insert(file);
    CWA_LOG("%s.ifp charge (bloc %s)", file.c_str(), block.c_str());
    return true;
}

// ---------------------------------------------------------------------------
// Animations avec objet (camera, bouquet, bouteille, mallette, planchette, micro...).
// Memes donnees que server/GmLurion/include/animsys.inc : animation CARRY/crry_prtial figee + objet attache au slot 9.
// L'objet est local au joueur (non synchronise aux autres joueurs, comme les .ifp perso).
// ---------------------------------------------------------------------------
struct CwPropDef { const char* key; uint32_t model; uint32_t bone; float px, py, pz, rx, ry, rz, sc; };
static const CwPropDef g_CwProps[] = {
    {"garrafa",   1544, 6,  0.07f,  0.03f,  0.05f,    0.0f, -180.0f,   0.0f, 0.9f},
    {"buque",      325, 6,  0.03f,  0.07f, -0.06f, -180.0f,    3.6f, -18.0f, 0.9f},
    {"camera",     367, 5, -0.04f,  0.08f, -0.31f,  -10.8f,   54.0f,   0.0f, 1.0f},
    {"prancheta", 1933, 6,  0.08f,  0.05f,  0.02f,   82.8f, -180.0f,   0.0f, 1.0f},
    {"maleta",    1937, 6,  0.23f, -0.02f,  0.03f,   25.2f, -108.0f,   0.0f, 0.7f},
    {"anotar",    1933, 6,  0.13f,  0.03f, -0.02f,   61.2f,  126.0f,  75.6f, 0.7f},
    {"microfone", 1442, 6,  0.07f,  0.03f, -0.05f, -169.2f,    7.2f,  21.6f, 1.0f},
};
static const int g_CwPropCount = sizeof(g_CwProps) / sizeof(g_CwProps[0]);
static const int CW_PROP_SLOT = 9;

// Bloc d'animation du jeu (pas un .ifp perso) : il doit etre en memoire avant apply_animation.
void EnsureGameBlock(const char* lib)
{
    if (!pGame || !lib || !lib[0]) return;
    if (pGame->IsAnimationLoaded(lib)) return;
    pGame->RequestAnimation(lib);
    pGame->LoadRequestedModels();
}

// ---------------------------------------------------------------------------
// Poses par rotation d os : reappliquees apres chaque animation (sinon le moteur les ecrase).
// ---------------------------------------------------------------------------
typedef AnimBlendFrameData* (*FindBone_t)(RpClump*, uint32_t);
typedef void (*EulerToQuat_t)(float*, float*);
// poses actives par joueur (-1 = joueur local), thread du jeu uniquement
struct CwPoseState { const CwPoseDef* def; CPedGTA* ped; std::chrono::steady_clock::time_point start; };
std::map<int, CwPoseState> g_poses;

bool NetReady() { return pNetGame && pNetGame->GetGameState() == GAMESTATE_CONNECTED; }

CPlayerPed* PedOf(int id)
{
    if (id < 0) return pGame ? pGame->FindPlayerPed() : nullptr;
    if (!NetReady() || id >= MAX_PLAYERS || !pNetGame->GetPlayerPool()->GetSlotState(id)) return nullptr;
    CRemotePlayer* p = pNetGame->GetPlayerPool()->GetAt(id);
    return p ? p->GetPlayerPed() : nullptr;
}

void SendCwa(const std::string& key)
{
    if (NetReady()) pNetGame->SendChatCommand(("/cwa " + key).c_str());
}

void ApplyOnePose(CPlayerPed* ped, const CwPoseState& st)
{
    const CwPoseDef* g_pose = st.def;
    if (!ped->m_pPed->m_pRwClump) return;

    static FindBone_t s_findBone = nullptr;
    static EulerToQuat_t s_eulerToQuat = nullptr;
    if (!s_findBone || !s_eulerToQuat)
    {
        void* h = CHook::lib ? CHook::lib : dlopen("libGTASA.so", RTLD_NOLOAD | RTLD_NOW);
        if (h)
        {
            s_findBone = (FindBone_t)dlsym(h, "_Z24RpAnimBlendClumpFindBoneP7RpClumpj");
            s_eulerToQuat = (EulerToQuat_t)dlsym(h, "_ZN10BoneNode_c11EulerToQuatEP5RwV3dP6RtQuat");
        }
        if (!s_findBone || !s_eulerToQuat) { CWA_LOG("poses : symboles moteur introuvables"); return; }
    }

    // transition de 500 ms, comme le pack d origine
    float t = std::chrono::duration<float>(std::chrono::steady_clock::now() - st.start).count() / 0.5f;
    if (t > 1.0f) t = 1.0f;

    for (int i = 0; i < g_pose->count; i++)
    {
        const CwBoneRot& b = g_pose->bones[i];
        AnimBlendFrameData* frame = s_findBone(ped->m_pPed->m_pRwClump, b.bone);
        if (!frame || !frame->m_pIFrame) continue;

        float angles[3] = { b.yaw, b.roll, b.pitch };   // meme ordre que MTA
        float target[4];                                // x, y, z, w
        s_eulerToQuat(angles, target);

        float* q = reinterpret_cast<float*>(&frame->m_pIFrame->orientation);
        float dot = q[0]*target[0] + q[1]*target[1] + q[2]*target[2] + q[3]*target[3];
        float sign = dot < 0.0f ? -1.0f : 1.0f;
        float len = 0.0f;
        for (int k = 0; k < 4; k++) { q[k] += (target[k] * sign - q[k]) * t; len += q[k] * q[k]; }
        if (len > 0.0f) { len = sqrtf(len); for (int k = 0; k < 4; k++) q[k] /= len; }
    }
    ped->m_pPed->m_bDontUpdateHierarchy = false;
    ped->m_pPed->UpdateRpHAnim();
}

void ApplyPose()
{
    for (auto it = g_poses.begin(); it != g_poses.end(); )
    {
        CPlayerPed* ped = PedOf(it->first);
        if (!ped || !ped->m_pPed || ped->m_pPed != it->second.ped || ped->IsInVehicle() || ped->IsDead())
        {
            if (ped && ped->m_pPed) ped->DeattachObject(CW_PROP_SLOT);
            it = g_poses.erase(it);
            continue;
        }
        ApplyOnePose(ped, it->second);
        ++it;
    }
}

void DoStop(int id)
{
    g_poses.erase(id);
    CPlayerPed* ped = PedOf(id);
    if (!ped || !ped->m_pPed) return;
    ped->DeattachObject(CW_PROP_SLOT);
    if (!ped->IsInVehicle()) ped->ClearAllTasks();
}

void DoPlay(int id, const std::string& key)
{
    if (!pGame) return;
    CPlayerPed* ped = PedOf(id);
    if (!ped || !ped->m_pPed) return;

    const CwAnimDef* def = nullptr;
    for (int i = 0; i < g_CwAnimCount; i++) if (!strcasecmp(g_CwAnims[i].key, key.c_str())) { def = &g_CwAnims[i]; break; }
    const CwPropDef* prop = nullptr;
    if (!def) for (int i = 0; i < g_CwPropCount; i++) if (!strcasecmp(g_CwProps[i].key, key.c_str())) { prop = &g_CwProps[i]; break; }
    const CwPoseDef* pose = nullptr;
    if (!def && !prop) for (int i = 0; i < g_CwPoseCount; i++) if (!strcasecmp(g_CwPoses[i].key, key.c_str())) { pose = &g_CwPoses[i]; break; }
    if (!def && !prop && !pose) { CWA_LOG("animation inconnue du client : %s (styles de marche : non geres)", key.c_str()); return; }
    if (ped->IsInVehicle()) return;

    ped->DeattachObject(CW_PROP_SLOT);          // une nouvelle animation retire l'objet precedent
    g_poses.erase(id);                          // ... et la pose precedente
    if (id < 0) SendCwa(key);                   // le serveur relaie aux joueurs proches

    if (pose)
    {
        ped->ClearAllTasks();
        if (pose->model)
        {
            ATTACHED_OBJECT_INFO info{};
            info.dwModelId = pose->model;
            info.dwBoneId_MP = 6;               // remplace juste apres par l'os du jeu
            info.vecOffset   = CVector{pose->off[0], pose->off[1], pose->off[2]};
            info.vecRotation = CVector{pose->rot[0], pose->rot[1], pose->rot[2]};
            info.vecScale    = CVector{pose->scale, pose->scale, pose->scale};
            ped->AttachObject(&info, CW_PROP_SLOT);
            if (CAttachedPlayerObject* obj = ped->GetAttachedObject(CW_PROP_SLOT)) obj->dwBone = pose->objBone;
        }
        g_poses[id] = { pose, ped->m_pPed, std::chrono::steady_clock::now() };
        CWA_LOG("joue %s -> pose (%d os)", key.c_str(), pose->count);
        return;
    }

    if (prop)
    {
        EnsureGameBlock("CARRY");
        ped->ClearAllTasks();
        ScriptCommand(&apply_animation, ped->m_dwGTAId, "crry_prtial", "CARRY", 4.1f, 0, 0, 0, 1, 0);
        ATTACHED_OBJECT_INFO info{};
        info.dwModelId = prop->model;
        info.dwBoneId_MP = prop->bone;
        info.vecOffset   = CVector{prop->px, prop->py, prop->pz};
        info.vecRotation = CVector{prop->rx, prop->ry, prop->rz};
        info.vecScale    = CVector{prop->sc, prop->sc, prop->sc};
        info.dwColor[0] = 0; info.dwColor[1] = 0;
        ped->AttachObject(&info, CW_PROP_SLOT);
        CWA_LOG("joue %s -> objet %u (os %u)", key.c_str(), prop->model, prop->bone);
        return;
    }

    std::string lib = def->lib;
    if (def->ifp)
    {
        std::string block;
        if (!EnsureIfp(def->lib, block)) return;
        lib = block;
    }
    else EnsureGameBlock(def->lib);
    // ScriptCommand direct : CPlayerPed::ApplyAnimation demanderait le bloc au streaming (pas d'IMG pour un .ifp perso)
    ped->ClearAllTasks();
    ScriptCommand(&apply_animation, ped->m_dwGTAId, def->anim, lib.c_str(), 4.1f, (int)def->loop, (int)def->upd, (int)def->upd, def->loop ? 0 : 1, 0);
    CWA_LOG("joue %s -> %s/%s", key.c_str(), lib.c_str(), def->anim);
}

} // namespace

void CwAnim_ProcessPose()
{
    static bool hello = false;                  // annonce au serveur : appli compatible
    if (!NetReady()) { hello = false; g_poses.clear(); }
    else if (!hello) { hello = true; SendCwa("?"); }
    ApplyPose();
}

bool CwAnim_OnServerMessage(const char* msg)
{
    if (!msg || strncmp(msg, "@cwa|", 5) != 0) return false;
    const char* sep = strchr(msg + 5, '|');
    if (!sep) return true;
    int id = atoi(msg + 5);
    std::string key(sep + 1);
    if (id >= 0) CGame::PostToMainThread([id, key]() { if (key == "-") DoStop(id); else DoPlay(id, key); });
    return true;
}

void CwAnim_SetDir(const char* dir)
{
    std::lock_guard<std::mutex> l(g_mtx);
    g_dir = dir ? dir : "";
}

void CwAnim_Request(const char* key)
{
    if (!key || !key[0]) return;
    std::string k(key);
    CGame::PostToMainThread([k]() { DoPlay(-1, k); });
}

void CwAnim_Stop()
{
    CGame::PostToMainThread([]() { DoStop(-1); SendCwa("-"); });
}
