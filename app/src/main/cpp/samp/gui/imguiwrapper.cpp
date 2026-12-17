#include "main.h"
#include "imguiwrapper.h"
#include "uisettings.h"
#include <new>
#include <algorithm>

#include "game/game.h"
#include "net/netgame.h"

// voice
#include "voice/MicroIcon.h"
#include "voice/SpeakerList.h"
#include "voice/include/util/Render.h"


extern UI* pUI;
extern CNetGame* pNetGame;


ImGuiWrapper::ImGuiWrapper(const ImVec2& display_size, const std::string& font_path)
{
	m_displaySize = display_size;
	m_renderer = 0;
	m_fontRaster = nullptr;
	m_fontPath = font_path;

	m_vertexBuffer = nullptr;
	m_vertexBufferSize = 10000;
}

ImGuiWrapper::~ImGuiWrapper()
{
    shutdown();
}

bool ImGuiWrapper::initialize()
{
    Log::traceLastFunc("ImGuiWrapper::initialize");

    if (m_contextCreated)
        shutdown();

    IMGUI_CHECKVERSION();
    m_context = ImGui::CreateContext();
    m_contextCreated = (m_context != nullptr);
    if (!m_contextCreated) return false;

    ImGuiIO& io = ImGui::GetIO();
    io.DisplaySize = m_displaySize;
    io.DisplayFramebufferScale = ImVec2(1.0f, 1.0f);

    Log::addParameter("Loading font: %s", m_fontPath.c_str());
    ImFontConfig fontCfg;
    fontCfg.GlyphExtraSpacing.x = UISettings::outlineSize();

    static const ImWchar ranges[] =
            {
                    0x0020, 0x00FF, // Basic Latin + Latin Supplement
                    0x0400, 0x04FF, // Cyrillic + Cyrillic Supplement
                    0x0E00, 0x0E7F, // Thai
                    0x2DE0, 0x2DFF, // Cyrillic Extended-A
                    0xA640, 0xA69F, // Cyrillic Extended-B
                    0xF020, 0xF0FF,
                    0
            };

    ImFont* font = io.Fonts->AddFontFromFileTTF(m_fontPath.c_str(),
                                                UISettings::fontSize(), &fontCfg, ranges);

    if (font == nullptr)
    {
        Log::addParameter("font", font);
        shutdown();
        return false;
    }

    // Fonte compacta para as janelas de criacao de personagem. Adicionada
    // DEPOIS da principal para nao mudar a fonte padrao. Se falhar, fica
    // nullptr e o CharacterCreator usa a fonte normal.
    {
        ImFontConfig smallCfg;
        smallCfg.GlyphExtraSpacing.x = 0.0f;
        m_fontSmall = io.Fonts->AddFontFromFileTTF(m_fontPath.c_str(),
                                                   UISettings::fontSize() * 0.6f, &smallCfg, ranges);
    }

    if (!createFontTexture()) {
        Log::addParameter("ImGui font texture creation failed", 1);
        shutdown();
        return false;
    }

    m_renderer = new (std::nothrow) ImGuiRenderer(ImGui::GetBackgroundDrawList(), font);
    if (m_renderer == nullptr) {
        Log::addParameter("ImGui renderer allocation failed", 1);
        shutdown();
        return false;
    }

    // voice
    /*for (const auto& deviceInitCallback : Render::deviceInitCallbacks) {
        if (deviceInitCallback != nullptr) {
            deviceInitCallback();
        }
    }*/

    return true;
}


void ImGuiWrapper::render()
{
	ImGui::NewFrame();


	// voice
	/*if (pNetGame) {

		if (pUI->dialog()->visible() || pUI->playertablist()->visible() || pNetGame->GetTextDrawPool()->GetState()) {
			SpeakerList::Hide();
			MicroIcon::Hide();
		}
		else if (MicroIcon::hasShowed) {
			SpeakerList::Show();
			MicroIcon::Show();
		}

		for (const auto& renderCallback : Render::renderCallbacks) {
			if (renderCallback != nullptr) {
				renderCallback();
			}
		}
	}*/

	drawList();
	ImGui::Render();
	renderDrawData(ImGui::GetDrawData());
}

