#pragma once

#include "main.h"

#define EXCEPTION_CHECK(env) \
	if ((env)->ExceptionCheck()) \ 
	{ \
		(env)->ExceptionDescribe(); \
		(env)->ExceptionClear(); \
		return; \
	}

class CJavaWrapper
{
public:
    CJavaWrapper(JNIEnv *env, jobject activity);
    ~CJavaWrapper() {};
    
    const char* GetClipboardString();
    void SetPauseState(bool pause);
    void ShowLoadingScreen();
    void HideLoadingScreen();
    void ShowTab();
    void HideTab();
    void SetTab(int id, char* names, int score, int pings);
    void ClearTab();
    
    void ShowKeyboard();
    void HideKeyboard();
    void NativeKeyboardState(bool open);   // [Crestwood] clavier natif ouvert / ferme -> HUD HTML

	void exitGame();

    jbyteArray as_byte_array(unsigned char* buf, int len) {
        JNIEnv* p;
        javaVM->GetEnv((void**)&p, JNI_VERSION_1_6);
		jbyteArray array = p->NewByteArray (len);
		p->SetByteArrayRegion (array, 0, len, reinterpret_cast<jbyte*>(buf));
		return array;
	}

    void ShowDialog(int dialogStyle, int dialogID, char* title, char* text, char* button1, char* button2);

	void ShowEditObject();
	void HideEditObject();

	// [Crestwood] etat du joueur pour le HUD HTML (meme signature que le client 64 bits)
	// [Crestwood] panneau HTML des vetements (assets/clothes/index.html)
	void ClothesPanelOpen(const std::string& json);
	void ClothesPanelState(const std::string& json);
	void ClothesPanelClose();

	void UpdateHudMoney(int money);

	void HudChatMessage(const std::string& nick, const std::string& text, uint32_t rgb);   // chat -> HUD HTML

	void UpdateHudState(float health, float armour, float thirst, float hunger, float energy,
		bool dead, bool running, bool exhausted, bool inVehicle, float speed, float vehHealth, bool handbrake,
		float posX, float posY, float camFx, float camFy, float heading);

    jobject activity;
    jmethodID s_setPauseState;
    jmethodID s_showLoadingScreen;
    jmethodID s_hideLoadingScreen;
    jmethodID s_ShowDialog;
    jmethodID s_showTab;
    jmethodID s_setTab;
    jmethodID s_clearTab;
    jmethodID s_hideTab;
    jmethodID s_showInputLayout;
    jmethodID s_hideInputLayout;
	jmethodID s_exitGame;
	jmethodID s_showEditObject;
	jmethodID s_hideEditObject;
	jmethodID s_updateHudState;
	jmethodID s_updateHudMoney = nullptr;
	jmethodID s_hudChat = nullptr;
	jmethodID s_clothesOpen = nullptr;
	jmethodID s_clothesState = nullptr;
	jmethodID s_clothesClose = nullptr;
	jmethodID s_nativeKbState = nullptr;
};