#pragma once

#include <cstdint>

// ============================================================
// SkinBodies - corps du systeme de vetements.
//
// [v13] Les corps Homme / Femme du pack Utgawa (assets/clothes/south/maleskin|femaleskin)
// ont leurs PROPRES emplacements : ils sont charges au demarrage du jeu (SouthModelLoader::PreloadBodies),
// avant qu'aucun perso n'existe, a la place des skins 289 (homme) et 12 (femme) de la data.
// Les corps 163 / 9 / 7 de la data (ancien systeme) ne sont plus utilises pour les vetements :
// le serveur convertit les anciens comptes (163/7 -> 289, 9 -> 12).
//
//   genre 0 : Homme  -> skin 289 (corps male.dff de l'APK)
//   genre 1 : Femme  -> skin 12  (corps female.dff de l'APK)
// Le genre est choisi a l'inscription (serveur) ; le panneau de vetements ne le change plus.
// Pour changer d'emplacement : modifier kMale / kFemale ici ET CLOTH_SKIN_MALE / CLOTH_SKIN_FEMALE
// dans server/basicgm/basicgm1.pwn (les deux doivent etre des skins SA-MP valides).
// ============================================================

namespace SkinBodies
{
    constexpr uint16_t kMale    = 289;   // corps Homme de l'APK
    constexpr uint16_t kFemale  = 12;    // corps Femme de l'APK
    // anciens corps (data du jeu) encore reconnus pour les comptes pas encore convertis
    constexpr uint16_t kOldMale    = 163;
    constexpr uint16_t kOldFemale  = 9;
    constexpr uint16_t kOldMale2   = 7;

    constexpr int kGenderCount = 2;

    constexpr uint16_t ModelOfGender(int gender)
    {
        return gender == 1 ? kFemale : kMale;
    }

    constexpr int GenderOfModel(uint16_t model)
    {
        return (model == kFemale || model == kOldFemale) ? 1 : 0;
    }

    constexpr bool IsValidGender(int gender) { return gender >= 0 && gender < kGenderCount; }
    constexpr bool IsFemaleGender(int gender) { return gender == 1; }

    // Skins civils du systeme de vetements.
    constexpr bool IsCivilBody(uint16_t model)
    {
        return model == kMale || model == kFemale || model == kOldMale || model == kOldFemale || model == kOldMale2;
    }

    // Corps charge depuis l'APK (emplacement dedie).
    constexpr bool IsApkBody(uint16_t model) { return model == kMale || model == kFemale; }

    // Catalogue utilise : homme -> catalogue 163, femme -> catalogue 9 (memes noms de pieces).
    constexpr uint16_t ClothesBase(uint16_t model)
    {
        return (model == kFemale || model == kOldFemale) ? kOldFemale : (IsCivilBody(model) ? kOldMale : model);
    }
}