void ImGuiWrapper::shutdown()
{
	Log::traceLastFunc("ImGuiWrapper::shutdown");

	// voice
	/*for (const auto& deviceFreeCallback : Render::deviceFreeCallbacks) {
		if (deviceFreeCallback != nullptr) {
			deviceFreeCallback();
		}
	}*/

    // Release every ImGui-owned/native allocation. shutdown() may be called from
    // both UI::shutdown() and the base destructor, so it must remain idempotent.
	destroyFontTexture();
    delete m_renderer;
    m_renderer = nullptr;
    delete[] m_vertexBuffer;
    m_vertexBuffer = nullptr;
    m_vertexBufferSize = 0;
    m_fontSmall = nullptr;
    if (m_contextCreated) {
        ImGui::DestroyContext(m_context);
        m_context = nullptr;
        m_contextCreated = false;
    }
}

void ImGuiWrapper::setupRenderState(ImDrawData* draw_data)
{
	RwRenderStateSet(rwRENDERSTATEZTESTENABLE, (void*)0);
	RwRenderStateSet(rwRENDERSTATEZWRITEENABLE, (void*)0);
	RwRenderStateSet(rwRENDERSTATEVERTEXALPHAENABLE, (void*)1);
	RwRenderStateSet(rwRENDERSTATESRCBLEND, (void*)rwBLENDSRCALPHA);
	RwRenderStateSet(rwRENDERSTATEDESTBLEND, (void*)rwBLENDINVSRCALPHA);
	RwRenderStateSet(rwRENDERSTATEFOGENABLE, (void*)0);
	RwRenderStateSet(rwRENDERSTATECULLMODE, (void*)rwCULLMODECULLNONE);
	RwRenderStateSet(rwRENDERSTATEBORDERCOLOR, (void*)0);
	RwRenderStateSet(rwRENDERSTATEALPHATESTFUNCTION, (void*)rwALPHATESTFUNCTIONGREATER);
	RwRenderStateSet(rwRENDERSTATEALPHATESTFUNCTIONREF, (void*)2);
	RwRenderStateSet(rwRENDERSTATETEXTUREFILTER, (void*)rwFILTERLINEAR);
	RwRenderStateSet(rwRENDERSTATETEXTUREADDRESS, (void*)rwTEXTUREADDRESSCLAMP);

}

bool ImGuiWrapper::checkVertexBuffer(ImDrawData* draw_data)
{
    if (draw_data == nullptr || draw_data->TotalVtxCount < 0)
        return false;

    constexpr int kMaxUiVertices = 131072; // hard ceiling: about 3-4 MiB depending on ABI
    constexpr int kGrowthReserve = 2048;
    const int required = draw_data->TotalVtxCount;
    if (required > kMaxUiVertices) {
        Log::addParameter("ImGui vertex budget exceeded", required);
        return false;
    }

    if (m_vertexBuffer != nullptr && m_vertexBufferSize >= required)
        return true;

    Log::traceLastFunc("ImGuiWrapper::checkVertexBuffer");
    const int newCapacity = std::min(kMaxUiVertices, std::max(10000, required + kGrowthReserve));
    RwIm2DVertex* replacement = new (std::nothrow) RwIm2DVertex[newCapacity];
    if (replacement == nullptr) {
        Log::addParameter("ImGui vertex buffer allocation failed", newCapacity);
        return false;
    }

    // Allocate first, then release the old buffer. Never leave a dangling buffer
    // if allocation fails, and always pair new[] with delete[].
    delete[] m_vertexBuffer;
    m_vertexBuffer = replacement;
    m_vertexBufferSize = newCapacity;
    Log::addParameter("Vertex buffer reallocated. Size", m_vertexBufferSize);
    return true;
}

