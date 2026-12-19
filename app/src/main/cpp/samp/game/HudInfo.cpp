// Panneau d'infos natif (voir HudInfo.h).
#include "main.h"
#include "game/game.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "HudInfo.h"
#include "gui/CharacterCreator.h"

#include <atomic>
#include <cfloat>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <mutex>
#include <string>

extern CGame* pGame;
extern CNetGame* pNetGame;
void HudPad_SetControl(int control, bool pressed);        // game/pad.cpp (13 = arme suivante, 14 = precedente)

namespace
{
    // ---------------------------------------------------------------- donnees
    std::mutex       s_mutex;
    std::string      s_location = "Los Santos";
    std::atomic<int> s_account{0};
    std::atomic<int> s_coins{0};
    std::atomic<int> s_wanted{0};

    // ---------------------------------------------------------------- geometrie (relue par OnTouch)
    struct Rect { float x0 = 0, y0 = 0, x1 = 0, y1 = 0; bool In(float x, float y) const { return x >= x0 && x <= x1 && y >= y0 && y <= y1; } };
    Rect  s_weaponRect;
    bool  s_weaponShown = false;
    bool  s_weaponDown = false;
    int   s_finger = -1;
    float s_downAt = 0.0f;
    float s_press = 0.0f;

    // animation de l'argent (defilement + petit "pop")
    int   s_money = 0, s_moneyFrom = 0;
    float s_moneyShown = 0.0f, s_moneyAt = -10.0f;
    bool  s_moneyInit = false;

    float NowSec()
    {
        using namespace std::chrono;
        return (float)(duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count() % 3600000) / 1000.0f;
    }

    ImU32 Col(int r, int g, int b, float a)
    {
        if (a < 0.0f) a = 0.0f;
        if (a > 1.0f) a = 1.0f;
        return IM_COL32(r, g, b, (int)(a * 255.0f));
    }

    // 1234567 -> "1 234 567"
    void FormatMoney(int v, char* out, size_t n)
    {
        char raw[24];
        snprintf(raw, sizeof raw, "%d", v < 0 ? -v : v);
        const int len = (int)strlen(raw);
        size_t o = 0;
        if (v < 0 && o + 1 < n) out[o++] = '-';
        for (int i = 0; i < len && o + 2 < n; ++i)
        {
            if (i > 0 && (len - i) % 3 == 0) out[o++] = ' ';
            out[o++] = raw[i];
        }
        out[o] = 0;
    }

    // ---------------------------------------------------------------- icones vectorielles
    void IcoPin(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->PathArcTo(ImVec2(x, y - s * 0.12f), s * 0.34f, 2.62f, 6.80f, 14);
        d->PathLineTo(ImVec2(x, y + s * 0.50f));
        d->PathStroke(c, true, t);
        d->AddCircleFilled(ImVec2(x, y - s * 0.12f), s * 0.11f, c, 10);
    }
    void IcoClock(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddCircle(ImVec2(x, y), s * 0.44f, c, 20, t);
        d->AddLine(ImVec2(x, y), ImVec2(x, y - s * 0.26f), c, t);
        d->AddLine(ImVec2(x, y), ImVec2(x + s * 0.18f, y + s * 0.10f), c, t);
    }
    void IcoCoin(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddCircle(ImVec2(x, y), s * 0.44f, c, 20, t);
        d->PathArcTo(ImVec2(x, y), s * 0.22f, 0.75f, 5.53f, 12);
        d->PathStroke(c, false, t);
    }
    void IcoId(ImDrawList* d, float x, float y, float s, ImU32 c, float t)
    {
        d->AddRect(ImVec2(x - s * 0.46f, y - s * 0.34f), ImVec2(x + s * 0.46f, y + s * 0.34f), c, s * 0.08f, 15, t);
        d->AddCircle(ImVec2(x - s * 0.22f, y - s * 0.06f), s * 0.09f, c, 10, t);
        d->AddLine(ImVec2(x - s * 0.36f, y + s * 0.22f), ImVec2(x - s * 0.08f, y + s * 0.22f), c, t);
        d->AddLine(ImVec2(x + s * 0.08f, y - s * 0.10f), ImVec2(x + s * 0.34f, y - s * 0.10f), c, t);
        d->AddLine(ImVec2(x + s * 0.08f, y + s * 0.10f), ImVec2(x + s * 0.34f, y + s * 0.10f), c, t);
    }
    void Star(ImDrawList* d, float cx, float cy, float r, ImU32 c)
    {
        ImVec2 p[10];
        for (int i = 0; i < 10; ++i)
        {
            const float a = -1.5708f + i * 0.62832f;
            const float rr = (i % 2 == 0) ? r : r * 0.42f;
            p[i] = ImVec2(cx + std::cos(a) * rr, cy + std::sin(a) * rr);
        }
        for (int i = 0; i < 10; ++i)
            d->AddTriangleFilled(ImVec2(cx, cy), p[i], p[(i + 1) % 10], c);
    }

