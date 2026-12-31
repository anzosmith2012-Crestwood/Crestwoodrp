#pragma once
// Morphologie (taille, corpulence, visage) : os deformes le temps du rendu du ped, puis restaures.
// Le serveur envoie un dialogue cache "@morph" : "id,taille,corpulence,visage,menton,nez,machoire,moi" (niveaux 0..4, 2 = normal).
#include "RW/RenderWare.h"
#include "RW/rphanim.h"
#include <cstdio>
#include <map>
#include <mutex>
#include <vector>

namespace Morph {
    struct Values { int h = 2, b = 2, f = 2, chin = 2, nose = 2, jaw = 2; };
    inline std::mutex g_lock;
    inline std::map<int, Values> g_players;          // 0xFFFF = joueur local
    inline std::vector<std::pair<RwMatrix*, RwMatrix>> g_saved;

    inline void Set(const char* msg) {
        int id, self; Values v;
        if (!msg || sscanf(msg, "%d,%d,%d,%d,%d,%d,%d,%d", &id, &v.h, &v.b, &v.f, &v.chin, &v.nose, &v.jaw, &self) != 8) return;
        for (int x : {v.h, v.b, v.f, v.chin, v.nose, v.jaw}) if (x < 0 || x > 4) return;
        std::lock_guard<std::mutex> l(g_lock);
        g_players[self ? 0xFFFF : id] = v;
    }
    inline void Scale(RwV3d& v, float s) { v.x *= s; v.y *= s; v.z *= s; }
    inline RwMatrix* Bone(RpHAnimHierarchy* hier, int boneId) {
        const int i = RpHAnimIDGetIndex(hier, boneId);
        return (i < 0 || i >= hier->numNodes) ? nullptr : &hier->pMatrixArray[i];
    }
    inline void Restore() {
        for (auto& s : g_saved) *s.first = s.second;
        g_saved.clear();
    }
    // Deforme une zone du visage : echelle (sx,sy,sz) autour du pivot c, dans le repere de la tete
    // (x = haut, y = avant, z = cote). Les autres pieces (masques, cheveux) suivent les memes os.
    inline void Feature(RwMatrix* m, const RwMatrix& head, RwV3d c, float sx, float sy, float sz) {
        if (!m || (sx == 1.0f && sy == 1.0f && sz == 1.0f)) return;
        auto dot = [](const RwV3d& a, const RwV3d& b) { return a.x * b.x + a.y * b.y + a.z * b.z; };
        const float r2 = dot(head.right, head.right), u2 = dot(head.up, head.up), a2 = dot(head.at, head.at);
        if (r2 <= 0 || u2 <= 0 || a2 <= 0) return;
        auto warp = [&](RwV3d& v, bool point) {
            RwV3d d = v;
            if (point) { d.x -= head.pos.x; d.y -= head.pos.y; d.z -= head.pos.z; }
            float x = dot(d, head.right) / r2, y = dot(d, head.up) / u2, z = dot(d, head.at) / a2;
            if (point) { x = c.x + (x - c.x) * sx; y = c.y + (y - c.y) * sy; z = c.z + (z - c.z) * sz; }
            else { x *= sx; y *= sy; z *= sz; }
            v = {head.right.x * x + head.up.x * y + head.at.x * z,
                 head.right.y * x + head.up.y * y + head.at.y * z,
                 head.right.z * x + head.up.z * y + head.at.z * z};
            if (point) { v.x += head.pos.x; v.y += head.pos.y; v.z += head.pos.z; }
        };
        warp(m->right, false); warp(m->up, false); warp(m->at, false); warp(m->pos, true);
    }
    inline void Apply(RpHAnimHierarchy* hier, int playerId, bool faceZones) {
        Restore();
        if (!hier || !hier->pMatrixArray || playerId < 0) return;
        Values v;
        {
            std::lock_guard<std::mutex> l(g_lock);
            auto it = g_players.find(playerId);
            if (it == g_players.end()) return;
            v = it->second;
        }
        if (v.h == 2 && v.b == 2 && v.f == 2 && v.chin == 2 && v.nose == 2 && v.jaw == 2) return;
        static const float kHeight[5] = {0.93f, 0.965f, 1.0f, 1.035f, 1.07f};
        static const float kBuild[5]  = {0.88f, 0.94f, 1.0f, 1.12f, 1.25f};
        static const float kFace[5]   = {0.92f, 0.96f, 1.0f, 1.05f, 1.10f};
        for (int i = 0; i < hier->numNodes; ++i)
            g_saved.emplace_back(&hier->pMatrixArray[i], hier->pMatrixArray[i]);

        // corpulence : on elargit autour de l'axe de l'os (axe "right")
        static const int kBody[] = {1, 2, 3, 4, 22, 23, 32, 33, 41, 42, 51, 52, 301, 302};
        for (int id : kBody)
            if (RwMatrix* m = Bone(hier, id)) { Scale(m->up, kBuild[v.b]); Scale(m->at, kBuild[v.b]); }
        // visage : les os 5 a 8 grandissent autour du meme pivot (la tete), sinon le visage se dechire
        if (RwMatrix* head = Bone(hier, 5)) {
            const RwMatrix ref = *head;
            for (int id : {5, 6, 7, 8})
                Feature(Bone(hier, id), ref, {0.0f, 0.0f, 0.0f}, kFace[v.f], kFace[v.f], kFace[v.f]);
        }
        // menton (os 8), nez (os 6), machoire (os 7) : zones creees dans male.dff / female.dff
        static const float kChin[5] = {0.78f, 0.89f, 1.0f, 1.14f, 1.30f};
        static const float kNose[5] = {0.82f, 0.91f, 1.0f, 1.09f, 1.18f};
        static const float kJaw[5]  = {0.86f, 0.93f, 1.0f, 1.08f, 1.17f};
        if (faceZones)
            if (RwMatrix* head = Bone(hier, 5)) {
                const RwMatrix ref = *head;
                Feature(Bone(hier, 8), ref, {0.014f, 0.073f, 0.004f}, kChin[v.chin], kChin[v.chin], kChin[v.chin]);
                Feature(Bone(hier, 6), ref, {0.068f, 0.108f, 0.007f}, kNose[v.nose], kNose[v.nose], kNose[v.nose]);
                Feature(Bone(hier, 7), ref, {0.029f, 0.032f, 0.002f}, 1.0f, 1.0f, kJaw[v.jaw]);
            }
        // taille : tout le corps, en gardant les pieds au sol
        RwMatrix* left = Bone(hier, 43);
        RwMatrix* right = Bone(hier, 53);
        if (v.h != 2 && left && right) {
            const float s = kHeight[v.h];
            const RwV3d p = {(left->pos.x + right->pos.x) * 0.5f, (left->pos.y + right->pos.y) * 0.5f,
                             (left->pos.z < right->pos.z ? left->pos.z : right->pos.z) - 0.1f};
            for (int i = 0; i < hier->numNodes; ++i) {
                RwMatrix& m = hier->pMatrixArray[i];
                Scale(m.right, s); Scale(m.up, s); Scale(m.at, s);
                m.pos = {p.x + (m.pos.x - p.x) * s, p.y + (m.pos.y - p.y) * s, p.z + (m.pos.z - p.z) * s};
            }
        }
    }
}
