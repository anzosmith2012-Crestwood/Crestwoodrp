#include "../game/VehiclePreview.h"
#include <algorithm>
#include "../main.h"
#include "../game/game.h"
#include "../net/netgame.h"
#include "gui.h"
#include "CharacterCreator.h"
#include "../game/PlayerTap.h"
#include "../game/WorldMarkers.h"
#include "../game/CombatButtons.h"
#include "../game/ButtonLayout.h"

void CwDrawAttackButton();   // game/EngineButton.cpp
#include "../game/Hotbar.h"
#include "../game/Speedometer.h"
#include "../game/HudInfo.h"
#include "../playertags.h"
#include "../net/playerbubblepool.h"
#include "../CDebugInfo.h"
// voice
#include "../voice/Plugin.h"
#include "../voice/MicroIcon.h"
#include "../voice/SpeakerList.h"
#include "../voice/Network.h"

#include "../gui/samp_widgets/voicebutton.h"
#include "game/Textures/TextureDatabaseRuntime.h"
#include "game/Streaming.h"
#include "game/Pools.h"
#include "../java/jniutil.h"
#include "obfuscate/str_obfuscator.hpp"

extern CNetGame* pNetGame;
extern CPlayerTags* pPlayerTags;
extern UI* pUI;
extern CJavaWrapper* pJavaWrapper;

UI::UI(const ImVec2& display_size, const std::string& font_path)
        : Widget(), ImGuiWrapper(display_size, font_path)
{
    UISettings::Initialize(display_size);
    this->setFixedSize(display_size);
}

bool UI::initialize()
{
    if (!ImGuiWrapper::initialize()) return false;

    m_splashScreen = new SplashScreen();
    this->addChild(m_splashScreen);
    m_splashScreen->setFixedSize(size());
    m_splashScreen->setPosition(ImVec2(0.0f, 0.0f));
    m_splashScreen->setVisible(true);

    m_chat = new Chat();
    this->addChild(m_chat);
    m_chat->setFixedSize(UISettings::chatSize());
    m_chat->setPosition(UISettings::chatPos());
    m_chat->setItemSize(UISettings::chatItemSize());
    m_chat->setVisible(false);

    m_buttonPanel = new ButtonPanel();
    this->addChild(m_buttonPanel);
    m_buttonPanel->setFixedSize(UISettings::buttonPanelSize());
    m_buttonPanel->setPosition(UISettings::buttonPanelPos());
    m_buttonPanel->setVisible(false);

    m_voiceButton = new VoiceButton();
    this->addChild(m_voiceButton);
    // [Crestwood] micro seul a droite, sous l'argent
    const ImVec2 cwDs = ImGui::GetIO().DisplaySize;
    const float cwMic = cwDs.y * 0.09f;
    m_voiceButton->setFixedSize(ImVec2(cwMic, cwMic));
    m_voiceButton->setPosition(ImVec2(cwDs.x * 0.956f - cwMic * 0.5f, cwDs.y * 0.236f - cwMic * 0.5f));
    m_voiceButton->setVisible(false);

    m_spawn = new Spawn();
    this->addChild(m_spawn);
    m_spawn->setFixedSize(UISettings::spawnSize());
    m_spawn->setPosition(UISettings::spawnPos());
    m_spawn->setVisible(false);

    m_dialog = new Dialog();
    this->addChild(m_dialog);
    m_dialog->setVisible(false);
    m_dialog->setMinSize(UISettings::dialogMinSize());
    m_dialog->setMaxSize(UISettings::dialogMaxSize());

    m_keyboard = new Keyboard();
    this->addChild(m_keyboard);
    {
        // [Crestwood] clavier cale dans l'ecran. Avant : base 640x480 etiree (ex. 1600x720 -> 1600x450 pose a y=330 = deborde de 60 px
        // sous l'ecran, boutons coupes, touches trop grosses). Maintenant : 50 % de la hauteur, colle en bas, centre, largeur bornee.
        const ImVec2 ds = this->size();
        // [fix clavier] pleine largeur de l'ecran (avant : 72 % de la largeur max, centre).
        const float kbH = ds.y * 0.62f;
        const float kbW = ds.x;
        m_keyboard->setFixedSize(ImVec2(kbW, kbH));
        m_keyboard->setPosition(ImVec2(0.0f, ds.y - kbH));
    }
    m_keyboard->setVisible(false);

    m_playerTabList = new PlayerTabList();
    this->addChild(m_playerTabList);
    m_playerTabList->setMinSize(UISettings::dialogMinSize());
    m_playerTabList->setMaxSize(UISettings::dialogMaxSize());
    m_playerTabList->setVisible(false);

    label = new Label(" ", ImColor(1.0f, 1.0f, 1.0f), true, UISettings::fontSize() / 2);
    pUI->addChild(label);

    label2 = new Label(" ", ImColor(1.0f, 1.0f, 1.0f), true, UISettings::fontSize() / 2);
    pUI->addChild(label2);

    label3 = new Label(" ", ImColor(1.0f, 1.0f, 1.0f), true, UISettings::fontSize() / 2);
    pUI->addChild(label3);

    label4 = new Label(" ", ImColor(1.0f, 1.0f, 1.0f), true, UISettings::fontSize() / 2);
    pUI->addChild(label4);


    m_debugInfo = new CDebugInfo();

    return true;
}

