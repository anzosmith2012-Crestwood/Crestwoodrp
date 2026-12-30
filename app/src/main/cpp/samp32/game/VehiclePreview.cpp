#include <jni.h>
#include <cstdio>
#include <cstring>
#include <map>
#include <mutex>
#include <string>
#include <vector>

#include "../main.h"
#include "game.h"
#include "RW/RenderWare.h"
#include "imgui.h"
#include "VehiclePreview.h"

extern CSnapShotHelper* pSnapShotHelper;

namespace
{
    // rectangle et zone visible en fractions de l'ecran (0..1)
    struct Slot { int model, c1, c2; float x, y, w, h, cx0, cy0, cx1, cy1; };

    std::mutex g_mutex;
    std::vector<Slot> g_slots;
    std::map<unsigned long long, RwTexture*> g_photos;   // thread du jeu uniquement

    constexpr uint32_t BACKGROUND = 0x111B30FF;          // meme bleu nuit que NativeGaragePanel.PHOTO_BG

    unsigned long long Key(const Slot& s)
    {
        return (static_cast<unsigned long long>(s.model) << 32) | ((s.c1 & 0xFFFF) << 16) | (s.c2 & 0xFFFF);
    }

    std::vector<Slot> Slots()
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        return g_slots;
    }
}

void VehiclePreview::Set(const char* text)
{
    std::vector<Slot> list;
    while (text && *text && list.size() < 16)
    {
        Slot s{};
        if (sscanf(text, "%d %d %d %f %f %f %f %f %f %f %f", &s.model, &s.c1, &s.c2, &s.x, &s.y, &s.w, &s.h,
                   &s.cx0, &s.cy0, &s.cx1, &s.cy1) == 11 && s.model >= 400 && s.w > 0.0f && s.h > 0.0f)
            list.push_back(s);
        text = strchr(text, ';');
        if (text) ++text;
    }
    std::lock_guard<std::mutex> lock(g_mutex);
    g_slots.swap(list);
}

void VehiclePreview::Process()
{
    const std::vector<Slot> slots = Slots();
    if (slots.empty())   // garage ferme : on libere les textures
    {
        for (auto& photo : g_photos)
            if (photo.second) RwTextureDestroy(photo.second);
        g_photos.clear();
        return;
    }
    if (!pSnapShotHelper) return;
    for (const Slot& s : slots)
    {
        if (g_photos.count(Key(s))) continue;
        CVector rot{ -12.0f, 0.0f, -40.0f };
        g_photos[Key(s)] = pSnapShotHelper->CreateVehicleSnapShot(s.model, BACKGROUND, &rot, 0.9f, s.c1, s.c2);
        return;          // une seule par image pour ne pas figer le jeu
    }
}

void VehiclePreview::Render()
{
    const std::vector<Slot> slots = Slots();
    if (slots.empty()) return;
    ImDrawList* list = ImGui::GetBackgroundDrawList();
    const ImVec2 screen = ImGui::GetIO().DisplaySize;
    for (const Slot& s : slots)
    {
        const ImVec2 a(s.x * screen.x, s.y * screen.y);
        const float w = s.w * screen.x, h = s.h * screen.y;
        list->PushClipRect(ImVec2(s.cx0 * screen.x, s.cy0 * screen.y), ImVec2(s.cx1 * screen.x, s.cy1 * screen.y));
        list->AddRectFilled(a, ImVec2(a.x + w, a.y + h), IM_COL32(0x11, 0x1B, 0x30, 0xFF));
        auto photo = g_photos.find(Key(s));
        if (photo != g_photos.end() && photo->second)
        {
            // la photo est carree : on garde la bande centrale, ou se trouve le vehicule
            float band = h / w;
            if (band < 0.6f) band = 0.6f;
            if (band > 1.0f) band = 1.0f;
            const float dw = (h / band < w) ? h / band : w;
            const float dh = dw * band;
            const ImVec2 p(a.x + (w - dw) * 0.5f, a.y + (h - dh) * 0.5f);
            list->AddImage(reinterpret_cast<ImTextureID>(photo->second->raster), p, ImVec2(p.x + dw, p.y + dh),
                           ImVec2(0.0f, 0.5f - band * 0.5f), ImVec2(1.0f, 0.5f + band * 0.5f));
        }
        list->PopClipRect();
    }
}

extern "C" JNIEXPORT void JNICALL Java_com_gta_game32_SAMP_setVehiclePreviews(JNIEnv* env, jobject, jstring data)
{
    if (!data) { VehiclePreview::Set(nullptr); return; }
    const char* text = env->GetStringUTFChars(data, nullptr);
    VehiclePreview::Set(text);
    if (text) env->ReleaseStringUTFChars(data, text);
}
