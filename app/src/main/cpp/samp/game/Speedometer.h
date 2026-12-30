#pragma once

// [Crestwood] Compteur de vitesse NATIF (ImGui, sans WebView ni CEF).
//  - arc a graduations + vitesse en grand (zeros de tete attenues) + KM/H
//  - rangee d'etat : info, moteur, phares, verrou, jauge de carburant
//  - boutons : SORTIR, VERROU, PHARES, KLAXON (maintenu), CEINTURE (conducteur ; passager = SORTIR seul)
//  - carburant / ceinture : dialogue serveur "@hudv" (id 9516) relaye par SAMP.java -> Speedometer::SetServerData
class ImGuiRenderer;

namespace Speedometer
{
    void Render(ImGuiRenderer* renderer);
    bool OnTouch(int type, int finger, int x, int y);
    void SetServerData(int fuel, int belt, int lock);   // thread Java ; fuel 0..100, belt / lock 0/1 (-1 = inchange)
}
