// [Crestwood] Pont JNI du HUD natif : SAMP.java -> Hotbar / Speedometer. Aucun WebView.
#include <jni.h>
#include "game/Hotbar.h"
#include "game/Speedometer.h"
#include "game/HudInfo.h"

extern "C"
{
    // Dialogue serveur "@hotbar" (id 9840) : {"slots":[["eau_kirene",3],...],"show":1}
    JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setHotbarData(JNIEnv* pEnv, jobject thiz, jstring data)
    {
        if (!data) { Hotbar::Set(nullptr); return; }
        const char* text = pEnv->GetStringUTFChars(data, nullptr);
        Hotbar::Set(text);
        if (text) pEnv->ReleaseStringUTFChars(data, text);
    }

    // Dialogue serveur "@hudv" (id 9516) : carburant 0..100, ceinture 0/1 (-1 = inchange)
    JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setSpeedoData(JNIEnv* pEnv, jobject thiz, jint fuel, jint belt, jint lock)
    {
        Speedometer::SetServerData((int)fuel, (int)belt, (int)lock);
    }

    // Dialogue serveur "@hudv" (id 9516) : ID du compte, CrestCoins, niveau de recherche, lieu (-1 / null = inchange)
    JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setHudInfoData(JNIEnv* pEnv, jobject thiz, jint account, jint coins, jint wanted, jstring location)
    {
        const char* loc = location ? pEnv->GetStringUTFChars(location, nullptr) : nullptr;
        HudInfo::SetServerData((int)account, (int)coins, (int)wanted, loc);
        if (loc) pEnv->ReleaseStringUTFChars(location, loc);
    }
}
