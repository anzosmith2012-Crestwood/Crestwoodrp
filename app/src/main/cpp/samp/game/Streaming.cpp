//
// Created by x1y2z on 11.01.2023.
//

#include "Streaming.h"
#include <cmath>
#include <dlfcn.h>
#include <cctype>
#include <cstdio>
#include <cstring>
#include "../vendor/armhook/patch.h"
#include "StreamingInfo.h"
#include "game/Models/ModelInfo.h"
#include "game/Animation/AnimManager.h"
#include "TxdStore.h"
#include "game.h"
#include "net/netgame.h"
#include "game/Collision/ColStore.h"
#include "Entity/CPhysical.h"
#include "Entity/CVehicleGTA.h"
#include "IplStore.h"
#include "Camera.h"
#include "Renderer.h"
#include "World.h"
#include <algorithm>
#include <functional>
#include <vector>
#include <iostream>
#include <unordered_map>
#include <unordered_set>
#include <cstdio>

extern UI *pUI;
extern CGame* pGame;
// [fix crash connexion] Le jeu plantait (pilote Mali, pc corrompu) PENDANT pGame->LoadRequestedModels()
// du modele 1913 (liasses de billets du braquage, cree par le serveur des la connexion). Trois protections :
//  1. liste noire par defaut (1913) : le modele n'est jamais demande, CObject utilise son modele de repli ;
//  2. auto-apprentissage : un fichier-garde SAMP/loading_model.tmp est ecrit AVANT chaque chargement et supprime
//     APRES. S'il existe encore au lancement suivant, c'est que ce modele a plante le jeu -> il est ajoute a
//     SAMP/crash_models.txt et plus jamais charge (objets uniquement, id >= 612, jamais skins/vehicules) ;
//  3. un modele qui echoue n'est pas reessaye pendant 60 s (avant : 3 s de blocage par objet, en boucle).
namespace {
    std::unordered_set<int> s_badModels;
    std::unordered_map<int, uint32_t> s_failedAt;
    bool s_badLoaded = false;

    std::string BadModelsPath() { return string_format("%sSAMP/crash_models.txt", g_pszStorage); }
    std::string GuardPath()     { return string_format("%sSAMP/loading_model.tmp", g_pszStorage); }
    std::string CountsPath()    { return string_format("%sSAMP/crash_counts.txt", g_pszStorage); }

    void LoadBadModels() {
        if (s_badLoaded) return;
        s_badLoaded = true;
        s_badModels.insert(1913);   // liasses du braquage : plantage connu pendant le chargement

        // [v23z] La liste apprise etait beaucoup trop large : un plantage (pilote graphique, lecture disque) pendant
        // le chargement d'un modele innocent le mettait en liste noire pour toujours -> murs, portes, meubles disparus.
        // Une seule remise a zero au premier lancement de cette version, puis un modele n'est banni qu'apres 3 plantages
        // de suite sur LUI.
        std::string reset = string_format("%sSAMP/.liste_noire_v23z", g_pszStorage);
        if (FILE* m = fopen(reset.c_str(), "r")) { fclose(m); }
        else {
            remove(BadModelsPath().c_str());
            remove(CountsPath().c_str());
            if (FILE* m = fopen(reset.c_str(), "w")) { fputs("ok\n", m); fclose(m); }
            Log("[stream] liste noire apprise remise a zero");
        }
        if (FILE* f = fopen(BadModelsPath().c_str(), "r")) {
            int id;
            while (fscanf(f, "%d", &id) == 1) if (id >= 612) s_badModels.insert(id);
            fclose(f);
        }
        // Un fichier-garde reste = le jeu a plante en chargeant ce modele au lancement precedent
        if (FILE* f = fopen(GuardPath().c_str(), "r")) {
            int id = -1;
            if (fscanf(f, "%d", &id) == 1 && id >= 612 && !s_badModels.count(id)) {
                int n = 1; int last = -1;
                if (FILE* c = fopen(CountsPath().c_str(), "r")) { fscanf(c, "%d %d", &last, &n); fclose(c); if (last == id) n++; else n = 1; }
                if (FILE* c = fopen(CountsPath().c_str(), "w")) { fprintf(c, "%d %d\n", id, n); fclose(c); }
                Log("[stream] modele %d : plantage pendant son chargement (%d de suite)", id, n);
                if (n >= 3) {
                    s_badModels.insert(id);
                    if (FILE* o = fopen(BadModelsPath().c_str(), "a")) { fprintf(o, "%d\n", id); fclose(o); }
                    Log("[stream] modele %d : desormais ignore", id);
                }
            }
            fclose(f);
            remove(GuardPath().c_str());
        }
    }

    void GuardBegin(int modelId) {
        if (FILE* f = fopen(GuardPath().c_str(), "w")) { fprintf(f, "%d\n", modelId); fflush(f); fclose(f); }
    }
    void GuardEnd() { remove(GuardPath().c_str()); }
}

bool CStreaming::TryLoadModel(int modelId) {
    LoadBadModels();
    if (s_badModels.count(modelId)) {
        Log("TryLoadModel %d ignore (liste noire)", modelId);
        return false;
    }
    if (pGame->IsModelLoaded(modelId)) return true;

    auto it = s_failedAt.find(modelId);
    if (it != s_failedAt.end()) {
        if (GetTickCount() - it->second < ((modelId >= 400 && modelId <= 611) ? 1400u : 60000u)) return false;   // vehicules : nouvel essai apres 4 s
        s_failedAt.erase(it);
    }

    // [fix plantages en chaine] Un objet du serveur (id >= 612) absent des archives .img n'a ni position ni taille :
    // le demander fait lire n'importe quoi au thread de streaming (SIGABRT / blocage). On l'ignore des le depart.
    if (modelId >= 612) {
        CStreamingInfo& si = GetInfo(modelId);
        if (!si.HasCdPosnAndSize()) {
            s_badModels.insert(modelId);
            Log("[stream] modele %d absent des archives .img (taille 0) : ignore", modelId);
            return false;
        }
        static int diagN = 0;
        if (diagN < 40) { diagN++; Log("[stream] modele %d : pos=%u taille=%u secteurs (tampon=%d)", modelId, (unsigned)si.GetCdPosn(), (unsigned)si.GetCdSize(), (int)ms_streamingBufferSize); }
    }

    Log("TryLoadModel %d", modelId);
    GuardBegin(modelId);
    pGame->RequestModel(modelId, 1);
    pGame->LoadRequestedModels();
    uint32 count = 0;
    while (!pGame->IsModelLoaded(modelId)) {
        count++;
        // [fix vehicules] dormir seul ne charge rien (le streaming tourne sur ce thread) : on le relance.
        std::this_thread::sleep_for(std::chrono::milliseconds(20));
        pGame->RequestModel(modelId, 1);
        pGame->LoadRequestedModels();

        if (count > ((modelId >= 400 && modelId <= 611) ? 50u : 100u)) {
            GuardEnd();
            s_failedAt[modelId] = GetTickCount();
            pUI->chat()->addDebugMessage("{ff0000} Error loading model %d", modelId);
            return false;
        }
    }
    GuardEnd();
    Log("TryLoadModel %d : charge", modelId);
    return true;
}

// Finishes loading all channels. (So both channels will be `IDLE` after it returns)
// Blocking. (Calls `CdStreamSync`)
void CStreaming::FlushChannels()
{
    CHook::CallFunction<void>(g_libGTASA + 0x3B3014);
}

void CStreaming::ClearFlagForAll(uint32 streamingFlag) {
    for (auto i = 0; i < RESOURCE_ID_TOTAL; i++) {
        GetInfo(i).ClearFlags(streamingFlag);
    }
}

bool CStreaming::AreAnimsUsedByRequestedModels(int32 animModelId) {
    for (auto info = ms_pStartRequestedList->GetNext(); info != ms_pEndRequestedList; info = info->GetNext()) {
        const auto modelId = GetModelFromInfo(info);
        if (IsModelDFF(modelId) && CModelInfo::GetModelInfo(modelId)->GetAnimFileIndex() == animModelId)
            return true;
    }

    for (auto & channel : ms_channel) {
        for (const auto& modelId : channel.modelIds) {
            if (modelId != MODEL_INVALID && IsModelDFF(modelId) &&
                CModelInfo::GetModelInfo(modelId)->GetAnimFileIndex() == animModelId
                    ) {
                return true;
            }
        }
    }

    return false;
}

