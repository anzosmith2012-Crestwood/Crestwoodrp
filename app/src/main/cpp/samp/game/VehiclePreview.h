#pragma once

// Photos des vehicules du joueur, rendues par le moteur et dessinees sous le panneau garage natif.
namespace VehiclePreview
{
    void Set(const char* slots);   // thread Java ; vide = fermer
    void Process();                // thread du jeu, hors rendu : cree les photos (une par image)
    void Render();                 // pendant la frame ImGui
}