#include "game/sprite2d.h"
void ImGuiWrapper::renderDrawData(ImDrawData* draw_data)
{
	const RwReal nearScreenZ = CSprite2d::NearScreenZ;
	const RwReal recipNearClip = CSprite2d::RecipNearClip;

    if (draw_data == nullptr || draw_data->TotalVtxCount == 0 || !checkVertexBuffer(draw_data))
        return;
	setupRenderState(draw_data);

	RwIm2DVertex* vtx_dst = m_vertexBuffer;
	int vtx_offset = 0;

	for (int n = 0; n < draw_data->CmdListsCount; n++)
	{
		const ImDrawList* cmd_list = draw_data->CmdLists[n];
		const ImDrawVert* vtx_src = cmd_list->VtxBuffer.Data;
		const ImDrawIdx* idx_src = cmd_list->IdxBuffer.Data;

		for (int i = 0; i < cmd_list->VtxBuffer.Size; i++)
		{
			RwIm2DVertexSetScreenX(vtx_dst, vtx_src->pos.x);
			RwIm2DVertexSetScreenY(vtx_dst, vtx_src->pos.y);
			RwIm2DVertexSetScreenZ(vtx_dst, nearScreenZ);
			RwIm2DVertexSetRecipCameraZ(vtx_dst, recipNearClip);
			vtx_dst->emissiveColor = vtx_src->col;
			RwIm2DVertexSetU(vtx_dst, vtx_src->uv.x, recipCameraZ);
			RwIm2DVertexSetV(vtx_dst, vtx_src->uv.y, recipCameraZ);

			vtx_dst++;
			vtx_src++;
		}

		const ImDrawIdx* idx_buffer = cmd_list->IdxBuffer.Data;
		for (int cmd_i = 0; cmd_i < cmd_list->CmdBuffer.Size; cmd_i++)
		{
			const ImDrawCmd* pcmd = &cmd_list->CmdBuffer[cmd_i];
			if (pcmd->UserCallback)
			{
				pcmd->UserCallback(cmd_list, pcmd);
			}
			else
			{
				ImVec4 clip_rect;
				clip_rect.x = pcmd->ClipRect.x;
				clip_rect.y = pcmd->ClipRect.w;
				clip_rect.z = pcmd->ClipRect.z;
				clip_rect.w = pcmd->ClipRect.y;
				SetScissorRect((void*)&clip_rect);

				RwRenderStateSet(rwRENDERSTATETEXTURERASTER, (void*)pcmd->TextureId);
				RwIm2DRenderIndexedPrimitive(rwPRIMTYPETRILIST,
					&m_vertexBuffer[vtx_offset], (RwInt32)cmd_list->VtxBuffer.Size,
					(RwImVertexIndex*)idx_buffer, pcmd->ElemCount);
				RwRenderStateSet(rwRENDERSTATETEXTURERASTER, (void*)0);

				clip_rect = { 0.0f, 0.0f, 0.0f, 0.0f };
				SetScissorRect((void*)&clip_rect);
			}

			idx_buffer += pcmd->ElemCount;
		}
		vtx_offset += cmd_list->VtxBuffer.Size;
	}

}

bool ImGuiWrapper::createFontTexture()
{
	Log::traceLastFunc("ImGuiWrapper::createFontTexture");

	ImGuiIO& io = ImGui::GetIO();
	unsigned char* pxs;
	int width, height, bytes_per_pixel;
	io.Fonts->GetTexDataAsRGBA32(&pxs, &width, &height, &bytes_per_pixel);

    RwImage* font_img = RwImageCreate(width, height, bytes_per_pixel * 8);
    if (font_img == nullptr) {
        Log::addParameter("Font image allocation failed", width * height * bytes_per_pixel);
        return false;
    }
    RwImageAllocatePixels(font_img);
    if (font_img->cpPixels == nullptr) {
        Log::addParameter("Font image pixel allocation failed", width * height * bytes_per_pixel);
        RwImageDestroy(font_img);
        return false;
    }

	RwUInt8* pixels = font_img->cpPixels;
	for (int y = 0; y < font_img->height; y++)
	{
		memcpy((void*)pixels, pxs + font_img->stride * y, font_img->stride);
		pixels += font_img->stride;
	}

	RwInt32 w, h, d, flags;
	RwImageFindRasterFormat(font_img, rwRASTERTYPETEXTURE, &w, &h, &d, &flags);
    m_fontRaster = RwRasterCreate(w, h, d, flags);
    if (m_fontRaster == nullptr) {
        Log::addParameter("Font raster allocation failed", 1);
        RwImageDestroy(font_img);
        return false;
    }

    RwRaster* uploadedRaster = RwRasterSetFromImage(m_fontRaster, font_img);
    RwImageDestroy(font_img);
    if (uploadedRaster == nullptr) {
        Log::addParameter("Font raster upload failed", 1);
        RwRasterDestroy(m_fontRaster);
        m_fontRaster = nullptr;
        return false;
    }
    m_fontRaster = uploadedRaster;
    io.Fonts->TexID = (ImTextureID*)m_fontRaster;

	Log::addParameter("Atlas width", width);
	Log::addParameter("Atlas height", height);
	return true;

}

void ImGuiWrapper::destroyFontTexture()
{
	if (m_fontRaster)
	{
		ImGuiIO& io = ImGui::GetIO();
		RwRasterDestroy(m_fontRaster);
		m_fontRaster = nullptr;
		io.Fonts->TexID = (ImTextureID)0;
	}

}