void CStreaming::RemoveTxdModel(int32 modelId) {
    RemoveModel(TXDToModelId(modelId));
}

void CStreaming::RemoveModelIfNoRefs(int32 modelId) {
    CStreamingInfo& streamingInfo = GetInfo(modelId);
    if(streamingInfo.IsLoaded() && !CModelInfo::GetModelInfo(modelId)->m_nRefCount) {
        RemoveModel(modelId);

        streamingInfo.ClearAllFlags();
    }
}

void CStreaming::SetModelIsDeletable(int32 modelId) {
    CHook::CallFunction<void>(g_libGTASA + 0x3B52E8, modelId);
}

void CStreaming::RemoveModel(int32 modelId) {
    if(modelId == MODEL_MALE01)
        return;

    CStreamingInfo& streamingInfo = GetInfo(modelId);
    if (streamingInfo.m_nLoadState == LOADSTATE_NOT_LOADED)
        return;

    if (streamingInfo.IsLoaded()) {
        switch (GetModelType(modelId)) {
            case eModelType::DFF: {
                CBaseModelInfo* modelInfo = CModelInfo::GetModelInfo(modelId);
                modelInfo->DeleteRwObject();
                break;
            }
            case eModelType::TXD: {
                CTxdStore::RemoveTxd(ModelIdToTXD(modelId));
                break;
            }
            case eModelType::COL: {
                CColStore::RemoveCol(ModelIdToCOL(modelId));
                break;
            }
            case eModelType::IPL: {
                CIplStore::RemoveIpl(ModelIdToIPL(modelId));
                break;
            }
            case eModelType::DAT: {
                //  ThePaths.UnLoadPathFindData(ModelIdToDAT(modelId));
                break;
            }
            case eModelType::IFP: {
                CAnimManager::RemoveAnimBlock(ModelIdToIFP(modelId));
                break;
            }
            case eModelType::SCM: {
                //   CTheScripts::StreamedScripts.RemoveStreamedScriptFromMemory(ModelIdToSCM(modelId));
                break;
            }
        }
        ms_memoryUsed -= STREAMING_SECTOR_SIZE * streamingInfo.GetCdSize();
    }

    if (streamingInfo.InList()) {
        if (streamingInfo.IsRequested()) {
            ms_numModelsRequested--;
            if (streamingInfo.IsPriorityRequest()) {
                streamingInfo.ClearFlags(STREAMING_PRIORITY_REQUEST);
                ms_numPriorityRequests--;
            }
        }
        streamingInfo.RemoveFromList();
    } else if (streamingInfo.IsBeingRead()) {
        for (auto& ch : ms_channel) {
            for (auto& mId : ch.modelIds) {
                if (mId == modelId) {
                    mId = MODEL_INVALID;
                }
            }
        }
    }

    if (streamingInfo.IsLoadingFinishing()) {
        switch (GetModelType(modelId)) {
            case eModelType::DFF:
                RpClumpGtaCancelStream();
                break;
            case eModelType::TXD:
                CTxdStore::RemoveTxd(ModelIdToTXD(modelId));
                break;
            case eModelType::COL:
                CColStore::RemoveCol(ModelIdToCOL(modelId));
                break;
            case eModelType::IPL:
                CIplStore::RemoveIpl(ModelIdToIPL(modelId));
                break;
            case eModelType::IFP:
                CAnimManager::RemoveAnimBlock(ModelIdToIFP(modelId));
                break;
            case eModelType::SCM:
                //   CTheScripts::StreamedScripts.RemoveStreamedScriptFromMemory(ModelIdToSCM(modelId));
                break;
        }
    }

    streamingInfo.m_nLoadState = LOADSTATE_NOT_LOADED;
}

void CStreaming::RemoveBigBuildings() {
    /*for (auto i = GetBuildingPool()->GetSize() - 1; i >= 0; i--) {
        CBuilding* building = GetBuildingPool()->GetAt(i);
        if (building && building->m_bIsBIGBuilding && !building->m_bImBeingRendered) {
            building->DeleteRwObject();
            if (!CModelInfo::GetModelInfo(building->m_nModelIndex)->m_nRefCount)
                RemoveModel(building->m_nModelIndex);
        }
    }*/
}

void CStreaming::RemoveBuildingsNotInArea(eAreaCodes areaCode) {
    CHook::CallFunction<void>(g_libGTASA + 0x3B3C5C, areaCode);

}
static void InstallImgSafety();

void CStreaming::InjectHooks() {

    CHook::Write(g_libGTASA + 0x8382D0, &ms_pEndRequestedList);
    CHook::Write(g_libGTASA + 0x8382C8, &ms_pStartRequestedList);
    CHook::Write(g_libGTASA + 0x8384B8, &ms_pEndLoadedList);
    CHook::Write(g_libGTASA + 0x8382D8, &ms_startLoadedList);

    CHook::Write(g_libGTASA + 0x838340, &ms_bEnableRequestListPurge);
    CHook::Write(g_libGTASA + 0x838258, &ms_disableStreaming);
    CHook::Write(g_libGTASA + 0x838320, &ms_channel);
    CHook::Write(g_libGTASA + 0x837D60, &ms_numModelsRequested);
    CHook::Write(g_libGTASA + 0x838318, &ms_numPriorityRequests);
    CHook::Write(g_libGTASA + 0x838400, &ms_bLoadingBigModel);
    CHook::Write(g_libGTASA + 0x838408, &ms_channelError);
    CHook::Write(g_libGTASA + 0x8382A8, &ms_pStreamingBuffer);
    CHook::Write(g_libGTASA + 0x8382B8, &ms_streamingBufferSize);

    CHook::Write(g_libGTASA + 0x838310, &CStreaming::ms_memoryUsed);
    CHook::Write(g_libGTASA + 0x838410, &CStreaming::ms_memoryAvailable);
    CHook::Write(g_libGTASA + 0x8383A0, &CStreaming::desiredNumVehiclesLoaded);
    CHook::Write(g_libGTASA + 0x838298, &CStreaming::ms_files);

    CHook::Write(g_libGTASA + 0x8384C0, &CStreaming::ms_rwObjectInstances);
    CHook::Write(g_libGTASA + 0x837B40, &CStreaming::ms_aInfoForModel);

    CHook::Redirect("_ZN10CStreaming13InitImageListEv", &CStreaming::InitImageList);
    InstallImgSafety();
    CHook::Redirect("_ZN10CStreaming12MakeSpaceForEi", &CStreaming::MakeSpaceFor);
    //CHook::Redirect("_ZN10CStreaming22LoadAllRequestedModelsEb", &CStreaming::LoadAllRequestedModels);
}

// [Crestwood IMG safety] Les vehicules et leurs pieces sont lus depuis les archives natives
// TEXDB/GTA3.IMG et TEXDB/GTA_INT.IMG. Verifier le vrai handle CdStream avant toute lecture.
static void** CwImgHandles() {
    // gImgHandleArray dans libGame.so (64 bits) = 0x8E41C8 (verifie : CdStreamOpen/Read/Init de libGame.so
    // referencent tous cette adresse). 0x8EAA40 etait l'adresse de libGTASA.so, pas de libGame.so : le tableau
    // lu etait toujours vide, donc GTA3.IMG/GTA_INT.IMG/SAMP.IMG/SAMPCOL.IMG paraissaient "non ouvertes",
    // toutes les lectures etaient refusees, ped.dff ne se chargeait pas -> clump NULL -> SIGSEGV dans
    // RpClumpForAllAtomics <- CAnimManager::CreateAnimAssocGroups au demarrage.
    return reinterpret_cast<void**>(g_libGTASA + 0x8E41C8);
}
static int32 (*CdStreamRead_orig)(int32 channel, void* buffer, uint32 offset, uint32 size) = nullptr;
static int32 CdStreamRead_hook(int32 channel, void* buffer, uint32 offset, uint32 size) {
    const uint32 idx = offset >> 24;
    void** arr = CwImgHandles();
    if (idx >= 32 || !arr[idx]) {
        static uint32 logged = 0;
        if (idx < 32 && !(logged & (1u << idx))) {
            logged |= (1u << idx);
            Log("[stream] lecture IMG refusee : slot %u non ouvert; modele non charge", idx);
        }
        return 0;
    }
    return CdStreamRead_orig(channel, buffer, offset, size);
}
static int32 CwOpenImg(const char* name, bool& ok) {
    void** arr = CwImgHandles();
    int freeSlot = -1;
    for (int i = 0; i < 32; ++i) if (!arr[i]) { freeSlot = i; break; }
    ok = false;
    if (freeSlot < 0) return 0;
    char variants[4][64];
    snprintf(variants[0], sizeof(variants[0]), "%s", name);
    snprintf(variants[1], sizeof(variants[1]), "%s", name);
    for (char* c = variants[1]; *c; ++c) if (*c == '\\') *c = '/';
    snprintf(variants[2], sizeof(variants[2]), "%s", name);
    for (char* c = variants[2]; *c; ++c) *c = (char)tolower((unsigned char)*c);
    snprintf(variants[3], sizeof(variants[3]), "%s", variants[2]);
    for (char* c = variants[3]; *c; ++c) if (*c == '\\') *c = '/';
    for (int v = 0; v < 4; ++v) {
        if (v > 0 && !strcmp(variants[v], variants[v - 1])) continue;
        CdStreamOpen(variants[v]);
        if (arr[freeSlot]) {
            ok = true;
            if (v) Log("IMG %s ouverte avec chemin alternatif %s", name, variants[v]);
            return freeSlot << 24;
        }
    }
    return freeSlot << 24; // slot vide : les lectures seront bloquees proprement
}
static void InstallImgSafety() {
    static bool installed = false;
    if (installed) return;
    installed = true;
    CHook::InlineHook("_Z12CdStreamReadiPvjj", &CdStreamRead_hook, &CdStreamRead_orig);
}

