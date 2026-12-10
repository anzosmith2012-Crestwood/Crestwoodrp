// ============================================================================
//  [v65] Crestwood : QUALITE ADAPTATIVE (fluidite)
//  Fichier IDENTIQUE dans samp/ (64 bits) et samp32/ (32 bits). N'utilise que la STL :
//  il parle au moteur uniquement par Crestwood_ApplyGameSetting (CwSettings.cpp).
//
//  Idee : le FPS est mesure sur des fenetres de 1 s (MainLoop -> Crestwood_AdaptiveTick).
//    - FPS trop bas 3 fenetres de suite  -> on baisse d'un niveau (distance d'affichage 100 > 85 > 70 > 55 %,
//      au niveau 3 les post-effets sont coupes aussi)
//    - FPS bon pendant 12 s (puis 24, 48... si ca oscille) -> on remonte d'un niveau
//    - Les fenetres avec un gros a-coup (chargement, ecran en pause) sont ignorees.
//  Chauffe du telephone (Java, cle 7 = PowerManager thermal status 0..6) :
//    MODERATE (2) -> 60 FPS max | SEVERE (3) -> 45 FPS max + niveau mini 1 | CRITICAL+ (4+) -> 30 FPS max + niveau mini 2
//  Cles : 7 = statut thermique, 8 = qualite adaptative (0 = coupee, 1 = active, par defaut 1).
//  Le choix du joueur (cles 2, 3, 4 de CwSettings.cpp) reste la REFERENCE : on ne fait que le moduler.
// ============================================================================
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdarg>

#if defined(__ANDROID__)
#include <android/log.h>
#define CW_AD_LOG(...) __android_log_print(ANDROID_LOG_INFO, "CwAdaptive", __VA_ARGS__)
#else
#define CW_AD_LOG(...) do { std::printf("[CwAdaptive] "); std::printf(__VA_ARGS__); std::printf("\n"); } while (0)
#endif

void Crestwood_ApplyGameSetting(int key, int value);   // game/CwSettings.cpp
int  Crestwood_AdaptiveDefaultFps();                   // game/CwSettings.cpp (limite FPS du fichier de reglages)

// ---------------------------------------------------------------- reglages
static const int   kMaxLevel          = 3;
static const int   kLodPercent[4]     = { 100, 85, 70, 55 };   // part de la distance voulue par le joueur
static const int   kBadNeeded         = 3;      // fenetres basses de suite avant de baisser
static const int   kRecoverBase       = 12;     // fenetres bonnes de suite avant de remonter
static const int   kRecoverMax        = 96;
static const int   kSettleWindows     = 4;      // fenetres ignorees apres un changement de niveau
static const int   kFlapWindows       = 45;     // une baisse moins de 45 s apres une remontee = oscillation -> on attend 2x plus
static const double kWindowSec        = 1.0;
static const double kGlitchFrameSec   = 0.6;    // une image plus lente que ca = chargement / a-coup, pas un manque de puissance

// ---------------------------------------------------------------- etat
static std::atomic<int>  s_userFps{-1};      // limite FPS voulue par le joueur (cle 2), -1 = jamais envoyee
static std::atomic<int>  s_userLod{-1};      // distance voulue par le joueur en % (cle 3)
static std::atomic<int>  s_userPost{-1};     // effets visuels voulus (cle 4)
static std::atomic<int>  s_thermal{0};       // statut thermique Android (cle 7)
static std::atomic<bool> s_enabled{true};    // cle 8
static std::atomic<bool> s_dirty{false};     // un reglage externe a change : tout reappliquer au prochain tick
static std::atomic<int>  s_level{0};

static int  s_defaultFps   = -1;             // limite FPS d'origine, lue au moment du premier plafond thermique
static bool s_fpsCapped    = false;          // true tant qu'on tient la limite FPS plus bas que le joueur
static int  s_badRun       = 0;
static int  s_goodRun      = 0;
static int  s_settle       = 0;
static int  s_recoverNeed  = kRecoverBase;
static int  s_sinceRecover = 100000;         // fenetres depuis la derniere remontee

