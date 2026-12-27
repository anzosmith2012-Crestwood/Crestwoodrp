// [Crestwood] ANIMATIONS GEREES PAR L'APK (plus par le gamemode).
//   HUD (anim-mini.js) -> AndroidHUD.playAnim(cle) -> JNI playHudAnim -> CwAnim_Request -> joue sur le joueur local.
//   Les fichiers assets/animifps/*.ifp sont copies par Java dans files/animifps/ puis charges a la demande
//   dans le moteur sous un nom de bloc UNIQUE ("cw_<fichier>") : les .ifp du pack MTA portent des noms internes
//   qui entrent en conflit avec le jeu (ped, BEACH, DANCING...) et ecraseraient les animations d'origine.
#pragma once
void CwAnim_SetDir(const char* dir);   // dossier des .ifp (files/animifps)
void CwAnim_Request(const char* key);  // thread quelconque : l'animation est jouee sur le thread du jeu
void CwAnim_ProcessPose();               // thread du jeu, apres les animations des personnages
void CwAnim_Stop();                    // thread quelconque
void CwAnim_RequestFor(int playerId, const char* key);  // animation d'un autre joueur ("-" = arret)