int CStreaming::AddImageToList(char const* pFileName, bool bNotPlayerImg) {
    int32_t fileIndex = 0;
    for (; fileIndex < TOTAL_IMG_ARCHIVES; ++fileIndex) {
        if (!ms_files[fileIndex].m_szName[0]) break;
    }
    if (fileIndex >= TOTAL_IMG_ARCHIVES) {
        Log("IMG %s : plus de place dans la liste des archives", pFileName);
        return 0;
    }
    strcpy(ms_files[fileIndex].m_szName, pFileName);
    bool opened = false;
    ms_files[fileIndex].m_StreamHandle = CwOpenImg(pFileName, opened);
    ms_files[fileIndex].m_bNotPlayerImg = bNotPlayerImg;
    Log("IMG %s : slot %d, handle %d -> %s", pFileName, fileIndex,
        (int)ms_files[fileIndex].m_StreamHandle,
        opened ? "OUVERTE" : "ECHEC OUVERTURE (modeles indisponibles)");
    return fileIndex;
}

void CStreaming::InitImageList() {
    for (auto & ms_file : ms_files) {
        ms_file.m_szName[0] = 0;
        ms_file.m_StreamHandle = 0;
    }

    CStreaming::AddImageToList("TEXDB\\GTA3.IMG", true);
    CStreaming::AddImageToList("TEXDB\\GTA_INT.IMG", true);
    CStreaming::AddImageToList("TEXDB\\SAMP.IMG", true);
    CStreaming::AddImageToList("TEXDB\\SAMPCOL.IMG", true);
}

// Request a given model to be loaded.
// Can be called on an already requested model to add `PRIORITY_REQUEST` flag
void CStreaming::RequestModel(int32 modelId, int32 streamingFlags) {
    CStreamingInfo& info = GetInfo(modelId);

    switch (info.m_nLoadState) {
        case eStreamingLoadState::LOADSTATE_NOT_LOADED:
            break;

        case eStreamingLoadState::LOADSTATE_REQUESTED: {
            // Model already requested, just set priority request flag if not set already
            if ((streamingFlags & STREAMING_PRIORITY_REQUEST) && !info.IsPriorityRequest())
            {
                ++ms_numPriorityRequests;
                info.SetFlags(STREAMING_PRIORITY_REQUEST);
            }
            break;
        }

        default: {
            streamingFlags &= ~STREAMING_PRIORITY_REQUEST; // Remove flag otherwise
            break;
        }
    }
    info.SetFlags(streamingFlags);

    // BUG: Possibly? If the model was requested once with `PRIORITY_REQUEST` set
    //      and later is requested without it `ms_numPriorityRequests` won't be decreased.

    switch (info.m_nLoadState) {
        case eStreamingLoadState::LOADSTATE_LOADED: {
            if (info.InList()) {
                info.RemoveFromList();
                if (IsModelDFF(modelId)) {
                    switch (CModelInfo::GetModelInfo(modelId)->GetModelType()) {
                        case MODEL_INFO_PED:
                        case MODEL_INFO_VEHICLE: {
                            return;
                        }
                    }
                }

                if (!info.IsMissionOrGameRequired())
                    info.AddToList(ms_startLoadedList);
            }
            break;
        }
        case eStreamingLoadState::LOADSTATE_READING:
        case eStreamingLoadState::LOADSTATE_REQUESTED:
        case eStreamingLoadState::LOADSTATE_FINISHING:
            break;

        case eStreamingLoadState::LOADSTATE_NOT_LOADED: {
            switch (GetModelType(modelId)) {
                case eModelType::TXD: { // Request parent (if any) TXD
                    info.m_nLoadState = LOADSTATE_LOADED;
                    return;
                }
                case eModelType::DFF: { // Request TXD and (if any) IFP
                    CBaseModelInfo* modelInfo = CModelInfo::GetModelInfo(modelId);
                    //  RequestTxdModel(modelInfo->m_nTxdIndex, streamingFlags);

                    const int32 animFileIndex = modelInfo->GetAnimFileIndex();
                    if (animFileIndex != -1)
                        RequestModel(IFPToModelId(animFileIndex), STREAMING_KEEP_IN_MEMORY);
                    break;
                }
            }
            info.AddToList(ms_pStartRequestedList);

            ++ms_numModelsRequested;
            if (streamingFlags & STREAMING_PRIORITY_REQUEST)
                ++ms_numPriorityRequests;

            info.SetFlags(streamingFlags);
            info.m_nLoadState = LOADSTATE_REQUESTED;
            break;
        }
    }
}

void CStreaming::AddLodsToRequestList(const CVector* point, int32 streamingFlags) {
    CHook::CallFunction<void>(g_libGTASA + 0x3AF024, point, streamingFlags);
}

void CStreaming::AddModelsToRequestList(const CVector* point, int32 streamingFlags) {
    CHook::CallFunction<void>(g_libGTASA + 0x3AED04, point, streamingFlags);
}

#include "Textures/TextureDatabaseRuntime.h"
extern CNetGame *pNetGame;
void CStreaming::Update() {
    CHook::CallFunction<void>(g_libGTASA + 0x3AE8EC);
}

// Call `RemoveModel` on all models in the request list except
// those ones which have either `KEEP_IN_MEMORY` or `PRIORITY_REQUEST` flag(s) set.
void CStreaming::PurgeRequestList() {
    auto info = ms_pEndRequestedList->GetPrev();
    while (info != ms_pStartRequestedList) {
        auto prev = info->GetPrev();
        if (!info->IsRequiredToBeKept() && !info->IsPriorityRequest()) {
            RemoveModel(GetModelFromInfo(info));
        }
        info = prev;
    }
}

void CStreaming::LoadRequestedModels() {
    CHook::CallFunction<void>(g_libGTASA + 0x3B03AC);
}

// There are only 2 streaming channels within CStreaming::ms_channel. In this function,
// if your current channelIndex is zero then "1 - channelIndex" will give you the other
// streaming channel within CStreaming::ms_channel which is 1 (second streaming channel).
void CStreaming::LoadAllRequestedModels(bool bOnlyPriorityRequests) {
    static bool m_bLoadingAllRequestedModels{};

    if (m_bLoadingAllRequestedModels) {
        return;
    }
    m_bLoadingAllRequestedModels = true;

    FlushChannels();

    auto numModelsToLoad = std::max(10, 2 * ms_numModelsRequested);
    int32 chIdx = 0;
    while (true) {
        const tStreamingChannel& ch1 = ms_channel[0];
        const tStreamingChannel& ch2 = ms_channel[1];

        if (IsRequestListEmpty()
            && ch1.IsIdle()
            && ch2.IsIdle()
            || numModelsToLoad <= 0
                ) {
            break;
        }

        if (ms_bLoadingBigModel) {
            chIdx = 0;
        }

        auto& currCh = ms_channel[chIdx];

        if (!currCh.IsIdle()) {
            // Finish loading whatever it was loading
            CdStreamSync(chIdx);
            currCh.iLoadingLevel = 100;
        }
        if (currCh.IsReading()) {
            ProcessLoadingChannel(chIdx);
            if (currCh.IsStarted())
                ProcessLoadingChannel(chIdx); // Finish loading big model
        }
        if (bOnlyPriorityRequests && ms_numPriorityRequests == 0)
            break;

        if (!ms_bLoadingBigModel) {
            const auto other = 1 - chIdx;
            if (ms_channel[other].IsIdle()) {
                RequestModelStream(other);
            }

            if (currCh.IsIdle() && !ms_bLoadingBigModel) {
                RequestModelStream(chIdx);
            }
        }

        if (ch1.IsIdle() && ch2.IsIdle())
            break;

        chIdx = 1 - chIdx; // Switch to other channel
        --numModelsToLoad;
    }
    FlushChannels();
    m_bLoadingAllRequestedModels = false;
}

