#pragma once
// Morphologie (taille, corpulence, ventre) : os deformes le temps du rendu du ped, puis restaures.
// Le serveur envoie un dialogue cache "@morph" : "id,taille,corpulence,ventre,-,-,-,moi" (niveaux 0..4, 2 = normal).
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
    inline void Apply(RpHAnimHierarchy* hier, int playerId) {
        Restore();
        if (!hier || !hier->pMatrixArray || playerId < 0) return;
        Values v;
        {
            std::lock_guard<std::mutex> l(g_lock);
            auto it = g_players.find(playerId);
            if (it == g_players.end()) return;
            v = it->second;
        }
        // Le visage (tete, menton, nez, machoire) n'est plus deforme.
        if (v.h == 2 && v.b == 2 && v.f == 2) return;
        static const float kHeight[5] = {0.93f, 0.965f, 1.0f, 1.035f, 1.07f};
        static const float kBuild[5]  = {0.88f, 0.94f, 1.0f, 1.12f, 1.25f};
        for (int i = 0; i < hier->numNodes; ++i)
            g_saved.emplace_back(&hier->pMatrixArray[i], hier->pMatrixArray[i]);

        // corpulence : on elargit autour de l'axe de l'os (axe "right")
        static const int kBody[] = {1, 2, 3, 4, 22, 23, 32, 33, 41, 42, 51, 52, 301, 302};
        for (int id : kBody)
            if (RwMatrix* m = Bone(hier, id)) { Scale(m->up, kBuild[v.b]); Scale(m->at, kBuild[v.b]); }
        // ventre : os 2 (taille) et un peu l'os 3 (haut du ventre), pousses vers l'avant.
        // Repere de l'os : right = haut, up = avant, at = cote. Le dos (kBack) reste en place.
        static const float kBelly[5] = {0.90f, 0.95f, 1.0f, 1.30f, 1.65f};
        const float kBack = -0.05f;
        auto belly = [&](int id, float part) {
            RwMatrix* m = Bone(hier, id);
            if (!m || v.f == 2) return;
            const float s = 1.0f + (kBelly[v.f] - 1.0f) * part;
            const float shift = kBack * (1.0f - s);
            m->pos.x += m->up.x * shift; m->pos.y += m->up.y * shift; m->pos.z += m->up.z * shift;
            Scale(m->up, s);
            Scale(m->at, 1.0f + (s - 1.0f) * 0.25f);
        };
        belly(2, 1.0f);
        belly(3, 0.3f);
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
