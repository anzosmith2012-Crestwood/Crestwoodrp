#pragma once
// [Crestwood] Disposition des boutons de jeu, modifiable par le joueur (/boutons).
// Fichiers IDENTIQUES dans samp/ et samp32/.
class ImGuiRenderer;

namespace ButtonLayout
{
    // position (pixels), rayon et opacite (0..1) du bouton lie a un widget du jeu ; false = bouton non gere
    bool Get(int widgetId, bool inVehicle, float& x, float& y, float& r, float& alpha);
    bool GetPassenger(float& x, float& y, float& r, float& alpha);
    bool Editing();
    void ToggleEditor();
    void Render(ImGuiRenderer* renderer);
    bool OnTouch(int type, int finger, int x, int y);
}