int32 CStreaming::GetNextFileOnCd(uint32 streamLastPosn, bool bNotPriority) {
    //  ZoneScoped;

    uint32 nextRequestModelPos    = UINT32_MAX;
    uint32 firstRequestModelCdPos = UINT32_MAX;
    int32  firstRequestModelId    = MODEL_INVALID;
    int32  nextRequestModelId     = MODEL_INVALID;
    for (auto info = ms_pStartRequestedList->GetNext(); info != ms_pEndRequestedList; info = info->GetNext()) {
        const auto modelId = GetModelFromInfo(info);
        if (bNotPriority && ms_numPriorityRequests != 0 && !info->IsPriorityRequest())
            continue;

        // Additional conditions for some model types (DFF, TXD, IFP)
        switch (GetModelType(modelId)) {
            case eModelType::DFF: {
                CBaseModelInfo* modelInfo = CModelInfo::GetModelInfo(modelId);

//                // Make sure TXD will be loaded for this model
//                const auto txdModel = TXDToModelId(modelInfo->m_nTxdIndex);
//                if (!GetInfo(txdModel).IsLoadedOrBeingRead()) {
//                    RequestModel(txdModel, GetInfo(modelId).GetFlags()); // Request TXD for this DFF
//                    continue;
//                }

                // Check if it has an anim (IFP), if so, make sure it gets loaded
                if(modelInfo) {
                    const int32 animFileIndex = modelInfo->GetAnimFileIndex();
                    if (animFileIndex != -1) {
                        const int32 animModelId = IFPToModelId(animFileIndex);
                        if (!GetInfo(animModelId).IsLoadedOrBeingRead()) {
                            RequestModel(animModelId, STREAMING_KEEP_IN_MEMORY);
                            continue;
                        }
                    }
                }
                break;
            }
//            case eModelType::TXD: {
//                // Make sure parent is/will be loaded
//                TxdDef* texDictionary = CTxdStore::ms_pTxdPool->GetAt(ModelIdToTXD(modelId));
//                const int16 parentIndex = texDictionary->m_wParentIndex;
//                if (parentIndex != -1) {
//                    const int32 parentModelIdx = TXDToModelId(parentIndex);
//                    if (!GetInfo(parentModelIdx).IsLoadedOrBeingRead()) {
//                        RequestModel(parentModelIdx, STREAMING_KEEP_IN_MEMORY);
//                        continue;
//                    }
//                }
//                break;
//            }
//            case eModelType::IFP: {
////                if (CCutsceneMgr::IsCutsceneProcessing() || !GetInfo(MODEL_MALE01).IsLoaded()) {
////                    // Skip in this case
////                    continue;
////                }
//                break;
//            }
        }

        const uint32 modelCdPos = GetInfo(modelId).GetCdPosn();
        if (modelCdPos < firstRequestModelCdPos) {
            firstRequestModelCdPos = modelCdPos;
            firstRequestModelId = modelId;
        }

        if (modelCdPos < nextRequestModelPos && modelCdPos >= streamLastPosn) {
            nextRequestModelPos = modelCdPos;
            nextRequestModelId = modelId;
        }
    }

    const int32 nextModelId = nextRequestModelId == MODEL_INVALID ? firstRequestModelId : nextRequestModelId;
    if (nextModelId != MODEL_INVALID || ms_numPriorityRequests == 0)
        return nextModelId;

    ms_numPriorityRequests = 0;
    return MODEL_INVALID;
}

// Starts reading at most 16 models at a time.
// Removes all unused (if not IsRequiredToBeKept()) IFP/TXDs models as well.
void CStreaming::RequestModelStream(int32 chIdx) {
    int32 modelId = GetNextFileOnCd(CdStreamGetLastPosn(), true);
    if (modelId == MODEL_INVALID)
        return;

    tStreamingChannel& ch = ms_channel[chIdx];
    size_t posn = 0;
    size_t nThisModelSizeInSectors = 0;
    CStreamingInfo* streamingInfo = &GetInfo(modelId);

    // Find first model that has to be loaded
    while (!streamingInfo->IsRequiredToBeKept()) {
        // In case of TXD/IFP's check if they're used at all, if not remove them.
        if (IsModelIFP(modelId)) {
            if (AreAnimsUsedByRequestedModels(ModelIdToIFP(modelId)))
                break;
        } else /*model is neither TXD or IFP*/ {
            break; // No checks needed
        }

        // TXD/IFP unused, so remove it, and go on to the next file

        RemoveModel(modelId);

        streamingInfo->GetCdPosnAndSize(posn, nThisModelSizeInSectors);    // Grab pos and size of this model
        modelId = GetNextFileOnCd(posn + nThisModelSizeInSectors, true);   // Find where the next file is after it
        if (modelId == MODEL_INVALID)
            return; // No more models...
        streamingInfo = &GetInfo(modelId); // Grab next file's info
    }

    // Grab cd pos and size for this model
    streamingInfo->GetCdPosnAndSize(posn, nThisModelSizeInSectors);

    // Check if it's big 0x40CCD5
    if (nThisModelSizeInSectors > ms_streamingBufferSize) {
        // A model is considered "big" if it doesn't fit into a single channel's buffer
        // In which case it has to be loaded entirely by channel 0.
        if (chIdx == 1 || !ms_channel[1].IsIdle())
            return;
        ms_bLoadingBigModel = true;
    }

    // Find all (but at most 16) consecutive models starting at `posn` and load them in one go
    uint32 nSectorsToRead = 0; // The # of sectors to be loaded beginning at `posn`

    bool isPreviousLargeishBigOrVeh = false;
    bool isPreviousModelPed = false;

    // 0x40CD10
    uint32 i = 0;
    for (; i < std::size(ch.modelIds); i++) {
        if (modelId == MODEL_INVALID) {
            break;
        }
        streamingInfo = &GetInfo(modelId);

        if (!streamingInfo->IsRequested())
            break; // Model not requested, so no need to load it.

        if (streamingInfo->GetCdSize())
            nThisModelSizeInSectors = streamingInfo->GetCdSize();

        const bool isThisModelLargeish = nThisModelSizeInSectors > 200;

        if (ms_numPriorityRequests && !streamingInfo->IsPriorityRequest())
            break; // There are priority requests, but this isn't one of them

        CBaseModelInfo* mi = CModelInfo::GetModelInfo(modelId);
        if (IsModelDFF(modelId)) {
            if (isPreviousModelPed && mi->GetModelType() == MODEL_INFO_PED)
                break; // Don't load two peds after each other

            if (isPreviousLargeishBigOrVeh && mi->GetModelType() == MODEL_INFO_VEHICLE)
                break; // Don't load two vehicles / big model + vehicle after each other

            // Check if TXD and/or IFP is loaded for this model.
            // If not we can't load the model yet.

            // Check TXD
//            if (!GetInfo(TXDToModelId(mi->m_nTxdIndex)).IsLoadedOrBeingRead())
//                break;

            // Check IFP (if any)
            const int32 animFileIndex = mi->GetAnimFileIndex();
            if (animFileIndex != -1) {
                if (!GetInfo(IFPToModelId(animFileIndex)).IsLoadedOrBeingRead())
                    break;
            }
        } else {
            if (isPreviousLargeishBigOrVeh && isThisModelLargeish)
                break; // Do not load a big model/car and a big model after each other
        }

        // At this point we've made sure the model can be loaded
        // so let's add it to the channel.

        // Set offset where the model's data begins at
        ch.modelStreamingBufferOffsets[i] = nSectorsToRead;

        // Set the corresponding modelId
        ch.modelIds[i] = modelId;

        // `i == 0` is a special case:
        // If the 0th model doesn't fit into the buffer it's a `big` one
        // so `ms_bLoadingBigModel` is set already (before the `for` loop).
        // But we still need to continue to set the appropriate states for the
        // model, thus we can't just `break` (which would also cause the loop below setting modelId slots `-1`'s to override the modelId)
        if (i > 0) {
            // Check if this model + all the previous fits into one channel's buffer
            if (nSectorsToRead + nThisModelSizeInSectors > ms_streamingBufferSize) {
                // No, so stop at the previous model, and ignore this one
                break;
            }
        }
        nSectorsToRead += nThisModelSizeInSectors;

        if (IsModelDFF(modelId)) {
            switch (mi->GetModelType()) {
                case ModelInfoType::MODEL_INFO_PED:
                    isPreviousModelPed = true;
                    break;
                case ModelInfoType::MODEL_INFO_VEHICLE:
                    isPreviousLargeishBigOrVeh = true; // I guess all vehicles are considered big?
                    break;
            }
        } else {
            if (isThisModelLargeish)
                isPreviousLargeishBigOrVeh = true;
        }

        // Modify the state of models
        {
            streamingInfo->m_nLoadState = LOADSTATE_READING; // Set as being read
            streamingInfo->RemoveFromList(); // Remove from it's current list (That is the requested list)
            ms_numModelsRequested--;
            if (streamingInfo->IsPriorityRequest()) {
                streamingInfo->ClearFlags(STREAMING_PRIORITY_REQUEST); // Remove priority request flag, as its not a request anymore.
                ms_numPriorityRequests--;
            }
        }

        modelId = streamingInfo->m_nNextIndexOnCd; // Continue onto the next one in the directory
    }

    // Set remaining modelId slots to `-1`
    for (auto j = i; j < std::size(ch.modelIds); j++) {
        ch.modelIds[j] = MODEL_INVALID;
    }

    CdStreamRead(chIdx, ms_pStreamingBuffer[chIdx], posn, nSectorsToRead); // Request models to be read
    ch.LoadStatus = eChannelState::READING;
    ch.iLoadingLevel = 0;
    ch.sectorCount = nSectorsToRead; // Set how many sectors to read
    ch.offsetAndHandle = posn;       // And from where to read
    ch.totalTries = 0;

    bool& m_bModelStreamNotLoaded = *reinterpret_cast<bool*>(g_libGTASA + 0x964FD0);
    if (m_bModelStreamNotLoaded)
        m_bModelStreamNotLoaded = false;
}

