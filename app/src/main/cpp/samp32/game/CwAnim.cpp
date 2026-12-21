// [Crestwood] Voir CwAnim.h
#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <cstdint>
#include <string>
#include <vector>
#include <set>
#include <mutex>
#include <dlfcn.h>
#include <strings.h>
#include <cctype>
#include <functional>
#include <android/log.h>

#include "../main.h"
#include "game.h"
#include "playerped.h"
#include "scripting.h"
#include "RW/rwcore.h"
#include "RW/stream.h"
#include "../vendor/armhook/patch.h"
#include "CwAnim.h"
#include "CwAnimTable.h"

extern CGame* pGame;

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

void DoPlay(const std::string& key)
{
    if (!pGame) return;
    CPlayerPed* ped = pGame->FindPlayerPed();
    if (!ped || !ped->m_pPed) return;

    const CwAnimDef* def = nullptr;
    for (int i = 0; i < g_CwAnimCount; i++) if (!strcasecmp(g_CwAnims[i].key, key.c_str())) { def = &g_CwAnims[i]; break; }
    const CwPropDef* prop = nullptr;
    if (!def) for (int i = 0; i < g_CwPropCount; i++) if (!strcasecmp(g_CwProps[i].key, key.c_str())) { prop = &g_CwProps[i]; break; }
    if (!def && !prop) { CWA_LOG("animation inconnue du client : %s (styles de marche : non geres)", key.c_str()); return; }
    if (ped->IsInVehicle()) return;

    ped->DeattachObject(CW_PROP_SLOT);          // une nouvelle animation retire l'objet precedent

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

void CwAnim_SetDir(const char* dir)
{
    std::lock_guard<std::mutex> l(g_mtx);
    g_dir = dir ? dir : "";
}

void CwAnim_Request(const char* key)
{
    if (!key || !key[0]) return;
    std::string k(key);
    CGame::PostToMainThread([k]() { DoPlay(k); });
}

void CwAnim_Stop()
{
    CGame::PostToMainThread([]() {
        if (!pGame) return;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed) return;
        ped->DeattachObject(CW_PROP_SLOT);      // retire l'objet (camera, bouquet...)
        if (!ped->IsInVehicle()) ped->ClearAllTasks();
    });
}
