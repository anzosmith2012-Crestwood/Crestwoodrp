int Crestwood_HudState();   // game/CombatButtons.cpp
#include <unistd.h>
#include <jni.h>
#include <pthread.h>
#include <syscall.h>
#include <signal.h>
#include <cstdlib>
#include <cstdint>
#include <stdexcept>

#include "main.h"
#include "gui/SouthModelLoader.h"
#include "game/game.h"
#include "game/CwAnim.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "gui/CharacterCreator.h"
#include "playertags.h"
#include "audiostream.h"
#include "java/jniutil.h"
#include <dlfcn.h>
#include "StackTrace.h"
#include "game/CrossHair.h"
#include <android/asset_manager.h>
#include <android/asset_manager_jni.h>
#include <chrono>
#include <cmath>
#include "game/playerped.h"
#include "game/Entity/CVehicleGTA.h"

// voice
#include "voice/Plugin.h"
#include <atomic>
std::atomic<bool> g_bHudVoiceTalk{false};
void HudPad_SetControl(int control, bool pressed);   // game/pad.cpp
void HudPad_SetStick(int x, int y, bool active);    // game/pad.cpp
#include "game/WorldMarkers.h"
#include "game/PlayerTap.h"

#include "vendor/armhook/patch.h"
#include "vendor/obfuscate/str_obfuscator.hpp"

#include "settings.h"

#include "crashlytics.h"
#include "game/CFirstPersonCamera.hpp"
#include "CServerManager.h"
#ifdef HAS_CEF
#include "vendor/cef/SAMPMobileCef.h"
#endif

/*
Peerapol Unarak
*/

JavaVM* javaVM;


static char g_storageBuffer[512] = "/storage/emulated/0/data/";
char* g_pszStorage = g_storageBuffer;

UI* pUI = nullptr;
CGame *pGame = nullptr;

CNetGame *pNetGame = nullptr;
CPlayerTags* pPlayerTags = nullptr;
CSnapShotHelper* pSnapShotHelper = nullptr;
CAudioStream* pAudioStream = nullptr;
CJavaWrapper* pJavaWrapper = nullptr;
CSettings* pSettings = nullptr;
//CVoice* pVoice = nullptr;

MaterialTextGenerator* pMaterialTextGenerator = nullptr;

bool bDebug = false;
bool bGameInited = false;
bool bNetworkInited = false;

uintptr_t g_libGTASA = 0x00;
uintptr_t g_libSAMP = 0x00;

void ApplyGlobalPatches();
void ApplyPatches_level0();
void ApplyMultiTouchPatches();
void InstallGlobalHooks();
void InstallSpecialHooks();
void InitRenderWareFunctions();
void InitializeGraphicsSystem();
void InstallCrashFixHooks();
void Log(const char* fmt, ...);
// [v25] pendant un plantage, le journal est aussi copie dans crestwood_log.txt (dossier de l'appli)
static volatile bool g_logMirror = false;
bool CwSetLogMirror(bool on) { bool old = g_logMirror; g_logMirror = on; return old; }

int work = 0;

void ReadSettingFile()
{
	pSettings = new CSettings();
}

int hashing(const char* str) {
	int hashing = 5381;
	int c;
	while (c = *str++) {
		hashing = ((hashing << 5) + hashing) + c; /* hash * 33 + c */
		if (hashing < 0) hashing = 100;
	}
	if (hashing < 0) hashing = 100;
	return hashing;
}

void DoDebugLoop()
{
	// ...
}

void DoDebugStuff()
{
	// ...

	RwMatrix mat = pGame->FindPlayerPed()->m_pPed->GetMatrix().ToRwMatrix();
	
	for (int i = 0; i < 100; i++)
	{
		CPlayerPed* ped = pGame->NewPlayer(i, mat.pos.x + i, mat.pos.y, mat.pos.z, 0.0f, false, false);
		//ped->SetCollisionChecking(false);
		//ped->SetGravityProcessing(false);
	}
}
struct sigaction act_old;
struct sigaction act1_old;
struct sigaction act2_old;
struct sigaction act3_old;

