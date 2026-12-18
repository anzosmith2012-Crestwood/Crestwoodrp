// [Crestwood] Pont JNI du HUD natif : SAMP.java -> Hotbar / Speedometer. Aucun WebView.
#include <jni.h>
#include "game/Hotbar.h"
#include "game/Speedometer.h"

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
    JNIEXPORT void JNICALL Java_com_gta_game_SAMP_setSpeedoData(JNIEnv* pEnv, jobject thiz, jint fuel, jint belt)
    {
        Speedometer::SetServerData((int)fuel, (int)belt);
    }
}
