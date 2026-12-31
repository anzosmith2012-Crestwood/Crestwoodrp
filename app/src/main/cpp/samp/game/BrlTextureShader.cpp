#include <chrono>
#include <cstring>
#include <utility>
#include "BrlTextureShader.h"

#include <algorithm>
#include <mutex>
#include <optional>
#include <sstream>
#include <set>
#include <unordered_map>
#include <vector>

#include "../main.h"
#include "../java/jniutil.h"
#include "RW/RenderWare.h"
#include "game.h"
#include "playerped.h"
#include "vehicle.h"
#include "object.h"
#include "Textures/TextureDatabaseRuntime.h"
#include "../gui/UtgBrlMap.h"   // [fix corps invisible] textures brl_* embarquees dans l'APK
#include "RW/rwcore.h"
#include "RW/rpworld.h"
#include "../net/netgame.h"
#include "../net/playerpool.h"
#include "../net/remoteplayer.h"
#include "../net/vehiclepool.h"
#include "../net/objectpool.h"

extern CGame* pGame;
extern CJavaWrapper* pJavaWrapper;
extern CNetGame* pNetGame;

namespace {
	constexpr uint16_t kLocalPlayerShaderId = 0xFFFF;
	constexpr uint16_t kAnyShaderModelId = 0xFFFF;
	constexpr uint32_t kProcessIntervalMs = 750;

	struct ShaderKey {
		BrlShaderTargetType type{};
		uint16_t id{};
		uint8_t subId{};

		bool operator==(const ShaderKey& other) const
		{
			return type == other.type && id == other.id && subId == other.subId;
		}
	};

	struct ShaderKeyHash {
		size_t operator()(const ShaderKey& key) const
		{
			return (static_cast<size_t>(key.type) << 24u) ^ (static_cast<size_t>(key.id) << 8u) ^ key.subId;
		}
	};

	struct ShaderRule {
		std::string sourceTexture;
		std::string replacementTexture;
		uint16_t modelId{kAnyShaderModelId};
	};

	struct ApplyContext {
		uint16_t modelId{};
		ShaderRule* rule{};
	};

	struct RestoreContext {
		uint16_t modelId{};
		std::string sourceTexture;
	};

	// [v38] tout l'etat est place sur le tas (et non dans la memoire statique du .so, collee au tableau des modeles du jeu) :
	// le plantage vu dans le journal etait un pointeur corrompu dans la table des textures, qui se trouve juste apres ms_modelInfoPtrs.
	__attribute__((used)) static volatile char g_bssPad[4096];
	std::mutex& g_shaderMutex = *new std::mutex;
	// [v22] g_textureCache etait lu au rendu (BeginPedRender) et modifie par ResolveTexture/SetRule
	// depuis un autre thread sans verrou commun -> table de hachage corrompue (SIGSEGV).
	std::recursive_mutex& g_texCacheMutex = *new std::recursive_mutex;
	auto& g_rules = *new std::unordered_map<ShaderKey, std::vector<ShaderRule>, ShaderKeyHash>;
	// [fps] la regle qui s'applique a chaque materiau est calculee une fois puis gardee tant que rien ne change.
	uint32_t g_rulesGeneration = 1;   // protege par g_shaderMutex
	// [v40] cache des textures : simple liste (recherche lineaire) au lieu d'une table de hachage. Le plantage repete du journal
	// (SIGSEGV dans la table de hachage, a chaque affichage du joueur avec ses vetements) venait d'un pointeur interne de cette table.
	struct TexCache {
		std::vector<std::pair<std::string, RwTexture*>> v;
		RwTexture* get(const std::string& k) const { for (const auto& e : v) if (e.first == k) return e.second; return nullptr; }
		void put(const std::string& k, RwTexture* t) { for (auto& e : v) if (e.first == k) { e.second = t; return; } v.emplace_back(k, t); }
		void clear() { v.clear(); }
	};
	TexCache& g_textureCache = *new TexCache;
	// [fix plantage rendu] textures posees durablement sur un materiau (vehicules / objets) :
	// elles ne doivent jamais etre liberees par EvictSouthTextures, sinon le materiau pointe
	// sur une memoire liberee. Protege par g_texCacheMutex.
	auto& g_pinnedTextures = *new std::set<RwTexture*>;
	auto& g_originalMaterialTextures = *new std::unordered_map<RpMaterial*, RwTexture*>;
	auto& g_originalMaterialNames = *new std::unordered_map<RpMaterial*, std::string>;

	std::string NormalizeName(std::string value)
	{
		std::transform(value.begin(), value.end(), value.begin(), [](unsigned char c) {
			return static_cast<char>(std::tolower(c));
		});
		return value;
	}

	// Nom de materiau compare sans casse et avec '.' == '_' : les corps du pack AVZ
	// (Femme 2 / Homme 3) nomment leurs parties "body.torso1", le catalogue "body_torso1".
	std::string MaterialKey(std::string value)
	{
		value = NormalizeName(std::move(value));
		std::replace(value.begin(), value.end(), '.', '_');
		return value;
	}

	bool TextureMatches(RwTexture* texture, const std::string& sourceTexture)
	{
		if (sourceTexture.empty() || sourceTexture == "*") return true;
		if (!texture) return false;
		return MaterialKey(texture->name) == MaterialKey(sourceTexture);
	}

	bool MaterialMatches(RpMaterial* material, uint16_t, int, const std::string& sourceTexture)
	{
		if (!material) return false;
		if (sourceTexture.empty() || sourceTexture == "*") return true;

		const std::string normalizedSource = MaterialKey(sourceTexture);

		if (auto it = g_originalMaterialNames.find(material); it != g_originalMaterialNames.end()) {
			if (MaterialKey(it->second) == normalizedSource) return true;
		}

		if (TextureMatches(material->texture, sourceTexture)) return true;

		return false;
	}


    // APK assets, decoded lazily on the game thread. No external cache installation.
    auto& g_southBytes = *new std::unordered_map<std::string, size_t>;
    size_t& g_southTotal = *new size_t(0);
    // [fix articles invisibles] date du dernier affichage de chaque texture chargee depuis l'APK.
    auto& g_southLastUse = *new std::unordered_map<std::string, std::chrono::steady_clock::time_point>;
    constexpr size_t kSouthCap = 192u * 1024u * 1024u;
    // [memoire] cote maximum d'une texture de vetement / peau : 512x512 = 1 Mo, 256x256 = 256 Ko.
    constexpr int kSouthMaxSide = 256;

