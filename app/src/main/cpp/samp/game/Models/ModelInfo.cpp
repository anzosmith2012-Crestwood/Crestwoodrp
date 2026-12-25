//
// Created by x1y2z on 07.03.2023.
//

#include "ModelInfo.h"
#include "../vendor/armhook/patch.h"
#include "log.h"

void Log(const char* fmt, ...);

CVehicleModelInfo* CModelInfo::AddVehicleModel(int index)
{
    auto& pInfo = CModelInfo::ms_vehicleModelInfoStore.AddItem();

    ((void(*)(CVehicleModelInfo*))(g_libGTASA + 0x533338))(&pInfo); // CBaseModelInfo::CBaseModelInfo();

    pInfo.vtable = g_libGTASA + 0x822910;

    ((void(*)(CVehicleModelInfo*))(*(uintptr_t*)(pInfo.vtable +  0x1C*2)))(&pInfo);

    CModelInfo::SetModelInfo(index, &pInfo);
    return &pInfo;
}

CPedModelInfo* CModelInfo::AddPedModel(int index)
{

    auto& pInfo = CModelInfo::ms_pedModelInfoStore.AddItem();

    ((void(*)(CPedModelInfo*))(g_libGTASA +  0x5304DC))(&pInfo); // CBaseModelInfo::CBaseModelInfo();

    pInfo.vtable = g_libGTASA + 0x822858;

    ((void(*)(CPedModelInfo*))(*(uintptr_t*)(pInfo.vtable + 0x1C*2)))(&pInfo);

    CModelInfo::SetModelInfo(index, &pInfo);
    return &pInfo;
}

CDamageAtomicModelInfo* CModelInfo::AddDamageAtomicModel(int32 index)
{
    return CHook::CallFunction<CDamageAtomicModelInfo*>(g_libGTASA + 0x531B4C, index);
}

CAtomicModelInfo* CModelInfo::AddAtomicModel(int index)
{
    auto& pInfo = ms_atomicModelInfoStore.AddItem();

    ((void(*)(CAtomicModelInfo*))(g_libGTASA + 0x5304DC))(&pInfo);

    pInfo.vtable = g_libGTASA + 0x822390;

    ((void(*)(CAtomicModelInfo*))(*(uintptr_t*)(pInfo.vtable + 0x1C*2)))(&pInfo);

    CModelInfo::SetModelInfo(index, &pInfo);
    return &pInfo;
}

void CModelInfo::Initialise() {
    memset(ms_modelInfoPtrs, 0, sizeof(ms_modelInfoPtrs));

}

// [Crestwood] Plantage SIGSEGV dans CModelInfo::GetModelInfo (appele par CFileLoader::LoadCollisionFile) :
// la zone de collision fournissait un premier index negatif, le jeu lisait donc avant le debut de ms_modelInfoPtrs.
static void* (*GetModelInfoRange_orig)(const char*, int, int) = nullptr;
static void* GetModelInfoRange_hook(const char* name, int first, int last)
{
    const int maxId = (int)CModelInfo::NUM_MODEL_INFOS - 1;
    if (first < 0 || last > maxId) {
        static int logged = 0;
        if (logged < 20) { logged++; Log("[modelinfo] plage invalide %d..%d pour '%s' : corrigee", first, last, name ? name : "?"); }
        if (first < 0) first = 0;
        if (last > maxId) last = maxId;
    }
    return GetModelInfoRange_orig(name, first, last);
}

void CModelInfo::injectHooks()
{
    CHook::Write(g_libGTASA +  0xA76CF0, &CModelInfo::ms_atomicModelInfoStore);
    CHook::Write(g_libGTASA +  0x83B180, &CModelInfo::ms_pedModelInfoStore);
    CHook::Write(g_libGTASA +  0xB719E8, &CModelInfo::ms_vehicleModelInfoStore);
    CHook::Write(g_libGTASA + 0x8373A8, &CModelInfo::ms_modelInfoPtrs);

    CHook::Redirect("_ZN10CModelInfo11AddPedModelEi", &CModelInfo::AddPedModel);
    CHook::Redirect("_ZN10CModelInfo15AddVehicleModelEi", &CModelInfo::AddVehicleModel);
    CHook::Redirect("_ZN10CModelInfo14AddAtomicModelEi", &CModelInfo::AddAtomicModel);
    CHook::InlineHook("_ZN10CModelInfo12GetModelInfoEPKcii", &GetModelInfoRange_hook, &GetModelInfoRange_orig);
}
