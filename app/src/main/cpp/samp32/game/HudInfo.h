#pragma once

// [Crestwood] Panneau d'infos NATIF en haut a droite (ImGui, sans WebView ni CEF).
//   ligne 1 : [lieu] | [heure] | [CrestCoins]
//   ligne 2 : argent en poche (la pastille s'adapte a la largeur du montant : jamais coupe)
//   ligne 3 : [ID du compte]  [arme + munitions]   <- sur la MEME ligne, alignees a droite
//   ligne 4 : etoiles de recherche
// Arme : NOM de l arme (pas de logo) + chargeur / reserve. Toucher = arme suivante, appui long = arme precedente.
// Donnees : argent / arme / munitions lus directement dans le jeu ; ID, CrestCoins, recherche et lieu
//   viennent du dialogue serveur "@hudv" (9516) relaye par SAMP.java -> HudInfo::SetServerData.
class ImGuiRenderer;

namespace HudInfo
{
    void Render(ImGuiRenderer* renderer);
    bool OnTouch(int type, int finger, int x, int y);
    // thread Java ; -1 = inchange ; location nullptr/"" = inchange
    void SetServerData(int account, int coins, int wanted, const char* location);
}