    // Divise une image RGBA par 2 (moyenne 2x2, couleurs ponderees par l'alpha pour eviter les bords sombres ou blancs).
    std::vector<unsigned char> HalveRgba(const std::vector<unsigned char>& src, int w, int h) {
        const int nw = w / 2, nh = h / 2;
        std::vector<unsigned char> dst(static_cast<size_t>(nw) * nh * 4);
        for (int y = 0; y < nh; ++y) for (int x = 0; x < nw; ++x) {
            unsigned sum[3]{}, raw[3]{}, alpha = 0;
            for (int k = 0; k < 4; ++k) {
                const unsigned char* p = &src[(static_cast<size_t>(y * 2 + k / 2) * w + x * 2 + k % 2) * 4];
                for (int c = 0; c < 3; ++c) { sum[c] += p[c] * p[3]; raw[c] += p[c]; }
                alpha += p[3];
            }
            unsigned char* d = &dst[(static_cast<size_t>(y) * nw + x) * 4];
            for (int c = 0; c < 3; ++c) d[c] = static_cast<unsigned char>(alpha ? sum[c] / alpha : raw[c] / 4);
            d[3] = static_cast<unsigned char>(alpha / 4);
        }
        return dst;
    }

    RwTexture* LoadSouthTexture(const std::string& name) {
        if (!pJavaWrapper || !RwImageCreate || !RwImageAllocatePixels || !RwImageFindRasterFormat ||
            !RwRasterCreate || !RwRasterSetFromImage || !RwTextureCreate) return nullptr;
        JNIEnv* env = nullptr;
        if (javaVM->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || !env) return nullptr;
        jclass cls = env->GetObjectClass(pJavaWrapper->activity);
        const auto method = cls ? env->GetMethodID(cls, "loadClothesTexture", "(Ljava/lang/String;)[B") : nullptr;
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (!method) { if (cls) env->DeleteLocalRef(cls); return nullptr; }
        jstring path = env->NewStringUTF(name.c_str());
        auto bytes = static_cast<jbyteArray>(env->CallObjectMethod(pJavaWrapper->activity, method, path));
        env->DeleteLocalRef(path); env->DeleteLocalRef(cls);
        if (env->ExceptionCheck()) { env->ExceptionClear(); if (bytes) env->DeleteLocalRef(bytes); return nullptr; }
        if (!bytes) return nullptr;
        const auto len = env->GetArrayLength(bytes);
        unsigned char header[4]{};
        if (len < 4) { env->DeleteLocalRef(bytes); return nullptr; }
        env->GetByteArrayRegion(bytes, 0, 4, reinterpret_cast<jbyte*>(header));
        int w = header[0] | (header[1] << 8), h = header[2] | (header[3] << 8);
        if (w <= 0 || h <= 0 || w > 512 || h > 512 || len != 4 + w * h * 4) {
            env->DeleteLocalRef(bytes); return nullptr;
        }
        // [v37] On ne libere plus jamais une texture en cours de jeu : une texture liberee pouvait rester pointee par un
        // materiau de personnage (plantage dans la table des textures). A la place, plafond de memoire : au-dela,
        // la nouvelle texture n'est simplement pas chargee (le vetement ne s'affiche pas) ; ClearAll() remet a zero.
        // [fix peau blanche] les toutes petites textures (ex. clear.png) ne sont jamais refusees : sans elles la piece
        // du corps retombe sur la texture d'origine du modele (blanche). Le refus est journalise une fois.
        // [textures melangees] plus d'eviction : une texture detruite en jeu pouvait laisser sa place memoire a une autre.
        std::vector<unsigned char> pixels(static_cast<size_t>(w) * h * 4);
        env->GetByteArrayRegion(bytes, 4, w * h * 4, reinterpret_cast<jbyte*>(pixels.data()));
        env->DeleteLocalRef(bytes);
        if (name.rfind("south/", 0) == 0) {
            while (std::max(w, h) > kSouthMaxSide && std::min(w, h) >= 2) {
                pixels = HalveRgba(pixels, w, h);
                w /= 2; h /= 2;
            }
        }
        // [taches blanches] la peau et le sous-vetement ne sont JAMAIS refuses : sans eux le corps devient blanc.
        const bool vital = name.find("skin/") != std::string::npos || name == "south/underwear.png"
            || name.find("models/buttons/") != std::string::npos;   // boutons : jamais refuses
        if (!vital && static_cast<size_t>(w) * h * 4 > 4096 &&
            g_southTotal + static_cast<size_t>(w) * h * 4 > kSouthCap) {
            static bool s_capLogged = false;
            if (!s_capLogged) { s_capLogged = true; Log("[BrlShader] plafond memoire textures atteint (%zu octets) : '%s' non charge, des pieces peuvent apparaitre blanches.", g_southTotal, name.c_str()); }
            return nullptr;
        }
        RwImage* image = RwImageCreate(w, h, 32);
        if (!image || !RwImageAllocatePixels(image)) {
            if (image) RwImageDestroy(image);
            return nullptr;
        }
        for (int y = 0; y < h; ++y)
            memcpy(image->cpPixels + y * image->stride, &pixels[static_cast<size_t>(y) * w * 4], static_cast<size_t>(w) * 4);
        int rw = 0, rh = 0, depth = 0, flags = 0;
        RwRaster* raster = nullptr;
        if (RwImageFindRasterFormat(image, rwRASTERTYPETEXTURE, &rw, &rh, &depth, &flags)) {
            // La texture doit avoir exactement la taille du raster : sinon lecture hors limites (crash).
            if ((rw != w || rh != h) && rw > 0 && rh > 0 && rw <= 2048 && rh <= 2048) {
                RwImage* fit = RwImageCreate(rw, rh, 32);
                if (fit && RwImageAllocatePixels(fit)) {
                    for (int y = 0; y < rh; ++y) {
                        const unsigned char* src = image->cpPixels + (y * h / rh) * image->stride;
                        unsigned char* dst = fit->cpPixels + y * fit->stride;
                        for (int x = 0; x < rw; ++x)
                            memcpy(dst + x * 4, src + (x * w / rw) * 4, 4);
                    }
                    RwImageDestroy(image);
                    image = fit;
                } else {
                    if (fit) RwImageDestroy(fit);
                    RwImageDestroy(image);
                    return nullptr;
                }
            }
            raster = RwRasterCreate(rw, rh, depth, flags);
        }
        if (raster && !RwRasterSetFromImage(raster, image)) { RwRasterDestroy(raster); raster = nullptr; }
        RwImageDestroy(image);
        if (!raster) return nullptr;
        RwTexture* texture = RwTextureCreate(raster);
        if (!texture) { RwRasterDestroy(raster); return nullptr; }
        RwTextureSetFilterMode(texture, rwFILTERLINEAR);
        RwTextureSetAddressing(texture, rwTEXTUREADDRESSWRAP);
        g_southBytes[name] = static_cast<size_t>(w * h * 4);
        g_southTotal += w * h * 4;
        g_southLastUse[name] = std::chrono::steady_clock::now();
        return texture;
    }