// ---------------------------------------------------------------- plafond thermique
static int Cw_ThermalFpsCap(int status)
{
	if (status >= 4) return 30;
	if (status >= 3) return 45;
	if (status >= 2) return 60;
	return 0;   // 0 = pas de plafond
}

static int Cw_ThermalMinLevel(int status)
{
	if (status >= 4) return 2;
	if (status >= 3) return 1;
	return 0;
}

static int Cw_BaseFps()
{
	const int u = s_userFps.load();
	if (u > 0) return u;
	if (s_defaultFps > 0) return s_defaultFps;
	return Crestwood_AdaptiveDefaultFps();
}

// limite FPS reellement visee (pour les seuils)
static int Cw_EffectiveCap()
{
	int fps = Cw_BaseFps();
	const int cap = Cw_ThermalFpsCap(s_thermal.load());
	if (cap > 0 && cap < fps) fps = cap;
	return fps;
}

// ---------------------------------------------------------------- filtre des reglages du joueur
// Appele par Crestwood_ApplyGameSetting pour les cles 2, 3, 4 : memorise la valeur du joueur
// et renvoie la valeur a appliquer au moteur (la meme tant que tout va bien).
int Crestwood_AdaptiveFilter(int key, int value)
{
	if (!s_enabled.load() && key != 2) {
		// qualite adaptative coupee : seule la limite FPS thermique reste active
		if (key == 3) s_userLod.store(value);
		if (key == 4) s_userPost.store(value);
		return value;
	}
	switch (key) {
		case 2: {
			s_userFps.store(value);
			const int cap = Cw_ThermalFpsCap(s_thermal.load());
			if (cap > 0 && cap < value) { s_fpsCapped = true; return cap; }
			s_fpsCapped = false;
			return value;
		}
		case 3: {
			s_userLod.store(value);
			const int lvl = s_level.load();
			int pct = value * kLodPercent[lvl] / 100;
			return pct < 30 ? 30 : pct;
		}
		case 4:
			s_userPost.store(value);
			return (s_level.load() >= kMaxLevel && value != 0) ? 0 : value;
		default:
			return value;
	}
}

static void Cw_ReapplyAll()
{
	// la limite FPS n'est touchee que si on la plafonne ou si on vient de lever un plafond
	const int cap = Cw_ThermalFpsCap(s_thermal.load());
	if (cap > 0) {
		if (s_defaultFps < 0) s_defaultFps = Crestwood_AdaptiveDefaultFps();
		const int base = Cw_BaseFps();
		if (cap < base) { s_fpsCapped = true; Crestwood_ApplyGameSetting(2, base); }
		else if (s_fpsCapped) { s_fpsCapped = false; Crestwood_ApplyGameSetting(2, base); }
	} else if (s_fpsCapped) {
		s_fpsCapped = false;
		Crestwood_ApplyGameSetting(2, Cw_BaseFps());
	}
	Crestwood_ApplyGameSetting(3, s_userLod.load() >= 0 ? s_userLod.load() : 100);
	if (s_userPost.load() >= 0) Crestwood_ApplyGameSetting(4, s_userPost.load());
}

static void Cw_SetLevel(int level, const char* why, double fps)
{
	if (level < 0) level = 0;
	if (level > kMaxLevel) level = kMaxLevel;
	if (level == s_level.load()) return;
	CW_AD_LOG("niveau %d -> %d (%s, %.0f FPS, limite %d, thermique %d)", s_level.load(), level, why, fps, Cw_EffectiveCap(), s_thermal.load());
	s_level.store(level);
	s_badRun = s_goodRun = 0;
	s_settle = kSettleWindows;
	Cw_ReapplyAll();
}

