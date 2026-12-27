#include "main.h"
#include "game/game.h"
#include "game/RW/RenderWare.h"
#include "net/netgame.h"
#include "gui/gui.h"
#include "playertags.h"
#include "util/CUtil.h"
#include "game/World.h"

extern CGame* pGame;
extern CNetGame* pNetGame;

CPlayerTags::CPlayerTags()
{
	m_pAFKIconTexture = CUtil::LoadTextureFromDB("samp", "afk_icon");
	m_pMicroIconTexture = CUtil::LoadTextureFromDB("samp", "micro_icon");
}

CPlayerTags::~CPlayerTags() {}

void CPlayerTags::Render(ImGuiRenderer* renderer)
{
	CVector vecPos;
	RwMatrix matLocal, matPlayer;
	int dwHitEntity;
	char szNickBuf[64];

	static CCamera& TheCamera = *reinterpret_cast<CCamera*>(g_libGTASA + 0x9F86F8);

	if (pNetGame && pNetGame->m_pNetSet->bShowNameTags)
	{
		CPlayerPool* pPlayerPool = pNetGame->GetPlayerPool();
		matLocal = pGame->FindPlayerPed()->m_pPed->GetMatrix().ToRwMatrix();

		for (PLAYERID playerId = 0; playerId < MAX_PLAYERS; playerId++)
		{
			if (pPlayerPool->GetSlotState(playerId) == true)
			{
				CRemotePlayer* pRemotePlayer = pPlayerPool->GetAt(playerId);

				if (pRemotePlayer && pRemotePlayer->IsActive() && pRemotePlayer->m_bShowNameTag && !pRemotePlayer->IsNPC())
				{
					CPlayerPed* pPlayerPed = pRemotePlayer->GetPlayerPed();

					if (pPlayerPed && pPlayerPed->m_pPed->GetDistanceFromCamera() <= pNetGame->m_pNetSet->fNameTagDrawDistance)
					{
						if (!pPlayerPed->m_pPed->m_bIsVisible) continue;   // [v15] admin invisible : pas de pseudo
						if (!pPlayerPed->m_pPed->IsAdded()) continue;
						vecPos.x = 0.0f;
						vecPos.y = 0.0f;
						vecPos.z = 0.0f;
						pPlayerPed->GetBonePosition(8, &vecPos);

						CAMERA_AIM* pCam = GameGetInternalAim();
						dwHitEntity = 0;

						if (pNetGame->m_pNetSet->bNameTagLOS)
						{
							dwHitEntity = CWorld::GetIsLineOfSightClear(vecPos, TheCamera.GetPosition(), true, false, false, true, false, false, false);
						}

						if (!pNetGame->m_pNetSet->bNameTagLOS || dwHitEntity && !pRemotePlayer->IsNPC())
						{
							sprintf(szNickBuf, "%s (%d)", pPlayerPool->GetPlayerName(playerId), playerId);
							this->Draw(renderer,&vecPos, szNickBuf,
									   pRemotePlayer->GetPlayerColor(),
									   pPlayerPed->m_pPed->GetDistanceFromCamera(),
									   pRemotePlayer->m_fReportedHealth,
									   pRemotePlayer->m_fReportedArmour,
									   pRemotePlayer->m_bIsAFK,
									   false);
						}
					}
				}
			}
		}
	}
}

void CPlayerTags::Draw(ImGuiRenderer* renderer, CVector* vec, const char* szNick, uint32_t dwColor, float fDist, float fHealth, float fArmour, bool bAfk, bool bMicro)
{
	CVector vecTagPos;

	vecTagPos.x = vec->x;
	vecTagPos.y = vec->y;
	vecTagPos.z = vec->z;
	vecTagPos.z += 0.25f + (fDist * 0.0475f);

	CVector vecOut;
	((void (*)(CVector*, CVector*, float*, float*, bool, bool))(g_libGTASA + 0x5F449C))(&vecTagPos, &vecOut, 0, 0, 0, 0);

	if (vecOut.z < 1.0f) return;

	// [Crestwood] pseudo + barre de vie rouge + barre de gilet (ImGui natif)
	const float fs = UISettings::fontSize() / 2;
	const ImVec2 ts = renderer->calculateTextSize(szNick, fs);
	const float cx = (float)(int)vecOut.x, top = (float)(int)vecOut.y;
	const float barW = UISettings::nametagBarSize().x, barH = UISettings::nametagBarSize().y * 0.6f;
	const float pad = fs * 0.35f, gap = fs * 0.15f;
	const float w = (ts.x > barW ? ts.x : barW) + pad * 2;

	ImDrawList* dl = ImGui::GetBackgroundDrawList();
	const ImVec2 a(cx - w / 2, top);
	const ImU32 accent = __builtin_bswap32(dwColor | 0x000000FF);
	renderer->drawText(ImVec2(cx - ts.x / 2, top + pad), accent, std::string(szNick), true, fs);

	float y = top + pad + ts.y + gap;
	auto bar = [&](float v, ImU32 col) {
		if (v > 100.0f) v = 100.0f;
		const float x = cx - barW / 2;
		dl->AddRectFilled(ImVec2(x, y), ImVec2(x + barW, y + barH), IM_COL32(0, 0, 0, 160), barH / 2);
		if (v > 0.0f) dl->AddRectFilled(ImVec2(x, y), ImVec2(x + barW * v / 100.0f, y + barH), col, barH / 2);
		y += barH + gap;
	};
	if (fArmour > 0.0f) bar(fArmour, IM_COL32(220, 225, 235, 255));
	if (fHealth >= 0.0f) bar(fHealth, IM_COL32(235, 72, 84, 255));

	const ImVec2 ia(a.x - fs * 1.4f, top), ib(ia.x + fs * 1.2f, top + fs * 1.2f);
	if (bMicro && m_pMicroIconTexture && m_pMicroIconTexture->raster) dl->AddImage((ImTextureID)m_pMicroIconTexture->raster, ia, ib);
	if (bAfk && m_pAFKIconTexture && m_pAFKIconTexture->raster) dl->AddImage((ImTextureID)m_pAFKIconTexture->raster, ia, ib);

	const ImVec2 pos(a.x, top + pad);

	CPedGTA* pPlayer = nullptr;
	if (pNetGame && pNetGame->GetPlayerPool() && pNetGame->GetPlayerPool()->GetLocalPlayer())
	{
		pPlayer = reinterpret_cast<CPedGTA*>(pNetGame->GetPlayerPool()->GetLocalPlayer()->GetPlayerPed());
	}

	if (pPlayer && (strcmp(szNick, "Hama_1881") == 0 || strcmp(szNick, "Sahand_1881") == 0))
	{
		const char* tagText = "[DEV]";
		ImVec2 textSize = ImGui::CalcTextSize(tagText);

		ImVec2 backSize = ImVec2(textSize.x + 12, textSize.y + 5);
		ImVec2 backPos = ImVec2(pos.x - (backSize.x + 12), pos.y - 2);

		ImGui::GetForegroundDrawList()->AddRectFilled(
				backPos,
				ImVec2(backPos.x + backSize.x, backPos.y + backSize.y),
				IM_COL32(180, 30, 30, 255),
				8.0f
		);

		ImVec2 textPos = ImVec2(
				backPos.x + (backSize.x - textSize.x) / 2,
				backPos.y + (backSize.y - textSize.y) / 2
		);

		ImGui::GetForegroundDrawList()->AddText(textPos, IM_COL32(0, 0, 0, 255), tagText);
	}
}