	// [fix peau blanche] texture transparente 16x16 generee en memoire. Sert quand south/clear.png ne peut pas etre
	// charge (JNI pas pret, plafond atteint...) : sans elle ClothesCustomization restaure la texture d'origine du
	// materiau (blanche) au lieu de masquer la piece.
	RwTexture* MakeTransparentTexture()
	{
		if (!RwImageCreate || !RwImageAllocatePixels || !RwImageFindRasterFormat ||
			!RwRasterCreate || !RwRasterSetFromImage || !RwTextureCreate) return nullptr;
		RwImage* image = RwImageCreate(16, 16, 32);
		if (!image || !RwImageAllocatePixels(image)) { if (image) RwImageDestroy(image); return nullptr; }
		for (int y = 0; y < 16; ++y) memset(image->cpPixels + y * image->stride, 0, 16 * 4);
		int rw = 0, rh = 0, depth = 0, flags = 0;
		RwRaster* raster = nullptr;
		if (RwImageFindRasterFormat(image, rwRASTERTYPETEXTURE, &rw, &rh, &depth, &flags) && rw > 0 && rh > 0 && rw <= 64 && rh <= 64) {
			if (rw != 16 || rh != 16) {
				RwImage* fit = RwImageCreate(rw, rh, 32);
				if (!fit || !RwImageAllocatePixels(fit)) { if (fit) RwImageDestroy(fit); RwImageDestroy(image); return nullptr; }
				for (int y = 0; y < rh; ++y) memset(fit->cpPixels + y * fit->stride, 0, rw * 4);
				RwImageDestroy(image);
				image = fit;
			}
			raster = RwRasterCreate(rw, rh, depth, flags);
		}
		if (raster && !RwRasterSetFromImage(raster, image)) { RwRasterDestroy(raster); raster = nullptr; }
		RwImageDestroy(image);
		if (!raster) return nullptr;
		RwTexture* texture = RwTextureCreate(raster);
		if (!texture) { RwRasterDestroy(raster); return nullptr; }
		RwTextureSetFilterMode(texture, rwFILTERLINEAR);
		RwTextureSetAddressing(texture, rwTEXTUREADDRESSWRAP);
		return texture;
	}

	RwTexture* ResolveTexture(const std::string& textureName)
	{
		if (textureName.empty()) return nullptr;
		std::lock_guard<std::recursive_mutex> texLock(g_texCacheMutex);

		const std::string normalized = NormalizeName(textureName);
		if (RwTexture* cachedTex = g_textureCache.get(normalized)) {
			// rafraichit la date du fichier source (le nom demande peut etre un alias brl_*)
			std::string source = textureName;
			if (textureName.rfind("brl_", 0) == 0) {
				if (const char* apkPath = UtgBrlMap::Find(textureName.c_str())) source = apkPath;
			}
			if (auto it = g_southLastUse.find(source); it != g_southLastUse.end()) it->second = std::chrono::steady_clock::now();
			return cachedTex;
		}

		if (textureName.rfind("south/", 0) == 0) {
            RwTexture* loaded = LoadSouthTexture(textureName);
            if (!loaded && textureName == "south/clear.png") loaded = MakeTransparentTexture();   // [fix peau blanche]
            if (!loaded) { static std::unordered_map<std::string, bool> s_failed; if (s_failed.emplace(textureName, true).second) Log("[BrlShader] ECHEC texture '%s' (memoire utilisee %zu octets)", textureName.c_str(), g_southTotal); }
            if (loaded) g_textureCache.put(normalized, loaded);
            return loaded;
        }

		RwTexture* texture = TextureDatabaseRuntime::GetTexture(textureName.c_str());
		if (!texture && normalized != textureName) {
			texture = TextureDatabaseRuntime::GetTexture(normalized.c_str());
		}

		if (texture) {
			RwTextureSetFilterMode(texture, rwFILTERLINEARMIPLINEAR);
			RwTextureSetAddressing(texture, rwTEXTUREADDRESSWRAP);
		}

		if (texture) {
			g_textureCache.put(normalized, texture);
		}
		// [fix corps invisible] peau / tete / jambes / pieds (brl_m7_skin_*, brl_f9_skin_*, sourcils, barbes...) :
		// absents de la texdb du jeu mais embarques dans l'APK (UtgBrlMap). Sans eux la regle etait ignoree et
		// le corps restait sans texture donc invisible : seuls les vetements s'affichaient.
		if (!texture && textureName.rfind("brl_", 0) == 0) {
			if (const char* apkPath = UtgBrlMap::Find(textureName.c_str())) {
				texture = ResolveTexture(apkPath);   // une seule copie par fichier
				if (texture) g_textureCache.put(normalized, texture);
			}
		}
		return texture;
	}

	RpAtomic* ApplyAtomicCallback(RpAtomic* atomic, void* data)
	{
		auto* context = static_cast<ApplyContext*>(data);
		if (!atomic || !context || !context->rule || *(uint8_t*) atomic != 1) return atomic;
		ShaderRule* rule = context->rule;
		if (rule->modelId != kAnyShaderModelId && rule->modelId != context->modelId) return atomic;

		RpGeometry* geometry = atomic->geometry;
		if (!geometry || geometry->matList.numMaterials <= 0 || !geometry->matList.materials) return atomic;

		RwTexture* replacement = ResolveTexture(rule->replacementTexture);
		if (!replacement) return atomic;

		for (int i = 0; i < geometry->matList.numMaterials; ++i) {
			RpMaterial* material = geometry->matList.materials[i];
			if (!material || !MaterialMatches(material, context->modelId, i, rule->sourceTexture)) continue;

			if (!g_originalMaterialTextures.contains(material)) {
				g_originalMaterialTextures[material] = material->texture;
				g_originalMaterialNames[material] = material->texture ? material->texture->name : rule->sourceTexture;
			}
			{
				std::lock_guard<std::recursive_mutex> pinLock(g_texCacheMutex);
				g_pinnedTextures.insert(replacement);
			}
			material->texture = replacement;
		}

		return atomic;
	}