// If the channel is done reading (`CdStreamGetStatus(chIdx)` == READING_SUCCESS) then loads all the read models
// using either `ConvertBufferToObject` or `FinishLoadingLargeFile` (in case of big models)
bool CStreaming::ProcessLoadingChannel(int32 chIdx) {
    tStreamingChannel& ch = ms_channel[chIdx];

    // Log("ProcessLoadingChannel");
    const eCdStreamStatus streamStatus = CdStreamGetStatus(chIdx);
    switch (streamStatus) {
        case eCdStreamStatus::READING_SUCCESS:
            break;

        case eCdStreamStatus::READING:
        case eCdStreamStatus::WAITING_TO_READ:
            return false; // Not ready yet.

        case eCdStreamStatus::READING_FAILURE: {
            // Retry

            ch.m_nCdStreamStatus = streamStatus;
            ch.LoadStatus = eChannelState::ERR;

            if (ms_channelError != -1)
                return false;

            ms_channelError = chIdx;
            RetryLoadFile(chIdx);

            return true;
        }
    }
    //  Log("ProcessLoadingChannel1");
    const bool isStarted = ch.IsStarted();
    ch.LoadStatus = eChannelState::IDLE;
    if (isStarted) {
        // It's a large model so finish loading it
        auto bufferOffset = ch.modelStreamingBufferOffsets[0];
        auto* pFileContents = reinterpret_cast<uint8*>(&ms_pStreamingBuffer[chIdx][STREAMING_SECTOR_SIZE * bufferOffset]);
        FinishLoadingLargeFile(pFileContents, ch.modelIds[0]);
        ch.modelIds[0] = MODEL_INVALID;
    } else {
        // Load models individually
        for (uint32 i = 0u; i < std::size(ch.modelIds); i++) {
            const int32 modelId = ch.modelIds[i];
            if (modelId == MODEL_INVALID)
                continue;

            CBaseModelInfo* baseModelInfo = CModelInfo::GetModelInfo(modelId);
            CStreamingInfo& info = GetInfo(modelId);

            if (!IsModelDFF(modelId)
                || baseModelInfo->GetModelType() != MODEL_INFO_VEHICLE /* It's a DFF, check if its a vehicle */
                //  || ms_vehiclesLoaded.CountMembers() < desiredNumVehiclesLoaded /* It's a vehicle, so lets check if we can load more */
                //  || RemoveLoadedVehicle() /* no, so try to remove one, and load this in its place */
                || info.IsMissionOrGameRequired() /* failed, lets check if its absolutely mission critical */
                    ) {
                if (!IsModelIPL(modelId)) {
                    MakeSpaceFor(info.GetCdSize() * STREAMING_SECTOR_SIZE); // IPL's dont require any memory themselves
                }
                const auto bufferOffsetInSectors = ch.modelStreamingBufferOffsets[i];
                auto* fileBuffer = reinterpret_cast <uint8*> (&ms_pStreamingBuffer[chIdx][STREAMING_SECTOR_SIZE * bufferOffsetInSectors]);

                // Actually load the model into memory
                ConvertBufferToObject(fileBuffer, modelId);

                if (info.IsLoadingFinishing()) {
                    ch.LoadStatus = eChannelState::STARTED;
                    ch.modelStreamingBufferOffsets[i] = bufferOffsetInSectors;
                    ch.modelIds[i] = modelId;
                    if (i == 0)
                        continue;
                }
                ch.modelIds[i] = MODEL_INVALID;
            } else {
                // I think at this point it's guaranteed to be a vehicle (thus its a DFF),
                // with `STREAMING_MISSION_REQUIRED` `STREAMING_GAME_REQUIRED` flags unset.

                const int32 modelTxdIdx = baseModelInfo->m_nTxdIndex;
                RemoveModel(modelId);

                if (info.IsMissionOrGameRequired()) {
                    // Re-request it.
                    // I think this code is unreachable, because
                    // if any of the 2 flags (above) is set this code is never reached.
                    RequestModel(modelId, info.GetFlags());
                } else if (!CTxdStore::GetNumRefs(modelTxdIdx))
                    RemoveTxdModel(modelTxdIdx); // Unload TXD, as it has no refs
            }
        }
    }

    if (ms_bLoadingBigModel) {
        if (!ch.IsStarted()) {
            ms_bLoadingBigModel = false;
            for (auto& id : ms_channel[1].modelIds) {
                id = MODEL_INVALID;
            }
        }
    }

    return true;
}

bool CStreaming::ConvertBufferToObject(uint8* fileBuffer, int32 modelId) {
    return CHook::CallFunction<bool>(g_libGTASA + 0x3B14EC, fileBuffer, modelId);
}

// Finishes loading a big model by loading the second half of the file
// residing at `pFileBuffer`.
void CStreaming::FinishLoadingLargeFile(uint8* pFileBuffer, int32 modelId) {
    CHook::CallFunction<void>(g_libGTASA + 0x3B1CEC, pFileBuffer, modelId);
}

void CStreaming::RetryLoadFile(int32 chIdx) {
    CHook::CallFunction<void>(g_libGTASA + 0x3B0674, chIdx);
}


// [Crestwood] Memoire de streaming. Par defaut GTA mobile ne reserve que 50 Mo (15 Mo si IsLowSpecDevice) :
// le jeu jette alors les modeles en permanence et les objets du mapping DISPARAISSENT (surtout sur les
// telephones "faibles"). On fixe un budget de 512 Mo (ou 1/4 de la RAM du telephone si elle est petite),
// jamais moins de 160 Mo, et on le reimpose avant chaque liberation de memoire (MakeSpaceFor).
#include <unistd.h>
static size_t Crestwood_StreamingBudget()
{
    static size_t s_budget = 0;
    if (!s_budget) {
        const long pages = sysconf(_SC_PHYS_PAGES), psize = sysconf(_SC_PAGESIZE);
        size_t ram = (pages > 0 && psize > 0) ? (size_t)pages * (size_t)psize : (size_t)2048 * 1024 * 1024;
        size_t b = ram / 4;
        // [fix voitures absentes] plafond releve a 768 Mo sur les telephones >= 6 Go de RAM (512 Mo sinon) :
        // avec beaucoup d'objets, le budget plein empechait de charger les modeles de vehicules.
        const size_t cap = (ram >= (size_t)5500 * 1024 * 1024) ? (size_t)768 * 1024 * 1024 : (size_t)512 * 1024 * 1024;
        if (b > cap) b = cap;
        if (b < (size_t)160 * 1024 * 1024) b = (size_t)160 * 1024 * 1024;
        s_budget = b;
    }
    return s_budget;
}
size_t CStreaming_CrestwoodBudget() { return Crestwood_StreamingBudget(); }