void UI::render()
{
    m_bPushNotSeen = false;
    ImGuiWrapper::render();

    renderDebug();

    ProcessPushedTextdraws();

    if (m_bNeedClearMousePos) {
        ImGuiIO& io = ImGui::GetIO();
        io.MousePos = ImVec2(-1, -1);
        m_bNeedClearMousePos = false;
    }

    if (m_bReleasePending) {
        // la frame qui vient de passer a vu l'appui : le relachement sera vu a la suivante
        ImGui::GetIO().MouseDown[0] = false;
        m_bNeedClearMousePos = true;
        m_bReleasePending = false;
    }
}

void UI::shutdown()
{
    if (m_debugInfo)
    {
        m_debugInfo->Shutdown(this);
        delete m_debugInfo;
        m_debugInfo = nullptr;
    }

    ImGuiWrapper::shutdown();
}

void UI::drawList()
{
    if (!visible()) return;

    if (pPlayerTags) pPlayerTags->Render(renderer());

    // bulles de discussion au-dessus des joueurs
    if (pNetGame && pNetGame->GetPlayerBubblePool()) pNetGame->GetPlayerBubblePool()->Render(renderer());

    // appui long sur un joueur : anneau de progression + ouverture du menu d'interaction
    PlayerTap::Render(renderer());

    // marqueurs 3D flottants (t-shirt des magasins de vetements, epingles des garages)
    WorldMarkers::Render(renderer());
    // boutons natifs VISER (visee permanente) / TIRER (drive-by passager)
    CombatButtons::Render(renderer());
    // bouton de tir : son dessin natif est saute (WidgetGta.cpp), il faut le dessiner ici
    CwDrawAttackButton();
    Speedometer::Render(renderer());
    Hotbar::Render(renderer());   // barre rapide
    HudInfo::Render(renderer());

    draw(renderer());
    VehiclePreview::Render();

    ButtonLayout::Render(renderer());

    CharacterCreator::Render();
}

void UI::touchEvent(const ImVec2& pos, TouchType type)
{
    if (m_keyboard->visible() && m_keyboard->contains(pos))
    {
        m_keyboard->touchEvent(pos, type);
        return;
    }

    if (m_dialog->visible() && m_dialog->contains(pos))
    {
        m_dialog->touchEvent(pos, type);
        return;
    }

    if (m_keyboard->visible()) return;   // rien ne passe sous / a cote du clavier
    Widget::touchEvent(pos, type);
}

enum eTouchType
{
    TOUCH_POP = 1,
    TOUCH_PUSH = 2,
    TOUCH_MOVE = 3
};

bool UI::OnTouchEvent(int type, bool multi, int x, int y)
{
    ImGuiIO& io = ImGui::GetIO();

    VoiceButton* vbutton = pUI->voicebutton();
    switch (type)
    {
        case TOUCH_PUSH:
            io.MousePos = ImVec2(x, y);
            io.MouseDown[0] = true;
            m_bPushNotSeen = true;
            m_bReleasePending = false;
            break;

        case TOUCH_POP:
            if (m_bPushNotSeen) {
                // aucune frame ImGui n'a encore vu l'appui : on retarde le relachement
                m_bReleasePending = true;
            } else {
                io.MouseDown[0] = false;
                m_bNeedClearMousePos = true;
            }
            break;

        case TOUCH_MOVE:
            io.MousePos = ImVec2(x, y);
            break;
    }

    return true;
}

#include "../settings.h"
extern CGame *pGame;
extern CSettings* pSettings;

void UI::renderDebug()
{
    if (m_debugInfo)
    {
        m_debugInfo->Render(this);
    }
}

void UI::PushToBufferedQueueTextDrawPressed(uint16_t textdrawId)
{
    BUFFERED_COMMAND_TEXTDRAW* pCmd = m_BufferedCommandTextdraws.WriteLock();

    pCmd->textdrawId = textdrawId;

    m_BufferedCommandTextdraws.WriteUnlock();
}

void UI::ProcessPushedTextdraws()
{
    BUFFERED_COMMAND_TEXTDRAW* pCmd = nullptr;
    while (pCmd = m_BufferedCommandTextdraws.ReadLock())
    {
        RakNet::BitStream bs;
        bs.Write(pCmd->textdrawId);
        pNetGame->GetRakClient()->RPC(&RPC_ClickTextDraw, &bs, HIGH_PRIORITY, RELIABLE_SEQUENCED, 0, false, UNASSIGNED_NETWORK_ID, 0);
        m_BufferedCommandTextdraws.ReadUnlock();
    }
}