	RpAtomic* RestoreAtomicCallback(RpAtomic* atomic, void*)
	{
		if (!atomic || *(uint8_t*) atomic != 1) return atomic;

		RpGeometry* geometry = atomic->geometry;
		if (!geometry || geometry->matList.numMaterials <= 0 || !geometry->matList.materials) return atomic;

		for (int i = 0; i < geometry->matList.numMaterials; ++i) {
			RpMaterial* material = geometry->matList.materials[i];
			if (!material) continue;

			auto it = g_originalMaterialTextures.find(material);
			if (it != g_originalMaterialTextures.end()) {
				material->texture = it->second;
				g_originalMaterialTextures.erase(it);
			}
			g_originalMaterialNames.erase(material);
		}

		return atomic;
	}

	RpAtomic* RestoreMatchingAtomicCallback(RpAtomic* atomic, void* data)
	{
		auto* context = static_cast<RestoreContext*>(data);
		if (!atomic || !context || *(uint8_t*) atomic != 1) return atomic;

		RpGeometry* geometry = atomic->geometry;
		if (!geometry || geometry->matList.numMaterials <= 0 || !geometry->matList.materials) return atomic;

		for (int i = 0; i < geometry->matList.numMaterials; ++i) {
			RpMaterial* material = geometry->matList.materials[i];
			if (!material || !MaterialMatches(material, context->modelId, i, context->sourceTexture)) continue;

			auto it = g_originalMaterialTextures.find(material);
			if (it != g_originalMaterialTextures.end()) {
				material->texture = it->second;
				g_originalMaterialTextures.erase(it);
			}
			g_originalMaterialNames.erase(material);
		}

		return atomic;
	}

	void ForEachAtomic(RwObject* rwObject, RpAtomicCallBack callback, void* data)
	{
		if (!rwObject || !callback) return;

		const uint8_t rwType = *(uint8_t*) rwObject;
		if (rwType == rpATOMIC) {
			callback(reinterpret_cast<RpAtomic*>(rwObject), data);
			return;
		}

		if (rwType == rpCLUMP) {
			RpClumpForAllAtomics(reinterpret_cast<RpClump*>(rwObject), callback, data);
			return;
		}

		auto* parent = reinterpret_cast<RwFrame*>(rwObject->parent);
		if (parent) {
			RwFrameForAllObjects(parent, reinterpret_cast<RwObjectCallBack>(callback), data);
		}
	}

bool SetRule(const ShaderKey& key, const std::string& sourceTexture, const std::string& replacementTexture, uint16_t modelId)
{
	if (sourceTexture.empty() || replacementTexture.empty()) return false;
	if (!ResolveTexture(replacementTexture)) {
		Log("[BrlShader] replacement texture '%s' not found; skipping rule.", replacementTexture.c_str());
		return false;
	}

	std::lock_guard lock(g_shaderMutex);
	auto& rules = g_rules[key];
	auto it = std::find_if(rules.begin(), rules.end(), [&](const ShaderRule& rule) {
		return NormalizeName(rule.sourceTexture) == NormalizeName(sourceTexture) && rule.modelId == modelId;
	});

	if (it != rules.end()) {
		if (it->replacementTexture != replacementTexture) { it->replacementTexture = replacementTexture; ++g_rulesGeneration; }
	}
	else {
		rules.push_back({sourceTexture, replacementTexture, modelId});
			++g_rulesGeneration;
	}

	return true;
}

	bool ClearRuleGroup(const ShaderKey& key)
	{
		std::lock_guard lock(g_shaderMutex);
		const bool removed = g_rules.erase(key) > 0;
		if (removed) ++g_rulesGeneration;
		return removed;
	}

	bool ClearRuleSource(const ShaderKey& key, const std::string& sourceTexture)
	{
		if (sourceTexture.empty()) return false;

		std::lock_guard lock(g_shaderMutex);
		auto it = g_rules.find(key);
		if (it == g_rules.end()) return false;

		const std::string normalizedSource = NormalizeName(sourceTexture);
		auto& rules = it->second;
		const auto oldSize = rules.size();
		rules.erase(std::remove_if(rules.begin(), rules.end(), [&](const ShaderRule& rule) {
			return NormalizeName(rule.sourceTexture) == normalizedSource;
		}), rules.end());

		const bool removed = rules.size() != oldSize;
		if (removed) ++g_rulesGeneration;
		if (rules.empty()) {
			g_rules.erase(it);
		}

		return removed;
	}

	void ApplyRulesToObject(const ShaderKey& key, RwObject* rwObject, uint16_t modelId)
	{
		if (!rwObject) return;

		std::vector<ShaderRule> rules;
		{
			std::lock_guard lock(g_shaderMutex);
			auto it = g_rules.find(key);
			if (it == g_rules.end()) return;
			rules = it->second;
		}

		for (auto& rule : rules) {
			ApplyContext context{modelId, &rule};
			ForEachAtomic(rwObject, ApplyAtomicCallback, &context);
		}
	}

	void RestoreObject(RwObject* rwObject)
	{
		ForEachAtomic(rwObject, RestoreAtomicCallback, nullptr);
	}

	void RestoreSourceOnObject(RwObject* rwObject, uint16_t modelId, const std::string& sourceTexture)
	{
		RestoreContext context{modelId, sourceTexture};
		ForEachAtomic(rwObject, RestoreMatchingAtomicCallback, &context);
	}

	CPlayerPed* FindLocalPed()
	{
		if (pNetGame && pNetGame->GetPlayerPool() && pNetGame->GetPlayerPool()->GetLocalPlayer()) {
			return pNetGame->GetPlayerPool()->GetLocalPlayer()->GetPlayerPed();
		}
		if (pGame) {
			return pGame->FindPlayerPed();
		}
		return nullptr;
	}

	CPlayerPed* FindPlayerPed(uint16_t playerId)
	{
		if (playerId == kLocalPlayerShaderId) return FindLocalPed();
		if (pNetGame && pNetGame->GetPlayerPool()) {
			if (CRemotePlayer* remote = pNetGame->GetPlayerPool()->GetAt(static_cast<PLAYERID>(playerId))) {
				return remote->GetPlayerPed();
			}
		}
		return nullptr;
	}

	uint16_t CurrentPlayerModelId(uint16_t playerId)
	{
		if (CPlayerPed* ped = FindPlayerPed(playerId)) {
			if (ped->m_pPed) {
				return static_cast<uint16_t>(ped->m_pPed->m_nModelIndex);
			}
		}
		return kAnyShaderModelId;
	}

