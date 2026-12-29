#pragma once

// [Crestwood] Barre d'objets rapides NATIVE (ImGui, sans WebView ni CEF).
//  - 6 emplacements en bas au centre, numero en haut a gauche, "+" si vide, icone + quantite si rempli
//  - toucher un emplacement rempli -> /hotbar <n>  (meme commande que l'ancien HUD HTML)
//  - bouton "grille" a droite : replie / deplie la barre
//  - donnees : dialogue serveur "@hotbar" (id 9840) relaye par SAMP.java -> Hotbar::Set(json)
//    json : {"slots":[["eau_kirene",3],["",0],...],"show":1}
// OnTouch est appele depuis AND_TouchEvent_hook (game/hooks.cpp) et retourne true si la touche est consommee.
class ImGuiRenderer;

namespace Hotbar
{
    void Render(ImGuiRenderer* renderer);
    bool OnTouch(int type, int finger, int x, int y);
    void Set(const char* json);   // thread Java
}