    // ---------------------------------------------------------------- lecture du jeu
    struct Live
    {
        bool ok = false;
        int  money = 0;
        int  weapon = 0, clip = 0, reserve = 0;
    };

    bool Read(Live& lv)
    {
        if (!pGame || !pNetGame) return false;
        if (CharacterCreator::IsVisible()) return false;
        if (pGame->IsGamePaused()) return false;
        CPlayerPed* ped = pGame->FindPlayerPed();
        if (!ped || !ped->m_pPed) return false;
        lv.ok = true;
        lv.money = pGame->GetLocalMoney();
        if (CWeapon* w = ped->GetCurrentWeaponSlot())
        {
            lv.weapon = (int)w->dwType;
            lv.clip = (int)w->dwAmmoInClip;
            const int total = (int)w->dwAmmo;
            lv.reserve = total > lv.clip ? total - lv.clip : 0;
        }
        return true;
    }

    // nom affiche a la place du logo (ASCII : pas de souci de glyphes dans la police ImGui)
    const char* WeaponName(int id)
    {
        switch (id)
        {
            case 16: return "Grenade";        case 17: return "Gaz lacrymo";   case 18: return "Molotov";
            case 22: return "Colt 45";        case 23: return "Silencieux";    case 24: return "Desert Eagle";
            case 25: return "Fusil a pompe";  case 26: return "Sawed-off";     case 27: return "SPAS-12";
            case 28: return "Micro SMG";      case 29: return "MP5";           case 30: return "AK-47";
            case 31: return "M4";             case 32: return "Tec-9";         case 33: return "Fusil de chasse";
            case 34: return "Sniper";         case 35: return "RPG";           case 36: return "Lance-missiles";
            case 37: return "Lance-flammes";  case 38: return "Minigun";       case 39: return "C4";
            case 41: return "Bombe aerosol";  case 42: return "Extincteur";    case 43: return "Appareil photo";
        }
        return nullptr;
    }
    bool Melee(int id) { return id <= 15 || id == 40 || id == 44 || id == 45 || id == 46; }

    // ---------------------------------------------------------------- pastille
    struct Seg { int kind; std::string text; float w; };   // kind : 0 pin, 1 horloge, 2 coin

    float TextW(ImFont* f, float fs, const char* t) { return f->CalcTextSizeA(fs, FLT_MAX, 0.0f, t).x; }

    void Text(ImDrawList* d, ImFont* f, float fs, float x, float cy, ImU32 c, const char* t)
    {
        const ImVec2 sz = f->CalcTextSizeA(fs, FLT_MAX, 0.0f, t);
        const float y = cy - sz.y * 0.5f;
        d->AddText(f, fs, ImVec2(x + 1.5f, y + 1.5f), Col(0, 0, 0, 0.55f), t);
        d->AddText(f, fs, ImVec2(x, y), c, t);
    }
}

void HudInfo::SetServerData(int account, int coins, int wanted, const char* location)
{
    if (account > 0) s_account.store(account);
    if (coins >= 0) s_coins.store(coins);
    if (wanted >= 0) s_wanted.store(wanted > 6 ? 6 : wanted);
    if (location && location[0])
    {
        std::lock_guard<std::mutex> lock(s_mutex);
        s_location = location;
    }
}