	uint16_t CurrentVehicleModelId(uint16_t vehicleId)
	{
		if (pNetGame && pNetGame->GetVehiclePool()) {
			if (CVehicle* vehicle = pNetGame->GetVehiclePool()->GetAt(vehicleId)) {
				if (vehicle->m_pVehicle) {
					return static_cast<uint16_t>(vehicle->m_pVehicle->m_nModelIndex);
				}
			}
		}
		return kAnyShaderModelId;
	}

	uint16_t CurrentObjectModelId(uint16_t objectId)
	{
		if (pNetGame && pNetGame->GetObjectPool()) {
			if (CObject* object = pNetGame->GetObjectPool()->GetAt(objectId)) {
				if (object->m_pEntity) {
					return static_cast<uint16_t>(object->m_pEntity->m_nModelIndex);
				}
			}
		}
		return kAnyShaderModelId;
	}
}

bool BrlTextureShader::HasTexture(const std::string& textureName)
{
	return ResolveTexture(textureName) != nullptr;
}

bool BrlTextureShader::SetPlayerTexture(uint16_t playerId, const std::string& sourceTexture, const std::string& replacementTexture)
{
	// [v24] regle valable quel que soit le modele du ped : la regle est deja propre a CE joueur.
	// Avant, elle etait figee sur le modele du moment (ex. 7 juste avant le passage au corps femme 12,
	// ou modele pas encore change cote client) et ne s'affichait plus jamais sur le nouveau corps.
	// ClothesCustomization vide les regles du joueur a chaque changement de corps.
	(void) CurrentPlayerModelId;
	return SetRule({BrlShaderTargetType::Player, playerId, 0}, sourceTexture, replacementTexture, kAnyShaderModelId);
}

bool BrlTextureShader::SetLocalPlayerTexture(const std::string& sourceTexture, const std::string& replacementTexture)
{
	// Pas d'application directe sur les materiaux (partages entre tous les peds du meme
	// modele) : la regle est posee au rendu de NOTRE ped seulement (BeginPedRender).
	return SetPlayerTexture(kLocalPlayerShaderId, sourceTexture, replacementTexture);
}

void BrlTextureShader::ResetLocalPlayer()
{
	if (CPlayerPed* ped = FindLocalPed(); ped && ped->m_pPed && ped->m_pPed->m_pRwObject) {
		RestoreObject(ped->m_pPed->m_pRwObject);
	}

	const ShaderKey key{BrlShaderTargetType::Player, kLocalPlayerShaderId, 0};
	std::lock_guard lock(g_shaderMutex);
	if (g_rules.erase(key) > 0) ++g_rulesGeneration;
}

bool BrlTextureShader::ClearLocalPlayerTexture(const std::string& sourceTexture)
{
	const ShaderKey key{BrlShaderTargetType::Player, kLocalPlayerShaderId, 0};
	if (!ClearRuleSource(key, sourceTexture)) return false;

	if (CPlayerPed* ped = FindLocalPed(); ped && ped->m_pPed && ped->m_pPed->m_pRwObject) {
		RestoreSourceOnObject(ped->m_pPed->m_pRwObject, ped->m_pPed->m_nModelIndex, sourceTexture);
	}

	return true;
}

bool BrlTextureShader::ClearPlayerTexture(uint16_t playerId, const std::string& sourceTexture)
{
	if (playerId == kLocalPlayerShaderId) return ClearLocalPlayerTexture(sourceTexture);

	const ShaderKey key{BrlShaderTargetType::Player, playerId, 0};
	if (!ClearRuleSource(key, sourceTexture)) return false;

	if (pNetGame && pNetGame->GetPlayerPool()) {
		if (CRemotePlayer* remote = pNetGame->GetPlayerPool()->GetAt(static_cast<PLAYERID>(playerId))) {
			CPlayerPed* ped = remote->GetPlayerPed();
			if (ped && ped->m_pPed && ped->m_pPed->m_pRwObject) {
				RestoreSourceOnObject(ped->m_pPed->m_pRwObject, ped->m_pPed->m_nModelIndex, sourceTexture);
			}
		}
	}
	return true;
}

bool BrlTextureShader::SetVehicleTexture(uint16_t vehicleId, const std::string& sourceTexture, const std::string& replacementTexture)
{
	return SetRule({BrlShaderTargetType::Vehicle, vehicleId, 0}, sourceTexture, replacementTexture, CurrentVehicleModelId(vehicleId));
}

bool BrlTextureShader::SetObjectTexture(uint16_t objectId, const std::string& sourceTexture, const std::string& replacementTexture)
{
	return SetRule({BrlShaderTargetType::Object, objectId, 0}, sourceTexture, replacementTexture, CurrentObjectModelId(objectId));
}

bool BrlTextureShader::SetWeaponTexture(uint16_t playerId, uint8_t weaponId, const std::string& sourceTexture, const std::string& replacementTexture)
{
	return SetRule({BrlShaderTargetType::Weapon, playerId, weaponId}, sourceTexture, replacementTexture, CurrentPlayerModelId(playerId));
}

bool BrlTextureShader::ClearPlayer(uint16_t playerId)
{
	return ClearRuleGroup({BrlShaderTargetType::Player, playerId, 0});
}

bool BrlTextureShader::ClearVehicle(uint16_t vehicleId)
{
	return ClearRuleGroup({BrlShaderTargetType::Vehicle, vehicleId, 0});
}

bool BrlTextureShader::ClearObject(uint16_t objectId)
{
	return ClearRuleGroup({BrlShaderTargetType::Object, objectId, 0});
}

bool BrlTextureShader::ClearWeapon(uint16_t playerId, uint8_t weaponId)
{
	return ClearRuleGroup({BrlShaderTargetType::Weapon, playerId, weaponId});
}

