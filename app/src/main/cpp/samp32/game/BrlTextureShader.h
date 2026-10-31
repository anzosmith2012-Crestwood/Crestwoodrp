#pragma once

#include <cstdint>
#include <string>

class CPlayerPed;
class CVehicle;
class CObject;
struct RwObject;
struct RwTexture;

// Tipos de alvo suportados pelas regras de troca de textura.
enum class BrlShaderTargetType : uint8_t
{
    Player = 0,
    Vehicle,
    Object,
    Weapon
};

// Motor de troca de textura por material (portado do sistema BRL).
//
// Regras: material original -> textura de substituicao, agrupadas por alvo
// (jogador local 0xFFFF, jogador remoto, veiculo, objeto ou arma). As regras
// sao reaplicadas periodicamente pelo Process(), porque o GTA mobile recria
// os materiais ao streamar entidades.
class BrlTextureShader
{
public:
    // Verifica se a textura existe no cache de texturas do jogo (mobile).
    static bool HasTexture(const std::string& textureName);
    // [v14] texture de l'APK (chemin sous assets/, ex. "models/lspd/tex/x.jpg"), gardee en memoire pour toujours
    static RwTexture* GetApkTexture(const std::string& path);

    // Registra regras de troca (nao aplica imediatamente; Process() aplica).
    static bool SetPlayerTexture(uint16_t playerId, const std::string& sourceTexture, const std::string& replacementTexture);
    static bool SetLocalPlayerTexture(const std::string& sourceTexture, const std::string& replacementTexture);
    static bool ClearLocalPlayerTexture(const std::string& sourceTexture);
    // Idem pour un joueur distant (restaure la texture d'origine sur son ped s'il est streame).
    static bool ClearPlayerTexture(uint16_t playerId, const std::string& sourceTexture);

    // Restaure les textures d'origine du ped local et oublie ses regles.
    // A appeler AVANT de changer son modele (SetModelIndex) : les anciens
    // RpMaterial* sont liberes et ne doivent plus rester dans les caches.
    static void ResetLocalPlayer();
    static bool SetVehicleTexture(uint16_t vehicleId, const std::string& sourceTexture, const std::string& replacementTexture);
    static bool SetObjectTexture(uint16_t objectId, const std::string& sourceTexture, const std::string& replacementTexture);
    static bool SetWeaponTexture(uint16_t playerId, uint8_t weaponId, const std::string& sourceTexture, const std::string& replacementTexture);

    // Remove todos os rules de um alvo.
    static bool ClearPlayer(uint16_t playerId);
    static bool ClearVehicle(uint16_t vehicleId);
    static bool ClearObject(uint16_t objectId);
    static bool ClearWeapon(uint16_t playerId, uint8_t weaponId);

    // Restaura todas as texturas originais de todas as entidades e limpa tudo.
    static void ClearAll();

    // Aplica as regras registradas a uma entidade especifica.
    static void ApplyToPed(uint16_t playerId, CPlayerPed* ped);
    static void ApplyToVehicle(uint16_t vehicleId, CVehicle* vehicle);
    static void ApplyToObject(uint16_t objectId, CObject* object);

    // Aplica uma troca unica (sem registrar rule) a um RwObject.
    static bool ApplyToRwObject(RwObject* rwObject, const std::string& sourceTexture, const std::string& replacementTexture);

    // Lista as texturas atuais de um RwObject (debug).
    static std::string DebugRwObjectTextures(RwObject* rwObject, int maxTextures);
    // Noms (de la liste) absents des materiaux du RwObject ('.' == '_', sans casse).
    static std::string MissingMaterials(RwObject* rwObject, const char* const* names, int count, int* found);

    // Reaplica as regras a todas as entidades (chamar no MainLoop).
    static void Process();

    // Vetements par joueur : les materiaux RW d'un modele sont PARTAGES par tous les peds
    // de ce modele. On pose donc les textures d'un joueur juste avant de dessiner SON ped
    // et on remet les originales juste apres (hook CPed::Render). Sinon tout le monde
    // avec le meme skin portait les vetements du joueur local.
    static void BeginPedRender(void* gtaPed);
    static void EndPedRender();
};

// [fix crash GPU] Destruction differee : le rendu est asynchrone (RenderQueue), on ne detruit
// jamais un clump / une texture pendant l image courante. Appeler Crestwood_ProcessDeferredDestroy()
// a chaque image (Render2dStuff en 64 bits, CGame::Process en 32 bits).
struct RpClump;
void Crestwood_DeferDestroyClump(RpClump* clump);
void Crestwood_DeferDestroyTexture(RwTexture* texture);
void Crestwood_ProcessDeferredDestroy();