// ---------------------------------------------------------------- commandes (cles 7 et 8)
void Crestwood_AdaptiveControl(int key, int value)
{
	if (key == 7) {
		if (value < 0) value = 0;
		if (value == s_thermal.load()) return;
		CW_AD_LOG("statut thermique %d -> %d", s_thermal.load(), value);
		s_thermal.store(value);
		s_dirty.store(true);          // applique par le prochain tick (thread du jeu)
	} else if (key == 8) {
		const bool on = value != 0;
		if (on == s_enabled.load()) return;
		s_enabled.store(on);
		if (!on) { s_level.store(0); s_badRun = s_goodRun = 0; }
		s_dirty.store(true);
	}
}

// ---------------------------------------------------------------- decision (une fois par fenetre de 1 s)
void Crestwood_AdaptiveWindow(double fps)
{
	if (s_dirty.exchange(false)) {
		const int floorLvl = Cw_ThermalMinLevel(s_thermal.load());
		if (s_enabled.load() && s_level.load() < floorLvl) { Cw_SetLevel(floorLvl, "chauffe", fps); }
		else Cw_ReapplyAll();
		return;
	}
	if (!s_enabled.load()) return;
	if (s_sinceRecover < 100000) s_sinceRecover++;
	if (s_settle > 0) { s_settle--; return; }

	const int cap = Cw_EffectiveCap();
	double low = cap * 0.66;   if (low < 18.0) low = 18.0;   if (low > 42.0) low = 42.0;
	double good = cap * 0.92;  if (good < 25.0) good = 25.0; if (good > 56.0) good = 56.0;
	const int level = s_level.load();
	const int floorLvl = Cw_ThermalMinLevel(s_thermal.load());

	if (fps < low) {
		s_goodRun = 0;
		if (++s_badRun >= kBadNeeded && level < kMaxLevel) {
			if (s_sinceRecover < kFlapWindows) { if (s_recoverNeed < kRecoverMax) s_recoverNeed *= 2; }
			else s_recoverNeed = kRecoverBase;
			Cw_SetLevel(level + 1, "FPS bas", fps);
		}
	} else if (fps >= good && level > floorLvl) {
		s_badRun = 0;
		if (++s_goodRun >= s_recoverNeed) {
			s_sinceRecover = 0;
			Cw_SetLevel(level - 1, "FPS bon", fps);
		}
	} else {
		s_badRun = 0;
		s_goodRun = 0;
	}
}

// ---------------------------------------------------------------- mesure (appelee a chaque image par MainLoop)
void Crestwood_AdaptiveTick()
{
	using Clock = std::chrono::steady_clock;
	static bool   init = false;
	static Clock::time_point last, winStart;
	static int    frames = 0;
	static double maxDt = 0.0;

	const Clock::time_point now = Clock::now();
	if (!init) { init = true; last = winStart = now; frames = 0; maxDt = 0.0; return; }

	const double dt = std::chrono::duration<double>(now - last).count();
	last = now;
	frames++;
	if (dt > maxDt) maxDt = dt;

	const double elapsed = std::chrono::duration<double>(now - winStart).count();
	if (elapsed < kWindowSec) return;

	const double fps = frames / elapsed;
	const bool glitch = elapsed > 2.5 || maxDt > kGlitchFrameSec;   // pause de l'appli, chargement, gros a-coup
	winStart = now;
	frames = 0;
	maxDt = 0.0;

	if (glitch) { s_badRun = 0; s_goodRun = 0; if (s_dirty.load()) Crestwood_AdaptiveWindow(fps); return; }
	Crestwood_AdaptiveWindow(fps);
}

// ---------------------------------------------------------------- cadence du HUD (WebView)
// Le HUD HTML recoit l'etat du joueur 10 fois par seconde. Quand le jeu rame (niveau >= 2) ou que le
// telephone est tres chaud (SEVERE+), on passe a ~6,7 fois par seconde : moins de JNI + de JavaScript.
float Crestwood_AdaptiveHudInterval()
{
	if (s_enabled.load() && (s_level.load() >= 2 || s_thermal.load() >= 3)) return 0.15f;
	return 0.10f;
}