void BrlTextureShader::ClearAll()
{
	if (pNetGame) {
		if (CPlayerPool* playerPool = pNetGame->GetPlayerPool()) {
			if (CLocalPlayer* localPlayer = playerPool->GetLocalPlayer()) {
				if (CPlayerPed* ped = localPlayer->GetPlayerPed(); ped && ped->m_pPed) {
					RestoreObject(ped->m_pPed->m_pRwObject);
				}
			}

			for (uint16_t playerId = 0; playerId < MAX_PLAYERS; ++playerId) {
				CRemotePlayer* remotePlayer = playerPool->GetAt(playerId);
				if (!remotePlayer) continue;
				if (CPlayerPed* ped = remotePlayer->GetPlayerPed(); ped && ped->m_pPed) {
					RestoreObject(ped->m_pPed->m_pRwObject);
				}
			}
		}

		if (CVehiclePool* vehiclePool = pNetGame->GetVehiclePool()) {
			for (uint16_t vehicleId = 0; vehicleId < MAX_VEHICLES; ++vehicleId) {
				CVehicle* vehicle = vehiclePool->GetAt(vehicleId);
				if (vehicle && vehicle->m_pVehicle) RestoreObject(vehicle->m_pVehicle->m_pRwObject);
			}
		}

		if (CObjectPool* objectPool = pNetGame->GetObjectPool()) {
			for (uint16_t objectId = 0; objectId < MAX_OBJECTS; ++objectId) {
				CObject* object = objectPool->GetAt(objectId);
				if (object && object->m_pEntity) RestoreObject(object->m_pEntity->m_pRwObject);
			}
		}
	}
	else if (pGame && pGame->FindPlayerPed() && pGame->FindPlayerPed()->m_pPed) {
		RestoreObject(pGame->FindPlayerPed()->m_pPed->m_pRwObject);
	}

	std::lock_guard lock(g_shaderMutex);
	std::lock_guard<std::recursive_mutex> texLockAll(g_texCacheMutex);
	g_rules.clear();
	++g_rulesGeneration;
    for (const auto& [name, bytes] : g_southBytes) {
        if (RwTexture* cachedTex = g_textureCache.get(name)) RwTextureDestroy(cachedTex);
    }
    g_southBytes.clear(); g_southTotal = 0; g_southLastUse.clear();
	g_textureCache.clear();
	g_pinnedTextures.clear();
	g_originalMaterialTextures.clear();
	g_originalMaterialNames.clear();
}

void BrlTextureShader::ApplyToPed(uint16_t playerId, CPlayerPed* ped)
{
	if (!ped || !ped->m_pPed || !ped->m_pPed->m_pRwObject) return;

	const uint16_t rulePlayerId = playerId == kLocalPlayerShaderId ? kLocalPlayerShaderId : playerId;
	ApplyRulesToObject({BrlShaderTargetType::Player, rulePlayerId, 0}, ped->m_pPed->m_pRwObject, ped->m_pPed->m_nModelIndex);

	const uint8_t currentWeapon = ped->GetCurrentWeapon();
	ApplyRulesToObject({BrlShaderTargetType::Weapon, rulePlayerId, currentWeapon}, ped->m_pPed->m_pRwObject, ped->m_pPed->m_nModelIndex);
}

void BrlTextureShader::ApplyToVehicle(uint16_t vehicleId, CVehicle* vehicle)
{
	if (!vehicle || !vehicle->m_pVehicle || !vehicle->m_pVehicle->m_pRwObject) return;
	ApplyRulesToObject({BrlShaderTargetType::Vehicle, vehicleId, 0}, vehicle->m_pVehicle->m_pRwObject, vehicle->m_pVehicle->m_nModelIndex);
}

void BrlTextureShader::ApplyToObject(uint16_t objectId, CObject* object)
{
	if (!object || !object->m_pEntity || !object->m_pEntity->m_pRwObject) return;
	ApplyRulesToObject({BrlShaderTargetType::Object, objectId, 0}, object->m_pEntity->m_pRwObject, object->m_pEntity->m_nModelIndex);
}

bool BrlTextureShader::ApplyToRwObject(RwObject* rwObject, const std::string& sourceTexture, const std::string& replacementTexture)
{
	if (!rwObject || sourceTexture.empty() || replacementTexture.empty()) return false;
	ShaderRule rule{sourceTexture, replacementTexture};
	ApplyContext context{0, &rule};
	ForEachAtomic(rwObject, ApplyAtomicCallback, &context);
	return true;
}

namespace {
	struct DebugTextureList {
		std::set<std::string> names;
		int maxTextures{};
	};

	RpAtomic* CollectTexturesAtomicCallback(RpAtomic* atomic, void* data)
	{
		auto* list = static_cast<DebugTextureList*>(data);
		if (!atomic || !list || *(uint8_t*) atomic != rpATOMIC) return atomic;

		RpGeometry* geometry = atomic->geometry;
		if (!geometry || geometry->matList.numMaterials <= 0 || !geometry->matList.materials) return atomic;

		for (int i = 0; i < geometry->matList.numMaterials; ++i) {
			RpMaterial* material = geometry->matList.materials[i];
			if (!material || !material->texture) continue;
			list->names.insert(material->texture->name);
			if (static_cast<int>(list->names.size()) >= list->maxTextures) break;
		}

		return atomic;
	}
}

std::string BrlTextureShader::DebugRwObjectTextures(RwObject* rwObject, int maxTextures)
{
	if (!rwObject) return "sem RwObject";
	DebugTextureList list;
	list.maxTextures = std::max(1, maxTextures);
	ForEachAtomic(rwObject, CollectTexturesAtomicCallback, &list);

	std::ostringstream out;
	out << "tipo=" << static_cast<int>(*(uint8_t*) rwObject) << " texturas=" << list.names.size() << ": ";
	bool first = true;
	for (const auto& name : list.names) {
		if (!first) out << ", ";
		out << name;
		first = false;
	}
	return out.str();
}

void BrlTextureShader::Process()
{
	static uint32_t lastProcess = 0;
	uint32_t now = GetTickCount();
	if (now - lastProcess < kProcessIntervalMs) return;
	lastProcess = now;

	if (!pNetGame) return;

	CPlayerPool* playerPool = pNetGame->GetPlayerPool();
	if (playerPool) {
		// Joueurs : appliques au rendu (BeginPedRender), pas ici (materiaux partages).
		(void) playerPool;
	}

	if (CVehiclePool* vehiclePool = pNetGame->GetVehiclePool()) {
		for (uint16_t vehicleId = 0; vehicleId < MAX_VEHICLES; ++vehicleId) {
			CVehicle* vehicle = vehiclePool->GetAt(vehicleId);
			if (vehicle) ApplyToVehicle(vehicleId, vehicle);
		}
	}

	if (CObjectPool* objectPool = pNetGame->GetObjectPool()) {
		for (uint16_t objectId = 0; objectId < MAX_OBJECTS; ++objectId) {
			CObject* object = objectPool->GetAt(objectId);
			if (object) ApplyToObject(objectId, object);
		}
	}
}