void CStreaming::MakeSpaceFor(size_t memoryToCleanInBytes) {
    if (ms_memoryAvailable < Crestwood_StreamingBudget()) ms_memoryAvailable = Crestwood_StreamingBudget();
    auto lastmemused = ms_memoryUsed;
    while (ms_memoryUsed >= ms_memoryAvailable - memoryToCleanInBytes) {
        lastmemused = ms_memoryUsed;
        if (!RemoveLeastUsedModel(0) || lastmemused == ms_memoryUsed) {
            //  DeleteRwObjectsBehindCamera(ms_memoryAvailable - memoryToCleanInBytes);
            return;
        }
    }
}

//
void CStreaming::DeleteRwObjectsBehindCamera(size_t memoryToCleanInBytes) {
    CHook::CallFunction<void>(g_libGTASA + 0x3B4714, memoryToCleanInBytes);
}

// Function name is a little misleading, as it deletes the first entity it can.
bool CStreaming::DeleteLeastUsedEntityRwObject(bool bNotOnScreen, int32 streamingFlags) {
    return CHook::CallFunction<bool>(g_libGTASA + 0x3B4490, bNotOnScreen, streamingFlags);
}

// The name is misleading: It just removes the first model with no references.
bool CStreaming::RemoveLeastUsedModel(int32 streamingFlags) {

    auto streamingInfo = ms_pEndLoadedList->GetPrev();
    for (; streamingInfo != ms_startLoadedList; streamingInfo = streamingInfo->GetPrev()) {
        const auto modelId = GetModelFromInfo(streamingInfo);
        if (!streamingInfo->AreAnyFlagsSetOutOf(streamingFlags)) {
            switch (GetModelType(modelId)) {
                case eModelType::DFF: {
                    if (!CModelInfo::GetModelInfo(modelId)->m_nRefCount) {
                        RemoveModel(modelId);
                        return true;
                    }
                    break;
                }
//                case eModelType::TXD: {
//                    const auto txdId = ModelIdToTXD(modelId);
//                    if (!CTxdStore::GetNumRefs(txdId) && !AreTexturesUsedByRequestedModels(txdId)) {
//                        RemoveModel(modelId);
//                        return true;
//                    }
//                    break;
//                }
                case eModelType::IFP: {
                    const auto animBlockId = ModelIdToIFP(modelId);
                    if (!CAnimManager::GetNumRefsToAnimBlock(animBlockId) && !AreAnimsUsedByRequestedModels(animBlockId)) {
                        RemoveModel(modelId);
                        return true;
                    }
                    break;
                }
//                case eModelType::SCM: {
//                    const auto scmId = ModelIdToSCM(modelId);
//                    if (!CTheScripts::StreamedScripts.m_aScripts[scmId].m_nStatus) {
//                        RemoveModel(modelId);
//                        return true;
//                    }
//                    break;
//                }
            }
        }
    }

    CCamera& TheCamera = *reinterpret_cast<CCamera*>(g_libGTASA + 0x9F86F8);
    if (TheCamera.GetPosition().z - TheCamera.CalculateGroundHeight(eGroundHeightType::ENTITY_BB_BOTTOM) <= 50.0f){
        return DeleteLeastUsedEntityRwObject(false, streamingFlags);
    }
    return false;
}

bool CStreaming::HasVehicleUpgradeLoaded(int32 modelId) {
    return CHook::CallFunction<bool>(g_libGTASA + 0x3B1470, modelId);
//    if (!GetInfo(modelId).IsLoaded())
//        return false;
//
//    assert(modelId <= INT16_MAX);
//    const int16 otherUpgradeModelId = CVehicleModelInfo::ms_linkedUpgrades.FindOtherUpgrade((int16)modelId);
//    return otherUpgradeModelId == -1 || GetInfo(otherUpgradeModelId).IsLoaded();
}

CLink<CEntityGTA*>* CStreaming::AddEntity(CEntityGTA* entity) {
    switch (entity->GetType()) {
        case ENTITY_TYPE_PED:
        case ENTITY_TYPE_VEHICLE:
            return nullptr;
    }

    auto l = ms_rwObjectInstances.Insert(entity);
    if (!l) { // No more entries left
        // Okay, try deleting something now
        for (auto it = ms_rwObjectInstances.GetTailLink().prev; it != &ms_rwObjectInstances.GetHeadLink(); it = it->prev) {
            const auto e = it->data;

            if (!e->m_bImBeingRendered && !e->m_bStreamingDontDelete) {
                e->DeleteRwObject();
                break;
            }
        }

        // Try inserting again, should succeed now because we've deleted something (Ideally anyways)
        VERIFY(l = ms_rwObjectInstances.Insert(entity));
    }
    return l;
}


char *CStreaming::GetModelCDName(int32 index) {
    return CHook::CallFunction<char*>(g_libGTASA + 0x3AD8E4, index);
}

// ---------------------------------------------------------------------------
// Diagnostic appele par le handler de crash (main.cpp). Lecture seule, aucun effet sur le jeu.
// Affiche : les archives .img (ms_files), les fichiers ouverts par le moteur (CdStreamOpen)
// et, pour chaque canal du thread de streaming, la ressource en cours de lecture.
// Crash "OS_FileSetPosition <- CdStreamThread" = lecture dans une archive dont le handle est nul.
// ---------------------------------------------------------------------------
static const char* DiagResourceType(int m, int &rel)
{
    if (m >= RESOURCE_ID_SCM) { rel = m - RESOURCE_ID_SCM; return "SCM"; }
    if (m >= RESOURCE_ID_RRR) { rel = m - RESOURCE_ID_RRR; return "RRR"; }
    if (m >= RESOURCE_ID_IFP) { rel = m - RESOURCE_ID_IFP; return "IFP"; }
    if (m >= RESOURCE_ID_DAT) { rel = m - RESOURCE_ID_DAT; return "DAT"; }
    if (m >= RESOURCE_ID_IPL) { rel = m - RESOURCE_ID_IPL; return "IPL"; }
    if (m >= RESOURCE_ID_COL) { rel = m - RESOURCE_ID_COL; return "COL"; }
    if (m >= RESOURCE_ID_TXD) { rel = m - RESOURCE_ID_TXD; return "TXD"; }
    rel = m;
    return "DFF";
}

void DumpStreamingState()
{
    static volatile int s_busy = 0;
    if (s_busy) return;
    s_busy = 1;

    Log("---- STREAMING : archives (ms_files) ----");
    for (int i = 0; i < (int)TOTAL_IMG_ARCHIVES; i++)
    {
        auto &f = CStreaming::ms_files[i];
        if (f.m_szName[0])
            Log("IMG[%d] '%.39s' handle=0x%08x notPlayerImg=%d", i, f.m_szName, (unsigned)f.m_StreamHandle, (int)f.m_bNotPlayerImg);
    }

    // Table des fichiers ouverts par CdStreamOpen (32 pointeurs) : un slot vide = archive non ouverte
    auto **slots = reinterpret_cast<void **>(g_libGTASA + 0x8E41C8);
    for (int i = 0; i < 32; i++)
        if (slots[i]) Log("slot de stream %d : fichier ouvert", i);

    // Canaux du thread de streaming (CdStreamThread)
    int nStreams = *reinterpret_cast<int *>(g_libGTASA + 0x8E4198);
    auto *streams = *reinterpret_cast<uint8_t **>(g_libGTASA + 0x8E41A0);
    Log("---- STREAMING : %d canaux de lecture ----", nStreams);
    if (streams && nStreams > 0 && nStreams <= 8)
    {
        for (int i = 0; i < nStreams; i++)
        {
            uint8_t *st = streams + i * 0x30;
            uint32_t sector = *reinterpret_cast<uint32_t *>(st + 0x00);
            uint32_t count  = *reinterpret_cast<uint32_t *>(st + 0x04);
            void *hFile     = *reinterpret_cast<void **>(st + 0x28);
            Log("canal %d : secteur=0x%x nb_secteurs=%u hFile=%p", i, sector, count, hFile);
            if (count == 0) continue;

            int shown = 0;
            for (int m = 0; m < (int)RESOURCE_ID_TOTAL && shown < 6; m++)
            {
                auto &info = CStreaming::GetInfo(m);
                if (info.m_nCdSize == count && info.m_nCdPosn == sector)
                {
                    int rel = 0;
                    const char *type = DiagResourceType(m, rel);
                    Log("   -> ressource %d (%s #%d) imgId=%d etat=%d", m, type, rel, (int)info.m_nImgId, (int)info.m_nLoadState);
                    shown++;
                }
            }
        }
    }
    s_busy = 0;
}


