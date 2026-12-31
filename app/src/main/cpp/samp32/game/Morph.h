#pragma once
// Morphologie (taille, corpulence, ventre) : os deformes le temps du rendu du ped, puis restaures.
// Le serveur envoie un dialogue cache "@morph" : "id,taille,corpulence,ventre,-,-,-,moi" (niveaux 0..4, 2 = normal).
#include "RW/RenderWare.h"
#include "RW/rphanim.h"
#include <cmath>
#include <cstdio>
#include <map>
#include <mutex>
#include <vector>

namespace Morph {
    struct Values { int h = 50, b = 50, f = 50, seat = 50, x = 50, y = 50; };   // 0..100, 50 = normal
    inline std::mutex g_lock;
    inline std::map<int, Values> g_players;          // 0xFFFF = joueur local
    inline std::vector<std::pair<RwMatrix*, RwMatrix>> g_saved;

    inline void Set(const char* msg) {
        int id, self; Values v;
        if (!msg || sscanf(msg, "%d,%d,%d,%d,%d,%d,%d,%d", &id, &v.h, &v.b, &v.f, &v.seat, &v.x, &v.y, &self) != 8) return;
        for (int n : {v.h, v.b, v.f, v.seat}) if (n < 0 || n > 100) return;
        std::lock_guard<std::mutex> l(g_lock);
        g_players[self ? 0xFFFF : id] = v;
    }
    inline void Scale(RwV3d& v, float s) { v.x *= s; v.y *= s; v.z *= s; }
    inline RwMatrix* Bone(RpHAnimHierarchy* hier, int boneId) {
        const int i = RpHAnimIDGetIndex(hier, boneId);
        return (i < 0 || i >= hier->numNodes) ? nullptr : &hier->pMatrixArray[i];
    }
    inline float Mix(int n, float lo, float hi) {
        return n < 50 ? lo + (1.0f - lo) * n / 50.0f : 1.0f + (hi - 1.0f) * (n - 50) / 50.0f;
    }
    inline float Dot(const RwV3d& a, const RwV3d& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    inline void Add(RwV3d& a, const RwV3d& d, float k) { a.x += d.x * k; a.y += d.y * k; a.z += d.z * k; }
    // etire l'os le long de la direction monde d (unitaire), autour du point c
    inline void Stretch(RwMatrix& m, const RwV3d& d, const RwV3d& c, float s) {
        const RwV3d rel = {m.pos.x - c.x, m.pos.y - c.y, m.pos.z - c.z};
        Add(m.right, d, (s - 1.0f) * Dot(m.right, d));
        Add(m.up, d, (s - 1.0f) * Dot(m.up, d));
        Add(m.at, d, (s - 1.0f) * Dot(m.at, d));
        Add(m.pos, d, (s - 1.0f) * Dot(rel, d));
    }
    // hanches et fesses : avant = du pied vers les orteils, donc independant des axes des os
    inline void Seat(RpHAnimHierarchy* hier, int level) {
        RwMatrix* pelvis = Bone(hier, 1);
        RwMatrix* lt = Bone(hier, 41); RwMatrix* rt = Bone(hier, 51);
        RwMatrix* foot = Bone(hier, 43); RwMatrix* toe = Bone(hier, 44);
        if (level == 50 || !pelvis || !lt || !rt || !foot || !toe) return;
        RwV3d front = {toe->pos.x - foot->pos.x, toe->pos.y - foot->pos.y, 0.0f};
        const float len = std::sqrt(Dot(front, front));
        if (len < 0.001f) return;
        front = {front.x / len, front.y / len, 0.0f};
        const RwV3d side = {-front.y, front.x, 0.0f};
        const RwV3d hip = {(lt->pos.x + rt->pos.x) * 0.5f, (lt->pos.y + rt->pos.y) * 0.5f, (lt->pos.z + rt->pos.z) * 0.5f};
        RwV3d anchor = hip;
        Add(anchor, front, 0.08f);
        Stretch(*pelvis, front, anchor, Mix(level, 0.90f, 1.35f));
        Stretch(*pelvis, side, hip, Mix(level, 0.95f, 1.12f));
        for (RwMatrix* t : {lt, rt}) Stretch(*t, front, anchor, Mix(level, 0.97f, 1.10f));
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
        if (v.h == 50 && v.b == 50 && v.f == 50 && v.seat == 50) return;
        const float height = Mix(v.h, 0.93f, 1.07f);
        const float build = Mix(v.b, 0.88f, 1.18f);   // maximum reduit : le corps perce moins les habits
        const float stomach = Mix(v.f, 0.90f, 1.45f);
        for (int i = 0; i < hier->numNodes; ++i)
            g_saved.emplace_back(&hier->pMatrixArray[i], hier->pMatrixArray[i]);

        // corpulence : on elargit autour de l'axe de l'os (axe "right")
        static const int kBody[] = {1, 2, 3, 4, 22, 23, 32, 33, 41, 42, 51, 52, 301, 302};
        for (int id : kBody)
            if (RwMatrix* m = Bone(hier, id)) { Scale(m->up, build); Scale(m->at, build); }
        // ventre : os 2 (taille) et un peu l'os 3 (haut du ventre), pousses vers l'avant.
        // Repere de l'os : right = haut, up = avant, at = cote. Le dos (kBack) reste en place.
        const float kBack = -0.05f;
        auto belly = [&](int id, float part) {
            RwMatrix* m = Bone(hier, id);
            if (!m || v.f == 50) return;
            const float s = 1.0f + (stomach - 1.0f) * part;
            const float shift = kBack * (1.0f - s);
            m->pos.x += m->up.x * shift; m->pos.y += m->up.y * shift; m->pos.z += m->up.z * shift;
            Scale(m->up, s);
            Scale(m->at, 1.0f + (s - 1.0f) * 0.25f);
        };
        belly(2, 1.0f);
        belly(3, 0.3f);
        Seat(hier, v.seat);
        // taille : tout le corps, en gardant les pieds au sol
        RwMatrix* left = Bone(hier, 43);
        RwMatrix* right = Bone(hier, 53);
        if (v.h != 50 && left && right) {
            const float s = height;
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