// ============================================================
// Application au rendu, ped par ped
// ============================================================
namespace {
	struct PedSwap {
		RpMaterial* material;
		RwTexture* original;
		RwRGBA color;
		RpGeometry* geometry;
		RwUInt32 flags;
	};
	auto& g_pedSwaps = *new std::vector<PedSwap>;
	auto& g_pedSwapMarks = *new std::vector<size_t>;

	struct PedRenderContext {
		const std::vector<ShaderRule>* lists[2]{};
		uint16_t modelId{};
		uint16_t playerId{};
		uint8_t weapon{};
	};

	struct DecisionKey {
		RpMaterial* material;
		uint32_t who;      // joueur + arme
		uint16_t modelId;
		bool operator==(const DecisionKey& o) const { return material == o.material && who == o.who && modelId == o.modelId; }
	};
	struct DecisionKeyHash {
		size_t operator()(const DecisionKey& k) const {
			return std::hash<void*>()(k.material) ^ (static_cast<size_t>(k.who) * 2654435761u) ^ (static_cast<size_t>(k.modelId) << 7);
		}
	};
	struct Decision {
		RwTexture* source;
		RwTexture* replacement;
		uint32_t generation;
		bool hide;
	};
	auto& g_decisions = *new std::unordered_map<DecisionKey, Decision, DecisionKeyHash>;

	// [fix taches blanches] Corps male.dff / female.dff : leurs textures d'origine sont des images 1x1
	// que le moteur mobile affiche en BLANC. Regle : une piece "vide" n'est PAS dessinee (alpha 0),
	// une piece de peau sans regle valide recoit la peau.
	bool IsSouthBodyModel(uint16_t m) { return m == 8 || m == 169 || m == 7 || m == 12; }

	bool IsPlaceholder(RwTexture* t)
	{
		return !t || (t->raster && t->raster->width < 16 && t->raster->height < 16);
	}

	RwTexture* FallbackSkin(const std::string& name, const PedRenderContext& ctx)
	{
		const char* part = nullptr;
		const char* reference = nullptr;
		if (name.rfind("body_torso", 0) == 0 || name.rfind("body_arm", 0) == 0 ||
			name.rfind("body_shoulder", 0) == 0 || name == "body_hand") { part = "torso"; reference = "body_torso1"; }
		else if (name.rfind("body_leg", 0) == 0) { part = "leg"; reference = "body_legleft1"; }
		else if (name.rfind("body_feet", 0) == 0) { part = "feet"; reference = "body_feetleft"; }
		else return nullptr;
		// meme couleur de peau que le reste du corps
		if (ctx.lists[0]) {
			for (const ShaderRule& rule : *ctx.lists[0]) {
				if (MaterialKey(rule.sourceTexture) == reference && rule.replacementTexture.rfind("brl_", 0) == 0)
					return ResolveTexture(rule.replacementTexture);
			}
		}
		const bool female = ctx.modelId == 169 || ctx.modelId == 12;
		return ResolveTexture(std::string(female ? "brl_f9_skin_t01_" : "brl_m7_skin_t01_") + part);
	}

	// [optim] pieces non portees (tous les materiaux caches) : l'atomic n'est pas dessine du tout,
	// donc ni skinning ni draw call. Les drapeaux sont remis apres le rendu du ped (modele partage).
	std::vector<std::pair<uint8_t*, uint8_t>> g_pedSkipped;
	std::vector<size_t> g_pedSkipMarks;

	RpAtomic* PedRenderAtomicCallback(RpAtomic* atomic, void* data)
	{
		auto* ctx = static_cast<PedRenderContext*>(data);
		if (!atomic || !ctx || *(uint8_t*) atomic != rpATOMIC) return atomic;

		RpGeometry* geometry = atomic->geometry;
		if (!geometry || geometry->matList.numMaterials <= 0 || !geometry->matList.materials) return atomic;

		bool allHidden = true;
		for (int i = 0; i < geometry->matList.numMaterials; ++i) {
			RpMaterial* material = geometry->matList.materials[i];
			if (!material) continue;
			RwTexture* replacement = nullptr;
			bool hide = false;
			const DecisionKey key{material, (static_cast<uint32_t>(ctx->playerId) << 8) | ctx->weapon, ctx->modelId};
			const auto cached = g_decisions.find(key);
			if (cached != g_decisions.end() && cached->second.generation == g_rulesGeneration && cached->second.source == material->texture) {
				replacement = cached->second.replacement;
				hide = cached->second.hide;
			} else {
				bool done = false;
				for (const auto* list : ctx->lists) {
					if (!list || done) continue;
					for (const ShaderRule& rule : *list) {
						if (rule.modelId != kAnyShaderModelId && rule.modelId != ctx->modelId) continue;
						if (!MaterialMatches(material, ctx->modelId, i, rule.sourceTexture)) continue;
						if (rule.replacementTexture == "south/clear.png") hide = true;
						else replacement = ResolveTexture(rule.replacementTexture);
						done = true;
						break;
					}
				}
				// vetement / tatouage sans regle = non porte : on le masque meme si sa texture n'est pas vue comme un 1x1
				if (!hide && !replacement && IsSouthBodyModel(ctx->modelId) && (IsPlaceholder(material->texture) ||
					(!done && material->texture && MaterialKey(material->texture->name).rfind("fantasy_", 0) == 0))) {
					std::string name;
					if (auto it = g_originalMaterialNames.find(material); it != g_originalMaterialNames.end()) name = it->second;
					else if (material->texture) name = material->texture->name;
					replacement = FallbackSkin(MaterialKey(name), *ctx);
					hide = !replacement;
				}
				if (g_decisions.size() > 30000) g_decisions.clear();
				g_decisions[key] = {material->texture, replacement, g_rulesGeneration, hide};
			}
			if (!hide) allHidden = false;
			if (hide || (replacement && replacement != material->texture)) {
				g_pedSwaps.push_back({material, material->texture, material->color, geometry, geometry->flags});
				if (hide) {
					// [fix taches blanches] alpha 0 seul ne suffit pas : la texture 1x1 (opaque) reste
					// dessinee en blanc. On pose aussi la texture transparente.
					static RwTexture* s_clear = nullptr; static uint32_t s_clearGen = 0;
					if (!s_clear || s_clearGen != g_rulesGeneration) { s_clear = ResolveTexture("south/clear.png"); s_clearGen = g_rulesGeneration; }
					if (s_clear) material->texture = s_clear;
					material->color.alpha = 0;
					geometry->flags |= rpGEOMETRYMODULATEMATERIALCOLOR;
				} else {
					material->texture = replacement;
				}
			}
		}
		if (allHidden && IsSouthBodyModel(ctx->modelId)) {
			uint8_t* flags = reinterpret_cast<uint8_t*>(atomic) + 2;   // RwObject::flags
			g_pedSkipped.emplace_back(flags, *flags);
			*flags &= static_cast<uint8_t>(~0x04);                       // rpATOMICRENDER
		}
		return atomic;
	}