// [fix streaming carte] Avant : la carte n'etait rafraichie qu'a l'apparition (spawn) et, en 64 bits seulement,
// toutes les 10 s : en roulant ou apres une teleportation on arrivait donc sur des zones sans carte chargee.
// Maintenant on surveille la position du joueur :
//   - saut > 150 m (teleportation, respawn, entree/sortie d'un lieu) : rechargement immediat autour du joueur ;
//   - deplacement > 40 m (a pied, en voiture, en moto) : nouvelle demande de chargement, 1 fois par seconde max ;
//   - sinon : rafraichissement de securite toutes les 10 s (comportement d'avant).
// Le chargement bloquant (LoadRequestedModels) n'est utilise que pour les gros sauts et le filet de securite.
#define STREAM_LOG(...) Log(__VA_ARGS__)
extern CGame* pGame;
// [diag chute 3] Dit quelles zones de collision couvrent un point et si elles sont chargees.
static void CwDiagCol(const char* tag, CVector at)
{
    auto* pool = *reinterpret_cast<CColPool**>(g_libGTASA + 0x9681e0);   // CColStore::ms_pColPool
    if (!pool) { Log("[diag-col] %s : pas de table de collisions", tag); return; }
    const int size = pool->GetSize();
    if (size <= 0 || size > 2000) { Log("[diag-col] %s : taille de table inattendue (%d)", tag, size); return; }
    int active = 0, covering = 0;
    for (int i = 0; i < size; ++i) {
        ColDef* d = pool->GetAt(i);
        if (!d) continue;
        if (d->m_bActive) active++;
        const CRect& a = d->m_Area;
        if (at.x >= a.left && at.x <= a.right && at.y >= a.bottom && at.y <= a.top) {
            covering++;
            Log("[diag-col] %s : zone %d couvre (%.0f,%.0f) actif=%d requis=%d refs=%d interieur=%d modeles=%d..%d",
                tag, i, at.x, at.y, d->m_bActive, d->m_bCollisionIsRequired, d->m_nRefCount, d->m_bInterior,
                d->m_nModelIdStart, d->m_nModelIdEnd);
        }
    }
    const bool loaded = CHook::CallFunction<bool>(g_libGTASA + 0x3C2AC0, &at, 0);   // CColStore::HasCollisionLoaded
    Log("[diag-col] %s : %d zones, %d actives, %d couvrent le point, collision chargee=%d", tag, size, active, covering, loaded ? 1 : 0);
}

// [fix vehicules charges] Le moteur ne prevoit que 20 places pour les pieces transparentes a dessiner
// (m_alphaList et m_alphaBoatAtomicList) et 200 pour les entites transparentes. Avec des vehicules a
// beaucoup de pieces, c'est trop peu. On ajoute des places libres aux listes, une seule fois.
namespace {
    struct CwAlphaLink { void* obj; void* cb; float z; CwAlphaLink* prev; CwAlphaLink* next; };

    bool CwGrowList(void* lib, const char* symbol, int extra) {
        auto* lnk = static_cast<CwAlphaLink*>(dlsym(lib, symbol));
        if (!lnk) return true;                       // symbole absent : inutile de reessayer
        CwAlphaLink* freeHead = lnk + 2;             // usedHead, usedTail, freeHead, freeTail
        if (!freeHead->next) return false;           // liste pas encore initialisee
        CwAlphaLink* pool = new CwAlphaLink[extra](); // garde pour toute la duree du jeu
        for (int i = 0; i < extra; ++i) {
            CwAlphaLink* n = &pool[i];
            n->next = freeHead->next;
            n->next->prev = n;
            n->prev = freeHead;
            freeHead->next = n;
        }
        Log("[veh] %s : %d places ajoutees", symbol, extra);
        return true;
    }

    void CwGrowAlphaLists() {
        static bool s_atomic = false, s_boat = false, s_entity = false;
        if (s_atomic && s_boat && s_entity) return;
        static void* lib = dlopen("libGame.so", RTLD_NOW | RTLD_NOLOAD);
        if (!lib) return;
        if (!s_atomic) s_atomic = CwGrowList(lib, "_ZN18CVisibilityPlugins11m_alphaListE", 1480);
        if (!s_boat)   s_boat   = CwGrowList(lib, "_ZN18CVisibilityPlugins21m_alphaBoatAtomicListE", 180);
        if (!s_entity) s_entity = CwGrowList(lib, "_ZN18CVisibilityPlugins17m_alphaEntityListE", 800);
    }
}