void HudInfo::Render(ImGuiRenderer* renderer)
{
    (void)renderer;
    Live lv;
    const ImVec2 ds = ImGui::GetIO().DisplaySize;
    if (!Read(lv) || ds.x < 2.0f || ds.y < 2.0f) { s_weaponShown = false; s_weaponDown = false; return; }

    ImDrawList* dl = ImGui::GetForegroundDrawList();
    ImFont* font = ImGui::GetFont();
    if (!dl || !font) return;

    const float W = ds.x, H = ds.y;
    const float now = NowSec();
    const float ph = H * 0.062f;                 // hauteur d'une pastille
    const float right = W - H * 0.035f;          // bord droit
    const float minLeft = W * 0.38f;             // on ne depasse jamais cette limite a gauche
    const float pad = ph * 0.38f, ic = ph * 0.50f, gap = ph * 0.16f;
    const float lw = std::fmax(1.4f, ph * 0.045f);
    const ImU32 white = Col(255, 255, 255, 1.0f), soft = Col(221, 227, 234, 0.92f);
    const ImU32 bg = Col(19, 19, 22, 0.90f);

    // ================= ligne 1 : lieu | heure | CrestCoins =================
    char tbuf[8];
    {
        const std::time_t tt = std::time(nullptr);          // Africa/Abidjan = UTC
        std::tm g{};
        gmtime_r(&tt, &g);
        snprintf(tbuf, sizeof tbuf, "%02d:%02d", g.tm_hour, g.tm_min);
    }
    std::string loc;
    { std::lock_guard<std::mutex> lock(s_mutex); loc = s_location; }
    char cbuf[16];
    FormatMoney(s_coins.load(), cbuf, sizeof cbuf);

    float fs1 = ph * 0.42f;
    auto row1Width = [&](float f) {
        return (pad + ic + gap + TextW(font, f, loc.c_str()) + pad) + 1.0f
             + (pad + ic + gap + TextW(font, f, tbuf) + pad) + 1.0f
             + (pad + ic + gap + TextW(font, f, cbuf) + pad);
    };
    float w1 = row1Width(fs1);
    if (right - w1 < minLeft) { fs1 *= (right - minLeft) / w1; w1 = row1Width(fs1); }
    const float y1 = H * 0.030f;
    float cy = y1 + ph * 0.5f;
    {
        dl->AddRectFilled(ImVec2(right - w1, y1), ImVec2(right, y1 + ph), bg, ph * 0.5f);
        float x = right - w1 + pad;
        IcoPin(dl, x + ic * 0.5f, cy, ic, white, lw);   x += ic + gap;
        Text(dl, font, fs1, x, cy, white, loc.c_str());  x += TextW(font, fs1, loc.c_str()) + pad;
        dl->AddRectFilled(ImVec2(x, y1 + ph * 0.24f), ImVec2(x + std::fmax(1.0f, lw * 0.8f), y1 + ph * 0.76f), Col(255, 255, 255, 0.25f));
        x += 1.0f + pad;
        IcoClock(dl, x + ic * 0.5f, cy, ic, white, lw);  x += ic + gap;
        Text(dl, font, fs1, x, cy, white, tbuf);         x += TextW(font, fs1, tbuf) + pad;
        dl->AddRectFilled(ImVec2(x, y1 + ph * 0.24f), ImVec2(x + std::fmax(1.0f, lw * 0.8f), y1 + ph * 0.76f), Col(255, 255, 255, 0.25f));
        x += 1.0f + pad;
        IcoCoin(dl, x + ic * 0.5f, cy, ic, Col(111, 227, 210, 1.0f), lw); x += ic + gap;
        Text(dl, font, fs1, x, cy, white, cbuf);
    }

    // ================= ligne 2 : argent =================
    if (!s_moneyInit) { s_moneyInit = true; s_money = lv.money; s_moneyShown = (float)lv.money; }
    if (lv.money != s_money) { s_moneyFrom = (int)std::lround(s_moneyShown); s_money = lv.money; s_moneyAt = now; }
    float mk = (now - s_moneyAt) / 0.6f;
    if (mk < 0.0f || mk > 1.0f) mk = 1.0f;
    const float ease = 1.0f - (1.0f - mk) * (1.0f - mk) * (1.0f - mk);
    s_moneyShown = mk >= 1.0f ? (float)s_money : (float)s_moneyFrom + (float)(s_money - s_moneyFrom) * ease;

    char mbuf[32], mfull[40];
    FormatMoney((int)std::lround(s_moneyShown), mbuf, sizeof mbuf);
    snprintf(mfull, sizeof mfull, "%s $", mbuf);
    const float y2 = y1 + ph + ph * 0.22f;
    const float h2 = ph * 1.05f;
    float fs2 = h2 * 0.48f;
    const float badge = h2 * 0.58f;                               // pastille verte "$"
    auto row2Width = [&](float f) { return pad * 0.8f + badge + gap * 1.4f + TextW(font, f, mfull) + pad; };
    float w2 = row2Width(fs2);
    if (right - w2 < minLeft) { fs2 *= (right - minLeft) / w2; w2 = row2Width(fs2); }   // [fix] le montant n'est plus jamais coupe
    {
        const float pop = mk < 1.0f ? 1.0f + 0.08f * std::sin(mk * 3.14159f) : 1.0f;
        const float cx2 = right, cy2 = y2 + h2 * 0.5f;
        const float x0 = cx2 - (cx2 - (right - w2)) * pop, y0 = cy2 - h2 * 0.5f * pop, y1b = cy2 + h2 * 0.5f * pop;
        dl->AddRectFilled(ImVec2(x0, y0), ImVec2(right, y1b), bg, h2 * 0.5f * pop);
        const float bx = right - w2 + pad * 0.8f + badge * 0.5f;
        dl->AddCircleFilled(ImVec2(bx, cy2), badge * 0.5f, Col(34, 197, 94, 1.0f), 20);
        const float dfs = badge * 0.78f;
        const ImVec2 dsz = font->CalcTextSizeA(dfs, FLT_MAX, 0.0f, "$");
        dl->AddText(font, dfs, ImVec2(bx - dsz.x * 0.5f, cy2 - dsz.y * 0.5f), Col(8, 40, 20, 1.0f), "$");
        Text(dl, font, fs2, right - w2 + pad * 0.8f + badge + gap * 1.4f, cy2, white, mfull);
    }

    // ================= ligne 3 : ID + arme, sur la meme ligne =================
    const float y3 = y2 + h2 + ph * 0.20f;
    const float h3 = ph * 0.80f;
    const float cy3 = y3 + h3 * 0.5f;
    const float fs3 = h3 * 0.46f;
    float edge = right;

    const char* wname = Melee(lv.weapon) ? nullptr : WeaponName(lv.weapon);
    const bool armed = wname != nullptr;
    s_weaponShown = armed;
    s_press += (((s_weaponDown ? 1.0f : 0.0f)) - s_press) * 0.35f;
    if (armed)
    {
        // [v43b] le NOM de l'arme remplace le logo : "AK-47   30 / 120"
        char ab[40];
        snprintf(ab, sizeof ab, "%d / %d", lv.clip, lv.reserve);
        const float nw = TextW(font, fs3, wname), aw = TextW(font, fs3, ab);
        const float ww = pad * 0.8f + nw + pad * 0.7f + 1.0f + pad * 0.7f + aw + pad * 0.8f;
        const float x0 = edge - ww;
        s_weaponRect = { x0, y3, edge, y3 + h3 };
        dl->AddRectFilled(ImVec2(x0, y3), ImVec2(edge, y3 + h3), s_weaponDown ? Col(40, 40, 46, 0.95f) : bg, h3 * 0.5f);
        float x = x0 + pad * 0.8f;
        Text(dl, font, fs3, x, cy3, white, wname);                  x += nw + pad * 0.7f;
        dl->AddRectFilled(ImVec2(x, y3 + h3 * 0.26f), ImVec2(x + 1.0f, y3 + h3 * 0.74f), Col(255, 255, 255, 0.25f));
        x += 1.0f + pad * 0.7f;
        Text(dl, font, fs3, x, cy3, Col(255, 209, 102, 1.0f), ab);
        edge = x0 - pad * 0.6f;
    }
    else s_weaponDown = false;

    const int account = s_account.load();
    if (account > 0)
    {
        char ib[24];
        snprintf(ib, sizeof ib, "%d", account);
        const float is = h3 * 0.62f;
        const float tw = TextW(font, fs3, ib);
        const float x = edge - tw;
        Text(dl, font, fs3, x, cy3, Col(221, 227, 234, 0.85f), ib);
        IcoId(dl, x - gap - is * 0.5f, cy3, is, Col(221, 227, 234, 0.85f), lw);
    }

    // ================= ligne 4 : etoiles de recherche =================
    const int wanted = s_wanted.load();
    if (wanted > 0)
    {
        const float r = ph * 0.30f;
        const float y4 = y3 + h3 + ph * 0.45f;
        for (int i = 0; i < wanted; ++i)
        {
            const float br = 1.0f + 0.10f * std::sin(now * 4.0f + i * 0.6f);
            Star(dl, right - r - i * (r * 2.2f), y4, r * br, Col(255, 210, 63, 1.0f));
        }
    }
}

bool HudInfo::OnTouch(int type, int finger, int x, int y)
{
    const float fx = (float)x, fy = (float)y;
    // type : 2 = appui, 3 = deplacement, 1 = relachement
    if (type == 2)
    {
        if (s_weaponDown || !s_weaponShown || !s_weaponRect.In(fx, fy)) return false;
        s_weaponDown = true; s_finger = finger; s_downAt = NowSec();
        return true;
    }
    if (!s_weaponDown) return false;
    if (finger != s_finger && type != 1) return false;
    if (type == 3) return true;
    if (type == 1)
    {
        const bool inside = s_weaponRect.In(fx, fy);
        const bool longPress = (NowSec() - s_downAt) > 0.5f;
        s_weaponDown = false; s_finger = -1;
        if (inside) HudPad_SetControl(longPress ? 14 : 13, true);   // appui long = arme precedente
        return true;
    }
    return true;
}
