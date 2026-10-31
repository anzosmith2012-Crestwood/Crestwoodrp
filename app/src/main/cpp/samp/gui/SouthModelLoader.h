//
// Shared character model loading — one mega-DFF + TXD set per gender.
//
// This is loaded ONCE per gender for the whole session, not per player. Every
// player of that gender renders from the same RpClump and the same texture
// dictionary; per-player differences are material texture swaps only. That is
// what keeps 100-200 players affordable — the geometry and base textures cost
// the same for 1 player as for 200.
//
// Assets live under <storage>/custom/{male,female}skin/ :
//   *.txd  — merged into the ped model's texture dictionary
//   *.dff  — the mega clump (all clothing meshes, one geometry, N materials)
//

#pragma once

#include <string>

// [fix crash connexion] Chargements APK lances au demarrage, depuis MainLoop, juste apres la connexion.
// Le logcat montre que ces appels (CStreaming::TryLoadModel -> LoadRequestedModels, remplacement de ped,
// lecture de DFF de 2,5 a 3,5 Mo) font planter le jeu dans le moteur / le pilote graphique.
// 0 = desactive (le serveur continue de creer les objets 1862 / 2226 avec le modele d'origine de la data).
// Reactiver UN par UN (-DCW_APK_PRELOAD_OBJECTS=1) pour retrouver lequel pose probleme.
#ifndef CW_APK_PRELOAD_BODIES
#define CW_APK_PRELOAD_BODIES 0    // corps 289 / 12 (echoue deja : "no anim hierarchy on DFF")
#endif
#ifndef CW_APK_PRELOAD_OBJECTS
#define CW_APK_PRELOAD_OBJECTS 0   // LSPD 1862, JBL 2226
#endif

#include "game/common.h"

class SouthModelLoader {
public:
    // Loads and installs the model for this gender. Idempotent — a second call
    // returns true immediately. err always carries a human-readable step trace.
    static bool LoadForModel(int modelId, std::string& err);
    static bool IsLoaded(int modelId);

    // [v13] Charge les corps Homme / Femme de l'APK dans leurs emplacements dedies
    // (SkinBodies::kMale / kFemale) au demarrage du jeu, avant le premier spawn.
    // A appeler a chaque image jusqu'a ce qu'elle renvoie true (quelques essais max).
    static bool PreloadBodies();
    // [v14] remplace un modele d'objet (atomic) par assets/models/<asset>/model.dff|txd|col
    static bool ReplaceObjectModel(int modelId, const char* asset, float drawDist, std::string& err);
    static bool PreloadObjects();

    // Absolute skin asset directory for a model id (may not exist yet).
    static bool GetSkinDir(int modelId, char* out, size_t outSize);

    // Frees the cached source clump for a gender (does not un-replace the
    // model — the game keeps rendering the installed clone).
    static void ReleaseSource(int modelId);
    static void Shutdown();
};