void Crestwood_StreamWatch()
{
    static uint32_t s_lastRefresh = 0;
    static float    s_lastX = 0.0f, s_lastY = 0.0f;
    static bool     s_hasLast = false;

    if (!pGame) return;
    CwGrowAlphaLists();
    CPlayerPed* pPlayer = pGame->FindPlayerPed();
    if (!pPlayer || !pPlayer->m_pPed) return;

    CVector pos;
    pPlayer->getPosition(&pos);
    if (!(pos.x > -4000.0f && pos.x < 4000.0f && pos.y > -4000.0f && pos.y < 4000.0f)) return;   // position invalide (NaN, hors carte)

    // [sol-diag] Diagnostic « chute dans le vide » : toutes les 2 s, compare la hauteur du joueur au sol que le moteur
    // trouve sous lui (collision). Si le sol est introuvable (-100) ou tres en dessous, la collision de la carte manque.
    {
        static uint32_t s_lastDiag = 0;
        static int      s_diagLines = 0;
        const uint32_t t = GetTickCount();
        if (s_diagLines < 80 && (t - s_lastDiag) > 2000) {
            s_lastDiag = t;
            const float gz = CWorld::FindGroundZForCoord(pos.x, pos.y);
            if (gz < -90.0f || gz < pos.z - 6.0f || pos.z < -20.0f) {
                s_diagLines++;
                Log("[sol-diag] pos=(%.1f, %.1f, %.1f) sol trouve z=%.1f -> %s", pos.x, pos.y, pos.z, gz,
                    (gz < -90.0f) ? "AUCUNE collision sous le joueur" : "sol bien en dessous du joueur");
            }
        }
    }

    // [diag chute 4] Detecte le DEBUT d'une chute (plus de 3 m perdus en 500 ms), sans attendre z < -20.
    {
        static uint32_t s_t = 0;
        static float s_x = 0.0f, s_y = 0.0f, s_z = 0.0f;
        static int s_lines = 0;
        const uint32_t t = GetTickCount();
        if ((t - s_t) >= 500) {
            const bool sameArea = fabsf(pos.x - s_x) < 50.0f && fabsf(pos.y - s_y) < 50.0f;
            if (s_t && sameArea && (s_z - pos.z) > 3.0f && s_lines < 30) {
                s_lines++;
                Log("[diag-chute] debut de chute pos=(%.1f, %.1f, %.1f) perte=%.1f sol=%.1f",
                    pos.x, pos.y, pos.z, s_z - pos.z, CWorld::FindGroundZForCoord(pos.x, pos.y));
                CwDiagCol("chute", pos);
            }
            s_t = t; s_x = pos.x; s_y = pos.y; s_z = pos.z;
        }
    }

    const uint32_t now = GetTickCount();
    if (!s_hasLast) {
        s_hasLast = true;
        s_lastX = pos.x; s_lastY = pos.y; s_lastRefresh = now;
        pGame->RefreshStreamingAt(pos.x, pos.y);
        return;
    }

    const float dx = pos.x - s_lastX, dy = pos.y - s_lastY;
    const float moved = sqrtf(dx * dx + dy * dy);

    // [fix chute dans le vide] La collision de la carte est chargee avec les modeles : si le joueur avance sans
    // chargement bloquant, il arrive sur une zone dont le sol n'est pas encore en memoire et tombe. On force donc :
    //   - un chargement bloquant toutes les 10 s MEME en mouvement (comme avant le suivi de position) ;
    //   - un chargement bloquant immediat (1 fois/s max) des que le moteur ne trouve plus de sol sous le joueur.
    static uint32_t s_lastBlockLoad = 0;
    static uint32_t s_lastGroundCheck = 0;
    bool forceLoad = false;
    if ((now - s_lastGroundCheck) > 500) {
        s_lastGroundCheck = now;
        const float gz = CWorld::FindGroundZForCoord(pos.x, pos.y);
        if ((gz == 20.0f && (pos.z < 17.0f || pos.z > 23.0f)) || pos.z < -20.0f) forceLoad = true;   // pas de sol / deja en train de tomber
    }

    // [fix chute 2] Filet de secours. Les logs montrent "sol trouve z=20.0" pendant les chutes : c'est la valeur
    // par defaut du moteur quand il ne trouve AUCUN sol (l'ancien test gz < -90 ne se declenchait donc jamais).
    // On memorise le dernier endroit sur (sol reel, ou arrivee de teleportation) et on y replace le joueur.
    {
        static CVector s_anchor, s_prev;
        static bool s_hasAnchor = false;
        static int s_rescues = 0;
        static uint32_t s_lastRescue = 0;
        const bool jumped = sqrtf((pos.x - s_prev.x) * (pos.x - s_prev.x) + (pos.y - s_prev.y) * (pos.y - s_prev.y)) > 50.0f;
        s_prev = pos;
        const float g = CWorld::FindGroundZForCoord(pos.x, pos.y);
        const bool realGround = g != 20.0f && fabsf(pos.z - g) < 3.0f;
        if (pos.z > 0.0f && (jumped || realGround)) { s_anchor = pos; s_hasAnchor = true; s_rescues = 0; }

        const float ax = pos.x - s_anchor.x, ay = pos.y - s_anchor.y;
        if (s_hasAnchor && pos.z < -20.0f && ax * ax + ay * ay < 150.0f * 150.0f
                && s_rescues < 5 && (now - s_lastRescue) > 1500 && !pPlayer->IsAPassenger()) {
            s_lastRescue = now;
            s_rescues++;
            CwDiagCol("avant", s_anchor);
            if (s_rescues >= 2) CHook::CallFunction<void>(g_libGTASA + 0x3B31D4, &s_anchor);   // CStreaming::LoadScene : chargement complet
            else                CHook::CallFunction<void>(g_libGTASA + 0x3B3954, &s_anchor);   // LoadSceneCollision
            CColStore::AddCollisionNeededAtPosn(&s_anchor);
            CColStore::LoadCollision(s_anchor, false);
            CColStore::EnsureCollisionIsInMemory(&s_anchor);
            CIplStore::LoadIpls(s_anchor, false);
            CIplStore::EnsureIplsAreInMemory(&s_anchor);
            pGame->LoadRequestedModels();
            CwDiagCol("apres", s_anchor);
            CPhysical* body = pPlayer->IsInVehicle() ? (CPhysical*)pPlayer->GetGtaVehicle() : (CPhysical*)pPlayer->m_pPed;
            if (body) {
                body->ResetMoveSpeed();
                body->SetPosn(s_anchor.x, s_anchor.y, s_anchor.z + 1.5f);
                STREAM_LOG("[stream] chute : joueur replace en (%.0f, %.0f, %.0f), essai %d", s_anchor.x, s_anchor.y, s_anchor.z, s_rescues);
            }
            return;
        }
    }

    if (moved > 150.0f) {                                   // teleportation / respawn
        s_lastX = pos.x; s_lastY = pos.y; s_lastRefresh = now; s_lastBlockLoad = now;
        pGame->RefreshStreamingAt(pos.x, pos.y);
        // [fix chute 3] Sur 64 bits rien ne chargeait la collision a l'arrivee : le joueur tombait avant que le
        // moteur la charge. LoadSceneCollision (fonction du moteur) la charge tout de suite, comme au respawn.
        CHook::CallFunction<void>(g_libGTASA + 0x3B3954, &pos);   // CStreaming::LoadSceneCollision(CVector const&)
        pGame->LoadRequestedModels();
        STREAM_LOG("[stream] saut de %.0f m : rechargement de la carte autour du joueur", moved);
    }
    else if (forceLoad && (now - s_lastBlockLoad) > 1000) {  // sol absent sous le joueur
        s_lastX = pos.x; s_lastY = pos.y; s_lastRefresh = now; s_lastBlockLoad = now;
        pGame->RefreshStreamingAt(pos.x, pos.y);
        CColStore::AddCollisionNeededAtPosn(&pos);
        CColStore::LoadCollision(pos, false);
        CColStore::EnsureCollisionIsInMemory(&pos);
        CIplStore::LoadIpls(pos, false);
        CIplStore::EnsureIplsAreInMemory(&pos);
        pGame->LoadRequestedModels();
        STREAM_LOG("[stream] sol absent en (%.0f, %.0f, %.0f) : chargement force de la collision", pos.x, pos.y, pos.z);
    }
    else if ((now - s_lastBlockLoad) > 10000) {              // filet de securite, aussi en mouvement
        s_lastX = pos.x; s_lastY = pos.y; s_lastRefresh = now; s_lastBlockLoad = now;
        pGame->RefreshStreamingAt(pos.x, pos.y);
        // pas de chargement bloquant ici (saccades) : sol absent et teleportation sont traites au-dessus
    }
    else if (moved > 40.0f && (now - s_lastRefresh) > 1000) {   // le joueur avance
        s_lastX = pos.x; s_lastY = pos.y; s_lastRefresh = now;
        pGame->RefreshStreamingAt(pos.x, pos.y);
    }
    // [fix chute en roulant] Anticipation. Le sol n'etait verifie que SOUS le joueur : a grande vitesse la collision de la
    // zone situee devant le vehicule n'est pas encore en memoire quand on y arrive, et on s'enfonce dans le sol.
    // On estime la vitesse (m/s) et on verifie / charge le sol environ 3 s devant (150 m max).
    {
        static uint32_t s_vT = 0, s_lastAhead = 0;
        static float    s_vX = 0.0f, s_vY = 0.0f;         // derniere position echantillonnee
        static float    s_velX = 0.0f, s_velY = 0.0f;     // vitesse lissee
        static int      s_aheadLogs = 0;
        if (s_vT == 0) { s_vT = now; s_vX = pos.x; s_vY = pos.y; }
        else if ((now - s_vT) >= 250) {
            const float dt  = (now - s_vT) * 0.001f;
            const float ddx = pos.x - s_vX, ddy = pos.y - s_vY;
            if (ddx * ddx + ddy * ddy > 150.0f * 150.0f) { s_velX = 0.0f; s_velY = 0.0f; }   // teleportation
            else { s_velX = s_velX * 0.5f + (ddx / dt) * 0.5f; s_velY = s_velY * 0.5f + (ddy / dt) * 0.5f; }
            s_vT = now; s_vX = pos.x; s_vY = pos.y;
        }
        const float speed = sqrtf(s_velX * s_velX + s_velY * s_velY);
        if (speed > 8.0f && (now - s_lastAhead) > 500) {
            s_lastAhead = now;
            float ahead = speed * 3.0f; if (ahead > 150.0f) ahead = 150.0f;
            const float k  = ahead / speed;
            const float ax = pos.x + s_velX * k, ay = pos.y + s_velY * k;
            if (ax > -2900.0f && ax < 2900.0f && ay > -2900.0f && ay < 2900.0f) {
                const float gzA = CWorld::FindGroundZForCoord(ax, ay);
                const float gzM = CWorld::FindGroundZForCoord((pos.x + ax) * 0.5f, (pos.y + ay) * 0.5f);
                if (gzA < -90.0f || gzM < -90.0f) {                       // sol absent devant : chargement bloquant
                    if ((now - s_lastBlockLoad) > 1000) {
                        s_lastBlockLoad = now;
                        pGame->RefreshStreamingAt(ax, ay);
                        pGame->LoadRequestedModels();
                        if (s_aheadLogs < 40) { s_aheadLogs++; STREAM_LOG("[stream] sol absent devant (%.0f, %.0f) a %.0f m/s : chargement anticipe", ax, ay, speed); }
                    }
                } else if (speed > 15.0f) {
                    pGame->RefreshStreamingAt(ax, ay);                      // demande non bloquante de la zone devant
                }
            }
        }
    }

}