extern int g_iLastProcessedSkinCollision, g_iLastProcessedEntityCollision, g_iLastRenderedObject;
extern uintptr_t g_dwLastRetAddrCrash;
extern void DumpStreamingState();
void handler(int signum, siginfo_t *info, void* contextPtr)
{
	ucontext* context = (ucontext_t*)contextPtr;

	if(info->si_signo == SIGSEGV)
	{
		g_logMirror = true;
		Log("SIGSEGV | Fault address: %p", info->si_addr);

		PRINT_CRASH_STATES(context);

		CStackTrace::printBacktrace();

		DumpStreamingState();
	}

	if (act_old.sa_sigaction)
	{
		act_old.sa_sigaction(signum, info, contextPtr);
	}

	return;
}

void handler1(int signum, siginfo_t *info, void* contextPtr)
{
	ucontext* context = (ucontext_t*)contextPtr;

	if(info->si_signo == SIGABRT)
	{
		g_logMirror = true;
		Log("SIGABRT | Fault address: %p", info->si_addr);

		PRINT_CRASH_STATES(context);

		CStackTrace::printBacktrace();
	}

	if (act1_old.sa_sigaction)
	{
		act1_old.sa_sigaction(signum, info, contextPtr);
	}

	return;
}

void handler2(int signum, siginfo_t *info, void* contextPtr)
{
	ucontext* context = (ucontext_t*)contextPtr;

	if(info->si_signo == SIGFPE)
	{
		g_logMirror = true;
		Log("SIGFPE | Fault address: %p", info->si_addr);

		PRINT_CRASH_STATES(context);

		CStackTrace::printBacktrace();
	}

	if (act2_old.sa_sigaction)
	{
		act2_old.sa_sigaction(signum, info, contextPtr);
	}

	return;
}

void handler3(int signum, siginfo_t *info, void* contextPtr)
{
	ucontext* context = (ucontext_t*)contextPtr;

	if(info->si_signo == SIGBUS)
	{
		g_logMirror = true;
		Log("SIGBUS | Fault address: %p", info->si_addr);

		PRINT_CRASH_STATES(context);

		CStackTrace::printBacktrace();
	}

	if (act3_old.sa_sigaction)
	{
		act3_old.sa_sigaction(signum, info, contextPtr);
	}

	return;
}

void DoInitStuff()
{
	if (!pGame || !pUI) return;
	if (bGameInited == false)
	{
#ifdef HAS_CEF
		cef::setGamePath(g_pszStorage);
#endif

		pPlayerTags = new CPlayerTags();
		pSnapShotHelper = new CSnapShotHelper();
		pMaterialTextGenerator = new MaterialTextGenerator();
		pAudioStream = new CAudioStream();
		pAudioStream->Initialize();

		pUI->splashscreen()->setVisible(false);
		pUI->chat()->setVisible(false); // chat SA-MP classique desactive (le HUD gere la saisie, l'envoi passe toujours par sendChatInput)
		pUI->buttonpanel()->setVisible(false);  // [Crestwood] barre de touches SA-MP (TAB, Y, N, H, ALT...) supprimee
		pUI->voicebutton()->setVisible(false);
		pUI->spawn()->setVisible(true);

		pGame->Initialize();
		pGame->SetMaxStats();
		pGame->ToggleThePassingOfTime(false);

		LogVoice("[dbg:samp:load] : module loaded");

		if (bDebug)
		{
            CCamera& TheCamera = *reinterpret_cast<CCamera*>(g_libGTASA + 0x9F86F8);
            //TheCamera.Restore();
            CCamera::SetBehindPlayer();
			pGame->DisplayHUD(true);
			pGame->EnableClock(false);
            DoDebugStuff();
		}

		bGameInited = true;
	}

	if (!bNetworkInited && !bDebug)
	{
					ReadSettingFile();
			if (!pSettings) return;
			//CServerInstance::initConnection(1);

		Log("Pre-CNetGame: host='%s' port=%d nick='%s'",
			pSettings->Get().szHost,
			pSettings->Get().iPort,
			pSettings->Get().szNickName);

		try
		{
			pNetGame = new CNetGame(
					pSettings->Get().szHost,
					pSettings->Get().iPort,
					pSettings->Get().szNickName,
					pSettings->Get().szPassword
			);
		}
		catch (const std::exception& e)
		{
			Log("[FATAL]: exception C++ pendant la creation de CNetGame: %s", e.what());
			throw;
		}
		catch (...)
		{
			Log("[FATAL]: exception inconnue (non std::exception) pendant la creation de CNetGame");
			throw;
		}

		Log("Post-CNetGame: pNetGame=%p", (void*)pNetGame);

		bNetworkInited = true;

        Log("DoInitStuff end");
	}
}