	// Id SA-MP du ped dessine : 0xFFFF = joueur local, -1 = PNJ / inconnu.
	int PlayerIdForPed(void* gtaPed)
	{
		if (!gtaPed) return -1;
		if (pNetGame && pNetGame->GetPlayerPool()) {
			CPlayerPool* pool = pNetGame->GetPlayerPool();
			if (CLocalPlayer* local = pool->GetLocalPlayer()) {
				CPlayerPed* ped = local->GetPlayerPed();
				if (ped && (void*) ped->m_pPed == gtaPed) return kLocalPlayerShaderId;
			}
			for (uint16_t id = 0; id < MAX_PLAYERS; ++id) {
				CRemotePlayer* remote = pool->GetAt(static_cast<PLAYERID>(id));
				if (!remote) continue;
				CPlayerPed* ped = remote->GetPlayerPed();
				if (ped && (void*) ped->m_pPed == gtaPed) return id;
			}
			return -1;
		}
		if (pGame) {
			CPlayerPed* ped = pGame->FindPlayerPed();
			if (ped && (void*) ped->m_pPed == gtaPed) return kLocalPlayerShaderId;
		}
		return -1;
	}
}

#include "RW/RwHelper.h"
#include "Morph.h"

void BrlTextureShader::BeginPedRender(void* gtaPed)
{
	g_pedSwapMarks.push_back(g_pedSwaps.size());
	g_pedSkipMarks.push_back(g_pedSkipped.size());

	const int playerId = PlayerIdForPed(gtaPed);
	if (!gtaPed) return;

	auto* ped = static_cast<CPedGTA*>(gtaPed);
	if (!ped->m_pRwObject) return;

	if (playerId >= 0 && *reinterpret_cast<uint8_t*>(ped->m_pRwObject) == rpCLUMP)
		Morph::Apply(GetAnimHierarchyFromSkinClump(reinterpret_cast<RpClump*>(ped->m_pRwObject)), playerId,
		             IsSouthBodyModel(static_cast<uint16_t>(ped->m_nModelIndex)));

	const bool southBody = IsSouthBodyModel(static_cast<uint16_t>(ped->m_nModelIndex));
	if (playerId < 0 && !southBody) return;

	CPlayerPed* playerPed = playerId < 0 ? nullptr : FindPlayerPed(static_cast<uint16_t>(playerId));
	const uint8_t weapon = playerPed ? playerPed->GetCurrentWeapon() : 0;

	std::lock_guard lock(g_shaderMutex);
	PedRenderContext ctx;
	ctx.modelId = static_cast<uint16_t>(ped->m_nModelIndex);
	ctx.playerId = static_cast<uint16_t>(playerId);
	ctx.weapon = weapon;
	auto it = g_rules.find({BrlShaderTargetType::Player, static_cast<uint16_t>(playerId), 0});
	if (playerId >= 0 && it != g_rules.end()) ctx.lists[0] = &it->second;
	auto wit = g_rules.find({BrlShaderTargetType::Weapon, static_cast<uint16_t>(playerId), weapon});
	if (playerId >= 0 && wit != g_rules.end()) ctx.lists[1] = &wit->second;
	if (!ctx.lists[0] && !ctx.lists[1] && !southBody) return;

	ForEachAtomic(ped->m_pRwObject, PedRenderAtomicCallback, &ctx);
}

void BrlTextureShader::EndPedRender()
{
	Morph::Restore();
	if (!g_pedSkipMarks.empty()) {
		const size_t skipMark = g_pedSkipMarks.back();
		g_pedSkipMarks.pop_back();
		while (g_pedSkipped.size() > skipMark) {
			*g_pedSkipped.back().first = g_pedSkipped.back().second;
			g_pedSkipped.pop_back();
		}
	}
	if (g_pedSwapMarks.empty()) return;
	const size_t mark = g_pedSwapMarks.back();
	g_pedSwapMarks.pop_back();
	while (g_pedSwaps.size() > mark) {
		const PedSwap& swap = g_pedSwaps.back();
		swap.material->texture = swap.original;
		swap.material->color = swap.color;
		swap.geometry->flags = swap.flags;
		g_pedSwaps.pop_back();
	}
}


// [v15] textures embarquees dans l'APK hors vetements (icones des boutons)
RwTexture* Crestwood_LoadApkTexture(const char* path)
{
	if (!path || !*path) return nullptr;
	// [v22] plantage vu dans crestwood_log.txt (SIGSEGV dans la table de hachage, appel depuis VoiceButton::draw) :
	// ces tables etaient lues/ecrites sans verrou depuis plusieurs threads -> un seul acces a la fois
	static std::recursive_mutex s_apkMutex;
	std::lock_guard<std::recursive_mutex> apkLock(s_apkMutex);
	std::lock_guard<std::recursive_mutex> texLock(g_texCacheMutex);   // meme verrou que LoadSouthTexture / g_southBytes
	struct Retry { int tries = 0; int wait = 0; };
	static std::unordered_map<std::string, RwTexture*> s_apkTextures;
	static std::unordered_map<std::string, Retry> s_apkFails;
	const std::string key(path);
	auto it = s_apkTextures.find(key);
	if (it != s_apkTextures.end()) return it->second;
	if (!pJavaWrapper) return nullptr;
	Retry& r = s_apkFails[key];
	// Ne pas verrouiller definitivement une icone apres quelques echecs transitoires
	// (JNI pas encore pret, activite en cours de demarrage, etc.).
	// On retente au maximum une fois toutes les 120 frames jusqu'au chargement.
	if (r.wait > 0) { r.wait--; return nullptr; }
	RwTexture* tex = LoadSouthTexture(key);
	if (!tex) { if (r.tries < 1000000) r.tries++; r.wait = 120; return nullptr; }
	auto bytes = g_southBytes.find(key);
	if (bytes != g_southBytes.end()) { g_southTotal -= bytes->second; g_southBytes.erase(bytes); }
	tex->refCount += 1000;
	s_apkTextures[key] = tex;
	return tex;
}

RwTexture* BrlTextureShader::GetApkTexture(const std::string& path)
{
	return Crestwood_LoadApkTexture(path.c_str());
}