// [v15] game/CwSettings.cpp
void Crestwood_ApplyGameSetting(int key, int value);
void Crestwood_SetHiddenPlayers(const char* csv);
void Crestwood_ProcessHiddenPlayers();

extern "C" {
		static void SetNativeStoragePath(JNIEnv* env, jstring path)
		{
			if (!env || !path) return;
			const char* value = env->GetStringUTFChars(path, nullptr);
			if (!value) return;
			snprintf(g_storageBuffer, sizeof(g_storageBuffer), "%s%s", value,
				(value[0] && value[strlen(value) - 1] == '/') ? "" : "/");
			g_pszStorage = g_storageBuffer;
			env->ReleaseStringUTFChars(path, value);
		}

		JNIEXPORT void JNICALL Java_com_rockstargames_oswrapper_GameNative_setNativeStoragePath(JNIEnv* env, jclass clazz, jstring path)
		{
			SetNativeStoragePath(env, path);
		}

		JNIEXPORT void JNICALL Java_com_rockstargames_oswrapper_GameNative_bindSampActivity(JNIEnv* env, jclass clazz, jobject activity)
		{
			if (!env || !activity || pJavaWrapper) return;
			pJavaWrapper = new CJavaWrapper(env, activity);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_initializeSAMP(JNIEnv *pEnv, jobject thiz)
		{
		        if (!pEnv || !thiz) return;
		        if (!pJavaWrapper) pJavaWrapper = new CJavaWrapper(pEnv, thiz);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setNativeStoragePath(JNIEnv* env, jobject thiz, jstring path)
		{
			SetNativeStoragePath(env, path);
		}

		// Bouton de test du HUD : ouvre/ferme le panneau de vêtements en local, sans serveur.
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_openClothesTest(JNIEnv *pEnv, jobject thiz)
		{
			CharacterCreator::RequestOpenTest();
		}

		// Dialogues serveur "@clothes" (ids 9550-9552) : apparence sauvegardee / editeur.
		// [Crestwood] menu 3D d'interaction joueur : reponse serveur "@inter3d" (9636) = "id|nom|police|gouv"
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_onInteract3D(JNIEnv *pEnv, jobject thiz, jstring data)
		{
			if (!data) return;
			const char* text = pEnv->GetStringUTFChars(data, nullptr);
			if (!text) return;
			PlayerTap::OnServerMenu(text);
			pEnv->ReleaseStringUTFChars(data, text);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_onClothesDialog(JNIEnv *pEnv, jobject thiz, jint dialogId, jstring json)
		{
			std::string payload;
			if (json) {
				const char* text = pEnv->GetStringUTFChars(json, nullptr);
				if (text) {
					payload = text;
					pEnv->ReleaseStringUTFChars(json, text);
				}
			}
			CharacterCreator::OnServerDialog(static_cast<int>(dialogId), payload);
		}

		// Panneau HTML des vetements (assets/clothes/index.html) : commandes JS -> Java -> ici.
		// type : 0 option (key + value), 1 genre, 2 enregistrer, 3 annuler, 4 page indisponible.
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_clothesCommand(JNIEnv *pEnv, jobject thiz, jint type, jstring key, jint value)
		{
			std::string k;
			if (key) {
				const char* text = pEnv->GetStringUTFChars(key, nullptr);
				if (text) {
					k = text;
					pEnv->ReleaseStringUTFChars(key, text);
				}
			}
			CharacterCreator::OnHtmlCommand(static_cast<int>(type), k, static_cast<int>(value));
		}

		// [Crestwood] bouton micro du HUD HTML : true tant que le joueur maintient le bouton (vocal SampVoice)
		// [v15] parametres en jeu (page assets/config) -> moteur (FPS, distance, effets, boutons)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_applyGameSetting(JNIEnv *pEnv, jobject thiz, jint key, jint value)
		{
			Crestwood_ApplyGameSetting((int)key, (int)value);
		}
		// [v15] joueurs invisibles (admins en mode invisible) : "3,7" (dialogue serveur "@hide" 9517)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setHiddenPlayers(JNIEnv *pEnv, jobject thiz, jstring data)
		{
			if (!data) { Crestwood_SetHiddenPlayers(nullptr); return; }
			const char* text = pEnv->GetStringUTFChars(data, nullptr);
			Crestwood_SetHiddenPlayers(text);
			if (text) pEnv->ReleaseStringUTFChars(data, text);
		}
		JNIEXPORT jint JNICALL Java_com_gta_game_SAMP_cwHudState(JNIEnv *pEnv, jobject thiz)
		{
			return (jint)Crestwood_HudState();
		}
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setVoiceTalk(JNIEnv *pEnv, jobject thiz, jboolean talk)
		{
			g_bHudVoiceTalk.store(talk == JNI_TRUE);
		}

		// [Crestwood] touches de conduite / a pied du HUD HTML -> touches SA-MP (voir game/pad.cpp)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setVehicleControl(JNIEnv *pEnv, jobject thiz, jint control, jboolean pressed)
		{
			HudPad_SetControl((int)control, pressed == JNI_TRUE);
		}
		// [Crestwood] animations gerees par l'APK (voir game/CwAnim.h)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setHudAnimDir(JNIEnv *pEnv, jobject thiz, jstring dir)
		{
			if (!dir) return;
			const char* s = pEnv->GetStringUTFChars(dir, nullptr);
			CwAnim_SetDir(s);
			if (s) pEnv->ReleaseStringUTFChars(dir, s);
		}
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_playHudAnim(JNIEnv *pEnv, jobject thiz, jstring key)
		{
			if (!key) return;
			const char* s = pEnv->GetStringUTFChars(key, nullptr);
			CwAnim_Request(s);
			if (s) pEnv->ReleaseStringUTFChars(key, s);
		}
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_stopHudAnim(JNIEnv *pEnv, jobject thiz)
		{
			CwAnim_Stop();
		}
		// [Crestwood] joystick analogique du HUD HTML (-128..128) -> marche / direction (voir game/pad.cpp)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setHudStick(JNIEnv *pEnv, jobject thiz, jint x, jint y, jboolean active)
		{
			HudPad_SetStick((int)x, (int)y, active == JNI_TRUE);
		}
		// [Crestwood] marqueurs 3D flottants : "type,x,y,z,libelle;..." (voir game/WorldMarkers.h)
		// [v20] GPS 3D (itineraire de la minimap) : chevrons au sol + balise d'arrivee (WorldMarkers::SetGps)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setGpsWorld(JNIEnv *pEnv, jobject thiz, jstring data)
		{
			if (!data) { WorldMarkers::SetGps(nullptr); return; }
			const char* text = pEnv->GetStringUTFChars(data, nullptr);
			WorldMarkers::SetGps(text);
			if (text) pEnv->ReleaseStringUTFChars(data, text);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setWorldMarkers(JNIEnv *pEnv, jobject thiz, jstring data)
		{
			if (!data) { WorldMarkers::Set(nullptr); return; }
			const char* text = pEnv->GetStringUTFChars(data, nullptr);
			WorldMarkers::Set(text);
			if (text) pEnv->ReleaseStringUTFChars(data, text);
		}

		// [Crestwood] le HUD referme le chat : on ferme le clavier natif
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_closeChatInput(JNIEnv *pEnv, jobject thiz)
		{
			if (pUI && pUI->keyboard() && pUI->keyboard()->visible()) pUI->keyboard()->hide();
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_openChatInput(JNIEnv *pEnv, jobject thiz)
		{
			if (pUI && pUI->chat()) pUI->chat()->touchPopEvent();
		}

		// Clavier Android -> widget natif appelant (chat, EditBox, creation du personnage)
		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_sendKeyboardInput(JNIEnv *pEnv, jobject thiz, jstring input)
		{
			if (!pUI || !pUI->keyboard()) return;
			std::string s;
			if (input) {
				const char* text = pEnv->GetStringUTFChars(input, nullptr);
				if (text) { s = text; pEnv->ReleaseStringUTFChars(input, text); }
			}
			pUI->keyboard()->sendFromAndroid(s);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_cancelKeyboardInput(JNIEnv *pEnv, jobject thiz)
		{
			if (pUI && pUI->keyboard()) pUI->keyboard()->cancelFromAndroid();
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_updateKeyboardInput(JNIEnv *pEnv, jobject thiz, jstring input)
		{
			if (!pUI || !pUI->keyboard()) return;
			std::string s;
			if (input) {
				const char* text = pEnv->GetStringUTFChars(input, nullptr);
				if (text) { s = text; pEnv->ReleaseStringUTFChars(input, text); }
			}
			pUI->keyboard()->setLiveText(s);
		}

		JNIEXPORT void JNICALL Java_com_gta_game_SAMP_sendChatInput(JNIEnv *pEnv, jobject thiz, jstring input)
		{
			if (!input || !pUI || !pUI->chat()) return;
			const char* text = pEnv->GetStringUTFChars(input, nullptr);
			if (text) {
				pUI->chat()->keyboardEvent(std::string(text));
				pEnv->ReleaseStringUTFChars(input, text);
			}
		}
	JNIEXPORT void JNICALL Java_com_gta_game_ui_dialog_DialogManager_sendDialogResponse(JNIEnv* pEnv, jobject thiz, jint i3, jint i, jint i2, jbyteArray str)
	{
		jboolean isCopy = true;

		if (!pEnv || !str) return;
		jbyte* pMsg = pEnv->GetByteArrayElements(str, &isCopy);
		jsize length = pEnv->GetArrayLength(str);
		if (!pMsg || length < 0) return;

		std::string szStr((char*)pMsg, length);
		
		if(pNetGame) {
			pNetGame->SendDialogResponse(i, i3, i2, (char*)szStr.c_str());
			//pGame->FindPlayerPed()->TogglePlayerControllableWithoutLock(true);
		}

		pEnv->ReleaseByteArrayElements(str, pMsg, JNI_ABORT);
	}
}

void MainLoop()
{
	if (!pGame || pGame->bIsGameExiting) return;

	DoInitStuff();
	Crestwood_ProcessHiddenPlayers();   // [v15] admins invisibles
	if (bGameInited) SouthModelLoader::PreloadBodies();   // [v13] corps Homme/Femme de l'APK sur leurs emplacements dedies

	static auto lastHudUpdate = std::chrono::steady_clock::now();
	const auto nowHud = std::chrono::steady_clock::now();
	const float hudDelta = std::chrono::duration<float>(nowHud - lastHudUpdate).count();
	if (pJavaWrapper && pGame && hudDelta >= 0.10f) {
		lastHudUpdate = nowHud;
		CPlayerPed* localPed = pGame->FindPlayerPed();
		if (localPed && localPed->m_pPed) {
							const bool dead = localPed->IsDead();
				const bool running = !dead && (localPed->m_pPed->m_nMoveState == PEDMOVE_RUN || localPed->m_pPed->m_nMoveState == PEDMOVE_SPRINT);
				// IsInVehicle() = bInVehicle && pVehicle : pVehicle seul peut rester non nul a pied
				// (sortie de vehicule), ce qui laissait le speedo affiche.
				CVehicleGTA* vehicle = localPed->IsInVehicle() ? localPed->GetGtaVehicle() : nullptr;
				const bool inVehicle = vehicle != nullptr;
				float vehicleSpeed = 0.0f;
				float vehicleHealth = 100.0f;
				bool handbrake = false;
				if (vehicle) {
					const CVector velocity = vehicle->m_vecMoveSpeed;
					vehicleSpeed = std::sqrt(velocity.x * velocity.x + velocity.y * velocity.y + velocity.z * velocity.z) * 180.0f;
					if (vehicleSpeed < 0.0f) vehicleSpeed = 0.0f;
					if (vehicleSpeed > 240.0f) vehicleSpeed = 240.0f;
					// [v15] vraie sante du vehicule pour la barre rouge du compteur : 1000 = neuf, 250 = en feu (0 %)
					vehicleHealth = vehicle->physicalFlags.bDestroyed ? 0.0f : (vehicle->fHealth - 250.0f) / 7.5f;
					if (vehicleHealth < 0.0f) vehicleHealth = 0.0f;
					if (vehicleHealth > 100.0f) vehicleHealth = 100.0f;
					handbrake = (vehicle->m_nVehicleUpperFlags & (1u << 5)) != 0;
				}

			static float energy = 100.0f;
			static bool wasDead = false;
			if (dead) energy = 0.0f;
			else if (wasDead) energy = 100.0f;
			else if (running) energy -= 24.0f * hudDelta;
			else energy += 18.0f * hudDelta;
			if (energy < 0.0f) energy = 0.0f;
			if (energy > 100.0f) energy = 100.0f;
			const bool exhausted = energy <= 0.1f;
			wasDead = dead;
			// Minimap HTML : position (unites GTA), direction de la camera (plan X/Y) et cap du joueur ou du vehicule.
			static CCamera& hudCamera = *reinterpret_cast<CCamera*>(g_libGTASA + 0x9F86F8);
			const CVector hudPos = vehicle ? vehicle->GetPosition() : localPed->m_pPed->GetPosition();
			const CVector hudCamFwd = hudCamera.GetForwardVector();
			const float hudHeading = vehicle ? vehicle->GetHeading() : localPed->m_pPed->GetHeading();
			{
				// Argent : envoye au HUD a chaque changement (et toutes les 5 s, au cas ou le HUD a ete recharge)
				static int lastHudMoney = -2147483647;
				static uint32_t lastHudMoneyMs = 0;
				const int money = pGame->GetLocalMoney();
				const uint32_t nowMs = GetTickCount();
				if (money != lastHudMoney || nowMs - lastHudMoneyMs > 5000) {
					lastHudMoney = money;
					lastHudMoneyMs = nowMs;
					pJavaWrapper->UpdateHudMoney(money);
				}
			}
			pJavaWrapper->UpdateHudState(localPed->GetHealth(), localPed->GetArmour(), 100.0f, 100.0f, energy, dead, running, exhausted, inVehicle, vehicleSpeed, vehicleHealth, handbrake,
										 hudPos.x, hudPos.y, hudCamFwd.x, hudCamFwd.y, hudHeading);

		}
	}

	if (bDebug) {
		DoDebugLoop();
	}

	if (pNetGame) {
		pNetGame->Process();
	}

	if (pAudioStream) {
		pAudioStream->Process();
	}

}

void InitGui()
{
	Plugin::OnPluginLoad();
	Plugin::OnSampLoad();

    std::string font_path = string_format("%sSAMP/fonts/%s", g_pszStorage, FONT_NAME);
    // La data ne contient pas SAMP/fonts/ : la police se trouve dans <data>/fonts/.
    // Sans fichier, ImGui::AddFontFromFileTTF declenche un assert -> SIGABRT.
    if (access(font_path.c_str(), R_OK) != 0)
    {
        std::string alt = string_format("%sfonts/%s", g_pszStorage, FONT_NAME);
        if (access(alt.c_str(), R_OK) == 0)
        {
            Log("Police %s introuvable, utilisation de %s", font_path.c_str(), alt.c_str());
            font_path = alt;
        }
        else
        {
            Log("[FATAL]: police introuvable (%s et %s)", font_path.c_str(), alt.c_str());
        }
    }
    pUI = new UI(ImVec2(RsGlobal->maximumWidth, RsGlobal->maximumHeight), font_path.c_str());
	pUI->initialize();
    pUI->performLayout();
}

#include "armhook/patch.h"
#include "util/CUtil.h"
//void SetUpGLHooks();
jint JNI_OnLoad(JavaVM* vm, void* reserved)
{
	javaVM = vm;
	LOGI("SA-MP library loaded! Build time: " __DATE__ " " __TIME__);

	g_libGTASA = CUtil::FindLib("libGame.so");
	if (g_libGTASA == 0x00) {
		LOGE("libGame.so address was not found! ");
		return JNI_VERSION_1_6;
	}

	g_libSAMP = CUtil::FindLib("libsamp.so");
	if (g_libSAMP == 0x00) {
		LOGE("libsamp.so address was not found! ");
		return JNI_VERSION_1_6;
	}

	//firebase::crashlytics::Initialize();

	uintptr_t libGame = CUtil::FindLib("libGame.so");
	uintptr_t libmultiplayer = CUtil::FindLib("libsamp.so");
	uintptr_t libc = CUtil::FindLib("libc.so");

	Log("libGame.so: 0x%llx", (unsigned long long)libGame);
	Log("libsamp.so: 0x%llx", (unsigned long long)libmultiplayer);
	Log("libc.so: 0x%llx", (unsigned long long)libc);

	char str[100];

	sprintf(str, "0x%x", libGame);
	//firebase::crashlytics::SetCustomKey("libGame.so", str);
	
	sprintf(str, "0x%x", libmultiplayer);
	//firebase::crashlytics::SetCustomKey("libsamp.so", str);

	sprintf(str, "0x%x", libc);
	//firebase::crashlytics::SetCustomKey("libc.so", str);

	CHook::InitHookStuff();
	InstallSpecialHooks();
	// InstallCrashFixHooks() est deja appele par InstallHooks() (CGame::StartGame):
	// l'appeler ici aussi cassait les hooks PLT (orig == hook -> recursion infinie).
	ApplyPatches_level0();

	// [fix pieces des vehicules] Le moteur ne reserve que 4 Mo pour les donnees de dessin des modeles
	// (RwEngineInit, dans RsRwInitialize). Avec des vehicules a beaucoup de pieces la place manque et
	// des pieces ne sont pas affichees. On passe a 32 Mo, avant le demarrage du moteur graphique.
	if (*reinterpret_cast<uint32_t*>(g_libGTASA + 0x6075D8) == 0x52A00802) {
		CHook::Write32(g_libGTASA + 0x6075D8, 0x52A04002);
		Log("[veh] memoire de rendu : 32 Mo");
	} else {
		Log("[veh] memoire de rendu : instruction inattendue, patch ignore");
	}
    //SetUpGLHooks();
    InitRenderWareFunctions();

	pGame = new CGame();

	//pVoice = new CVoice();
	//pVoice->Initialize(VOICE_FREQUENCY, CODEC_FREQUENCY, VOICE_SENDRRATE);

	//pthread_t thread;
	//pthread_create(&thread, 0, Init, 0);

	// IMPORTANT: sans pile alternative, un crash qui survient pendant un
	// stack overflow ne peut PAS etre livre a nos handlers (le noyau n'a
	// plus de place sur la pile courante pour empiler le contexte du
	// signal). Resultat: le process meurt en silence, sans aucun de nos
	// logs "SIGSEGV | Fault address...". On alloue donc une pile dediee
	// et on l'active avec SA_ONSTACK sur chaque handler.
	static uint8_t altStackBuffer[SIGSTKSZ * 4];
	stack_t altStack;
	altStack.ss_sp = altStackBuffer;
	altStack.ss_size = sizeof(altStackBuffer);
	altStack.ss_flags = 0;
	if (sigaltstack(&altStack, nullptr) != 0)
	{
		Log("[WARN]: sigaltstack a echoue, les crashs stack-overflow ne seront pas logues");
	}

	struct sigaction act;
	act.sa_sigaction = handler;
	sigemptyset(&act.sa_mask);
	act.sa_flags = SA_SIGINFO | SA_ONSTACK;
	sigaction(SIGSEGV, &act, &act_old);

	struct sigaction act1;
	act1.sa_sigaction = handler1;
	sigemptyset(&act1.sa_mask);
	act1.sa_flags = SA_SIGINFO | SA_ONSTACK;
	sigaction(SIGABRT, &act1, &act1_old);

	struct sigaction act2;
	act2.sa_sigaction = handler2;
	sigemptyset(&act2.sa_mask);
	act2.sa_flags = SA_SIGINFO | SA_ONSTACK;
	sigaction(SIGFPE, &act2, &act2_old);

	struct sigaction act3;
	act3.sa_sigaction = handler3;
	sigemptyset(&act3.sa_mask);
	act3.sa_flags = SA_SIGINFO | SA_ONSTACK;
	sigaction(SIGBUS, &act3, &act3_old);

	// SIGILL et SIGTRAP n'etaient pas du tout interceptes auparavant.
	// Un hook ARM/patch memoire mal ecrit (mauvais opcode, mauvais mode
	// thumb/arm) declenche typiquement SIGILL, pas SIGSEGV -> c'etait un
	// angle mort complet de ce systeme de logging.
	static struct sigaction act4_old;
	struct sigaction act4;
	act4.sa_sigaction = [](int signum, siginfo_t* info, void* contextPtr) {
		g_logMirror = true;
		Log("SIGILL | Fault address: %p", info->si_addr);
		CStackTrace::printBacktrace();
		if (act4_old.sa_sigaction) act4_old.sa_sigaction(signum, info, contextPtr);
	};
	sigemptyset(&act4.sa_mask);
	act4.sa_flags = SA_SIGINFO | SA_ONSTACK;
	sigaction(SIGILL, &act4, &act4_old);
		
	return JNI_VERSION_1_6;
}

uint32_t GetTickCount()
{
    return CTimer::m_snTimeInMillisecondsNonClipped;
}

void Log(const char* fmt, ...)
{
	char buffer[0xFF];
	static FILE* flLog = nullptr;
	const char* pszStorage = g_pszStorage;


	if (flLog == nullptr && pszStorage != nullptr)
	{
		snprintf(buffer, sizeof(buffer), "%slogcat.txt", (pszStorage && pszStorage[0]) ? pszStorage : "/storage/emulated/0/data/");
		flLog = fopen(buffer, "a");
	}

	memset(buffer, 0, sizeof(buffer));

	va_list arg;
	va_start(arg, fmt);
	vsnprintf(buffer, sizeof(buffer), fmt, arg);
	va_end(arg);

	LOGI("%s", buffer);
	firebase::crashlytics::Log(buffer);

	if (g_logMirror)
	{
		static FILE* flCrash = nullptr;
		if (!flCrash) flCrash = fopen("/storage/emulated/0/Android/data/com.crestwood.rp/files/crestwood_log.txt", "a");
		if (flCrash) { fprintf(flCrash, "  [natif] %s\n", buffer); fflush(flCrash); }
	}
	if (flLog == nullptr) return;
	fprintf(flLog, "%s\n", buffer);
	fflush(flLog);

	return;
}

void LogVoice(const char* fmt, ...)
{
	char buffer[0xFF];
	static FILE* flLog = nullptr;
	const char* pszStorage = g_pszStorage;

	if (flLog == nullptr)
	{
		const char* base = (pszStorage && pszStorage[0]) ? pszStorage : "/storage/emulated/0/data/";
		snprintf(buffer, sizeof(buffer), "%sSAMP/svlog.txt", base);
		flLog = fopen(buffer, "a");
	}

	memset(buffer, 0, sizeof(buffer));

	va_list arg;
	va_start(arg, fmt);
	vsnprintf(buffer, sizeof(buffer), fmt, arg);
	va_end(arg);

	__android_log_write(ANDROID_LOG_INFO, "AXL", buffer);

	if (flLog == nullptr) return;
	fprintf(flLog, "%s\n", buffer);
	fflush(flLog);

	return;
}
