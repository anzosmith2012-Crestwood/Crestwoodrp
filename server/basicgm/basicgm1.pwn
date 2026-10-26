/* This script is for your freeroam gamemode.
   You can use this script by copied into your own gamemode.
   
   Copyright © 2018.
   GNU GPLv3 License.
*/

#include <a_samp>

#pragma tabsize 0
#pragma dynamic 32768   // pile/tas : 128 Ko (gros tableaux JSON des pages)

// ============================================================
//  SYSTEME D'ARGENT + BANQUE
//  Relie a la page de l'application : assets/bank/index.html
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9500/9501/9502, caption "@bank",
//                      info = JSON). L'application Android intercepte ces
//                      dialogues et les envoie a la page banque.
//  client -> serveur : commande de chat cachee
//                      /bankact <type> <pin> <montant> <cible>
//  Donnees : SQLite  scriptfiles/crestwood_bank.db  (cash, banque, PIN, historique)
//  Aucun plugin necessaire (SQLite est integre a SA-MP 0.3.7).
// ============================================================

#define BANK_DIALOG_OPEN      9500
#define BANK_DIALOG_UPDATE    9501
#define BANK_DIALOG_CLOSE     9502

#define BANK_START_CASH       5000        // argent liquide d'un nouveau joueur
#define BANK_START_BALANCE    0           // solde bancaire d'un nouveau joueur
#define BANK_MAX_AMOUNT       100000000   // montant max par operation
#define BANK_MAX_MONEY        2000000000  // plafond (SA-MP : int 32 bits)
#define BANK_MAX_HISTORY      8           // lignes d'historique envoyees a la page
#define BANK_USE_RANGE        4.0         // distance max d'un point banque
#define BANK_PIN_MAX_FAILS    3           // essais avant blocage
#define BANK_LOCK_SECONDS     60          // duree du blocage
#define BANK_AUTOSAVE_MS      300000      // sauvegarde auto (5 min)
#define BANK_PAY_RANGE        6.0         // distance max pour /payer
#define BANK_GIVE_ENABLED     1           // /givemoney et /givebank (ouverts a tous) : 0 = desactives

#define BANK_COL_INFO         0x33CCFFFF
#define BANK_COL_OK           0x33CC33FF
#define BANK_COL_ERR          0xFF4444FF

// Points banque / distributeurs (X, Y, Z) - modifie a ta guise
new Float:g_BankPos[][3] =
{
	{1492.0000, -1745.0000, 13.5500},   // Los Santos (parvis de la nouvelle mairie)
	{1962.4000, 1343.1572, 15.3746}     // point de test pres du spawn
};

new g_BankPickup[sizeof(g_BankPos)];
new DB:g_BankDB;

new g_BankBalance[MAX_PLAYERS];
new g_BankPinHash[MAX_PLAYERS];
new g_BankCard[MAX_PLAYERS];
new g_BankCashLoad[MAX_PLAYERS];
new g_BankLoaded[MAX_PLAYERS];
new g_BankCashApplied[MAX_PLAYERS];
new g_BankOpen[MAX_PLAYERS];
new g_BankAuth[MAX_PLAYERS];
new g_BankFails[MAX_PLAYERS];
new g_BankLockUntil[MAX_PLAYERS];

forward Bank_AutoSave();

// ------------------------------------------------------------
//  Utilitaires
// ------------------------------------------------------------
stock Bank_NextToken(const str[], &idx, out[], outsize)
{
	while (str[idx] == ' ') idx++;
	new i = 0;
	while (str[idx] != 0 && str[idx] != ' ' && i < outsize - 1)
	{
		out[i] = str[idx];
		i++;
		idx++;
	}
	out[i] = 0;
	return i;
}

stock Bank_HashPin(pin, card)
{
	new s[24], h = 5381;
	format(s, sizeof s, "%04d:%d:CW", pin, card);
	for (new i = 0; s[i] != 0; i++)
	{
		h = ((h << 5) + h) ^ s[i];
	}
	if (h == 0) h = 1;
	return h;
}

stock Bank_Msg(playerid, color, const text[])
{
	return SendClientMessage(playerid, color, text);
}

// ------------------------------------------------------------
//  Base de donnees
// ------------------------------------------------------------
stock Bank_InitDB()
{
	g_BankDB = db_open("crestwood_bank.db");
	if (g_BankDB == DB:0)
	{
		print("[BANQUE] ERREUR : impossible d'ouvrir crestwood_bank.db");
		return 0;
	}
	db_free_result(db_query(g_BankDB, "CREATE TABLE IF NOT EXISTS bank_accounts (name TEXT PRIMARY KEY COLLATE NOCASE, cash INTEGER NOT NULL DEFAULT 0, balance INTEGER NOT NULL DEFAULT 0, pin INTEGER NOT NULL DEFAULT 0, card INTEGER NOT NULL DEFAULT 0)"));
	db_free_result(db_query(g_BankDB, "CREATE TABLE IF NOT EXISTS bank_history (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT COLLATE NOCASE, descr TEXT, amount INTEGER, date TEXT)"));
	print("[BANQUE] Base de donnees prete.");
	return 1;
}

stock Bank_SavePlayer(playerid)
{
	if (!g_BankLoaded[playerid] || !g_BankCashApplied[playerid]) return 0;
	new name[MAX_PLAYER_NAME + 1], query[256];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "UPDATE bank_accounts SET cash = %d, balance = %d, pin = %d WHERE name = '%s'", GetPlayerMoney(playerid), g_BankBalance[playerid], g_BankPinHash[playerid], name);
	db_free_result(db_query(g_BankDB, query));
	return 1;
}

stock Bank_LoadPlayer(playerid)
{
	g_BankLoaded[playerid] = 0;
	g_BankOpen[playerid] = 0;
	g_BankAuth[playerid] = 0;
	g_BankFails[playerid] = 0;
	g_BankLockUntil[playerid] = 0;
	g_BankCashApplied[playerid] = 0;

	new name[MAX_PLAYER_NAME + 1], query[256], f[24];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT cash, balance, pin, card FROM bank_accounts WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_BankDB, query);

	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f); g_BankCashLoad[playerid] = strval(f);
		db_get_field(res, 1, f, sizeof f); g_BankBalance[playerid] = strval(f);
		db_get_field(res, 2, f, sizeof f); g_BankPinHash[playerid] = strval(f);
		db_get_field(res, 3, f, sizeof f); g_BankCard[playerid] = strval(f);
		db_free_result(res);
	}
	else
	{
		db_free_result(res);
		g_BankCashLoad[playerid] = BANK_START_CASH;
		g_BankBalance[playerid] = BANK_START_BALANCE;
		g_BankPinHash[playerid] = 0;
		g_BankCard[playerid] = random(10000);
		format(query, sizeof query, "INSERT INTO bank_accounts (name, cash, balance, pin, card) VALUES ('%s', %d, %d, 0, %d)", name, g_BankCashLoad[playerid], g_BankBalance[playerid], g_BankCard[playerid]);
		db_free_result(db_query(g_BankDB, query));
	}
	g_BankLoaded[playerid] = 1;
	return 1;
}

stock Bank_AddHistory(playerid, const descr[], amount)
{
	new name[MAX_PLAYER_NAME + 1], query[300], date[24], h, mi, s, y, mo, d;
	GetPlayerName(playerid, name, sizeof name);
	gettime(h, mi, s);
	getdate(y, mo, d);
	format(date, sizeof date, "%02d/%02d %02d:%02d", d, mo, h, mi);
	format(query, sizeof query, "INSERT INTO bank_history (name, descr, amount, date) VALUES ('%s', '%s', %d, '%s')", name, descr, amount, date);
	db_free_result(db_query(g_BankDB, query));
	return 1;
}

stock Bank_BuildHistory(playerid, out[], outsize)
{
	out[0] = 0;
	new name[MAX_PLAYER_NAME + 1], query[200];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT descr, date, amount FROM bank_history WHERE name = '%s' ORDER BY id DESC LIMIT %d", name, BANK_MAX_HISTORY);
	new DBResult:res = db_query(g_BankDB, query);
	new rows = db_num_rows(res);
	new d[64], dt[24], am[16], item[160];
	for (new i = 0; i < rows; i++)
	{
		db_get_field(res, 0, d, sizeof d);
		db_get_field(res, 1, dt, sizeof dt);
		db_get_field(res, 2, am, sizeof am);
		if (i > 0) strcat(out, ",", outsize);
		format(item, sizeof item, "{\"desc\":\"%s\",\"date\":\"%s\",\"amount\":%d}", d, dt, strval(am));
		strcat(out, item, outsize);
		db_next_row(res);
	}
	db_free_result(res);
	return rows;
}

// ------------------------------------------------------------
//  Envoi de l'etat a la page banque (via dialogue "@bank")
// ------------------------------------------------------------
stock Bank_Send(playerid, dialogid, ok, const msg[])
{
	new json[1800], hist[1100], name[MAX_PLAYER_NAME + 1], hasPin[6], okStr[6];
	GetPlayerName(playerid, name, sizeof name);
	for (new i = 0; name[i] != 0; i++)
	{
		if (name[i] == '_') name[i] = ' ';
	}
	Bank_BuildHistory(playerid, hist, sizeof hist);
	if (g_BankPinHash[playerid] != 0) format(hasPin, sizeof hasPin, "true");
	else format(hasPin, sizeof hasPin, "false");
	if (ok) format(okStr, sizeof okStr, "true");
	else format(okStr, sizeof okStr, "false");

	format(json, sizeof json, "{\"player\":\"%s\",\"cash\":%d,\"balance\":%d,\"cardLast\":\"%04d\",\"hasPin\":%s,\"ok\":%s,\"msg\":\"%s\",\"history\":[%s]}",
		name, GetPlayerMoney(playerid), g_BankBalance[playerid], g_BankCard[playerid], hasPin, okStr, msg, hist);

	ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@bank", json, "OK", "");
	return 1;
}

// ------------------------------------------------------------
//  Ouverture / fermeture
// ------------------------------------------------------------
stock Bank_IsNearPoint(playerid)
{
	for (new i = 0; i < sizeof(g_BankPos); i++)
	{
		if (IsPlayerInRangeOfPoint(playerid, BANK_USE_RANGE, g_BankPos[i][0], g_BankPos[i][1], g_BankPos[i][2])) return 1;
	}
	return 0;
}

stock Bank_Open(playerid)
{
	if (!IsPlayerConnected(playerid) || !g_BankLoaded[playerid]) return 0;
	if (g_BankOpen[playerid]) return 1;
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT)
	{
		Bank_Msg(playerid, BANK_COL_ERR, "Banque : descends de ton vehicule d'abord.");
		return 0;
	}
	if (!Bank_IsNearPoint(playerid))
	{
		Bank_Msg(playerid, BANK_COL_ERR, "Banque : tu n'es pas pres d'une banque ou d'un distributeur.");
		return 0;
	}
	g_BankOpen[playerid] = 1;
	g_BankAuth[playerid] = 0;
	TogglePlayerControllable(playerid, 0);
	Bank_Send(playerid, BANK_DIALOG_OPEN, 1, "");
	return 1;
}

stock Bank_Close(playerid, notifyClient)
{
	if (!g_BankOpen[playerid]) return 0;
	g_BankOpen[playerid] = 0;
	g_BankAuth[playerid] = 0;
	if (IsPlayerConnected(playerid))
	{
		TogglePlayerControllable(playerid, 1);
		if (notifyClient) ShowPlayerDialog(playerid, BANK_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@bank", "{}", "OK", "");
		Bank_SavePlayer(playerid);
	}
	return 1;
}

// ------------------------------------------------------------
//  Verification du PIN (avec blocage apres trop d'echecs)
//  retourne 1 si OK, 0 sinon (la reponse d'erreur est deja envoyee)
// ------------------------------------------------------------
stock Bank_CheckPin(playerid, pin)
{
	new now = gettime();
	if (g_BankLockUntil[playerid] > now)
	{
		new msg[64];
		format(msg, sizeof msg, "Trop d'essais. Reessaie dans %d s.", g_BankLockUntil[playerid] - now);
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, msg);
		return 0;
	}
	if (pin < 0 || pin > 9999 || Bank_HashPin(pin, g_BankCard[playerid]) != g_BankPinHash[playerid])
	{
		g_BankFails[playerid]++;
		new msg[64];
		if (g_BankFails[playerid] >= BANK_PIN_MAX_FAILS)
		{
			g_BankFails[playerid] = 0;
			g_BankLockUntil[playerid] = now + BANK_LOCK_SECONDS;
			format(msg, sizeof msg, "Mot de passe incorrect. Compte bloque %d s.", BANK_LOCK_SECONDS);
		}
		else
		{
			format(msg, sizeof msg, "Mot de passe incorrect (%d essai(s) restant(s)).", BANK_PIN_MAX_FAILS - g_BankFails[playerid]);
		}
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, msg);
		return 0;
	}
	g_BankFails[playerid] = 0;
	return 1;
}

// ------------------------------------------------------------
//  Actions envoyees par la page : /bankact <type> <pin> <montant> <cible>
// ------------------------------------------------------------
stock Bank_Action(playerid, const params[])
{
	new idx = 0, tType[20], tPin[12], tAmount[16], tTarget[12];
	Bank_NextToken(params, idx, tType, sizeof tType);
	Bank_NextToken(params, idx, tPin, sizeof tPin);
	Bank_NextToken(params, idx, tAmount, sizeof tAmount);
	Bank_NextToken(params, idx, tTarget, sizeof tTarget);

	if (!strcmp(tType, "close", true))
	{
		Bank_Close(playerid, 0);
		return 1;
	}

	// Toute autre action exige une session ouverte pres d'une banque
	if (!g_BankOpen[playerid] || !g_BankLoaded[playerid]) return 1;
	if (!Bank_IsNearPoint(playerid))
	{
		Bank_Close(playerid, true);
		return 1;
	}

	new pin = strval(tPin);
	new amount = strval(tAmount);
	new target = strval(tTarget);
	new msg[96];

	// ---- Creation du mot de passe ----
	if (!strcmp(tType, "register_pin", true))
	{
		if (g_BankPinHash[playerid] != 0)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Un mot de passe existe deja.");
			return 1;
		}
		if (pin < 0 || pin > 9999)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Mot de passe invalide (4 chiffres).");
			return 1;
		}
		g_BankPinHash[playerid] = Bank_HashPin(pin, g_BankCard[playerid]);
		g_BankAuth[playerid] = 1;
		Bank_SavePlayer(playerid);
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 1, "Mot de passe enregistre.");
		return 1;
	}

	// Les actions suivantes demandent un compte avec mot de passe
	if (g_BankPinHash[playerid] == 0)
	{
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Cree d'abord un mot de passe.");
		return 1;
	}

	// ---- Connexion ----
	if (!strcmp(tType, "verify_pin", true))
	{
		if (!Bank_CheckPin(playerid, pin)) return 1;
		g_BankAuth[playerid] = 1;
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 1, "Acces autorise.");
		return 1;
	}

	// ---- Transactions ----
	if (!g_BankAuth[playerid])
	{
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Connecte-toi d'abord.");
		return 1;
	}
	if (!Bank_CheckPin(playerid, pin)) return 1;

	if (amount <= 0 || amount > BANK_MAX_AMOUNT)
	{
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Montant invalide.");
		return 1;
	}

	// Retrait : banque -> liquide
	if (!strcmp(tType, "withdraw", true))
	{
		if (g_BankBalance[playerid] < amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Solde bancaire insuffisant.");
			return 1;
		}
		if (GetPlayerMoney(playerid) > BANK_MAX_MONEY - amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Tu ne peux pas porter autant d'argent liquide.");
			return 1;
		}
		g_BankBalance[playerid] -= amount;
		GivePlayerMoney(playerid, amount);
		Bank_AddHistory(playerid, "Retrait", -amount);
		Bank_SavePlayer(playerid);
		format(msg, sizeof msg, "Retrait de %d effectue.", amount);
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 1, msg);
		return 1;
	}

	// Depot : liquide -> banque
	if (!strcmp(tType, "deposit", true))
	{
		if (GetPlayerMoney(playerid) < amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Tu n'as pas assez d'argent liquide.");
			return 1;
		}
		if (g_BankBalance[playerid] > BANK_MAX_MONEY - amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Plafond du compte atteint.");
			return 1;
		}
		GivePlayerMoney(playerid, -amount);
		g_BankBalance[playerid] += amount;
		Bank_AddHistory(playerid, "Depot", amount);
		Bank_SavePlayer(playerid);
		format(msg, sizeof msg, "Depot de %d effectue.", amount);
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 1, msg);
		return 1;
	}

	// Virement : banque -> banque d'un autre joueur (par ID)
	if (!strcmp(tType, "transfer", true))
	{
		if (target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target) || !g_BankLoaded[target])
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Joueur introuvable.");
			return 1;
		}
		if (target == playerid)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Tu ne peux pas te virer de l'argent.");
			return 1;
		}
		if (g_BankBalance[playerid] < amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Solde bancaire insuffisant.");
			return 1;
		}
		if (g_BankBalance[target] > BANK_MAX_MONEY - amount)
		{
			Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Le compte du destinataire est plein.");
			return 1;
		}

		new nameFrom[MAX_PLAYER_NAME + 1], nameTo[MAX_PLAYER_NAME + 1], histText[64];
		GetPlayerName(playerid, nameFrom, sizeof nameFrom);
		GetPlayerName(target, nameTo, sizeof nameTo);

		g_BankBalance[playerid] -= amount;
		g_BankBalance[target] += amount;

		format(histText, sizeof histText, "Virement vers %s", nameTo);
		Bank_AddHistory(playerid, histText, -amount);
		format(histText, sizeof histText, "Virement de %s", nameFrom);
		Bank_AddHistory(target, histText, amount);

		Bank_SavePlayer(playerid);
		Bank_SavePlayer(target);

		format(msg, sizeof msg, "Virement de %d envoye a %s.", amount, nameTo);
		Bank_Send(playerid, BANK_DIALOG_UPDATE, 1, msg);

		format(msg, sizeof msg, "Banque : tu as recu un virement de %d de %s.", amount, nameFrom);
		Bank_Msg(target, BANK_COL_OK, msg);
		if (g_BankOpen[target]) Bank_Send(target, BANK_DIALOG_UPDATE, 1, "Virement recu.");
		return 1;
	}

	Bank_Send(playerid, BANK_DIALOG_UPDATE, 0, "Action inconnue.");
	return 1;
}

// ------------------------------------------------------------
//  Callbacks relies au gamemode
// ------------------------------------------------------------
stock Bank_OnInit()
{
	if (!Bank_InitDB()) return 0;
	for (new i = 0; i < sizeof(g_BankPos); i++)
	{
		g_BankPickup[i] = CreatePickup(1274, 1, g_BankPos[i][0], g_BankPos[i][1], g_BankPos[i][2], -1);
		Create3DTextLabel("Banque", 0x33CC33FF, g_BankPos[i][0], g_BankPos[i][1], g_BankPos[i][2] + 0.6, 15.0, 0, 0);
	}
	SetTimer("Bank_AutoSave", BANK_AUTOSAVE_MS, true);
	return 1;
}

stock Bank_OnExit()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i)) Bank_SavePlayer(i);
	}
	if (g_BankDB != DB:0) db_close(g_BankDB);
	return 1;
}

public Bank_AutoSave()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i)) Bank_SavePlayer(i);
	}
	return 1;
}

stock Bank_OnConnect(playerid)
{
	if (g_BankDB == DB:0) return 0;
	return Bank_LoadPlayer(playerid);
}

stock Bank_OnDisconnect(playerid)
{
	Bank_SavePlayer(playerid);
	g_BankLoaded[playerid] = 0;
	g_BankOpen[playerid] = 0;
	g_BankAuth[playerid] = 0;
	return 1;
}

stock Bank_OnSpawn(playerid)
{
	if (!g_BankLoaded[playerid]) return 0;
	if (!g_BankCashApplied[playerid])
	{
		g_BankCashApplied[playerid] = 1;
		ResetPlayerMoney(playerid);
		GivePlayerMoney(playerid, g_BankCashLoad[playerid]);
	}
	for (new i = 0; i < sizeof(g_BankPos); i++)
	{
		SetPlayerMapIcon(playerid, i, g_BankPos[i][0], g_BankPos[i][1], g_BankPos[i][2], 52, 0, MAPICON_LOCAL);
	}
	return 1;
}

stock Bank_OnDeath(playerid)
{
	Bank_Close(playerid, true);
	return 1;
}

stock Bank_OnPickup(playerid, pickupid)
{
	// Le pickup reste un repere visuel : la banque s'ouvre en touchant l'icone de main (/interagir)
	for (new i = 0; i < sizeof(g_BankPos); i++)
	{
		if (pickupid == g_BankPickup[i]) return 1;
	}
	return 0;
}

stock Bank_OnKey(playerid, newkeys, oldkeys)
{
	if ((newkeys & KEY_YES) && !(oldkeys & KEY_YES) && !g_BankOpen[playerid])
	{
		if (Bank_IsNearPoint(playerid)) Bank_Open(playerid);
	}
	return 1;
}

// Retourne 1 si la commande a ete geree
stock Bank_OnCommand(playerid, const cmdtext[])
{
	// Commande cachee envoyee par la page banque
	if (!strcmp(cmdtext, "/bankact ", true, 9))
	{
		Bank_Action(playerid, cmdtext[9]);
		return 1;
	}

	if (!strcmp(cmdtext, "/banque", true))
	{
		Bank_Open(playerid);
		return 1;
	}

	if (!strcmp(cmdtext, "/argent", true))
	{
		new msg[96];
		format(msg, sizeof msg, "Argent liquide : %d  |  Compte bancaire : %d", GetPlayerMoney(playerid), g_BankBalance[playerid]);
		Bank_Msg(playerid, BANK_COL_INFO, msg);
		return 1;
	}

	// /payer <id> <montant> : donner de l'argent liquide a un joueur proche
	if (!strcmp(cmdtext, "/payer ", true, 7))
	{
		new idx = 7, tId[12], tAmount[16], msg[96];
		Bank_NextToken(cmdtext, idx, tId, sizeof tId);
		Bank_NextToken(cmdtext, idx, tAmount, sizeof tAmount);
		new target = strval(tId), amount = strval(tAmount);
		if (!tId[0] || !tAmount[0])
		{
			Bank_Msg(playerid, BANK_COL_INFO, "Utilisation : /payer <id> <montant>");
			return 1;
		}
		if (target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target) || target == playerid)
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Joueur invalide.");
			return 1;
		}
		if (amount <= 0 || amount > BANK_MAX_AMOUNT || GetPlayerMoney(playerid) < amount)
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Montant invalide ou argent liquide insuffisant.");
			return 1;
		}
		if (GetPlayerMoney(target) > BANK_MAX_MONEY - amount)
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Ce joueur ne peut pas porter autant d'argent.");
			return 1;
		}
		new Float:x, Float:y, Float:z;
		GetPlayerPos(target, x, y, z);
		if (!IsPlayerInRangeOfPoint(playerid, BANK_PAY_RANGE, x, y, z))
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Ce joueur est trop loin.");
			return 1;
		}
		new nameFrom[MAX_PLAYER_NAME + 1], nameTo[MAX_PLAYER_NAME + 1];
		GetPlayerName(playerid, nameFrom, sizeof nameFrom);
		GetPlayerName(target, nameTo, sizeof nameTo);
		GivePlayerMoney(playerid, -amount);
		GivePlayerMoney(target, amount);
		format(msg, sizeof msg, "Tu as donne %d a %s.", amount, nameTo);
		Bank_Msg(playerid, BANK_COL_OK, msg);
		format(msg, sizeof msg, "%s t'a donne %d.", nameFrom, amount);
		Bank_Msg(target, BANK_COL_OK, msg);
		Bank_SavePlayer(playerid);
		Bank_SavePlayer(target);
		return 1;
	}

	// /givemoney <id> <montant> : liquide (+/-) ; /givebank <id> <montant> : compte bancaire
	// Ouvertes a tous les joueurs. Mets BANK_GIVE_ENABLED a 0 pour les desactiver.
	if (!strcmp(cmdtext, "/givemoney ", true, 11) || !strcmp(cmdtext, "/givebank ", true, 10))
	{
		#if BANK_GIVE_ENABLED == 0
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Cette commande est desactivee.");
			return 1;
		}
		#endif
		new isBank = (cmdtext[5] == 'b' || cmdtext[5] == 'B');
		new idx = 0, tCmd[16], tId[12], tAmount[16], msg[96];
		Bank_NextToken(cmdtext, idx, tCmd, sizeof tCmd);
		Bank_NextToken(cmdtext, idx, tId, sizeof tId);
		Bank_NextToken(cmdtext, idx, tAmount, sizeof tAmount);
		new target = strval(tId), amount = strval(tAmount);
		if (!tId[0] || !tAmount[0] || target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target) || !g_BankLoaded[target])
		{
			Bank_Msg(playerid, BANK_COL_INFO, "Utilisation : /givemoney|/givebank <id> <montant>");
			return 1;
		}
		if (amount < -BANK_MAX_AMOUNT || amount > BANK_MAX_AMOUNT)
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Montant invalide.");
			return 1;
		}
		if (isBank && (g_BankBalance[target] + amount < 0 || g_BankBalance[target] > BANK_MAX_MONEY - amount))
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Solde bancaire resultant invalide.");
			return 1;
		}
		if (!isBank && (GetPlayerMoney(target) + amount < 0 || GetPlayerMoney(target) > BANK_MAX_MONEY - amount))
		{
			Bank_Msg(playerid, BANK_COL_ERR, "Argent liquide resultant invalide.");
			return 1;
		}
		if (isBank)
		{
			g_BankBalance[target] += amount;
			Bank_AddHistory(target, "Ajustement", amount);
			if (g_BankOpen[target]) Bank_Send(target, BANK_DIALOG_UPDATE, 1, "");
		}
		else
		{
			GivePlayerMoney(target, amount);
		}
		Bank_SavePlayer(target);
		if (isBank) format(msg, sizeof msg, "OK : %d ajoute (banque) au joueur %d.", amount, target);
		else format(msg, sizeof msg, "OK : %d ajoute (liquide) au joueur %d.", amount, target);
		Bank_Msg(playerid, BANK_COL_OK, msg);
		return 1;
	}

	return 0;
}

// ============================================================
//  SYSTEME DE VEHICULES  (spawn avec le moteur DEJA DEMARRE)
// ------------------------------------------------------------
//  /v <id ou nom> [couleur1] [couleur2]   ex : /v 411   /v infernus 0 3
//  /vdel        supprime ton vehicule         /vreparer   repare le vehicule
//  /moteur      moteur on/off (bouton moteur du HUD)
//  /lock        verrouille/deverrouille (bouton cadenas du HUD)
//  (utilise Bank_NextToken du bloc banque ci-dessus)
// ============================================================

#define VEH_SPAWN_DISTANCE    4.0     // distance devant le joueur
#define VEH_COOLDOWN_MS       3000    // anti-spam entre deux spawns
#define VEH_LOCK_RANGE        8.0     // distance max pour /lock depuis l'exterieur

#define VEH_COL_OK            0x33CC33FF
#define VEH_COL_ERR           0xFF4444FF
#define VEH_COL_INFO          0x33CCFFFF

new g_PlayerVeh[MAX_PLAYERS];
new g_VehOwner[MAX_VEHICLES + 1];
new g_VehLastSpawn[MAX_PLAYERS];

forward Veh_DestroyDelayed(vehicleid, owner);

// Noms des vehicules 400 a 611 (index 0 = modele 400)
new const g_VehName[][] =
{
	"Landstalker",
	"Bravura",
	"Buffalo",
	"Linerunner",
	"Perrenial",
	"Sentinel",
	"Dumper",
	"Firetruck",
	"Trashmaster",
	"Stretch",
	"Manana",
	"Infernus",
	"Voodoo",
	"Pony",
	"Mule",
	"Cheetah",
	"Ambulance",
	"Leviathan",
	"Moonbeam",
	"Esperanto",
	"Taxi",
	"Washington",
	"Bobcat",
	"Mr Whoopee",
	"BF Injection",
	"Hunter",
	"Premier",
	"Enforcer",
	"Securicar",
	"Banshee",
	"Predator",
	"Bus",
	"Rhino",
	"Barracks",
	"Hotknife",
	"Trailer 1",
	"Previon",
	"Coach",
	"Cabbie",
	"Stallion",
	"Rumpo",
	"RC Bandit",
	"Romero",
	"Packer",
	"Monster",
	"Admiral",
	"Squalo",
	"Seasparrow",
	"Pizzaboy",
	"Tram",
	"Trailer 2",
	"Turismo",
	"Speeder",
	"Reefer",
	"Tropic",
	"Flatbed",
	"Yankee",
	"Caddy",
	"Solair",
	"Berkley RC Van",
	"Skimmer",
	"PCJ-600",
	"Faggio",
	"Freeway",
	"RC Baron",
	"RC Raider",
	"Glendale",
	"Oceanic",
	"Sanchez",
	"Sparrow",
	"Patriot",
	"Quad",
	"Coastguard",
	"Dinghy",
	"Hermes",
	"Sabre",
	"Rustler",
	"ZR-350",
	"Walton",
	"Regina",
	"Comet",
	"BMX",
	"Burrito",
	"Camper",
	"Marquis",
	"Baggage",
	"Dozer",
	"Maverick",
	"News Chopper",
	"Rancher",
	"FBI Rancher",
	"Virgo",
	"Greenwood",
	"Jetmax",
	"Hotring",
	"Sandking",
	"Blista Compact",
	"Police Maverick",
	"Boxville",
	"Benson",
	"Mesa",
	"RC Goblin",
	"Hotring Racer A",
	"Hotring Racer B",
	"Bloodring Banger",
	"Rancher Lure",
	"Super GT",
	"Elegant",
	"Journey",
	"Bike",
	"Mountain Bike",
	"Beagle",
	"Cropdust",
	"Stunt",
	"Tanker",
	"Roadtrain",
	"Nebula",
	"Majestic",
	"Buccaneer",
	"Shamal",
	"Hydra",
	"FCR-900",
	"NRG-500",
	"HPV1000",
	"Cement Truck",
	"Tow Truck",
	"Fortune",
	"Cadrona",
	"FBI Truck",
	"Willard",
	"Forklift",
	"Tractor",
	"Combine",
	"Feltzer",
	"Remington",
	"Slamvan",
	"Blade",
	"Freight",
	"Streak",
	"Vortex",
	"Vincent",
	"Bullet",
	"Clover",
	"Sadler",
	"Firetruck LA",
	"Hustler",
	"Intruder",
	"Primo",
	"Cargobob",
	"Tampa",
	"Sunrise",
	"Merit",
	"Utility Van",
	"Nevada",
	"Yosemite",
	"Windsor",
	"Monster A",
	"Monster B",
	"Uranus",
	"Jester",
	"Sultan",
	"Stratum",
	"Elegy",
	"Raindance",
	"RC Tiger",
	"Flash",
	"Tahoma",
	"Savanna",
	"Bandito",
	"Freight Flat",
	"Streak Carriage",
	"Kart",
	"Mower",
	"Dune",
	"Sweeper",
	"Broadway",
	"Tornado",
	"AT-400",
	"DFT-30",
	"Huntley",
	"Stafford",
	"BF-400",
	"Newsvan",
	"Tug",
	"Trailer 3",
	"Emperor",
	"Wayfarer",
	"Euros",
	"Hotdog",
	"Club",
	"Freight Box",
	"Trailer 3b",
	"Andromada",
	"Dodo",
	"RC Cam",
	"Launch",
	"Police LS",
	"Police SF",
	"Police LV",
	"Police Ranger",
	"Picador",
	"SWAT",
	"Alpha",
	"Phoenix",
	"Glendale Shit",
	"Sadler Shit",
	"Baggage Trailer A",
	"Baggage Trailer B",
	"Tug Stairs",
	"Boxville 2",
	"Farm Trailer",
	"Utility Trailer"
};

stock Veh_IsBlocked(model)
{
	// Telecommandes (RC) et remorques : pas conduisibles normalement
	switch (model)
	{
		case 441, 464, 465, 501, 564, 594: return 1;
		case 435, 450, 569, 570, 584, 590, 591, 606, 607, 608, 610, 611: return 1;
	}
	return 0;
}

// Trouve un modele a partir d'un nombre (400-611) ou d'un nom (partiel accepte)
stock Veh_FindModel(const input[])
{
	if (input[0] == 0) return 0;

	new isNum = 1;
	for (new i = 0; input[i] != 0; i++)
	{
		if (input[i] < '0' || input[i] > '9')
		{
			isNum = 0;
			break;
		}
	}
	if (isNum)
	{
		new m = strval(input);
		if (m >= 400 && m <= 611) return m;
		return 0;
	}

	for (new i = 0; i < sizeof(g_VehName); i++)
	{
		if (!strcmp(g_VehName[i], input, true)) return 400 + i;
	}
	for (new i = 0; i < sizeof(g_VehName); i++)
	{
		if (strfind(g_VehName[i], input, true) != -1) return 400 + i;
	}
	return 0;
}

stock Veh_Destroy(playerid)
{
	new veh = g_PlayerVeh[playerid];
	g_PlayerVeh[playerid] = INVALID_VEHICLE_ID;
	if (veh == INVALID_VEHICLE_ID || veh <= 0) return 0;
	if (g_VehOwner[veh] == playerid) g_VehOwner[veh] = INVALID_PLAYER_ID;
	DestroyVehicle(veh);
	return 1;
}

stock Veh_Spawn(playerid, model, color1, color2)
{
	// Position AVANT de detruire l'ancien vehicule (si le joueur est dedans)
	new Float:x, Float:y, Float:z, Float:a;
	GetPlayerPos(playerid, x, y, z);
	if (IsPlayerInAnyVehicle(playerid)) GetVehicleZAngle(GetPlayerVehicleID(playerid), a);
	else GetPlayerFacingAngle(playerid, a);

	Veh_Destroy(playerid);

	x += VEH_SPAWN_DISTANCE * floatsin(-a, degrees);
	y += VEH_SPAWN_DISTANCE * floatcos(-a, degrees);

	new veh = CreateVehicle(model, x, y, z + 0.5, a, color1, color2, -1);
	if (veh == INVALID_VEHICLE_ID || veh <= 0)
	{
		SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : impossible de creer le vehicule (limite atteinte ?).");
		return 0;
	}

	SetVehicleVirtualWorld(veh, GetPlayerVirtualWorld(playerid));
	LinkVehicleToInterior(veh, GetPlayerInterior(playerid));

	// Moteur DEJA DEMARRE, phares/alarme/portes/capot/coffre inchanges
	SetVehicleParamsEx(veh, VEHICLE_PARAMS_ON, VEHICLE_PARAMS_OFF, VEHICLE_PARAMS_OFF, VEHICLE_PARAMS_OFF, VEHICLE_PARAMS_OFF, VEHICLE_PARAMS_OFF, VEHICLE_PARAMS_OFF);

	g_PlayerVeh[playerid] = veh;
	g_VehOwner[veh] = playerid;
	PutPlayerInVehicle(playerid, veh, 0);
	return veh;
}

stock Veh_OnInit()
{
	for (new i = 0; i <= MAX_VEHICLES; i++) g_VehOwner[i] = INVALID_PLAYER_ID;
	return 1;
}

stock Veh_OnConnect(playerid)
{
	g_PlayerVeh[playerid] = INVALID_VEHICLE_ID;
	g_VehLastSpawn[playerid] = 0;
	return 1;
}

stock Veh_OnDisconnect(playerid)
{
	Veh_Destroy(playerid);
	return 1;
}

public Veh_DestroyDelayed(vehicleid, owner)
{
	if (vehicleid <= 0 || vehicleid > MAX_VEHICLES) return 0;
	if (g_VehOwner[vehicleid] != owner) return 0;
	g_VehOwner[vehicleid] = INVALID_PLAYER_ID;
	if (owner >= 0 && owner < MAX_PLAYERS && g_PlayerVeh[owner] == vehicleid) g_PlayerVeh[owner] = INVALID_VEHICLE_ID;
	DestroyVehicle(vehicleid);
	return 1;
}

// Un vehicule spawne qui explose est supprime apres 4 s
stock Veh_OnDeath(vehicleid)
{
	if (vehicleid <= 0 || vehicleid > MAX_VEHICLES) return 0;
	new owner = g_VehOwner[vehicleid];
	if (owner != INVALID_PLAYER_ID) SetTimerEx("Veh_DestroyDelayed", 4000, false, "ii", vehicleid, owner);
	return 1;
}

// Vehicule vise par /moteur et /lock : celui ou se trouve le joueur
stock Veh_Current(playerid)
{
	if (!IsPlayerInAnyVehicle(playerid)) return 0;
	return GetPlayerVehicleID(playerid);
}

// Retourne 1 si la commande a ete geree
stock Veh_OnCommand(playerid, const cmdtext[])
{
	new idx = 0, tCmd[20];
	Bank_NextToken(cmdtext, idx, tCmd, sizeof tCmd);

	// ---- /v : spawn d'un vehicule ----
	if (!strcmp(tCmd, "/v", true) || !strcmp(tCmd, "/vehicule", true) || !strcmp(tCmd, "/spawncar", true))
	{
		new pState = GetPlayerState(playerid);
		if (pState == PLAYER_STATE_NONE || pState == PLAYER_STATE_SPECTATING || pState == PLAYER_STATE_WASTED)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : tu dois etre en jeu.");
			return 1;
		}

		new tModel[32], tC1[8], tC2[8];
		Bank_NextToken(cmdtext, idx, tModel, sizeof tModel);
		Bank_NextToken(cmdtext, idx, tC1, sizeof tC1);
		Bank_NextToken(cmdtext, idx, tC2, sizeof tC2);

		if (tModel[0] == 0)
		{
			SendClientMessage(playerid, VEH_COL_INFO, "Utilisation : /v <id 400-611 ou nom> [couleur1] [couleur2]   ex : /v infernus");
			return 1;
		}

		new model = Veh_FindModel(tModel);
		if (model == 0)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : modele introuvable.");
			return 1;
		}
		if (Veh_IsBlocked(model))
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : ce modele n'est pas autorise.");
			return 1;
		}

		new now = GetTickCount();
		if (now - g_VehLastSpawn[playerid] < VEH_COOLDOWN_MS && g_VehLastSpawn[playerid] != 0)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : attends quelques secondes avant d'en spawner un autre.");
			return 1;
		}

		new c1 = -1, c2 = -1;
		// couleur = nombre uniquement (un mot comme "ls" dans "police ls" est ignore)
		if (tC1[0] >= '0' && tC1[0] <= '9') c1 = strval(tC1);
		if (tC2[0] >= '0' && tC2[0] <= '9') c2 = strval(tC2);
		if (c1 > 255) c1 = -1;
		if (c2 > 255) c2 = -1;

		if (Veh_Spawn(playerid, model, c1, c2))
		{
			g_VehLastSpawn[playerid] = now;
			new msg[80];
			format(msg, sizeof msg, "Vehicule : %s spawne, moteur demarre.", g_VehName[model - 400]);
			SendClientMessage(playerid, VEH_COL_OK, msg);
		}
		return 1;
	}

	// ---- /vdel : supprimer son vehicule ----
	if (!strcmp(tCmd, "/vdel", true))
	{
		if (Veh_Destroy(playerid)) SendClientMessage(playerid, VEH_COL_OK, "Vehicule : ton vehicule a ete supprime.");
		else SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : tu n'as pas de vehicule spawne.");
		return 1;
	}

	// ---- /vreparer ----
	if (!strcmp(tCmd, "/vreparer", true))
	{
		new veh = Veh_Current(playerid);
		if (!veh)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Vehicule : tu dois etre dans un vehicule.");
			return 1;
		}
		RepairVehicle(veh);
		SetVehicleHealth(veh, 1000.0);
		SendClientMessage(playerid, VEH_COL_OK, "Vehicule : repare.");
		return 1;
	}

	// ---- /moteur : bouton moteur du HUD ----
	if (!strcmp(tCmd, "/moteur", true))
	{
		if (GetPlayerState(playerid) != PLAYER_STATE_DRIVER)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Moteur : tu dois etre au volant.");
			return 1;
		}
		new veh = GetPlayerVehicleID(playerid);
		new engine, lights, alarm, doors, bonnet, boot, objective;
		GetVehicleParamsEx(veh, engine, lights, alarm, doors, bonnet, boot, objective);
		if (engine == VEHICLE_PARAMS_ON)
		{
			SetVehicleParamsEx(veh, VEHICLE_PARAMS_OFF, lights, alarm, doors, bonnet, boot, objective);
			SendClientMessage(playerid, VEH_COL_INFO, "Moteur : eteint.");
		}
		else
		{
			SetVehicleParamsEx(veh, VEHICLE_PARAMS_ON, lights, alarm, doors, bonnet, boot, objective);
			SendClientMessage(playerid, VEH_COL_OK, "Moteur : demarre.");
		}
		return 1;
	}

	// ---- /lock : bouton cadenas du HUD ----
	if (!strcmp(tCmd, "/lock", true))
	{
		new veh = Veh_Current(playerid);
		if (!veh)
		{
			// depuis l'exterieur : son propre vehicule s'il est assez proche
			new own = g_PlayerVeh[playerid];
			if (own != INVALID_VEHICLE_ID && own > 0)
			{
				new Float:vx, Float:vy, Float:vz;
				GetVehiclePos(own, vx, vy, vz);
				if (IsPlayerInRangeOfPoint(playerid, VEH_LOCK_RANGE, vx, vy, vz)) veh = own;
			}
		}
		if (!veh)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Verrouillage : monte dans ton vehicule ou approche-toi de lui.");
			return 1;
		}
		if (g_VehOwner[veh] != INVALID_PLAYER_ID && g_VehOwner[veh] != playerid)
		{
			SendClientMessage(playerid, VEH_COL_ERR, "Verrouillage : ce vehicule ne t'appartient pas.");
			return 1;
		}

		new engine, lights, alarm, doors, bonnet, boot, objective;
		GetVehicleParamsEx(veh, engine, lights, alarm, doors, bonnet, boot, objective);
		if (doors == VEHICLE_PARAMS_ON)
		{
			SetVehicleParamsEx(veh, engine, lights, alarm, VEHICLE_PARAMS_OFF, bonnet, boot, objective);
			SendClientMessage(playerid, VEH_COL_OK, "Vehicule deverrouille.");
		}
		else
		{
			SetVehicleParamsEx(veh, engine, lights, alarm, VEHICLE_PARAMS_ON, bonnet, boot, objective);
			// le proprietaire peut toujours monter
			if (g_VehOwner[veh] == playerid) SetVehicleParamsForPlayer(veh, playerid, 0, 0);
			SendClientMessage(playerid, VEH_COL_INFO, "Vehicule verrouille.");
		}
		return 1;
	}

	return 0;
}

// ============================================================
//  INTERACTION TACTILE  (icone de main "appuyer pour interagir")
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9510, caption "@interact", JSON)
//                      {"show":1,"id":"bank","label":"Banque"}  ou  {"show":0}
//                      L'application n'affiche aucun dialogue : elle montre
//                      ou cache l'icone de main du HUD.
//  client -> serveur : commande de chat cachee  /interagir
//                      (le serveur choisit la cible la plus proche)
//  Pour ajouter une cible : un INTERACT_xxx, un cas dans Interact_Key()
//  et un cas dans Interact_Do(). Si l'id est nouveau, le libelle envoye
//  par le serveur est affiche tel quel.
// ============================================================

#define INTERACT_DIALOG       9510
#define INTERACT_TIMER_MS     400

#define INTERACT_NONE         0
#define INTERACT_BANK         1      // banque / distributeur
#define INTERACT_VEHICLE      2      // verrouiller / deverrouiller son vehicule (a pied)
#define INTERACT_LOCKER       3      // vestiaire de police (policiers uniquement)
#define INTERACT_POLICE       4      // actions de police sur le joueur le plus proche (policiers uniquement)
#define INTERACT_SHOP         5      // boutique 24/7 (module BOUTIQUE)
#define INTERACT_JOB          6      // siege d'un metier : contrat de travail (module EMPLOIS)
#define INTERACT_ENTRY        7      // porte d'un interieur (module MAPPINGS)
#define INTERACT_PLAYER       8      // un autre joueur tout pres : menu d'interaction (module INTERFACES)

new g_InteractCur[MAX_PLAYERS];      // cle de la cible actuellement affichee (0 = rien)

// Definies plus bas (module FACTIONS + VESTIAIRES)
forward Locker_InteractKey(playerid);
forward Locker_Open(playerid);
forward Pol_InteractKey(playerid);   // module ACTIONS DE POLICE
forward Pol_Open(playerid);

forward Interact_Update();

// Cle = type * 10 + sous-etat (ex. vehicule : 20 deverrouille, 21 verrouille)
stock Interact_Key(playerid)
{
	if (!IsPlayerConnected(playerid) || IsPlayerNPC(playerid)) return 0;
	if (g_BankOpen[playerid]) return 0;
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) return 0;

	if (g_BankLoaded[playerid] && Bank_IsNearPoint(playerid)) return INTERACT_BANK * 10;

	new shopKey = Shop_InteractKey(playerid);
	if (shopKey) return shopKey;

	new jobKey = Job_InteractKey(playerid);
	if (jobKey) return jobKey;

	new entryKey = Entry_InteractKey(playerid);
	if (entryKey) return entryKey;

	new lockerKey = Locker_InteractKey(playerid);
	if (lockerKey) return lockerKey;

	new polKey = Pol_InteractKey(playerid);
	if (polKey) return polKey;

	new own = g_PlayerVeh[playerid];
	if (own != INVALID_VEHICLE_ID && own > 0 && g_VehOwner[own] == playerid)
	{
		new Float:vx, Float:vy, Float:vz;
		GetVehiclePos(own, vx, vy, vz);
		if (IsPlayerInRangeOfPoint(playerid, VEH_LOCK_RANGE, vx, vy, vz))
		{
			new engine, lights, alarm, doors, bonnet, boot, objective;
			GetVehicleParamsEx(own, engine, lights, alarm, doors, bonnet, boot, objective);
			if (doors == VEHICLE_PARAMS_ON) return INTERACT_VEHICLE * 10 + 1;
			return INTERACT_VEHICLE * 10;
		}
	}

	new uiKey = Ui_InteractKey(playerid);
	if (uiKey) return uiKey;
	return 0;
}

stock Interact_Send(playerid, key)
{
	new json[96];
	switch (key)
	{
		case 10:  format(json, sizeof json, "{\"show\":1,\"id\":\"bank\",\"label\":\"Banque\"}");
		case 30:  format(json, sizeof json, "{\"show\":1,\"id\":\"locker\",\"label\":\"Vestiaire\"}");
		case 40:  format(json, sizeof json, "{\"show\":1,\"id\":\"police\",\"label\":\"Police\"}");
		case 50:  format(json, sizeof json, "{\"show\":1,\"id\":\"shop\",\"label\":\"Boutique\"}");
		case 60:  format(json, sizeof json, "{\"show\":1,\"id\":\"job\",\"label\":\"Contrat\"}");
		case 70:  format(json, sizeof json, "{\"show\":1,\"id\":\"enter\",\"label\":\"Entrer\"}");
		case 71:  format(json, sizeof json, "{\"show\":1,\"id\":\"exit\",\"label\":\"Sortir\"}");
		case 80:  format(json, sizeof json, "{\"show\":1,\"id\":\"player\",\"label\":\"Joueur\"}");
		case 20:  format(json, sizeof json, "{\"show\":1,\"id\":\"vehicle_lock\",\"label\":\"Verrouiller\"}");
		case 21:  format(json, sizeof json, "{\"show\":1,\"id\":\"vehicle_unlock\",\"label\":\"Deverrouiller\"}");
		default:  format(json, sizeof json, "{\"show\":0}");
	}
	ShowPlayerDialog(playerid, INTERACT_DIALOG, DIALOG_STYLE_MSGBOX, "@interact", json, "OK", "");
	return 1;
}

// N'envoie rien tant que la cible ne change pas (pas de spam reseau)
stock Interact_Refresh(playerid)
{
	new key = Interact_Key(playerid);
	if (key == g_InteractCur[playerid]) return 0;
	g_InteractCur[playerid] = key;
	Interact_Send(playerid, key);
	return 1;
}

public Interact_Update()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i)) Interact_Refresh(i);
	}
	return 1;
}

stock Interact_Do(playerid)
{
	switch (Interact_Key(playerid) / 10)
	{
		case INTERACT_BANK:    Bank_Open(playerid);
		case INTERACT_VEHICLE: Veh_OnCommand(playerid, "/lock");
		case INTERACT_LOCKER:  Locker_Open(playerid);
		case INTERACT_POLICE:  Pol_Open(playerid);
		case INTERACT_SHOP:    Shop_Open(playerid);
		case INTERACT_JOB:     Job_OpenContract(playerid);
		case INTERACT_ENTRY:   Entry_Use(playerid);
		case INTERACT_PLAYER:  Ui_OpenPlayer(playerid);
	}
	// met a jour l'icone tout de suite (banque ouverte -> cachee, cadenas -> nouveau libelle)
	Interact_Refresh(playerid);
	return 1;
}

stock Interact_OnInit()
{
	SetTimer("Interact_Update", INTERACT_TIMER_MS, true);
	return 1;
}

stock Interact_OnConnect(playerid)
{
	g_InteractCur[playerid] = 0;
	return 1;
}

// Retourne 1 si la commande a ete geree
stock Interact_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/interagir", true))
	{
		Interact_Do(playerid);
		return 1;
	}
	return 0;
}

// ============================================================
//  CONNEXION / INSCRIPTION
//  Relie a la page de l'application : assets/login/index.html
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9520/9521/9522, caption "@auth",
//                      info = JSON). L'application Android intercepte ces
//                      dialogues et les envoie a la page de connexion.
//     9520 ouvrir   {"screen":"login"|"register","name":"Pseudo"}
//     9521 reponse  {"type":"success|error|info|warning","title":"..",
//                    "message":"..","screen":"login","close":1}
//     9522 fermer   {}
//  client -> serveur : commande de chat cachee
//     /authact login <pseudo> <mot_de_passe>
//     /authact register <pseudo> <email> <mot_de_passe>
//     /authact code <pseudo>
//     /authact recover <pseudo> <code> <nouveau_mot_de_passe>
//  Donnees : SQLite  scriptfiles/crestwood_accounts.db
//  Aucun plugin necessaire. ATTENTION : le hachage ci-dessous est
//  "maison" (sans plugin) ; pour un serveur public, remplace
//  Auth_Hash par samp-bcrypt ou Whirlpool.
// ============================================================

#define AUTH_DIALOG_OPEN      9520
#define AUTH_DIALOG_REPLY     9521
#define AUTH_DIALOG_CLOSE     9522

#define AUTH_MAX_FAILS        5           // essais avant blocage
#define AUTH_LOCK_MS          60000       // duree du blocage (ms)
#define AUTH_CODE_TTL         600         // validite du code de recuperation (s)
#define AUTH_MIN_PASS         4
#define AUTH_MAX_PASS         100

#define AUTH_COL_ERR          0xFF4444FF

new DB:g_AuthDB;
new g_AuthLogged[MAX_PLAYERS];
new g_AuthFails[MAX_PLAYERS];
new g_AuthLockUntil[MAX_PLAYERS];

forward Auth_Finish(playerid);

stock Auth_InitDB()
{
	g_AuthDB = db_open("crestwood_accounts.db");
	if (g_AuthDB == DB:0)
	{
		print("[AUTH] ERREUR : impossible d'ouvrir crestwood_accounts.db");
		return 0;
	}
	db_free_result(db_query(g_AuthDB, "CREATE TABLE IF NOT EXISTS accounts (name TEXT PRIMARY KEY COLLATE NOCASE, email TEXT NOT NULL DEFAULT '', salt TEXT NOT NULL, hash TEXT NOT NULL, recov_code TEXT NOT NULL DEFAULT '', recov_expire INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL DEFAULT 0, last_login INTEGER NOT NULL DEFAULT 0)"));
	print("[AUTH] Base de comptes prete.");
	return 1;
}

// Hachage sale (2 empreintes 32 bits, 512 tours) -> 16 caracteres hexa
stock Auth_Hash(const pass[], const salt[], out[], outsize)
{
	new buf[192], h1 = 5381, h2 = 0;
	format(buf, sizeof buf, "%s:%s:CW", salt, pass);
	for (new r = 0; r < 512; r++)
	{
		for (new i = 0; buf[i] != 0; i++)
		{
			h1 = ((h1 << 5) + h1) ^ buf[i];
			h2 = buf[i] + (h2 << 6) + (h2 << 16) - h2;
		}
		h1 ^= r;
	}
	format(out, outsize, "%08x%08x", h1, h2);
	return 1;
}

stock Auth_MakeSalt(out[], outsize)
{
	format(out, outsize, "%08x%08x", random(2147483647), random(2147483647));
	return 1;
}

// 1 si le texte ne contient que des caracteres de la liste (lettres, chiffres, _ . + - @)
stock Auth_IsPlainText(const str[], bool:allowEmailChars)
{
	for (new i = 0; str[i] != 0; i++)
	{
		new c = str[i];
		if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_') continue;
		if (allowEmailChars && (c == '.' || c == '+' || c == '-' || c == '@')) continue;
		return 0;
	}
	return 1;
}

stock Auth_IsValidEmail(const email[])
{
	new len = strlen(email), at = -1, dot = -1;
	if (len < 6 || len > 63) return 0;
	if (!Auth_IsPlainText(email, true)) return 0;
	for (new i = 0; i < len; i++)
	{
		if (email[i] == '@')
		{
			if (at != -1) return 0;
			at = i;
		}
		else if (email[i] == '.' && at != -1) dot = i;
	}
	if (at < 1 || dot < at + 2 || dot >= len - 2) return 0;
	return 1;
}

stock Auth_IsValidPass(const pass[])
{
	new len = strlen(pass);
	if (len < AUTH_MIN_PASS || len > AUTH_MAX_PASS) return 0;
	for (new i = 0; i < len; i++)
	{
		if (pass[i] < 33 || pass[i] > 126 || pass[i] == '/' || pass[i] == '\\') return 0;
	}
	return 1;
}

stock Auth_Send(playerid, dialogid, json[])
{
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@auth", json, "OK", "");
}

// Reponse affichee par la page : type success|error|info|warning ; screen "" = ne change pas d'onglet
stock Auth_Reply(playerid, const type[], const title[], const msg[], const screen[] = "", close = 0)
{
	new json[400];
	if (screen[0] != 0)
		format(json, sizeof json, "{\"type\":\"%s\",\"title\":\"%s\",\"message\":\"%s\",\"screen\":\"%s\",\"close\":%d}", type, title, msg, screen, close);
	else
		format(json, sizeof json, "{\"type\":\"%s\",\"title\":\"%s\",\"message\":\"%s\",\"close\":%d}", type, title, msg, close);
	return Auth_Send(playerid, AUTH_DIALOG_REPLY, json);
}

stock Auth_Exists(const name[])
{
	new query[128];
	format(query, sizeof query, "SELECT name FROM accounts WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_AuthDB, query);
	new found = db_num_rows(res);
	db_free_result(res);
	return found > 0;
}

// Ouvre (ou rouvre) la page de connexion : onglet Registro si le pseudo n'a pas encore de compte
stock Auth_Open(playerid)
{
	// Base absente (dossier scriptfiles manquant au demarrage ?) : on retente avant d'abandonner
	if (g_AuthDB == DB:0) Auth_InitDB();
	if (g_AuthDB == DB:0)
	{
		printf("[AUTH] Auth_Open(%d) impossible : base de comptes indisponible (dossier scriptfiles ?)", playerid);
		SendClientMessage(playerid, AUTH_COL_ERR, "Serveur : base de comptes indisponible (dossier scriptfiles manquant). Previens un admin.");
		return 0;
	}
	new name[MAX_PLAYER_NAME + 1], json[96];
	GetPlayerName(playerid, name, sizeof name);
	printf("[AUTH] ouverture de l'ecran de connexion pour %s (id %d)", name, playerid);
	format(json, sizeof json, "{\"screen\":\"%s\",\"name\":\"%s\"}", (Auth_Exists(name) ? ("login") : ("register")), name);
	return Auth_Send(playerid, AUTH_DIALOG_OPEN, json);
}

// Le pseudo saisi dans la page doit etre celui du joueur en jeu
stock Auth_NameMatches(playerid, const user[])
{
	new name[MAX_PLAYER_NAME + 1];
	GetPlayerName(playerid, name, sizeof name);
	return !strcmp(user, name, true) && strlen(user) > 0;
}

stock Auth_DoLogin(playerid, const params[])
{
	new idx = 0, user[MAX_PLAYER_NAME + 1], pass[128];
	Bank_NextToken(params, idx, user, sizeof user);
	Bank_NextToken(params, idx, pass, sizeof pass);

	if (g_AuthLogged[playerid]) return Auth_Reply(playerid, "info", "Info", "Tu es deja connecte.", "", 1);
	if (!user[0] || !pass[0]) return Auth_Reply(playerid, "error", "Erreur", "Remplis le pseudo et le mot de passe.");
	if (!Auth_NameMatches(playerid, user)) return Auth_Reply(playerid, "error", "Erreur", "Le pseudo doit etre identique a ton pseudo de jeu.");
	if (GetTickCount() < g_AuthLockUntil[playerid]) return Auth_Reply(playerid, "warning", "Patiente", "Trop d'essais. Reessaie dans une minute.");

	new query[160];
	format(query, sizeof query, "SELECT salt, hash FROM accounts WHERE name = '%s' LIMIT 1", user);
	new DBResult:res = db_query(g_AuthDB, query);
	if (db_num_rows(res) < 1)
	{
		db_free_result(res);
		return Auth_Reply(playerid, "error", "Compte introuvable", "Ce pseudo n'a pas de compte. Utilise l'onglet Registro.", "register");
	}
	new salt[24], hash[24], check[24];
	db_get_field(res, 0, salt, sizeof salt);
	db_get_field(res, 1, hash, sizeof hash);
	db_free_result(res);

	Auth_Hash(pass, salt, check, sizeof check);
	if (strcmp(check, hash, false) != 0)
	{
		g_AuthFails[playerid]++;
		if (g_AuthFails[playerid] >= AUTH_MAX_FAILS)
		{
			g_AuthFails[playerid] = 0;
			g_AuthLockUntil[playerid] = GetTickCount() + AUTH_LOCK_MS;
			return Auth_Reply(playerid, "warning", "Compte verrouille", "Trop d'essais. Reessaie dans une minute.");
		}
		new msg[64];
		format(msg, sizeof msg, "Mot de passe incorrect (%d/%d).", g_AuthFails[playerid], AUTH_MAX_FAILS);
		return Auth_Reply(playerid, "error", "Erreur", msg);
	}

	g_AuthFails[playerid] = 0;
	g_AuthLogged[playerid] = 1;
	format(query, sizeof query, "UPDATE accounts SET last_login = %d WHERE name = '%s'", gettime(), user);
	db_free_result(db_query(g_AuthDB, query));
	Auth_Reply(playerid, "success", "Bienvenue", "Connexion reussie.", "", 1);
	SetTimerEx("Auth_Finish", 900, false, "i", playerid);
	return 1;
}

stock Auth_DoRegister(playerid, const params[])
{
	new idx = 0, user[MAX_PLAYER_NAME + 1], email[72], pass[128];
	Bank_NextToken(params, idx, user, sizeof user);
	Bank_NextToken(params, idx, email, sizeof email);
	Bank_NextToken(params, idx, pass, sizeof pass);

	if (g_AuthLogged[playerid]) return Auth_Reply(playerid, "info", "Info", "Tu es deja connecte.", "", 1);
	if (!user[0] || !email[0] || !pass[0]) return Auth_Reply(playerid, "error", "Erreur", "Remplis tous les champs.");
	if (!Auth_NameMatches(playerid, user)) return Auth_Reply(playerid, "error", "Erreur", "Le pseudo doit etre identique a ton pseudo de jeu.");
	if (!Auth_IsValidEmail(email)) return Auth_Reply(playerid, "error", "Erreur", "Adresse e-mail invalide.");
	if (!Auth_IsValidPass(pass)) return Auth_Reply(playerid, "error", "Erreur", "Mot de passe invalide (4 a 100 caracteres, sans espace).");
	if (Auth_Exists(user)) return Auth_Reply(playerid, "error", "Erreur", "Ce pseudo possede deja un compte.", "login");

	new query[256];
	format(query, sizeof query, "SELECT name FROM accounts WHERE email = '%s' LIMIT 1", email);
	new DBResult:res = db_query(g_AuthDB, query);
	new used = db_num_rows(res);
	db_free_result(res);
	if (used > 0) return Auth_Reply(playerid, "error", "Erreur", "Cette adresse e-mail est deja utilisee.");

	new salt[24], hash[24];
	Auth_MakeSalt(salt, sizeof salt);
	Auth_Hash(pass, salt, hash, sizeof hash);
	format(query, sizeof query, "INSERT INTO accounts (name, email, salt, hash, created) VALUES ('%s', '%s', '%s', '%s', %d)", user, email, salt, hash, gettime());
	db_free_result(db_query(g_AuthDB, query));
	return Auth_Reply(playerid, "success", "Compte cree", "Compte cree avec succes. Connecte-toi.", "login");
}

// Genere un code de recuperation. Sans plugin d'e-mail, il est ecrit dans la console du serveur
// (a transmettre au joueur par un admin). Branche ton envoi d'e-mail ici si tu en as un.
stock Auth_DoRequestCode(playerid, const params[])
{
	new idx = 0, user[MAX_PLAYER_NAME + 1];
	Bank_NextToken(params, idx, user, sizeof user);
	if (!Auth_NameMatches(playerid, user)) return Auth_Reply(playerid, "error", "Erreur", "Le pseudo doit etre identique a ton pseudo de jeu.");
	if (!Auth_Exists(user)) return Auth_Reply(playerid, "error", "Erreur", "Ce pseudo n'a pas de compte.", "register");

	new code = 10000000 + random(89999999), query[160];
	format(query, sizeof query, "UPDATE accounts SET recov_code = '%d', recov_expire = %d WHERE name = '%s'", code, gettime() + AUTH_CODE_TTL, user);
	db_free_result(db_query(g_AuthDB, query));
	printf("[AUTH] Code de recuperation pour %s : %d (valable 10 min)", user, code);
	return Auth_Reply(playerid, "info", "Code genere", "Contacte un administrateur pour recevoir ton code (valable 10 minutes).");
}

stock Auth_DoRecover(playerid, const params[])
{
	new idx = 0, user[MAX_PLAYER_NAME + 1], code[24], pass[128];
	Bank_NextToken(params, idx, user, sizeof user);
	Bank_NextToken(params, idx, code, sizeof code);
	Bank_NextToken(params, idx, pass, sizeof pass);

	if (!user[0] || !code[0] || !pass[0]) return Auth_Reply(playerid, "error", "Erreur", "Remplis tous les champs.");
	if (!Auth_NameMatches(playerid, user)) return Auth_Reply(playerid, "error", "Erreur", "Le pseudo doit etre identique a ton pseudo de jeu.");
	if (!Auth_IsValidPass(pass)) return Auth_Reply(playerid, "error", "Erreur", "Mot de passe invalide (4 a 100 caracteres, sans espace).");
	if (GetTickCount() < g_AuthLockUntil[playerid]) return Auth_Reply(playerid, "warning", "Patiente", "Trop d'essais. Reessaie dans une minute.");

	new query[200];
	format(query, sizeof query, "SELECT recov_code, recov_expire FROM accounts WHERE name = '%s' LIMIT 1", user);
	new DBResult:res = db_query(g_AuthDB, query);
	if (db_num_rows(res) < 1)
	{
		db_free_result(res);
		return Auth_Reply(playerid, "error", "Erreur", "Ce pseudo n'a pas de compte.", "register");
	}
	new stored[24], expire[16];
	db_get_field(res, 0, stored, sizeof stored);
	db_get_field(res, 1, expire, sizeof expire);
	db_free_result(res);

	if (!stored[0] || strval(expire) < gettime() || strcmp(code, stored, false) != 0)
	{
		g_AuthFails[playerid]++;
		if (g_AuthFails[playerid] >= AUTH_MAX_FAILS)
		{
			g_AuthFails[playerid] = 0;
			g_AuthLockUntil[playerid] = GetTickCount() + AUTH_LOCK_MS;
		}
		return Auth_Reply(playerid, "error", "Erreur", "Code invalide ou expire.");
	}

	new salt[24], hash[24];
	Auth_MakeSalt(salt, sizeof salt);
	Auth_Hash(pass, salt, hash, sizeof hash);
	format(query, sizeof query, "UPDATE accounts SET salt = '%s', hash = '%s', recov_code = '', recov_expire = 0 WHERE name = '%s'", salt, hash, user);
	db_free_result(db_query(g_AuthDB, query));
	g_AuthFails[playerid] = 0;
	return Auth_Reply(playerid, "success", "Mot de passe change", "Mot de passe modifie. Connecte-toi.", "login");
}

public Auth_Finish(playerid)
{
	if (!IsPlayerConnected(playerid) || !g_AuthLogged[playerid]) return 0;
	Auth_Send(playerid, AUTH_DIALOG_CLOSE, "{}");
	SpawnPlayer(playerid);
	return 1;
}

stock Auth_OnInit()
{
	Auth_InitDB();
	return 1;
}

stock Auth_OnExit()
{
	if (g_AuthDB != DB:0) db_close(g_AuthDB);
	return 1;
}

stock Auth_OnConnect(playerid)
{
	g_AuthLogged[playerid] = 0;
	g_AuthFails[playerid] = 0;
	g_AuthLockUntil[playerid] = 0;
	return 1;
}

stock Auth_OnDisconnect(playerid)
{
	g_AuthLogged[playerid] = 0;
	g_AuthFails[playerid] = 0;
	g_AuthLockUntil[playerid] = 0;
	return 1;
}

// Selection de classe : tant que le joueur n'est pas connecte, on (re)ouvre la page de connexion
stock Auth_OnRequestClass(playerid)
{
	if (g_AuthLogged[playerid]) return 1;
	Auth_Open(playerid);
	return 0;
}

// Retourne 1 si la commande a ete geree (ou bloquee faute de connexion)
stock Auth_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/authact ", true, 9))
	{
		if (g_AuthDB == DB:0) Auth_InitDB();
		if (g_AuthDB == DB:0) return 1;
		new idx = 9, action[16];
		Bank_NextToken(cmdtext, idx, action, sizeof action);
		// "open" : l'application redemande l'ecran de connexion (le premier dialogue a pu arriver trop tot)
		if (!strcmp(action, "open", true)) { if (!g_AuthLogged[playerid]) Auth_Open(playerid); }
		else if (!strcmp(action, "login", true)) Auth_DoLogin(playerid, cmdtext[idx]);
		else if (!strcmp(action, "register", true)) Auth_DoRegister(playerid, cmdtext[idx]);
		else if (!strcmp(action, "code", true)) Auth_DoRequestCode(playerid, cmdtext[idx]);
		else if (!strcmp(action, "recover", true)) Auth_DoRecover(playerid, cmdtext[idx]);
		return 1;
	}
	if (!g_AuthLogged[playerid])
	{
		SendClientMessage(playerid, AUTH_COL_ERR, "Connecte-toi d'abord.");
		return 1;
	}
	return 0;
}

// ============================================================
//  INVENTAIRE
//  Relie a la page de l'application : assets/inventory/index.html
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9530/9531/9532, caption "@inv", JSON)
//     9530 ouvrir / 9531 mise a jour  {"items":[{"id":"eau_kirene","qty":2}],
//                                      "cash":5000,"ok":1,"msg":"..."}
//     9532 fermer                     {}
//  client -> serveur : commande de chat cachee
//     /invact <use|drop|close> <objet> <quantite>
//  Commandes : /inventaire (ouvre le sac)
//              /giveitem <objet|all> [quantite]  (test, INV_GIVE_ENABLED)
//  Donnees : SQLite  scriptfiles/crestwood_inventory.db
//  Ajouter un objet : l'ajouter dans g_InvItems, dans Inv_Use (effet) et
//  dans CATALOG de assets/inventory/inventory.js (+ image dans items/).
// ============================================================

#define INV_DIALOG_OPEN       9530
#define INV_DIALOG_UPDATE     9531
#define INV_DIALOG_CLOSE      9532

#define INV_ITEM_COUNT        8
#define INV_MAX_QTY           99
#define INV_GIVE_ENABLED      1           // /giveitem ouvert a tous : 0 = desactive

new g_InvItems[INV_ITEM_COUNT][24] =
{
	"iphone_orange", "iphone_noir", "enceinte_jbl", "apple_watch",
	"liasse_billets", "gilet_tactique", "vody", "eau_kirene"
};

new DB:g_InvDB;
new g_InvOpen[MAX_PLAYERS];

stock Inv_InitDB()
{
	g_InvDB = db_open("crestwood_inventory.db");
	if (g_InvDB == DB:0)
	{
		print("[INVENTAIRE] ERREUR : impossible d'ouvrir crestwood_inventory.db");
		return 0;
	}
	db_free_result(db_query(g_InvDB, "CREATE TABLE IF NOT EXISTS inv_items (name TEXT COLLATE NOCASE, item TEXT, qty INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (name, item))"));
	print("[INVENTAIRE] Base prete.");
	return 1;
}

stock Inv_ItemIndex(const item[])
{
	for (new i = 0; i < INV_ITEM_COUNT; i++)
	{
		if (!strcmp(item, g_InvItems[i], false) && item[0] != 0) return i;
	}
	return -1;
}

stock Inv_GetQty(playerid, const item[])
{
	new name[MAX_PLAYER_NAME + 1], query[160], f[12], qty = 0;
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT qty FROM inv_items WHERE name = '%s' AND item = '%s' LIMIT 1", name, item);
	new DBResult:res = db_query(g_InvDB, query);
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f);
		qty = strval(f);
	}
	db_free_result(res);
	return qty;
}

stock Inv_SetQty(playerid, const item[], qty)
{
	new name[MAX_PLAYER_NAME + 1], query[200];
	GetPlayerName(playerid, name, sizeof name);
	if (qty <= 0)
		format(query, sizeof query, "DELETE FROM inv_items WHERE name = '%s' AND item = '%s'", name, item);
	else
		format(query, sizeof query, "INSERT OR REPLACE INTO inv_items (name, item, qty) VALUES ('%s', '%s', %d)", name, item, qty);
	db_free_result(db_query(g_InvDB, query));
	return 1;
}

// Envoie l'etat du sac a la page (dialogid = 9530 ouvrir, 9531 mise a jour)
stock Inv_Send(playerid, dialogid, ok, const msg[])
{
	new name[MAX_PLAYER_NAME + 1], query[128], json[900], item[24], f[12], part[64];
	GetPlayerName(playerid, name, sizeof name);
	format(json, sizeof json, "{\"items\":[");
	format(query, sizeof query, "SELECT item, qty FROM inv_items WHERE name = '%s' ORDER BY item", name);
	new DBResult:res = db_query(g_InvDB, query);
	new rows = db_num_rows(res);
	for (new i = 0; i < rows; i++)
	{
		db_get_field(res, 0, item, sizeof item);
		db_get_field(res, 1, f, sizeof f);
		format(part, sizeof part, "%s{\"id\":\"%s\",\"qty\":%d}", (i > 0 ? (",") : ("")), item, strval(f));
		strcat(json, part, sizeof json);
		db_next_row(res);
	}
	db_free_result(res);
	format(part, sizeof part, "],\"cash\":%d,\"ok\":%d,\"msg\":\"", GetPlayerMoney(playerid), ok);
	strcat(json, part, sizeof json);
	strcat(json, msg, sizeof json);
	strcat(json, "\"}", sizeof json);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@inv", json, "OK", "");
}

stock Inv_Open(playerid)
{
	if (g_InvDB == DB:0) return 0;
	g_InvOpen[playerid] = 1;
	return Inv_Send(playerid, INV_DIALOG_OPEN, 1, "");
}

stock Inv_Close(playerid, notifyClient)
{
	g_InvOpen[playerid] = 0;
	if (notifyClient) ShowPlayerDialog(playerid, INV_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@inv", "{}", "OK", "");
	return 1;
}

// Effet d'un objet. Retourne 1 si l'objet est consomme, 0 sinon (msg = texte pour la page)
stock Inv_Use(playerid, idx, msg[], msgsize)
{
	new Float:v;
	switch (idx)
	{
		case 4: // liasse de billets
		{
			GivePlayerMoney(playerid, 1000);
			format(msg, msgsize, "+1000 $ en liquide.");
			return 1;
		}
		case 5: // gilet tactique
		{
			SetPlayerArmour(playerid, 100.0);
			format(msg, msgsize, "Gilet equipe : armure a 100.");
			return 1;
		}
		case 6: // vody
		{
			SetPlayerDrunkLevel(playerid, GetPlayerDrunkLevel(playerid) + 2000);
			format(msg, msgsize, "Tu bois une Vody... ca tape fort.");
			return 1;
		}
		case 7: // eau kirene
		{
			GetPlayerHealth(playerid, v);
			SetPlayerHealth(playerid, (v + 10.0 > 100.0) ? 100.0 : v + 10.0);
			format(msg, msgsize, "Tu bois de l'eau : +10 de sante.");
			return 1;
		}
	}
	format(msg, msgsize, "Cet objet ne s'utilise pas.");
	return 0;
}

stock Inv_Action(playerid, const params[])
{
	new idx = 0, type[8], item[24], sQty[8], msg[72];
	Bank_NextToken(params, idx, type, sizeof type);
	Bank_NextToken(params, idx, item, sizeof item);
	Bank_NextToken(params, idx, sQty, sizeof sQty);

	if (!strcmp(type, "close", true))
	{
		g_InvOpen[playerid] = 0;
		return 1;
	}
	if (!g_InvOpen[playerid]) return 1;

	new it = Inv_ItemIndex(item);
	new qty = strval(sQty);
	if (it < 0) return Inv_Send(playerid, INV_DIALOG_UPDATE, 0, "Objet inconnu.");
	if (qty < 1) qty = 1;
	new have = Inv_GetQty(playerid, item);
	if (have < 1) return Inv_Send(playerid, INV_DIALOG_UPDATE, 0, "Tu n'as pas cet objet.");

	if (!strcmp(type, "use", true))
	{
		if (Inv_Use(playerid, it, msg, sizeof msg))
		{
			Inv_SetQty(playerid, item, have - 1);
			return Inv_Send(playerid, INV_DIALOG_UPDATE, 1, msg);
		}
		return Inv_Send(playerid, INV_DIALOG_UPDATE, 0, msg);
	}
	if (!strcmp(type, "drop", true))
	{
		if (qty > have) qty = have;
		Inv_SetQty(playerid, item, have - qty);
		format(msg, sizeof msg, "Tu as jete %d objet(s).", qty);
		return Inv_Send(playerid, INV_DIALOG_UPDATE, 1, msg);
	}
	return Inv_Send(playerid, INV_DIALOG_UPDATE, 0, "Action inconnue.");
}

stock Inv_Give(playerid, const params[])
{
	new idx = 0, item[24], sQty[8], msg[72];
	Bank_NextToken(params, idx, item, sizeof item);
	Bank_NextToken(params, idx, sQty, sizeof sQty);
	new qty = strval(sQty);
	if (qty < 1) qty = 1;

	if (!strcmp(item, "all", true))
	{
		for (new i = 0; i < INV_ITEM_COUNT; i++)
		{
			new have = Inv_GetQty(playerid, g_InvItems[i]);
			Inv_SetQty(playerid, g_InvItems[i], (have + qty > INV_MAX_QTY) ? INV_MAX_QTY : have + qty);
		}
		SendClientMessage(playerid, 0x33CC33FF, "Tous les objets ont ete ajoutes a ton sac.");
	}
	else
	{
		new it = Inv_ItemIndex(item);
		if (it < 0)
		{
			SendClientMessage(playerid, 0xFF4444FF, "Utilisation : /giveitem <objet|all> [quantite]");
			SendClientMessage(playerid, 0x33CCFFFF, "iphone_orange iphone_noir enceinte_jbl apple_watch liasse_billets gilet_tactique vody eau_kirene");
			return 1;
		}
		new have = Inv_GetQty(playerid, item);
		Inv_SetQty(playerid, item, (have + qty > INV_MAX_QTY) ? INV_MAX_QTY : have + qty);
		format(msg, sizeof msg, "Objet ajoute : %s x%d", item, qty);
		SendClientMessage(playerid, 0x33CC33FF, msg);
	}
	if (g_InvOpen[playerid]) Inv_Send(playerid, INV_DIALOG_UPDATE, 1, "");
	return 1;
}

stock Inv_OnInit()
{
	return Inv_InitDB();
}

stock Inv_OnExit()
{
	if (g_InvDB != DB:0) db_close(g_InvDB);
	return 1;
}

stock Inv_OnPlayerReset(playerid)
{
	g_InvOpen[playerid] = 0;
	return 1;
}

stock Inv_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/invact ", true, 8))
	{
		Inv_Action(playerid, cmdtext[8]);
		return 1;
	}
	if (!strcmp(cmdtext, "/inventaire", true))
	{
		Inv_Open(playerid);
		return 1;
	}
	if (INV_GIVE_ENABLED && !strcmp(cmdtext, "/giveitem", true, 9))
	{
		Inv_Give(playerid, cmdtext[9]);
		return 1;
	}
	return 0;
}

// ============================================================
//  VETEMENTS (apparence du personnage)
//  Relie au panneau natif de l'application (CharacterCreator / ClothesCustomization)
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9550/9551/9552, caption "@clothes", JSON)
//     9550 appliquer l'apparence sauvegardee (a chaque spawn)
//     9551 ouvrir l'editeur de vetements (/vetements)
//     9552 fermer l'editeur {}
//     9553 apparence d'un autre joueur (meme JSON + "id") / 9554 {"id":N} retirer
//        {"skin":163,"saved":1,"msg":"","skinTone":1,"face":1,"hairStyle":1, ... (25 valeurs)}
//  client -> serveur : commande de chat cachee
//     /clothact save <skin> <v1> ... <v25>     (sauvegarde en base)
//     /clothact open                            (demande l'ouverture de l'editeur)
//  Donnees : SQLite  scriptfiles/crestwood_clothes.db  (une ligne par compte)
//  L'apparence est rechargee et renvoyee au client a CHAQUE spawn :
//  plus de reinitialisation du personnage a la reconnexion.
// ============================================================

#define CLOTH_DIALOG_APPLY    9550
#define CLOTH_DIALOG_OPEN     9551
#define CLOTH_DIALOG_CLOSE    9552
#define CLOTH_DIALOG_OTHER    9553        // apparence d'un AUTRE joueur (diffusion)
#define CLOTH_DIALOG_GONE     9554        // un autre joueur est parti : retirer son apparence

#define CLOTH_COUNT           25          // nombre de valeurs d'apparence
#define CLOTH_MAX_VALUE       99          // valeur max acceptee par champ
#define CLOTH_SKIN_MALE       163
#define CLOTH_SKIN_FEMALE     9
#define CLOTH_PRICE           0           // prix d'un changement (0 = gratuit)
#define CLOTH_SAVE_DELAY_MS   1000        // anti-spam entre deux sauvegardes

#define CLOTH_COL_OK          0x33CC33FF
#define CLOTH_COL_ERR         0xFF4444FF
#define CLOTH_COL_INFO        0x33CCFFFF

// Noms des champs JSON (ORDRE EXACT : celui de CNetGame::SendCharSave cote client)
new const g_ClothKeys[CLOTH_COUNT][20] =
{
	"skinTone", "face", "hairStyle", "hairColor", "eyebrowStyle", "eyebrowColor",
	"beardStyle", "beardColor", "makeupStyle", "makeupColor", "topStyle", "topColor",
	"bottomStyle", "bottomColor", "shoesStyle", "shoesColor",
	"tattooArmLeft", "tattooArmRight", "tattooLegLeft", "tattooLegRight",
	"tattooBack", "tattooFront", "policeBelt", "policeVest", "policeHat"
};

// Apparence par defaut (nouveau compte) : habille, pas en sous-vetements
new const g_ClothDefault[CLOTH_COUNT] =
{
	1, 1, 1, 1, 0, 1,
	0, 1, 0, 1, 1, 1,
	1, 1, 1, 1,
	0, 0, 0, 0,
	0, 0, 0, 0, 0
};

new DB:g_ClothDB;
new g_ClothV[MAX_PLAYERS][CLOTH_COUNT];
new g_ClothSkin[MAX_PLAYERS];
new g_ClothSaved[MAX_PLAYERS];       // 1 = une apparence existe en base
new g_ClothLoaded[MAX_PLAYERS];
new g_ClothLastSave[MAX_PLAYERS];

forward Cloth_Resend(playerid);
forward Locker_SanitizeLook(playerid);   // module FACTIONS + VESTIAIRES

stock Cloth_InitDB()
{
	g_ClothDB = db_open("crestwood_clothes.db");
	if (g_ClothDB == DB:0)
	{
		print("[VETEMENTS] ERREUR : impossible d'ouvrir crestwood_clothes.db");
		return 0;
	}
	db_free_result(db_query(g_ClothDB, "CREATE TABLE IF NOT EXISTS clothes (name TEXT COLLATE NOCASE PRIMARY KEY, skin INTEGER NOT NULL DEFAULT 163, look TEXT NOT NULL DEFAULT '')"));
	print("[VETEMENTS] Base prete.");
	return 1;
}

stock Cloth_IsValidSkin(skin)
{
	return (skin == 9 || skin == 163 || skin == 246 || skin == 280);
}

stock Cloth_SetDefault(playerid)
{
	for (new i = 0; i < CLOTH_COUNT; i++) g_ClothV[playerid][i] = g_ClothDefault[i];
	g_ClothSkin[playerid] = CLOTH_SKIN_MALE;
	g_ClothSaved[playerid] = 0;
	return 1;
}

// Charge l'apparence depuis la base (ou les valeurs par defaut si le compte n'a rien)
stock Cloth_Load(playerid)
{
	Cloth_SetDefault(playerid);
	g_ClothLoaded[playerid] = 1;
	if (g_ClothDB == DB:0) return 0;

	new name[MAX_PLAYER_NAME + 1], query[160], look[160], f[12];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT skin, look FROM clothes WHERE name = '%s'", name);
	new DBResult:res = db_query(g_ClothDB, query);
	if (res == DBResult:0) return 0;
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f);
		new skin = strval(f);
		db_get_field(res, 1, look, sizeof look);
		// look = "v1 v2 ... v25" (espaces)
		new idx = 0, tok[8], n = 0, vals[CLOTH_COUNT];
		while (n < CLOTH_COUNT)
		{
			if (!Bank_NextToken(look, idx, tok, sizeof tok)) break;
			vals[n] = strval(tok);
			n++;
		}
		if (n == CLOTH_COUNT && Cloth_IsValidSkin(skin))
		{
			for (new i = 0; i < CLOTH_COUNT; i++)
			{
				if (vals[i] < 0) vals[i] = 0;
				if (vals[i] > CLOTH_MAX_VALUE) vals[i] = CLOTH_MAX_VALUE;
				g_ClothV[playerid][i] = vals[i];
			}
			g_ClothSkin[playerid] = skin;
			g_ClothSaved[playerid] = 1;
		}
	}
	db_free_result(res);
	Locker_SanitizeLook(playerid);   // retire un modele de police si le joueur n'est plus policier
	return 1;
}

stock Cloth_SaveToDB(playerid)
{
	if (g_ClothDB == DB:0) return 0;
	new name[MAX_PLAYER_NAME + 1], query[320], look[160], part[8];
	GetPlayerName(playerid, name, sizeof name);
	look[0] = 0;
	for (new i = 0; i < CLOTH_COUNT; i++)
	{
		format(part, sizeof part, "%s%d", (i > 0 ? (" ") : ("")), g_ClothV[playerid][i]);
		strcat(look, part, sizeof look);
	}
	format(query, sizeof query, "INSERT OR REPLACE INTO clothes (name, skin, look) VALUES ('%s', %d, '%s')", name, g_ClothSkin[playerid], look);
	db_free_result(db_query(g_ClothDB, query));
	g_ClothSaved[playerid] = 1;
	return 1;
}

// Envoie l'apparence de "ofid" au client "toid" (dialogid : 9550/9551 pour soi, 9553 pour un autre joueur)
stock Cloth_SendLook(toid, ofid, dialogid, const msg[] = "")
{
	new json[800], part[56];
	format(json, sizeof json, "{\"id\":%d,\"skin\":%d,\"saved\":%d,\"msg\":\"%s\"", ofid, g_ClothSkin[ofid], g_ClothSaved[ofid], msg);
	for (new i = 0; i < CLOTH_COUNT; i++)
	{
		format(part, sizeof part, ",\"%s\":%d", g_ClothKeys[i], g_ClothV[ofid][i]);
		strcat(json, part, sizeof json);
	}
	strcat(json, "}", sizeof json);
	return ShowPlayerDialog(toid, dialogid, DIALOG_STYLE_MSGBOX, "@clothes", json, "OK", "");
}

stock Cloth_Send(playerid, dialogid, const msg[] = "")
{
	return Cloth_SendLook(playerid, playerid, dialogid, msg);
}

// Diffuse l'apparence de playerid a tous les autres joueurs connectes
stock Cloth_Broadcast(playerid)
{
	for (new i = 0, m = GetMaxPlayers(); i < m; i++)
	{
		if (i == playerid || !IsPlayerConnected(i) || !g_AuthLogged[i]) continue;
		Cloth_SendLook(i, playerid, CLOTH_DIALOG_OTHER);
	}
	return 1;
}

// Envoie a playerid l'apparence de tous les autres joueurs deja charges
stock Cloth_SendOthers(playerid)
{
	for (new i = 0, m = GetMaxPlayers(); i < m; i++)
	{
		if (i == playerid || !IsPlayerConnected(i) || !g_AuthLogged[i] || !g_ClothLoaded[i]) continue;
		Cloth_SendLook(playerid, i, CLOTH_DIALOG_OTHER);
	}
	return 1;
}

stock Cloth_Msg(playerid, color, const text[])
{
	return SendClientMessage(playerid, color, text);
}

// /clothact save <skin> <25 valeurs>
stock Cloth_DoSave(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new now = GetTickCount();
	if (now - g_ClothLastSave[playerid] < CLOTH_SAVE_DELAY_MS && g_ClothLastSave[playerid] != 0) return 0;

	new idx = 0, tok[8], skin, vals[CLOTH_COUNT];
	if (!Bank_NextToken(params, idx, tok, sizeof tok)) return 0;
	skin = strval(tok);
	if (!Cloth_IsValidSkin(skin))
	{
		Cloth_Msg(playerid, CLOTH_COL_ERR, "Vetements : modele de personnage invalide.");
		return 0;
	}
	// Les modeles de police ne sont acceptes que si le joueur les porte deja (pas d'auto-attribution)
	if ((skin == 246 || skin == 280) && GetPlayerSkin(playerid) != skin)
	{
		Cloth_Msg(playerid, CLOTH_COL_ERR, "Vetements : ce modele n'est pas disponible.");
		return 0;
	}
	for (new i = 0; i < CLOTH_COUNT; i++)
	{
		if (!Bank_NextToken(params, idx, tok, sizeof tok))
		{
			Cloth_Msg(playerid, CLOTH_COL_ERR, "Vetements : donnees incompletes, rien n'a ete enregistre.");
			return 0;
		}
		vals[i] = strval(tok);
		if (vals[i] < 0) vals[i] = 0;
		if (vals[i] > CLOTH_MAX_VALUE) vals[i] = CLOTH_MAX_VALUE;
	}
#if CLOTH_PRICE > 0
	if (GetPlayerMoney(playerid) < CLOTH_PRICE)
	{
		Cloth_Msg(playerid, CLOTH_COL_ERR, "Vetements : pas assez d'argent liquide.");
		return 0;
	}
	GivePlayerMoney(playerid, -CLOTH_PRICE);
#endif
	for (new i = 0; i < CLOTH_COUNT; i++) g_ClothV[playerid][i] = vals[i];
	g_ClothSkin[playerid] = skin;
	g_ClothLoaded[playerid] = 1;
	g_ClothLastSave[playerid] = (now == 0 ? 1 : now);
	Cloth_SaveToDB(playerid);
	if (GetPlayerSkin(playerid) != skin) SetPlayerSkin(playerid, skin);
	Cloth_Broadcast(playerid);
	Cloth_Msg(playerid, CLOTH_COL_OK, "Vetements : apparence enregistree.");
	return 1;
}

// Renvoie l'apparence une 2e fois peu apres le spawn (le client peut etre en train de streamer le modele)
public Cloth_Resend(playerid)
{
	if (!IsPlayerConnected(playerid) || !g_AuthLogged[playerid] || !g_ClothLoaded[playerid]) return 0;
	Cloth_Send(playerid, CLOTH_DIALOG_APPLY);
	Cloth_SendOthers(playerid);
	Cloth_Broadcast(playerid);
	return 1;
}

stock Cloth_OnInit()
{
	return Cloth_InitDB();
}

stock Cloth_OnExit()
{
	if (g_ClothDB != DB:0) db_close(g_ClothDB);
	return 1;
}

stock Cloth_OnConnect(playerid)
{
	g_ClothLoaded[playerid] = 0;
	g_ClothSaved[playerid] = 0;
	g_ClothLastSave[playerid] = 0;
	g_ClothSkin[playerid] = CLOTH_SKIN_MALE;
	for (new i = 0; i < CLOTH_COUNT; i++) g_ClothV[playerid][i] = g_ClothDefault[i];
	return 1;
}

stock Cloth_OnDisconnect(playerid)
{
	// Prevenir les autres clients : retirer l'apparence de ce slot (evite qu'un futur joueur herite des textures)
	new gone[24];
	format(gone, sizeof gone, "{\"id\":%d}", playerid);
	for (new i = 0, m = GetMaxPlayers(); i < m; i++)
	{
		if (i == playerid || !IsPlayerConnected(i) || !g_AuthLogged[i]) continue;
		ShowPlayerDialog(i, CLOTH_DIALOG_GONE, DIALOG_STYLE_MSGBOX, "@clothes", gone, "OK", "");
	}
	g_ClothLoaded[playerid] = 0;
	g_ClothSaved[playerid] = 0;
	return 1;
}

// A chaque spawn (connexion, mort, respawn) : modele + apparence sauvegardes
stock Cloth_OnSpawn(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (!g_ClothLoaded[playerid]) Cloth_Load(playerid);
	SetPlayerSkin(playerid, g_ClothSkin[playerid]);
	Cloth_Send(playerid, CLOTH_DIALOG_APPLY);
	Cloth_SendOthers(playerid);
	Cloth_Broadcast(playerid);
	SetTimerEx("Cloth_Resend", 2500, false, "i", playerid);
	if (!g_ClothSaved[playerid])
	{
		Cloth_Msg(playerid, CLOTH_COL_INFO, "Astuce : utilise /vetements pour personnaliser ton personnage.");
	}
	return 1;
}

stock Cloth_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/clothact ", true, 10))
	{
		new idx = 10, action[8];
		Bank_NextToken(cmdtext, idx, action, sizeof action);
		if (!strcmp(action, "save", true)) Cloth_DoSave(playerid, cmdtext[idx]);
		else if (!strcmp(action, "open", true) && g_AuthLogged[playerid])
		{
			if (!g_ClothLoaded[playerid]) Cloth_Load(playerid);
			Cloth_Send(playerid, CLOTH_DIALOG_OPEN);
		}
		return 1;
	}
	if (!strcmp(cmdtext, "/vetements", true) || !strcmp(cmdtext, "/clothes", true) || !strcmp(cmdtext, "/skin", true))
	{
		if (!g_AuthLogged[playerid]) return 1;
		if (!g_ClothLoaded[playerid]) Cloth_Load(playerid);
		Cloth_Send(playerid, CLOTH_DIALOG_OPEN);
		return 1;
	}
	return 0;
}

// ============================================================
//  FACTIONS + VESTIAIRES (POLICE)
//  Relie a la page de l'application : assets/locker/index.html
// ------------------------------------------------------------
//  Un joueur n'est policier QUE si un membre du staff l'a nomme
//  (panneau admin > Joueurs > "Faction", ou /adminact setfaction).
//  Les vestiaires sont crees par le staff depuis le panneau admin
//  (onglet "Factions" > "Creer un vestiaire ici") et sauvegardes.
//  Un policier qui s'approche d'un vestiaire voit l'icone de main
//  "Vestiaire" (systeme d'interaction) : un appui ouvre la page.
//
//  serveur -> client : ShowPlayerDialog(9560/9561/9562, caption "@locker", JSON)
//     9560 ouvrir / 9561 mise a jour / 9562 fermer
//        {"fac":1,"facName":"Police","rank":2,"rankName":"Officier","uniform":0,
//         "female":0,"belt":1,"vest":1,"hat":0,"ok":1,"msg":"..."}
//  client -> serveur : commande de chat cachee
//     /lockeract wear <femme 0|1> <ceinture 0|1> <gilet 0|1> <casquette 0|1>
//     /lockeract civil | refresh | close
//  Commande : /vestiaire (ouvre la page si tu es pres d'un vestiaire)
//  Staff    : /adminact setfaction <id> <faction> [grade]
//             /adminact setrank <id> <grade>
//             /adminact lockeradd 0 <faction>   (a ta position)
//             /adminact lockerdel <id_vestiaire>
//             /adminact lockergoto <id_vestiaire>
//  Donnees  : SQLite  scriptfiles/crestwood_factions.db
//             (membres, vestiaires, tenue civile sauvegardee)
//  La tenue civile du joueur est sauvegardee AVANT d'enfiler la
//  tenue de police et remise quand il se change ou quitte la police.
// ============================================================

#define LOCKER_DIALOG_OPEN      9560
#define LOCKER_DIALOG_UPDATE    9561
#define LOCKER_DIALOG_CLOSE     9562

#define FACTION_NONE            0
#define FACTION_POLICE          1
#define FACTION_MEDIC           2
#define FACTION_NEWS            3
#define FACTION_GOVERNMENT      4
#define FACTION_HITMAN          5
#define FACTION_FEDERAL         6
#define FACTION_MECHANIC        7
#define FACTION_TERRORIST       8
#define FACTION_ARMY            9
#define FACTION_CARDEALER       10
#define FACTION_BURGER          11
#define FACTION_TAXIDRIVER      12
#define FACTION_TYPE_MAX        12          // dernier type de faction (voir /createfaction)

#define MAX_FACTIONS            20          // ids 1..19 (0 = civil)
#define MAX_FACTION_RANKS       20          // grades 1..N (N = nombre de grades de la faction)
#define MAX_FACTION_SKINS       15
#define POLICE_RANK_MAX         6           // grades de la police par defaut : 1 Cadet ... 6 Commandant

#define FACTION_LVL_MANAGE      1           // niveau staff mini : 1 Admin, 2 Rcon, 3 Developpeur

#define LOCKER_MAX              24
#define LOCKER_RANGE            2.5         // distance d'interaction avec un vestiaire
#define LOCKER_PICKUP_MODEL     1275        // icone de chemise bleue (vestiaire)
#define LOCKER_COOLDOWN_MS      1500

// Modeles de police (apparence du client : 280 homme, 246 femme)
#define LOCKER_SKIN_POLICE_M    280
#define LOCKER_SKIN_POLICE_F    246

// Position des pieces de police dans les 25 valeurs d'apparence (voir g_ClothKeys)
#define CLOTH_IDX_BELT          22          // policeBelt
#define CLOTH_IDX_VEST          23          // policeVest
#define CLOTH_IDX_HAT           24          // policeHat

#define LOCKER_COL_OK           0x33CC33FF
#define LOCKER_COL_ERR          0xFF4444FF
#define LOCKER_COL_INFO         0x33CCFFFF

new DB:g_FacDB;
new g_FacMember[MAX_PLAYERS];
new g_FacRank[MAX_PLAYERS];
new g_FacLoaded[MAX_PLAYERS];
new g_LockerOpen[MAX_PLAYERS];
new g_LockerLast[MAX_PLAYERS];

new g_LkUsed[LOCKER_MAX];
new g_LkId[LOCKER_MAX];
new g_LkFac[LOCKER_MAX];
new Float:g_LkX[LOCKER_MAX];
new Float:g_LkY[LOCKER_MAX];
new Float:g_LkZ[LOCKER_MAX];
new g_LkInt[LOCKER_MAX];
new g_LkWorld[LOCKER_MAX];
new g_LkPickup[LOCKER_MAX];
new Text3D:g_LkLabel[LOCKER_MAX];

// ---- Factions dynamiques (portage de FRX : FactionInfo / FactionRanks) ----
new g_FxExists[MAX_FACTIONS];
new g_FxName[MAX_FACTIONS][48];
new g_FxShort[MAX_FACTIONS][24];
new g_FxLeader[MAX_FACTIONS][MAX_PLAYER_NAME + 1];
new g_FxType[MAX_FACTIONS];
new g_FxColor[MAX_FACTIONS];
new g_FxRankCount[MAX_FACTIONS];
new g_FxRankName[MAX_FACTIONS][MAX_FACTION_RANKS + 1][32];
new g_FxPay[MAX_FACTIONS][MAX_FACTION_RANKS + 1];
new g_FxSkin[MAX_FACTIONS][MAX_FACTION_SKINS];
new g_FxOffer[MAX_PLAYERS];                 // joueur qui a invite (INVALID_PLAYER_ID = aucune invitation)
new g_FxOfferFac[MAX_PLAYERS];

// ------------------------------------------------------------
//  Factions : acces aux donnees (noms, grades, types)
// ------------------------------------------------------------
// Double les apostrophes pour une requete SQLite
stock Fac_Esc(const src[], out[], outsize)
{
	new j = 0;
	for (new i = 0; src[i] != 0 && j < outsize - 2; i++)
	{
		if (src[i] == '\'') out[j++] = '\'';
		out[j++] = src[i];
	}
	out[j] = 0;
	return j;
}

stock Fac_Exists(fac)
{
	return (fac >= 1 && fac < MAX_FACTIONS && g_FxExists[fac]) ? 1 : 0;
}

stock Fac_TypeOf(fac)
{
	if (!Fac_Exists(fac)) return FACTION_NONE;
	return g_FxType[fac];
}

stock Fac_RankCount(fac)
{
	if (!Fac_Exists(fac)) return 1;
	return g_FxRankCount[fac];
}

stock Fac_Name(fac, out[], outsize)
{
	if (Fac_Exists(fac)) format(out, outsize, "%s", g_FxName[fac]);
	else format(out, outsize, "Civil");
	return 1;
}

stock Fac_RankName(fac, rank, out[], outsize)
{
	if (!Fac_Exists(fac)) format(out, outsize, "-");
	else if (rank >= 1 && rank <= MAX_FACTION_RANKS && g_FxRankName[fac][rank][0] != 0) format(out, outsize, "%s", g_FxRankName[fac][rank]);
	else format(out, outsize, "Grade %d", rank);
	return 1;
}

// ------------------------------------------------------------
//  Factions : sauvegarde / chargement (SQLite)
// ------------------------------------------------------------
stock Fac_SaveFaction(fac)
{
	if (g_FacDB == DB:0 || !Fac_Exists(fac)) return 0;
	new nm[100], sh[52], ld[52], query[420];
	Fac_Esc(g_FxName[fac], nm, sizeof nm);
	Fac_Esc(g_FxShort[fac], sh, sizeof sh);
	Fac_Esc(g_FxLeader[fac], ld, sizeof ld);
	format(query, sizeof query, "INSERT OR REPLACE INTO factions (id, name, shortname, leader, type, color, rankcount) VALUES (%d, '%s', '%s', '%s', %d, %d, %d)", fac, nm, sh, ld, g_FxType[fac], g_FxColor[fac], g_FxRankCount[fac]);
	db_free_result(db_query(g_FacDB, query));
	return 1;
}

stock Fac_SaveRank(fac, rank)
{
	if (g_FacDB == DB:0 || !Fac_Exists(fac) || rank < 1 || rank > MAX_FACTION_RANKS) return 0;
	new nm[70], query[220];
	Fac_Esc(g_FxRankName[fac][rank], nm, sizeof nm);
	format(query, sizeof query, "INSERT OR REPLACE INTO factionranks (faction, rank, name, pay) VALUES (%d, %d, '%s', %d)", fac, rank, nm, g_FxPay[fac][rank]);
	db_free_result(db_query(g_FacDB, query));
	return 1;
}

stock Fac_SaveSkin(fac, slot)
{
	if (g_FacDB == DB:0 || !Fac_Exists(fac) || slot < 0 || slot >= MAX_FACTION_SKINS) return 0;
	new query[120];
	format(query, sizeof query, "INSERT OR REPLACE INTO factionskins (faction, slot, skin) VALUES (%d, %d, %d)", fac, slot, g_FxSkin[fac][slot]);
	db_free_result(db_query(g_FacDB, query));
	return 1;
}

// Remet une faction a zero en memoire
stock Fac_ClearSlot(fac)
{
	g_FxExists[fac] = 0;
	g_FxName[fac][0] = 0;
	g_FxShort[fac][0] = 0;
	g_FxLeader[fac][0] = 0;
	g_FxType[fac] = FACTION_NONE;
	g_FxColor[fac] = 0;
	g_FxRankCount[fac] = 0;
	for (new r = 0; r <= MAX_FACTION_RANKS; r++)
	{
		g_FxRankName[fac][r][0] = 0;
		g_FxPay[fac][r] = 0;
	}
	for (new s = 0; s < MAX_FACTION_SKINS; s++) g_FxSkin[fac][s] = 0;
	return 1;
}

// Cree une faction (equivalent de SetupFaction dans FRX) : memoire + base
stock Fac_Setup(fac, const name[], type)
{
	Fac_ClearSlot(fac);
	g_FxExists[fac] = 1;
	format(g_FxName[fac], 48, "%s", name);
	format(g_FxShort[fac], 24, "None");
	format(g_FxLeader[fac], MAX_PLAYER_NAME + 1, "Pending");
	g_FxType[fac] = type;
	g_FxColor[fac] = 0xCCCCCCFF;
	g_FxRankCount[fac] = 6;
	for (new r = 1; r <= MAX_FACTION_RANKS; r++) format(g_FxRankName[fac][r], 32, "Grade %d", r);
	if (type == FACTION_POLICE)
	{
		format(g_FxRankName[fac][1], 32, "Cadet");
		format(g_FxRankName[fac][2], 32, "Officier");
		format(g_FxRankName[fac][3], 32, "Sergent");
		format(g_FxRankName[fac][4], 32, "Lieutenant");
		format(g_FxRankName[fac][5], 32, "Capitaine");
		format(g_FxRankName[fac][6], 32, "Commandant");
		g_FxColor[fac] = 0x3B82FFFF;
	}
	Fac_SaveFaction(fac);
	for (new r = 1; r <= g_FxRankCount[fac]; r++) Fac_SaveRank(fac, r);
	return 1;
}

stock Fac_LoadAll()
{
	for (new i = 0; i < MAX_FACTIONS; i++) Fac_ClearSlot(i);
	if (g_FacDB == DB:0) return 0;

	new f[64], id, n = 0;
	new DBResult:res = db_query(g_FacDB, "SELECT id, name, shortname, leader, type, color, rankcount FROM factions ORDER BY id");
	if (res != DBResult:0)
	{
		if (db_num_rows(res) > 0)
		{
			do
			{
				db_get_field(res, 0, f, sizeof f);
				id = strval(f);
				if (id < 1 || id >= MAX_FACTIONS) continue;
				Fac_ClearSlot(id);
				g_FxExists[id] = 1;
				db_get_field(res, 1, g_FxName[id], 48);
				db_get_field(res, 2, g_FxShort[id], 24);
				db_get_field(res, 3, g_FxLeader[id], MAX_PLAYER_NAME + 1);
				db_get_field(res, 4, f, sizeof f); g_FxType[id] = strval(f);
				db_get_field(res, 5, f, sizeof f); g_FxColor[id] = strval(f);
				db_get_field(res, 6, f, sizeof f); g_FxRankCount[id] = strval(f);
				if (g_FxType[id] < 1 || g_FxType[id] > FACTION_TYPE_MAX) g_FxType[id] = FACTION_POLICE;
				if (g_FxRankCount[id] < 2) g_FxRankCount[id] = 2;
				if (g_FxRankCount[id] > MAX_FACTION_RANKS) g_FxRankCount[id] = MAX_FACTION_RANKS;
				for (new r = 1; r <= MAX_FACTION_RANKS; r++) format(g_FxRankName[id][r], 32, "Grade %d", r);
				n++;
			}
			while (db_next_row(res));
		}
		db_free_result(res);
	}

	// Aucune faction en base : on cree la police (id 1) pour garder le systeme existant
	if (n == 0)
	{
		Fac_Setup(FACTION_POLICE, "Police", FACTION_POLICE);
		n = 1;
	}

	res = db_query(g_FacDB, "SELECT faction, rank, name, pay FROM factionranks");
	if (res != DBResult:0)
	{
		if (db_num_rows(res) > 0)
		{
			do
			{
				new rk;
				db_get_field(res, 0, f, sizeof f); id = strval(f);
				db_get_field(res, 1, f, sizeof f); rk = strval(f);
				if (!Fac_Exists(id) || rk < 1 || rk > MAX_FACTION_RANKS) continue;
				db_get_field(res, 2, g_FxRankName[id][rk], 32);
				db_get_field(res, 3, f, sizeof f); g_FxPay[id][rk] = strval(f);
			}
			while (db_next_row(res));
		}
		db_free_result(res);
	}

	res = db_query(g_FacDB, "SELECT faction, slot, skin FROM factionskins");
	if (res != DBResult:0)
	{
		if (db_num_rows(res) > 0)
		{
			do
			{
				new sl;
				db_get_field(res, 0, f, sizeof f); id = strval(f);
				db_get_field(res, 1, f, sizeof f); sl = strval(f);
				if (!Fac_Exists(id) || sl < 0 || sl >= MAX_FACTION_SKINS) continue;
				db_get_field(res, 2, f, sizeof f); g_FxSkin[id][sl] = strval(f);
			}
			while (db_next_row(res));
		}
		db_free_result(res);
	}
	printf("[FACTIONS] %d faction(s) chargee(s).", n);
	return n;
}

// ------------------------------------------------------------
//  Base de donnees
// ------------------------------------------------------------
stock Fac_InitDB()
{
	g_FacDB = db_open("crestwood_factions.db");
	if (g_FacDB == DB:0)
	{
		print("[FACTIONS] ERREUR : impossible d'ouvrir crestwood_factions.db");
		return 0;
	}
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS faction_members (name TEXT PRIMARY KEY COLLATE NOCASE, faction INTEGER NOT NULL DEFAULT 0, rank INTEGER NOT NULL DEFAULT 1)"));
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS lockers (id INTEGER PRIMARY KEY AUTOINCREMENT, faction INTEGER NOT NULL, x TEXT, y TEXT, z TEXT, interior INTEGER NOT NULL DEFAULT 0, world INTEGER NOT NULL DEFAULT 0)"));
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS locker_civil (name TEXT PRIMARY KEY COLLATE NOCASE, skin INTEGER NOT NULL, look TEXT NOT NULL)"));
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS factions (id INTEGER PRIMARY KEY, name TEXT NOT NULL, shortname TEXT NOT NULL DEFAULT 'None', leader TEXT NOT NULL DEFAULT 'Pending', type INTEGER NOT NULL DEFAULT 1, color INTEGER NOT NULL DEFAULT 0, rankcount INTEGER NOT NULL DEFAULT 6)"));
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS factionranks (faction INTEGER NOT NULL, rank INTEGER NOT NULL, name TEXT NOT NULL, pay INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (faction, rank))"));
	db_free_result(db_query(g_FacDB, "CREATE TABLE IF NOT EXISTS factionskins (faction INTEGER NOT NULL, slot INTEGER NOT NULL, skin INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (faction, slot))"));
	print("[FACTIONS] Base prete.");
	Fac_LoadAll();
	return 1;
}

// Faction du joueur (0 tant qu'il n'est pas connecte avec son mot de passe)
stock Fac_Get(playerid)
{
	if (playerid < 0 || playerid >= MAX_PLAYERS || !IsPlayerConnected(playerid)) return FACTION_NONE;
	if (!g_AuthLogged[playerid]) return FACTION_NONE;
	if (!g_FacLoaded[playerid])
	{
		g_FacLoaded[playerid] = 1;
		g_FacMember[playerid] = FACTION_NONE;
		g_FacRank[playerid] = 1;
		if (g_FacDB != DB:0)
		{
			new name[MAX_PLAYER_NAME + 1], query[128], f[12];
			GetPlayerName(playerid, name, sizeof name);
			format(query, sizeof query, "SELECT faction, rank FROM faction_members WHERE name = '%s' LIMIT 1", name);
			new DBResult:res = db_query(g_FacDB, query);
			if (res != DBResult:0)
			{
				if (db_num_rows(res) > 0)
				{
					db_get_field(res, 0, f, sizeof f);
					g_FacMember[playerid] = strval(f);
					db_get_field(res, 1, f, sizeof f);
					g_FacRank[playerid] = strval(f);
				}
				db_free_result(res);
			}
			if (!Fac_Exists(g_FacMember[playerid])) g_FacMember[playerid] = FACTION_NONE;
			if (g_FacRank[playerid] < 1 || g_FacRank[playerid] > Fac_RankCount(g_FacMember[playerid])) g_FacRank[playerid] = 1;
		}
	}
	return g_FacMember[playerid];
}

// Type de la faction du joueur (FACTION_POLICE, FACTION_MEDIC...) ; FACTION_NONE si civil
stock Fac_Type(playerid)
{
	return Fac_TypeOf(Fac_Get(playerid));
}

// ------------------------------------------------------------
//  Tenue : sauvegarde / restauration de la tenue civile
// ------------------------------------------------------------
stock Locker_IsPoliceSkin(skin)
{
	return (skin == LOCKER_SKIN_POLICE_M || skin == LOCKER_SKIN_POLICE_F);
}

// 1 si le joueur porte actuellement un modele de police
stock Locker_InUniform(playerid)
{
	if (!g_ClothLoaded[playerid]) Cloth_Load(playerid);
	return Locker_IsPoliceSkin(g_ClothSkin[playerid]);
}

stock Locker_SaveCivil(playerid)
{
	if (g_FacDB == DB:0) return 0;
	new name[MAX_PLAYER_NAME + 1], query[320], look[160], part[8];
	GetPlayerName(playerid, name, sizeof name);
	look[0] = 0;
	for (new i = 0; i < CLOTH_COUNT; i++)
	{
		format(part, sizeof part, "%s%d", (i > 0 ? (" ") : ("")), g_ClothV[playerid][i]);
		strcat(look, part, sizeof look);
	}
	format(query, sizeof query, "INSERT OR REPLACE INTO locker_civil (name, skin, look) VALUES ('%s', %d, '%s')", name, g_ClothSkin[playerid], look);
	db_free_result(db_query(g_FacDB, query));
	return 1;
}

// Remet en memoire la tenue civile sauvegardee (ou l'apparence par defaut) ; ne touche pas au client
stock Locker_LoadCivilData(playerid)
{
	new found = 0;
	Cloth_SetDefault(playerid);
	if (g_FacDB != DB:0)
	{
		new name[MAX_PLAYER_NAME + 1], query[128], f[12], look[160];
		GetPlayerName(playerid, name, sizeof name);
		format(query, sizeof query, "SELECT skin, look FROM locker_civil WHERE name = '%s' LIMIT 1", name);
		new DBResult:res = db_query(g_FacDB, query);
		if (res != DBResult:0)
		{
			if (db_num_rows(res) > 0)
			{
				db_get_field(res, 0, f, sizeof f);
				new skin = strval(f);
				db_get_field(res, 1, look, sizeof look);
				new idx = 0, tok[8], n = 0, vals[CLOTH_COUNT];
				while (n < CLOTH_COUNT)
				{
					if (!Bank_NextToken(look, idx, tok, sizeof tok)) break;
					vals[n] = strval(tok);
					n++;
				}
				if (n == CLOTH_COUNT && Cloth_IsValidSkin(skin) && !Locker_IsPoliceSkin(skin))
				{
					for (new i = 0; i < CLOTH_COUNT; i++)
					{
						if (vals[i] < 0) vals[i] = 0;
						if (vals[i] > CLOTH_MAX_VALUE) vals[i] = CLOTH_MAX_VALUE;
						g_ClothV[playerid][i] = vals[i];
					}
					g_ClothSkin[playerid] = skin;
					found = 1;
				}
			}
			db_free_result(res);
		}
	}
	// un civil ne porte aucune piece de police
	g_ClothV[playerid][CLOTH_IDX_BELT] = 0;
	g_ClothV[playerid][CLOTH_IDX_VEST] = 0;
	g_ClothV[playerid][CLOTH_IDX_HAT] = 0;
	return found;
}

// Sauvegarde l'apparence en memoire et l'envoie au joueur + aux autres
stock Locker_Apply(playerid)
{
	g_ClothLoaded[playerid] = 1;
	Cloth_SaveToDB(playerid);
	SetPlayerSkin(playerid, g_ClothSkin[playerid]);
	Cloth_Send(playerid, CLOTH_DIALOG_APPLY);
	Cloth_Broadcast(playerid);
	SetTimerEx("Cloth_Resend", 1500, false, "i", playerid);
	return 1;
}

stock Locker_RestoreCivil(playerid)
{
	new found = Locker_LoadCivilData(playerid);
	Locker_Apply(playerid);
	return found;
}

stock Locker_Wear(playerid, female, belt, vest, hat)
{
	if (!Locker_InUniform(playerid)) Locker_SaveCivil(playerid);   // memorise le civil une seule fois
	g_ClothSkin[playerid] = (female ? LOCKER_SKIN_POLICE_F : LOCKER_SKIN_POLICE_M);
	g_ClothV[playerid][CLOTH_IDX_BELT] = (belt ? 1 : 0);
	g_ClothV[playerid][CLOTH_IDX_VEST] = (vest ? 1 : 0);
	g_ClothV[playerid][CLOTH_IDX_HAT] = (hat ? 1 : 0);
	Locker_Apply(playerid);
	return 1;
}

// Appele par Cloth_Load : un joueur qui n'est pas policier ne garde jamais un modele de police
stock Locker_SanitizeLook(playerid)
{
	if (!Locker_IsPoliceSkin(g_ClothSkin[playerid])) return 1;
	if (Fac_Type(playerid) == FACTION_POLICE) return 1;
	Locker_LoadCivilData(playerid);
	Cloth_SaveToDB(playerid);
	return 1;
}

stock Locker_Close(playerid, notifyClient)
{
	g_LockerOpen[playerid] = 0;
	if (notifyClient) ShowPlayerDialog(playerid, LOCKER_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@locker", "{}", "OK", "");
	return 1;
}

// Nomme / retire un joueur d'une faction (ecrit en base)
stock Fac_Set(playerid, faction, rank)
{
	if (g_FacDB == DB:0) return 0;
	new name[MAX_PLAYER_NAME + 1], query[128];
	GetPlayerName(playerid, name, sizeof name);
	if (faction == FACTION_NONE) format(query, sizeof query, "DELETE FROM faction_members WHERE name = '%s'", name);
	else format(query, sizeof query, "INSERT OR REPLACE INTO faction_members (name, faction, rank) VALUES ('%s', %d, %d)", name, faction, rank);
	db_free_result(db_query(g_FacDB, query));
	g_FacLoaded[playerid] = 1;
	g_FacMember[playerid] = faction;
	g_FacRank[playerid] = (faction == FACTION_NONE) ? 1 : rank;
	g_FxOffer[playerid] = INVALID_PLAYER_ID;
	if (Fac_TypeOf(faction) != FACTION_POLICE)
	{
		if (g_LockerOpen[playerid]) Locker_Close(playerid, 1);
		if (Locker_InUniform(playerid)) Locker_RestoreCivil(playerid);   // plus de tenue de police
	}
	return 1;
}

// ------------------------------------------------------------
//  Vestiaires (positions)
// ------------------------------------------------------------
stock Locker_Show(slot)
{
	new fname[48], label[120];
	Fac_Name(g_LkFac[slot], fname, sizeof fname);
	format(label, sizeof label, "Vestiaire %s\n{FFFFFF}Approche-toi pour te changer", fname);
	g_LkPickup[slot] = CreatePickup(LOCKER_PICKUP_MODEL, 1, g_LkX[slot], g_LkY[slot], g_LkZ[slot] + 0.4, g_LkWorld[slot]);
	g_LkLabel[slot] = Create3DTextLabel(label, 0x3B82FFFF, g_LkX[slot], g_LkY[slot], g_LkZ[slot] + 1.1, 12.0, g_LkWorld[slot], 0);
	return 1;
}

stock Locker_Hide(slot)
{
	DestroyPickup(g_LkPickup[slot]);
	Delete3DTextLabel(g_LkLabel[slot]);
	g_LkUsed[slot] = 0;
	return 1;
}

stock Locker_LoadAll()
{
	for (new i = 0; i < LOCKER_MAX; i++) g_LkUsed[i] = 0;
	if (g_FacDB == DB:0) return 0;
	new query[200], f[24], n = 0;
	format(query, sizeof query, "SELECT id, faction, x, y, z, interior, world FROM lockers ORDER BY id LIMIT %d", LOCKER_MAX);
	new DBResult:res = db_query(g_FacDB, query);
	if (res == DBResult:0) return 0;
	if (db_num_rows(res) > 0)
	{
		do
		{
			db_get_field(res, 0, f, sizeof f); g_LkId[n] = strval(f);
			db_get_field(res, 1, f, sizeof f); g_LkFac[n] = strval(f);
			db_get_field(res, 2, f, sizeof f); g_LkX[n] = floatstr(f);
			db_get_field(res, 3, f, sizeof f); g_LkY[n] = floatstr(f);
			db_get_field(res, 4, f, sizeof f); g_LkZ[n] = floatstr(f);
			db_get_field(res, 5, f, sizeof f); g_LkInt[n] = strval(f);
			db_get_field(res, 6, f, sizeof f); g_LkWorld[n] = strval(f);
			g_LkUsed[n] = 1;
			Locker_Show(n);
			n++;
		}
		while (n < LOCKER_MAX && db_next_row(res));
	}
	db_free_result(res);
	printf("[FACTIONS] %d vestiaire(s) charge(s).", n);
	return n;
}

// Slot du vestiaire situe a moins de "range" du point (ou -1)
stock Locker_AtPoint(Float:x, Float:y, Float:z, Float:range)
{
	for (new i = 0; i < LOCKER_MAX; i++)
	{
		if (!g_LkUsed[i]) continue;
		new Float:dx = g_LkX[i] - x;
		new Float:dy = g_LkY[i] - y;
		new Float:dz = g_LkZ[i] - z;
		if ((dx * dx + dy * dy + dz * dz) < (range * range)) return i;
	}
	return -1;
}

stock Locker_FindById(lid)
{
	for (new i = 0; i < LOCKER_MAX; i++)
	{
		if (g_LkUsed[i] && g_LkId[i] == lid) return i;
	}
	return -1;
}

// Slot du vestiaire a portee du joueur (meme interieur / monde), sinon -1
stock Locker_Find(playerid)
{
	new itr = GetPlayerInterior(playerid), vw = GetPlayerVirtualWorld(playerid);
	for (new i = 0; i < LOCKER_MAX; i++)
	{
		if (!g_LkUsed[i]) continue;
		if (g_LkInt[i] != itr || g_LkWorld[i] != vw) continue;
		if (IsPlayerInRangeOfPoint(playerid, LOCKER_RANGE, g_LkX[i], g_LkY[i], g_LkZ[i] + 1.0)) return i;
	}
	return -1;
}

// Cree un vestiaire (base + pickup + texte 3D). Retourne le slot, ou -1
stock Locker_Add(faction, Float:x, Float:y, Float:z, interior, world)
{
	if (g_FacDB == DB:0) return -1;
	new slot = -1;
	for (new i = 0; i < LOCKER_MAX; i++)
	{
		if (!g_LkUsed[i]) { slot = i; break; }
	}
	if (slot == -1) return -1;
	new query[220], f[12];
	format(query, sizeof query, "INSERT INTO lockers (faction, x, y, z, interior, world) VALUES (%d, '%.4f', '%.4f', '%.4f', %d, %d)", faction, x, y, z, interior, world);
	db_free_result(db_query(g_FacDB, query));
	new DBResult:res = db_query(g_FacDB, "SELECT MAX(id) FROM lockers");
	if (res == DBResult:0) return -1;
	db_get_field(res, 0, f, sizeof f);
	db_free_result(res);
	g_LkUsed[slot] = 1;
	g_LkId[slot] = strval(f);
	g_LkFac[slot] = faction;
	g_LkX[slot] = x;
	g_LkY[slot] = y;
	g_LkZ[slot] = z;
	g_LkInt[slot] = interior;
	g_LkWorld[slot] = world;
	Locker_Show(slot);
	return slot;
}

// Supprime un vestiaire par son id en base. Retourne 1 si trouve
stock Locker_Remove(lid)
{
	new slot = Locker_FindById(lid);
	if (slot == -1) return 0;
	new query[64];
	format(query, sizeof query, "DELETE FROM lockers WHERE id = %d", lid);
	db_free_result(db_query(g_FacDB, query));
	Locker_Hide(slot);
	for (new p = 0; p < MAX_PLAYERS; p++)
	{
		if (IsPlayerConnected(p) && g_LockerOpen[p] && Locker_Find(p) == -1) Locker_Close(p, 1);
	}
	return 1;
}

// ------------------------------------------------------------
//  Interaction (icone de main) + page du vestiaire
// ------------------------------------------------------------
// Appele par Interact_Key : 30 si un policier est a portee d'un vestiaire de police
stock Locker_InteractKey(playerid)
{
	if (g_LockerOpen[playerid]) return 0;
	if (Fac_Type(playerid) != FACTION_POLICE) return 0;
	new s = Locker_Find(playerid);
	if (s == -1 || g_LkFac[s] != Fac_Get(playerid)) return 0;
	return INTERACT_LOCKER * 10;
}

stock Locker_Send(playerid, dialogid, ok, const msg[])
{
	new json[420], fname[48], rname[32];
	new fac = Fac_Get(playerid);
	Fac_Name(fac, fname, sizeof fname);
	Fac_RankName(fac, g_FacRank[playerid], rname, sizeof rname);
	new uniform = Locker_InUniform(playerid);
	new female, belt = 1, vest = 1, hat = 0;
	if (uniform)
	{
		female = (g_ClothSkin[playerid] == LOCKER_SKIN_POLICE_F) ? 1 : 0;
		belt = g_ClothV[playerid][CLOTH_IDX_BELT];
		vest = g_ClothV[playerid][CLOTH_IDX_VEST];
		hat = g_ClothV[playerid][CLOTH_IDX_HAT];
	}
	else female = (g_ClothSkin[playerid] == CLOTH_SKIN_FEMALE) ? 1 : 0;
	format(json, sizeof json, "{\"fac\":%d,\"facName\":\"%s\",\"rank\":%d,\"rankName\":\"%s\",\"uniform\":%d,\"female\":%d,\"belt\":%d,\"vest\":%d,\"hat\":%d,\"ok\":%d,\"msg\":\"%s\"}",
		fac, fname, g_FacRank[playerid], rname, uniform, female, belt, vest, hat, ok, msg);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@locker", json, "OK", "");
}

stock Locker_Open(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (Fac_Type(playerid) != FACTION_POLICE)
	{
		SendClientMessage(playerid, LOCKER_COL_ERR, "Ce vestiaire est reserve aux membres de la police.");
		return 0;
	}
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT || Locker_Find(playerid) == -1 || g_LkFac[Locker_Find(playerid)] != Fac_Get(playerid))
	{
		SendClientMessage(playerid, LOCKER_COL_ERR, "Tu dois etre a pied, pres d'un vestiaire de ta faction.");
		return 0;
	}
	g_LockerOpen[playerid] = 1;
	Locker_Send(playerid, LOCKER_DIALOG_OPEN, 1, "");
	return 1;
}

// /lockeract <action> ... : chaque action re-verifie faction + proximite cote serveur
stock Locker_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new idx = 0, action[12];
	Bank_NextToken(params, idx, action, sizeof action);

	if (!strcmp(action, "close", true))
	{
		g_LockerOpen[playerid] = 0;
		return 1;
	}
	if (!strcmp(action, "refresh", true))
	{
		if (g_LockerOpen[playerid]) Locker_Send(playerid, LOCKER_DIALOG_UPDATE, 1, "");
		return 1;
	}

	new msg[96], ok = 0, now = GetTickCount();
	if (Fac_Type(playerid) != FACTION_POLICE) format(msg, sizeof msg, "Reserve aux membres de la police.");
	else if (Locker_Find(playerid) == -1 || g_LkFac[Locker_Find(playerid)] != Fac_Get(playerid)) format(msg, sizeof msg, "Tu es trop loin du vestiaire de ta faction.");
	else if (g_LockerLast[playerid] != 0 && now - g_LockerLast[playerid] < LOCKER_COOLDOWN_MS) format(msg, sizeof msg, "Doucement, patiente une seconde.");
	else if (!strcmp(action, "wear", true))
	{
		new tok[4], female, belt, vest, hat;
		Bank_NextToken(params, idx, tok, sizeof tok);
		female = (tok[0] == '1') ? 1 : 0;
		Bank_NextToken(params, idx, tok, sizeof tok);
		belt = (tok[0] == '1') ? 1 : 0;
		Bank_NextToken(params, idx, tok, sizeof tok);
		vest = (tok[0] == '1') ? 1 : 0;
		Bank_NextToken(params, idx, tok, sizeof tok);
		hat = (tok[0] == '1') ? 1 : 0;
		g_LockerLast[playerid] = (now == 0 ? 1 : now);
		Locker_Wear(playerid, female, belt, vest, hat);
		format(msg, sizeof msg, "Tenue de service enfilee.");
		ok = 1;
	}
	else if (!strcmp(action, "civil", true))
	{
		if (!Locker_InUniform(playerid)) format(msg, sizeof msg, "Tu portes deja ta tenue civile.");
		else
		{
			g_LockerLast[playerid] = (now == 0 ? 1 : now);
			Locker_RestoreCivil(playerid);
			format(msg, sizeof msg, "Tenue civile remise.");
			ok = 1;
		}
	}
	else format(msg, sizeof msg, "Action inconnue.");

	if (g_LockerOpen[playerid]) Locker_Send(playerid, LOCKER_DIALOG_UPDATE, ok, msg);
	else SendClientMessage(playerid, (ok ? LOCKER_COL_OK : LOCKER_COL_ERR), msg);
	return 1;
}

stock Locker_OnInit()
{
	Fac_InitDB();
	Locker_LoadAll();
	return 1;
}

stock Locker_OnExit()
{
	if (g_FacDB != DB:0) db_close(g_FacDB);
	return 1;
}

stock Locker_OnConnect(playerid)
{
	g_FacLoaded[playerid] = 0;
	g_FacMember[playerid] = FACTION_NONE;
	g_FacRank[playerid] = 1;
	g_LockerOpen[playerid] = 0;
	g_LockerLast[playerid] = 0;
	return 1;
}

stock Locker_OnDisconnect(playerid)
{
	g_FacLoaded[playerid] = 0;
	g_FacMember[playerid] = FACTION_NONE;
	g_FacRank[playerid] = 1;
	g_LockerOpen[playerid] = 0;
	return 1;
}

// Retourne 1 si la commande a ete geree
stock Locker_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/lockeract ", true, 11))
	{
		Locker_Action(playerid, cmdtext[11]);
		return 1;
	}
	if (!strcmp(cmdtext, "/vestiaire", true))
	{
		Locker_Open(playerid);
		return 1;
	}
	return 0;
}

// ============================================================
//  ADMINISTRATION
//  Relie a la page de l'application : assets/admin/index.html
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9540/9541/9542, caption "@admin", JSON)
//     9540 ouvrir / 9541 mise a jour
//        {"lvl":3,"role":"Developpeur","me":0,"count":2,
//         "players":[{"id":0,"n":"Nom","h":100,"a":0,"p":30,"l":3}],
//         "ok":1,"msg":"..."}
//     9542 fermer {}
//  client -> serveur : commande de chat cachee
//     /adminact <action> <id> <texte...>      ("0" si l'action est globale)
//  Commande : /adminpanel (ouvre le panneau, reserve au staff)
//  Niveaux  : 1 Admin, 2 Rcon, 3 Developpeur
//  ADMIN_OWNER_NAME est Developpeur en permanence : tous les droits.
//  Le niveau n'est donne qu'APRES la connexion par mot de passe
//  (g_AuthLogged) : cree le compte Anzo_Smith avant d'ouvrir le serveur !
//  Donnees : SQLite  scriptfiles/crestwood_admins.db
// ============================================================

#define ADMIN_DIALOG_OPEN     9540
#define ADMIN_DIALOG_UPDATE   9541
#define ADMIN_DIALOG_CLOSE    9542

#define ADMIN_LVL_ADMIN       1
#define ADMIN_LVL_RCON        2
#define ADMIN_LVL_DEV         3

#define ADMIN_OWNER_NAME      "Anzo_Smith"
#define ADMIN_MAX_LIST        40          // joueurs listes dans le panneau (limite de taille du dialogue)

#define ADMIN_COL_INFO        0x33CCFFFF
#define ADMIN_COL_OK          0x33CC33FF
#define ADMIN_COL_ERR         0xFF4444FF
#define ADMIN_COL_ANN         0xFFCC33FF

new DB:g_AdminDB;
new g_AdminLevel[MAX_PLAYERS];
new g_AdminLoaded[MAX_PLAYERS];
new g_AdminOpen[MAX_PLAYERS];
new g_AdmMuted[MAX_PLAYERS];
new g_AdmWarns[MAX_PLAYERS];
new g_AdmSpec[MAX_PLAYERS];            // 1 observe, 2 position a restaurer au respawn
new Float:g_AdmSpecPos[MAX_PLAYERS][3];
new g_AdmSpecInt[MAX_PLAYERS];
new g_AdmSpecWorld[MAX_PLAYERS];
#define ADMIN_JSON_PLAYERS_MAX  2500      // taille max du JSON apres la liste des joueurs
#define ADMIN_JSON_LOCKERS_MAX  3500      // idem apres la liste des vestiaires (dialogue SA-MP : 4096 max)

new g_AdminJson[4000];
#define STAFF_CHAT_LINES      10
new g_StaffChat[STAFF_CHAT_LINES][112];   // derniers messages du chat staff (panneau admin)
new g_StaffChatN;

forward Admin_DelayedKick(playerid, ban, const reason[]);

stock Admin_InitDB()
{
	g_AdminDB = db_open("crestwood_admins.db");
	if (g_AdminDB == DB:0)
	{
		print("[ADMIN] ERREUR : impossible d'ouvrir crestwood_admins.db");
		return 0;
	}
	db_free_result(db_query(g_AdminDB, "CREATE TABLE IF NOT EXISTS admins (name TEXT PRIMARY KEY COLLATE NOCASE, level INTEGER NOT NULL DEFAULT 0)"));
	print("[ADMIN] Base admin prete.");
	return 1;
}

stock Admin_RoleName(level, out[], outsize)
{
	if (level >= ADMIN_LVL_DEV) format(out, outsize, "Developpeur");
	else if (level == ADMIN_LVL_RCON) format(out, outsize, "Rcon");
	else if (level == ADMIN_LVL_ADMIN) format(out, outsize, "Admin");
	else format(out, outsize, "Joueur");
	return 1;
}

// Remplace guillemets, antislash, % et caracteres de controle (texte envoye dans du JSON / du chat)
stock Admin_Clean(const src[], out[], outsize)
{
	new j = 0;
	for (new i = 0; src[i] != 0 && j < outsize - 1; i++)
	{
		new c = src[i];
		if (c < 32 || c == '"' || c == '\\' || c == '%') c = ' ';
		out[j] = c;
		j++;
	}
	out[j] = 0;
	return j;
}

// 1 si le joueur est le proprietaire (connecte avec mot de passe)
stock Admin_IsOwner(playerid)
{
	if (playerid < 0 || playerid >= MAX_PLAYERS || !IsPlayerConnected(playerid)) return 0;
	if (!g_AuthLogged[playerid]) return 0;
	new name[MAX_PLAYER_NAME + 1];
	GetPlayerName(playerid, name, sizeof name);
	return (!strcmp(name, ADMIN_OWNER_NAME, true)) ? 1 : 0;
}

// Niveau staff du joueur : 0 tant qu'il n'est pas connecte
stock Admin_Level(playerid)
{
	if (playerid < 0 || playerid >= MAX_PLAYERS || !IsPlayerConnected(playerid)) return 0;
	if (!g_AuthLogged[playerid]) return 0;
	if (Admin_IsOwner(playerid)) return ADMIN_LVL_DEV;
	if (!g_AdminLoaded[playerid])
	{
		g_AdminLoaded[playerid] = 1;
		g_AdminLevel[playerid] = 0;
		if (g_AdminDB != DB:0)
		{
			new name[MAX_PLAYER_NAME + 1], query[128], f[12];
			GetPlayerName(playerid, name, sizeof name);
			format(query, sizeof query, "SELECT level FROM admins WHERE name = '%s' LIMIT 1", name);
			new DBResult:res = db_query(g_AdminDB, query);
			if (db_num_rows(res) > 0)
			{
				db_get_field(res, 0, f, sizeof f);
				g_AdminLevel[playerid] = strval(f);
			}
			db_free_result(res);
			if (g_AdminLevel[playerid] < 0 || g_AdminLevel[playerid] > ADMIN_LVL_DEV) g_AdminLevel[playerid] = 0;
		}
	}
	return g_AdminLevel[playerid];
}

stock Admin_Send(playerid, dialogid, ok, const msg[])
{
	new part[128], name[MAX_PLAYER_NAME + 1], role[16], safe[160];
	new lvl = Admin_Level(playerid), listed = 0, total = 0;
	Admin_RoleName(lvl, role, sizeof role);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i)) total++;
	}
	format(g_AdminJson, sizeof g_AdminJson, "{\"lvl\":%d,\"role\":\"%s\",\"me\":%d,\"count\":%d,\"players\":[", lvl, role, playerid, total);
	for (new i = 0; i < MAX_PLAYERS && listed < ADMIN_MAX_LIST; i++)
	{
		if (!IsPlayerConnected(i)) continue;
		new Float:hp, Float:ar;
		GetPlayerHealth(i, hp);
		GetPlayerArmour(i, ar);
		GetPlayerName(i, name, sizeof name);
		format(part, sizeof part, "%s{\"id\":%d,\"n\":\"%s\",\"h\":%d,\"a\":%d,\"p\":%d,\"l\":%d,\"f\":%d,\"r\":%d}", (listed > 0 ? (",") : ("")), i, name, floatround(hp), floatround(ar), GetPlayerPing(i), Admin_Level(i), Fac_Get(i), g_FacRank[i]);
		if (strlen(g_AdminJson) + strlen(part) > ADMIN_JSON_PLAYERS_MAX) break;   // dialogue plein : on s'arrete proprement
		strcat(g_AdminJson, part, sizeof g_AdminJson);
		listed++;
	}
	strcat(g_AdminJson, "],\"lockers\":[", sizeof g_AdminJson);
	new shown = 0;
	for (new s = 0; s < LOCKER_MAX; s++)
	{
		if (!g_LkUsed[s]) continue;
		format(part, sizeof part, "%s{\"i\":%d,\"f\":%d,\"x\":%d,\"y\":%d,\"z\":%d}", (shown > 0 ? (",") : ("")), g_LkId[s], g_LkFac[s], floatround(g_LkX[s]), floatround(g_LkY[s]), floatround(g_LkZ[s]));
		if (strlen(g_AdminJson) + strlen(part) > ADMIN_JSON_LOCKERS_MAX) break;
		strcat(g_AdminJson, part, sizeof g_AdminJson);
		shown++;
	}
	strcat(g_AdminJson, "],\"chat\":[", sizeof g_AdminJson);
	Staff_AppendChat(g_AdminJson, sizeof g_AdminJson, 3880);
	Admin_Clean(msg, safe, sizeof safe);
	format(part, sizeof part, "],\"ok\":%d,\"msg\":\"", ok);
	strcat(g_AdminJson, part, sizeof g_AdminJson);
	strcat(g_AdminJson, safe, sizeof g_AdminJson);
	strcat(g_AdminJson, "\"}", sizeof g_AdminJson);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@admin", g_AdminJson, "OK", "");
}

stock Admin_Open(playerid)
{
	if (Admin_Level(playerid) < ADMIN_LVL_ADMIN)
	{
		SendClientMessage(playerid, ADMIN_COL_ERR, "Tu n'as pas acces au panneau admin.");
		return 0;
	}
	g_AdminOpen[playerid] = 1;
	return Admin_Send(playerid, ADMIN_DIALOG_OPEN, 1, "");
}

stock Admin_Close(playerid, notifyClient)
{
	g_AdminOpen[playerid] = 0;
	if (notifyClient) ShowPlayerDialog(playerid, ADMIN_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@admin", "{}", "OK", "");
	return 1;
}

// Identifiant de joueur valide (chiffres uniquement) ou INVALID_PLAYER_ID
stock Admin_Target(const tok[])
{
	if (tok[0] == 0 || strlen(tok) > 4) return INVALID_PLAYER_ID;
	for (new i = 0; tok[i] != 0; i++)
	{
		if (tok[i] < '0' || tok[i] > '9') return INVALID_PLAYER_ID;
	}
	new t = strval(tok);
	if (t < 0 || t >= MAX_PLAYERS || !IsPlayerConnected(t)) return INVALID_PLAYER_ID;
	return t;
}

// Actions "punitives" : pas sur soi, jamais sur le proprietaire, et niveau strictement superieur
// (le proprietaire peut agir sur tous les autres membres du staff).
stock Admin_CanPunish(playerid, target, msg[], msgsize)
{
	if (target == playerid)
	{
		format(msg, msgsize, "Tu ne peux pas faire ca sur toi-meme.");
		return 0;
	}
	if (Admin_IsOwner(target))
	{
		format(msg, msgsize, "Ce joueur est intouchable.");
		return 0;
	}
	if (Admin_IsOwner(playerid)) return 1;
	if (Admin_Level(target) >= Admin_Level(playerid))
	{
		format(msg, msgsize, "Ce joueur a un niveau egal ou superieur au tien.");
		return 0;
	}
	return 1;
}

stock Admin_Teleport(who, Float:x, Float:y, Float:z, interior, world)
{
	SetPlayerInterior(who, interior);
	SetPlayerVirtualWorld(who, world);
	if (IsPlayerInAnyVehicle(who) && GetPlayerVehicleSeat(who) == 0)
	{
		new veh = GetPlayerVehicleID(who);
		SetVehiclePos(veh, x, y, z + 0.5);
		LinkVehicleToInterior(veh, interior);
		SetVehicleVirtualWorld(veh, world);
	}
	else SetPlayerPos(who, x, y, z + 0.5);
	return 1;
}

public Admin_DelayedKick(playerid, ban, const reason[])
{
	if (!IsPlayerConnected(playerid)) return 0;
	if (ban) BanEx(playerid, reason);
	else Kick(playerid);
	return 1;
}

// Traite /adminact <action> <id> <texte...> ; chaque action verifie le niveau cote serveur
stock Admin_Action(playerid, const params[])
{
	new lvl = Admin_Level(playerid);
	if (lvl < ADMIN_LVL_ADMIN)
	{
		SendClientMessage(playerid, ADMIN_COL_ERR, "Tu n'as pas acces au panneau admin.");
		return 0;
	}

	new idx = 0, action[16], tid[12], raw[128], arg[128], msg[144], ok = 0;
	new name[MAX_PLAYER_NAME + 1], tname[MAX_PLAYER_NAME + 1], line[190];
	Bank_NextToken(params, idx, action, sizeof action);

	if (!strcmp(action, "close", true))
	{
		g_AdminOpen[playerid] = 0;
		return 1;
	}
	if (!strcmp(action, "refresh", true))
	{
		Admin_Send(playerid, ADMIN_DIALOG_UPDATE, 1, "");
		return 1;
	}
	// Reports (onglet Reports du panneau) : reponse dans un dialogue a part (9643)
	if (Rep_AdminAction(playerid, action, params[idx])) return 1;

	Bank_NextToken(params, idx, tid, sizeof tid);
	while (params[idx] == ' ') idx++;
	format(raw, sizeof raw, "%s", params[idx]);
	Admin_Clean(raw, arg, sizeof arg);
	GetPlayerName(playerid, name, sizeof name);

	new target = Admin_Target(tid);
	format(msg, sizeof msg, "Action inconnue.");

	// ---------------- Niveau 1 : Admin ----------------
	if (!strcmp(action, "announce", true))
	{
		if (!arg[0]) format(msg, sizeof msg, "Ecris un message.");
		else
		{
			format(line, sizeof line, "[ANNONCE] %s : %s", name, arg);
			SendClientMessageToAll(ADMIN_COL_ANN, line);
			format(msg, sizeof msg, "Annonce envoyee.");
			ok = 1;
		}
	}
	else if (!strcmp(action, "heal", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			SetPlayerHealth(target, 100.0);
			SetPlayerArmour(target, 100.0);
			GetPlayerName(target, tname, sizeof tname);
			if (target != playerid) SendClientMessage(target, ADMIN_COL_OK, "Un membre du staff t'a soigne.");
			format(msg, sizeof msg, "%s soigne (vie + gilet).", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "goto", true))
	{
		if (target == INVALID_PLAYER_ID || target == playerid) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			new Float:x, Float:y, Float:z;
			GetPlayerPos(target, x, y, z);
			Admin_Teleport(playerid, x + 1.0, y, z, GetPlayerInterior(target), GetPlayerVirtualWorld(target));
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "Teleporte vers %s.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "bring", true))
	{
		if (target == INVALID_PLAYER_ID || target == playerid) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			new Float:x, Float:y, Float:z;
			GetPlayerPos(playerid, x, y, z);
			Admin_Teleport(target, x + 1.0, y, z, GetPlayerInterior(playerid), GetPlayerVirtualWorld(playerid));
			GetPlayerName(target, tname, sizeof tname);
			SendClientMessage(target, ADMIN_COL_INFO, "Un membre du staff t'a teleporte.");
			format(msg, sizeof msg, "%s amene vers toi.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "freeze", true) || !strcmp(action, "unfreeze", true))
	{
		new freeze = (!strcmp(action, "freeze", true)) ? 1 : 0;
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (freeze && !Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			TogglePlayerControllable(target, freeze ? 0 : 1);
			GetPlayerName(target, tname, sizeof tname);
			SendClientMessage(target, (freeze ? ADMIN_COL_ERR : ADMIN_COL_OK), (freeze ? ("Tu as ete gele par le staff.") : ("Tu as ete degele.")));
			format(msg, sizeof msg, "%s %s.", tname, (freeze ? ("gele") : ("degele")));
			ok = 1;
		}
	}
	else if (!strcmp(action, "kick", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			if (!arg[0]) format(arg, sizeof arg, "Aucune raison");
			GetPlayerName(target, tname, sizeof tname);
			format(line, sizeof line, "[ADMIN] %s a ete expulse par %s (%s).", tname, name, arg);
			SendClientMessageToAll(ADMIN_COL_ERR, line);
			SetTimerEx("Admin_DelayedKick", 500, false, "iis", target, 0, arg);
			format(msg, sizeof msg, "%s expulse.", tname);
			ok = 1;
		}
	}

	// ---------------- Niveau 2 : Rcon ----------------
	else if (!strcmp(action, "ban", true))
	{
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			if (!arg[0]) format(arg, sizeof arg, "Aucune raison");
			GetPlayerName(target, tname, sizeof tname);
			format(line, sizeof line, "[ADMIN] %s a ete banni par %s (%s).", tname, name, arg);
			SendClientMessageToAll(ADMIN_COL_ERR, line);
			SetTimerEx("Admin_DelayedKick", 500, false, "iis", target, 1, arg);
			format(msg, sizeof msg, "%s banni.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "vehicle", true))
	{
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else
		{
			new model = Veh_FindModel(arg);
			if (model == 0 || Veh_IsBlocked(model)) format(msg, sizeof msg, "Vehicule introuvable ou interdit.");
			else if (Veh_Spawn(playerid, model, random(126), random(126)))
			{
				format(msg, sizeof msg, "Vehicule %d cree.", model);
				ok = 1;
			}
			else format(msg, sizeof msg, "Creation impossible.");
		}
	}
	else if (!strcmp(action, "weather", true))
	{
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (!arg[0] || strval(arg) < 0 || strval(arg) > 45) format(msg, sizeof msg, "Meteo : 0 a 45.");
		else
		{
			SetWeather(strval(arg));
			format(msg, sizeof msg, "Meteo %d appliquee.", strval(arg));
			ok = 1;
		}
	}
	else if (!strcmp(action, "time", true))
	{
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (!arg[0] || strval(arg) < 0 || strval(arg) > 23) format(msg, sizeof msg, "Heure : 0 a 23.");
		else
		{
			SetWorldTime(strval(arg));
			format(msg, sizeof msg, "Heure reglee sur %dh.", strval(arg));
			ok = 1;
		}
	}

	// ---------------- Niveau 3 : Developpeur ----------------
	else if (!strcmp(action, "givemoney", true))
	{
		new amount = strval(arg);
		if (lvl < ADMIN_LVL_DEV) format(msg, sizeof msg, "Reserve aux Developpeurs.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (amount == 0 || amount > BANK_MAX_AMOUNT || amount < -BANK_MAX_AMOUNT) format(msg, sizeof msg, "Montant invalide.");
		else if (amount > 0 && GetPlayerMoney(target) > BANK_MAX_MONEY - amount) format(msg, sizeof msg, "Ce joueur ne peut pas porter autant.");
		else if (amount < 0 && GetPlayerMoney(target) + amount < 0) format(msg, sizeof msg, "Ce joueur n'a pas assez d'argent liquide.");
		else
		{
			GivePlayerMoney(target, amount);
			Bank_SavePlayer(target);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%d donne a %s (liquide).", amount, tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "setadmin", true))
	{
		new newLevel = strval(arg);
		if (lvl < ADMIN_LVL_DEV) format(msg, sizeof msg, "Reserve aux Developpeurs.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!arg[0] || newLevel < 0 || newLevel > ADMIN_LVL_DEV) format(msg, sizeof msg, "Niveau : 0 a 3.");
		else if (target == playerid) format(msg, sizeof msg, "Tu ne peux pas modifier ton propre niveau.");
		else if (Admin_IsOwner(target)) format(msg, sizeof msg, "Ce joueur est intouchable.");
		else if (!g_AuthLogged[target]) format(msg, sizeof msg, "Ce joueur n'est pas encore connecte.");
		else if ((newLevel == ADMIN_LVL_DEV || Admin_Level(target) == ADMIN_LVL_DEV) && !Admin_IsOwner(playerid)) format(msg, sizeof msg, "Seul le proprietaire gere les Developpeurs.");
		else if (g_AdminDB == DB:0) format(msg, sizeof msg, "Base admin indisponible.");
		else
		{
			new query[128], role[16];
			GetPlayerName(target, tname, sizeof tname);
			if (newLevel == 0) format(query, sizeof query, "DELETE FROM admins WHERE name = '%s'", tname);
			else format(query, sizeof query, "INSERT OR REPLACE INTO admins (name, level) VALUES ('%s', %d)", tname, newLevel);
			db_free_result(db_query(g_AdminDB, query));
			g_AdminLoaded[target] = 1;
			g_AdminLevel[target] = newLevel;
			Admin_RoleName(newLevel, role, sizeof role);
			format(line, sizeof line, "Ton role staff est maintenant : %s.", role);
			SendClientMessage(target, ADMIN_COL_OK, line);
			format(msg, sizeof msg, "%s : role %s.", tname, role);
			ok = 1;
		}
	}
	else if (!strcmp(action, "gmx", true))
	{
		if (lvl < ADMIN_LVL_DEV) format(msg, sizeof msg, "Reserve aux Developpeurs.");
		else
		{
			SendClientMessageToAll(ADMIN_COL_ERR, "[ADMIN] Redemarrage du serveur dans 3 secondes...");
			SendRconCommand("gmx");
			format(msg, sizeof msg, "Redemarrage lance.");
			ok = 1;
		}
	}

	// ---------------- Factions et vestiaires (niveau FACTION_LVL_MANAGE) ----------------
	else if (!strcmp(action, "setfaction", true))
	{
		new ftok[8], rtok[8], fidx = 0, fac, rank, fname[48], rname[32];
		Bank_NextToken(arg, fidx, ftok, sizeof ftok);
		Bank_NextToken(arg, fidx, rtok, sizeof rtok);
		fac = strval(ftok);
		if (lvl < FACTION_LVL_MANAGE) format(msg, sizeof msg, "Niveau staff insuffisant.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!ftok[0] || fac < 0 || (fac != FACTION_NONE && !Fac_Exists(fac))) format(msg, sizeof msg, "Faction invalide.");
		else if (!g_AuthLogged[target]) format(msg, sizeof msg, "Ce joueur n'est pas encore connecte.");
		else if (Admin_IsOwner(target) && !Admin_IsOwner(playerid)) format(msg, sizeof msg, "Ce joueur est intouchable.");
		else if (g_FacDB == DB:0) format(msg, sizeof msg, "Base factions indisponible.");
		else
		{
			if (rtok[0]) rank = strval(rtok);
			else if (Fac_Get(target) == fac) rank = g_FacRank[target];
			else rank = 1;
			if (rank < 1) rank = 1;
			if (rank > Fac_RankCount(fac)) rank = Fac_RankCount(fac);
			Fac_Set(target, fac, rank);
			GetPlayerName(target, tname, sizeof tname);
			Fac_Name(fac, fname, sizeof fname);
			Fac_RankName(fac, rank, rname, sizeof rname);
			if (fac == FACTION_NONE)
			{
				SendClientMessage(target, ADMIN_COL_INFO, "Tu ne fais plus partie d'une faction.");
				format(msg, sizeof msg, "%s : retire de sa faction.", tname);
			}
			else
			{
				format(line, sizeof line, "Un membre du staff t'a affecte : %s - %s. Va a un vestiaire pour te changer.", fname, rname);
				SendClientMessage(target, ADMIN_COL_OK, line);
				format(msg, sizeof msg, "%s : %s (%s).", tname, fname, rname);
			}
			ok = 1;
		}
	}
	else if (!strcmp(action, "setrank", true))
	{
		new rank = strval(arg), rname[32], sfac = Fac_Get(target);
		if (lvl < FACTION_LVL_MANAGE) format(msg, sizeof msg, "Niveau staff insuffisant.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (sfac == FACTION_NONE) format(msg, sizeof msg, "Ce joueur n'est dans aucune faction.");
		else if (!arg[0] || rank < 1 || rank > Fac_RankCount(sfac)) format(msg, sizeof msg, "Grade : 1 a %d.", Fac_RankCount(sfac));
		else if (Admin_IsOwner(target) && !Admin_IsOwner(playerid)) format(msg, sizeof msg, "Ce joueur est intouchable.");
		else
		{
			Fac_Set(target, sfac, rank);
			GetPlayerName(target, tname, sizeof tname);
			Fac_RankName(sfac, rank, rname, sizeof rname);
			format(line, sizeof line, "Ton grade de faction est maintenant : %s.", rname);
			SendClientMessage(target, ADMIN_COL_OK, line);
			format(msg, sizeof msg, "%s : grade %s.", tname, rname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "lockeradd", true))
	{
		new fac = (arg[0] ? strval(arg) : FACTION_POLICE);
		if (lvl < FACTION_LVL_MANAGE) format(msg, sizeof msg, "Niveau staff insuffisant.");
		else if (!Fac_Exists(fac)) format(msg, sizeof msg, "Faction invalide.");
		else if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) format(msg, sizeof msg, "Descends de ton vehicule pour placer un vestiaire.");
		else
		{
			new Float:lx, Float:ly, Float:lz;
			GetPlayerPos(playerid, lx, ly, lz);
			lz -= 1.0;   // au sol
			if (Locker_AtPoint(lx, ly, lz, 3.0) != -1) format(msg, sizeof msg, "Il y a deja un vestiaire ici.");
			else
			{
				new slot = Locker_Add(fac, lx, ly, lz, GetPlayerInterior(playerid), GetPlayerVirtualWorld(playerid));
				if (slot == -1) format(msg, sizeof msg, "Impossible (limite de %d vestiaires ou base indisponible).", LOCKER_MAX);
				else
				{
					format(msg, sizeof msg, "Vestiaire #%d cree a ta position.", g_LkId[slot]);
					ok = 1;
				}
			}
		}
	}
	else if (!strcmp(action, "lockerdel", true))
	{
		new lid = strval(tid);
		if (lvl < FACTION_LVL_MANAGE) format(msg, sizeof msg, "Niveau staff insuffisant.");
		else if (!Locker_Remove(lid)) format(msg, sizeof msg, "Vestiaire introuvable.");
		else
		{
			format(msg, sizeof msg, "Vestiaire #%d supprime.", lid);
			ok = 1;
		}
	}
	else if (!strcmp(action, "lockergoto", true))
	{
		new lid = strval(tid), slot = Locker_FindById(lid);
		if (lvl < FACTION_LVL_MANAGE) format(msg, sizeof msg, "Niveau staff insuffisant.");
		else if (slot == -1) format(msg, sizeof msg, "Vestiaire introuvable.");
		else
		{
			Admin_Teleport(playerid, g_LkX[slot], g_LkY[slot], g_LkZ[slot] + 1.0, g_LkInt[slot], g_LkWorld[slot]);
			format(msg, sizeof msg, "Teleporte au vestiaire #%d.", lid);
			ok = 1;
		}
	}

	// ---------------- Commandes du staff depuis le panneau ----------------
	else if (!strcmp(action, "staffchat", true))
	{
		if (!raw[0]) format(msg, sizeof msg, "Ecris un message.");
		else { Staff_Chat(playerid, raw); format(msg, sizeof msg, ""); ok = 1; }
	}
	else if (!strcmp(action, "makeadmin", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else ok = Staff_SetLevel(playerid, target, strval(arg), msg, sizeof msg);
	}
	else if (!strcmp(action, "tplace", true) || !strcmp(action, "setentree", true) || !strcmp(action, "setprison", true)
		|| !strcmp(action, "prisonexit", true) || !strcmp(action, "createfac", true) || !strcmp(action, "removefac", true) || !strcmp(action, "cmd", true))
	{
		new cmd[144];
		if (!strcmp(action, "tplace", true)) format(cmd, sizeof cmd, "/tplieu %d", strval(tid));
		else if (!strcmp(action, "setentree", true)) format(cmd, sizeof cmd, "/setentree %d", strval(tid));
		else if (!strcmp(action, "setprison", true)) format(cmd, sizeof cmd, "/setprison");
		else if (!strcmp(action, "prisonexit", true)) format(cmd, sizeof cmd, "/setprisonexit");
		else if (!strcmp(action, "createfac", true)) format(cmd, sizeof cmd, "/createfaction %s", arg);
		else if (!strcmp(action, "removefac", true)) format(cmd, sizeof cmd, "/removefaction %d", strval(tid));
		else format(cmd, sizeof cmd, "%s", raw);
		if (cmd[0] != '/') format(msg, sizeof msg, "Une commande commence par /.");
		else if (!strcmp(cmd, "/adminact", true, 9)) format(msg, sizeof msg, "Commande interdite ici.");
		else
		{
			OnPlayerCommandText(playerid, cmd);
			format(msg, sizeof msg, "Commande executee : %s (resultat dans le chat).", cmd);
			ok = 1;
		}
	}

	// ---------------- Actions supplementaires (niveau 1 : Admin) ----------------
	else if (!strcmp(action, "slap", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			new Float:x, Float:y, Float:z, Float:hp;
			GetPlayerPos(target, x, y, z);
			SetPlayerPos(target, x, y, z + 5.0);
			GetPlayerHealth(target, hp);
			SetPlayerHealth(target, (hp > 10.0) ? (hp - 5.0) : hp);
			PlayerPlaySound(target, 1130, x, y, z);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%s a recu une claque.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "mute", true) || !strcmp(action, "unmute", true))
	{
		new mute = !strcmp(action, "mute", true);
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (mute && !Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			g_AdmMuted[target] = mute;
			GetPlayerName(target, tname, sizeof tname);
			SendClientMessage(target, mute ? ADMIN_COL_ERR : ADMIN_COL_OK, mute ? ("Le staff t'a rendu muet.") : ("Tu peux de nouveau parler."));
			format(msg, sizeof msg, "%s %s.", tname, mute ? ("rendu muet") : ("peut reparler"));
			ok = 1;
		}
	}
	else if (!strcmp(action, "warn", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			if (!arg[0]) format(arg, sizeof arg, "Comportement");
			g_AdmWarns[target]++;
			GetPlayerName(target, tname, sizeof tname);
			format(line, sizeof line, "[ADMIN] %s a recu un avertissement (%d/3) de %s : %s", tname, g_AdmWarns[target], name, arg);
			SendClientMessageToAll(ADMIN_COL_ANN, line);
			if (g_AdmWarns[target] >= 3)
			{
				g_AdmWarns[target] = 0;
				SetTimerEx("Admin_DelayedKick", 500, false, "iis", target, 0, "3 avertissements");
				format(msg, sizeof msg, "%s : 3e avertissement, expulse.", tname);
			}
			else format(msg, sizeof msg, "%s averti (%d/3).", tname, g_AdmWarns[target]);
			ok = 1;
		}
	}
	else if (!strcmp(action, "jail", true))
	{
		new minutes = arg[0] ? strval(arg) : 10;
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else if (minutes < 1 || minutes > 60) format(msg, sizeof msg, "Duree : 1 a 60 minutes.");
		else
		{
			Pol_Jail(target, minutes);
			GetPlayerName(target, tname, sizeof tname);
			format(line, sizeof line, "[ADMIN] %s est envoye en prison %d min par %s.", tname, minutes, name);
			SendClientMessageToAll(ADMIN_COL_ERR, line);
			format(msg, sizeof msg, "%s en prison (%d min).", tname, minutes);
			ok = 1;
		}
	}
	else if (!strcmp(action, "unjail", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			Pol_Release(target);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%s libere.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "sethp", true) || !strcmp(action, "armour", true))
	{
		new v = strval(arg), hp = !strcmp(action, "sethp", true);
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!arg[0] || v < 0 || v > 100) format(msg, sizeof msg, "Valeur : 0 a 100.");
		else
		{
			if (hp) SetPlayerHealth(target, float(v)); else SetPlayerArmour(target, float(v));
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%s : %s %d.", tname, hp ? ("vie") : ("gilet"), v);
			ok = 1;
		}
	}
	else if (!strcmp(action, "disarm", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!Admin_CanPunish(playerid, target, msg, sizeof msg)) { }
		else
		{
			ResetPlayerWeapons(target);
			GetPlayerName(target, tname, sizeof tname);
			SendClientMessage(target, ADMIN_COL_INFO, "Le staff t'a retire tes armes.");
			format(msg, sizeof msg, "%s desarme.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "respawn", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			SpawnPlayer(target);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%s respawn.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "fixveh", true))
	{
		new v = (target == INVALID_PLAYER_ID) ? 0 : GetPlayerVehicleID(target);
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!v) format(msg, sizeof msg, "Ce joueur n'est pas dans un vehicule.");
		else
		{
			RepairVehicle(v);
			SetVehicleHealth(v, 1000.0);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "Vehicule de %s repare.", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "spec", true))
	{
		if (target == INVALID_PLAYER_ID || target == playerid) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			if (!g_AdmSpec[playerid])
			{
				GetPlayerPos(playerid, g_AdmSpecPos[playerid][0], g_AdmSpecPos[playerid][1], g_AdmSpecPos[playerid][2]);
				g_AdmSpecInt[playerid] = GetPlayerInterior(playerid);
				g_AdmSpecWorld[playerid] = GetPlayerVirtualWorld(playerid);
			}
			g_AdmSpec[playerid] = 1;
			TogglePlayerSpectating(playerid, 1);
			SetPlayerInterior(playerid, GetPlayerInterior(target));
			SetPlayerVirtualWorld(playerid, GetPlayerVirtualWorld(target));
			if (IsPlayerInAnyVehicle(target)) PlayerSpectateVehicle(playerid, GetPlayerVehicleID(target));
			else PlayerSpectatePlayer(playerid, target);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "Tu observes %s (Arreter l'observation pour revenir).", tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "specoff", true))
	{
		if (!g_AdmSpec[playerid]) format(msg, sizeof msg, "Tu n'observes personne.");
		else
		{
			g_AdmSpec[playerid] = 2;   // position restauree au respawn
			TogglePlayerSpectating(playerid, 0);
			format(msg, sizeof msg, "Observation terminee.");
			ok = 1;
		}
	}
	else if (!strcmp(action, "getinfo", true))
	{
		if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else
		{
			new Float:hp, Float:ar, ip[20];
			GetPlayerHealth(target, hp);
			GetPlayerArmour(target, ar);
			GetPlayerIp(target, ip, sizeof ip);
			GetPlayerName(target, tname, sizeof tname);
			if (lvl >= ADMIN_LVL_RCON)
				format(msg, sizeof msg, "%s | IP %s | ping %d | vie %.0f | gilet %.0f | liquide %d | banque %d | avert. %d", tname, ip, GetPlayerPing(target), hp, ar, GetPlayerMoney(target), g_BankBalance[target], g_AdmWarns[target]);
			else
				format(msg, sizeof msg, "%s | ping %d | vie %.0f | gilet %.0f | liquide %d | avert. %d", tname, GetPlayerPing(target), hp, ar, GetPlayerMoney(target), g_AdmWarns[target]);
			SendClientMessage(playerid, ADMIN_COL_INFO, msg);
			ok = 1;
		}
	}
	else if (!strcmp(action, "healall", true))
	{
		for (new i = 0; i < MAX_PLAYERS; i++) if (IsPlayerConnected(i)) { SetPlayerHealth(i, 100.0); SetPlayerArmour(i, 100.0); }
		format(line, sizeof line, "[ADMIN] %s a soigne tout le monde.", name);
		SendClientMessageToAll(ADMIN_COL_ANN, line);
		format(msg, sizeof msg, "Tout le monde est soigne.");
		ok = 1;
	}
	else if (!strcmp(action, "clearchat", true))
	{
		for (new i = 0; i < 30; i++) SendClientMessageToAll(-1, " ");
		format(line, sizeof line, "[ADMIN] Chat efface par %s.", name);
		SendClientMessageToAll(ADMIN_COL_ANN, line);
		format(msg, sizeof msg, "Chat efface.");
		ok = 1;
	}

	// ---------------- Actions supplementaires (niveau 2 : Rcon) ----------------
	else if (!strcmp(action, "givegun", true))
	{
		new wtok[8], atok[8], widx = 0;
		Bank_NextToken(arg, widx, wtok, sizeof wtok);
		Bank_NextToken(arg, widx, atok, sizeof atok);
		new w = strval(wtok), ammo = atok[0] ? strval(atok) : 200;
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (w < 1 || w > 46 || (w >= 19 && w <= 21) || w == 38 || w == 35 || w == 36 || w == 37) format(msg, sizeof msg, "Arme invalide ou interdite.");
		else if (ammo < 1 || ammo > 9999) format(msg, sizeof msg, "Munitions : 1 a 9999.");
		else
		{
			GivePlayerWeapon(target, w, ammo);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "Arme %d (%d balles) donnee a %s.", w, ammo, tname);
			ok = 1;
		}
	}
	else if (!strcmp(action, "setskin", true))
	{
		new skin = strval(arg);
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (target == INVALID_PLAYER_ID) format(msg, sizeof msg, "Joueur introuvable.");
		else if (!arg[0] || skin < 0 || skin > 311 || skin == 74) format(msg, sizeof msg, "Skin : 0 a 311.");
		else
		{
			SetPlayerSkin(target, skin);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%s : skin %d.", tname, skin);
			ok = 1;
		}
	}
	else if (!strcmp(action, "delveh", true))
	{
		new v = (target == INVALID_PLAYER_ID) ? 0 : GetPlayerVehicleID(target);
		if (lvl < ADMIN_LVL_RCON) format(msg, sizeof msg, "Reserve au niveau Rcon.");
		else if (!v) format(msg, sizeof msg, "Ce joueur n'est pas dans un vehicule.");
		else
		{
			SetVehicleToRespawn(v);
			format(msg, sizeof msg, "Vehicule %d renvoye a son point d'apparition.", v);
			ok = 1;
		}
	}

	// ---------------- Actions supplementaires (niveau 3 : Developpeur) ----------------
	else if (!strcmp(action, "givebank", true))
	{
		new amount = strval(arg);
		if (lvl < ADMIN_LVL_DEV) format(msg, sizeof msg, "Reserve aux Developpeurs.");
		else if (target == INVALID_PLAYER_ID || !g_BankLoaded[target]) format(msg, sizeof msg, "Joueur introuvable.");
		else if (amount == 0 || amount > BANK_MAX_AMOUNT || amount < -BANK_MAX_AMOUNT) format(msg, sizeof msg, "Montant invalide.");
		else if (amount > 0 && g_BankBalance[target] > BANK_MAX_MONEY - amount) format(msg, sizeof msg, "Ce compte ne peut pas recevoir autant.");
		else if (amount < 0 && g_BankBalance[target] + amount < 0) format(msg, sizeof msg, "Solde insuffisant.");
		else
		{
			g_BankBalance[target] += amount;
			Bank_AddHistory(target, "Operation du staff", amount);
			Bank_SavePlayer(target);
			GetPlayerName(target, tname, sizeof tname);
			format(msg, sizeof msg, "%d mis sur le compte de %s.", amount, tname);
			ok = 1;
		}
	}

	printf("[ADMIN] %s (niv %d) : %s %s %s -> %s", name, lvl, action, tid, arg, (ok ? ("OK") : ("REFUSE")));
	if (!g_AdminOpen[playerid]) SendClientMessage(playerid, (ok ? ADMIN_COL_OK : ADMIN_COL_ERR), msg);
	Admin_Send(playerid, ADMIN_DIALOG_UPDATE, ok, msg);
	return 1;
}

stock Admin_OnInit()
{
	Admin_InitDB();
	return 1;
}

stock Admin_OnExit()
{
	if (g_AdminDB != DB:0) db_close(g_AdminDB);
	return 1;
}

stock Admin_OnConnect(playerid)
{
	g_AdminLevel[playerid] = 0;
	g_AdminLoaded[playerid] = 0;
	g_AdminOpen[playerid] = 0;
	return 1;
}

stock Admin_OnDisconnect(playerid)
{
	g_AdminLevel[playerid] = 0;
	g_AdminLoaded[playerid] = 0;
	g_AdminOpen[playerid] = 0;
	return 1;
}

stock Admin_OnSpawn(playerid)
{
	new lvl = Admin_Level(playerid);
	if (lvl >= ADMIN_LVL_ADMIN)
	{
		new role[16], line[96];
		Admin_RoleName(lvl, role, sizeof role);
		format(line, sizeof line, "Staff %s connecte : tape /adminpanel pour ouvrir le panneau.", role);
		SendClientMessage(playerid, ADMIN_COL_INFO, line);
	}
	return 1;
}

stock Admin_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/adminact ", true, 10))
	{
		Admin_Action(playerid, cmdtext[10]);
		return 1;
	}
	if (!strcmp(cmdtext, "/adminpanel", true))
	{
		Admin_Open(playerid);
		return 1;
	}
	return 0;
}

// ============================================================
//  ACTIONS DE POLICE  (bouton "Police" du HUD)
//  Relie a la page de l'application : assets/police/index.html
// ------------------------------------------------------------
//  Quand un policier (faction FACTION_POLICE) est a pied a moins de
//  POL_RANGE d'un autre joueur, le systeme d'interaction affiche la
//  pastille bleue "Police" (icone bouclier). Un appui envoie
//  /interagir : le serveur choisit la cible la plus proche et ouvre
//  le menu d'actions de police.
//
//  serveur -> client : ShowPlayerDialog(9570/9571/9572, caption "@police", JSON)
//     9570 ouvrir (avec le catalogue des infractions) / 9571 mise a jour / 9572 fermer
//        {"tid":3,"tn":"Prenom_Nom","cf":0,"dr":0,"lic":1,"rank":2,"rn":"Officier",
//         "jd":1,"ok":1,"msg":"...","cat":[[1,"Exces de vitesse",500,5],...],
//         "v":"id|papers|search", ...donnees de la vue...}
//  client -> serveur : commande de chat cachee
//     /policeact <id|papers|search|cuff|uncuff|drag|undrag|licwd|licret|refresh|close>
//     /policeact charge <code> [code...]     (inculper, 5 chefs max)
//     /policeact fine <code>                 (amende prelevee sur le liquide)
//     /policeact arrest <minutes>            (cible menottee, 1 a POL_JAIL_MAX_MIN)
//  Chaque action re-verifie CE QUI SUIT cote serveur (la page n'est qu'un affichage) :
//     connexion, faction police, grade (POL_RANK_JUDGE pour la justice), policier a pied
//     et libre, cible connectee, a pied, meme interieur/monde, a moins de POL_KEEP_RANGE.
//  Staff : /setprison (ta position = cellule), /setprisonexit (ta position = sortie),
//          /unjail <id> (libere un detenu).
//  Donnees : SQLite  scriptfiles/crestwood_police.db
//            (permis retires, casier judiciaire, detentions, positions de la prison)
// ============================================================

#define POL_DIALOG_OPEN       9570
#define POL_DIALOG_UPDATE     9571
#define POL_DIALOG_CLOSE      9572

#define POL_NONE              -1
#define POL_RANGE             2.5         // distance a laquelle le bouton Police apparait
#define POL_KEEP_RANGE        4.5         // distance max toleree pendant que le menu est ouvert
#define POL_RANK_JUDGE        2           // grade mini : permis, amende, inculpation, arrestation (1 = tous)
#define POL_COOLDOWN_MS       600
#define POL_TICK_MS           150         // menottes + trainage
#define POL_JAIL_CHECK_MS     5000        // liberation automatique
#define POL_JAIL_MAX_MIN      60
#define POL_RECORDS_SHOWN     6
#define POL_CHARGE_COUNT      10
#define POL_CHARGE_PICK_MAX   5
#define POL_CUFF_SLOT         9           // slot d'objet attache utilise pour les menottes
#define POL_CUFF_MODEL        19418

#define POL_COL_OK            0x33CC33FF
#define POL_COL_ERR           0xFF4444FF
#define POL_COL_INFO          0x33CCFFFF
#define POL_COL_RP            0xC2A2DAFF

#if !defined SPECIAL_ACTION_CUFFED
	#define SPECIAL_ACTION_CUFFED 24
#endif

forward Pol_Tick();
forward Pol_JailTick();

new DB:g_PolDB;
new g_PolOpen[MAX_PLAYERS];
new g_PolTarget[MAX_PLAYERS];
new g_PolLast[MAX_PLAYERS];
new g_PolCuffed[MAX_PLAYERS];
new g_PolDragging[MAX_PLAYERS];       // joueur traine par ce policier (POL_NONE = personne)
new g_PolDraggedBy[MAX_PLAYERS];      // policier qui traine ce joueur (POL_NONE = personne)
new g_PolJailUntil[MAX_PLAYERS];      // fin de detention (timestamp unix, 0 = libre)
new g_PolJailLoaded[MAX_PLAYERS];

new g_PolJailSet, Float:g_PolJailX, Float:g_PolJailY, Float:g_PolJailZ, Float:g_PolJailA, g_PolJailInt, g_PolJailWorld;
new g_PolFreeSet, Float:g_PolFreeX, Float:g_PolFreeY, Float:g_PolFreeZ, Float:g_PolFreeA, g_PolFreeInt, g_PolFreeWorld;

// Catalogue des infractions (ASCII sans apostrophe : le texte est ecrit tel quel dans le casier).
// L'application affiche les libelles accentues (voir CHARGE_LABELS dans assets/police/police.js).
new g_PolChargeName[POL_CHARGE_COUNT][24] =
{
	"Exces de vitesse", "Conduite dangereuse", "Refus obtemperer", "Port arme illegal", "Detention illegale",
	"Vol", "Agression", "Outrage a agent", "Conduite sans permis", "Trouble ordre public"
};
new g_PolChargeFine[POL_CHARGE_COUNT] = { 500, 900, 1500, 2500, 2000, 2000, 3000, 1000, 800, 700 };
new g_PolChargeMin[POL_CHARGE_COUNT]  = { 5, 10, 15, 20, 20, 20, 25, 10, 5, 5 };

// ------------------------------------------------------------
//  Base de donnees
// ------------------------------------------------------------
stock Pol_SaveSetting(const skey[], const sval[])
{
	if (g_PolDB == DB:0) return 0;
	new query[200];
	format(query, sizeof query, "INSERT OR REPLACE INTO settings (skey, sval) VALUES ('%s', '%s')", skey, sval);
	db_free_result(db_query(g_PolDB, query));
	return 1;
}

stock Pol_SavePlace(const skey[], Float:x, Float:y, Float:z, Float:a, inter, world)
{
	new val[128];
	format(val, sizeof val, "%.4f %.4f %.4f %.4f %d %d", x, y, z, a, inter, world);
	return Pol_SaveSetting(skey, val);
}

stock Pol_LoadPlace(const skey[], &set, &Float:x, &Float:y, &Float:z, &Float:a, &inter, &world)
{
	set = 0;
	if (g_PolDB == DB:0) return 0;
	new query[128], row[128], idx = 0, tok[24];
	format(query, sizeof query, "SELECT sval FROM settings WHERE skey = '%s' LIMIT 1", skey);
	new DBResult:res = db_query(g_PolDB, query);
	if (res == DBResult:0) return 0;
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, row, sizeof row);
		Bank_NextToken(row, idx, tok, sizeof tok); x = floatstr(tok);
		Bank_NextToken(row, idx, tok, sizeof tok); y = floatstr(tok);
		Bank_NextToken(row, idx, tok, sizeof tok); z = floatstr(tok);
		Bank_NextToken(row, idx, tok, sizeof tok); a = floatstr(tok);
		Bank_NextToken(row, idx, tok, sizeof tok); inter = strval(tok);
		Bank_NextToken(row, idx, tok, sizeof tok); world = strval(tok);
		set = 1;
	}
	db_free_result(res);
	return set;
}

stock Pol_InitDB()
{
	g_PolDB = db_open("crestwood_police.db");
	if (g_PolDB == DB:0)
	{
		print("[POLICE] ERREUR : impossible d'ouvrir crestwood_police.db");
		return 0;
	}
	db_free_result(db_query(g_PolDB, "CREATE TABLE IF NOT EXISTS licenses (name TEXT PRIMARY KEY COLLATE NOCASE, withdrawn INTEGER NOT NULL DEFAULT 0, ts INTEGER NOT NULL DEFAULT 0, officer TEXT NOT NULL DEFAULT '')"));
	db_free_result(db_query(g_PolDB, "CREATE TABLE IF NOT EXISTS records (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT COLLATE NOCASE, kind TEXT, label TEXT, officer TEXT, ts INTEGER NOT NULL DEFAULT 0)"));
	db_free_result(db_query(g_PolDB, "CREATE TABLE IF NOT EXISTS jail (name TEXT PRIMARY KEY COLLATE NOCASE, jail_until INTEGER NOT NULL DEFAULT 0)"));
	db_free_result(db_query(g_PolDB, "CREATE TABLE IF NOT EXISTS settings (skey TEXT PRIMARY KEY, sval TEXT NOT NULL DEFAULT '')"));
	Pol_LoadPlace("prison", g_PolJailSet, g_PolJailX, g_PolJailY, g_PolJailZ, g_PolJailA, g_PolJailInt, g_PolJailWorld);
	Pol_LoadPlace("prisonexit", g_PolFreeSet, g_PolFreeX, g_PolFreeY, g_PolFreeZ, g_PolFreeA, g_PolFreeInt, g_PolFreeWorld);
	print("[POLICE] Base prete.");
	if (!g_PolJailSet) print("[POLICE] ATTENTION : prison non definie, un staff doit faire /setprison (les arrestations sont refusees).");
	return 1;
}

stock Pol_AddRecord(const name[], const kind[], const label[], const officer[])
{
	if (g_PolDB == DB:0) return 0;
	new query[300];
	format(query, sizeof query, "INSERT INTO records (name, kind, label, officer, ts) VALUES ('%s', '%s', '%s', '%s', %d)", name, kind, label, officer, gettime());
	db_free_result(db_query(g_PolDB, query));
	return 1;
}

// 1 = permis valide, 0 = retire ; ts = date du retrait
stock Pol_LicenseInfo(playerid, &ts)
{
	ts = 0;
	if (g_PolDB == DB:0) return 1;
	new name[MAX_PLAYER_NAME + 1], query[128], f[16], valid = 1;
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT withdrawn, ts FROM licenses WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_PolDB, query);
	if (res == DBResult:0) return 1;
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f);
		if (strval(f) != 0) valid = 0;
		db_get_field(res, 1, f, sizeof f);
		ts = strval(f);
	}
	db_free_result(res);
	return valid;
}

stock Pol_SetLicense(playerid, withdrawn, const officer[])
{
	if (g_PolDB == DB:0) return 0;
	new name[MAX_PLAYER_NAME + 1], query[200];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "INSERT OR REPLACE INTO licenses (name, withdrawn, ts, officer) VALUES ('%s', %d, %d, '%s')", name, withdrawn, gettime(), officer);
	db_free_result(db_query(g_PolDB, query));
	return 1;
}

// Numero d'identite (3 chiffres, comme la carte du HUD) + date d'inscription du compte
stock Pol_Account(playerid, &num, &created)
{
	num = 0;
	created = 0;
	if (g_AuthDB == DB:0) return 0;
	new name[MAX_PLAYER_NAME + 1], query[128], f[16];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT rowid, created FROM accounts WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_AuthDB, query);
	if (res == DBResult:0) return 0;
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f);
		num = strval(f);
		db_get_field(res, 1, f, sizeof f);
		created = strval(f);
	}
	db_free_result(res);
	return 1;
}

stock Pol_IsFemale(playerid)
{
	return (g_ClothSkin[playerid] == CLOTH_SKIN_FEMALE || g_ClothSkin[playerid] == LOCKER_SKIN_POLICE_F) ? 1 : 0;
}

stock Pol_Nice(playerid, out[], outsize)
{
	GetPlayerName(playerid, out, outsize);
	for (new i = 0; out[i] != 0; i++)
	{
		if (out[i] == '_') out[i] = ' ';
	}
	return 1;
}

// ------------------------------------------------------------
//  Cible : joueur le plus proche, a pied, meme interieur / monde
// ------------------------------------------------------------
stock Pol_FindTarget(playerid)
{
	new Float:tx, Float:ty, Float:tz, Float:d, Float:bestD = POL_RANGE, best = POL_NONE;
	new inter = GetPlayerInterior(playerid), world = GetPlayerVirtualWorld(playerid);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (i == playerid || !IsPlayerConnected(i) || IsPlayerNPC(i) || !g_AuthLogged[i]) continue;
		if (GetPlayerState(i) != PLAYER_STATE_ONFOOT) continue;
		if (GetPlayerInterior(i) != inter || GetPlayerVirtualWorld(i) != world) continue;
		GetPlayerPos(i, tx, ty, tz);
		d = GetPlayerDistanceFromPoint(playerid, tx, ty, tz);
		if (d <= bestD)
		{
			bestD = d;
			best = i;
		}
	}
	return best;
}

// Re-verification a chaque action : la cible a pu partir, mourir ou se deconnecter
stock Pol_TargetValid(playerid, t)
{
	if (t < 0 || t >= MAX_PLAYERS || t == playerid || !IsPlayerConnected(t) || !g_AuthLogged[t]) return 0;
	if (GetPlayerState(t) != PLAYER_STATE_ONFOOT) return 0;
	if (GetPlayerInterior(t) != GetPlayerInterior(playerid) || GetPlayerVirtualWorld(t) != GetPlayerVirtualWorld(playerid)) return 0;
	new Float:tx, Float:ty, Float:tz;
	GetPlayerPos(t, tx, ty, tz);
	if (GetPlayerDistanceFromPoint(playerid, tx, ty, tz) > POL_KEEP_RANGE) return 0;
	return 1;
}

// Appele par Interact_Key : 40 si un policier libre est a cote d'un joueur
stock Pol_InteractKey(playerid)
{
	if (g_PolOpen[playerid] || g_PolCuffed[playerid]) return 0;
	if (Fac_Type(playerid) != FACTION_POLICE) return 0;
	if (Pol_FindTarget(playerid) == POL_NONE) return 0;
	return INTERACT_POLICE * 10;
}

// ------------------------------------------------------------
//  Envoi vers la page
// ------------------------------------------------------------
stock Pol_Send(playerid, dialogid, ok, const msg[], const view[], withCat)
{
	new json[1700], part[200], tname[MAX_PLAYER_NAME + 1], rname[32];
	new t = g_PolTarget[playerid];
	new valid = (t >= 0 && t < MAX_PLAYERS && IsPlayerConnected(t)) ? 1 : 0;
	new lic = 1, licTs = 0;
	if (valid)
	{
		GetPlayerName(t, tname, sizeof tname);
		lic = Pol_LicenseInfo(t, licTs);
	}
	Fac_RankName(Fac_Get(playerid), g_FacRank[playerid], rname, sizeof rname);
	format(json, sizeof json, "{\"tid\":%d,\"tn\":\"%s\",\"cf\":%d,\"dr\":%d,\"lic\":%d,\"rank\":%d,\"rn\":\"%s\",\"jd\":%d,\"ok\":%d,\"msg\":\"%s\"",
		(valid ? t : -1), tname, (valid ? g_PolCuffed[t] : 0), ((valid && g_PolDraggedBy[t] == playerid) ? 1 : 0), lic,
		g_FacRank[playerid], rname, (g_FacRank[playerid] >= POL_RANK_JUDGE ? 1 : 0), ok, msg);

	if (withCat)
	{
		strcat(json, ",\"cat\":[", sizeof json);
		for (new i = 0; i < POL_CHARGE_COUNT; i++)
		{
			format(part, sizeof part, "%s[%d,\"%s\",%d,%d]", (i > 0 ? (",") : ("")), i + 1, g_PolChargeName[i], g_PolChargeFine[i], g_PolChargeMin[i]);
			strcat(json, part, sizeof json);
		}
		strcat(json, "]", sizeof json);
	}

	if (valid && !strcmp(view, "id", true))
	{
		new num, created, sex[2];
		Pol_Account(t, num, created);
		sex[0] = Pol_IsFemale(t) ? 'F' : 'M';
		sex[1] = 0;
		format(part, sizeof part, ",\"v\":\"id\",\"idn\":\"%03d\",\"sex\":\"%s\",\"reg\":%d", num, sex, created);
		strcat(json, part, sizeof json);
	}
	else if (valid && !strcmp(view, "papers", true))
	{
		new query[160], kind[4], label[48], ts[16], officer[MAX_PLAYER_NAME + 1];
		format(part, sizeof part, ",\"v\":\"papers\",\"licAt\":%d,\"rec\":[", licTs);
		strcat(json, part, sizeof json);
		if (g_PolDB != DB:0)
		{
			format(query, sizeof query, "SELECT kind, label, ts, officer FROM records WHERE name = '%s' ORDER BY id DESC LIMIT %d", tname, POL_RECORDS_SHOWN);
			new DBResult:res = db_query(g_PolDB, query);
			if (res != DBResult:0)
			{
				new rows = db_num_rows(res);
				for (new i = 0; i < rows; i++)
				{
					db_get_field(res, 0, kind, sizeof kind);
					db_get_field(res, 1, label, sizeof label);
					db_get_field(res, 2, ts, sizeof ts);
					db_get_field(res, 3, officer, sizeof officer);
					format(part, sizeof part, "%s[\"%s\",\"%s\",%d,\"%s\"]", (i > 0 ? (",") : ("")), kind, label, strval(ts), officer);
					strcat(json, part, sizeof json);
					db_next_row(res);
				}
				db_free_result(res);
			}
		}
		strcat(json, "]", sizeof json);
	}
	else if (valid && !strcmp(view, "search", true))
	{
		new query[128], item[24], qty[12];
		format(part, sizeof part, ",\"v\":\"search\",\"cash\":%d,\"inv\":[", GetPlayerMoney(t));
		strcat(json, part, sizeof json);
		if (g_InvDB != DB:0)
		{
			format(query, sizeof query, "SELECT item, qty FROM inv_items WHERE name = '%s' ORDER BY item", tname);
			new DBResult:res = db_query(g_InvDB, query);
			if (res != DBResult:0)
			{
				new rows = db_num_rows(res);
				for (new i = 0; i < rows; i++)
				{
					db_get_field(res, 0, item, sizeof item);
					db_get_field(res, 1, qty, sizeof qty);
					format(part, sizeof part, "%s[\"%s\",%d]", (i > 0 ? (",") : ("")), item, strval(qty));
					strcat(json, part, sizeof json);
					db_next_row(res);
				}
				db_free_result(res);
			}
		}
		strcat(json, "]", sizeof json);
	}
	strcat(json, "}", sizeof json);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@police", json, "OK", "");
}

// Ferme la page cote application (cible perdue, mort du policier...) et previent le policier
stock Pol_Close(playerid, color, const msg[])
{
	g_PolOpen[playerid] = 0;
	g_PolTarget[playerid] = POL_NONE;
	ShowPlayerDialog(playerid, POL_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@police", "{}", "OK", "");
	if (msg[0]) SendClientMessage(playerid, color, msg);
	return 1;
}

stock Pol_Open(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (Fac_Type(playerid) != FACTION_POLICE)
	{
		SendClientMessage(playerid, POL_COL_ERR, "Ces actions sont reservees aux membres de la police.");
		return 0;
	}
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT || g_PolCuffed[playerid])
	{
		SendClientMessage(playerid, POL_COL_ERR, "Tu dois etre a pied et libre de tes mouvements.");
		return 0;
	}
	new t = Pol_FindTarget(playerid);
	if (t == POL_NONE)
	{
		SendClientMessage(playerid, POL_COL_ERR, "Personne a proximite.");
		return 0;
	}
	g_PolTarget[playerid] = t;
	g_PolOpen[playerid] = 1;
	Pol_Send(playerid, POL_DIALOG_OPEN, 1, "", "", 1);
	return 1;
}

// ------------------------------------------------------------
//  Menottes, trainage
// ------------------------------------------------------------
stock Pol_Cuff(target)
{
	g_PolCuffed[target] = 1;
	SetPlayerSpecialAction(target, SPECIAL_ACTION_CUFFED);
	SetPlayerAttachedObject(target, POL_CUFF_SLOT, POL_CUFF_MODEL, 6, -0.011, 0.028, -0.022, -15.6, -33.7, -81.7, 0.891, 1.0, 1.0);
	return 1;
}

stock Pol_StopDrag(officer, notify)
{
	new t = g_PolDragging[officer];
	g_PolDragging[officer] = POL_NONE;
	if (t >= 0 && t < MAX_PLAYERS)
	{
		g_PolDraggedBy[t] = POL_NONE;
		if (notify && IsPlayerConnected(t)) SendClientMessage(t, POL_COL_INFO, "Tu n'es plus traine.");
	}
	return 1;
}

stock Pol_StopDragOf(target)
{
	new o = g_PolDraggedBy[target];
	if (o >= 0 && o < MAX_PLAYERS) Pol_StopDrag(o, 0);
	g_PolDraggedBy[target] = POL_NONE;
	return 1;
}

stock Pol_Uncuff(target)
{
	g_PolCuffed[target] = 0;
	Pol_StopDragOf(target);
	if (IsPlayerConnected(target))
	{
		SetPlayerSpecialAction(target, SPECIAL_ACTION_NONE);
		RemovePlayerAttachedObject(target, POL_CUFF_SLOT);
	}
	return 1;
}

stock Pol_DragStep(officer, t)
{
	if (t < 0 || t >= MAX_PLAYERS || !IsPlayerConnected(t) || !g_PolCuffed[t] || Fac_Type(officer) != FACTION_POLICE
		|| GetPlayerState(officer) != PLAYER_STATE_ONFOOT || GetPlayerState(t) != PLAYER_STATE_ONFOOT)
	{
		Pol_StopDrag(officer, 1);
		return 0;
	}
	new Float:ox, Float:oy, Float:oz, Float:tx, Float:ty, Float:tz, Float:dx, Float:dy, Float:d;
	GetPlayerPos(officer, ox, oy, oz);
	GetPlayerPos(t, tx, ty, tz);
	if (GetPlayerInterior(t) != GetPlayerInterior(officer)) SetPlayerInterior(t, GetPlayerInterior(officer));
	if (GetPlayerVirtualWorld(t) != GetPlayerVirtualWorld(officer)) SetPlayerVirtualWorld(t, GetPlayerVirtualWorld(officer));
	dx = ox - tx;
	dy = oy - ty;
	d = floatsqroot(dx * dx + dy * dy);
	if (d > 4.0 || floatabs(oz - tz) > 3.0)
	{
		// trop loin (escalier, saut, lag) : on replace le suspect juste derriere le policier
		new Float:a;
		GetPlayerFacingAngle(officer, a);
		SetPlayerPos(t, ox - floatsin(-a, degrees), oy - floatcos(-a, degrees), oz);
		return 1;
	}
	if (d > 1.7)
	{
		new Float:vz = 0.0;
		if (oz - tz > 0.6) vz = 0.12;
		SetPlayerVelocity(t, (dx / d) * 0.13, (dy / d) * 0.13, vz);
	}
	return 1;
}

public Pol_Tick()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i)) continue;
		if (g_PolCuffed[i])
		{
			new st = GetPlayerState(i);
			if (st == PLAYER_STATE_ONFOOT)
			{
				if (GetPlayerSpecialAction(i) != SPECIAL_ACTION_CUFFED) SetPlayerSpecialAction(i, SPECIAL_ACTION_CUFFED);
				if (GetPlayerWeapon(i) != 0) SetPlayerArmedWeapon(i, 0);
			}
			else if (st == PLAYER_STATE_DRIVER || st == PLAYER_STATE_PASSENGER) RemovePlayerFromVehicle(i);
		}
		if (g_PolDragging[i] != POL_NONE) Pol_DragStep(i, g_PolDragging[i]);
	}
	return 1;
}

// ------------------------------------------------------------
//  Detention
// ------------------------------------------------------------
stock Pol_SendToPrison(target)
{
	if (!g_PolJailSet) return 0;
	SetPlayerInterior(target, g_PolJailInt);
	SetPlayerVirtualWorld(target, g_PolJailWorld);
	SetPlayerPos(target, g_PolJailX, g_PolJailY, g_PolJailZ);
	SetPlayerFacingAngle(target, g_PolJailA);
	SetCameraBehindPlayer(target);
	ResetPlayerWeapons(target);
	return 1;
}

stock Pol_Jail(target, minutes)
{
	new name[MAX_PLAYER_NAME + 1], query[160];
	GetPlayerName(target, name, sizeof name);
	g_PolJailUntil[target] = gettime() + minutes * 60;
	if (g_PolDB != DB:0)
	{
		format(query, sizeof query, "INSERT OR REPLACE INTO jail (name, jail_until) VALUES ('%s', %d)", name, g_PolJailUntil[target]);
		db_free_result(db_query(g_PolDB, query));
	}
	return Pol_SendToPrison(target);
}

stock Pol_Release(target)
{
	new name[MAX_PLAYER_NAME + 1], query[128];
	GetPlayerName(target, name, sizeof name);
	g_PolJailUntil[target] = 0;
	if (g_PolDB != DB:0)
	{
		format(query, sizeof query, "DELETE FROM jail WHERE name = '%s'", name);
		db_free_result(db_query(g_PolDB, query));
	}
	if (g_PolFreeSet)
	{
		SetPlayerInterior(target, g_PolFreeInt);
		SetPlayerVirtualWorld(target, g_PolFreeWorld);
		SetPlayerPos(target, g_PolFreeX, g_PolFreeY, g_PolFreeZ);
		SetPlayerFacingAngle(target, g_PolFreeA);
	}
	else
	{
		SetPlayerInterior(target, 0);
		SetPlayerVirtualWorld(target, 0);
		SetPlayerPos(target, 1958.3783, 1343.1572, 15.3746);
	}
	SetCameraBehindPlayer(target);
	SendClientMessage(target, POL_COL_OK, "Ta peine est terminee : tu es libere.");
	return 1;
}

public Pol_JailTick()
{
	new now = gettime();
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || g_PolJailUntil[i] <= 0 || !g_AuthLogged[i]) continue;
		if (now >= g_PolJailUntil[i]) Pol_Release(i);
	}
	return 1;
}

// ------------------------------------------------------------
//  Actions du menu : /policeact <action> ...
// ------------------------------------------------------------
stock Pol_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new idx = 0, action[12];
	Bank_NextToken(params, idx, action, sizeof action);

	if (!strcmp(action, "close", true))
	{
		g_PolOpen[playerid] = 0;
		g_PolTarget[playerid] = POL_NONE;
		return 1;
	}
	if (!g_PolOpen[playerid]) return 1;     // aucun menu ouvert : on ignore (anti-triche)

	if (Fac_Type(playerid) != FACTION_POLICE)
	{
		Pol_Close(playerid, POL_COL_ERR, "Tu n'es plus membre de la police.");
		return 1;
	}
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT || g_PolCuffed[playerid])
	{
		Pol_Close(playerid, POL_COL_ERR, "Tu dois etre a pied et libre de tes mouvements.");
		return 1;
	}
	new t = g_PolTarget[playerid];
	if (!Pol_TargetValid(playerid, t))
	{
		Pol_Close(playerid, POL_COL_ERR, "La cible s'est eloignee ou n'est plus disponible.");
		return 1;
	}

	new msg[96], view[8], ok = 0, now = GetTickCount();
	new oname[MAX_PLAYER_NAME + 1], tname[MAX_PLAYER_NAME + 1], onice[MAX_PLAYER_NAME + 1], tnice[MAX_PLAYER_NAME + 1], line[128];
	GetPlayerName(playerid, oname, sizeof oname);
	GetPlayerName(t, tname, sizeof tname);
	Pol_Nice(playerid, onice, sizeof onice);
	Pol_Nice(t, tnice, sizeof tnice);

	new isView = (!strcmp(action, "id", true) || !strcmp(action, "papers", true) || !strcmp(action, "search", true) || !strcmp(action, "refresh", true));
	new judge = (g_FacRank[playerid] >= POL_RANK_JUDGE);
	new rname[32];
	Fac_RankName(Fac_Get(playerid), POL_RANK_JUDGE, rname, sizeof rname);

	if (!isView && g_PolLast[playerid] != 0 && now - g_PolLast[playerid] < POL_COOLDOWN_MS)
	{
		format(msg, sizeof msg, "Doucement, patiente un instant.");
	}
	else if (!strcmp(action, "refresh", true))
	{
		ok = 1;
	}
	else if (!strcmp(action, "id", true))
	{
		format(view, sizeof view, "id");
		ok = 1;
		format(line, sizeof line, "%s consulte ta carte d'identite.", onice);
		SendClientMessage(t, POL_COL_RP, line);
	}
	else if (!strcmp(action, "papers", true))
	{
		format(view, sizeof view, "papers");
		ok = 1;
		format(line, sizeof line, "%s consulte tes papiers.", onice);
		SendClientMessage(t, POL_COL_RP, line);
	}
	else if (!strcmp(action, "search", true))
	{
		if (!g_PolCuffed[t]) format(msg, sizeof msg, "Le suspect doit etre menotte pour etre fouille.");
		else
		{
			format(view, sizeof view, "search");
			ok = 1;
			format(line, sizeof line, "%s te fouille.", onice);
			SendClientMessage(t, POL_COL_RP, line);
		}
	}
	else if (!strcmp(action, "cuff", true))
	{
		if (g_PolCuffed[t]) format(msg, sizeof msg, "%s est deja menotte.", tnice);
		else
		{
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			Pol_Cuff(t);
			format(msg, sizeof msg, "Tu menottes %s.", tnice);
			format(line, sizeof line, "%s te passe les menottes.", onice);
			SendClientMessage(t, POL_COL_RP, line);
			ok = 1;
		}
	}
	else if (!strcmp(action, "uncuff", true))
	{
		if (!g_PolCuffed[t]) format(msg, sizeof msg, "%s n'est pas menotte.", tnice);
		else
		{
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			Pol_Uncuff(t);
			format(msg, sizeof msg, "Tu demenottes %s.", tnice);
			format(line, sizeof line, "%s retire tes menottes.", onice);
			SendClientMessage(t, POL_COL_RP, line);
			ok = 1;
		}
	}
	else if (!strcmp(action, "drag", true))
	{
		if (!g_PolCuffed[t]) format(msg, sizeof msg, "Le suspect doit etre menotte pour etre traine.");
		else if (g_PolDraggedBy[t] != POL_NONE && g_PolDraggedBy[t] != playerid) format(msg, sizeof msg, "Un autre policier traine deja ce suspect.");
		else
		{
			if (g_PolDragging[playerid] != POL_NONE) Pol_StopDrag(playerid, 0);
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			g_PolDragging[playerid] = t;
			g_PolDraggedBy[t] = playerid;
			format(msg, sizeof msg, "Tu traines %s : reste a pied et avance.", tnice);
			format(line, sizeof line, "%s te traine avec lui.", onice);
			SendClientMessage(t, POL_COL_RP, line);
			ok = 1;
		}
	}
	else if (!strcmp(action, "undrag", true))
	{
		if (g_PolDragging[playerid] != t) format(msg, sizeof msg, "Tu ne traines pas ce suspect.");
		else
		{
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			Pol_StopDrag(playerid, 1);
			format(msg, sizeof msg, "Tu laches %s.", tnice);
			ok = 1;
		}
	}
	else if (!strcmp(action, "licwd", true) || !strcmp(action, "licret", true))
	{
		new wd = (!strcmp(action, "licwd", true)) ? 1 : 0, lts = 0, cur = 1;
		cur = Pol_LicenseInfo(t, lts);
		if (!judge) format(msg, sizeof msg, "Grade %s minimum requis.", rname);
		else if (wd && !cur) format(msg, sizeof msg, "Son permis est deja retire.");
		else if (!wd && cur) format(msg, sizeof msg, "Son permis est deja valide.");
		else
		{
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			Pol_SetLicense(t, wd, oname);
			if (wd)
			{
				Pol_AddRecord(tname, "l", "Permis retire", oname);
				format(msg, sizeof msg, "Tu retires le permis de %s.", tnice);
				format(line, sizeof line, "%s te retire ton permis de conduire.", onice);
			}
			else
			{
				Pol_AddRecord(tname, "l", "Permis rendu", oname);
				format(msg, sizeof msg, "Tu rends son permis a %s.", tnice);
				format(line, sizeof line, "%s te rend ton permis de conduire.", onice);
			}
			SendClientMessage(t, POL_COL_RP, line);
			ok = 1;
		}
	}
	else if (!strcmp(action, "charge", true))
	{
		if (!judge) format(msg, sizeof msg, "Grade %s minimum requis.", rname);
		else
		{
			new tok[6], code, picked[POL_CHARGE_PICK_MAX], n = 0, list[100];
			while (n < POL_CHARGE_PICK_MAX)
			{
				if (!Bank_NextToken(params, idx, tok, sizeof tok)) break;
				code = strval(tok);
				if (code < 1 || code > POL_CHARGE_COUNT) continue;
				new dup = 0;
				for (new k = 0; k < n; k++)
				{
					if (picked[k] == code) dup = 1;
				}
				if (dup) continue;
				picked[n] = code;
				n++;
			}
			if (n == 0) format(msg, sizeof msg, "Aucun chef d'inculpation valide.");
			else
			{
				g_PolLast[playerid] = (now == 0 ? 1 : now);
				for (new k = 0; k < n; k++)
				{
					Pol_AddRecord(tname, "c", g_PolChargeName[picked[k] - 1], oname);
					if (k > 0) strcat(list, ", ", sizeof list);
					strcat(list, g_PolChargeName[picked[k] - 1], sizeof list);
				}
				if (n > 1) format(msg, sizeof msg, "%s est inculpe (%d chefs).", tnice, n);
				else format(msg, sizeof msg, "%s est inculpe (1 chef).", tnice);
				format(line, sizeof line, "Tu es inculpe : %s", list);
				SendClientMessage(t, POL_COL_ERR, line);
				ok = 1;
			}
		}
	}
	else if (!strcmp(action, "fine", true))
	{
		new tok[6];
		Bank_NextToken(params, idx, tok, sizeof tok);
		new code = strval(tok);
		if (!judge) format(msg, sizeof msg, "Grade %s minimum requis.", rname);
		else if (code < 1 || code > POL_CHARGE_COUNT) format(msg, sizeof msg, "Infraction inconnue.");
		else if (GetPlayerMoney(t) <= 0) format(msg, sizeof msg, "Le suspect n'a pas d'argent liquide.");
		else
		{
			new amt = g_PolChargeFine[code - 1];
			if (amt > GetPlayerMoney(t)) amt = GetPlayerMoney(t);
			g_PolLast[playerid] = (now == 0 ? 1 : now);
			GivePlayerMoney(t, -amt);
			Bank_SavePlayer(t);
			Pol_AddRecord(tname, "f", g_PolChargeName[code - 1], oname);
			format(msg, sizeof msg, "Amende de %d $ infligee a %s.", amt, tnice);
			format(line, sizeof line, "%s t'inflige une amende de %d $ (%s).", onice, amt, g_PolChargeName[code - 1]);
			SendClientMessage(t, POL_COL_ERR, line);
			ok = 1;
		}
	}
	else if (!strcmp(action, "arrest", true))
	{
		new tok[8];
		Bank_NextToken(params, idx, tok, sizeof tok);
		new minutes = strval(tok);
		if (minutes < 1) minutes = 1;
		if (minutes > POL_JAIL_MAX_MIN) minutes = POL_JAIL_MAX_MIN;
		if (!judge) format(msg, sizeof msg, "Grade %s minimum requis.", rname);
		else if (!g_PolCuffed[t]) format(msg, sizeof msg, "Le suspect doit etre menotte.");
		else if (!g_PolJailSet) format(msg, sizeof msg, "Aucune prison definie : un staff doit faire /setprison.");
		else
		{
			Pol_Uncuff(t);
			new label[40];
			format(label, sizeof label, "Arrestation - %d min", minutes);
			Pol_AddRecord(tname, "a", label, oname);
			Pol_Jail(t, minutes);
			format(line, sizeof line, "%s t'a arrete : detention de %d minute(s).", onice, minutes);
			SendClientMessage(t, POL_COL_ERR, line);
			format(line, sizeof line, "%s est place en detention (%d min).", tnice, minutes);
			Pol_Close(playerid, POL_COL_OK, line);
			return 1;
		}
	}
	else format(msg, sizeof msg, "Action inconnue.");

	Pol_Send(playerid, POL_DIALOG_UPDATE, ok, msg, view, 0);
	return 1;
}

// ------------------------------------------------------------
//  Callbacks du module
// ------------------------------------------------------------
stock Pol_ResetPlayer(playerid)
{
	g_PolOpen[playerid] = 0;
	g_PolTarget[playerid] = POL_NONE;
	g_PolLast[playerid] = 0;
	g_PolCuffed[playerid] = 0;
	g_PolDragging[playerid] = POL_NONE;
	g_PolDraggedBy[playerid] = POL_NONE;
	g_PolJailUntil[playerid] = 0;
	g_PolJailLoaded[playerid] = 0;
	return 1;
}

stock Pol_OnInit()
{
	Pol_InitDB();
	for (new i = 0; i < MAX_PLAYERS; i++) Pol_ResetPlayer(i);
	SetTimer("Pol_Tick", POL_TICK_MS, true);
	SetTimer("Pol_JailTick", POL_JAIL_CHECK_MS, true);
	return 1;
}

stock Pol_OnExit()
{
	if (g_PolDB != DB:0) db_close(g_PolDB);
	return 1;
}

stock Pol_OnConnect(playerid)
{
	return Pol_ResetPlayer(playerid);
}

stock Pol_OnDisconnect(playerid)
{
	if (g_PolDragging[playerid] != POL_NONE) Pol_StopDrag(playerid, 1);
	Pol_StopDragOf(playerid);
	return Pol_ResetPlayer(playerid);
}

// Apres la mort : plus de menottes, plus de trainage, menu ferme. La detention, elle, est conservee.
stock Pol_OnDeath(playerid)
{
	if (g_PolOpen[playerid]) Pol_Close(playerid, POL_COL_ERR, "");
	if (g_PolDragging[playerid] != POL_NONE) Pol_StopDrag(playerid, 1);
	if (g_PolCuffed[playerid]) Pol_Uncuff(playerid);
	return 1;
}

// Un detenu qui reapparait (mort, reconnexion) retourne en cellule jusqu'a la fin de sa peine
stock Pol_OnSpawn(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (!g_PolJailLoaded[playerid])
	{
		g_PolJailLoaded[playerid] = 1;
		if (g_PolDB != DB:0)
		{
			new name[MAX_PLAYER_NAME + 1], query[128], f[16];
			GetPlayerName(playerid, name, sizeof name);
			format(query, sizeof query, "SELECT jail_until FROM jail WHERE name = '%s' LIMIT 1", name);
			new DBResult:res = db_query(g_PolDB, query);
			if (res != DBResult:0)
			{
				if (db_num_rows(res) > 0)
				{
					db_get_field(res, 0, f, sizeof f);
					g_PolJailUntil[playerid] = strval(f);
				}
				db_free_result(res);
			}
		}
	}
	if (g_PolJailUntil[playerid] > 0)
	{
		new left = g_PolJailUntil[playerid] - gettime();
		if (left <= 0) Pol_Release(playerid);
		else if (Pol_SendToPrison(playerid))
		{
			new line[80];
			format(line, sizeof line, "Tu es en detention : encore %d minute(s).", (left + 59) / 60);
			SendClientMessage(playerid, POL_COL_ERR, line);
		}
	}
	return 1;
}

stock Pol_OnEnterVehicle(playerid)
{
	if (g_PolCuffed[playerid])
	{
		ClearAnimations(playerid);
		SendClientMessage(playerid, POL_COL_ERR, "Tu es menotte : impossible de monter dans un vehicule.");
	}
	return 1;
}

// Retourne 1 si la commande a ete geree
stock Pol_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/policeact ", true, 11))
	{
		Pol_Action(playerid, cmdtext[11]);
		return 1;
	}
	if (!strcmp(cmdtext, "/setprison", true) || !strcmp(cmdtext, "/setprisonexit", true))
	{
		new isExit = (!strcmp(cmdtext, "/setprisonexit", true));
		if (Admin_Level(playerid) < FACTION_LVL_MANAGE)
		{
			SendClientMessage(playerid, POL_COL_ERR, "Niveau staff insuffisant.");
			return 1;
		}
		if (g_PolDB == DB:0)
		{
			SendClientMessage(playerid, POL_COL_ERR, "Base police indisponible.");
			return 1;
		}
		new Float:x, Float:y, Float:z, Float:a, inter = GetPlayerInterior(playerid), world = GetPlayerVirtualWorld(playerid);
		GetPlayerPos(playerid, x, y, z);
		GetPlayerFacingAngle(playerid, a);
		if (isExit)
		{
			g_PolFreeSet = 1; g_PolFreeX = x; g_PolFreeY = y; g_PolFreeZ = z; g_PolFreeA = a; g_PolFreeInt = inter; g_PolFreeWorld = world;
			Pol_SavePlace("prisonexit", x, y, z, a, inter, world);
			SendClientMessage(playerid, POL_COL_OK, "Sortie de prison enregistree a ta position.");
		}
		else
		{
			g_PolJailSet = 1; g_PolJailX = x; g_PolJailY = y; g_PolJailZ = z; g_PolJailA = a; g_PolJailInt = inter; g_PolJailWorld = world;
			Pol_SavePlace("prison", x, y, z, a, inter, world);
			SendClientMessage(playerid, POL_COL_OK, "Cellule de prison enregistree a ta position.");
		}
		return 1;
	}
	if (!strcmp(cmdtext, "/unjail ", true, 8))
	{
		if (Admin_Level(playerid) < FACTION_LVL_MANAGE)
		{
			SendClientMessage(playerid, POL_COL_ERR, "Niveau staff insuffisant.");
			return 1;
		}
		new target = strval(cmdtext[8]);
		if (target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target) || g_PolJailUntil[target] <= 0)
		{
			SendClientMessage(playerid, POL_COL_ERR, "Ce joueur n'est pas en detention.");
			return 1;
		}
		Pol_Release(target);
		SendClientMessage(playerid, POL_COL_OK, "Detenu libere.");
		return 1;
	}
	return 0;
}

// ============================================================
//  SYSTEME DE FACTIONS FRX (porte depuis FRX.pwn vers SQLite)
// ------------------------------------------------------------
//  Factions dynamiques : nom, sigle, chef, type, couleur, grades
//  (noms + salaire), skins. Donnees : crestwood_factions.db
//  (tables factions, factionranks, factionskins, faction_members).
//  Grades : 1 (bas) ... N (chef). La faction 1 = Police (creee
//  automatiquement si la base est vide).
//
//  Membres  : /faction [invite|kick|rank|rankname|roster|quit|
//                       offlinekick|skin]
//             /r <texte> (radio de faction)  /d <texte> (departement)
//             /effectifs  /factions  /changefskin <slot>
//  Staff    : /createfaction <type> <nom>   /editfaction <id> <option>
//             /removefaction <id>           /setfaction <joueur> <id> [grade]
//  Types    : police medic news government hitman federal mechanic
//             terrorist army cardealer burger taxi
//  Salaire  : verse sur le compte bancaire toutes les 30 minutes
//             (selon le grade, /editfaction <id> paycheck <grade> <montant>)
// ============================================================

#define FACX_DIALOG_INVITE      9580
#define FACX_PAY_INTERVAL_MS    1800000     // 30 minutes
#define FACX_SPLIT              70          // coupe les messages de chat trop longs

#define FACX_COL_INFO           0x33CCFFFF
#define FACX_COL_OK             0x33CC33FF
#define FACX_COL_ERR            0xFF4444FF
#define FACX_COL_FAC            0xBDF38BFF
#define FACX_COL_RADIO          0xFFFF00FF

forward FacX_Pay();

new const g_FxTypeNames[][] =
{
	"none", "police", "medic", "news", "government", "hitman", "federal",
	"mechanic", "terrorist", "army", "cardealer", "burger", "taxi"
};

// ------------------------------------------------------------
//  Utilitaires
// ------------------------------------------------------------
// 1 si cmdtext commence par la commande "name" (avec le /) suivie d'un espace ou de la fin
stock Fx_IsCmd(const cmdtext[], const name[], &idx)
{
	new n = strlen(name);
	if (strcmp(cmdtext, name, true, n) != 0) return 0;
	if (cmdtext[n] != 0 && cmdtext[n] != ' ') return 0;
	idx = n;
	return 1;
}

// Copie le reste de la ligne (apres idx) dans out
stock Fx_Rest(const str[], idx, out[], outsize)
{
	while (str[idx] == ' ') idx++;
	new i = 0;
	while (str[idx] != 0 && i < outsize - 1)
	{
		out[i] = str[idx];
		i++;
		idx++;
	}
	out[i] = 0;
	return i;
}

stock Fx_Msg(playerid, color, const text[])
{
	return SendClientMessage(playerid, color, text);
}

stock Fx_RPName(playerid, out[], outsize)
{
	GetPlayerName(playerid, out, outsize);
	for (new i = 0; out[i] != 0; i++)
	{
		if (out[i] == '_') out[i] = ' ';
	}
	return 1;
}

// Joueur par id numerique ou par morceau de pseudo ; INVALID_PLAYER_ID si introuvable
stock Fx_Find(const tok[])
{
	if (tok[0] == 0) return INVALID_PLAYER_ID;
	if (tok[0] >= '0' && tok[0] <= '9')
	{
		new id = strval(tok);
		if (id >= 0 && id < MAX_PLAYERS && IsPlayerConnected(id)) return id;
		return INVALID_PLAYER_ID;
	}
	new pname[MAX_PLAYER_NAME + 1];
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i)) continue;
		GetPlayerName(i, pname, sizeof pname);
		if (strfind(pname, tok, true) != -1) return i;
	}
	return INVALID_PLAYER_ID;
}

stock Fx_TypeFromName(const s[])
{
	for (new i = 1; i <= FACTION_TYPE_MAX; i++)
	{
		if (!strcmp(s, g_FxTypeNames[i], true)) return i;
	}
	return -1;
}

// Couleur "0xRRGGBBAA" ou "RRGGBB" -> valeur ; ok = 0 si le texte est invalide
stock Fx_ParseColor(const s[], &ok)
{
	new i = 0, v = 0, c, digits = 0;
	ok = 0;
	if (s[0] == '0' && (s[1] == 'x' || s[1] == 'X')) i = 2;
	for (; s[i] != 0; i++)
	{
		c = s[i];
		if (c >= '0' && c <= '9') c -= '0';
		else if (c >= 'a' && c <= 'f') c = c - 'a' + 10;
		else if (c >= 'A' && c <= 'F') c = c - 'A' + 10;
		else return 0;
		v = (v << 4) | c;
		digits++;
	}
	if (digits != 6 && digits != 8) return 0;
	if (digits == 6) v = (v << 8) | 0xFF;
	ok = 1;
	return v;
}

// mode 0 : membres de la faction "fac" ; mode 1 : departements (police, medic, gouvernement, federal)
stock Fx_SendTo(mode, fac, color, const text[])
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || !g_AuthLogged[i]) continue;
		if (mode == 0)
		{
			if (Fac_Get(i) != fac) continue;
		}
		else
		{
			new t = Fac_Type(i);
			if (t != FACTION_POLICE && t != FACTION_MEDIC && t != FACTION_GOVERNMENT && t != FACTION_FEDERAL) continue;
		}
		SendClientMessage(i, color, text);
	}
	return 1;
}

stock Fx_SendFaction(fac, color, const text[])
{
	return Fx_SendTo(0, fac, color, text);
}

// Envoie "prefix texte" en coupant les textes trop longs sur deux lignes
stock Fx_Chat(mode, fac, color, const prefix[], const text[])
{
	new line[144], part[100];
	if (strlen(text) > FACX_SPLIT)
	{
		strmid(part, text, 0, FACX_SPLIT, sizeof part);
		format(line, sizeof line, "%s %s...", prefix, part);
		Fx_SendTo(mode, fac, color, line);
		strmid(part, text, FACX_SPLIT, strlen(text), sizeof part);
		format(line, sizeof line, "%s ...%s", prefix, part);
		Fx_SendTo(mode, fac, color, line);
	}
	else
	{
		format(line, sizeof line, "%s %s", prefix, text);
		Fx_SendTo(mode, fac, color, line);
	}
	return 1;
}

// Message a tout le staff en ligne
stock Fx_StaffMsg(const text[])
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i) && Admin_Level(i) > 0) SendClientMessage(i, 0xFF6347FF, text);
	}
	return 1;
}

// Grades du haut : inviter / virer / promouvoir (les 2 derniers grades)
stock Fx_CanManage(playerid)
{
	new fac = Fac_Get(playerid);
	if (fac == FACTION_NONE) return 0;
	return (g_FacRank[playerid] >= Fac_RankCount(fac) - 1) ? 1 : 0;
}

// Chef : dernier grade (noms des grades, skins)
stock Fx_IsLeader(playerid)
{
	new fac = Fac_Get(playerid);
	if (fac == FACTION_NONE) return 0;
	return (g_FacRank[playerid] >= Fac_RankCount(fac)) ? 1 : 0;
}

stock Fx_Log(const text[])
{
	printf("[FACTIONS] %s", text);
	return 1;
}

// ------------------------------------------------------------
//  /faction <option>
// ------------------------------------------------------------
stock Fx_CmdFaction(playerid, const cmdtext[], idx)
{
	new fac = Fac_Get(playerid);
	new msg[144], opt[16], tok[40], pname[MAX_PLAYER_NAME + 1];

	if (fac == FACTION_NONE)
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Vous ne faites partie d'aucune faction pour le moment.");
		return 1;
	}

	Bank_NextToken(cmdtext, idx, opt, sizeof opt);
	if (!opt[0])
	{
		Fx_Msg(playerid, FACX_COL_INFO, "Usage : /faction [option]");
		Fx_Msg(playerid, 0xFFFFFFFF, "Options : invite, kick, rank, rankname, roster, quit, offlinekick, skin");
		return 1;
	}

	new minRank = Fac_RankCount(fac) - 1;
	new rname[32], fname[48];
	Fac_Name(fac, fname, sizeof fname);

	if (!strcmp(opt, "invite", true))
	{
		if (!Fx_CanManage(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre au moins grade %d pour utiliser cette commande.", minRank);
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		new t = Fx_Find(tok);
		if (!tok[0]) Fx_Msg(playerid, FACX_COL_INFO, "Usage : /faction invite [joueur]");
		else if (t == INVALID_PLAYER_ID) Fx_Msg(playerid, FACX_COL_ERR, "Joueur introuvable ou deconnecte.");
		else if (t == playerid) Fx_Msg(playerid, FACX_COL_ERR, "Vous ne pouvez pas vous inviter vous-meme.");
		else if (!g_AuthLogged[t]) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur ne s'est pas encore connecte.");
		else if (Fac_Get(t) != FACTION_NONE) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur fait deja partie d'une faction.");
		else
		{
			new body[300], iname[MAX_PLAYER_NAME + 1];
			Fx_RPName(playerid, iname, sizeof iname);
			format(body, sizeof body, "%s vous a invite a rejoindre '{%06x}%s{FFFFFF}'.\n\nVoulez-vous accepter ?", iname, (g_FxColor[fac] >>> 8) & 0xFFFFFF, fname);
			ShowPlayerDialog(t, FACX_DIALOG_INVITE, DIALOG_STYLE_MSGBOX, "Invitation de faction", body, "Accepter", "Refuser");
			g_FxOffer[t] = playerid;
			g_FxOfferFac[t] = fac;
			GetPlayerName(t, pname, sizeof pname);
			format(msg, sizeof msg, "Vous avez invite %s a rejoindre votre faction.", pname);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
			format(msg, sizeof msg, "%s vous a invite a rejoindre %s.", iname, fname);
			Fx_Msg(t, FACX_COL_INFO, msg);
		}
	}
	else if (!strcmp(opt, "kick", true))
	{
		if (!Fx_CanManage(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre au moins grade %d pour utiliser cette commande.", minRank);
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		new t = Fx_Find(tok);
		if (!tok[0]) Fx_Msg(playerid, FACX_COL_INFO, "Usage : /faction kick [joueur]");
		else if (t == INVALID_PLAYER_ID) Fx_Msg(playerid, FACX_COL_ERR, "Joueur introuvable ou deconnecte.");
		else if (t == playerid) Fx_Msg(playerid, FACX_COL_ERR, "Utilisez /faction quit confirm pour partir.");
		else if (Fac_Get(t) != fac) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur ne fait pas partie de votre faction.");
		else if (g_FacRank[t] > g_FacRank[playerid]) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur a un grade plus eleve que vous.");
		else
		{
			new iname[MAX_PLAYER_NAME + 1], lg[144];
			Fx_RPName(playerid, iname, sizeof iname);
			GetPlayerName(t, pname, sizeof pname);
			Fac_RankName(fac, g_FacRank[t], rname, sizeof rname);
			format(lg, sizeof lg, "%s a vire %s de %s (grade %s, %d).", iname, pname, fname, rname, g_FacRank[t]);
			Fx_Log(lg);
			Fac_Set(t, FACTION_NONE, 1);
			format(msg, sizeof msg, "%s vous a vire de la faction.", iname);
			Fx_Msg(t, FACX_COL_INFO, msg);
			format(msg, sizeof msg, "Vous avez vire %s de votre faction.", pname);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
	}
	else if (!strcmp(opt, "rank", true))
	{
		if (!Fx_CanManage(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre au moins grade %d pour utiliser cette commande.", minRank);
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		new tok2[12];
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		Bank_NextToken(cmdtext, idx, tok2, sizeof tok2);
		new t = Fx_Find(tok), rk = strval(tok2);
		if (!tok[0] || !tok2[0])
		{
			format(msg, sizeof msg, "Usage : /faction rank [joueur] [grade (1-%d)]", g_FacRank[playerid]);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
		else if (t == INVALID_PLAYER_ID) Fx_Msg(playerid, FACX_COL_ERR, "Joueur introuvable ou deconnecte.");
		else if (rk < 1 || rk > g_FacRank[playerid]) Fx_Msg(playerid, FACX_COL_ERR, "Grade invalide ou superieur au votre.");
		else if (Fac_Get(t) != fac) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur ne fait pas partie de votre faction.");
		else if (g_FacRank[t] > g_FacRank[playerid]) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur a un grade plus eleve que vous.");
		else
		{
			new iname[MAX_PLAYER_NAME + 1], lg[144];
			Fx_RPName(playerid, iname, sizeof iname);
			GetPlayerName(t, pname, sizeof pname);
			Fac_Set(t, fac, rk);
			Fac_RankName(fac, rk, rname, sizeof rname);
			format(msg, sizeof msg, "%s vous a donne le grade %s (%d).", iname, rname, rk);
			Fx_Msg(t, FACX_COL_INFO, msg);
			format(msg, sizeof msg, "Vous avez donne le grade %s (%d) a %s.", rname, rk, pname);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
			format(lg, sizeof lg, "%s a mis %s au grade %s (%d) dans %s.", iname, pname, rname, rk, fname);
			Fx_Log(lg);
		}
	}
	else if (!strcmp(opt, "roster", true))
	{
		new buf[2400], line[100], f[MAX_PLAYER_NAME + 8], query[160], rows = 0;
		buf[0] = 0;
		format(query, sizeof query, "SELECT name, rank FROM faction_members WHERE faction = %d ORDER BY rank DESC, name LIMIT 30", fac);
		new DBResult:res = db_query(g_FacDB, query);
		if (res != DBResult:0)
		{
			if (db_num_rows(res) > 0)
			{
				do
				{
					new on = 0, rk, nm[MAX_PLAYER_NAME + 1];
					db_get_field(res, 0, nm, sizeof nm);
					db_get_field(res, 1, f, sizeof f);
					rk = strval(f);
					for (new i = 0; i < MAX_PLAYERS; i++)
					{
						if (!IsPlayerConnected(i)) continue;
						GetPlayerName(i, pname, sizeof pname);
						if (!strcmp(pname, nm, true)) { on = 1; break; }
					}
					Fac_RankName(fac, rk, rname, sizeof rname);
					format(line, sizeof line, "%s%s (%d) - %s%s\n", (on ? ("{33CC33}") : ("{AAAAAA}")), rname, rk, nm, (on ? (" {FFFFFF}[en ligne]") : ("")));
					strcat(buf, line, sizeof buf);
					rows++;
				}
				while (db_next_row(res));
			}
			db_free_result(res);
		}
		if (!rows) format(buf, sizeof buf, "Aucun membre.");
		ShowPlayerDialog(playerid, 0, DIALOG_STYLE_MSGBOX, fname, buf, "Fermer", "");
	}
	else if (!strcmp(opt, "quit", true))
	{
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		if (strcmp(tok, "confirm", true) != 0)
		{
			Fx_Msg(playerid, FACX_COL_INFO, "Usage : /faction quit confirm");
			return 1;
		}
		new lg[144];
		GetPlayerName(playerid, pname, sizeof pname);
		Fac_RankName(fac, g_FacRank[playerid], rname, sizeof rname);
		format(msg, sizeof msg, "Vous avez quitte %s (grade %s, %d).", fname, rname, g_FacRank[playerid]);
		format(lg, sizeof lg, "%s a quitte %s (grade %s, %d).", pname, fname, rname, g_FacRank[playerid]);
		Fx_Log(lg);
		Fac_Set(playerid, FACTION_NONE, 1);
		Fx_Msg(playerid, FACX_COL_INFO, msg);
	}
	else if (!strcmp(opt, "offlinekick", true))
	{
		if (!Fx_CanManage(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre au moins grade %d pour utiliser cette commande.", minRank);
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		if (!tok[0])
		{
			Fx_Msg(playerid, FACX_COL_INFO, "Usage : /faction offlinekick [pseudo exact]");
			return 1;
		}
		for (new i = 0; i < MAX_PLAYERS; i++)
		{
			if (!IsPlayerConnected(i)) continue;
			GetPlayerName(i, pname, sizeof pname);
			if (!strcmp(pname, tok, true))
			{
				Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur est en ligne. Utilisez '/faction kick'.");
				return 1;
			}
		}
		new esc[60], query[200], f[12], ok = 0;
		Fac_Esc(tok, esc, sizeof esc);
		format(query, sizeof query, "SELECT faction, rank FROM faction_members WHERE name = '%s' LIMIT 1", esc);
		new DBResult:res = db_query(g_FacDB, query);
		if (res != DBResult:0)
		{
			if (db_num_rows(res) > 0)
			{
				db_get_field(res, 0, f, sizeof f);
				new ofac = strval(f);
				db_get_field(res, 1, f, sizeof f);
				new orank = strval(f);
				if (ofac != fac) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur ne fait pas partie de votre faction.");
				else if (orank > g_FacRank[playerid]) Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur a un grade plus eleve que vous.");
				else ok = 1;
			}
			else Fx_Msg(playerid, FACX_COL_ERR, "Aucun membre de ce nom dans la base.");
			db_free_result(res);
		}
		if (ok)
		{
			new lg[144];
			format(query, sizeof query, "DELETE FROM faction_members WHERE name = '%s' AND faction = %d", esc, fac);
			db_free_result(db_query(g_FacDB, query));
			format(msg, sizeof msg, "Vous avez vire %s (hors ligne) de votre faction.", tok);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
			GetPlayerName(playerid, pname, sizeof pname);
			format(lg, sizeof lg, "%s a vire %s (hors ligne) de %s.", pname, tok, fname);
			Fx_Log(lg);
		}
	}
	else if (!strcmp(opt, "skin", true))
	{
		if (!Fx_IsLeader(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre grade %d pour utiliser cette commande.", Fac_RankCount(fac));
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		new tok2[12];
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		Bank_NextToken(cmdtext, idx, tok2, sizeof tok2);
		if (!tok[0] || !tok2[0])
		{
			Fx_Msg(playerid, 0xFFFFFFFF, "Skins de la faction :");
			for (new i = 0; i < MAX_FACTION_SKINS; i++)
			{
				if (g_FxSkin[fac][i] == 0) format(msg, sizeof msg, "Skin %d : (aucun)", i + 1);
				else format(msg, sizeof msg, "Skin %d : %d", i + 1, g_FxSkin[fac][i]);
				Fx_Msg(playerid, 0xAAAAAAFF, msg);
			}
			format(msg, sizeof msg, "Usage : /faction skin [emplacement (1-%d)] [skinid]", MAX_FACTION_SKINS);
			Fx_Msg(playerid, FACX_COL_INFO, msg);
			return 1;
		}
		new slot = strval(tok), skin = strval(tok2);
		if (slot < 1 || slot > MAX_FACTION_SKINS) Fx_Msg(playerid, FACX_COL_ERR, "Emplacement invalide.");
		else if (skin < 0 || skin > 311) Fx_Msg(playerid, FACX_COL_ERR, "Skin invalide (0-311).");
		else
		{
			slot--;
			g_FxSkin[fac][slot] = skin;
			Fac_SaveSkin(fac, slot);
			format(msg, sizeof msg, "Emplacement %d : skin %d enregistre.", slot + 1, skin);
			Fx_Msg(playerid, FACX_COL_OK, msg);
		}
	}
	else if (!strcmp(opt, "rankname", true))
	{
		if (!Fx_IsLeader(playerid))
		{
			format(msg, sizeof msg, "Vous devez etre grade %d pour utiliser cette commande.", Fac_RankCount(fac));
			Fx_Msg(playerid, FACX_COL_ERR, msg);
			return 1;
		}
		new tok2[32];
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		Fx_Rest(cmdtext, idx, tok2, sizeof tok2);
		if (!tok[0] || !tok2[0])
		{
			Fx_Msg(playerid, 0xFFFFFFFF, "Noms des grades :");
			for (new i = 1; i <= Fac_RankCount(fac); i++)
			{
				format(msg, sizeof msg, "Grade %d : %s", i, g_FxRankName[fac][i]);
				Fx_Msg(playerid, 0xAAAAAAFF, msg);
			}
			format(msg, sizeof msg, "Usage : /faction rankname [grade (1-%d)] [nom]", Fac_RankCount(fac));
			Fx_Msg(playerid, FACX_COL_INFO, msg);
			return 1;
		}
		new rk = strval(tok);
		if (rk < 1 || rk > Fac_RankCount(fac)) Fx_Msg(playerid, FACX_COL_ERR, "Grade invalide.");
		else
		{
			format(g_FxRankName[fac][rk], 32, "%s", tok2);
			Fac_SaveRank(fac, rk);
			format(msg, sizeof msg, "Grade %d renomme en '%s'.", rk, tok2);
			Fx_Msg(playerid, FACX_COL_OK, msg);
		}
	}
	else
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Option inconnue. /faction pour la liste.");
	}
	return 1;
}

// ------------------------------------------------------------
//  Commandes staff : /createfaction /editfaction /removefaction /setfaction
// ------------------------------------------------------------
stock Fx_StaffOnly(playerid)
{
	if (Admin_Level(playerid) < FACTION_LVL_MANAGE)
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Vous n'etes pas autorise a utiliser cette commande.");
		return 0;
	}
	return 1;
}

stock Fx_CmdCreate(playerid, const cmdtext[], idx)
{
	if (!Fx_StaffOnly(playerid)) return 1;
	new tok[16], name[48], msg[144];
	Bank_NextToken(cmdtext, idx, tok, sizeof tok);
	Fx_Rest(cmdtext, idx, name, sizeof name);
	if (!tok[0] || !name[0])
	{
		Fx_Msg(playerid, FACX_COL_INFO, "Usage : /createfaction [type] [nom]");
		Fx_Msg(playerid, 0xAAAAAAFF, "Types : police, medic, news, government, hitman, federal, mechanic, terrorist, army, cardealer, burger, taxi");
		return 1;
	}
	new type = Fx_TypeFromName(tok);
	if (type == -1)
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Type invalide.");
		return 1;
	}
	for (new i = 1; i < MAX_FACTIONS; i++)
	{
		if (!g_FxExists[i])
		{
			new aname[MAX_PLAYER_NAME + 1];
			Fac_Setup(i, name, type);
			Fx_RPName(playerid, aname, sizeof aname);
			format(msg, sizeof msg, "AdmCmd: %s a cree une faction (%s) nommee '%s' (ID %d).", aname, g_FxTypeNames[type], name, i);
			Fx_StaffMsg(msg);
			format(msg, sizeof msg, "L'ID de cette faction est %d. /editfaction %d pour la configurer.", i, i);
			Fx_Msg(playerid, 0xFFFFFFFF, msg);
			return 1;
		}
	}
	Fx_Msg(playerid, FACX_COL_ERR, "Nombre maximum de factions atteint.");
	return 1;
}

stock Fx_CmdEdit(playerid, const cmdtext[], idx)
{
	if (!Fx_StaffOnly(playerid)) return 1;
	new tid[8], opt[14], val[48], msg[144];
	Bank_NextToken(cmdtext, idx, tid, sizeof tid);
	Bank_NextToken(cmdtext, idx, opt, sizeof opt);
	new fac = strval(tid);
	if (!tid[0] || !opt[0])
	{
		Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] [option] [valeur]");
		Fx_Msg(playerid, 0xFFFFFFFF, "Options : name, shortname, type, color, rankcount, rankname, skin, paycheck, leader");
		return 1;
	}
	if (!Fac_Exists(fac))
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Faction invalide.");
		return 1;
	}

	new aname[MAX_PLAYER_NAME + 1];
	Fx_RPName(playerid, aname, sizeof aname);

	if (!strcmp(opt, "name", true))
	{
		Fx_Rest(cmdtext, idx, val, sizeof val);
		if (!val[0]) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] name [texte]");
		format(g_FxName[fac], 48, "%s", val);
		Fac_SaveFaction(fac);
		format(msg, sizeof msg, "AdmCmd: %s a defini le nom de la faction %d : '%s'.", aname, fac, val);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "shortname", true))
	{
		Fx_Rest(cmdtext, idx, val, sizeof val);
		if (!val[0]) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] shortname [texte | None]");
		format(g_FxShort[fac], 24, "%s", val);
		Fac_SaveFaction(fac);
		format(msg, sizeof msg, "AdmCmd: %s a defini le sigle de la faction %d : '%s'.", aname, fac, val);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "type", true))
	{
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		new type = Fx_TypeFromName(val);
		if (!val[0] || type == -1) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] type [police|medic|news|government|hitman|federal|mechanic|terrorist|army|cardealer|burger|taxi]");
		g_FxType[fac] = type;
		Fac_SaveFaction(fac);
		format(msg, sizeof msg, "AdmCmd: %s a defini le type de la faction %d : %s.", aname, fac, g_FxTypeNames[type]);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "color", true))
	{
		new ok;
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		new col = Fx_ParseColor(val, ok);
		if (!val[0] || !ok) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] color [RRGGBB ou 0xRRGGBBAA]");
		g_FxColor[fac] = col;
		Fac_SaveFaction(fac);
		format(msg, sizeof msg, "AdmCmd: %s a defini la couleur de la faction %d : {%06x}%s", aname, fac, (col >>> 8) & 0xFFFFFF, val);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "rankcount", true))
	{
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		new cnt = strval(val), old = g_FxRankCount[fac];
		if (!val[0] || cnt < 2 || cnt > MAX_FACTION_RANKS)
		{
			format(msg, sizeof msg, "Usage : /editfaction [id] rankcount [2-%d]", MAX_FACTION_RANKS);
			return Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
		g_FxRankCount[fac] = cnt;
		Fac_SaveFaction(fac);
		for (new r = old + 1; r <= cnt; r++) Fac_SaveRank(fac, r);
		if (cnt < old)
		{
			new query[120];
			format(query, sizeof query, "UPDATE faction_members SET rank = %d WHERE faction = %d AND rank > %d", cnt, fac, cnt);
			db_free_result(db_query(g_FacDB, query));
			for (new i = 0; i < MAX_PLAYERS; i++)
			{
				if (IsPlayerConnected(i) && g_AuthLogged[i] && Fac_Get(i) == fac && g_FacRank[i] > cnt) g_FacRank[i] = cnt;
			}
		}
		format(msg, sizeof msg, "AdmCmd: %s a defini le nombre de grades de la faction %d : %d.", aname, fac, cnt);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "rankname", true))
	{
		new tk[8];
		Bank_NextToken(cmdtext, idx, tk, sizeof tk);
		Fx_Rest(cmdtext, idx, val, sizeof val);
		new rk = strval(tk);
		if (!tk[0] || !val[0] || rk < 1 || rk > g_FxRankCount[fac])
		{
			format(msg, sizeof msg, "Usage : /editfaction [id] rankname [grade (1-%d)] [nom]", g_FxRankCount[fac]);
			return Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
		format(g_FxRankName[fac][rk], 32, "%s", val);
		Fac_SaveRank(fac, rk);
		format(msg, sizeof msg, "AdmCmd: %s a nomme le grade %d de la faction %d : '%s'.", aname, rk, fac, val);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "skin", true))
	{
		new tk[8];
		Bank_NextToken(cmdtext, idx, tk, sizeof tk);
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		new slot = strval(tk), skin = strval(val);
		if (!tk[0] || !val[0] || slot < 1 || slot > MAX_FACTION_SKINS || skin < 0 || skin > 311)
		{
			format(msg, sizeof msg, "Usage : /editfaction [id] skin [emplacement (1-%d)] [skinid (0-311)]", MAX_FACTION_SKINS);
			return Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
		slot--;
		g_FxSkin[fac][slot] = skin;
		Fac_SaveSkin(fac, slot);
		format(msg, sizeof msg, "AdmCmd: %s a defini le skin %d de la faction %d : %d.", aname, slot + 1, fac, skin);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "paycheck", true))
	{
		new tk[8];
		Bank_NextToken(cmdtext, idx, tk, sizeof tk);
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		new rk = strval(tk), amount = strval(val);
		if (!tk[0] || !val[0] || rk < 1 || rk > g_FxRankCount[fac] || amount < 0 || amount > 100000)
		{
			format(msg, sizeof msg, "Usage : /editfaction [id] paycheck [grade (1-%d)] [montant (0-100000)]", g_FxRankCount[fac]);
			return Fx_Msg(playerid, FACX_COL_INFO, msg);
		}
		g_FxPay[fac][rk] = amount;
		Fac_SaveRank(fac, rk);
		format(msg, sizeof msg, "AdmCmd: %s a defini le salaire du grade %d de la faction %d : $%d.", aname, rk, fac, amount);
		Fx_StaffMsg(msg);
	}
	else if (!strcmp(opt, "leader", true))
	{
		Bank_NextToken(cmdtext, idx, val, sizeof val);
		if (!val[0]) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /editfaction [id] leader [pseudo]");
		format(g_FxLeader[fac], MAX_PLAYER_NAME + 1, "%s", val);
		Fac_SaveFaction(fac);
		format(msg, sizeof msg, "AdmCmd: %s a defini le chef de la faction %d : %s.", aname, fac, val);
		Fx_StaffMsg(msg);
	}
	else Fx_Msg(playerid, FACX_COL_ERR, "Option inconnue. /editfaction pour la liste.");
	return 1;
}

stock Fx_CmdRemove(playerid, const cmdtext[], idx)
{
	if (!Fx_StaffOnly(playerid)) return 1;
	new tid[8], msg[144];
	Bank_NextToken(cmdtext, idx, tid, sizeof tid);
	new fac = strval(tid);
	if (!tid[0]) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /removefaction [id]");
	if (!Fac_Exists(fac)) return Fx_Msg(playerid, FACX_COL_ERR, "Faction invalide.");

	// joueurs en ligne : retires de la faction
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || !g_AuthLogged[i]) continue;
		if (Fac_Get(i) == fac)
		{
			Fac_Set(i, FACTION_NONE, 1);
			Fx_Msg(i, FACX_COL_ERR, "La faction dont vous faisiez partie a ete supprimee par un administrateur.");
		}
		if (g_FxOffer[i] != INVALID_PLAYER_ID && g_FxOfferFac[i] == fac) g_FxOffer[i] = INVALID_PLAYER_ID;
	}
	// vestiaires de la faction
	for (new s = 0; s < LOCKER_MAX; s++)
	{
		if (g_LkUsed[s] && g_LkFac[s] == fac) Locker_Remove(g_LkId[s]);
	}

	new query[100], aname[MAX_PLAYER_NAME + 1], fname[48];
	format(fname, sizeof fname, "%s", g_FxName[fac]);
	format(query, sizeof query, "DELETE FROM faction_members WHERE faction = %d", fac);
	db_free_result(db_query(g_FacDB, query));
	format(query, sizeof query, "DELETE FROM factionranks WHERE faction = %d", fac);
	db_free_result(db_query(g_FacDB, query));
	format(query, sizeof query, "DELETE FROM factionskins WHERE faction = %d", fac);
	db_free_result(db_query(g_FacDB, query));
	format(query, sizeof query, "DELETE FROM factions WHERE id = %d", fac);
	db_free_result(db_query(g_FacDB, query));
	Fac_ClearSlot(fac);

	Fx_RPName(playerid, aname, sizeof aname);
	format(msg, sizeof msg, "AdmCmd: %s a supprime la faction %d (%s).", aname, fac, fname);
	Fx_StaffMsg(msg);
	return 1;
}

stock Fx_CmdSetFaction(playerid, const cmdtext[], idx)
{
	if (!Fx_StaffOnly(playerid)) return 1;
	new ptok[24], ftok[8], rtok[8], msg[144];
	Bank_NextToken(cmdtext, idx, ptok, sizeof ptok);
	Bank_NextToken(cmdtext, idx, ftok, sizeof ftok);
	Bank_NextToken(cmdtext, idx, rtok, sizeof rtok);
	new t = Fx_Find(ptok), fac = strval(ftok);
	if (!ptok[0] || !ftok[0]) return Fx_Msg(playerid, FACX_COL_INFO, "Usage : /setfaction [joueur] [id faction (0 = aucune)] [grade]");
	if (t == INVALID_PLAYER_ID) return Fx_Msg(playerid, FACX_COL_ERR, "Joueur introuvable ou deconnecte.");
	if (!g_AuthLogged[t]) return Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur ne s'est pas encore connecte.");
	if (fac != FACTION_NONE && !Fac_Exists(fac)) return Fx_Msg(playerid, FACX_COL_ERR, "Faction invalide.");
	if (Admin_IsOwner(t) && !Admin_IsOwner(playerid)) return Fx_Msg(playerid, FACX_COL_ERR, "Ce joueur est intouchable.");

	new aname[MAX_PLAYER_NAME + 1], tname[MAX_PLAYER_NAME + 1], rname[32], fname[48];
	Fx_RPName(playerid, aname, sizeof aname);
	GetPlayerName(t, tname, sizeof tname);

	if (fac == FACTION_NONE)
	{
		Fac_Set(t, FACTION_NONE, 1);
		format(msg, sizeof msg, "%s vous a retire de votre faction.", aname);
		Fx_Msg(t, FACX_COL_INFO, msg);
		format(msg, sizeof msg, "AdmCmd: %s a retire %s de sa faction.", aname, tname);
		Fx_StaffMsg(msg);
		return 1;
	}
	new rk = (rtok[0] ? strval(rtok) : Fac_RankCount(fac));
	if (rk < 1 || rk > Fac_RankCount(fac))
	{
		format(msg, sizeof msg, "Grade invalide (1 a %d).", Fac_RankCount(fac));
		return Fx_Msg(playerid, FACX_COL_ERR, msg);
	}
	Fac_Set(t, fac, rk);
	Fac_Name(fac, fname, sizeof fname);
	Fac_RankName(fac, rk, rname, sizeof rname);
	format(msg, sizeof msg, "%s vous a nomme %s dans %s.", aname, rname, fname);
	Fx_Msg(t, FACX_COL_INFO, msg);
	format(msg, sizeof msg, "AdmCmd: %s a nomme %s au grade %s dans %s.", aname, tname, rname, fname);
	Fx_StaffMsg(msg);
	return 1;
}

// ------------------------------------------------------------
//  /factions (liste) et /effectifs (membres en ligne)
// ------------------------------------------------------------
stock Fx_CmdList(playerid)
{
	new buf[1800], line[140], n = 0;
	buf[0] = 0;
	for (new f = 1; f < MAX_FACTIONS; f++)
	{
		if (!g_FxExists[f]) continue;
		new col = g_FxColor[f];
		if (col == -1 || col == -256 || col == 0) col = 0xC8C8C8FF;
		if (g_FxType[f] == FACTION_HITMAN && Admin_Level(playerid) < 1)
			format(line, sizeof line, "{FFFFFF}%d\t{%06x}%s{FFFFFF}\tConfidentiel\n", f, (col >>> 8) & 0xFFFFFF, g_FxName[f]);
		else
			format(line, sizeof line, "{FFFFFF}%d\t{%06x}%s{FFFFFF}\t%s\n", f, (col >>> 8) & 0xFFFFFF, g_FxName[f], g_FxLeader[f]);
		strcat(buf, line, sizeof buf);
		n++;
	}
	if (!n) ShowPlayerDialog(playerid, 0, DIALOG_STYLE_MSGBOX, "Factions", "Aucune faction n'a ete creee.", "Fermer", "");
	else
	{
		new full[1900];
		format(full, sizeof full, "ID\tNom\tChef\n%s", buf);
		ShowPlayerDialog(playerid, 0, DIALOG_STYLE_TABLIST_HEADERS, "Factions", full, "Fermer", "");
	}
	return 1;
}

stock Fx_CmdOnline(playerid)
{
	new fac = Fac_Get(playerid);
	if (fac == FACTION_NONE) return Fx_Msg(playerid, FACX_COL_ERR, "Vous ne faites partie d'aucune faction pour le moment.");
	new msg[144], rname[32], nm[MAX_PLAYER_NAME + 1], n = 0;
	format(msg, sizeof msg, "Membres en ligne de %s :", g_FxName[fac]);
	Fx_Msg(playerid, 0xFFFFFFFF, msg);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || !g_AuthLogged[i] || Fac_Get(i) != fac) continue;
		Fx_RPName(i, nm, sizeof nm);
		Fac_RankName(fac, g_FacRank[i], rname, sizeof rname);
		format(msg, sizeof msg, "  %s (%d) - %s [ID %d]", rname, g_FacRank[i], nm, i);
		Fx_Msg(playerid, 0xAAAAAAFF, msg);
		n++;
	}
	format(msg, sizeof msg, "Total : %d joueur(s).", n);
	Fx_Msg(playerid, FACX_COL_INFO, msg);
	return 1;
}

// ------------------------------------------------------------
//  /r (radio de faction) et /d (radio des departements)
// ------------------------------------------------------------
stock Fx_CmdRadio(playerid, const cmdtext[], idx, dept)
{
	new fac = Fac_Get(playerid);
	new text[128];
	Fx_Rest(cmdtext, idx, text, sizeof text);
	if (!text[0])
	{
		if (dept) Fx_Msg(playerid, FACX_COL_INFO, "Usage : /d [radio des departements]");
		else Fx_Msg(playerid, FACX_COL_INFO, "Usage : /r [radio de faction]");
		return 1;
	}
	if (fac == FACTION_NONE) return Fx_Msg(playerid, FACX_COL_ERR, "Vous ne faites partie d'aucune faction pour le moment.");
	if (g_PolCuffed[playerid]) return Fx_Msg(playerid, FACX_COL_ERR, "Vous ne pouvez pas utiliser la radio etant menotte.");

	new prefix[100], rname[32], nm[MAX_PLAYER_NAME + 1], tag[24];
	Fx_RPName(playerid, nm, sizeof nm);
	Fac_RankName(fac, g_FacRank[playerid], rname, sizeof rname);
	if (!strcmp(g_FxShort[fac], "None", true)) format(tag, sizeof tag, "%s", g_FxName[fac]);
	else format(tag, sizeof tag, "%s", g_FxShort[fac]);

	if (dept)
	{
		new t = g_FxType[fac];
		if (t != FACTION_POLICE && t != FACTION_MEDIC && t != FACTION_GOVERNMENT && t != FACTION_FEDERAL && t != FACTION_ARMY)
			return Fx_Msg(playerid, FACX_COL_ERR, "Votre faction n'est pas autorisee a utiliser la radio des departements.");
		format(prefix, sizeof prefix, "** [%s] %s:", tag, nm);
		Fx_Chat(1, fac, FACX_COL_RADIO, prefix, text);
	}
	else
	{
		format(prefix, sizeof prefix, "(( [%s] %s %s:", tag, rname, nm);
		Fx_Chat(0, fac, FACX_COL_FAC, prefix, text);
	}
	return 1;
}

// ------------------------------------------------------------
//  /changefskin <emplacement> : met un skin de faction (pres d'un vestiaire de sa faction)
// ------------------------------------------------------------
stock Fx_CmdChangeSkin(playerid, const cmdtext[], idx)
{
	new fac = Fac_Get(playerid), tok[8], msg[144];
	if (fac == FACTION_NONE) return Fx_Msg(playerid, FACX_COL_ERR, "Vous ne faites partie d'aucune faction pour le moment.");
	new s = Locker_Find(playerid);
	if (s == -1 || g_LkFac[s] != fac) return Fx_Msg(playerid, FACX_COL_ERR, "Vous devez etre pres d'un vestiaire de votre faction.");
	Bank_NextToken(cmdtext, idx, tok, sizeof tok);
	if (!tok[0])
	{
		Fx_Msg(playerid, 0xFFFFFFFF, "Skins de la faction :");
		for (new i = 0; i < MAX_FACTION_SKINS; i++)
		{
			if (g_FxSkin[fac][i] == 0) continue;
			format(msg, sizeof msg, "  %d : skin %d", i + 1, g_FxSkin[fac][i]);
			Fx_Msg(playerid, 0xAAAAAAFF, msg);
		}
		Fx_Msg(playerid, FACX_COL_INFO, "Usage : /changefskin [emplacement]");
		return 1;
	}
	new slot = strval(tok) - 1;
	if (slot < 0 || slot >= MAX_FACTION_SKINS || g_FxSkin[fac][slot] == 0) return Fx_Msg(playerid, FACX_COL_ERR, "Emplacement vide ou invalide.");
	SetPlayerSkin(playerid, g_FxSkin[fac][slot]);
	Fx_Msg(playerid, FACX_COL_OK, "Tenue changee.");
	return 1;
}

// ------------------------------------------------------------
//  Salaire de faction (verse sur le compte bancaire)
// ------------------------------------------------------------
public FacX_Pay()
{
	new msg[96];
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || !g_AuthLogged[i] || !g_BankLoaded[i]) continue;
		new fac = Fac_Get(i);
		if (fac == FACTION_NONE) continue;
		new rk = g_FacRank[i];
		if (rk < 1 || rk > MAX_FACTION_RANKS) continue;
		new pay = g_FxPay[fac][rk];
		if (pay <= 0) continue;
		if (g_BankBalance[i] > BANK_MAX_MONEY - pay) continue;
		g_BankBalance[i] += pay;
		Bank_AddHistory(i, "Salaire de faction", pay);
		Bank_SavePlayer(i);
		format(msg, sizeof msg, "Salaire de faction : +$%d verse sur votre compte bancaire.", pay);
		SendClientMessage(i, FACX_COL_OK, msg);
	}
	return 1;
}

// ------------------------------------------------------------
//  Hooks
// ------------------------------------------------------------
stock FacX_OnInit()
{
	SetTimer("FacX_Pay", FACX_PAY_INTERVAL_MS, true);
	return 1;
}

stock FacX_OnConnect(playerid)
{
	g_FxOffer[playerid] = INVALID_PLAYER_ID;
	g_FxOfferFac[playerid] = FACTION_NONE;
	return 1;
}

stock FacX_OnDisconnect(playerid)
{
	g_FxOffer[playerid] = INVALID_PLAYER_ID;
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (g_FxOffer[i] == playerid) g_FxOffer[i] = INVALID_PLAYER_ID;
	}
	return 1;
}

// Reponse a l'invitation de faction
stock FacX_OnDialog(playerid, dialogid, response)
{
	if (dialogid != FACX_DIALOG_INVITE) return 0;
	new inviter = g_FxOffer[playerid], fac = g_FxOfferFac[playerid], msg[144], nm[MAX_PLAYER_NAME + 1];
	g_FxOffer[playerid] = INVALID_PLAYER_ID;
	if (inviter == INVALID_PLAYER_ID || !IsPlayerConnected(inviter) || !Fac_Exists(fac) || Fac_Get(inviter) != fac)
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Cette invitation n'est plus valide.");
		return 1;
	}
	Fx_RPName(playerid, nm, sizeof nm);
	if (!response)
	{
		format(msg, sizeof msg, "%s a refuse votre invitation.", nm);
		Fx_Msg(inviter, FACX_COL_ERR, msg);
		return 1;
	}
	if (Fac_Get(playerid) != FACTION_NONE)
	{
		Fx_Msg(playerid, FACX_COL_ERR, "Vous faites deja partie d'une faction.");
		return 1;
	}
	Fac_Set(playerid, fac, 1);
	format(msg, sizeof msg, "Vous avez rejoint %s.", g_FxName[fac]);
	Fx_Msg(playerid, FACX_COL_OK, msg);
	format(msg, sizeof msg, "(( %s a rejoint la faction. ))", nm);
	Fx_SendFaction(fac, FACX_COL_FAC, msg);
	GetPlayerName(playerid, nm, sizeof nm);
	format(msg, sizeof msg, "%s a rejoint %s (invite par ID %d).", nm, g_FxName[fac], inviter);
	Fx_Log(msg);
	return 1;
}

// Retourne 1 si la commande a ete geree
stock FacX_OnCommand(playerid, const cmdtext[])
{
	new idx = 0;
	if (cmdtext[0] != '/') return 0;
	if (!g_AuthLogged[playerid])
	{
		// commandes de faction reservees aux joueurs connectes : on laisse les autres modules decider
		return 0;
	}
	if (Fx_IsCmd(cmdtext, "/faction", idx) || Fx_IsCmd(cmdtext, "/corporation", idx)) return Fx_CmdFaction(playerid, cmdtext, idx);
	if (Fx_IsCmd(cmdtext, "/factions", idx) || Fx_IsCmd(cmdtext, "/corporations", idx))
	{
		Fx_CmdList(playerid);
		return 1;
	}
	if (Fx_IsCmd(cmdtext, "/effectifs", idx))
	{
		Fx_CmdOnline(playerid);
		return 1;
	}
	if (Fx_IsCmd(cmdtext, "/r", idx)) return Fx_CmdRadio(playerid, cmdtext, idx, 0);
	if (Fx_IsCmd(cmdtext, "/d", idx)) return Fx_CmdRadio(playerid, cmdtext, idx, 1);
	if (Fx_IsCmd(cmdtext, "/changefskin", idx)) return Fx_CmdChangeSkin(playerid, cmdtext, idx);
	if (Fx_IsCmd(cmdtext, "/createfaction", idx) || Fx_IsCmd(cmdtext, "/creerfaction", idx)) return Fx_CmdCreate(playerid, cmdtext, idx);
	if (Fx_IsCmd(cmdtext, "/editfaction", idx) || Fx_IsCmd(cmdtext, "/modifierfaction", idx)) return Fx_CmdEdit(playerid, cmdtext, idx);
	if (Fx_IsCmd(cmdtext, "/removefaction", idx) || Fx_IsCmd(cmdtext, "/supprimerfaction", idx)) return Fx_CmdRemove(playerid, cmdtext, idx);
	if (Fx_IsCmd(cmdtext, "/setfaction", idx)) return Fx_CmdSetFaction(playerid, cmdtext, idx);
	return 0;
}

// Gouvernement : constantes et etat (utilises par la boutique ; voir module GOUVERNEMENT)
#define GOV_DIALOG_GIVE       9640
#define GOV_DIALOG_TAKE       9641
#define GOV_RANGE             5.0
#define GOV_RANK_TAX          3
#define GOV_RANK_SUBSIDY      4
#define GOV_TAX_MAX           30
#define GOV_SUBSIDY_MAX       500000
#define GOV_COL               0xFFCC33FF
#define GOV_COL_ERR           0xFF4444FF
#define GOV_COL_OK            0x33CC33FF

#define LIC_DRIVE             0
#define LIC_WEAPON            1
#define LIC_TRUCK             2
#define LIC_BOAT              3
#define LIC_COUNT             4

new g_LicKey[LIC_COUNT][14] = { "conduire", "armes", "poidslourds", "navire" };
new g_LicName[LIC_COUNT][28] = { "Permis de conduire", "Permis port d'armes", "Permis poids lourds", "Permis navire" };

new g_GovTax = 5;            // TVA en %
new g_GovTreasury = 0;       // caisse de l'Etat
new g_GovTarget[MAX_PLAYERS];

// ============================================================
//  BOUTIQUE 24/7
//  Relie a la page de l'application : assets/shop/index.html
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9590 ouvrir / 9591 mise a jour /
//                      9592 fermer, caption "@shop", info = JSON)
//     {"shop":0,"shopName":"24/7 Idlewood","cash":5000,"balance":0,"card":1,
//      "ok":1,"msg":"","bought":"eau_kirene","qty":2,
//      "items":[{"id":"eau_kirene","price":15,"owned":3}, ...]}
//  client -> serveur : commande de chat cachee
//     /shopact buy <article> <quantite> <cash|card>
//     /shopact refresh | /shopact close
//  Les noms, descriptions et images des articles sont dans la page
//  (accents) ; le serveur ne fait confiance qu'a SES prix.
//  Les articles achetes vont dans l'inventaire (module INVENTAIRE).
// ============================================================

#define SHOP_DIALOG_OPEN      9590
#define SHOP_DIALOG_UPDATE    9591
#define SHOP_DIALOG_CLOSE     9592

#define SHOP_RANGE            3.0         // distance max du comptoir
#define SHOP_MAX_BUY          10          // quantite max par achat
#define SHOP_COOLDOWN_MS      600         // anti-spam entre deux achats
#define SHOP_PICKUP_MODEL     1274        // icone dollar
#define SHOP_BLIP             176         // assets/hud/radar/blips/blip_176.png (panier)

#define SHOP_COL_OK           0x33CC33FF
#define SHOP_COL_ERR          0xFF4444FF
#define SHOP_COL_INFO         0x33CCFFFF

enum E_SHOP
{
	shName[32],
	Float:shX,
	Float:shY,
	Float:shZ
}

// Points de vente (devant l'entree du magasin) - modifie / ajoute a ta guise (/position donne tes coordonnees)
new g_Shops[][E_SHOP] =
{
	{"24/7 Idlewood",           1833.7, -1842.5, 13.58},
	{"24/7 Mulholland",         1000.6,  -920.0, 42.33},
	{"24/7 Las Venturas",       1952.0,  1343.2, 15.37},   // pres du spawn
	{"Superette Angel Pine",   -2103.6, -2342.1, 30.62}
};
new g_ShopPickup[sizeof(g_Shops)];

enum E_SHOPITEM
{
	siItem[24],     // meme cle que l'inventaire (g_InvItems)
	siPrice
}

new g_ShopItems[][E_SHOPITEM] =
{
	{"eau_kirene",       15},
	{"vody",             40},
	{"enceinte_jbl",    300},
	{"apple_watch",     450},
	{"iphone_orange",  1100},
	{"iphone_noir",    1200},
	{"gilet_tactique", 2500}
};

new g_ShopOpen[MAX_PLAYERS];
new g_ShopAt[MAX_PLAYERS];
new g_ShopLast[MAX_PLAYERS];

stock Shop_Find(playerid)
{
	for (new i = 0; i < sizeof(g_Shops); i++)
	{
		if (IsPlayerInRangeOfPoint(playerid, SHOP_RANGE, g_Shops[i][shX], g_Shops[i][shY], g_Shops[i][shZ])) return i;
	}
	return -1;
}

stock Shop_Nearest(playerid)
{
	new best = -1, Float:bd = 999999.0, Float:d;
	for (new i = 0; i < sizeof(g_Shops); i++)
	{
		d = GetPlayerDistanceFromPoint(playerid, g_Shops[i][shX], g_Shops[i][shY], g_Shops[i][shZ]);
		if (d < bd) { bd = d; best = i; }
	}
	return best;
}

stock Shop_ItemIndex(const item[])
{
	if (item[0] == 0) return -1;
	for (new i = 0; i < sizeof(g_ShopItems); i++)
	{
		if (!strcmp(item, g_ShopItems[i][siItem], false)) return i;
	}
	return -1;
}

stock Shop_Send(playerid, dialogid, ok, const msg[], const bought[] = "", qty = 0)
{
	new json[1200], part[96], shop = g_ShopAt[playerid];
	if (shop < 0 || shop >= sizeof(g_Shops)) shop = 0;
	format(json, sizeof json, "{\"shop\":%d,\"shopName\":\"%s\",\"cash\":%d,\"balance\":%d,\"card\":%d,\"ok\":%d,\"msg\":\"%s\",\"bought\":\"%s\",\"qty\":%d,\"max\":%d,\"tax\":%d,\"items\":[",
		shop, g_Shops[shop][shName], GetPlayerMoney(playerid), g_BankBalance[playerid], g_BankLoaded[playerid] ? 1 : 0, ok, msg, bought, qty, SHOP_MAX_BUY, g_GovTax);
	for (new i = 0; i < sizeof(g_ShopItems); i++)
	{
		format(part, sizeof part, "%s{\"id\":\"%s\",\"price\":%d,\"owned\":%d}", (i > 0) ? (",") : (""),
			g_ShopItems[i][siItem], Gov_WithTax(g_ShopItems[i][siPrice]), Inv_GetQty(playerid, g_ShopItems[i][siItem]));
		strcat(json, part, sizeof json);
	}
	strcat(json, "]}", sizeof json);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@shop", json, "OK", "");
}

stock Shop_InteractKey(playerid)
{
	if (g_ShopOpen[playerid]) return 0;
	if (Shop_Find(playerid) == -1) return 0;
	return INTERACT_SHOP * 10;
}

stock Shop_Open(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT)
	{
		SendClientMessage(playerid, SHOP_COL_ERR, "Boutique : descends de ton vehicule d'abord.");
		return 0;
	}
	new s = Shop_Find(playerid);
	if (s == -1)
	{
		new n = Shop_Nearest(playerid), msg[128];
		if (n != -1)
		{
			Gps_Set(playerid, g_Shops[n][shX], g_Shops[n][shY]);
			format(msg, sizeof msg, "Boutique : la plus proche est %s. Le GPS t'y guide.", g_Shops[n][shName]);
			SendClientMessage(playerid, SHOP_COL_INFO, msg);
		}
		return 0;
	}
	g_ShopAt[playerid] = s;
	g_ShopOpen[playerid] = 1;
	Shop_Send(playerid, SHOP_DIALOG_OPEN, 1, "");
	return 1;
}

stock Shop_Close(playerid, notifyClient)
{
	if (!g_ShopOpen[playerid]) return 0;
	g_ShopOpen[playerid] = 0;
	if (notifyClient) ShowPlayerDialog(playerid, SHOP_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@shop", "{}", "OK", "");
	return 1;
}

// /shopact <action> ... : le serveur re-verifie distance, argent et place dans le sac
stock Shop_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new idx = 0, action[12];
	Bank_NextToken(params, idx, action, sizeof action);

	if (!strcmp(action, "close", true))
	{
		g_ShopOpen[playerid] = 0;
		return 1;
	}
	if (!strcmp(action, "refresh", true))
	{
		if (g_ShopOpen[playerid]) Shop_Send(playerid, SHOP_DIALOG_UPDATE, 1, "");
		return 1;
	}
	if (strcmp(action, "buy", true)) return 1;

	new item[24], tok[12], pay[8], msg[96], ok = 0, now = GetTickCount();
	Bank_NextToken(params, idx, item, sizeof item);
	Bank_NextToken(params, idx, tok, sizeof tok);
	Bank_NextToken(params, idx, pay, sizeof pay);
	new qty = strval(tok), si = Shop_ItemIndex(item), shop = Shop_Find(playerid);
	new owned = 0, total = 0;

	if (shop == -1) format(msg, sizeof msg, "Tu es trop loin du comptoir.");
	else if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) format(msg, sizeof msg, "Descends de ton vehicule.");
	else if (g_ShopLast[playerid] != 0 && now - g_ShopLast[playerid] < SHOP_COOLDOWN_MS) format(msg, sizeof msg, "Doucement, patiente une seconde.");
	else if (si == -1) format(msg, sizeof msg, "Article introuvable.");
	else if (qty < 1 || qty > SHOP_MAX_BUY) format(msg, sizeof msg, "Quantite invalide (1 a %d).", SHOP_MAX_BUY);
	else
	{
		owned = Inv_GetQty(playerid, item);
		total = Gov_WithTax(g_ShopItems[si][siPrice]) * qty;
		if (owned + qty > INV_MAX_QTY) format(msg, sizeof msg, "Ton sac est plein pour cet article (%d max).", INV_MAX_QTY);
		else if (!strcmp(pay, "card", true))
		{
			if (!g_BankLoaded[playerid]) format(msg, sizeof msg, "Paiement par carte indisponible.");
			else if (g_BankBalance[playerid] < total) format(msg, sizeof msg, "Solde bancaire insuffisant (%d $).", total);
			else
			{
				g_BankBalance[playerid] -= total;
				Bank_AddHistory(playerid, "Achat en boutique", -total);
				ok = 1;
			}
		}
		else
		{
			if (GetPlayerMoney(playerid) < total) format(msg, sizeof msg, "Pas assez d'argent liquide (%d $).", total);
			else
			{
				GivePlayerMoney(playerid, -total);
				ok = 1;
			}
		}
		if (ok)
		{
			g_ShopLast[playerid] = (now == 0 ? 1 : now);
			Inv_SetQty(playerid, item, owned + qty);
			Bank_SavePlayer(playerid);
			Gov_CollectTax(total);
			format(msg, sizeof msg, "Achat effectue : -%d $", total);
		}
	}

	if (g_ShopOpen[playerid])
	{
		if (shop != -1) g_ShopAt[playerid] = shop;
		Shop_Send(playerid, SHOP_DIALOG_UPDATE, ok, msg, ok ? item : (""), ok ? qty : 0);
	}
	else SendClientMessage(playerid, ok ? SHOP_COL_OK : SHOP_COL_ERR, msg);
	return 1;
}

stock Shop_OnInit()
{
	for (new i = 0; i < sizeof(g_Shops); i++)
	{
		g_ShopPickup[i] = CreatePickup(SHOP_PICKUP_MODEL, 1, g_Shops[i][shX], g_Shops[i][shY], g_Shops[i][shZ], -1);
		Create3DTextLabel("{33CCFF}Boutique\n{FFFFFF}Touche la main pour acheter", 0xFFFFFFFF, g_Shops[i][shX], g_Shops[i][shY], g_Shops[i][shZ] + 0.6, 15.0, 0, 1);
	}
	return 1;
}

stock Shop_OnConnect(playerid)
{
	g_ShopOpen[playerid] = 0;
	g_ShopAt[playerid] = 0;
	g_ShopLast[playerid] = 0;
	return 1;
}

// Retourne 1 si la commande a ete geree
stock Shop_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/shopact ", true, 9))
	{
		Shop_Action(playerid, cmdtext[9]);
		return 1;
	}
	if (!strcmp(cmdtext, "/boutique", true) || !strcmp(cmdtext, "/shop", true))
	{
		Shop_Open(playerid);
		return 1;
	}
	return 0;
}

// ============================================================
//  EMPLOIS + CONTRATS DE TRAVAIL
//  Relie a la page de l'application : assets/job/index.html
// ------------------------------------------------------------
//  Chaque metier a un siege (pickup mallette). Pres du siege, l'icone
//  de main "Contrat" ouvre le contrat de travail a signer (signature au
//  doigt). Une fois sous contrat : prendre le service, suivre le GPS
//  (checkpoints), etre paye a chaque etape + prime de fin de tournee.
//  Plus on fait de tournees, plus le niveau (et la paie) monte.
//
//  serveur -> client : ShowPlayerDialog(9600 ouvrir / 9601 mise a jour /
//                      9602 fermer, caption "@job", info = JSON)
//     contrat  {"mode":"contract","job":1,"my":0,"on":0,"level":1,...}
//     agence   {"mode":"list","my":0,"on":0,"jobs":[{"id":1,...}]}
//  client -> serveur : commande de chat cachee
//     /jobact sign <id> | start | stop | resign | gps <id> | list | refresh | close
//  Commandes joueur : /emplois  /travail  /finservice  /demissionner  /position
//  Donnees : SQLite  scriptfiles/crestwood_jobs.db
// ============================================================

#define JOB_DIALOG_OPEN       9600
#define JOB_DIALOG_UPDATE     9601
#define JOB_DIALOG_CLOSE      9602

#define JOB_NONE              0
#define JOB_LUMBER            1           // bucheron (a pied)
#define JOB_DELIVERY          2           // livreur (Mule)
#define JOB_BUS               3           // chauffeur de bus
#define JOB_GARBAGE           4           // eboueur (Trashmaster)
#define JOB_PIZZA             5           // livreur de pizzas (Pizzaboy)
#define JOB_COUNT             5

#define JOB_RANGE             3.0         // distance du siege pour signer / prendre le service
#define JOB_RESIGN_COOLDOWN   120000      // 2 min entre une demission et un nouveau contrat
#define JOB_LEVEL_ROUTES      10          // tournees par niveau
#define JOB_LEVEL_MAX         5
#define JOB_LEVEL_BONUS       10          // +10 % de paie par niveau
#define JOB_AWAY_MAX_SEC      90          // hors du vehicule de service plus longtemps = fin de service
#define JOB_WAIT_STOP_MS      3000        // arret (chargement / passagers)
#define JOB_WAIT_CUT_MS       4500        // coupe d'un arbre
#define JOB_CP_VEH            5.0
#define JOB_CP_FOOT           1.6
#define JOB_ATTACH_SLOT       7
#define JOB_PICKUP_MODEL      1210        // mallette

#define JOB_COL_OK            0x33CC33FF
#define JOB_COL_ERR           0xFF4444FF
#define JOB_COL_INFO          0x33CCFFFF
#define JOB_COL_PAY           0x7CFC00FF

// Types d'etapes
#define JK_DRIVE              0           // passage en vehicule (retour au depot...)
#define JK_STOP               1           // arret en vehicule (livraison, arret de bus, poubelles)
#define JK_CUT                2           // a pied : couper un arbre (on repart avec du bois)
#define JK_DROP               3           // a pied : deposer le bois porte

enum E_JOB
{
	Float:jbX, Float:jbY, Float:jbZ,               // siege (contrat + prise de service)
	jbModel,                                        // vehicule de service (0 = a pied)
	Float:jbVX, Float:jbVY, Float:jbVZ, Float:jbVA, // apparition du vehicule
	jbBonus,                                        // prime de fin de tournee (niveau 1)
	jbBlip,                                         // icone minimap (assets/hud/radar/blips)
	jbName[24]
}

// Sieges - ajuste les coordonnees en jeu avec /position si besoin
new g_Jobs[JOB_COUNT + 1][E_JOB] =
{
	{    0.0,     0.0,  0.0,   0,     0.0,     0.0,  0.0,   0.0,   0,   0, "Aucun"},
	{-1975.6, -2434.1, 30.62,  0,     0.0,     0.0,  0.0,   0.0, 250,  99, "Bucheron"},
	{ 2183.0, -2265.0, 13.55, 414,  2195.6, -2269.4, 13.8, 225.0, 400, 145, "Livreur"},
	{ 1754.0, -1894.0, 13.56, 431,  1765.0, -1890.0, 13.8, 270.0, 450, 105, "Chauffeur de bus"},
	{ 2183.0, -1985.0, 13.55, 408,  2178.0, -1975.0, 13.8,   0.0, 350,  75, "Eboueur"},
	{ 2105.5, -1806.5, 13.55, 448,  2098.0, -1800.0, 13.4,  90.0, 300, 139, "Livreur de pizzas"}
};

enum E_JSTEP
{
	jsJob,
	jsRel,                    // 1 = coordonnees relatives au siege du metier
	Float:jsX, Float:jsY, Float:jsZ,
	jsKind,
	jsPay                     // paie de l'etape (niveau 1), 0 = rien
}

// Tournees (les etapes d'un meme metier doivent se suivre). La tournee recommence a la fin.
new g_JobSteps[][E_JSTEP] =
{
	// Bucheron - Scierie d'Angel Pine : couper un arbre puis deposer le bois a la scie (x3)
	{JOB_LUMBER,   1,  -18.0,   22.0, 0.0, JK_CUT,    0},
	{JOB_LUMBER,   1,    6.0,   -4.0, 0.0, JK_DROP,  70},
	{JOB_LUMBER,   1,  -26.0,    8.0, 0.0, JK_CUT,    0},
	{JOB_LUMBER,   1,    6.0,   -4.0, 0.0, JK_DROP,  70},
	{JOB_LUMBER,   1,  -12.0,   34.0, 0.0, JK_CUT,    0},
	{JOB_LUMBER,   1,    6.0,   -4.0, 0.0, JK_DROP,  70},

	// Livreur - Crestwood Logistique (Ocean Docks) : livraisons puis retour au depot
	{JOB_DELIVERY, 0, 1832.3, -1849.0, 13.4, JK_STOP, 120},   // 24/7 Idlewood
	{JOB_DELIVERY, 0, 2306.0, -1651.0, 14.3, JK_STOP, 120},   // Ten Green Bottles (Ganton)
	{JOB_DELIVERY, 0, 2421.6, -1225.0, 24.9, JK_STOP, 140},   // Pig Pen
	{JOB_DELIVERY, 0,  812.0, -1622.0, 13.4, JK_STOP, 150},   // Burger Shot Marina
	{JOB_DELIVERY, 0, 2190.0, -2262.0, 13.5, JK_DRIVE,  0},   // retour au depot

	// Chauffeur de bus - Transports de Los Santos (Unity Station)
	{JOB_BUS,      0, 1823.3, -1928.4, 13.4, JK_STOP,  80},
	{JOB_BUS,      0, 1480.5, -1736.0, 13.4, JK_STOP,  80},   // mairie
	{JOB_BUS,      0, 1356.0, -1395.0, 13.4, JK_STOP,  80},   // Market
	{JOB_BUS,      0, 1195.0, -1325.0, 13.4, JK_STOP,  80},   // hopital All Saints
	{JOB_BUS,      0, 1760.0, -1895.0, 13.5, JK_DRIVE,  0},   // terminus

	// Eboueur - Proprete de Los Santos (Willowfield)
	{JOB_GARBAGE,  0, 2440.0, -1660.0, 13.4, JK_STOP,  70},
	{JOB_GARBAGE,  0, 2342.0, -1730.0, 13.4, JK_STOP,  70},
	{JOB_GARBAGE,  0, 2218.0, -1745.0, 13.4, JK_STOP,  70},
	{JOB_GARBAGE,  0, 2085.0, -1750.0, 13.4, JK_STOP,  70},
	{JOB_GARBAGE,  0, 2183.0, -1980.0, 13.5, JK_DRIVE,  0},   // decharge

	// Livreur de pizzas - Well Stacked Pizza (Idlewood)
	{JOB_PIZZA,    0, 2068.0, -1628.6, 13.9, JK_STOP,  60},
	{JOB_PIZZA,    0, 2459.4, -1690.6, 13.5, JK_STOP,  60},
	{JOB_PIZZA,    0, 2495.3, -1688.4, 13.8, JK_STOP,  60},
	{JOB_PIZZA,    0, 2105.5, -1800.0, 13.4, JK_DRIVE,  0}
};

new g_JobFirst[JOB_COUNT + 1];
new g_JobNum[JOB_COUNT + 1];
new g_JobPickup[JOB_COUNT + 1];
new DB:g_JobDB;

new g_JobLoaded[MAX_PLAYERS];
new g_JobOf[MAX_PLAYERS];          // metier sous contrat
new g_JobSigned[MAX_PLAYERS][12];  // date de signature
new g_JobRoutes[MAX_PLAYERS];      // tournees faites dans ce metier (niveau)
new g_JobEarned[MAX_PLAYERS];      // gains totaux dans ce metier
new g_JobOn[MAX_PLAYERS];          // en service
new g_JobStep[MAX_PLAYERS];
new g_JobVeh[MAX_PLAYERS];
new g_JobCarry[MAX_PLAYERS];
new g_JobBusy[MAX_PLAYERS];        // animation / arret en cours (jeton du timer)
new g_JobAway[MAX_PLAYERS];
new g_JobShift[MAX_PLAYERS];       // gains du service en cours
new g_JobResignAt[MAX_PLAYERS];
new g_JobPage[MAX_PLAYERS];        // 0 fermee, >0 contrat du metier, -1 agence

forward Job_StepDone(playerid, token);
forward Job_Tick();

// ------------------------------------------------------------
//  Utilitaires
// ------------------------------------------------------------
stock Job_Valid(job) { return (job >= 1 && job <= JOB_COUNT); }

stock Job_Level(routes)
{
	new lv = 1 + routes / JOB_LEVEL_ROUTES;
	if (lv > JOB_LEVEL_MAX) lv = JOB_LEVEL_MAX;
	return lv;
}

stock Job_PayFor(playerid, base)
{
	return base * (100 + JOB_LEVEL_BONUS * (Job_Level(g_JobRoutes[playerid]) - 1)) / 100;
}

// Paie d'une tournee complete au niveau 1 (etapes + prime)
stock Job_RoutePay(job)
{
	new t = g_Jobs[job][jbBonus];
	for (new i = 0; i < g_JobNum[job]; i++) t += g_JobSteps[g_JobFirst[job] + i][jsPay];
	return t;
}

stock Job_StepPos(job, step, &Float:x, &Float:y, &Float:z)
{
	new s = g_JobFirst[job] + step;
	x = g_JobSteps[s][jsX];
	y = g_JobSteps[s][jsY];
	z = g_JobSteps[s][jsZ];
	if (g_JobSteps[s][jsRel])
	{
		x += g_Jobs[job][jbX];
		y += g_Jobs[job][jbY];
		z += g_Jobs[job][jbZ];
	}
	return s;
}

stock Job_FindHQ(playerid)
{
	for (new j = 1; j <= JOB_COUNT; j++)
	{
		if (IsPlayerInRangeOfPoint(playerid, JOB_RANGE, g_Jobs[j][jbX], g_Jobs[j][jbY], g_Jobs[j][jbZ])) return j;
	}
	return JOB_NONE;
}

stock Job_Msg(playerid, color, const text[]) { return SendClientMessage(playerid, color, text); }

// ------------------------------------------------------------
//  Base de donnees
// ------------------------------------------------------------
stock Job_InitDB()
{
	g_JobDB = db_open("crestwood_jobs.db");
	if (g_JobDB == DB:0)
	{
		print("[EMPLOIS] ERREUR : impossible d'ouvrir crestwood_jobs.db");
		return 0;
	}
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS job_contracts (name TEXT PRIMARY KEY COLLATE NOCASE, job INTEGER NOT NULL DEFAULT 0, signed TEXT)"));
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS job_xp (name TEXT COLLATE NOCASE, job INTEGER, routes INTEGER NOT NULL DEFAULT 0, earned INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (name, job))"));
	print("[EMPLOIS] Base de donnees prete.");
	return 1;
}

stock Job_LoadXP(playerid, job, &routes, &earned)
{
	routes = 0; earned = 0;
	if (!Job_Valid(job)) return 0;
	new name[MAX_PLAYER_NAME + 1], query[160], f[16];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "SELECT routes, earned FROM job_xp WHERE name = '%s' AND job = %d LIMIT 1", name, job);
	new DBResult:res = db_query(g_JobDB, query);
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f); routes = strval(f);
		db_get_field(res, 1, f, sizeof f); earned = strval(f);
	}
	db_free_result(res);
	return 1;
}

stock Job_SaveXP(playerid)
{
	if (!g_JobLoaded[playerid] || !Job_Valid(g_JobOf[playerid])) return 0;
	new name[MAX_PLAYER_NAME + 1], query[200];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "INSERT OR REPLACE INTO job_xp (name, job, routes, earned) VALUES ('%s', %d, %d, %d)", name, g_JobOf[playerid], g_JobRoutes[playerid], g_JobEarned[playerid]);
	db_free_result(db_query(g_JobDB, query));
	return 1;
}

stock Job_Load(playerid)
{
	new name[MAX_PLAYER_NAME + 1], query[160], f[16];
	GetPlayerName(playerid, name, sizeof name);
	g_JobOf[playerid] = JOB_NONE;
	g_JobSigned[playerid][0] = 0;
	format(query, sizeof query, "SELECT job, signed FROM job_contracts WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_JobDB, query);
	if (db_num_rows(res) > 0)
	{
		db_get_field(res, 0, f, sizeof f);
		new j = strval(f);
		if (Job_Valid(j))
		{
			g_JobOf[playerid] = j;
			db_get_field(res, 1, g_JobSigned[playerid], 12);
		}
	}
	db_free_result(res);
	Job_LoadXP(playerid, g_JobOf[playerid], g_JobRoutes[playerid], g_JobEarned[playerid]);
	g_JobLoaded[playerid] = 1;
	return 1;
}

// ------------------------------------------------------------
//  Envoi a la page (contrat ou agence pour l'emploi)
// ------------------------------------------------------------
stock Job_Send(playerid, dialogid, ok, const msg[])
{
	new json[1400], name[MAX_PLAYER_NAME + 1], date[12], y, mo, d;
	Fx_RPName(playerid, name, sizeof name);
	getdate(y, mo, d);
	format(date, sizeof date, "%02d/%02d/%04d", d, mo, y);
	new cooldown = 0;
	if (g_JobResignAt[playerid] != 0)
	{
		cooldown = (JOB_RESIGN_COOLDOWN - (GetTickCount() - g_JobResignAt[playerid])) / 1000;
		if (cooldown < 0) cooldown = 0;
	}
	new my = g_JobOf[playerid], lv = Job_Level(g_JobRoutes[playerid]);
	new next = (lv >= JOB_LEVEL_MAX) ? 0 : (JOB_LEVEL_ROUTES - g_JobRoutes[playerid] % JOB_LEVEL_ROUTES);

	if (g_JobPage[playerid] > 0)
	{
		new job = g_JobPage[playerid], routes = 0, earned = 0;
		if (job == my) { routes = g_JobRoutes[playerid]; earned = g_JobEarned[playerid]; }
		else Job_LoadXP(playerid, job, routes, earned);
		format(json, sizeof json, "{\"mode\":\"contract\",\"job\":%d,\"my\":%d,\"on\":%d,\"level\":%d,\"routes\":%d,\"earned\":%d,\"next\":%d,\"shift\":%d,\"bonus\":%d,\"routePay\":%d,\"steps\":%d,\"step\":%d,\"vehicle\":%d,\"levelBonus\":%d,\"player\":\"%s\",\"date\":\"%s\",\"signed\":\"%s\",\"cooldown\":%d,\"ok\":%d,\"msg\":\"%s\"}",
			job, my, g_JobOn[playerid], Job_Level(routes), routes, earned, (job == my) ? next : JOB_LEVEL_ROUTES, g_JobShift[playerid],
			g_Jobs[job][jbBonus], Job_RoutePay(job), g_JobNum[job], g_JobStep[playerid], g_Jobs[job][jbModel], JOB_LEVEL_BONUS,
			name, date, (job == my) ? g_JobSigned[playerid] : (""), cooldown, ok, msg);
	}
	else
	{
		new part[128];
		format(json, sizeof json, "{\"mode\":\"list\",\"my\":%d,\"on\":%d,\"level\":%d,\"routes\":%d,\"earned\":%d,\"shift\":%d,\"player\":\"%s\",\"date\":\"%s\",\"cooldown\":%d,\"ok\":%d,\"msg\":\"%s\",\"jobs\":[",
			my, g_JobOn[playerid], lv, g_JobRoutes[playerid], g_JobEarned[playerid], g_JobShift[playerid], name, date, cooldown, ok, msg);
		for (new j = 1; j <= JOB_COUNT; j++)
		{
			new routes = 0, earned = 0;
			if (j == my) routes = g_JobRoutes[playerid];
			else Job_LoadXP(playerid, j, routes, earned);
			format(part, sizeof part, "%s{\"id\":%d,\"routePay\":%d,\"bonus\":%d,\"steps\":%d,\"vehicle\":%d,\"level\":%d,\"x\":%.1f,\"y\":%.1f}",
				(j > 1) ? (",") : (""), j, Job_RoutePay(j), g_Jobs[j][jbBonus], g_JobNum[j], g_Jobs[j][jbModel], Job_Level(routes), g_Jobs[j][jbX], g_Jobs[j][jbY]);
			strcat(json, part, sizeof json);
		}
		strcat(json, "]}", sizeof json);
	}
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@job", json, "OK", "");
}

// Met a jour la page si elle est ouverte, sinon message dans le chat
stock Job_Reply(playerid, ok, const msg[])
{
	if (g_JobPage[playerid] != 0) Job_Send(playerid, JOB_DIALOG_UPDATE, ok, msg);
	else if (msg[0]) Job_Msg(playerid, ok ? JOB_COL_OK : JOB_COL_ERR, msg);
	return 1;
}

stock Job_InteractKey(playerid)
{
	if (g_JobPage[playerid] != 0) return 0;
	if (Job_FindHQ(playerid) == JOB_NONE) return 0;
	return INTERACT_JOB * 10;
}

stock Job_OpenContract(playerid)
{
	if (!g_AuthLogged[playerid] || !g_JobLoaded[playerid]) return 0;
	new job = Job_FindHQ(playerid);
	if (job == JOB_NONE || GetPlayerState(playerid) != PLAYER_STATE_ONFOOT)
	{
		Job_Msg(playerid, JOB_COL_ERR, "Emplois : va a pied au siege d'un metier (/emplois pour la liste).");
		return 0;
	}
	g_JobPage[playerid] = job;
	Job_Send(playerid, JOB_DIALOG_OPEN, 1, "");
	return 1;
}

stock Job_OpenList(playerid)
{
	if (!g_AuthLogged[playerid] || !g_JobLoaded[playerid]) return 0;
	g_JobPage[playerid] = -1;
	Job_Send(playerid, JOB_DIALOG_OPEN, 1, "");
	return 1;
}

stock Job_ClosePage(playerid, notifyClient)
{
	if (g_JobPage[playerid] == 0) return 0;
	g_JobPage[playerid] = 0;
	if (notifyClient) ShowPlayerDialog(playerid, JOB_DIALOG_CLOSE, DIALOG_STYLE_MSGBOX, "@job", "{}", "OK", "");
	return 1;
}

// ------------------------------------------------------------
//  Contrat
// ------------------------------------------------------------
stock Job_Sign(playerid, job, msg[], msgsize)
{
	if (!Job_Valid(job)) { format(msg, msgsize, "Metier inconnu."); return 0; }
	if (Job_FindHQ(playerid) != job) { format(msg, msgsize, "Signe le contrat au siege de l'entreprise."); return 0; }
	if (g_JobOf[playerid] == job) { format(msg, msgsize, "Tu as deja signe ce contrat."); return 0; }
	if (g_JobOf[playerid] != JOB_NONE) { format(msg, msgsize, "Tu es deja sous contrat : demissionne d'abord."); return 0; }
	if (g_JobResignAt[playerid] != 0 && GetTickCount() - g_JobResignAt[playerid] < JOB_RESIGN_COOLDOWN)
	{
		format(msg, msgsize, "Attends un peu avant de signer un nouveau contrat.");
		return 0;
	}
	new name[MAX_PLAYER_NAME + 1], query[200], y, mo, d;
	GetPlayerName(playerid, name, sizeof name);
	getdate(y, mo, d);
	format(g_JobSigned[playerid], 12, "%02d/%02d/%04d", d, mo, y);
	format(query, sizeof query, "INSERT OR REPLACE INTO job_contracts (name, job, signed) VALUES ('%s', %d, '%s')", name, job, g_JobSigned[playerid]);
	db_free_result(db_query(g_JobDB, query));
	g_JobOf[playerid] = job;
	Job_LoadXP(playerid, job, g_JobRoutes[playerid], g_JobEarned[playerid]);
	format(msg, msgsize, "Contrat signe ! Bienvenue dans l'equipe.");
	return 1;
}

stock Job_Resign(playerid, msg[], msgsize)
{
	if (g_JobOf[playerid] == JOB_NONE) { format(msg, msgsize, "Tu n'as aucun contrat."); return 0; }
	if (g_JobOn[playerid]) Job_Stop(playerid, "");
	Job_SaveXP(playerid);
	new name[MAX_PLAYER_NAME + 1], query[160];
	GetPlayerName(playerid, name, sizeof name);
	format(query, sizeof query, "DELETE FROM job_contracts WHERE name = '%s'", name);
	db_free_result(db_query(g_JobDB, query));
	g_JobOf[playerid] = JOB_NONE;
	g_JobSigned[playerid][0] = 0;
	g_JobRoutes[playerid] = 0;
	g_JobEarned[playerid] = 0;
	new now = GetTickCount();
	g_JobResignAt[playerid] = (now == 0 ? 1 : now);
	format(msg, msgsize, "Tu as demissionne. Ton experience est conservee.");
	return 1;
}

// ------------------------------------------------------------
//  Service
// ------------------------------------------------------------
stock Job_ClearCarry(playerid)
{
	if (IsPlayerAttachedObjectSlotUsed(playerid, JOB_ATTACH_SLOT)) RemovePlayerAttachedObject(playerid, JOB_ATTACH_SLOT);
	if (g_JobCarry[playerid] && GetPlayerSpecialAction(playerid) == SPECIAL_ACTION_CARRY) SetPlayerSpecialAction(playerid, SPECIAL_ACTION_NONE);
	g_JobCarry[playerid] = 0;
	return 1;
}

stock Job_SetCheckpoint(playerid)
{
	new job = g_JobOf[playerid], Float:x, Float:y, Float:z;
	if (g_JobStep[playerid] < 0 || g_JobStep[playerid] >= g_JobNum[job]) g_JobStep[playerid] = 0;
	new s = Job_StepPos(job, g_JobStep[playerid], x, y, z);
	new kind = g_JobSteps[s][jsKind];
	DisablePlayerCheckpoint(playerid);
	SetPlayerCheckpoint(playerid, x, y, z, (kind == JK_CUT || kind == JK_DROP) ? JOB_CP_FOOT : JOB_CP_VEH);
	Gps_Set(playerid, x, y);
	switch (kind)
	{
		case JK_CUT:   GameTextForPlayer(playerid, "~g~Va couper l'arbre indique", 3000, 4);
		case JK_DROP:  GameTextForPlayer(playerid, "~g~Depose le bois a la scie", 3000, 4);
		case JK_STOP:  GameTextForPlayer(playerid, "~g~Rends-toi au prochain arret", 3000, 4);
		default:       GameTextForPlayer(playerid, "~g~Retourne au depot", 3000, 4);
	}
	Job_SendObjectives(playerid);
	return 1;
}

stock Job_Start(playerid, msg[], msgsize)
{
	new job = g_JobOf[playerid];
	if (job == JOB_NONE) { format(msg, msgsize, "Signe d'abord un contrat de travail."); return 0; }
	if (g_JobOn[playerid]) { format(msg, msgsize, "Tu es deja en service."); return 0; }
	if (!IsPlayerInRangeOfPoint(playerid, JOB_RANGE * 2.0, g_Jobs[job][jbX], g_Jobs[job][jbY], g_Jobs[job][jbZ]))
	{
		Gps_Set(playerid, g_Jobs[job][jbX], g_Jobs[job][jbY]);
		format(msg, msgsize, "Prends ton service au siege de ton entreprise (GPS active).");
		return 0;
	}
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) { format(msg, msgsize, "Descends de ton vehicule."); return 0; }

	g_JobOn[playerid] = 1;
	g_JobStep[playerid] = 0;
	g_JobShift[playerid] = 0;
	g_JobBusy[playerid] = 0;
	g_JobAway[playerid] = 0;
	g_JobVeh[playerid] = INVALID_VEHICLE_ID;
	Job_ClearCarry(playerid);

	if (g_Jobs[job][jbModel] != 0)
	{
		new v = CreateVehicle(g_Jobs[job][jbModel], g_Jobs[job][jbVX], g_Jobs[job][jbVY], g_Jobs[job][jbVZ], g_Jobs[job][jbVA], -1, -1, -1);
		if (v == INVALID_VEHICLE_ID || v == 0)
		{
			g_JobOn[playerid] = 0;
			format(msg, msgsize, "Aucun vehicule de service disponible, reessaie.");
			return 0;
		}
		g_JobVeh[playerid] = v;
		SetVehicleNumberPlate(v, "SERVICE");
		SetVehicleVirtualWorld(v, GetPlayerVirtualWorld(playerid));
		LinkVehicleToInterior(v, GetPlayerInterior(playerid));
		PutPlayerInVehicle(playerid, v, 0);
	}
	Job_SetCheckpoint(playerid);
	format(msg, msgsize, "Service commence. Suis le GPS !");
	return 1;
}

stock Job_Stop(playerid, const reason[])
{
	if (!g_JobOn[playerid]) return 0;
	g_JobOn[playerid] = 0;
	g_JobBusy[playerid] = 0;
	DisablePlayerCheckpoint(playerid);
	Gps_Clear(playerid);
	Obj_Hide(playerid);
	Job_ClearCarry(playerid);
	if (IsPlayerConnected(playerid)) TogglePlayerControllable(playerid, 1);
	new v = g_JobVeh[playerid];
	g_JobVeh[playerid] = INVALID_VEHICLE_ID;
	if (v != INVALID_VEHICLE_ID && v != 0) DestroyVehicle(v);
	Job_SaveXP(playerid);
	if (reason[0] && IsPlayerConnected(playerid))
	{
		new m[144];
		format(m, sizeof m, "%s Gains de ce service : %d $.", reason, g_JobShift[playerid]);
		Job_Msg(playerid, JOB_COL_INFO, m);
	}
	return 1;
}

stock Job_Pay(playerid, amount)
{
	if (amount <= 0) return 0;
	GivePlayerMoney(playerid, amount);
	g_JobShift[playerid] += amount;
	g_JobEarned[playerid] += amount;
	new txt[48];
	format(txt, sizeof txt, "~g~+%d $", amount);
	GameTextForPlayer(playerid, txt, 2000, 1);
	return amount;
}

// Etape validee : paie, etape suivante, fin de tournee
stock Job_Complete(playerid)
{
	new job = g_JobOf[playerid];
	new s = g_JobFirst[job] + g_JobStep[playerid];
	Job_Pay(playerid, Job_PayFor(playerid, g_JobSteps[s][jsPay]));
	g_JobStep[playerid]++;
	if (g_JobStep[playerid] >= g_JobNum[job])
	{
		new oldLv = Job_Level(g_JobRoutes[playerid]);
		new bonus = Job_PayFor(playerid, g_Jobs[job][jbBonus]);
		g_JobRoutes[playerid]++;
		Job_Pay(playerid, bonus);
		Job_SaveXP(playerid);
		Bank_SavePlayer(playerid);
		new m[144];
		format(m, sizeof m, "Tournee terminee ! Prime : %d $. Total du service : %d $.", bonus, g_JobShift[playerid]);
		Job_Msg(playerid, JOB_COL_PAY, m);
		new lv = Job_Level(g_JobRoutes[playerid]);
		if (lv > oldLv)
		{
			format(m, sizeof m, "Niveau %d atteint dans ce metier : +%d %% de paie !", lv, JOB_LEVEL_BONUS * (lv - 1));
			Job_Msg(playerid, JOB_COL_OK, m);
		}
		g_JobStep[playerid] = 0;
	}
	Job_SetCheckpoint(playerid);
	return 1;
}

public Job_StepDone(playerid, token)
{
	if (!IsPlayerConnected(playerid) || !g_JobOn[playerid] || g_JobBusy[playerid] != token) return 0;
	g_JobBusy[playerid] = 0;
	TogglePlayerControllable(playerid, 1);
	new job = g_JobOf[playerid];
	new kind = g_JobSteps[g_JobFirst[job] + g_JobStep[playerid]][jsKind];
	if (kind == JK_CUT)
	{
		ClearAnimations(playerid);
		if (IsPlayerAttachedObjectSlotUsed(playerid, JOB_ATTACH_SLOT)) RemovePlayerAttachedObject(playerid, JOB_ATTACH_SLOT);
		// porte le bois coupe jusqu'a la scie
		SetPlayerSpecialAction(playerid, SPECIAL_ACTION_CARRY);
		SetPlayerAttachedObject(playerid, JOB_ATTACH_SLOT, 1463, 1, 0.30, 0.42, 0.0, 0.0, 90.0, 0.0, 0.30, 0.25, 0.30);
		g_JobCarry[playerid] = 1;
	}
	Job_Complete(playerid);
	return 1;
}

stock Job_Wait(playerid, ms)
{
	static s_token = 0;
	s_token++;
	if (s_token <= 0) s_token = 1;
	g_JobBusy[playerid] = s_token;
	TogglePlayerControllable(playerid, 0);
	SetTimerEx("Job_StepDone", ms, false, "ii", playerid, s_token);
	return 1;
}

stock Job_OnCheckpoint(playerid)
{
	if (!g_JobOn[playerid]) return 0;
	if (g_JobBusy[playerid]) return 1;
	new job = g_JobOf[playerid];
	new kind = g_JobSteps[g_JobFirst[job] + g_JobStep[playerid]][jsKind];

	if (kind == JK_CUT || kind == JK_DROP)
	{
		if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) { Job_Msg(playerid, JOB_COL_ERR, "Ce travail se fait a pied."); return 1; }
		if (kind == JK_CUT)
		{
			if (g_JobCarry[playerid]) { Job_Msg(playerid, JOB_COL_ERR, "Depose d'abord le bois que tu portes."); return 1; }
			SetPlayerAttachedObject(playerid, JOB_ATTACH_SLOT, 341, 6);      // tronconneuse en main
			ApplyAnimation(playerid, "CHAINSAW", "WEAPON_csaw", 4.1, 1, 0, 0, 0, 0, 1);
			GameTextForPlayer(playerid, "~y~Coupe du bois...", JOB_WAIT_CUT_MS, 4);
			Job_Wait(playerid, JOB_WAIT_CUT_MS);
			return 1;
		}
		if (!g_JobCarry[playerid]) { Job_Msg(playerid, JOB_COL_ERR, "Tu ne portes pas de bois."); return 1; }
		Job_ClearCarry(playerid);
		ApplyAnimation(playerid, "CARRY", "putdwn", 4.1, 0, 0, 0, 0, 0, 1);
		Job_Complete(playerid);
		return 1;
	}

	// Etapes en vehicule : il faut conduire le vehicule de service
	if (!IsPlayerInVehicle(playerid, g_JobVeh[playerid]) || GetPlayerState(playerid) != PLAYER_STATE_DRIVER)
	{
		Job_Msg(playerid, JOB_COL_ERR, "Tu dois conduire ton vehicule de service.");
		return 1;
	}
	if (kind == JK_STOP)
	{
		switch (job)
		{
			case JOB_BUS:     GameTextForPlayer(playerid, "~y~Montee des passagers...", JOB_WAIT_STOP_MS, 4);
			case JOB_GARBAGE: GameTextForPlayer(playerid, "~y~Ramassage des poubelles...", JOB_WAIT_STOP_MS, 4);
			case JOB_PIZZA:   GameTextForPlayer(playerid, "~y~Livraison de la pizza...", JOB_WAIT_STOP_MS, 4);
			default:          GameTextForPlayer(playerid, "~y~Dechargement...", JOB_WAIT_STOP_MS, 4);
		}
		Job_Wait(playerid, JOB_WAIT_STOP_MS);
		return 1;
	}
	Job_Complete(playerid);
	return 1;
}

public Job_Tick()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || !g_JobOn[i]) continue;
		new v = g_JobVeh[i];
		if (v == INVALID_VEHICLE_ID || v == 0) continue;
		if (IsPlayerInVehicle(i, v)) { g_JobAway[i] = 0; continue; }
		g_JobAway[i]++;
		if (g_JobAway[i] == 1)
		{
			new m[128];
			format(m, sizeof m, "Remonte dans ton vehicule de service, sinon le service s'arrete dans %d s.", JOB_AWAY_MAX_SEC);
			Job_Msg(i, JOB_COL_ERR, m);
		}
		else if (g_JobAway[i] >= JOB_AWAY_MAX_SEC) Job_Stop(i, "Service annule : vehicule abandonne.");
	}
	return 1;
}

// /jobact <action> ... : tout est re-verifie cote serveur
stock Job_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid] || !g_JobLoaded[playerid]) return 0;
	new idx = 0, action[12], tok[8], msg[112], ok = 0;
	Bank_NextToken(params, idx, action, sizeof action);
	Bank_NextToken(params, idx, tok, sizeof tok);

	if (!strcmp(action, "close", true)) { g_JobPage[playerid] = 0; return 1; }
	if (!strcmp(action, "refresh", true)) { if (g_JobPage[playerid] != 0) Job_Send(playerid, JOB_DIALOG_UPDATE, 1, ""); return 1; }
	if (!strcmp(action, "list", true))
	{
		g_JobPage[playerid] = -1;
		Job_Send(playerid, JOB_DIALOG_UPDATE, 1, "");
		return 1;
	}
	if (!strcmp(action, "sign", true)) ok = Job_Sign(playerid, strval(tok), msg, sizeof msg);
	else if (!strcmp(action, "start", true))
	{
		ok = Job_Start(playerid, msg, sizeof msg);
		if (ok) { Job_ClosePage(playerid, true); Job_Msg(playerid, JOB_COL_OK, msg); return 1; }
	}
	else if (!strcmp(action, "stop", true))
	{
		ok = g_JobOn[playerid] ? 1 : 0;
		if (ok) { Job_Stop(playerid, "Fin de service."); format(msg, sizeof msg, "Fin de service."); }
		else format(msg, sizeof msg, "Tu n'es pas en service.");
	}
	else if (!strcmp(action, "resign", true)) ok = Job_Resign(playerid, msg, sizeof msg);
	else if (!strcmp(action, "gps", true))
	{
		new j = strval(tok);
		if (!Job_Valid(j)) format(msg, sizeof msg, "Metier inconnu.");
		else
		{
			Gps_Set(playerid, g_Jobs[j][jbX], g_Jobs[j][jbY]);
			format(msg, sizeof msg, "GPS active vers le siege.");
			ok = 1;
			Job_ClosePage(playerid, true);
			Job_Msg(playerid, JOB_COL_INFO, msg);
			return 1;
		}
	}
	else format(msg, sizeof msg, "Action inconnue.");
	Job_Reply(playerid, ok, msg);
	return 1;
}

stock Job_OnInit()
{
	Job_InitDB();
	for (new j = 0; j <= JOB_COUNT; j++) { g_JobFirst[j] = -1; g_JobNum[j] = 0; }
	for (new i = 0; i < sizeof(g_JobSteps); i++)
	{
		new j = g_JobSteps[i][jsJob];
		if (!Job_Valid(j)) continue;
		if (g_JobFirst[j] == -1) g_JobFirst[j] = i;
		g_JobNum[j]++;
	}
	for (new j = 1; j <= JOB_COUNT; j++)
	{
		if (g_JobNum[j] == 0) { g_JobFirst[j] = 0; printf("[EMPLOIS] ATTENTION : aucune etape pour le metier %d", j); }
		g_JobPickup[j] = CreatePickup(JOB_PICKUP_MODEL, 1, g_Jobs[j][jbX], g_Jobs[j][jbY], g_Jobs[j][jbZ], -1);
		new label[96];
		format(label, sizeof label, "{FFCC33}%s\n{FFFFFF}Touche la main : contrat de travail", g_Jobs[j][jbName]);
		Create3DTextLabel(label, 0xFFFFFFFF, g_Jobs[j][jbX], g_Jobs[j][jbY], g_Jobs[j][jbZ] + 0.6, 15.0, 0, 1);
	}
	SetTimer("Job_Tick", 1000, true);
	return 1;
}

stock Job_OnExit()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i) && g_JobOn[i]) Job_Stop(i, "");
	}
	if (g_JobDB != DB:0) db_close(g_JobDB);
	return 1;
}

stock Job_OnConnect(playerid)
{
	g_JobLoaded[playerid] = 0;
	g_JobOf[playerid] = JOB_NONE;
	g_JobSigned[playerid][0] = 0;
	g_JobRoutes[playerid] = 0;
	g_JobEarned[playerid] = 0;
	g_JobOn[playerid] = 0;
	g_JobStep[playerid] = 0;
	g_JobVeh[playerid] = INVALID_VEHICLE_ID;
	g_JobCarry[playerid] = 0;
	g_JobBusy[playerid] = 0;
	g_JobAway[playerid] = 0;
	g_JobShift[playerid] = 0;
	g_JobResignAt[playerid] = 0;
	g_JobPage[playerid] = 0;
	return 1;
}

stock Job_OnDisconnect(playerid)
{
	if (g_JobOn[playerid]) Job_Stop(playerid, "");
	else Job_SaveXP(playerid);
	g_JobLoaded[playerid] = 0;
	g_JobPage[playerid] = 0;
	return 1;
}

stock Job_OnSpawn(playerid)
{
	if (!g_JobLoaded[playerid] && g_AuthLogged[playerid]) Job_Load(playerid);
	return 1;
}

stock Job_OnDeath(playerid)
{
	Job_ClosePage(playerid, true);
	if (g_JobOn[playerid]) Job_Stop(playerid, "Service interrompu (tu es tombe).");
	return 1;
}

stock Job_OnVehicleDeath(vehicleid)
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (g_JobOn[i] && g_JobVeh[i] == vehicleid)
		{
			g_JobVeh[i] = INVALID_VEHICLE_ID;
			Job_Stop(i, "Service annule : vehicule detruit.");
		}
	}
	return 1;
}

// Personne d'autre ne conduit un vehicule de service
stock Job_OnStateChange(playerid, newstate)
{
	if (newstate != PLAYER_STATE_DRIVER) return 0;
	new v = GetPlayerVehicleID(playerid);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (i != playerid && g_JobOn[i] && g_JobVeh[i] == v)
		{
			RemovePlayerFromVehicle(playerid);
			Job_Msg(playerid, JOB_COL_ERR, "C'est un vehicule de service d'un autre joueur.");
			return 1;
		}
	}
	return 0;
}

// Retourne 1 si la commande a ete geree
stock Job_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/jobact ", true, 8))
	{
		Job_Action(playerid, cmdtext[8]);
		return 1;
	}
	if (!strcmp(cmdtext, "/emplois", true) || !strcmp(cmdtext, "/jobs", true))
	{
		Job_OpenList(playerid);
		return 1;
	}
	if (!strcmp(cmdtext, "/contrat", true))
	{
		Job_OpenContract(playerid);
		return 1;
	}
	if (!strcmp(cmdtext, "/travail", true))
	{
		if (!g_AuthLogged[playerid] || !g_JobLoaded[playerid]) return 1;
		new msg[112];
		new ok = Job_Start(playerid, msg, sizeof msg);
		Job_Msg(playerid, ok ? JOB_COL_OK : JOB_COL_ERR, msg);
		return 1;
	}
	if (!strcmp(cmdtext, "/finservice", true))
	{
		if (!Job_Stop(playerid, "Fin de service.")) Job_Msg(playerid, JOB_COL_ERR, "Tu n'es pas en service.");
		return 1;
	}
	if (!strcmp(cmdtext, "/demissionner", true))
	{
		if (!g_JobLoaded[playerid]) return 1;
		new msg[112];
		new ok = Job_Resign(playerid, msg, sizeof msg);
		Job_Msg(playerid, ok ? JOB_COL_OK : JOB_COL_ERR, msg);
		return 1;
	}
	if (!strcmp(cmdtext, "/position", true))
	{
		new Float:x, Float:y, Float:z, Float:a, m[128];
		GetPlayerPos(playerid, x, y, z);
		GetPlayerFacingAngle(playerid, a);
		format(m, sizeof m, "Position : %.2f, %.2f, %.2f  angle %.1f  (interieur %d, monde %d)", x, y, z, a, GetPlayerInterior(playerid), GetPlayerVirtualWorld(playerid));
		Job_Msg(playerid, JOB_COL_INFO, m);
		printf("[POSITION] %s", m);
		return 1;
	}
	return 0;
}

// ============================================================
//  CARTE : GPS + ICONES DE LA MINIMAP
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9605, "@blips", [{"x":..,"y":..,"icon":176}, ...])
//                      ShowPlayerDialog(9606, "@gps", {"x":..,"y":..} ou {"clear":1})
//  L'application les affiche sur la minimap (assets/hud) et sur la carte
//  (assets/map). Icones : assets/hud/radar/blips/blip_<icon>.png
//  /gps (sans argument) efface le GPS.
// ============================================================

#define MAP_DIALOG_BLIPS      9605
#define MAP_DIALOG_GPS        9606
#define MAP_BLIP_BANK         178

stock Map_SendBlips(playerid)
{
	new json[1400], part[64], n = 0;
	json = "[";
	for (new i = 0; i < sizeof(g_BankPos); i++, n++)
	{
		format(part, sizeof part, "%s{\"x\":%.1f,\"y\":%.1f,\"icon\":%d}", n ? (",") : (""), g_BankPos[i][0], g_BankPos[i][1], MAP_BLIP_BANK);
		strcat(json, part, sizeof json);
	}
	for (new i = 0; i < sizeof(g_Shops); i++, n++)
	{
		format(part, sizeof part, "%s{\"x\":%.1f,\"y\":%.1f,\"icon\":%d}", n ? (",") : (""), g_Shops[i][shX], g_Shops[i][shY], SHOP_BLIP);
		strcat(json, part, sizeof json);
	}
	for (new j = 1; j <= JOB_COUNT; j++, n++)
	{
		format(part, sizeof part, "%s{\"x\":%.1f,\"y\":%.1f,\"icon\":%d}", n ? (",") : (""), g_Jobs[j][jbX], g_Jobs[j][jbY], g_Jobs[j][jbBlip]);
		strcat(json, part, sizeof json);
	}
	MapObj_AppendBlips(json, sizeof json, n);
	strcat(json, "]", sizeof json);
	return ShowPlayerDialog(playerid, MAP_DIALOG_BLIPS, DIALOG_STYLE_MSGBOX, "@blips", json, "OK", "");
}

stock Gps_Set(playerid, Float:x, Float:y)
{
	new json[64];
	format(json, sizeof json, "{\"x\":%.1f,\"y\":%.1f}", x, y);
	return ShowPlayerDialog(playerid, MAP_DIALOG_GPS, DIALOG_STYLE_MSGBOX, "@gps", json, "OK", "");
}

stock Gps_Clear(playerid)
{
	if (!IsPlayerConnected(playerid)) return 0;
	return ShowPlayerDialog(playerid, MAP_DIALOG_GPS, DIALOG_STYLE_MSGBOX, "@gps", "{\"clear\":1}", "OK", "");
}

stock Map_OnSpawn(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	Map_SendBlips(playerid);
	if (g_JobOn[playerid]) Job_SetCheckpoint(playerid);
	return 1;
}

stock Map_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/gps", true))
	{
		if (g_JobOn[playerid]) Job_SetCheckpoint(playerid);
		else Gps_Clear(playerid);
		return 1;
	}
	return 0;
}

// ============================================================
//  STREAMER D'OBJETS INTEGRE (aucun plugin requis)
// ------------------------------------------------------------
//  Remplace le plugin "streamer" pour les mappings : les fonctions
//  CreateDynamicObject / CreateDynamicObjectEx / SetDynamicObjectMaterial /
//  SetDynamicObjectMaterialText / CountDynamicObjects / Streamer_UpdateEx
//  ont le meme nom et les memes arguments, les mappings Texture Studio
//  restent donc inchanges.
//  Chaque mapping est une "zone" : quand un joueur s'en approche, ses objets
//  sont crees pour lui (objets joueur, max ~900 par joueur), puis detruits
//  quand il s'eloigne.
// ============================================================

#define MS_MAX_OBJ            2000        // objets de mapping au total
#define MS_MAX_MAT            1600        // textures personnalisees
#define MS_MAX_TXT            40          // textes sur objets
#define MS_MAX_ZONES          12
#define MS_PLAYERS            120         // ids joueurs geres (maxplayers <= 120)
#define MS_LOAD_MARGIN        260.0       // distance de chargement au-dela du rayon de la zone
#define MS_UNLOAD_MARGIN      330.0
#define MS_PER_TICK           140         // objets crees par tick et par joueur (anti-lag)
#define MS_TICK_MS            500

new g_MsCount;
new g_MsModel[MS_MAX_OBJ];
new Float:g_MsPos[MS_MAX_OBJ][6];
new Float:g_MsDraw[MS_MAX_OBJ];
new g_MsMatHead[MS_MAX_OBJ];
new g_MsTxt[MS_MAX_OBJ];

new g_MsMatCount;
new g_MsMatNext[MS_MAX_MAT];
new g_MsMatIdx[MS_MAX_MAT];
new g_MsMatModel[MS_MAX_MAT];
new g_MsMatTxd[MS_MAX_MAT][24];
new g_MsMatTex[MS_MAX_MAT][32];
new g_MsMatColor[MS_MAX_MAT];

new g_MsTxtCount;
new g_MsTxtObjIdx[MS_MAX_TXT];
new g_MsTxtText[MS_MAX_TXT][64];
new g_MsTxtSize[MS_MAX_TXT];
new g_MsTxtFont[MS_MAX_TXT][24];
new g_MsTxtFSize[MS_MAX_TXT];
new g_MsTxtBold[MS_MAX_TXT];
new g_MsTxtFCol[MS_MAX_TXT];
new g_MsTxtBCol[MS_MAX_TXT];
new g_MsTxtAlign[MS_MAX_TXT];
new g_MsTxtNext[MS_MAX_TXT];

new g_MsZoneCount;
new g_MsZoneFirst[MS_MAX_ZONES];
new g_MsZoneEnd[MS_MAX_ZONES];
new Float:g_MsZoneC[MS_MAX_ZONES][3];
new Float:g_MsZoneR[MS_MAX_ZONES];

new g_MsPState[MS_PLAYERS][MS_MAX_ZONES];     // 0 rien, 1 en chargement, 2 charge
new g_MsPNext[MS_PLAYERS][MS_MAX_ZONES];      // prochain objet a creer
new g_MsPObj[MS_PLAYERS][MS_MAX_OBJ];         // id d'objet joueur (0 = aucun)

forward Ms_Tick();

stock Ms_BeginZone()
{
	if (g_MsZoneCount >= MS_MAX_ZONES) return -1;
	g_MsZoneFirst[g_MsZoneCount] = g_MsCount;
	return g_MsZoneCount;
}

stock Ms_EndZone()
{
	new z = g_MsZoneCount;
	if (z >= MS_MAX_ZONES) return -1;
	g_MsZoneEnd[z] = g_MsCount;
	new first = g_MsZoneFirst[z];
	if (g_MsCount <= first) return -1;
	new Float:minx = 99999.0, Float:miny = 99999.0, Float:minz = 99999.0, Float:maxx = -99999.0, Float:maxy = -99999.0, Float:maxz = -99999.0;
	for (new i = first; i < g_MsCount; i++)
	{
		if (g_MsPos[i][0] < minx) minx = g_MsPos[i][0];
		if (g_MsPos[i][0] > maxx) maxx = g_MsPos[i][0];
		if (g_MsPos[i][1] < miny) miny = g_MsPos[i][1];
		if (g_MsPos[i][1] > maxy) maxy = g_MsPos[i][1];
		if (g_MsPos[i][2] < minz) minz = g_MsPos[i][2];
		if (g_MsPos[i][2] > maxz) maxz = g_MsPos[i][2];
	}
	g_MsZoneC[z][0] = (minx + maxx) / 2.0;
	g_MsZoneC[z][1] = (miny + maxy) / 2.0;
	g_MsZoneC[z][2] = (minz + maxz) / 2.0;
	g_MsZoneR[z] = floatsqroot((maxx - minx) * (maxx - minx) + (maxy - miny) * (maxy - miny) + (maxz - minz) * (maxz - minz)) / 2.0;
	g_MsZoneCount++;
	return z;
}

stock Ms_Add(modelid, Float:x, Float:y, Float:z, Float:rx, Float:ry, Float:rz, Float:dd)
{
	if (g_MsCount >= MS_MAX_OBJ) return -1;
	new i = g_MsCount++;
	g_MsModel[i] = modelid;
	g_MsPos[i][0] = x; g_MsPos[i][1] = y; g_MsPos[i][2] = z;
	g_MsPos[i][3] = rx; g_MsPos[i][4] = ry; g_MsPos[i][5] = rz;
	g_MsDraw[i] = dd;
	g_MsMatHead[i] = -1;
	g_MsTxt[i] = -1;
	return i;
}

// ---- Memes noms et arguments que le plugin streamer (mappings Texture Studio) ----
stock CreateDynamicObject(modelid, Float:x, Float:y, Float:z, Float:rx, Float:ry, Float:rz, worldid = -1, interiorid = -1, playerid = -1, Float:streamdistance = 300.0, Float:drawdistance = 300.0, areaid = -1, priority = 0)
{
	#pragma unused worldid, interiorid, playerid, streamdistance, areaid, priority
	return Ms_Add(modelid, x, y, z, rx, ry, rz, drawdistance);
}

stock CreateDynamicObjectEx(modelid, Float:x, Float:y, Float:z, Float:rx, Float:ry, Float:rz, Float:streamdistance = 300.0, Float:drawdistance = 300.0)
{
	#pragma unused streamdistance
	return Ms_Add(modelid, x, y, z, rx, ry, rz, drawdistance);
}

stock SetDynamicObjectMaterial(objectid, materialindex, modelid, const txdname[], const texturename[], materialcolor = 0)
{
	if (objectid < 0 || objectid >= g_MsCount || g_MsMatCount >= MS_MAX_MAT) return 0;
	new m = g_MsMatCount++;
	g_MsMatIdx[m] = materialindex;
	g_MsMatModel[m] = modelid;
	format(g_MsMatTxd[m], 24, "%s", txdname);
	format(g_MsMatTex[m], 32, "%s", texturename);
	g_MsMatColor[m] = materialcolor;
	g_MsMatNext[m] = g_MsMatHead[objectid];
	g_MsMatHead[objectid] = m;
	return 1;
}

stock SetDynamicObjectMaterialText(objectid, materialindex, const text[], materialsize = OBJECT_MATERIAL_SIZE_256x128, const fontface[] = "Arial", fontsize = 24, bold = 1, fontcolor = 0xFFFFFFFF, backcolor = 0, textalignment = 0)
{
	if (objectid < 0 || objectid >= g_MsCount || g_MsTxtCount >= MS_MAX_TXT) return 0;
	new t = g_MsTxtCount++;
	g_MsTxtObjIdx[t] = materialindex;
	format(g_MsTxtText[t], 64, "%s", text);
	g_MsTxtSize[t] = materialsize;
	format(g_MsTxtFont[t], 24, "%s", fontface);
	g_MsTxtFSize[t] = fontsize;
	g_MsTxtBold[t] = bold;
	g_MsTxtFCol[t] = fontcolor;
	g_MsTxtBCol[t] = backcolor;
	g_MsTxtAlign[t] = textalignment;
	g_MsTxtNext[t] = g_MsTxt[objectid];
	g_MsTxt[objectid] = t;
	return 1;
}

stock CountDynamicObjects() { return g_MsCount; }

// ---- Creation / destruction pour un joueur ----
stock Ms_CreateFor(playerid, i)
{
	new o = CreatePlayerObject(playerid, g_MsModel[i], g_MsPos[i][0], g_MsPos[i][1], g_MsPos[i][2], g_MsPos[i][3], g_MsPos[i][4], g_MsPos[i][5], g_MsDraw[i]);
	if (o == INVALID_OBJECT_ID) return 0;
	g_MsPObj[playerid][i] = o;
	for (new m = g_MsMatHead[i]; m != -1; m = g_MsMatNext[m])
		SetPlayerObjectMaterial(playerid, o, g_MsMatIdx[m], g_MsMatModel[m], g_MsMatTxd[m], g_MsMatTex[m], g_MsMatColor[m]);
	for (new t = g_MsTxt[i]; t != -1; t = g_MsTxtNext[t])
		SetPlayerObjectMaterialText(playerid, o, g_MsTxtText[t], g_MsTxtObjIdx[t], g_MsTxtSize[t], g_MsTxtFont[t], g_MsTxtFSize[t], g_MsTxtBold[t], g_MsTxtFCol[t], g_MsTxtBCol[t], g_MsTxtAlign[t]);
	return 1;
}

stock Ms_UnloadZone(playerid, z)
{
	for (new i = g_MsZoneFirst[z]; i < g_MsZoneEnd[z]; i++)
	{
		if (g_MsPObj[playerid][i]) { DestroyPlayerObject(playerid, g_MsPObj[playerid][i]); g_MsPObj[playerid][i] = 0; }
	}
	g_MsPState[playerid][z] = 0;
	g_MsPNext[playerid][z] = g_MsZoneFirst[z];
	return 1;
}

// budget : nombre d'objets a creer au maximum (-1 = tout)
stock Ms_LoadZone(playerid, z, budget)
{
	if (g_MsPState[playerid][z] == 0) { g_MsPState[playerid][z] = 1; g_MsPNext[playerid][z] = g_MsZoneFirst[z]; }
	while (g_MsPNext[playerid][z] < g_MsZoneEnd[z] && budget != 0)
	{
		new i = g_MsPNext[playerid][z]++;
		if (!g_MsPObj[playerid][i]) Ms_CreateFor(playerid, i);
		if (budget > 0) budget--;
	}
	if (g_MsPNext[playerid][z] >= g_MsZoneEnd[z]) g_MsPState[playerid][z] = 2;
	return budget;
}

stock Ms_UpdateAt(playerid, Float:x, Float:y, Float:z, budget)
{
	if (playerid < 0 || playerid >= MS_PLAYERS) return 0;
	for (new zn = 0; zn < g_MsZoneCount; zn++)
	{
		new Float:dx = x - g_MsZoneC[zn][0], Float:dy = y - g_MsZoneC[zn][1], Float:dz = z - g_MsZoneC[zn][2];
		new Float:d = floatsqroot(dx * dx + dy * dy + dz * dz);
		if (d < g_MsZoneR[zn] + MS_LOAD_MARGIN)
		{
			if (g_MsPState[playerid][zn] != 2) budget = Ms_LoadZone(playerid, zn, budget);
		}
		else if (d > g_MsZoneR[zn] + MS_UNLOAD_MARGIN && g_MsPState[playerid][zn] != 0) Ms_UnloadZone(playerid, zn);
	}
	return 1;
}

// Chargement immediat autour d'une position (teleportation vers un interieur)
stock Streamer_UpdateEx(playerid, Float:x, Float:y, Float:z, worldid = -1, interiorid = -1, type = -1, compensatedtime = -1, freezeplayer = 1)
{
	#pragma unused worldid, interiorid, type, compensatedtime, freezeplayer
	return Ms_UpdateAt(playerid, x, y, z, -1);
}

public Ms_Tick()
{
	new Float:x, Float:y, Float:z;
	for (new i = 0; i < MS_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || IsPlayerNPC(i)) continue;
		GetPlayerPos(i, x, y, z);
		Ms_UpdateAt(i, x, y, z, MS_PER_TICK);
	}
	return 1;
}

stock Ms_OnInit()
{
	SetTimer("Ms_Tick", MS_TICK_MS, true);
	printf("[OBJETS] %d objets de mapping dans %d zones (streamer integre, sans plugin).", g_MsCount, g_MsZoneCount);
	return 1;
}

stock Ms_OnConnect(playerid)
{
	if (playerid < 0 || playerid >= MS_PLAYERS) return 0;
	for (new zn = 0; zn < MS_MAX_ZONES; zn++) { g_MsPState[playerid][zn] = 0; g_MsPNext[playerid][zn] = 0; }
	for (new i = 0; i < MS_MAX_OBJ; i++) g_MsPObj[playerid][i] = 0;
	return 1;
}

// ============================================================
//  MAPPINGS (Texture Studio) + ENTREES D'INTERIEURS
// ------------------------------------------------------------
//  Mappings, ~1810 objets, streames par le module STREAMER D'OBJETS INTEGRE (aucun plugin).
//   - Mecanicien de Los Santos (Mechanic Center)       1275, -1823
//   - Centre de reeducation de Palomino Creek          2195,   -63
//   - Base de Verdant Meadows (+ bunker souterrain)     300,  2540
//   - Armurerie (interieur souterrain)                 -721,  1449, -91
//   - Studio Crestwood News (interieur souterrain)     2502,  2486, -85
//  Les interieurs souterrains s'atteignent par une ENTREE (fleche jaune +
//  icone de main "Entrer"/"Sortir"). Un admin place la porte exterieure
//  la ou il se trouve avec /setentree <id> (sauvegarde dans crestwood_jobs.db).
//  /lieux (admin) : liste des mappings, /tplieu <id> : s'y teleporter.
// ============================================================

#define ENTRY_RANGE           2.0
#define ENTRY_PICKUP_MODEL    1318        // fleche jaune
#define ENTRY_FREEZE_MS       1500        // le temps que le streamer charge les objets

enum E_PLACE
{
	plName[48],
	Float:plX, Float:plY, Float:plZ,
	plBlip
}

// Lieux (icones sur la minimap / la carte, GPS depuis /aide)
new g_Places[][E_PLACE] =
{
	{"Mecanicien de Los Santos",            1275.3, -1823.8, 13.39,  48},
	{"Centre de reeducation (Palomino Creek)", 2195.0,  -63.6, 25.60, 125},
	{"Base de Verdant Meadows",               300.0, 2540.0, 16.80, 158},
	{"Mairie de Los Santos",                 1481.0, -1745.0, 13.55,  3}
};

enum E_ENTRY
{
	enName[32],
	Float:enOX, Float:enOY, Float:enOZ,            // porte exterieure (modifiable avec /setentree)
	Float:enIX, Float:enIY, Float:enIZ, Float:enIA, // arrivee a l'interieur (= sortie)
	enBlip
}

new g_Entries[][E_ENTRY] =
{
	{"Armurerie",              1368.35, -1279.06, 13.55,   -721.13, 1449.88, -90.40,   0.0, 148},
	{"Studio Crestwood News",   649.30, -1357.40, 13.57,   2502.24, 2486.73, -84.80,   0.0, 183},
	{"Bunker de la base",       294.00,  2248.00, 16.80,    293.92, 2241.32, -69.20, 180.0, 158}
};

new g_EntryPickupOut[sizeof(g_Entries)];
new g_EntryPickupIn[sizeof(g_Entries)];
new Text3D:g_EntryLabelOut[sizeof(g_Entries)];
new Text3D:g_EntryLabelIn[sizeof(g_Entries)];

forward Entry_Unfreeze(playerid);

stock Entry_Build(e)
{
	new label[96];
	format(label, sizeof label, "{FFCC33}%s\n{FFFFFF}Touche la main pour entrer", g_Entries[e][enName]);
	g_EntryPickupOut[e] = CreatePickup(ENTRY_PICKUP_MODEL, 1, g_Entries[e][enOX], g_Entries[e][enOY], g_Entries[e][enOZ], -1);
	g_EntryLabelOut[e] = Create3DTextLabel(label, 0xFFFFFFFF, g_Entries[e][enOX], g_Entries[e][enOY], g_Entries[e][enOZ] + 0.6, 12.0, 0, 1);
	g_EntryPickupIn[e] = CreatePickup(ENTRY_PICKUP_MODEL, 1, g_Entries[e][enIX], g_Entries[e][enIY], g_Entries[e][enIZ], -1);
	g_EntryLabelIn[e] = Create3DTextLabel("{FFCC33}Sortie\n{FFFFFF}Touche la main pour sortir", 0xFFFFFFFF, g_Entries[e][enIX], g_Entries[e][enIY], g_Entries[e][enIZ] + 0.6, 12.0, 0, 1);
	return 1;
}

stock Entry_Destroy(e)
{
	DestroyPickup(g_EntryPickupOut[e]);
	DestroyPickup(g_EntryPickupIn[e]);
	Delete3DTextLabel(g_EntryLabelOut[e]);
	Delete3DTextLabel(g_EntryLabelIn[e]);
	return 1;
}

// Retourne l'entree proche : +(e+1) devant la porte exterieure, -(e+1) a l'interieur, 0 rien
stock Entry_Find(playerid)
{
	for (new e = 0; e < sizeof(g_Entries); e++)
	{
		if (IsPlayerInRangeOfPoint(playerid, ENTRY_RANGE, g_Entries[e][enOX], g_Entries[e][enOY], g_Entries[e][enOZ])) return e + 1;
		if (IsPlayerInRangeOfPoint(playerid, ENTRY_RANGE, g_Entries[e][enIX], g_Entries[e][enIY], g_Entries[e][enIZ])) return -(e + 1);
	}
	return 0;
}

stock Entry_InteractKey(playerid)
{
	new f = Entry_Find(playerid);
	if (f > 0) return INTERACT_ENTRY * 10;
	if (f < 0) return INTERACT_ENTRY * 10 + 1;
	return 0;
}

public Entry_Unfreeze(playerid)
{
	if (IsPlayerConnected(playerid)) TogglePlayerControllable(playerid, 1);
	return 1;
}

stock Entry_Teleport(playerid, Float:x, Float:y, Float:z, Float:a)
{
	Streamer_UpdateEx(playerid, x, y, z);
	SetPlayerInterior(playerid, 0);
	SetPlayerPos(playerid, x, y, z);
	SetPlayerFacingAngle(playerid, a);
	SetCameraBehindPlayer(playerid);
	TogglePlayerControllable(playerid, 0);
	SetTimerEx("Entry_Unfreeze", ENTRY_FREEZE_MS, false, "i", playerid);
	return 1;
}

stock Entry_Use(playerid)
{
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) return 0;
	new f = Entry_Find(playerid);
	if (f > 0)
	{
		new e = f - 1;
		Entry_Teleport(playerid, g_Entries[e][enIX], g_Entries[e][enIY], g_Entries[e][enIZ] + 0.6, g_Entries[e][enIA]);
		GameTextForPlayer(playerid, g_Entries[e][enName], 2500, 1);
		return 1;
	}
	if (f < 0)
	{
		new e = -f - 1;
		Entry_Teleport(playerid, g_Entries[e][enOX], g_Entries[e][enOY], g_Entries[e][enOZ] + 0.6, 0.0);
		return 1;
	}
	return 0;
}

stock Entry_LoadDB()
{
	if (g_JobDB == DB:0) return 0;
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS map_entries (id INTEGER PRIMARY KEY, x REAL, y REAL, z REAL)"));
	new DBResult:res = db_query(g_JobDB, "SELECT id, x, y, z FROM map_entries");
	new rows = db_num_rows(res), f[24];
	for (new i = 0; i < rows; i++)
	{
		db_get_field(res, 0, f, sizeof f);
		new e = strval(f) - 1;
		if (e >= 0 && e < sizeof(g_Entries))
		{
			db_get_field(res, 1, f, sizeof f); g_Entries[e][enOX] = floatstr(f);
			db_get_field(res, 2, f, sizeof f); g_Entries[e][enOY] = floatstr(f);
			db_get_field(res, 3, f, sizeof f); g_Entries[e][enOZ] = floatstr(f);
		}
		db_next_row(res);
	}
	db_free_result(res);
	return 1;
}

stock MapObj_OnInit()
{
	// une zone de streaming par mapping
	Ms_BeginZone(); MapObj_Mechanic(); Ms_EndZone();
	Ms_BeginZone(); MapObj_Hospital(); Ms_EndZone();
	Ms_BeginZone(); MapObj_Base();     Ms_EndZone();
	Ms_BeginZone(); MapObj_Armory();   Ms_EndZone();
	Ms_BeginZone(); MapObj_News();     Ms_EndZone();
	Ms_BeginZone(); MapObj_CityHall(); Ms_EndZone();
	Ms_OnInit();
	Entry_LoadDB();
	for (new e = 0; e < sizeof(g_Entries); e++) Entry_Build(e);
	printf("[MAPPINGS] %d objets dynamiques charges, %d entrees.", CountDynamicObjects(), sizeof(g_Entries));
	return 1;
}

stock MapObj_OnConnect(playerid)
{
	Ms_OnConnect(playerid);
	MapObj_RemoveBuildings(playerid);
	MapObj_CityHallRemove(playerid);
	return 1;
}

// Ajoute les icones des lieux et des entrees au JSON des blips (module CARTE)
stock MapObj_AppendBlips(json[], size, &n)
{
	new part[64];
	for (new i = 0; i < sizeof(g_Places); i++, n++)
	{
		format(part, sizeof part, "%s{\"x\":%.1f,\"y\":%.1f,\"icon\":%d}", n ? (",") : (""), g_Places[i][plX], g_Places[i][plY], g_Places[i][plBlip]);
		strcat(json, part, size);
	}
	for (new e = 0; e < sizeof(g_Entries); e++, n++)
	{
		format(part, sizeof part, "%s{\"x\":%.1f,\"y\":%.1f,\"icon\":%d}", n ? (",") : (""), g_Entries[e][enOX], g_Entries[e][enOY], g_Entries[e][enBlip]);
		strcat(json, part, size);
	}
	return 1;
}

stock MapObj_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/entrer", true) || !strcmp(cmdtext, "/sortir", true))
	{
		if (!Entry_Use(playerid)) SendClientMessage(playerid, 0xFF4444FF, "Il n'y a pas de porte ici.");
		return 1;
	}
	if (!strcmp(cmdtext, "/lieux", true))
	{
		if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 0;
		new m[128];
		SendClientMessage(playerid, 0x33CCFFFF, "Mappings (/tplieu <id>) :");
		for (new i = 0; i < sizeof(g_Places); i++)
		{
			format(m, sizeof m, "  %d. %s", i + 1, g_Places[i][plName]);
			SendClientMessage(playerid, 0xFFFFFFFF, m);
		}
		for (new e = 0; e < sizeof(g_Entries); e++)
		{
			format(m, sizeof m, "  %d. %s (entree %d - /setentree %d pour placer la porte ici)", sizeof(g_Places) + e + 1, g_Entries[e][enName], e + 1, e + 1);
			SendClientMessage(playerid, 0xFFFFFFFF, m);
		}
		return 1;
	}
	if (!strcmp(cmdtext, "/tplieu ", true, 8))
	{
		if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 0;
		new id = strval(cmdtext[8]) - 1;
		if (id >= 0 && id < sizeof(g_Places))
		{
			Entry_Teleport(playerid, g_Places[id][plX], g_Places[id][plY], g_Places[id][plZ] + 1.0, 0.0);
			return 1;
		}
		id -= sizeof(g_Places);
		if (id >= 0 && id < sizeof(g_Entries))
		{
			Entry_Teleport(playerid, g_Entries[id][enIX], g_Entries[id][enIY], g_Entries[id][enIZ] + 0.6, g_Entries[id][enIA]);
			return 1;
		}
		SendClientMessage(playerid, 0xFF4444FF, "Lieu inconnu (/lieux).");
		return 1;
	}
	if (!strcmp(cmdtext, "/setentree ", true, 11))
	{
		if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 0;
		new e = strval(cmdtext[11]) - 1;
		if (e < 0 || e >= sizeof(g_Entries)) { SendClientMessage(playerid, 0xFF4444FF, "Usage : /setentree <id> (voir /lieux)"); return 1; }
		new Float:x, Float:y, Float:z, q[160], m[128];
		GetPlayerPos(playerid, x, y, z);
		z -= 0.6;
		Entry_Destroy(e);
		g_Entries[e][enOX] = x; g_Entries[e][enOY] = y; g_Entries[e][enOZ] = z;
		Entry_Build(e);
		format(q, sizeof q, "INSERT OR REPLACE INTO map_entries (id, x, y, z) VALUES (%d, %f, %f, %f)", e + 1, x, y, z);
		db_free_result(db_query(g_JobDB, q));
		format(m, sizeof m, "Porte de \"%s\" placee ici (sauvegardee).", g_Entries[e][enName]);
		SendClientMessage(playerid, 0x33CC33FF, m);
		return 1;
	}
	return 0;
}

// ============================================================
//  AIDE : /aide (/help, /commandes)
//  Dialogue liste des categories -> tableau des commandes. Les dialogues
//  SA-MP classiques sont affiches par la page assets/dialog/index.html.
// ============================================================

#define AIDE_DIALOG_MAIN      9620
#define AIDE_DIALOG_CAT       9621
#define AIDE_DIALOG_PLACES    9622

#define AIDE_CAT_COUNT        10

new g_AideCatName[AIDE_CAT_COUNT][32] =
{
	"Général", "Argent & banque", "Boutique & inventaire", "Emplois", "Véhicules",
	"Factions", "Police", "Lieux & GPS", "Administration", "Gouvernement"
};

new g_AideCatIcon[AIDE_CAT_COUNT][10] =
{
	"{FFFFFF}", "{33CC33}", "{FFB454}", "{FFCC33}", "{7DB4FF}", "{BDF38B}", "{3B82FF}", "{FF6B72}", "{C2A2DA}", "{FFCC33}"
};

new g_AideMap[MAX_PLAYERS][AIDE_CAT_COUNT];   // ligne de la liste -> categorie (selon les droits)

stock Aide_Main(playerid)
{
	new list[700], line[64], n = 0;
	for (new c = 0; c < AIDE_CAT_COUNT; c++)
	{
		if (c == 6 && Fac_Type(playerid) != FACTION_POLICE && Admin_Level(playerid) < ADMIN_LVL_ADMIN) continue;
		if (c == 8 && Admin_Level(playerid) < ADMIN_LVL_ADMIN) continue;
		if (c == 9 && !Gov_Is(playerid) && Admin_Level(playerid) < ADMIN_LVL_ADMIN) continue;
		format(line, sizeof line, "%s%s%s", n ? ("\n") : (""), g_AideCatIcon[c], g_AideCatName[c]);
		strcat(list, line, sizeof list);
		g_AideMap[playerid][n] = c;
		n++;
	}
	return ShowPlayerDialog(playerid, AIDE_DIALOG_MAIN, DIALOG_STYLE_LIST, "{33CCFF}Crestwood RP {FFFFFF}- Aide", list, "Ouvrir", "Fermer");
}

stock Aide_Cat(playerid, c)
{
	new t[3200], title[64];
	format(title, sizeof title, "{33CCFF}Aide {FFFFFF}- %s", g_AideCatName[c]);
	t = "Commande\tDescription\n";
	switch (c)
	{
		case 0:
		{
			strcat(t, "{33CCFF}/aide\t{FFFFFF}Cette liste des commandes\n", sizeof t);
			strcat(t, "{33CCFF}/interagir\t{FFFFFF}Agit avec ce qui est proche (icône de main)\n", sizeof t);
			strcat(t, "{33CCFF}/vetements\t{FFFFFF}Changer d'apparence (aussi /skin)\n", sizeof t);
			strcat(t, "{33CCFF}/entrer  /sortir\t{FFFFFF}Passer une porte (armurerie, studio, bunker)\n", sizeof t);
			strcat(t, "{33CCFF}/interaction\t{FFFFFF}Menu avec le joueur le plus proche (saluer, argent, papiers)\n", sizeof t);
			strcat(t, "{33CCFF}Double tap sur un joueur\t{FFFFFF}Ouvre le menu d'interaction avec ce joueur\n", sizeof t);
			strcat(t, "{33CCFF}/papiers\t{FFFFFF}Ta carte d'identité (création la 1re fois)\n", sizeof t);
			strcat(t, "{33CCFF}/permis\t{FFFFFF}Tes permis et licences\n", sizeof t);
			strcat(t, "{33CCFF}/tenues\t{FFFFFF}Garde-robe (civile, vestiaire, apparence)\n", sizeof t);
			strcat(t, "{33CCFF}/mairie\t{FFFFFF}GPS vers la mairie de Los Santos\n", sizeof t);
			strcat(t, "{33CCFF}/position\t{FFFFFF}Affiche tes coordonnées\n", sizeof t);
			strcat(t, "{33CCFF}/gps\t{FFFFFF}Efface le GPS (ou remet celui de ta mission)", sizeof t);
		}
		case 1:
		{
			strcat(t, "{33CC33}/banque\t{FFFFFF}Ouvre la banque (près d'un point banque)\n", sizeof t);
			strcat(t, "{33CC33}/argent\t{FFFFFF}Affiche ton liquide et ton solde\n", sizeof t);
			strcat(t, "{33CC33}/payer <id> <montant>\t{FFFFFF}Donne du liquide à un joueur proche\n", sizeof t);
			strcat(t, "{33CC33}/givemoney <id> <montant>\t{FFFFFF}Donne de l'argent liquide\n", sizeof t);
			strcat(t, "{33CC33}/givebank <id> <montant>\t{FFFFFF}Virement bancaire", sizeof t);
		}
		case 2:
		{
			strcat(t, "{FFB454}/boutique\t{FFFFFF}Ouvre la boutique 24/7 (ou GPS vers la plus proche)\n", sizeof t);
			strcat(t, "{FFB454}/inventaire\t{FFFFFF}Ouvre ton sac\n", sizeof t);
			strcat(t, "{FFB454}/giveitem <objet|all> [qte]\t{FFFFFF}Se donner un objet", sizeof t);
		}
		case 3:
		{
			strcat(t, "{FFCC33}/emplois\t{FFFFFF}Agence pour l'emploi (liste des métiers + GPS)\n", sizeof t);
			strcat(t, "{FFCC33}/contrat\t{FFFFFF}Contrat de travail (au siège d'un métier)\n", sizeof t);
			strcat(t, "{FFCC33}/travail\t{FFFFFF}Prendre son service\n", sizeof t);
			strcat(t, "{FFCC33}/finservice\t{FFFFFF}Terminer son service\n", sizeof t);
			strcat(t, "{FFCC33}/demissionner\t{FFFFFF}Quitter son emploi", sizeof t);
		}
		case 4:
		{
			strcat(t, "{7DB4FF}/v <id ou nom> [c1] [c2]\t{FFFFFF}Faire apparaître un véhicule (ex : /v infernus)\n", sizeof t);
			strcat(t, "{7DB4FF}/vdel\t{FFFFFF}Supprimer ton véhicule\n", sizeof t);
			strcat(t, "{7DB4FF}/vreparer\t{FFFFFF}Réparer ton véhicule\n", sizeof t);
			strcat(t, "{7DB4FF}/lock\t{FFFFFF}Verrouiller / déverrouiller\n", sizeof t);
			strcat(t, "{7DB4FF}/moteur\t{FFFFFF}Démarrer / couper le moteur\n", sizeof t);
			strcat(t, "{7DB4FF}/vmenu\t{FFFFFF}Gestion du véhicule (moteur, coffre, capot, portes)", sizeof t);
		}
		case 5:
		{
			strcat(t, "{BDF38B}/faction\t{FFFFFF}Menu de ta faction (invite, kick, rank...)\n", sizeof t);
			strcat(t, "{BDF38B}/factions\t{FFFFFF}Liste des factions\n", sizeof t);
			strcat(t, "{BDF38B}/effectifs\t{FFFFFF}Membres de ta faction en ligne\n", sizeof t);
			strcat(t, "{BDF38B}/r <texte>\t{FFFFFF}Radio de faction\n", sizeof t);
			strcat(t, "{BDF38B}/d <texte>\t{FFFFFF}Radio des départements\n", sizeof t);
			strcat(t, "{BDF38B}/changefskin <emplacement>\t{FFFFFF}Changer de tenue de faction", sizeof t);
		}
		case 6:
		{
			strcat(t, "{3B82FF}/vestiaire\t{FFFFFF}Vestiaire de police (tenue de service)\n", sizeof t);
			strcat(t, "{3B82FF}Icône Police\t{FFFFFF}Menottes, fouille, amende, prison... (près d'un joueur)\n", sizeof t);
			strcat(t, "{3B82FF}/unjail <id>\t{FFFFFF}Libérer un détenu\n", sizeof t);
			strcat(t, "{3B82FF}/setprison  /setprisonexit\t{FFFFFF}Placer la cellule / la sortie de prison", sizeof t);
		}
		case 7:
		{
			Aide_Places(playerid);
			return 1;
		}
		case 8:
		{
			strcat(t, "{C2A2DA}/adminpanel\t{FFFFFF}Panneau d'administration\n", sizeof t);
			strcat(t, "{C2A2DA}/createfaction <type> <nom>\t{FFFFFF}Créer une faction\n", sizeof t);
			strcat(t, "{C2A2DA}/editfaction <id> <option> <valeur>\t{FFFFFF}Modifier une faction\n", sizeof t);
			strcat(t, "{C2A2DA}/removefaction <id>\t{FFFFFF}Supprimer une faction\n", sizeof t);
			strcat(t, "{C2A2DA}/setfaction <joueur> <id> <grade>\t{FFFFFF}Mettre un joueur dans une faction\n", sizeof t);
			strcat(t, "{C2A2DA}/lieux  /tplieu <id>\t{FFFFFF}Liste des mappings / s'y téléporter\n", sizeof t);
			strcat(t, "{C2A2DA}/setentree <id>\t{FFFFFF}Placer la porte d'un intérieur ici\n", sizeof t);
			strcat(t, "{C2A2DA}/makeadmin <id> <0-3>\t{FFFFFF}Donner un rôle staff (0 joueur, 1 Admin, 2 Rcon, 3 Dév.)\n", sizeof t);
			strcat(t, "{C2A2DA}/admins\t{FFFFFF}Staff connecté\n", sizeof t);
			strcat(t, "{C2A2DA}/a <texte>\t{FFFFFF}Chat du staff", sizeof t);
		}
		case 9:
		{
			strcat(t, "{FFCC33}/gouv <texte>\t{FFFFFF}Annonce gouvernementale à tout le serveur\n", sizeof t);
			strcat(t, "{FFCC33}/tresor\t{FFFFFF}Caisse de l'État et TVA\n", sizeof t);
			strcat(t, "{FFCC33}/taxe <0-30>\t{FFFFFF}Fixer la TVA des boutiques (grade 3+)\n", sizeof t);
			strcat(t, "{FFCC33}/subvention <id> <montant>\t{FFFFFF}Verser une aide depuis la caisse (grade 4+)\n", sizeof t);
			strcat(t, "{FFCC33}/delivrer <id> [permis]\t{FFFFFF}Délivrer un permis (conduire, armes, poidslourds, navire)\n", sizeof t);
			strcat(t, "{FFCC33}/retirerpermis <id> [permis]\t{FFFFFF}Retirer un permis\n", sizeof t);
			strcat(t, "{FFCC33}/verifier <id>\t{FFFFFF}Voir les papiers et permis d'un joueur\n", sizeof t);
			strcat(t, "{FFCC33}Double tap sur un joueur\t{FFFFFF}Menu d'interaction avec les actions du gouvernement", sizeof t);
		}
	}
	return ShowPlayerDialog(playerid, AIDE_DIALOG_CAT, DIALOG_STYLE_TABLIST_HEADERS, title, t, "Retour", "Fermer");
}

// Lieux : selectionner une ligne active le GPS
stock Aide_Places(playerid)
{
	new t[1600], line[96];
	t = "Lieu\tType\n";
	for (new i = 0; i < sizeof(g_Places); i++)
	{
		format(line, sizeof line, "{FF6B72}%s\tMapping\n", g_Places[i][plName]);
		strcat(t, line, sizeof t);
	}
	for (new e = 0; e < sizeof(g_Entries); e++)
	{
		format(line, sizeof line, "{FF6B72}%s\tIntérieur\n", g_Entries[e][enName]);
		strcat(t, line, sizeof t);
	}
	for (new j = 1; j <= JOB_COUNT; j++)
	{
		format(line, sizeof line, "{FFCC33}%s\tEmploi\n", g_Jobs[j][jbName]);
		strcat(t, line, sizeof t);
	}
	for (new s = 0; s < sizeof(g_Shops); s++)
	{
		format(line, sizeof line, "{FFB454}%s\tBoutique\n", g_Shops[s][shName]);
		strcat(t, line, sizeof t);
	}
	for (new b = 0; b < sizeof(g_BankPos); b++)
	{
		format(line, sizeof line, "{33CC33}Banque %d\tBanque\n", b + 1);
		strcat(t, line, sizeof t);
	}
	return ShowPlayerDialog(playerid, AIDE_DIALOG_PLACES, DIALOG_STYLE_TABLIST_HEADERS, "{33CCFF}Aide {FFFFFF}- Lieux & GPS", t, "GPS", "Retour");
}

stock Aide_PlaceGps(playerid, row)
{
	new Float:x, Float:y, name[48];
	if (row < sizeof(g_Places)) { x = g_Places[row][plX]; y = g_Places[row][plY]; format(name, sizeof name, "%s", g_Places[row][plName]); }
	else if ((row -= sizeof(g_Places)) < sizeof(g_Entries)) { x = g_Entries[row][enOX]; y = g_Entries[row][enOY]; format(name, sizeof name, "%s", g_Entries[row][enName]); }
	else if ((row -= sizeof(g_Entries)) < JOB_COUNT) { x = g_Jobs[row + 1][jbX]; y = g_Jobs[row + 1][jbY]; format(name, sizeof name, "%s", g_Jobs[row + 1][jbName]); }
	else if ((row -= JOB_COUNT) < sizeof(g_Shops)) { x = g_Shops[row][shX]; y = g_Shops[row][shY]; format(name, sizeof name, "%s", g_Shops[row][shName]); }
	else if ((row -= sizeof(g_Shops)) < sizeof(g_BankPos)) { x = g_BankPos[row][0]; y = g_BankPos[row][1]; format(name, sizeof name, "Banque %d", row + 1); }
	else return 0;
	Gps_Set(playerid, x, y);
	new m[96];
	format(m, sizeof m, "GPS active : %s.", name);
	SendClientMessage(playerid, 0x33CCFFFF, m);
	return 1;
}

stock Aide_OnDialog(playerid, dialogid, response, listitem)
{
	switch (dialogid)
	{
		case AIDE_DIALOG_MAIN:
		{
			if (response && listitem >= 0 && listitem < AIDE_CAT_COUNT) Aide_Cat(playerid, g_AideMap[playerid][listitem]);
			return 1;
		}
		case AIDE_DIALOG_CAT:
		{
			if (response) Aide_Main(playerid);
			return 1;
		}
		case AIDE_DIALOG_PLACES:
		{
			if (!response) Aide_Main(playerid);
			else if (listitem >= 0) Aide_PlaceGps(playerid, listitem);
			return 1;
		}
	}
	return 0;
}

stock Aide_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/aide", true) || !strcmp(cmdtext, "/help", true) || !strcmp(cmdtext, "/commandes", true) || !strcmp(cmdtext, "/cmds", true))
	{
		Aide_Main(playerid);
		return 1;
	}
	return 0;
}

// Mecanicien de Los Santos (Mechanic Center) - 150 objets (ccbd7622-Mapping_Mechanic.txt)
stock MapObj_Mechanic()
{
	new tmpobjid;
	tmpobjid = CreateDynamicObject(18981, 1282.291748, -1805.063720, 10.463249, 0.000000, 180.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 1270.342529, -1805.063720, 11.963246, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "airportwall_256128", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1272.878662, -1817.451660, 19.376857, 0.000075, 0.000000, 89.999771, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1269.719116, -1817.451660, 19.376857, 0.000075, 0.000000, 89.999771, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1280.210205, -1817.451660, 19.376857, 0.000081, 0.000000, 89.999748, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1277.050659, -1817.451660, 19.376857, 0.000081, 0.000000, 89.999748, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.581298, -1817.152587, 9.551999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1274.971557, -1817.142578, 9.551999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.631347, -1793.102661, 9.551999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19861, 1271.338500, -1817.586181, 20.845897, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{000000}MECHANIC", 120, "Engravers MT", 80, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(19861, 1278.669555, -1817.586181, 20.845897, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{000000}CENTER", 120, "Engravers MT", 80, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(19377, 1262.707031, -1817.452392, 10.643241, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19377, 1262.707031, -1793.172729, 10.643241, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(19447, 1262.902221, -1817.435791, 15.233628, -10.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1262.919067, -1793.156372, 15.135152, -10.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(19447, 1267.601684, -1811.758911, 20.293262, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "nt_bonav1", 0xFF000000);
	tmpobjid = CreateDynamicObject(18980, 1267.652954, -1804.982177, 18.043283, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.602905, -1805.102294, 22.503282, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1267.601684, -1802.129272, 20.293262, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "nt_bonav1", 0xFF000000);
	tmpobjid = CreateDynamicObject(19447, 1267.601684, -1797.827148, 20.293262, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "nt_bonav1", 0xFF000000);
	tmpobjid = CreateDynamicObject(19447, 1266.346191, -1812.687744, 17.564668, 0.000000, 80.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1266.346191, -1803.047485, 17.564668, 0.000000, 80.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1266.346191, -1797.957031, 17.564668, 0.000000, 80.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1262.905517, -1812.687744, 16.984657, 0.000000, 80.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1262.905517, -1803.047485, 16.984657, 0.000000, 80.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19447, 1262.905517, -1797.957031, 16.984657, 0.000000, 80.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19325, 1260.120361, -1814.058105, 16.513462, 0.000000, 80.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(18981, 1258.082641, -1805.093750, 3.743242, 0.000000, 180.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3820, "boxhses_sfsx", "tanboard1", 0xFF2E2E2E);
	tmpobjid = CreateDynamicObject(19325, 1260.120361, -1808.008544, 16.513462, 0.000000, 80.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(19325, 1260.120361, -1801.899047, 16.513462, 0.000000, 80.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(18980, 1267.621215, -1807.235107, 5.073249, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.621215, -1802.244384, 5.073249, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.621215, -1797.144165, 5.073249, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18766, 1263.329345, -1795.208496, 11.983248, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3820, "boxhses_sfsx", "tanboard1", 0xFF57432F);
	tmpobjid = CreateDynamicObject(18766, 1267.640014, -1795.208496, 8.623244, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3820, "boxhses_sfsx", "tanboard1", 0xFF57432F);
	tmpobjid = CreateDynamicObject(19364, 1272.878662, -1817.451660, 21.146898, 0.000068, 0.000000, 89.999794, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1269.719116, -1817.451660, 21.146898, 0.000068, 0.000000, 89.999794, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1280.210205, -1817.451660, 21.146898, 0.000075, 0.000000, 89.999771, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1277.050659, -1817.451660, 21.146898, 0.000075, 0.000000, 89.999771, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1282.343750, -1805.082275, 22.503282, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1270.593994, -1817.094726, 22.506383, 0.000000, 90.000015, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1275.573730, -1817.094726, 22.506383, 0.000000, 90.000015, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1279.513916, -1817.094726, 22.506383, 0.000000, 90.000015, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18766, 1267.770141, -1795.208496, 8.323242, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0xFF57432F);
	tmpobjid = CreateDynamicObject(19447, 1269.856323, -1812.587524, 18.444681, 0.000000, 90.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1269.856323, -1803.057739, 18.444681, 0.000000, 90.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 1270.131835, -1792.963867, 6.073248, 0.000000, 180.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1272.841308, -1793.095825, 20.293262, 0.000007, 0.000000, 89.999977, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "nt_bonav1", 0xFF000000);
	tmpobjid = CreateDynamicObject(19447, 1277.103027, -1793.095825, 20.293262, 0.000007, 0.000000, 89.999977, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "nt_bonav1", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 1270.563720, -1793.044799, 22.506383, 0.000000, 90.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1275.573730, -1793.044799, 22.506383, 0.000000, 90.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1280.304321, -1793.044799, 22.506383, 0.000000, 90.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1269.856323, -1797.347290, 18.454681, 0.000000, 90.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1274.936035, -1795.217529, 18.444681, 0.000000, 90.000007, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(3361, 1280.777221, -1801.353393, 14.463253, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 2, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 3, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 4, 3899, "hospital2", "black", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 5, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObject(3361, 1280.767211, -1798.343383, 16.453252, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 2, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 3, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 4, 3899, "hospital2", "black", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 5, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObject(19447, 1274.936035, -1798.717163, 18.444681, 0.000000, 90.000007, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1279.675292, -1798.251220, 19.150621, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1277.595581, -1800.311523, 19.150621, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1273.495117, -1800.311523, 19.150621, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1271.434814, -1802.411743, 19.150621, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1271.434814, -1806.541503, 19.150621, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1271.434814, -1810.670898, 19.150621, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(970, 1271.434814, -1814.870971, 19.150621, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1272.878540, -1817.451660, 17.596900, -0.000178, 70.000099, 89.999694, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9515, "bigboxtemp1", "ws_garagedoor3_white", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1269.719238, -1817.451660, 17.596920, -0.000178, 70.000099, 89.999694, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9515, "bigboxtemp1", "ws_garagedoor3_white", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1280.199340, -1817.451660, 17.596900, -0.000167, 70.000099, 89.999679, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9515, "bigboxtemp1", "ws_garagedoor3_white", 0x00000000);
	tmpobjid = CreateDynamicObject(19364, 1277.040039, -1817.451660, 17.596920, -0.000167, 70.000099, 89.999679, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9515, "bigboxtemp1", "ws_garagedoor3_white", 0x00000000);
	tmpobjid = CreateDynamicObject(18663, 1268.184814, -1814.502441, 17.893243, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{FF0000}1", 90, "Calibri", 80, 0, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(18663, 1268.184814, -1809.842651, 17.893243, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{FF0000}2", 90, "Calibri", 80, 0, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(18663, 1268.184814, -1804.882568, 17.893243, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{FF0000}3", 90, "Calibri", 80, 0, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(18663, 1268.184814, -1799.621215, 17.893243, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{FF0000}4", 90, "Calibri", 80, 0, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(18980, 1282.143554, -1805.082275, 22.503282, 0.000000, 90.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1266.643920, -1797.219848, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3820, "boxhses_sfsx", "tanboard1", 0xFF57432F);
	tmpobjid = CreateDynamicObject(18762, 1265.653808, -1797.219848, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3820, "boxhses_sfsx", "tanboard1", 0xFF57432F);
	tmpobjid = CreateDynamicObject(2161, 1263.858154, -1794.897094, 14.573253, 0.000007, 0.000000, 89.999977, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 2, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(2161, 1263.858154, -1795.757324, 13.673250, 0.000007, 0.000000, 89.999977, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14577, "casinovault01", "cof_wood1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 2, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1812.728759, 13.323246, 0.000000, 90.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 1265.543701, -1797.359985, 11.993244, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1816.458984, 13.323246, 0.000000, 90.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(19325, 1260.120361, -1795.879150, 16.513462, 0.000000, 80.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF7E7E7E);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1807.717041, 13.323246, 0.000000, 90.000015, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1811.447265, 13.323246, 0.000000, 90.000015, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1802.706787, 13.323246, 0.000000, 90.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1806.437011, 13.323246, 0.000000, 90.000022, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1798.046264, 13.323246, 0.000000, 90.000030, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(2960, 1263.175903, -1801.776489, 13.323246, 0.000000, 90.000030, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "metpat64", 0x00000000);
	tmpobjid = CreateDynamicObject(19379, 1276.414428, -1798.318603, 22.820623, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19379, 1276.414428, -1807.807983, 22.830623, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19379, 1276.414428, -1811.839233, 22.820623, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19462, 1269.645141, -1798.339355, 22.810617, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19462, 1269.645141, -1807.738891, 22.810617, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(19462, 1269.645141, -1811.860473, 22.820617, 0.000000, 90.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0xFF404040);
	tmpobjid = CreateDynamicObject(18981, 1287.082153, -1829.836914, 2.042812, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 1247.491699, -1841.767578, 2.042812, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 1236.241577, -1841.767578, 2.042812, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18766, 1282.614135, -1841.875366, 12.056016, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(3458, 1242.167602, -1835.563598, 14.058266, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "black", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 10765, "airportgnd_sfse", "white", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 2, 14581, "ab_mafiasuitea", "barbersmir1", 0x00000000);
	tmpobjid = CreateDynamicObject(19128, 1274.649047, -1793.546875, 15.574313, 90.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 11301, "carshow_sfse", "ws_Transfender_dirty", 0x00000000);
	tmpobjid = CreateDynamicObject(18980, 1267.621215, -1812.255126, 5.073249, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18065, "ab_sfammumain", "breezewall", 0x00000000);
	tmpobjid = CreateDynamicObject(1568, 1267.647094, -1818.172607, 12.340888, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(2773, 1270.076904, -1796.128662, 12.983243, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(2773, 1270.076904, -1794.728149, 12.983243, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(10281, 1275.279785, -1818.414062, 22.384592, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19817, 1265.093750, -1814.591674, 10.863245, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19817, 1265.093750, -1809.641357, 10.863245, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19817, 1265.093750, -1804.650512, 10.863245, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19817, 1265.093750, -1799.970581, 10.863245, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19899, 1259.092773, -1814.607055, 12.433241, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19899, 1259.092773, -1809.676269, 12.433241, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19899, 1259.092773, -1804.616210, 12.433241, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19899, 1259.092773, -1799.915039, 12.433241, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19900, 1261.495239, -1816.564819, 12.435113, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19900, 1261.495239, -1811.554199, 12.435113, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19900, 1261.495239, -1806.563354, 12.435113, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19900, 1261.495239, -1801.902832, 12.435113, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19903, 1261.431640, -1812.498901, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19903, 1261.431640, -1807.499023, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19903, 1261.431640, -1802.488525, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19903, 1261.431640, -1797.808715, 12.463246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19898, 1266.567871, -1810.052734, 12.483243, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19898, 1264.047851, -1807.452880, 12.483243, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19898, 1265.378051, -1802.432739, 12.483243, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19425, 1269.766235, -1817.532348, 12.381901, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19425, 1272.846313, -1817.532348, 12.381901, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19425, 1277.116210, -1817.532348, 12.381901, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19425, 1280.196289, -1817.532348, 12.381901, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1269.184570, -1815.215698, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1269.184570, -1811.505249, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1269.184570, -1807.825195, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1269.184570, -1803.425292, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(11727, 1268.103149, -1797.184570, 14.733242, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(939, 1278.563842, -1797.009033, 14.873237, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(952, 1278.589843, -1802.018798, 13.663249, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(3435, 1260.536743, -1841.708251, 17.426944, 0.000000, 0.000000, 270.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(3096, 1260.350341, -1842.268310, 21.038675, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(3463, 1241.854858, -1837.685058, 12.830072, 0.000000, 0.000000, 180.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(16151, 1272.314697, -1794.252685, 18.860624, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1278.335083, -1799.145385, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1275.875122, -1799.145385, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1825, 1272.744628, -1799.145385, 18.510618, 0.000000, 0.000007, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(19806, 1275.960083, -1809.493774, 22.083248, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(11727, 1268.103149, -1812.216186, 14.733243, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(11727, 1268.103149, -1807.235839, 14.733243, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(11727, 1268.103149, -1802.245361, 14.733243, 0.000000, 0.000000, 90.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(3576, 1259.709228, -1796.098632, 13.913246, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(2010, 1268.499511, -1802.223632, 12.423244, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(2010, 1268.499511, -1807.243652, 12.423244, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(2010, 1268.499511, -1812.234130, 12.423244, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	tmpobjid = CreateDynamicObject(1568, 1282.218872, -1818.172607, 12.340888, 0.000000, 0.000000, 0.000000, -1, -1, -1, 300.00, 300.00);
	return 1;
}

// Centre de reeducation de Palomino Creek - 173 objets (f619559b-YKJCAzqZ.txt)
stock MapObj_Hospital()
{
	new tmpobjid;
	tmpobjid = CreateDynamicObject(18981, 2176.855957, -88.349700, 13.094799, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2213.440185, -88.339569, 13.094849, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2189.848876, -100.347602, 13.094799, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2201.339599, -100.341659, 13.090800, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2213.439697, -63.344669, 13.094849, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2213.439941, -38.354999, 13.094849, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2201.439697, -26.300989, 13.090800, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2176.855224, -63.360748, 13.094799, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2176.854736, -38.362350, 13.094799, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(18981, 2188.857177, -26.302339, 13.088800, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2772, "airp_prop", "CJ_GALVANISED", 0x00000000);
	tmpobjid = CreateDynamicObject(5710, 2198.072753, -63.602169, 29.814430, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6104, "gazlaw2", "gm_labuld4_d", 0xFFFFFFFF);
	SetDynamicObjectMaterial(tmpobjid, 3, 18020, "genintintfastb2", "CJ_BURG_WALL", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 4, 16640, "a51", "scratchedmetal", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 6, 6104, "gazlaw2", "gm_labuld4_a", 0x00000000);
	tmpobjid = CreateDynamicObject(1693, 2194.346435, -64.164306, 36.221900, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0xFFFFFFFF);
	tmpobjid = CreateDynamicObject(1693, 2193.553955, -79.752357, 32.743419, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0xFFFFFFFF);
	tmpobjid = CreateDynamicObject(1693, 2193.583740, -48.076721, 32.696800, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0xFFFFFFFF);
	tmpobjid = CreateDynamicObject(18763, 2202.944824, -75.701339, 23.049100, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18763, 2202.809326, -51.730930, 23.049100, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18763, 2207.417968, -83.906997, 23.049100, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(18763, 2206.975585, -43.131500, 23.049100, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2213.413818, -95.096496, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2213.411621, -100.312561, 25.890930, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2213.415283, -85.466796, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2213.415283, -75.839607, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2213.406982, -70.533599, 25.890899, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2213.424072, -80.659378, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2213.406250, -90.368972, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2213.411132, -26.327640, 25.890899, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2213.437744, -31.603040, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2213.440185, -41.222320, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2213.437988, -50.839668, 25.583349, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2213.410644, -56.136001, 25.890899, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2213.384033, -46.049480, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2213.362304, -36.342990, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2208.111083, -26.312629, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2198.482177, -26.313030, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2188.849609, -26.313890, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2182.424316, -26.310180, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2176.882812, -26.321172, 25.890899, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2201.089355, -26.308250, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2188.251708, -26.321430, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2176.870361, -31.930019, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.867675, -41.555160, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.866210, -51.183990, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.868164, -60.812370, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.869140, -70.443008, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.868652, -80.074386, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.867187, -89.707000, 25.579399, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2176.869384, -94.513031, 25.583400, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2176.885253, -100.319686, 25.890930, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.873535, -63.536140, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.866943, -50.823780, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.883056, -77.679718, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.885498, -89.453201, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.871826, -37.647048, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19452, 2208.154541, -100.308692, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2198.521240, -100.309570, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2188.895507, -100.307777, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(19452, 2182.474853, -100.303909, 25.583400, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5449, "chicanotr1_lae", "eb_firesc1_LAe2", 0xFF000000);
	tmpobjid = CreateDynamicObject(18762, 2189.496582, -100.290779, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2201.234863, -100.277809, 25.184900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(2111, 2180.923828, -96.200866, 25.140499, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(2111, 2196.694335, -29.749441, 25.125099, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2182.225585, -60.443679, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2180.399414, -60.575111, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2179.550537, -65.620033, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2181.070068, -66.436508, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2182.916748, -66.523658, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2184.014160, -65.934532, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2185.062744, -62.582618, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2184.020019, -61.359279, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(1368, 2186.637451, -69.849876, 26.151500, 0.000000, 0.000000, 270.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18065, "ab_sfammumain", "gun_floor1", 0x00000000);
	tmpobjid = CreateDynamicObject(1368, 2186.677001, -56.964488, 26.151500, 0.000000, 0.000000, 270.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18065, "ab_sfammumain", "gun_floor1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2180.350097, -34.662559, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2181.993164, -34.828609, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2184.959960, -33.510250, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2186.869873, -29.958980, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "bevflower2", 0x00000000);
	tmpobjid = CreateDynamicObject(1368, 2180.417480, -39.900508, 26.151500, 0.000000, 0.000000, 180.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18065, "ab_sfammumain", "gun_floor1", 0x00000000);
	tmpobjid = CreateDynamicObject(1368, 2188.402587, -37.674850, 26.151500, 0.000000, 0.000000, 216.485580, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18065, "ab_sfammumain", "gun_floor1", 0x00000000);
	tmpobjid = CreateDynamicObject(1368, 2191.602783, -29.955310, 26.151500, 0.000000, 0.000000, 266.700286, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18065, "ab_sfammumain", "gun_floor1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2205.566162, -53.492698, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2201.580566, -47.109790, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2211.801269, -40.612709, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2209.596191, -28.682159, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2198.375976, -30.545759, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2199.267822, -39.581539, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2201.770507, -78.744476, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2210.863525, -97.181739, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2209.960449, -85.760063, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2201.690917, -94.792709, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2188.587402, -87.886672, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2193.497314, -96.512138, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2179.703857, -97.932746, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2178.413085, -80.269515, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2185.877197, -46.016410, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(870, 2183.632080, -47.729881, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0x00000000);
	tmpobjid = CreateDynamicObject(638, 2207.107910, -70.916419, 26.940299, 0.000000, 0.000000, 270.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(638, 2207.094238, -56.181789, 26.940299, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19430, 2200.150634, -65.472267, 31.824386, 90.000000, 180.000000, 180.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObject(19377, 2207.853515, -61.741279, 25.397499, 0.000000, 90.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "crazy paving", 0x00000000);
	tmpobjid = CreateDynamicObject(631, 2202.054931, -56.080879, 27.149999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFFFFFF66);
	tmpobjid = CreateDynamicObject(631, 2202.036865, -72.236267, 27.149999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFFFFFF66);
	tmpobjid = CreateDynamicObject(631, 2202.108886, -55.021560, 27.149999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFFFFFF66);
	tmpobjid = CreateDynamicObject(631, 2202.088378, -71.116752, 27.149999, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFFFFFF66);
	tmpobjid = CreateDynamicObject(19377, 2200.059570, -63.617366, 28.130741, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6104, "gazlaw2", "gm_labuld4_d", 0x00000000);
	tmpobjid = CreateDynamicObject(19377, 2208.202880, -70.359703, 20.236700, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "airportwall_256128", 0x00000000);
	tmpobjid = CreateDynamicObject(19377, 2208.221435, -56.834800, 20.236700, 0.000000, 0.000000, 90.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "airportwall_256128", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2177.153076, -26.331174, 24.900903, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.862792, -26.741184, 24.900903, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2176.872802, -99.761192, 24.900903, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(18762, 2177.193115, -100.311218, 24.900903, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17508, "barrio1_lae2", "brickred", 0x00000000);
	tmpobjid = CreateDynamicObject(19377, 2207.854492, -65.450126, 25.399499, 0.000000, 90.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "crazy paving", 0x00000000);
	tmpobjid = CreateDynamicObject(19430, 2200.140625, -62.152256, 31.824386, 90.000000, 180.000000, 180.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObject(19482, 2200.285888, -63.778522, 32.125457, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{000000} REHABILITATION HOSPITAL", 120, "Ariel", 30, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(19482, 2200.285888, -63.778522, 31.455461, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{000000} PALOMINO CREEK", 120, "Ariel", 35, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObject(19543, 2206.245849, -68.720397, 25.466499, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19543, 2191.246093, -68.721206, 25.466499, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19543, 2184.522216, -68.720596, 25.464500, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19543, 2206.246826, -57.173858, 25.464500, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19543, 2191.284667, -57.624839, 25.462499, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19543, 2184.402832, -57.131881, 25.460500, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(736, 2207.046142, -84.118797, 36.134021, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(736, 2202.629394, -75.831687, 36.134021, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(736, 2206.802490, -43.204689, 36.134021, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(736, 2202.513671, -51.862068, 36.134021, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(770, 2180.930175, -96.218261, 25.510700, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(617, 2210.413330, -29.053550, 25.429149, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(19377, 2187.431396, -63.051021, 25.054559, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18763, 2181.960937, -63.545600, 23.049100, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18763, 2181.960937, -63.545600, 23.047100, 0.000000, 0.000000, 45.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2181.117187, -60.300079, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2179.600830, -61.496349, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2178.878173, -62.884220, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2178.802734, -64.296272, 25.691699, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2184.947753, -64.185157, 25.691699, 0.000000, 0.000000, 96.779296, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(615, 2209.333007, -97.064071, 25.431900, 0.000000, 0.000000, 232121.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(868, 2181.146972, -32.268478, 25.506809, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(867, 2185.015380, -30.375459, 25.348440, 0.000000, 0.000000, 93.167930, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(868, 2178.937011, -32.057868, 25.100160, 0.000000, 0.000000, 0.204030, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(880, 2178.994873, -29.270750, 26.255430, 0.000000, 0.000000, 336.332672, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(867, 2183.435546, -31.009399, 25.348440, 0.000000, 0.000000, 156.275939, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(867, 2182.545410, -31.657489, 25.348440, 0.000000, 0.000000, 22.353559, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(867, 2184.583251, -31.355720, 25.348440, 0.000000, 0.000000, 22.353559, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2178.770996, -34.343959, 25.659700, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2183.145019, -33.838790, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2186.438476, -31.851419, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(870, 2185.642089, -28.265289, 25.659700, 0.000000, 0.000000, 30.673700, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(770, 2196.724365, -29.662239, 25.510700, 0.000000, 0.000000, 111.524803, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.905273, -26.332098, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2188.282226, -26.344299, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2201.033691, -26.298889, 25.247869, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.425292, -26.250530, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.416259, -36.339191, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.380859, -46.057949, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.426757, -80.677452, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.403076, -56.109031, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.392089, -70.498550, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.424804, -90.441879, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2213.455566, -100.318939, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2201.222900, -100.298980, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2189.482421, -100.257888, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.902587, -100.382736, 25.954889, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.967773, -37.654109, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.897216, -50.821899, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.912353, -63.507778, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.891601, -77.782333, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(1232, 2176.873291, -89.501731, 25.247900, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(700, 2179.551513, -53.349113, 25.698915, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(3515, 2182.020263, -63.456901, 24.434505, 0.000000, 0.000000, 0.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2181.896728, -31.942737, 25.232496, 0.000000, 0.000000, -53.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2181.896728, -31.942737, 25.232496, 0.000000, 0.000000, -53.000000, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2183.123291, -30.298318, 25.602495, 0.000000, 0.000000, -13.099993, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2183.579833, -28.282346, 24.962491, 0.000000, 0.000000, -67.599990, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2182.696777, -31.315177, 24.962491, 0.000000, 0.000000, -24.499980, -1, -1, -1, 250.00, 250.00);
	tmpobjid = CreateDynamicObject(18676, 2179.925048, -31.789592, 24.902482, 0.000000, 0.000000, -91.400001, -1, -1, -1, 250.00, 250.00);
	return 1;
}

// Base de Verdant Meadows (+ bunker souterrain) - 686 objets (7dd59761-XWqW7Mvs.txt)
stock MapObj_Base()
{
	new tmpobjid;
	tmpobjid = CreateDynamicObjectEx(8249, 290.233703, 2542.110351, 19.718200, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "sanpedock5", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 5, 16640, "a51", "a51_panel2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(8249, 264.771392, 2542.105712, 19.718200, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "sanpedock5", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 5, 16640, "a51", "a51_panel2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(9166, 324.589691, 2549.532714, 19.865900, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "a51_panel2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 4830, "airport2", "sanpedock5", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 341.683135, 2549.541748, 15.692399, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_Abpave_Gen", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, 315.721038, 2543.576904, 20.324071, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, 327.287353, 2543.595458, 20.254064, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 307.223175, 2543.581054, 17.133619, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10763, "airport1_sfse", "airportwind03", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 308.830261, 2543.582519, 17.133619, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10763, "airport1_sfse", "airportwind03", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, 338.638488, 2543.575683, 20.184055, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gallery01_law", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 370.972015, 2530.143554, 16.884450, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 12, 16640, "a51", "concretemanky", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 380.594879, 2530.145996, 16.884450, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(17951, 370.735260, 2529.999755, 17.019559, 0.000000, 0.000000, 89.393981, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "gz_vicdoor1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(17951, 380.038146, 2529.981445, 17.019559, 0.000000, 0.000000, 89.393981, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "gz_vicdoor1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 270.727325, 2581.004882, 15.967920, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 272.392059, 2581.008544, 16.481039, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 274.057708, 2581.005859, 15.463910, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 275.732757, 2581.007080, 16.481039, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 277.396545, 2581.005371, 15.463910, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 279.056030, 2581.009033, 16.481039, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 280.717224, 2581.008056, 15.463910, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 282.384643, 2581.008544, 16.481039, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 284.048858, 2581.005615, 15.463910, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 285.712127, 2581.006591, 16.481039, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 287.376312, 2581.004394, 15.967900, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16644, "a51_detailstuff", "steel256128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 282.569610, 2580.346923, 11.312199, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 275.585937, 2580.347412, 11.312199, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 273.712402, 2600.701171, 14.855469, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 5154, "dkcargoshp_las2", "green_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 274.012390, 2600.721191, 15.158479, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18050, "ammu_2flrprops", "gun_target1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 281.425476, 2603.632812, 14.339159, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 5154, "dkcargoshp_las2", "green_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 281.665130, 2603.645507, 14.745200, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 284.775177, 2596.970947, 14.255709, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 288.525146, 2596.505859, 15.068819, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targeta", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 272.112731, 2625.916992, 15.468779, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18050, "ammu_2flrprops", "gun_target1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 279.754669, 2639.594970, 15.468779, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 265.924102, 2674.279541, 24.224899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18050, "ammu_2flrprops", "gun_target1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 288.608306, 2649.430419, 15.468779, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 1736, "cj_ammo", "CJ_mantarget", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 269.403350, 2670.585205, 21.527540, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targeta", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19980, 279.310028, 2680.177734, 17.710430, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 285.090484, 2675.159667, 18.126529, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 5154, "dkcargoshp_las2", "green_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, 285.431732, 2675.211425, 18.427530, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targeta", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19949, 288.980072, 2680.113769, 19.526620, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 1736, "cj_ammo", "CJ_mantarget", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19949, 269.188934, 2677.818603, 24.900909, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 1736, "cj_ammo", "CJ_mantarget", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 309.653594, 2544.282470, 17.133600, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "LASLACMA96", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 306.335388, 2544.287597, 17.133600, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "LASLACMA96", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 307.995452, 2544.112304, 18.951700, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "LASLACMA96", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 422.663116, 2617.067626, 38.356658, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 11301, "carshow_sfse", "concreteslab_small", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.181976, 2615.322021, 33.146301, 0.000000, 0.000000, -60.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 415.914733, 2625.107177, 38.356700, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 11301, "carshow_sfse", "concreteslab_small", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.877532, 2626.537597, 42.714389, 0.000000, 0.000000, -40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 410.878295, 2623.883789, 28.699399, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 417.067596, 2616.508544, 28.699399, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, 417.199127, 2616.345947, 39.368251, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 422.663116, 2617.067626, 33.058399, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 430.078002, 2622.846191, 32.037158, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, 411.027099, 2623.698486, 39.368251, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 422.264892, 2610.316162, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 409.680145, 2625.318847, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 415.941650, 2617.772216, 36.103775, 90.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17588, "lae2coast_alpha", "plainglass", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.589782, 2618.651123, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 415.914733, 2625.107177, 33.058399, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 423.340362, 2630.873291, 32.037158, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 418.929595, 2629.023925, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 433.278167, 2619.407958, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 420.205688, 2635.115234, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 432.964416, 2634.379150, 32.037158, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.630859, 2624.724121, 27.607009, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 425.850738, 2635.192871, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 435.217041, 2631.388427, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 432.517028, 2634.613281, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.123138, 2632.778076, 42.087001, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 425.830993, 2623.342529, 26.501070, 55.000000, 0.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "mp_burn_ceiling", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.725982, 2618.764892, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 423.235565, 2626.481201, 26.501070, 55.000000, 0.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "mp_burn_ceiling", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 419.066650, 2629.138427, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 424.152313, 2622.881103, 38.211280, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19325, 425.399291, 2621.406738, 35.207370, 90.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF000000);
	tmpobjid = CreateDynamicObjectEx(19325, 421.235015, 2626.370605, 35.207370, 90.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF000000);
	tmpobjid = CreateDynamicObjectEx(1897, 424.152313, 2622.881103, 34.181869, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 424.152313, 2622.881103, 36.304790, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 424.818756, 2622.122558, 35.194000, 90.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 423.805541, 2623.310546, 42.277080, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 430.043304, 2623.256835, 37.650600, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18880, "speedcamera1", "metallamppost4", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 422.508514, 2624.871337, 36.327129, 0.000000, 0.000000, 220.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 422.508514, 2624.871337, 34.181900, 0.000000, 0.000000, 220.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 421.854125, 2625.653320, 35.194000, 90.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 423.296417, 2631.298583, 37.650650, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18880, "speedcamera1", "metallamppost4", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 432.925567, 2634.804199, 37.650600, 0.000000, 90.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18880, "speedcamera1", "metallamppost4", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.712463, 2626.530273, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.168823, 2615.207275, 33.146301, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2184, 417.354125, 2620.528320, 33.144599, 0.000000, 0.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2184, 419.434906, 2618.526611, 33.146598, 0.000000, 0.000000, -7.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2184, 417.250488, 2623.400878, 33.142601, 0.000000, 0.000000, 265.895111, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1761, 419.122436, 2627.770263, 33.145401, 0.000000, 0.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "sl_vicwall01", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 2591, "ab_partition1", "ab_fabricCheck2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1761, 425.123504, 2620.565917, 33.145401, 0.000000, 0.000000, -50.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "sl_vicwall01", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 2591, "ab_partition1", "ab_fabricCheck2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, 427.055206, 2618.283447, 34.015598, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99FF00);
	tmpobjid = CreateDynamicObjectEx(631, 418.359497, 2628.901855, 34.015598, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99FF00);
	tmpobjid = CreateDynamicObjectEx(19786, 423.109375, 2614.795898, 35.744400, 0.000000, 0.000000, -6270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 19173, "samppictures", "samppicture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19786, 414.146209, 2625.528808, 35.744400, 0.000000, 0.000000, -4270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 19173, "samppictures", "samppicture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 421.037841, 2626.338378, 35.759799, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, 419.701721, 2627.208740, 34.902099, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic8", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 425.152801, 2621.375244, 35.356788, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2261, 426.531768, 2618.959228, 35.823829, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic5", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(18075, 429.435882, 2623.863281, 37.539299, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD1(EDGE)", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.874603, 2626.540527, 33.146301, 0.000000, 0.000000, -40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12855, "cunte_cop", "sw_brick05", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.877502, 2626.537597, 28.694940, 0.000000, 0.000000, -40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.714660, 2626.526855, 42.714401, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 418.928161, 2629.020263, 42.714401, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 423.808563, 2623.313232, 42.277080, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.586334, 2618.649169, 42.714401, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.166351, 2615.210449, 42.714401, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.179565, 2615.325195, 42.714401, 0.000000, 0.000000, -60.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 422.265441, 2610.320068, 42.714401, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 409.683898, 2625.320068, 42.714401, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 414.713836, 2626.526611, 28.694900, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 418.926757, 2629.020996, 28.694900, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.585998, 2618.649902, 28.694900, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.165039, 2615.208740, 28.694900, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 424.180358, 2615.325683, 28.694900, 0.000000, 0.000000, -60.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 422.264556, 2610.320068, 28.694900, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 409.684082, 2625.319335, 28.694900, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 432.924194, 2619.718994, 32.039299, 0.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2591, "ab_partition1", "ab_fabricCheck2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 420.734222, 2634.151611, 32.039299, 0.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2591, "ab_partition1", "ab_fabricCheck2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(638, 421.606964, 2627.102050, 32.826698, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(638, 426.064208, 2621.570312, 32.826698, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(18075, 433.790496, 2633.055908, 37.539299, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.126220, 2632.780761, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 435.213287, 2631.386962, 42.087001, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.631347, 2624.722656, 42.087001, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 433.275390, 2619.410888, 42.087001, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.725097, 2618.768798, 42.087001, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 419.070098, 2629.140625, 42.087001, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 420.208496, 2635.112304, 42.087001, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 425.849853, 2635.188964, 42.087001, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 432.516479, 2634.609375, 42.087001, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.634826, 2624.724609, 33.146301, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17146, "cuntwroad", "Tar_blenddrtwhiteline", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 435.213073, 2631.387695, 27.607000, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 434.122283, 2632.780029, 27.607000, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 432.516082, 2634.609375, 27.607000, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 425.849792, 2635.188964, 27.607000, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 420.208465, 2635.112304, 27.607000, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 419.070648, 2629.139160, 27.607000, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 427.727478, 2618.768554, 27.607000, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 433.276062, 2619.411376, 27.607000, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 425.780273, 2621.260498, 34.339408, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic5", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 429.260223, 2617.156250, 34.849510, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_landscap1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 421.301879, 2626.647460, 34.339408, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic8", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19172, 419.483245, 2628.803222, 35.230091, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19173, "samppictures", "samppicture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19172, 427.454895, 2619.214355, 35.230091, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19173, "samppictures", "samppicture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, 429.123229, 2618.020263, 33.668190, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14420, "dr_gsbits", "mp_apt1_pic1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, 420.721771, 2628.105224, 33.568199, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_picture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 283.416625, 2241.323242, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 293.915283, 2241.319824, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 304.411041, 2241.316406, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 309.549102, 2241.299316, -59.723400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 304.677062, 2236.475097, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 304.330200, 2250.997070, -64.905097, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 308.629669, 2235.636230, -69.234527, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 295.290893, 2242.536621, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 307.054229, 2235.737060, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14383, "burg_1", "kit_windo_12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 295.043640, 2236.476074, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 285.413848, 2236.472900, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 275.792907, 2236.474365, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 282.129150, 2242.429931, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 277.631011, 2242.407958, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 308.629669, 2235.636230, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 304.253173, 2235.495361, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 299.719635, 2242.451416, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 286.416259, 2242.373779, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 290.914398, 2242.395751, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 276.351531, 2241.110839, -64.068702, 10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 272.518310, 2246.106933, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 282.139312, 2246.107666, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 291.767578, 2246.109130, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 274.495788, 2241.388183, -59.725498, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 304.253204, 2235.495361, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 304.253173, 2235.495361, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 299.719604, 2242.451416, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 295.290893, 2242.536621, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 290.914398, 2242.395751, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 286.416290, 2242.373779, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 282.129211, 2242.429931, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 277.631011, 2242.407958, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 277.666412, 2235.429931, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 277.666412, 2235.429931, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 282.164550, 2235.451904, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 282.164611, 2235.451904, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 286.451690, 2235.465820, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 286.451660, 2235.465820, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 290.949798, 2235.457763, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 290.949798, 2235.457763, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 295.326293, 2235.558593, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 295.326293, 2235.558593, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 299.755004, 2235.473388, -69.234497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, 299.755035, 2235.473388, -70.214401, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18800, "mroadhelix1", "concreteoldpainted1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 299.410705, 2246.110351, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 302.693664, 2235.730712, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 298.253509, 2235.727783, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 293.833526, 2235.737548, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 289.292541, 2235.731933, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 284.932525, 2235.758544, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 280.450927, 2235.718505, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 276.187438, 2235.723876, -66.321968, 0.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 272.914581, 2241.321289, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 286.852691, 2241.109619, -64.068702, 10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 297.350158, 2241.108398, -64.068702, 10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 307.847625, 2241.100585, -64.068702, 10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 276.387084, 2241.461425, -64.068702, -10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 286.878875, 2241.461181, -64.068702, -10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 297.370971, 2241.462646, -64.068702, -10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 304.140411, 2250.843017, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 304.816894, 2249.504882, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 309.559173, 2252.443115, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1499, 309.561676, 2246.114746, -70.213897, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "vaultFloor", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 307.870880, 2241.462402, -64.068702, -10.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 13059, "ce_fact03", "sw_newcorrug", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 304.408996, 2250.943603, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 274.495819, 2241.388183, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 309.557098, 2241.299316, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 309.555206, 2246.860839, -65.966201, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1569, 305.409729, 2249.457031, -70.229103, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4552, "ammu_lan2", "corporate1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1569, 308.407287, 2249.461669, -70.229103, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4552, "ammu_lan2", "corporate1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.101928, 2249.929687, -75.498207, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14407, "carter_block", "ab_stripped_floor2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 314.344787, 2248.486328, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 309.549102, 2241.299316, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 309.547180, 2252.443115, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 309.551208, 2246.860839, -65.966201, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "corugwall_sandy", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 314.380187, 2245.256591, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.102081, 2259.560546, -75.498207, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14407, "carter_block", "ab_stripped_floor2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.098327, 2269.191894, -75.498207, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14407, "carter_block", "ab_stripped_floor2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 319.074218, 2253.215820, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 324.004669, 2245.256835, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 319.073608, 2262.847900, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 319.074493, 2272.479736, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 328.838134, 2250.153320, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 328.838531, 2259.775878, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 328.838958, 2269.395263, -70.216400, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 323.971923, 2273.645019, -70.216400, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 314.780883, 2246.773681, -65.925292, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "dam_terazzo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.400177, 2269.241455, -70.104393, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "dam_terazzo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.400726, 2259.608154, -70.104393, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "dam_terazzo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 324.398712, 2249.977050, -70.104393, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "dam_terazzo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 315.253509, 2250.256347, -67.360496, 35.000000, 90.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "dam_terazzo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2913, 376.826385, 2610.118896, 16.451200, 0.000000, 90.000000, 8.220000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2916, 380.088256, 2604.092773, 15.595600, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2913, 373.061798, 2609.456054, 16.451200, 0.000000, 90.000000, 8.220000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2916, 379.655059, 2604.253417, 15.595600, 0.000000, 0.000000, 41.220001, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2916, 379.770507, 2604.589355, 15.595600, 0.000000, 0.000000, 171.479949, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2916, 379.938690, 2604.886474, 15.595600, 0.000000, 0.000000, 133.439956, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2913, 380.666107, 2602.948486, 15.752599, 0.000000, 90.000000, 20.820009, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2913, 381.065521, 2599.582519, 15.752599, 0.000000, 90.000000, 90.359992, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16640, "a51", "ws_metalpanel1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1294, 382.026794, 2603.646972, 15.478099, 0.000000, 180.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1294, 380.327789, 2612.022705, 15.478099, 0.000000, 180.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1294, 373.617218, 2610.723876, 15.478099, 0.000000, 180.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1294, 375.261077, 2602.286376, 15.478099, 0.000000, 180.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 279.768371, 2234.698974, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 290.266326, 2234.699462, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 300.766113, 2234.699462, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 311.266998, 2234.698974, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 298.960906, 2247.792480, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 288.462921, 2247.793701, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 277.968536, 2247.797119, -70.270401, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 273.763092, 2238.830810, -66.321998, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2370, 273.806365, 2243.070068, -66.321998, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 9220, "sfn_apart02sfn", "newindow12", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 283.723022, 2467.377929, 15.400500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 273.224273, 2467.376953, 15.400500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 264.382904, 2467.382324, 15.398500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 283.721527, 2457.743408, 15.400500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 273.224853, 2457.741943, 15.400500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 264.368286, 2457.742919, 15.398500, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10778, "airportcpark_sfse", "ws_carpark3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -132.394348, 2385.802246, -81.623016, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3653, "beachapts_lax", "eastwall4_LAe2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -127.536743, 2385.796875, -85.520606, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -132.435333, 2382.168701, -85.520599, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -137.233779, 2386.109863, -85.520606, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19329, 360.401672, 2531.392578, 17.703779, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19962, "samproadsigns", "greenbackgroundsign", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 19962, "samproadsigns", "greenbackgroundsign", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -132.363861, 2388.151123, -85.520599, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "white", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -132.414337, 2385.802978, -85.607032, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19853, "mihouse1", "tilesswimmingpool2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 19853, "mihouse1", "tilesswimmingpool2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, -128.161193, 2382.810058, -84.620498, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99FF00);
	tmpobjid = CreateDynamicObjectEx(2138, -136.723251, 2384.332763, -85.522201, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 3, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2140, -136.729019, 2383.198730, -85.519996, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 3, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2163, -137.312805, 2385.425292, -83.918701, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2200, -130.787643, 2382.258789, -85.519897, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3653, "beachapts_lax", "eastwall4_LAe2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1800, -133.490402, 2387.043212, -85.519897, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1701, "cj_med_beds", "CJ_DUVET1", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1744, -133.764419, 2382.098876, -83.591888, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1744, -133.764419, 2382.098876, -84.605987, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1744, -133.764419, 2382.098876, -84.095886, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, -129.306274, 2382.329589, -83.319770, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 11738, "mediccase1", "medicalbox1b", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, -135.816360, 2388.042236, -83.305831, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14600, "paperchase_bits2", "ab_medbag", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, -132.404464, 2387.567626, -84.164016, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14599, "paperchasebits", "sign_firstaid", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2138, -130.886810, 2387.624511, -85.522201, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 3, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, -131.231826, 2382.751708, -83.208999, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14600, "paperchase_bits2", "ab_medbag", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -127.571662, 2385.581542, -76.703712, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19381, -137.188140, 2387.076171, -76.703712, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19381, -132.406188, 2382.211914, -76.703697, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19381, -132.353302, 2388.100341, -76.703697, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19329, 360.401367, 2531.172363, 17.703779, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "cj_white_wall2", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{ffffff} FIRST AID", 80, "Ariel", 40, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(19376, 309.569061, 2241.299316, -70.216423, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16093, "a51_ext", "BLOCK", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1744, -139.185684, 2380.356933, -83.674705, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1563, -136.762573, 2387.499511, -84.702079, 94.600013, 0.000000, -88.899925, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1563, -136.760986, 2387.109130, -84.701278, 94.600013, 0.000000, -89.699966, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1563, -136.759506, 2386.808837, -84.701278, 94.600013, 0.000000, -89.699966, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 4828, "airport3_las", "gnhotelwall02_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, -135.881683, 2382.751708, -83.899002, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14599, "paperchasebits", "sign_firstaid", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -127.619926, 2388.060058, -81.919548, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19089, -127.619926, 2382.256347, -81.919548, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19089, -137.150024, 2382.256347, -81.919548, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19089, -137.150024, 2388.059570, -81.919548, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4835, "airoads_las", "grassdry_128HV", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19329, 430.989654, 2617.617431, 33.665225, 0.000000, 0.000000, 38.900001, 300.00, 300.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{6666ff} by  Kova", 120, "Ariel", 40, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(1897, 421.854125, 2625.653320, 36.583980, 90.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1897, 424.817443, 2622.122070, 36.583980, 90.000000, 90.000000, 130.000000, 300.00, 300.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 2755, "ab_dojowall", "mp_apt1_roomfloor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(3279, 410.520385, 2545.200439, 15.571399, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19911, 344.365814, 2549.514648, 18.885799, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3279, 234.850494, 2543.075683, 15.481399, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(9241, 348.955993, 2458.712890, 17.030710, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(9241, 310.585998, 2458.782226, 17.030710, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3268, 375.405029, 2540.015869, 15.338700, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3763, 301.197235, 2567.075439, 48.177600, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1682, 264.837188, 2543.816894, 29.728099, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3763, 441.175048, 2470.479980, 29.637170, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3366, 375.462463, 2540.316894, 15.633299, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1569, 390.324462, 2532.527832, 15.449700, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(16771, 402.542541, 2454.724609, 22.062700, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 360.918884, 2470.991455, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 336.514862, 2470.933105, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 336.542541, 2446.544921, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 322.939880, 2446.643554, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 361.306518, 2446.610595, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 322.505249, 2470.975341, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 298.157440, 2471.011718, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19124, 298.191284, 2446.733398, 17.994899, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1617, 341.606231, 2555.451171, 20.191509, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1617, 329.105529, 2555.411621, 20.191509, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1617, 315.624267, 2555.427246, 20.191509, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2359, 270.015686, 2580.566894, 15.631299, 0.000000, 0.000000, 34.929100, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2359, 269.341674, 2580.996093, 15.631299, 0.000000, 0.000000, 324.929107, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2359, 284.158386, 2579.794677, 15.631299, 0.000000, 0.000000, 34.929100, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2042, 280.062500, 2577.701660, 15.569499, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2042, 282.744812, 2582.272216, 15.563500, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2042, 281.554687, 2581.621826, 15.563500, 0.000000, 0.000000, 230.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2042, 281.958740, 2582.289550, 15.563500, 0.000000, 0.000000, 2320.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3031, 427.120605, 2474.174316, 25.422899, 0.000000, 0.000000, 148.893020, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14411, 425.069488, 2625.212890, 29.951599, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2083, 421.040863, 2624.726074, 33.145198, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2083, 424.639678, 2622.005859, 33.145198, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2266, 419.954864, 2626.897705, 36.436038, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2261, 418.910339, 2628.125976, 35.823829, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2266, 425.053192, 2620.699462, 36.235038, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2261, 425.900543, 2619.738769, 34.895259, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1724, 432.671752, 2624.193603, 32.123699, 0.000000, 0.000000, 275.065673, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1723, 432.145843, 2621.968017, 32.123199, 0.000000, 0.000000, 1300.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2311, 430.660614, 2623.203613, 32.123298, 0.000000, 0.000000, 1300.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1724, 429.545196, 2620.348632, 32.123699, 0.000000, 0.000000, -2705.065673, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1723, 421.403045, 2632.162109, 32.123199, 0.000000, 0.000000, 131800.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1724, 420.857421, 2629.809570, 32.123699, 0.000000, 0.000000, 85.654510, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2311, 423.855010, 2631.996337, 32.123298, 0.000000, 0.000000, 1300.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1724, 424.378936, 2633.702636, 32.123699, 0.000000, 0.000000, 330.227844, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14455, 433.658508, 2620.133544, 33.636871, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14455, 424.241363, 2638.122802, 33.636901, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1569, 434.825134, 2631.831054, 32.122798, 0.000000, 0.000000, 490.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1569, 432.892578, 2634.124755, 32.122798, 0.000000, 0.000000, 4270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19377, 429.268005, 2623.520996, 26.881399, -0.008000, 0.000000, -50.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19377, 424.263702, 2630.190917, 26.881399, -0.008000, 0.000000, -50.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 418.150482, 2633.221191, 32.125400, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 417.130889, 2632.363525, 33.473400, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 419.171752, 2634.079833, 32.125400, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 417.130889, 2632.363525, 32.125400, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 430.365997, 2617.121826, 32.125400, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 431.386199, 2617.978027, 32.125400, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 432.407958, 2618.832763, 32.125400, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2161, 431.886657, 2618.390625, 33.473400, 0.000000, 0.000000, 4180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2167, 428.092193, 2618.448974, 32.125701, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2163, 427.499084, 2619.155029, 32.125900, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2200, 419.427917, 2628.996093, 32.125701, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 419.589965, 2620.987060, 38.214401, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 421.285339, 2633.566162, 37.539299, 0.000000, 0.000000, 40.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2267, 417.713867, 2630.958251, 34.843418, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2266, 425.869476, 2621.871337, 35.411899, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2266, 418.216979, 2631.102050, 35.714241, 0.000000, 0.000000, 130.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 412.935974, 2623.099853, 46.993888, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 407.845031, 2628.498046, 46.993888, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 408.485992, 2625.911132, 46.993888, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(880, 420.293518, 2611.360351, 46.668128, 0.000000, 0.000000, 84.606849, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(880, 425.997741, 2606.366455, 46.668128, 0.000000, 0.000000, 84.606849, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 423.143707, 2613.149902, 46.272541, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 422.416748, 2610.818359, 44.828769, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 425.860504, 2607.841552, 44.012561, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(880, 423.579467, 2608.679687, 46.668128, 0.000000, 0.000000, 84.606849, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 423.749389, 2609.571044, 43.709548, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 425.277435, 2609.328613, 46.738269, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(758, 422.451873, 2612.068847, 46.738269, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(822, 421.152557, 2611.515380, 43.721050, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(822, 426.737396, 2608.039794, 43.721050, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 420.135345, 2611.289062, 44.116489, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 422.796356, 2608.892822, 47.020919, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 425.348632, 2606.579589, 44.116489, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 423.213500, 2614.658203, 47.323928, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 423.053314, 2614.915039, 47.323928, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(865, 422.841918, 2615.236572, 47.323928, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19377, 293.957244, 2250.985595, -70.300247, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 276.051940, 2236.840820, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 309.169128, 2240.428222, -70.213699, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 309.167724, 2241.096923, -70.213699, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 309.166748, 2241.761474, -70.213699, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 275.378204, 2236.839599, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 279.723876, 2236.833740, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 280.397613, 2236.834960, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 288.541137, 2236.830322, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 289.214874, 2236.831542, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 284.872528, 2236.819091, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 284.198791, 2236.817871, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 306.294311, 2236.810546, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 306.968048, 2236.811767, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 302.623870, 2236.835937, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 301.950134, 2236.834716, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 298.147857, 2236.839599, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 297.474121, 2236.838378, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 293.803924, 2236.839355, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 293.130187, 2236.838134, -70.213699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 284.668029, 2245.737548, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 283.992645, 2245.737304, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 297.204742, 2245.758789, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 297.884704, 2245.758789, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 276.187652, 2245.725830, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 275.512268, 2245.725585, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 280.351867, 2245.749511, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 279.671905, 2245.749511, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 289.089111, 2245.748535, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 288.409149, 2245.748535, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 293.493957, 2245.754882, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 292.813995, 2245.754882, -70.213699, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14411, 313.365203, 2246.990478, -73.408996, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2068, 376.343505, 2607.165039, 19.178230, 0.000000, 0.000000, 11.407839, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1327, 375.628845, 2599.100341, 15.475700, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19631, 376.604400, 2598.589599, 15.900099, 50.000000, 90.000000, 58.560001, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19631, 376.626922, 2599.473144, 15.900099, 50.000000, 50.000000, 106.920013, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2915, 373.754577, 2603.820068, 15.599200, 0.000000, 0.000000, 94.620002, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2915, 373.521545, 2605.809814, 15.599200, 0.000000, 0.000000, 94.620002, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2629, 377.334472, 2609.672119, 15.478619, 0.000000, 0.000000, 8.159999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2629, 373.585388, 2609.016113, 15.478619, 0.000000, 0.000000, 8.159999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14791, 388.850189, 2611.296386, 17.507499, 0.000000, 0.000000, 13.079999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 380.274108, 2604.583740, 15.595600, 0.000000, 0.000000, 133.439956, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 380.318756, 2604.908447, 15.595600, 0.000000, 0.000000, 9.419919, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2628, 375.993774, 2595.393798, 15.477080, 0.000000, 0.000000, 100.020027, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2628, 376.570159, 2591.373779, 15.477080, 0.000000, 0.000000, 100.020027, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2628, 379.693572, 2607.117187, 15.477100, 0.000000, 0.000000, 281.059936, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 381.056976, 2612.923828, 15.476750, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 381.878753, 2612.994873, 15.476750, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 382.572692, 2613.179443, 15.476750, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1985, 392.218414, 2597.107666, 18.485300, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(12957, 398.026580, 2589.968994, 15.985150, 0.000000, 0.000000, 325.070861, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 390.419708, 2591.619384, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1985, 390.623992, 2603.384521, 18.485300, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1985, 391.416290, 2600.252929, 18.485300, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 396.522033, 2592.873779, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 391.653839, 2591.871826, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 392.842224, 2592.139892, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 394.074676, 2592.398437, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 395.322235, 2592.661376, 15.618399, 0.000000, 0.000000, 11.040010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 395.959838, 2592.960449, 15.866399, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 391.146606, 2591.759277, 15.866399, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 392.349914, 2592.059570, 15.866399, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 393.553222, 2592.359863, 15.866399, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 394.756530, 2592.660156, 15.866399, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 396.522003, 2592.873779, 15.990400, 0.000000, 22.000000, 11.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 395.322204, 2592.661376, 16.114400, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 394.074707, 2592.398437, 16.114400, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 392.842193, 2592.139892, 16.114400, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 391.653808, 2591.871826, 16.114400, 0.000000, 0.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2060, 390.419708, 2591.619384, 15.990400, 0.000000, -22.000000, 11.039999, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(864, 382.774169, 2587.933593, 14.866049, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(864, 375.713500, 2586.897216, 14.665049, 0.000000, 0.000000, 55.919990, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(864, 396.950897, 2590.625732, 14.866049, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(864, 398.978118, 2587.748779, 15.169059, 0.000000, 0.000000, 316.258178, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(819, 398.373718, 2594.147460, 14.217510, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2670, 381.304687, 2587.183837, 15.651200, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19922, 381.950805, 2590.330078, 15.452599, 0.000000, 0.000000, 11.940010, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1479, 392.711486, 2600.554199, 16.935699, 6.000000, 0.000000, 104.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1362, 384.695312, 2589.363769, 16.123300, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19942, 382.889465, 2590.709960, 16.345500, 0.000000, 0.000000, -164.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19942, 383.093536, 2590.185791, 16.345500, 0.000000, 0.000000, -207.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19942, 382.727508, 2590.359130, 16.345500, 0.000000, 0.000000, -164.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19942, 382.455291, 2590.338623, 16.345500, 0.000000, 0.000000, -207.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2672, 383.030364, 2592.526855, 15.746199, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2676, 394.847229, 2594.607421, 15.595100, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2671, 379.831848, 2609.824951, 15.502300, 0.000000, 0.000000, 82.894027, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2671, 386.944305, 2606.509521, 15.502300, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18901, 382.376403, 2591.069335, 16.298500, 90.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18901, 381.877929, 2590.326416, 16.298500, 90.000000, 0.000000, 163.080017, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18901, 382.207397, 2590.034667, 16.298500, 90.000000, 0.000000, 177.323928, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18924, 381.885711, 2590.780273, 16.263700, 0.000000, -90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 384.862792, 2590.707031, 15.480799, 0.000000, 0.000000, 207.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 379.534362, 2589.846435, 15.480799, 0.000000, 0.000000, 146.640014, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 387.313385, 2605.876220, 15.480799, 0.000000, 0.000000, 189.480026, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 388.524169, 2606.337158, 15.480799, 0.000000, 0.000000, 181.440063, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 384.120727, 2611.953857, 15.480799, 0.000000, 0.000000, 94.260047, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19996, 384.587432, 2610.464599, 15.480799, 0.000000, 0.000000, 119.820060, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19110, 381.554199, 2590.611572, 16.333900, -16.000000, -88.000000, 2.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.627593, 2600.454833, 16.112300, -26.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19938, 385.783660, 2600.800781, 16.212200, -90.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19937, 384.876312, 2600.558837, 14.973730, 0.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19938, 383.969207, 2600.315429, 16.212200, -90.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.053405, 2600.299316, 16.112300, -4.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.135406, 2600.321533, 16.112300, -6.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.217498, 2600.343750, 16.112300, -8.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.299499, 2600.365966, 16.112300, -14.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.381500, 2600.388183, 16.112300, -16.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.463592, 2600.410400, 16.112300, -22.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1945, 384.545593, 2600.432617, 16.112300, -24.000000, 0.000000, 105.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 384.815460, 2600.551757, 16.116600, 0.000000, 0.000000, -75.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 385.604400, 2600.777832, 16.116600, 0.000000, 0.000000, -75.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 385.336212, 2600.696777, 16.116600, 0.000000, 0.000000, -75.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2916, 385.085479, 2600.626953, 16.116600, 0.000000, 0.000000, -75.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 328.057891, 2268.466552, -75.412033, 0.000000, 0.000000, 354.506805, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1421, 328.099761, 2269.562255, -74.604698, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 323.926177, 2260.709960, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2969, 319.974212, 2256.295166, -74.591499, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(944, 326.431427, 2268.933593, -74.546897, 0.000000, 0.000000, 91.483619, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3761, 320.024627, 2270.250488, -73.525093, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1685, 322.397521, 2271.849365, -74.806213, 0.000000, 0.000000, 356.580322, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1348, 327.686004, 2265.739990, -74.723899, 0.000000, 0.000000, 2.697350, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1687, 326.802612, 2272.435302, -74.634246, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3761, 320.030975, 2264.020019, -73.525093, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3761, 320.029754, 2257.800292, -73.525093, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1421, 324.092651, 2272.167724, -74.604698, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 328.291168, 2267.943603, -75.412033, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 328.320983, 2267.436523, -75.412033, 0.000000, 0.000000, 7.809000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 327.813415, 2268.035644, -75.412033, 0.000000, 0.000000, 2.952559, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 327.765533, 2267.482177, -75.412033, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3015, 328.010650, 2266.951660, -75.412033, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3761, 327.934417, 2255.734863, -73.525093, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 324.722503, 2261.583984, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 324.829040, 2262.452880, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 324.810974, 2260.695556, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 323.974273, 2262.563720, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 323.966949, 2261.682617, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 323.863098, 2261.366210, -74.379798, 0.000000, 0.000000, 8.717439, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 323.170989, 2261.479736, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 324.778533, 2261.310058, -74.379798, 0.000000, 0.000000, 348.238952, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2969, 320.110382, 2257.165039, -74.591499, 0.000000, 0.000000, 358.731719, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2969, 320.123168, 2256.746826, -74.591499, 0.000000, 0.000000, 1.452260, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2969, 320.040618, 2257.655761, -74.591499, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.636108, 2255.672119, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.076263, 2255.688720, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.062805, 2256.569824, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.624206, 2256.753417, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.430694, 2257.717041, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.796173, 2257.848144, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.451019, 2258.615722, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.551300, 2258.633544, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.991546, 2258.644531, -73.798301, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.051025, 2263.655273, -73.798301, 0.000000, 0.000000, 88.038528, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.525909, 2263.241210, -73.798301, 0.000000, 0.000000, 95.100219, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.200012, 2262.752441, -73.798301, 0.000000, 0.000000, 83.553680, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.634094, 2262.259277, -73.798301, 0.000000, 0.000000, 92.952560, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 319.761901, 2270.437744, -73.798301, 0.000000, 0.000000, 89.306777, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.176239, 2271.398925, -73.798301, 0.000000, 0.000000, 88.038528, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2358, 320.278350, 2270.522705, -73.798301, 0.000000, 0.000000, 89.419456, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2197, 327.745544, 2251.935791, -75.412498, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2197, 327.744506, 2251.255126, -75.412498, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.464813, 2249.737548, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.467437, 2249.070556, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.461914, 2248.402099, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.456390, 2247.733886, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.456756, 2247.061279, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.448455, 2246.380615, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 328.449035, 2245.696044, -75.411697, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 325.280212, 2245.618896, -75.411697, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 324.605957, 2245.623535, -75.411697, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 323.933380, 2245.622070, -75.411697, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11729, 323.267364, 2245.621582, -75.411697, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(944, 319.943084, 2251.452880, -74.546897, 0.000000, 0.000000, 91.483619, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1685, 322.082244, 2253.463378, -74.806213, 0.000000, 0.000000, 353.755981, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1431, 321.817596, 2251.472412, -74.911262, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 326.424652, 2246.001220, -75.054901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1271, 327.307830, 2245.860595, -75.054901, 0.000000, 0.000000, 21.402050, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1224, 321.637634, 2249.821533, -74.909103, 0.000000, 0.000000, 4.595270, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1224, 327.091308, 2250.669677, -74.909103, 0.000000, 0.000000, 4.595270, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1224, 322.190582, 2256.314941, -74.909103, 0.000000, 0.000000, 4.595270, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1224, 322.228302, 2271.764160, -73.462799, 0.000000, 0.000000, 12.077899, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 321.455749, 2248.024414, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 325.707763, 2247.983642, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 321.447601, 2252.985351, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 321.354949, 2259.025634, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 321.164520, 2265.546142, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 320.989105, 2270.924072, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 325.569427, 2253.031250, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 325.537445, 2259.051025, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 325.609466, 2265.497558, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1893, 325.709564, 2270.853271, -70.002113, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.661437, 2253.496582, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 328.101806, 2253.504394, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 328.143920, 2254.409912, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.543701, 2254.422119, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.510162, 2255.342529, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.831939, 2255.124755, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 328.269958, 2255.369140, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 328.041534, 2256.407714, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.722747, 2256.245117, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 328.440795, 2256.491455, -73.813102, 0.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3383, 327.941711, 2261.819091, -75.411102, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(16641, 332.910003, 2269.758300, -74.800773, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.934387, 2262.452636, -73.878097, 90.000000, 45.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1636, 327.824401, 2262.759521, -73.878097, 90.000000, 45.000000, 30.673700, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2976, 328.029968, 2260.879150, -74.358657, 0.000000, 0.000000, 5.962629, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 304.139282, 2247.792968, -71.928001, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 299.411743, 2242.886230, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 289.779205, 2242.888916, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 280.152770, 2242.889648, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 270.520538, 2242.887207, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 279.269836, 2239.581298, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 288.901824, 2239.581054, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 298.532440, 2239.580322, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19461, 308.166137, 2239.579345, -71.928001, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 282.417388, 2246.119873, -65.032897, 0.000000, 10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 294.726654, 2246.155517, -65.032897, 0.000000, 10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 282.377685, 2236.473388, -65.032897, 0.000000, -10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 295.225921, 2236.394042, -65.032897, 0.000000, -10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 308.068145, 2236.422607, -65.032897, 0.000000, -10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 307.939300, 2240.821289, -64.043899, 0.000000, 10.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18075, 309.568969, 2251.293212, -65.034698, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3268, 274.096801, 2462.292968, 15.461600, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18980, 276.455413, 2452.810791, 14.987600, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(18980, 271.610992, 2452.795166, 14.985600, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19903, 277.141998, 2459.155273, 15.478400, 0.000000, 0.000000, 86.113098, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(936, 288.290313, 2467.540039, 15.888310, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(937, 288.216186, 2465.635742, 15.992250, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(941, 288.211669, 2459.931152, 15.992799, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(937, 288.215667, 2463.729736, 15.992250, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(937, 288.215270, 2461.833984, 15.992250, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19899, 281.213775, 2456.127441, 15.484299, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19900, 279.447906, 2456.142822, 15.484140, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19815, 288.982513, 2466.330566, 17.482799, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19815, 288.971649, 2461.569580, 17.482799, 0.000000, 0.000000, 270.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19817, 279.119873, 2464.573242, 14.983699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19817, 268.304992, 2464.826171, 14.983699, 0.000000, 0.000000, 180.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19903, 266.509246, 2459.009765, 15.478400, 0.000000, 0.000000, 86.113098, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19900, 278.510345, 2456.373291, 15.484140, 0.000000, 0.000000, 8.904620, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19899, 259.807189, 2459.335693, 15.484299, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(936, 259.840057, 2462.053955, 15.888299, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(936, 259.837982, 2463.949462, 15.888299, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 287.129455, 2461.249267, 15.500100, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 267.659423, 2463.914550, 15.500100, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 277.942504, 2460.895507, 15.500100, 0.000000, 0.000000, 23.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 268.733093, 2461.095947, 15.500100, 0.000000, 0.000000, 320.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 279.145019, 2464.506347, 15.500100, 0.000000, 0.000000, 230.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3633, 288.117065, 2471.224121, 15.941399, 0.000000, 0.000000, 6.776889, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3633, 274.422210, 2459.739501, 15.941399, 0.000000, 0.000000, 6.776889, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3632, 260.141296, 2471.377929, 15.869199, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2670, 275.967407, 2466.474121, 15.586199, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2670, 287.219512, 2458.383056, 15.586199, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2671, 260.578063, 2465.025878, 15.501099, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2671, 286.976409, 2464.570068, 15.501099, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19900, 260.087646, 2466.143066, 15.484140, 0.000000, 0.000000, 350.327728, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(3632, 260.965606, 2471.230468, 15.869199, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19377, -142.895004, 2385.800048, -85.607032, 0.000000, 90.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1569, 360.401214, 2532.673095, 15.701700, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(1569, -127.637878, 2385.300048, -85.520202, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11736, -134.876998, 2382.434570, -83.746803, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.132812, 2382.489990, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -133.714706, 2382.466552, -83.221000, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2227, -137.345764, 2386.383300, -85.520103, 0.000000, 0.000000, 91.989601, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -133.814620, 2382.463867, -84.233497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.078445, 2382.406005, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.165130, 2382.311767, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.324768, 2382.322998, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.179595, 2382.393066, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.233963, 2382.477294, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11747, -134.014450, 2382.461669, -84.246986, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11736, -134.616363, 2382.424072, -84.262802, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11736, -134.415802, 2382.411376, -83.746803, 0.000000, 0.000000, 2.571630, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11736, -133.956085, 2382.428222, -83.746803, 0.000000, 0.000000, 357.175659, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -133.494003, 2382.459716, -84.233497, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11748, -134.921752, 2382.327636, -84.247901, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11748, -135.006378, 2382.476318, -84.247901, 0.000000, 0.000000, 9.477450, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2266, -133.308456, 2387.576660, -83.150962, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2136, -136.704803, 2384.304443, -85.519897, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2163, -129.899093, 2388.148925, -85.537200, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(14793, -131.551895, 2388.155761, -81.816047, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(2685, -137.074096, 2384.781005, -84.234703, 0.000000, 0.000000, 90.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -133.494003, 2382.459716, -83.717399, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -134.036361, 2382.443359, -83.221000, 0.000000, 0.000000, 358.156951, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -134.396362, 2382.446533, -83.221000, 0.000000, 0.000000, 359.278625, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(11738, -134.716369, 2382.449462, -83.221000, 0.000000, 0.000000, 1.046219, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19898, 280.948730, 2468.218505, 15.500100, 0.000000, 0.000000, 0.000000, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19920, 417.762115, 2623.321777, 33.934307, 0.000000, 0.000000, 116.400001, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19827, 360.392547, 2532.123535, 17.573396, 0.000000, 0.000000, 90.799972, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19827, 360.392547, 2532.123535, 17.773399, 0.000000, 0.000000, 90.799972, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19827, 360.393646, 2532.213867, 17.663234, 0.000000, -89.900001, 89.300003, 300.00, 300.00);
	tmpobjid = CreateDynamicObjectEx(19827, 360.391448, 2532.033691, 17.663543, 0.000000, -89.900001, 89.300003, 300.00, 300.00);
	return 1;
}

// Armurerie (interieur souterrain) - 392 objets (987b8bd3-Bzi9DiwU.txt)
stock MapObj_Armory()
{
	new tmpobjid;
	tmpobjid = CreateDynamicObjectEx(19377, -721.126953, 1449.876953, -91.590583, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -731.625549, 1449.878784, -91.590583, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -716.204589, 1449.508911, -91.507522, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -720.787109, 1444.993896, -91.507499, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -720.877014, 1463.727294, -91.507499, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -716.204650, 1459.130737, -91.507522, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -730.418579, 1444.995361, -91.507499, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -725.728027, 1458.965087, -91.507522, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -730.457824, 1454.234619, -91.507499, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19379, -731.192749, 1449.509643, -91.507522, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 12850, "cunte_block1", "ws_redbrickold", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -731.188659, 1449.822509, -95.071563, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -736.347961, 1449.327758, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -730.454589, 1454.232177, -95.071601, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -730.883056, 1458.956665, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -736.347900, 1449.325683, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -725.722778, 1458.961791, -95.071563, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -721.016906, 1463.724731, -95.071601, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -716.205505, 1458.922973, -95.071563, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -716.206665, 1449.297485, -95.071563, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -721.059753, 1444.997802, -95.071601, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, -730.692321, 1444.998291, -95.071601, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14581, "ab_mafiasuitea", "cof_wood2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.414611, 1468.450073, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.047302, 1458.895751, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -721.546447, 1440.274902, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.048889, 1449.269409, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -732.045471, 1440.272827, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -730.883117, 1458.956665, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -732.045471, 1440.272827, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -721.546386, 1440.274902, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.048889, 1449.269409, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.047302, 1458.895751, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.414611, 1468.450073, -90.458702, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.414550, 1468.450073, -90.286758, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.047302, 1458.895751, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.048889, 1449.269409, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -721.546386, 1440.274902, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.825683, 1457.600097, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -730.883117, 1458.956665, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -736.347900, 1449.325683, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19929, -720.047668, 1462.102783, -92.014389, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19929, -718.293090, 1463.182495, -91.200187, 0.000000, 0.000000, 153.003890, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19929, -720.047424, 1462.104736, -91.198196, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19929, -718.291625, 1463.181152, -92.014396, 0.000000, 0.000000, 153.003906, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1569, -731.095703, 1448.050292, -91.505500, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10763, "airport1_sfse", "ws_airportdoors1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1569, -731.102661, 1451.050292, -91.505500, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10763, "airport1_sfse", "ws_airportdoors1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, -730.542602, 1445.598632, -90.612297, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17958, "burnsalpha", "plantb256", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(631, -730.598022, 1453.617797, -90.612297, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 17958, "burnsalpha", "plantb256", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(2387, -724.982299, 1450.978637, -91.505073, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3076, "ad_rmx", "ammo_tube", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.129211, 1454.610595, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.739990, 1453.764770, -91.360702, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.345703, 1454.612548, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.127258, 1456.202148, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.129760, 1457.806030, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.345825, 1456.215576, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.345947, 1457.807861, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.699768, 1458.537353, -91.360702, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.398986, 1447.850708, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.399108, 1449.453735, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.180541, 1449.440307, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.183044, 1451.044189, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.399230, 1451.046020, -91.354103, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.753051, 1451.775512, -91.360702, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -720.793273, 1447.002929, -91.360702, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -721.182495, 1447.848754, -91.354141, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -721.428283, 1448.671386, -92.731498, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -721.426757, 1450.094604, -92.731498, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -721.375366, 1455.444824, -92.731498, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -720.096862, 1455.430053, -92.731498, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -720.151184, 1450.093994, -92.731498, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -720.095214, 1456.871093, -92.731498, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19360, -720.150390, 1448.553955, -92.731498, 0.000000, -10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19844, -725.137573, 1447.530029, -89.844001, -0.006000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10370, "alleys_sfs", "ws_asphalt", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19844, -725.137573, 1447.530029, -90.825996, -0.006000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10370, "alleys_sfs", "ws_asphalt", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, -720.750610, 1451.235595, -91.585899, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19452, -720.751342, 1454.259643, -91.587898, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19450, -718.916320, 1454.259521, -93.247596, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19450, -718.917053, 1451.238525, -93.237594, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19450, -722.587768, 1451.233642, -93.247596, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19450, -722.585510, 1454.258056, -93.237586, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19358, -720.432006, 1459.006103, -93.243598, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19358, -721.069946, 1459.006835, -93.245597, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19358, -721.071899, 1446.504882, -93.245597, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19358, -720.433593, 1446.505615, -93.243598, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2387, -723.458801, 1460.792358, -91.505073, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3076, "ad_rmx", "ammo_tube", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -721.126892, 1459.508056, -86.286491, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19087, -725.132873, 1447.527587, -89.803100, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18049, "ammu_twofloor", "gun_ceiling2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, -716.891540, 1463.002075, -90.623703, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19360, -721.377380, 1456.885864, -92.731498, 0.000000, 10.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "CJ_WOOD6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -716.208923, 1456.934936, -88.490310, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -716.214904, 1449.007080, -88.490310, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2036, -716.343688, 1456.192504, -88.368362, 90.000000, 0.000000, 270.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "ab_wood02", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2036, -716.343688, 1456.192504, -88.774398, 90.000000, 0.000000, 270.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "ab_wood02", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -723.349792, 1445.004760, -88.490303, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1259, "billbrd", "ws_oldpainted2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2035, -722.421569, 1445.097900, -88.635200, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, -723.349304, 1444.297729, -89.344802, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, -723.349304, 1444.297729, -87.670700, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -725.176940, 1443.353271, -88.383102, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -725.176757, 1443.351318, -88.630096, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -721.552062, 1443.352661, -88.632102, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -721.552062, 1443.354614, -88.383102, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -715.503112, 1449.008300, -89.291000, 0.000000, 90.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -715.503112, 1449.008300, -87.754997, 0.000000, 90.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -715.497436, 1456.936035, -87.754997, 0.000000, 90.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -715.498657, 1456.935180, -89.291000, 0.000000, 90.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.549072, 1455.101806, -88.469001, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.549133, 1455.101806, -88.581947, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.548278, 1458.772216, -88.582000, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.550292, 1458.772216, -88.469001, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.556579, 1450.833496, -88.469001, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.556640, 1450.833496, -88.581947, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.557922, 1447.257080, -88.468002, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -714.555908, 1447.256958, -88.581947, 90.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, -716.718139, 1445.573242, -90.623703, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, -1, "none", "none", 0xFF99FF33);
	tmpobjid = CreateDynamicObjectEx(19377, -721.126892, 1459.508056, -91.590583, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14387, "dr_gsnew", "la_flair1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -731.625488, 1449.878784, -86.286499, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, -721.127014, 1449.876953, -86.286499, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3095, "a51jdrx", "sam_camo", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -732.045471, 1440.273193, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.826904, 1457.431396, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.820373, 1461.097534, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.827514, 1460.930786, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -726.396362, 1452.275390, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -726.306457, 1446.991210, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -726.305847, 1447.161743, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -726.401733, 1452.101684, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -716.773559, 1452.101684, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -716.768554, 1452.279418, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -716.699279, 1447.161010, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -716.681396, 1446.989257, -81.285003, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -730.883117, 1458.956665, -89.737701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14392, "dr_gsstudio", "la_flair2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -720.414611, 1468.450073, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.047302, 1458.895751, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -711.048889, 1449.269409, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -721.546386, 1440.274902, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -732.045471, 1440.283203, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19381, -736.347900, 1449.325683, -86.445701, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, -725.602111, 1456.341796, -88.703903, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_landscap1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, -725.599426, 1461.510620, -88.097877, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_picture2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19967, -723.106689, 1463.608886, -91.505783, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19974, -724.829345, 1463.601318, -91.505073, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetc", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19974, -724.038085, 1463.646484, -92.886001, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targeta", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19948, -725.605163, 1462.005249, -91.505302, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19948, -722.149902, 1463.635375, -92.214347, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targetc", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(11699, -725.571105, 1460.811767, -92.210418, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 2, 18064, "ab_sfammuunits", "gun_targeta", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, -718.238952, 1463.609619, -88.097900, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 19165, "gtamap", "gtasavectormap1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -729.782104, 1449.557373, -92.295600, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -731.403320, 1447.423706, -92.293601, 90.000000, 0.000000, 105.480598, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -731.402404, 1451.687255, -92.293601, 90.000000, 0.000000, -105.480598, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19430, -730.603759, 1449.558715, -91.583198, 0.000000, 90.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14383, "burg_1", "carpet4kb", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -731.845764, 1447.987548, -90.750900, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -731.845336, 1451.110229, -90.750900, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -732.794616, 1450.396728, -88.952598, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -732.795532, 1448.794189, -88.952598, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19439, -732.795166, 1448.702880, -88.952598, 0.000000, 90.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14786, "ab_sfgymbeams", "knot_wood128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -725.631225, 1463.625854, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -716.290954, 1463.625854, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -716.310974, 1445.094238, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -731.091979, 1445.094238, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -731.091979, 1454.136352, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19089, -725.641601, 1454.146362, -86.324661, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14789, "ab_sfgymmain", "gym_floor6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19939, -731.113464, 1451.850708, -90.959785, 0.000000, 90.799995, 0.000000, 120.00, 120.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{ffffff} by  Kova", 130, "Engravers MT", 62, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(349, -720.246520, 1455.260620, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.946289, 1455.264282, -91.306701, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.946411, 1457.190307, -91.306701, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.947692, 1458.110839, -91.304702, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.529479, 1456.224487, -91.306701, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.530883, 1457.065185, -91.308700, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2387, -726.248718, 1450.975219, -91.505073, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.999572, 1448.502441, -91.306701, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.999694, 1450.428466, -91.306701, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -721.000976, 1451.348999, -91.304702, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.583129, 1447.526367, -91.306701, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.582763, 1449.462646, -91.306701, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.584167, 1450.303344, -91.308700, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.314880, 1449.104003, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.245605, 1451.044677, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.270080, 1451.315673, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.267822, 1451.615356, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.244262, 1450.788085, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.249389, 1449.378295, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.264892, 1449.108520, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.262451, 1448.860351, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.256713, 1448.560424, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.272216, 1448.290649, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.270874, 1448.034057, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.265136, 1447.734130, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.280639, 1447.464355, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.246704, 1450.504516, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.240966, 1450.204589, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.256469, 1449.934814, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.255126, 1449.678222, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.323974, 1450.988281, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.330200, 1451.148193, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.322387, 1451.308227, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.316894, 1449.340820, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.323120, 1449.500732, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.321411, 1450.813476, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.325561, 1450.361816, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.314636, 1450.581665, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.317565, 1448.909790, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.325622, 1448.283325, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.333374, 1448.123291, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.327087, 1447.963378, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.324523, 1447.788574, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.326293, 1447.628173, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.320129, 1447.468261, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.328735, 1448.489257, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.317810, 1448.709106, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.318054, 1447.231445, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.322387, 1450.155883, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.330200, 1449.995849, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.323974, 1449.835937, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.321411, 1449.661132, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.315917, 1451.506103, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.220581, 1456.614379, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.270690, 1457.937133, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.271667, 1457.135986, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.274169, 1456.029052, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.263854, 1456.747680, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.206909, 1454.235473, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.218750, 1454.068115, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.268432, 1456.947631, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.268310, 1455.009521, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.230529, 1457.551513, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.218688, 1457.718872, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.219604, 1456.444458, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.265747, 1455.643188, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.213684, 1455.424926, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.225585, 1455.257568, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.231445, 1456.277099, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.270324, 1455.843139, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.266723, 1454.842041, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.263488, 1454.653686, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -721.258911, 1454.453735, -90.693603, -5.000000, 260.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -721.228576, 1457.338012, -90.706298, -7.000000, 270.000000, 181.426193, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.263488, 1458.132568, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -721.261535, 1458.292724, -90.691802, -7.000000, 270.000000, 181.814605, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.197326, 1455.500000, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.240783, 1457.019042, -90.694297, -6.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.193115, 1457.237915, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.186157, 1457.417846, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.187500, 1457.575927, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.188842, 1457.734008, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.189697, 1455.104003, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.188354, 1454.945922, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.187011, 1454.787841, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.193969, 1454.607910, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.241699, 1454.389038, -90.706298, -8.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.210083, 1454.222045, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -720.259277, 1453.982666, -90.691802, -8.000000, 270.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.198303, 1456.859863, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.207153, 1457.912841, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.196838, 1456.716308, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.176940, 1456.381958, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.175598, 1456.223876, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.174255, 1456.065795, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -720.181213, 1455.885864, -90.639602, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -720.195251, 1456.560791, -90.693603, -5.000000, 260.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.228881, 1455.666992, -90.694297, -6.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.219177, 1458.267089, -90.694297, -6.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -720.221740, 1458.059082, -90.694297, -6.000000, 270.000000, 1.426200, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.498168, 1447.622192, -90.459396, -5.000000, 280.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -725.601074, 1447.528564, -91.293701, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.447509, 1447.329467, -90.459396, -5.000000, 280.000000, 49.104198, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.498168, 1447.413696, -90.459396, -5.000000, 280.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.213745, 1447.171875, -90.459396, -5.000000, 280.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.293945, 1447.172241, -90.459396, -5.000000, 280.000000, 49.104198, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.000061, 1447.162597, -90.459396, -5.000000, 280.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.940246, 1447.224365, -90.459396, -5.000000, 280.000000, 139.958007, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.780578, 1447.449829, -90.459396, -5.000000, 280.000000, 183.167755, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.816162, 1447.356323, -90.459396, -5.000000, 280.000000, 139.958007, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.843750, 1447.755249, -90.459396, -5.000000, 280.000000, 225.412597, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.780151, 1447.670532, -90.459396, -5.000000, 280.000000, 183.167755, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -724.970764, 1447.884521, -90.459396, -5.000000, 280.000000, 220.001586, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.078063, 1447.894287, -90.459396, -5.000000, 280.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.329895, 1447.852661, -90.459396, -5.000000, 280.000000, 324.016662, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.258056, 1447.893188, -90.459396, -5.000000, 280.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -725.438354, 1447.718750, -90.459396, -5.000000, 280.000000, 324.016662, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -725.464416, 1447.861694, -91.291702, 90.000000, 0.000000, 45.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -725.467956, 1447.199584, -91.293701, 90.000000, 0.000000, 135.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -725.134460, 1447.059570, -91.293701, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -724.805297, 1447.197265, -91.293701, 90.000000, 0.000000, 225.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -724.667724, 1447.531616, -91.293701, 90.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -724.806518, 1447.859985, -91.293701, 90.000000, 0.000000, 315.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19939, -725.133605, 1447.996093, -91.293701, 90.000000, 0.000000, 360.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2387, -724.981872, 1452.211791, -91.505073, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2413, -716.576049, 1447.518188, -91.504203, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2413, -716.576049, 1449.279174, -91.504203, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2413, -716.563293, 1451.020751, -91.504203, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2368, -716.669677, 1459.149658, -91.505996, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2368, -716.668029, 1456.230590, -91.505996, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2368, -725.238342, 1455.067138, -91.505996, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2413, -725.241882, 1458.143554, -91.504203, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2368, -726.506530, 1445.452880, -91.505996, 0.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -724.995971, 1455.642578, -90.784698, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.008056, 1456.178710, -90.784698, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.196350, 1457.760253, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.193786, 1458.028320, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.202392, 1458.271972, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.200866, 1458.504394, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.210571, 1458.746337, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.314453, 1458.996948, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.216491, 1458.976928, -90.841499, 0.006000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.123657, 1459.000854, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -724.932067, 1459.002807, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.330505, 1458.577392, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.130432, 1458.572631, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -724.926696, 1458.585571, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.341125, 1458.122924, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -725.139343, 1458.150268, -91.177497, 0.006000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.097595, 1455.481933, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.104614, 1455.615844, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.111572, 1455.749877, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.118530, 1455.883789, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.122741, 1456.040649, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(343, -725.104187, 1456.200927, -90.584503, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.770874, 1458.652709, -90.653800, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.789123, 1458.430053, -90.653800, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.802246, 1458.226806, -90.653800, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.855224, 1457.938110, -90.830802, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.787048, 1457.987182, -90.653800, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.868591, 1458.150756, -90.830802, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.861572, 1458.358886, -90.830802, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(346, -716.832824, 1458.572509, -90.830802, 90.000000, 0.000000, 180.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(348, -716.892456, 1457.390380, -90.638603, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(348, -717.009277, 1456.810546, -90.815597, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(348, -716.887756, 1456.806396, -90.638603, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(348, -717.030761, 1457.233764, -90.815597, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(351, -717.014892, 1455.117553, -90.790298, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(351, -717.031494, 1454.036499, -90.784301, 90.000000, 0.000000, 96.726501, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.743103, 1446.822509, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.731323, 1447.654174, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.744689, 1449.340209, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.743530, 1448.634521, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -716.620544, 1449.607910, -90.837097, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -716.633789, 1449.336547, -90.837097, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -716.620361, 1449.100463, -90.837097, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -716.618896, 1448.854248, -90.837097, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2040, -716.626281, 1448.441772, -90.837097, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.723815, 1446.680541, -90.913803, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.760803, 1447.493164, -90.913803, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.674743, 1451.023193, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.701293, 1450.893798, -90.913803, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.661621, 1450.115356, -90.913803, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2358, -716.677856, 1450.290283, -91.161399, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(347, -727.222290, 1445.712768, -90.645500, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(347, -727.546997, 1445.713989, -90.645500, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(347, -727.793579, 1445.704589, -90.645500, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -727.037048, 1445.598876, -90.831901, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -727.555236, 1445.565429, -90.831901, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -728.087463, 1445.609619, -90.831901, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -728.623535, 1445.544799, -90.831901, 90.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(350, -728.751892, 1445.703491, -90.633102, 90.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -716.283142, 1457.490112, -88.602256, 0.000000, 0.000000, 96.016471, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -716.283142, 1457.490112, -89.003257, 0.000000, 0.000000, 96.016471, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(358, -716.283142, 1457.490112, -88.200271, 0.000000, 0.000000, 96.016471, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.299499, 1450.027954, -88.160026, 0.000000, 0.000000, 95.107559, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.299560, 1450.027832, -88.972099, 0.000000, 0.000000, 95.107559, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(353, -716.295715, 1449.726928, -88.566062, 0.000000, 0.000000, 95.107559, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(351, -716.407348, 1449.541625, -88.244583, 0.000000, 10.000000, 279.561309, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(351, -716.407348, 1449.541625, -88.951599, 0.000000, 10.000000, 279.561309, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(351, -716.407348, 1449.541625, -88.648590, 0.000000, 10.000000, 279.561309, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -716.283081, 1448.357543, -88.095703, 0.000000, 0.000000, 95.414367, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -716.304626, 1448.057373, -88.908813, 0.000000, 0.000000, 95.414367, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(352, -716.357849, 1447.641967, -88.605796, 0.000000, 0.000000, 275.414398, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(372, -716.345886, 1447.927368, -88.121902, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(372, -716.344604, 1448.187622, -88.536102, 0.000000, 0.000000, 270.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -722.476440, 1445.098510, -89.049591, 0.000000, 0.000000, 3.504139, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -723.093994, 1445.153076, -89.125892, 0.000000, 5.000000, 184.450805, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(349, -723.093994, 1445.153076, -88.825897, 0.000000, 5.000000, 184.450805, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -722.570007, 1445.139404, -87.949859, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(356, -722.570007, 1445.139404, -88.250846, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -723.998229, 1445.129516, -88.074386, 0.000000, 4.000000, 186.235992, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(357, -723.498229, 1445.135620, -88.377403, 0.000000, 4.000000, 186.235992, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(355, -724.717346, 1445.075073, -88.949592, 0.000000, 0.000000, 5.269559, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1744, -720.529846, 1454.288208, -91.306701, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -723.166198, 1457.500610, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -723.243164, 1461.022827, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -719.904357, 1461.005249, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -719.792846, 1457.509033, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -719.295227, 1447.042480, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -728.515625, 1447.066650, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -724.341430, 1452.167114, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -724.254760, 1447.044311, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -719.588256, 1452.171752, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(1893, -728.741638, 1452.096313, -86.537818, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2266, -725.116882, 1458.194213, -89.498107, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2282, -720.073852, 1463.152832, -88.975433, 0.000000, 0.000000, 0.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2066, -725.229064, 1459.613647, -91.503799, 0.000000, 0.000000, 90.000000, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19430, -731.023071, 1449.751586, -91.585197, 0.000000, 90.000000, 75.513702, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(19430, -731.152832, 1449.367431, -91.585197, 0.000000, 90.000000, -75.513702, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2056, -720.367797, 1462.220947, -90.254524, -89.700012, 0.000000, 13.300001, 120.00, 120.00);
	tmpobjid = CreateDynamicObjectEx(2056, -719.994689, 1462.113647, -90.255256, -89.700012, 0.000000, -4.399999, 120.00, 120.00);
	return 1;
}

// Studio Crestwood News (interieur souterrain) - 277 objets (bd8fd2b1-BTM66fVL.txt)
stock MapObj_News()
{
	new tmpobjid;
	tmpobjid = CreateDynamicObjectEx(19377, 2502.239257, 2486.729248, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2498.626708, 2475.542968, -82.329498, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "ws_whiteplaster_top", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2512.738525, 2477.095703, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2518.666992, 2483.959228, -82.140029, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 11301, "carshow_sfse", "concreteslab_small", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2499.035644, 2472.335449, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4593, "buildblk55", "sl_plazatile01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19390, 2502.351074, 2483.873291, -84.161399, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2502.348632, 2483.871337, -80.663803, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.890625, 2480.274902, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4593, "buildblk55", "sl_plazatile01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19390, 2502.308349, 2480.276611, -84.161399, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4593, "buildblk55", "sl_plazatile01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2502.310791, 2480.282714, -80.663803, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.768554, 2483.872314, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2503.828857, 2475.550292, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4593, "buildblk55", "sl_plazatile01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2496.963623, 2481.727783, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2497.280517, 2488.683105, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2497.265625, 2475.437500, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4593, "buildblk55", "sl_plazatile01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2510.682861, 2488.619384, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.611816, 2472.298095, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2513.402099, 2475.765136, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19390, 2513.401855, 2482.181884, -84.161399, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2513.401367, 2482.181884, -80.663803, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2502.522216, 2496.360107, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2512.398925, 2491.407958, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2497.280517, 2498.315185, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2507.669433, 2496.142578, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2523.199462, 2484.193115, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.927978, 2483.872802, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2502.070068, 2497.730224, -89.795677, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2511.702392, 2497.735107, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, 2497.434326, 2483.450195, -85.000396, 0.000000, 0.000000, 45.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99CC33);
	tmpobjid = CreateDynamicObjectEx(631, 2497.409912, 2480.677734, -85.000396, 0.000000, 0.000000, 45.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99CC33);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.592529, 2478.595947, -81.648902, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.593994, 2473.862548, -86.804801, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.592285, 2477.072998, -86.804801, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.593994, 2475.386474, -81.648902, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.594970, 2472.176269, -81.648902, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19325, 2499.600097, 2475.345214, -84.983917, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10023, "bigwhitesfe", "sfe_arch8", 0xFF000000);
	tmpobjid = CreateDynamicObjectEx(19087, 2499.612304, 2472.418457, -83.045112, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "airportdoor1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19087, 2499.593505, 2478.656005, -83.045112, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3899, "hospital2", "airportdoor1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19458, 2497.928466, 2475.543945, -85.987899, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14577, "casinovault01", "cof_wood1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2499.591064, 2478.655273, -87.647796, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6282, "beafron2_law2", "boardwalk2_la", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1724, 2498.512207, 2473.416748, -85.899803, 0.000000, 0.000000, 171.961502, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1714, "cj_office", "CJ_CUSHION2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "wood01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1724, 2497.489501, 2477.073486, -85.899803, 0.000000, 0.000000, -1791.961547, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1714, "cj_office", "CJ_CUSHION2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "wood01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, 2497.736572, 2479.824707, -85.014099, 0.000000, 0.000000, 45.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99CC33);
	tmpobjid = CreateDynamicObjectEx(2267, 2497.392333, 2473.623535, -84.206306, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 15040, "cuntcuts", "GB_canvas18", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 2497.382080, 2478.087402, -83.803298, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_picture3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2502.237792, 2477.100097, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1499, 2501.536865, 2480.281494, -85.920097, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "wood01", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18056, "mp_diner1", "mp_CJ_CARDBOARD128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19390, 2502.308349, 2480.280517, -84.161399, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.890625, 2480.278808, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2503.832763, 2475.550292, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14847, "mp_policesf", "mp_cop_carpet", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2499.035644, 2472.331542, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1723, 2502.488769, 2472.969238, -85.903800, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1714, "cj_office", "CJ_CUSHION2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 14652, "ab_trukstpa", "wood01", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(18762, 2501.843261, 2478.000000, -79.957496, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6988, "vgnfremnt1", "casinolights3_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(18762, 2501.826904, 2474.254638, -79.957496, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 6988, "vgnfremnt1", "casinolights3_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, 2503.328369, 2472.891601, -85.004600, 0.000000, 0.000000, 45.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99CC33);
	tmpobjid = CreateDynamicObjectEx(1499, 2501.573242, 2483.852050, -85.920097, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "wood01", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18056, "mp_diner1", "mp_CJ_CARDBOARD128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.489257, 2476.418457, -90.800903, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19787, 2508.364746, 2475.029785, -84.966598, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2512.154052, 2467.583740, -85.487396, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.927246, 2467.520263, -85.487396, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2510.460937, 2472.303955, -80.244903, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "ws_trainstationwin1", 0xFF3366CC);
	tmpobjid = CreateDynamicObjectEx(19370, 2510.460937, 2472.303955, -83.734367, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 16639, "a51_labs", "ws_trainstationwin1", 0xFF3366FF);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.773681, 2467.582031, -85.487396, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.344238, 2467.571044, -84.984413, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2506.942382, 2472.301269, -83.467002, 90.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14738, "whorebar", "AH_blueceiling", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 7419, "vegasbuild", "vgnwoodenwall_256", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2503.453613, 2472.299072, -83.467002, 90.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14738, "whorebar", "AH_blueceiling", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2513.958740, 2472.309570, -83.467002, 90.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3925, "weemap", "skyclouds", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2516.787841, 2471.907714, -85.667297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "crazy paving", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2516.787353, 2472.096191, -85.842300, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "crazy paving", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.344238, 2467.571044, -82.009857, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.344238, 2467.571044, -84.358802, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2508.344238, 2467.571044, -82.584999, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 19655, "mattubes", "bluedirt1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2509.062744, 2471.697998, -80.737289, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2516.314941, 2472.413085, -80.965301, 0.000000, 90.000000, 33.561000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1426, "break_scaffold", "CJ_BLUE_WOOD", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2509.061523, 2481.331542, -80.737297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 11301, "carshow_sfse", "concreteslab_small", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2498.564453, 2481.329833, -80.737297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2498.565673, 2490.960449, -80.737297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2509.067138, 2490.959472, -80.737297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2502.442382, 2500.595458, -80.737297, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "sl_laglasswall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2508.611572, 2474.392089, -79.315612, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2510.188232, 2474.530029, -79.315597, 0.000000, 0.000000, 100.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2507.034912, 2474.529296, -79.315597, 0.000000, 0.000000, -100.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2511.651611, 2475.051513, -79.315597, 0.000000, 0.000000, 120.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2505.584716, 2475.059326, -79.315597, 0.000000, 0.000000, -120.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2504.288574, 2475.971435, -79.315597, 0.000000, 0.000000, -130.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19443, 2512.943847, 2475.958496, -79.315597, 0.000000, 0.000000, 130.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18996, "mattextures", "sampwhite", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2509.062744, 2471.697998, -85.487350, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3979, "civic01_lan", "crazy paving", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2504.281982, 2470.246826, -80.967300, 0.000000, 90.000000, 346.933013, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1426, "break_scaffold", "CJ_BLUE_WOOD", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2515.672119, 2470.799804, -80.967300, 0.000000, 90.000000, 11.730400, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1426, "break_scaffold", "CJ_BLUE_WOOD", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2509.700195, 2469.570068, -80.969299, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1426, "break_scaffold", "CJ_BLUE_WOOD", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2502.537353, 2471.331054, -80.965301, 0.000000, 90.000000, 327.435913, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 1426, "break_scaffold", "CJ_BLUE_WOOD", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2502.069580, 2497.734130, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2497.284423, 2498.313720, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2497.284423, 2488.683105, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.927978, 2483.870849, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 8130, "vgsschurch", "vgschapelwall01_64", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.927490, 2483.874023, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.769042, 2483.877685, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.768554, 2483.876220, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2510.680908, 2488.619628, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2507.665527, 2496.142089, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.885009, 2480.279785, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2496.965576, 2481.728027, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2495.959228, 2483.869628, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2508.770996, 2483.869873, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2518.204589, 2480.159179, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2520.354003, 2484.288818, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "cj_white_wall2", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18835, "mickytextures", "whiteforletters", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2516.306884, 2487.532226, -85.907096, 0.000000, 0.000000, 323.035614, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "cj_white_wall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2520.816650, 2488.132080, -85.907096, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(1499, 2513.413330, 2481.439208, -85.920097, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "wood01", 0x00000000);
	SetDynamicObjectMaterial(tmpobjid, 1, 18056, "mp_diner1", "mp_CJ_CARDBOARD128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2503.833251, 2475.542480, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2513.401611, 2475.757812, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19377, 2512.738769, 2486.727294, -85.991363, 0.000000, 90.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 18031, "cj_exp", "mp_furn_floor", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2516.297851, 2487.515869, -89.795700, 0.000000, 0.000000, 323.035614, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2520.816894, 2488.128173, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2520.350097, 2484.287597, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2518.205078, 2480.163085, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2513.406005, 2475.765380, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19390, 2502.350830, 2483.869384, -84.161399, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 2500.543945, 2497.610595, -83.205390, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 15040, "cuntcuts", "GB_canvas18", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 2505.664550, 2497.614501, -82.598358, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 3440, "airportpillar", "carfx1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2267, 2510.569091, 2486.261718, -83.027603, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_landscap1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19175, 2497.370361, 2487.942138, -83.171791, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10765, "airportgnd_sfse", "bobo_3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(631, 2497.862060, 2484.453369, -85.011199, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 4830, "airport2", "kbplanter_plants1", 0xFF99CC33);
	tmpobjid = CreateDynamicObjectEx(2267, 2501.582519, 2472.486083, -83.886886, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 3440, "airportpillar", "carfx1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2266, 2503.201416, 2475.212158, -84.152839, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 1, 14489, "carlspics", "AH_landscap1", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2512.400878, 2491.406005, -89.795677, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19370, 2502.348632, 2483.881347, -80.663803, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "CJ_CHIP_M2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19087, 2507.583984, 2491.328613, -80.690109, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3961, "lee_kitch", "metal6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19087, 2507.583984, 2491.328613, -83.070091, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3961, "lee_kitch", "metal6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19087, 2507.583984, 2491.328613, -85.110099, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 3961, "lee_kitch", "metal6", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19376, 2513.422119, 2475.765136, -85.907096, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14668, "711c", "cj_white_wall2", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19482, 2508.386718, 2475.134521, -84.805450, 0.000000, 0.000000, 89.999946, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{ffffff} CRESTWOOD NEWS", 130, "Calibri", 26, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(19482, 2508.596923, 2475.134521, -85.065452, 0.000000, 0.000000, 89.999946, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{FFFFFF} STUDIO", 130, "Calibri", 26, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(2284, 2499.016845, 2483.345214, -83.502296, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "mp_diner_wood", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(2284, 2498.686523, 2483.335205, -83.012321, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14652, "ab_trukstpa", "mp_diner_wood", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19433, 2497.704345, 2482.060302, -85.985450, 0.000000, 89.900009, 90.499893, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 14650, "ab_trukstpc", "sa_wood08_128", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19482, 2513.301513, 2477.838134, -82.745429, 0.000000, 0.000000, -179.799972, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{1a1aff} CRESTWOOD NEWS", 120, "Ariel", 60, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(19482, 2513.299560, 2478.488769, -83.765419, 0.000000, 0.000000, -179.799972, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 10101, "2notherbuildsfe", "Bow_church_grass_alt", 0x00000000);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{1a1aff} STUDIO", 120, "Ariel", 55, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(19376, 2513.431640, 2475.767822, -89.795700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	SetDynamicObjectMaterial(tmpobjid, 0, 5142, "lashops1b_las2", "lasplaza3", 0x00000000);
	tmpobjid = CreateDynamicObjectEx(19939, 2513.314941, 2480.344482, -85.252128, 0.000000, 91.200019, 178.699981, 100.00, 100.00);
	SetDynamicObjectMaterialText(tmpobjid, 0, "{ffffff} by  Kova", 130, "Ariel", 75, 1, 0x00000000, 0x00000000, 1);
	tmpobjid = CreateDynamicObjectEx(1569, 2497.008789, 2482.804199, -85.895416, 0.000000, 0.000000, -90.099983, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2311, 2496.889648, 2475.261718, -85.900146, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2497.829101, 2475.675292, -84.156196, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2497.833984, 2476.176025, -84.573196, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2498.413085, 2479.692138, -83.840820, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2497.833984, 2476.176025, -83.753189, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2161, 2503.702880, 2474.404541, -85.903999, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2162, 2503.704101, 2476.210693, -85.903900, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2199, 2503.686523, 2477.665771, -85.903198, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2083, 2499.979980, 2473.813476, -85.904190, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2253, 2500.428955, 2474.354736, -85.142303, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(367, 2497.489746, 2477.852783, -84.271797, 0.000000, 12.000000, 280.501251, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2497.609863, 2477.787841, -85.900558, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2498.812988, 2473.058349, -85.900558, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(367, 2498.925048, 2473.021484, -84.271797, 0.000000, 12.000000, 101.861000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19610, 2498.001464, 2475.581787, -85.333999, 34.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19829, 2497.997558, 2475.503662, -85.383201, 90.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19829, 2498.015625, 2474.951660, -85.383201, 90.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19610, 2498.015869, 2474.873291, -85.333999, 34.000000, 0.000000, 176.039993, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(11711, 2497.051757, 2482.087158, -83.163497, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2497.961181, 2497.080810, -85.905700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2497.961181, 2486.107421, -85.905670, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2502.927978, 2488.308349, -85.905700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2502.909912, 2492.629882, -85.905700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2498.969238, 2487.073242, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2503.936035, 2489.277587, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2498.969238, 2494.326904, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.650878, 2484.848144, -85.904006, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.585449, 2489.496093, -85.904006, 0.000000, 0.000000, -15.539999, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.529541, 2488.298828, -85.904006, 0.000000, 0.000000, 179.339996, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.264160, 2491.213378, -85.904006, 0.000000, 0.000000, 179.339996, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.427734, 2491.897460, -85.904006, 0.000000, 0.000000, 346.740051, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.457519, 2495.731689, -85.904006, 0.000000, 0.000000, 355.425994, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2498.420898, 2495.478271, -85.904006, 0.000000, 0.000000, 181.499969, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2503.917968, 2493.599609, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1808, 2500.168212, 2484.170898, -85.904701, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1808, 2500.168212, 2497.433837, -85.904701, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2007, 2499.964111, 2490.297363, -85.904296, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2007, 2501.218017, 2497.128173, -85.904296, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2193, 2506.059082, 2497.134277, -85.905700, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1713, 2502.341308, 2497.043212, -85.904266, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1714, 2505.756835, 2496.455322, -85.905143, 0.000000, 0.000000, 87.480003, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(633, 2505.018554, 2497.010253, -84.916999, 0.000000, 0.000000, 47.819999, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2676, 2496.623779, 2485.580322, -85.801696, 0.000000, 0.000000, -194.519943, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1209, 2507.281494, 2494.523193, -85.905899, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2191, 2507.044189, 2493.313720, -85.904899, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2001, 2507.127685, 2491.707275, -85.905158, 0.000000, 0.000000, -50.699989, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2198, 2510.043701, 2485.492187, -85.904899, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2187, 2508.070312, 2490.610839, -85.582702, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2182, 2509.090087, 2489.800781, -85.904281, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1808, 2510.385009, 2486.702392, -85.904701, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2508.931396, 2484.286621, -85.904006, 0.000000, 0.000000, 319.679931, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19808, 2509.864501, 2485.138427, -85.105499, 0.000000, 0.000000, -77.279998, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2187, 2507.143066, 2484.657226, -85.582702, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2187, 2507.144531, 2490.611572, -85.581001, 0.000000, 180.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2187, 2507.144775, 2484.424316, -85.581001, 0.000000, 180.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2510.326660, 2489.887451, -85.904006, 0.000000, 0.000000, 451.259704, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(630, 2508.183593, 2490.578613, -84.882202, 0.000000, 0.000000, -63.839969, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2191, 2510.062744, 2488.067138, -85.904899, 0.000000, 0.000000, -90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2498.969238, 2490.826660, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2497.961181, 2489.857421, -85.905700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2497.961181, 2493.357177, -85.905700, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2172, 2498.969238, 2494.326904, -85.905700, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2503.439941, 2487.995849, -85.904006, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2503.406005, 2491.179443, -85.904006, 0.000000, 0.000000, 5.699999, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2503.374267, 2489.678222, -85.904006, 0.000000, 0.000000, -180.239990, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2356, 2503.183837, 2494.270996, -85.904006, 0.000000, 0.000000, 214.020050, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2814, 2502.602783, 2488.651367, -84.357612, 0.000000, 0.000000, 73.920013, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2768, 2508.919921, 2489.521972, -85.057502, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2221, 2510.257568, 2484.741699, -85.045997, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(11728, 2506.668945, 2483.894287, -84.284103, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2001, 2506.998291, 2484.416259, -85.905158, 0.000000, 0.000000, -50.699989, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1713, 2506.152832, 2484.524902, -85.904296, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1714, 2506.136230, 2473.304687, -85.402297, 0.000000, 0.000000, 166.969070, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1714, 2508.305175, 2472.993652, -85.402297, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1714, 2510.541503, 2473.368164, -85.402297, 0.000000, 0.000000, 192.893386, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2508.816162, 2474.585205, -85.298400, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2510.776367, 2474.962646, -85.804412, 0.000000, 0.000000, 190.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2506.936523, 2474.664550, -85.300399, 0.000000, 0.000000, 170.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2510.680175, 2474.831054, -85.300399, 0.000000, 0.000000, 190.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2506.849853, 2474.801757, -85.804397, 0.000000, 0.000000, 170.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2180, 2508.823730, 2474.624023, -85.804397, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2508.288574, 2478.613525, -85.904197, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2508.286376, 2479.427978, -86.306198, 30.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2507.497070, 2478.393554, -86.306198, 30.000000, 0.000000, 105.153778, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19611, 2509.084960, 2478.420654, -86.306198, 30.000000, 0.000000, 256.998565, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(367, 2508.183837, 2478.676025, -84.268600, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(14532, 2505.724609, 2478.754150, -84.931297, 0.000000, 0.000000, 187.531173, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2508.527587, 2473.934570, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2506.949218, 2474.050292, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2505.273193, 2474.763916, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2504.130615, 2475.575439, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2510.333984, 2474.139892, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2511.990722, 2474.690429, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2707, 2513.047119, 2475.520751, -81.081100, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2000, 2510.201416, 2488.883789, -85.904800, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19376, 2512.399414, 2491.411865, -89.795700, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2161, 2517.513427, 2488.052001, -85.904052, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2161, 2520.277832, 2482.210937, -85.903999, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2161, 2520.275634, 2483.552001, -85.903999, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2202, 2507.763183, 2487.399658, -85.905212, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2197, 2518.686035, 2486.995361, -85.904129, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2197, 2515.973388, 2485.474121, -85.904098, 0.000000, 0.000000, 51.836048, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2167, 2519.608886, 2487.999511, -85.905006, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2167, 2520.273437, 2480.781982, -85.904998, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2604, 2516.811279, 2480.691650, -85.126098, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2164, 2520.249511, 2486.009277, -85.904800, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2162, 2520.215332, 2483.161132, -84.548103, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2199, 2514.445556, 2484.763427, -85.904197, 0.000000, 0.000000, 53.528480, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1808, 2506.729248, 2483.587158, -85.904182, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2164, 2507.592773, 2483.765136, -85.905296, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2509.108886, 2488.779296, -80.327491, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2509.097412, 2485.518554, -80.327491, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2499.161621, 2495.407226, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2505.384521, 2495.242919, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2502.281738, 2492.707031, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2498.948730, 2489.780761, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2502.006835, 2486.524902, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2504.753173, 2489.746826, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2499.125000, 2481.548828, -80.327491, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2503.321533, 2481.569824, -80.327491, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2507.812988, 2480.999511, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2507.737304, 2477.157958, -80.327499, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2516.868164, 2484.956298, -81.771263, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(1893, 2516.680664, 2481.841308, -81.771263, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2503.475585, 2497.149414, -83.743431, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2267, 2509.397216, 2491.297119, -82.899353, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(19174, 2507.602050, 2483.984619, -82.945198, 0.000000, 0.000000, 180.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2282, 2497.870117, 2491.854492, -83.866897, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2267, 2497.380615, 2494.198242, -82.502792, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2267, 2497.374511, 2494.697753, -83.106796, 0.000000, 0.000000, 90.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2276, 2510.094726, 2489.075683, -83.338401, 0.000000, 0.000000, 270.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2267, 2505.818359, 2483.757568, -82.765449, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2267, 2511.018066, 2483.757568, -83.275436, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2258, 2509.144775, 2483.771484, -82.435417, 0.000000, 0.000000, 0.000000, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2266, 2498.266601, 2480.884521, -83.361198, 0.000000, 0.000000, -179.600006, 100.00, 100.00);
	tmpobjid = CreateDynamicObjectEx(2281, 2499.865478, 2480.848876, -82.844779, 0.000000, 0.000000, 179.900009, 100.00, 100.00);
	return 1;
}

// Batiments GTA retires pour les mappings (a appeler pour chaque joueur a la connexion)
stock MapObj_RemoveBuildings(playerid)
{
	RemoveBuildingForPlayer(playerid, 3327, 2195.187, -63.320, 28.812, 0.250);
	RemoveBuildingForPlayer(playerid, 3329, 2194.757, -92.359, 26.468, 0.250);
	RemoveBuildingForPlayer(playerid, 13461, 2373.234, 29.171, 30.343, 0.250);
	RemoveBuildingForPlayer(playerid, 3328, 2194.757, -34.273, 26.468, 0.250);
	RemoveBuildingForPlayer(playerid, 13374, 2241.406, 21.460, 33.171, 0.250);
	RemoveBuildingForPlayer(playerid, 3314, 2194.757, -92.359, 26.468, 0.250);
	RemoveBuildingForPlayer(playerid, 773, 2208.695, -71.593, 25.640, 0.250);
	RemoveBuildingForPlayer(playerid, 781, 2207.382, -97.601, 25.992, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2205.664, -83.343, 26.421, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2200.031, -83.343, 26.718, 0.250);
	RemoveBuildingForPlayer(playerid, 1294, 2215.539, -75.789, 29.812, 0.250);
	RemoveBuildingForPlayer(playerid, 781, 2211.687, -84.648, 25.578, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2213.742, -98.117, 26.054, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2213.742, -92.710, 26.054, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2211.203, -83.343, 26.140, 0.250);
	RemoveBuildingForPlayer(playerid, 3408, 2213.773, -83.960, 25.484, 0.250);
	RemoveBuildingForPlayer(playerid, 766, 2179.953, -53.632, 25.914, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2179.367, -50.750, 28.179, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2184.101, -50.750, 28.179, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2188.828, -50.750, 28.179, 0.250);
	RemoveBuildingForPlayer(playerid, 3316, 2195.187, -63.320, 28.812, 0.250);
	RemoveBuildingForPlayer(playerid, 1308, 2214.203, -50.843, 25.679, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2207.734, -50.750, 27.523, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2203.031, -50.750, 27.757, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2193.562, -50.750, 28.179, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2212.000, -50.750, 27.312, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2198.304, -50.750, 28.000, 0.250);
	RemoveBuildingForPlayer(playerid, 1446, 2195.726, -53.320, 28.226, 0.250);
	RemoveBuildingForPlayer(playerid, 3407, 2213.437, -57.054, 25.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3407, 2213.437, -50.164, 25.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3315, 2194.757, -34.273, 26.468, 0.250);
	RemoveBuildingForPlayer(playerid, 780, 2210.046, -33.554, 25.640, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2213.742, -34.421, 26.039, 0.250);
	RemoveBuildingForPlayer(playerid, 1408, 2213.742, -29.015, 26.039, 0.250);
	RemoveBuildingForPlayer(playerid, 3345, 400.117, 2543.570, 15.484, 0.250);
	RemoveBuildingForPlayer(playerid, 3369, 349.875, 2438.250, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3367, 284.265, 2641.484, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3367, 284.265, 2587.742, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3367, 296.140, 2438.250, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 16596, 412.828, 2542.867, 15.539, 0.250);
	RemoveBuildingForPlayer(playerid, 16598, 231.281, 2545.796, 20.023, 0.250);
	RemoveBuildingForPlayer(playerid, 3296, 255.984, 2549.328, 20.203, 0.250);
	RemoveBuildingForPlayer(playerid, 3295, 392.710, 2596.453, 17.632, 0.250);
	RemoveBuildingForPlayer(playerid, 3296, 376.296, 2606.343, 20.171, 0.250);
	RemoveBuildingForPlayer(playerid, 3295, 390.820, 2604.070, 20.023, 0.250);
	RemoveBuildingForPlayer(playerid, 3295, 389.132, 2611.062, 20.171, 0.250);
	RemoveBuildingForPlayer(playerid, 3295, 382.187, 2609.476, 19.820, 0.250);
	RemoveBuildingForPlayer(playerid, 16600, 435.625, 2532.085, 20.179, 0.250);
	RemoveBuildingForPlayer(playerid, 16602, 307.953, 2543.453, 20.398, 0.250);
	RemoveBuildingForPlayer(playerid, 16772, 404.796, 2454.718, 22.054, 0.250);
	RemoveBuildingForPlayer(playerid, 3287, 255.984, 2549.328, 20.203, 0.250);
	RemoveBuildingForPlayer(playerid, 16599, 231.281, 2545.796, 20.023, 0.250);
	RemoveBuildingForPlayer(playerid, 1308, 278.148, 2555.187, 15.796, 0.250);
	RemoveBuildingForPlayer(playerid, 16098, 307.953, 2543.453, 20.398, 0.250);
	RemoveBuildingForPlayer(playerid, 3271, 296.140, 2438.250, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3271, 284.265, 2587.742, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 3271, 284.265, 2641.484, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 16101, 321.671, 2463.492, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 16368, 321.671, 2463.492, 25.664, 0.250);
	RemoveBuildingForPlayer(playerid, 3269, 349.875, 2438.250, 15.476, 0.250);
	RemoveBuildingForPlayer(playerid, 864, 352.773, 2444.406, 15.882, 0.250);
	RemoveBuildingForPlayer(playerid, 864, 346.414, 2445.296, 15.992, 0.250);
	RemoveBuildingForPlayer(playerid, 864, 364.226, 2450.757, 15.546, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 316.367, 2531.609, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 316.164, 2534.648, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 316.265, 2533.078, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1308, 316.398, 2570.367, 15.304, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 316.351, 2545.140, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 315.562, 2551.625, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 315.664, 2550.062, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1308, 361.375, 2571.812, 15.406, 0.250);
	RemoveBuildingForPlayer(playerid, 3287, 376.296, 2606.343, 20.171, 0.250);
	RemoveBuildingForPlayer(playerid, 3286, 382.187, 2609.476, 19.820, 0.250);
	RemoveBuildingForPlayer(playerid, 16771, 404.796, 2454.718, 22.054, 0.250);
	RemoveBuildingForPlayer(playerid, 16773, 397.476, 2476.632, 19.515, 0.250);
	RemoveBuildingForPlayer(playerid, 16775, 412.117, 2476.632, 19.515, 0.250);
	RemoveBuildingForPlayer(playerid, 16375, 387.601, 2525.546, 15.664, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 410.828, 2528.570, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 409.804, 2529.632, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 408.718, 2530.765, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 407.156, 2530.468, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 3172, 400.117, 2543.570, 15.484, 0.250);
	RemoveBuildingForPlayer(playerid, 1224, 407.882, 2532.007, 16.156, 0.250);
	RemoveBuildingForPlayer(playerid, 1308, 405.359, 2563.085, 15.625, 0.250);
	RemoveBuildingForPlayer(playerid, 3286, 390.820, 2604.070, 20.023, 0.250);
	RemoveBuildingForPlayer(playerid, 3286, 392.710, 2596.453, 17.632, 0.250);
	RemoveBuildingForPlayer(playerid, 3286, 389.132, 2611.062, 20.171, 0.250);
	RemoveBuildingForPlayer(playerid, 16327, 412.828, 2542.867, 15.539, 0.250);
	RemoveBuildingForPlayer(playerid, 16374, 425.468, 2531.000, 22.554, 0.250);
	RemoveBuildingForPlayer(playerid, 16790, 425.468, 2531.000, 22.554, 0.250);
	RemoveBuildingForPlayer(playerid, 16601, 435.625, 2532.085, 20.179, 0.250);
	return 1;
}

// ============================================================
//  INTERFACES JOUEUR (assets/ui/index.html)
// ------------------------------------------------------------
//  Menu d'interaction avec un joueur, gestion du vehicule, carte
//  d'identite, permis & licences, tenues.
//  serveur -> client : ShowPlayerDialog(9630 ouvrir / 9631 mise a jour /
//                      9632 fermer, caption "@ui", info = JSON {"view":...})
//  client -> serveur : /uiact <action> [arg]
//  Commandes : /interaction (/inter), /vmenu, /papiers, /permis, /tenues
//  Icone de main "Joueur" quand un autre joueur est tout pres.
// ============================================================

#define UI_DIALOG_OPEN        9630
#define UI_DIALOG_UPDATE      9631
#define UI_DIALOG_CLOSE       9632
#define UI_DIALOG_GIVE        9633        // saisie du montant a donner (dialogue SA-MP)
#define UI_DIALOG_ID_AGE      9634        // creation des papiers : age
#define UI_DIALOG_ID_ORIGIN   9635        // creation des papiers : origine

#define UI_PLAYER_RANGE       2.5
#define UI_TAP_RANGE          8.0         // double tap sur un joueur : distance max
#define UI_COOLDOWN_MS        700
#define UI_COL_OK             0x33CC33FF
#define UI_COL_ERR            0xFF4444FF
#define UI_COL_INFO           0x33CCFFFF

new g_UiOpen[MAX_PLAYERS];
new g_UiTarget[MAX_PLAYERS];
new g_UiVeh[MAX_PLAYERS];
new g_UiLast[MAX_PLAYERS];
new g_UiIdAge[MAX_PLAYERS];
new g_UiDoorsOpen[MAX_VEHICLES];

stock Ui_Send(playerid, dialogid, json[])
{
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@ui", json, "OK", "");
}

stock Ui_Close(playerid, notifyClient)
{
	if (!g_UiOpen[playerid]) return 0;
	g_UiOpen[playerid] = 0;
	if (notifyClient) Ui_Send(playerid, UI_DIALOG_CLOSE, "{}");
	return 1;
}

stock Ui_Toast(playerid, ok, const msg[])
{
	if (g_UiOpen[playerid])
	{
		new json[200];
		format(json, sizeof json, "{\"view\":\"\",\"ok\":%d,\"msg\":\"%s\"}", ok, msg);
		Ui_Send(playerid, UI_DIALOG_UPDATE, json);
	}
	else SendClientMessage(playerid, ok ? UI_COL_OK : UI_COL_ERR, msg);
	return 1;
}

// Joueur le plus proche (a pied, meme monde), INVALID_PLAYER_ID sinon
stock Ui_NearestPlayer(playerid, Float:range = UI_PLAYER_RANGE)
{
	new best = INVALID_PLAYER_ID, Float:bd = range, Float:x, Float:y, Float:z, Float:d;
	GetPlayerPos(playerid, x, y, z);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (i == playerid || !IsPlayerConnected(i) || IsPlayerNPC(i)) continue;
		if (GetPlayerVirtualWorld(i) != GetPlayerVirtualWorld(playerid) || GetPlayerState(i) == PLAYER_STATE_SPECTATING) continue;
		d = GetPlayerDistanceFromPoint(i, x, y, z);
		if (d <= bd) { bd = d; best = i; }
	}
	return best;
}

stock Ui_TargetValid(playerid, t)
{
	if (t == INVALID_PLAYER_ID || t < 0 || t >= MAX_PLAYERS || !IsPlayerConnected(t) || t == playerid) return 0;
	new Float:x, Float:y, Float:z;
	GetPlayerPos(t, x, y, z);
	return IsPlayerInRangeOfPoint(playerid, UI_TAP_RANGE, x, y, z);
}

stock Ui_InteractKey(playerid)
{
	if (g_UiOpen[playerid]) return 0;
	if (Ui_NearestPlayer(playerid) == INVALID_PLAYER_ID) return 0;
	return INTERACT_PLAYER * 10;
}

// ------------------------------------------------------------
//  Papiers d'identite (Prenom_Nom + age + origine)
// ------------------------------------------------------------
stock Ui_InitDB()
{
	if (g_JobDB == DB:0) return 0;
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS player_ids (name TEXT PRIMARY KEY COLLATE NOCASE, age INTEGER, origin TEXT)"));
	return 1;
}

stock Ui_LoadId(playerid, &age, origin[], osize)
{
	age = 0; origin[0] = 0;
	new name[MAX_PLAYER_NAME + 1], q[160], f[12];
	GetPlayerName(playerid, name, sizeof name);
	format(q, sizeof q, "SELECT age, origin FROM player_ids WHERE name = '%s' LIMIT 1", name);
	new DBResult:res = db_query(g_JobDB, q);
	new ok = db_num_rows(res) > 0;
	if (ok)
	{
		db_get_field(res, 0, f, sizeof f); age = strval(f);
		db_get_field(res, 1, origin, osize);
	}
	db_free_result(res);
	return ok;
}

// Prenom / Nom depuis le pseudo Prenom_Nom
stock Ui_SplitName(playerid, first[], fsize, last[], lsize)
{
	new name[MAX_PLAYER_NAME + 1], u = -1;
	GetPlayerName(playerid, name, sizeof name);
	for (new i = 0; name[i]; i++) if (name[i] == '_') { u = i; break; }
	if (u == -1) { format(first, fsize, "%s", name); format(last, lsize, "-"); return 1; }
	name[u] = 0;
	format(first, fsize, "%s", name);
	format(last, lsize, "%s", name[u + 1]);
	return 1;
}

// Affiche les papiers de 'owner' a 'viewer'
stock Ui_ShowId(viewer, owner)
{
	new age, origin[32], first[24], last[24], json[300];
	if (!Ui_LoadId(owner, age, origin, sizeof origin)) return 0;
	Ui_SplitName(owner, first, sizeof first, last, sizeof last);
	new shownBy[MAX_PLAYER_NAME + 1];
	shownBy[0] = 0;
	if (viewer != owner) Fx_RPName(owner, shownBy, sizeof shownBy);
	format(json, sizeof json, "{\"view\":\"id\",\"nom\":\"%s\",\"prenom\":\"%s\",\"age\":%d,\"origine\":\"%s\",\"shownBy\":\"%s\",\"num\":%d}",
		last, first, age, origin, shownBy, 100000 + (Bank_HashPin(age, strlen(first) * 97 + strlen(last)) & 0x7FFFF) % 900000);
	g_UiOpen[viewer] = 1;
	return Ui_Send(viewer, UI_DIALOG_OPEN, json);
}

stock Ui_Papers(playerid)
{
	new age, origin[32];
	if (Ui_LoadId(playerid, age, origin, sizeof origin)) return Ui_ShowId(playerid, playerid);
	return ShowPlayerDialog(playerid, UI_DIALOG_ID_AGE, DIALOG_STYLE_INPUT, "{33CCFF}Carte d'identité {FFFFFF}- Création",
		"Tu n'as pas encore de papiers.\n\nQuel âge a ton personnage ? (16 à 90 ans)", "Suivant", "Annuler");
}

stock Ui_CleanOrigin(const src[], out[], osize)
{
	new j = 0;
	for (new i = 0; src[i] && j < osize - 1; i++)
	{
		new c = src[i];
		if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == ' ' || c == '-' || (c >= 0xC0 && c <= 0xFF)) out[j++] = c;
	}
	out[j] = 0;
	return j;
}

// ------------------------------------------------------------
//  Vues
// ------------------------------------------------------------
// target = -1 : le joueur le plus proche ; sinon le joueur touche deux fois a l'ecran (double tap)
stock Ui_OpenPlayer(playerid, target = -1)
{
	if (!g_AuthLogged[playerid]) return 0;
	if (GetPlayerState(playerid) != PLAYER_STATE_ONFOOT) { SendClientMessage(playerid, UI_COL_ERR, "Interaction : descends de ton vehicule."); return 0; }
	new t = INVALID_PLAYER_ID;
	if (target >= 0)
	{
		if (target < MAX_PLAYERS && IsPlayerConnected(target) && target != playerid && GetPlayerVirtualWorld(target) == GetPlayerVirtualWorld(playerid))
		{
			new Float:x, Float:y, Float:z;
			GetPlayerPos(target, x, y, z);
			if (IsPlayerInRangeOfPoint(playerid, UI_TAP_RANGE, x, y, z)) t = target;
			else { SendClientMessage(playerid, UI_COL_ERR, "Interaction : rapproche-toi de ce joueur."); return 0; }
		}
	}
	else t = Ui_NearestPlayer(playerid);
	if (t == INVALID_PLAYER_ID) { SendClientMessage(playerid, UI_COL_ERR, "Interaction : aucun joueur a cote de toi."); return 0; }
	new tname[MAX_PLAYER_NAME + 1], json[200];
	Fx_RPName(t, tname, sizeof tname);
	g_UiTarget[playerid] = t;
	g_UiOpen[playerid] = 1;
	format(json, sizeof json, "{\"view\":\"player\",\"target\":%d,\"targetName\":\"%s\",\"police\":%d,\"gov\":%d}", t, tname, (Fac_Type(playerid) == FACTION_POLICE) ? 1 : 0, Gov_Is(playerid) ? 1 : 0);
	return Ui_Send(playerid, UI_DIALOG_OPEN, json);
}

// Vehicule concerne : celui ou l'on est, sinon le sien a portee
stock Ui_FindVehicle(playerid)
{
	new v = GetPlayerVehicleID(playerid);
	if (v) return v;
	new own = g_PlayerVeh[playerid];
	if (own != INVALID_VEHICLE_ID && own > 0 && g_VehOwner[own] == playerid)
	{
		new Float:x, Float:y, Float:z;
		GetVehiclePos(own, x, y, z);
		if (IsPlayerInRangeOfPoint(playerid, VEH_LOCK_RANGE, x, y, z)) return own;
	}
	if (g_JobOn[playerid] && g_JobVeh[playerid] != INVALID_VEHICLE_ID)
	{
		new Float:x, Float:y, Float:z;
		GetVehiclePos(g_JobVeh[playerid], x, y, z);
		if (IsPlayerInRangeOfPoint(playerid, VEH_LOCK_RANGE, x, y, z)) return g_JobVeh[playerid];
	}
	return 0;
}

stock Ui_SendVehicle(playerid, dialogid, ok, const msg[])
{
	new v = g_UiVeh[playerid], json[260];
	new engine, lights, alarm, doors, bonnet, boot, objective;
	GetVehicleParamsEx(v, engine, lights, alarm, doors, bonnet, boot, objective);
	format(json, sizeof json, "{\"view\":\"vehicle\",\"model\":%d,\"engine\":%d,\"locked\":%d,\"boot\":%d,\"bonnet\":%d,\"doors\":%d,\"driver\":%d,\"ok\":%d,\"msg\":\"%s\"}",
		GetVehicleModel(v), engine == VEHICLE_PARAMS_ON, doors == VEHICLE_PARAMS_ON, boot == VEHICLE_PARAMS_ON, bonnet == VEHICLE_PARAMS_ON,
		g_UiDoorsOpen[v], (GetPlayerVehicleID(playerid) == v && GetPlayerState(playerid) == PLAYER_STATE_DRIVER) ? 1 : 0, ok, msg);
	return Ui_Send(playerid, dialogid, json);
}

stock Ui_OpenVehicle(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	new v = Ui_FindVehicle(playerid);
	if (!v) { SendClientMessage(playerid, UI_COL_ERR, "Vehicule : monte dans un vehicule ou approche-toi du tien."); return 0; }
	g_UiVeh[playerid] = v;
	g_UiOpen[playerid] = 1;
	return Ui_SendVehicle(playerid, UI_DIALOG_OPEN, 1, "");
}

stock Ui_OpenLicences(playerid)
{
	new ts, json[200];
	new drive = Pol_LicenseInfo(playerid, ts);
	g_UiOpen[playerid] = 1;
	format(json, sizeof json, "{\"view\":\"licences\",\"drive\":\"%s\",\"weapon\":\"%s\",\"truck\":\"%s\",\"boat\":\"%s\"}", drive ? ("valide") : ("retire"),
		Gov_HasLicense(playerid, LIC_WEAPON) ? ("valide") : ("none"), Gov_HasLicense(playerid, LIC_TRUCK) ? ("valide") : ("none"), Gov_HasLicense(playerid, LIC_BOAT) ? ("valide") : ("none"));
	return Ui_Send(playerid, UI_DIALOG_OPEN, json);
}

stock Ui_OpenOutfits(playerid)
{
	new json[160];
	g_UiOpen[playerid] = 1;
	format(json, sizeof json, "{\"view\":\"outfits\",\"police\":%d,\"uniform\":%d}", (Fac_Type(playerid) == FACTION_POLICE) ? 1 : 0, Locker_InUniform(playerid));
	return Ui_Send(playerid, UI_DIALOG_OPEN, json);
}

// ------------------------------------------------------------
//  Actions de la page : /uiact <action> [arg]
// ------------------------------------------------------------
stock Ui_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new idx = 0, action[16], tok[12], now = GetTickCount();
	Bank_NextToken(params, idx, action, sizeof action);
	Bank_NextToken(params, idx, tok, sizeof tok);

	if (!strcmp(action, "close", true)) { g_UiOpen[playerid] = 0; return 1; }
	if (g_UiLast[playerid] != 0 && now - g_UiLast[playerid] < UI_COOLDOWN_MS) return 1;
	g_UiLast[playerid] = (now == 0 ? 1 : now);

	// ---- Gouvernement (sur le joueur choisi) ----
	if (!strcmp(action, "gov_give", true) || !strcmp(action, "gov_take", true) || !strcmp(action, "gov_check", true))
	{
		Gov_UiAction(playerid, g_UiTarget[playerid], action);
		return 1;
	}

	// ---- Joueur ----
	if (!strcmp(action, "hello", true) || !strcmp(action, "money", true) || !strcmp(action, "papers", true) || !strcmp(action, "police", true))
	{
		new t = g_UiTarget[playerid];
		if (!Ui_TargetValid(playerid, t)) { Ui_Toast(playerid, 0, "Ce joueur n'est plus a cote de toi."); return 1; }
		if (strcmp(action, "hello", true) && strcmp(action, "papers", true))
		{
			new Float:tx, Float:ty, Float:tz;
			GetPlayerPos(t, tx, ty, tz);
			if (!IsPlayerInRangeOfPoint(playerid, UI_PLAYER_RANGE + 1.5, tx, ty, tz)) { Ui_Toast(playerid, 0, "Rapproche-toi du joueur."); return 1; }
		}
		if (!strcmp(action, "hello", true))
		{
			new Float:ax, Float:ay, Float:az, Float:bx, Float:by, Float:bz;
			GetPlayerPos(playerid, ax, ay, az);
			GetPlayerPos(t, bx, by, bz);
			SetPlayerFacingAngle(playerid, atan2(bx - ax, by - ay) * -1.0);
			SetPlayerFacingAngle(t, atan2(ax - bx, ay - by) * -1.0);
			ApplyAnimation(playerid, "GANGS", "hndshkfa", 4.1, 0, 0, 0, 0, 0, 1);
			ApplyAnimation(t, "GANGS", "hndshkfa", 4.1, 0, 0, 0, 0, 0, 1);
			new m[96], n[MAX_PLAYER_NAME + 1];
			Fx_RPName(playerid, n, sizeof n);
			format(m, sizeof m, "%s te salue.", n);
			SendClientMessage(t, UI_COL_INFO, m);
			Ui_Close(playerid, true);
		}
		else if (!strcmp(action, "money", true))
		{
			new n[MAX_PLAYER_NAME + 1], txt[160];
			Fx_RPName(t, n, sizeof n);
			Ui_Close(playerid, true);
			format(txt, sizeof txt, "Combien veux-tu donner à {FFCC33}%s{FFFFFF} ?\n\nArgent liquide : {33CC33}%d $", n, GetPlayerMoney(playerid));
			ShowPlayerDialog(playerid, UI_DIALOG_GIVE, DIALOG_STYLE_INPUT, "{33CCFF}Donner de l'argent", txt, "Donner", "Annuler");
		}
		else if (!strcmp(action, "papers", true))
		{
			new age, origin[32];
			if (!Ui_LoadId(playerid, age, origin, sizeof origin)) { Ui_Toast(playerid, 0, "Tu n'as pas de papiers : fais /papiers d'abord."); return 1; }
			Ui_ShowId(t, playerid);
			Ui_Toast(playerid, 1, "Tu montres tes papiers.");
		}
		else
		{
			if (Fac_Type(playerid) != FACTION_POLICE) { Ui_Toast(playerid, 0, "Reserve a la police."); return 1; }
			Ui_Close(playerid, true);
			Pol_Open(playerid);
		}
		return 1;
	}

	// ---- Vehicule ----
	if (!strcmp(action, "engine", true) || !strcmp(action, "lock", true) || !strcmp(action, "boot", true) || !strcmp(action, "bonnet", true) || !strcmp(action, "doors", true))
	{
		new v = g_UiVeh[playerid];
		if (!v || Ui_FindVehicle(playerid) != v) { Ui_Toast(playerid, 0, "Tu es trop loin du vehicule."); return 1; }
		new engine, lights, alarm, doors, bonnet, boot, objective, msg[64], ok = 1;
		GetVehicleParamsEx(v, engine, lights, alarm, doors, bonnet, boot, objective);
		if (!strcmp(action, "engine", true))
		{
			if (GetPlayerVehicleID(playerid) != v || GetPlayerState(playerid) != PLAYER_STATE_DRIVER) { ok = 0; format(msg, sizeof msg, "Il faut etre au volant."); }
			else { engine = (engine == VEHICLE_PARAMS_ON) ? VEHICLE_PARAMS_OFF : VEHICLE_PARAMS_ON; format(msg, sizeof msg, (engine == VEHICLE_PARAMS_ON) ? ("Moteur demarre.") : ("Moteur coupe.")); }
		}
		else if (!strcmp(action, "lock", true))
		{
			doors = (doors == VEHICLE_PARAMS_ON) ? VEHICLE_PARAMS_OFF : VEHICLE_PARAMS_ON;
			format(msg, sizeof msg, (doors == VEHICLE_PARAMS_ON) ? ("Vehicule verrouille.") : ("Vehicule deverrouille."));
		}
		else if (!strcmp(action, "boot", true)) { boot = (boot == VEHICLE_PARAMS_ON) ? VEHICLE_PARAMS_OFF : VEHICLE_PARAMS_ON; format(msg, sizeof msg, (boot == VEHICLE_PARAMS_ON) ? ("Coffre ouvert.") : ("Coffre ferme.")); }
		else if (!strcmp(action, "bonnet", true)) { bonnet = (bonnet == VEHICLE_PARAMS_ON) ? VEHICLE_PARAMS_OFF : VEHICLE_PARAMS_ON; format(msg, sizeof msg, (bonnet == VEHICLE_PARAMS_ON) ? ("Capot ouvert.") : ("Capot ferme.")); }
		else
		{
			g_UiDoorsOpen[v] = !g_UiDoorsOpen[v];
			new s = g_UiDoorsOpen[v] ? 1 : 0;
			SetVehicleParamsCarDoors(v, s, s, s, s);
			format(msg, sizeof msg, g_UiDoorsOpen[v] ? ("Portes ouvertes.") : ("Portes fermees."));
		}
		if (ok) SetVehicleParamsEx(v, engine, lights, alarm, doors, bonnet, boot, objective);
		if (g_UiOpen[playerid]) Ui_SendVehicle(playerid, UI_DIALOG_UPDATE, ok, msg);
		return 1;
	}

	// ---- Tenues ----
	if (!strcmp(action, "civil", true))
	{
		if (Locker_InUniform(playerid)) { Locker_RestoreCivil(playerid); Ui_Toast(playerid, 1, "Tenue civile remise."); }
		else Ui_Toast(playerid, 0, "Tu portes deja ta tenue civile.");
		return 1;
	}
	if (!strcmp(action, "locker", true)) { Ui_Close(playerid, true); Locker_Open(playerid); return 1; }
	if (!strcmp(action, "edit", true)) { Ui_Close(playerid, true); Cloth_OnCommand(playerid, "/vetements"); return 1; }
	if (!strcmp(action, "papers_me", true)) { Ui_Papers(playerid); return 1; }
	return 1;
}

stock Ui_OnDialog(playerid, dialogid, response, const inputtext[])
{
	switch (dialogid)
	{
		case UI_DIALOG_GIVE:
		{
			if (!response) return 1;
			new t = g_UiTarget[playerid], amount = strval(inputtext), cmd[48];
			if (!Ui_TargetValid(playerid, t)) { SendClientMessage(playerid, UI_COL_ERR, "Ce joueur n'est plus a cote de toi."); return 1; }
			format(cmd, sizeof cmd, "/payer %d %d", t, amount);
			Bank_OnCommand(playerid, cmd);
			return 1;
		}
		case UI_DIALOG_ID_AGE:
		{
			if (!response) return 1;
			new age = strval(inputtext);
			if (age < 16 || age > 90)
			{
				ShowPlayerDialog(playerid, UI_DIALOG_ID_AGE, DIALOG_STYLE_INPUT, "{33CCFF}Carte d'identité {FFFFFF}- Création",
					"{FF6B72}Âge invalide.{FFFFFF}\n\nQuel âge a ton personnage ? (16 à 90 ans)", "Suivant", "Annuler");
				return 1;
			}
			g_UiIdAge[playerid] = age;
			ShowPlayerDialog(playerid, UI_DIALOG_ID_ORIGIN, DIALOG_STYLE_INPUT, "{33CCFF}Carte d'identité {FFFFFF}- Création",
				"D'où vient ton personnage ? (ville ou pays, ex : Abidjan, Los Santos, Dakar)", "Valider", "Annuler");
			return 1;
		}
		case UI_DIALOG_ID_ORIGIN:
		{
			if (!response) return 1;
			new origin[28];
			if (Ui_CleanOrigin(inputtext, origin, sizeof origin) < 2)
			{
				ShowPlayerDialog(playerid, UI_DIALOG_ID_ORIGIN, DIALOG_STYLE_INPUT, "{33CCFF}Carte d'identité {FFFFFF}- Création",
					"{FF6B72}Origine invalide (lettres uniquement).{FFFFFF}\n\nD'où vient ton personnage ?", "Valider", "Annuler");
				return 1;
			}
			new name[MAX_PLAYER_NAME + 1], q[200];
			GetPlayerName(playerid, name, sizeof name);
			format(q, sizeof q, "INSERT OR REPLACE INTO player_ids (name, age, origin) VALUES ('%s', %d, '%s')", name, g_UiIdAge[playerid], origin);
			db_free_result(db_query(g_JobDB, q));
			SendClientMessage(playerid, UI_COL_OK, "Tes papiers ont ete crees.");
			Ui_ShowId(playerid, playerid);
			return 1;
		}
	}
	return 0;
}

stock Ui_OnInit()
{
	Ui_InitDB();
	return 1;
}

stock Ui_OnConnect(playerid)
{
	g_UiOpen[playerid] = 0;
	g_UiTarget[playerid] = INVALID_PLAYER_ID;
	g_UiVeh[playerid] = 0;
	g_UiLast[playerid] = 0;
	return 1;
}

stock Ui_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/uiact ", true, 7)) { Ui_Action(playerid, cmdtext[7]); return 1; }
	if (!strcmp(cmdtext, "/interaction ", true, 13)) { Ui_OpenPlayer(playerid, strval(cmdtext[13])); return 1; }   // double tap
	if (!strcmp(cmdtext, "/interaction", true) || !strcmp(cmdtext, "/inter", true)) { Ui_OpenPlayer(playerid); return 1; }
	if (!strcmp(cmdtext, "/vmenu", true) || !strcmp(cmdtext, "/vehmenu", true)) { Ui_OpenVehicle(playerid); return 1; }
	if (!strcmp(cmdtext, "/papiers", true) || !strcmp(cmdtext, "/id", true)) { Ui_Papers(playerid); return 1; }
	if (!strcmp(cmdtext, "/permis", true) || !strcmp(cmdtext, "/licences", true)) { Ui_OpenLicences(playerid); return 1; }
	if (!strcmp(cmdtext, "/tenues", true)) { Ui_OpenOutfits(playerid); return 1; }
	if (!strcmp(cmdtext, "/mairie", true) || !strcmp(cmdtext, "/city", true))
	{
		Gps_Set(playerid, 1481.0, -1745.0);
		SendClientMessage(playerid, UI_COL_INFO, "GPS active vers la mairie de Los Santos.");
		return 1;
	}
	return 0;
}

// Mairie de Los Santos (City Hall) - 131 objets (1421335264_cityhall.pwn, converti en objets streamer)
new g_CHVidro[16];
new g_CHParedeB[36];
new g_CHParedeV[20];
new g_CHMuro[10];
new g_CHEsta[4];

stock MapObj_CityHall()
{
	CreateDynamicObject(19357, 1488.55835, -1752.13135, 13.52150,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(19449, 1482.38708, -1752.11914, 13.52050,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(19357, 1475.98022, -1752.09875, 13.52150,   0.00000, 0.00000, 90.00000);
	new Logo0= CreateDynamicObject(19354, 1476.86975, -1752.08459, 13.88150,   0.00000, 0.00000, 90.00000);
	SetDynamicObjectMaterialText(Logo0, 0, "{1C1C1C}G", OBJECT_MATERIAL_SIZE_128x128, "Webdings", 100, 1, 0xfff0f0f0, 0, 1);
	new Logo= CreateDynamicObject(19354, 1486.02820, -1752.10352, 13.88150,   0.00000, 0.00000, 90.00000);
	SetDynamicObjectMaterialText(Logo, 0, "{1C1C1C}G", OBJECT_MATERIAL_SIZE_128x128, "Webdings", 100, 1, 0xfff0f0f0, 0, 1);
	new LogoText= CreateDynamicObject(19354, 1482.66431, -1752.10779, 13.88150,   0.00000, 0.00000, 90.00000);
	SetDynamicObjectMaterialText(LogoText, 0, "{1C1C1C}C{FFFFFF}ity", OBJECT_MATERIAL_SIZE_256x128, "Elephant", 100, 1, 0xfff0f0f0, 0, 1);
	new LogoText1= CreateDynamicObject(19354, 1480.27527, -1752.10327, 13.88150,   0.00000, 0.00000, 90.00000);
	SetDynamicObjectMaterialText(LogoText1, 0, "{1C1C1C}H{FFFFFF}all", OBJECT_MATERIAL_SIZE_256x128, "Elephant", 100, 1, 0xfff0f0f0, 0, 1);
	new Piso0= CreateDynamicObject(10242, 1481.15601, -1761.95398, 12.89480,   0.00000, 0.00000, 180.00000);
	SetDynamicObjectMaterial(Piso0, 2,  6489, "councl_law2", "Grass_lawn_128HV");
	SetDynamicObjectMaterial(Piso0, 0,  14771, "int_brothelint3", "GB_nastybar12", 0xFFFFFFFF);
	SetDynamicObjectMaterial(Piso0, 1,  8671, "vegassland62", "ws_stonewall", 0xFFFFFFFF);
	new Piso= CreateDynamicObject(3997, 1479.33594, -1802.28906, 12.54690,   0.00000, 0.00000, 0.00000);
	SetDynamicObjectMaterial(Piso, 1,  6489, "councl_law2", "Grass_lawn_128HV");
	SetDynamicObjectMaterial(Piso, 2,  8463, "vgseland", "luxorwall01_128", 0xFFFFFFFF);
	SetDynamicObjectMaterial(Piso, 3,  14771, "int_brothelint3", "GB_nastybar12", 0xFFFFFFFF);
	new CityHall= CreateDynamicObject(6872, 1485.29871, -1800.97681, 12.51740,   0.00000, 0.00000, 270.00000);
	SetDynamicObjectMaterial(CityHall, 1,  4586, "skyscrap3_lan2", "sl_skyscrpr05");
	SetDynamicObjectMaterial(CityHall, 2,  10789, "xenon_sfse", "ws_white_wall1", 0xFF3CB371);
	SetDynamicObjectMaterial(CityHall, 0,  9908, "smallertxd", "ws_glassnbrassdoor", 0xFFFFFFFF);
	SetDynamicObjectMaterial(CityHall, 6,  8678, "wddngchplgrnd01", "gnhotelwall02_128");
	g_CHParedeB[0]= CreateDynamicObject(18980, 1509.26965, -1770.58826, 18.99390,   0.00000, 0.00000, 0.00000);
	g_CHParedeV[0]= CreateDynamicObject(18981, 1446.37891, -1764.94421, 3.47870,   0.00000, 0.00000, 0.00000);
	g_CHParedeV[1]= CreateDynamicObject(18981, 1447.38953, -1764.92944, 3.47870,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[1]= CreateDynamicObject(18980, 1509.37097, -1751.88721, 18.97390,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[2]= CreateDynamicObject(18980, 1447.38489, -1752.45764, 18.9739,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[3]= CreateDynamicObject(18980, 1446.38428, -1752.45264, 18.9739,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(10932, 1475.9777, -1771.33875, 29.80900,   0.00000, 0.00000, 90.00000);
	g_CHParedeV[2]= CreateDynamicObject(18980, 1495.18591, -1752.44861, 22.35350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[3]= CreateDynamicObject(18980, 1471.70630, -1752.44861, 22.35350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[4]= CreateDynamicObject(18980, 1458.41626, -1752.44861, 22.35350,   0.00000, 90.00000, 0.00000);
	CreateDynamicObject(11353, 1477.42432, -1751.64478, 26.83970,   0.00000, 0.00000, 90.00000);
	g_CHParedeV[5]= CreateDynamicObject(18766, 1506.81812, -1752.22095, 26.32310,   0.00000, 90.00000, 344.26450);
	g_CHParedeV[6]= CreateDynamicObject(18766, 1506.81812, -1752.22095, 16.34740,   0.00000, 90.00000, 344.26450);
	g_CHParedeV[7]= CreateDynamicObject(18766, 1448.75195, -1751.53467, 16.33310,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[8]= CreateDynamicObject(18766, 1448.75195, -1751.53467, 26.30940,   0.00000, 90.00000, 0.00000);
	g_CHParedeB[4]= CreateDynamicObject(18980, 1509.36963, -1770.84827, 18.99390,   0.00000, 0.00000, 0.00000);
	g_CHParedeV[9]= CreateDynamicObject(18980, 1467.06165, -1751.53992, 21.87350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[10]= CreateDynamicObject(18980, 1492.03064, -1751.53088, 21.87350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[11]= CreateDynamicObject(18980, 1463.66687, -1751.55042, 21.87350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[12]= CreateDynamicObject(18980, 1463.61816, -1751.98755, 21.83350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[13]= CreateDynamicObject(18980, 1467.00854, -1751.94873, 21.81350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[14]= CreateDynamicObject(18980, 1492.08020, -1752.12939, 21.83350,   0.00000, 90.00000, 0.00000);
	g_CHParedeV[15]= CreateDynamicObject(18766, 1448.74939, -1752.09778, 8.12266,   0.00000, 90.00000, 0.00000);
	g_CHParedeB[12]= CreateDynamicObject(18762, 1509.35925, -1767.88245, 30.99070,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[13]= CreateDynamicObject(18762, 1509.37415, -1763.16882, 30.29070,   0.00000, 107.00000, 90.00000);
	g_CHParedeB[14]= CreateDynamicObject(18762, 1509.37402, -1758.75122, 30.29070,   0.00000, -107.00000, 90.00000);
	g_CHParedeB[15]= CreateDynamicObject(18762, 1509.35376, -1754.02600, 30.99070,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[5]= CreateDynamicObject(18980, 1509.40662, -1761.05310, 17.63150,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[6]= CreateDynamicObject(18980, 1509.10156, -1765.62866, 18.85274,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[7]= CreateDynamicObject(18980, 1509.47852, -1756.45557, 18.85274,   0.00000, 0.00000, 0.00000);
	g_CHParedeV[16]= CreateDynamicObject(18766, 1509.48035, -1766.08679, 11.65837,   0.00000, 0.00000, 90.00000);
	g_CHParedeV[17]= CreateDynamicObject(18766, 1509.49304, -1756.33276, 11.65840,   0.00000, 0.00000, 90.00000);
	g_CHParedeB[16]= CreateDynamicObject(18762, 1446.63550, -1768.44482, 30.99070,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[17]= CreateDynamicObject(18762, 1446.65405, -1763.72510, 30.29070,   0.00000, 107.00000, 90.00000);
	g_CHParedeB[18]= CreateDynamicObject(18762, 1446.65576, -1759.23132, 30.29070,   0.00000, -107.00000, 90.00000);
	g_CHParedeB[19]= CreateDynamicObject(18762, 1446.64441, -1754.48779, 30.99070,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[8]= CreateDynamicObject(18980, 1446.67688, -1761.43079, 17.61150,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[9]= CreateDynamicObject(18980, 1447.26331, -1766.23291, 18.22670,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[10]= CreateDynamicObject(18980, 1446.67383, -1756.94287, 18.22670,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(19381, 1490.24219, -1747.15845, 12.49870,   0.00000, 90.00000, 0.00000);
	CreateDynamicObject(19381, 1479.75122, -1747.15845, 12.49870,   0.00000, 90.00000, 0.00000);
	CreateDynamicObject(19381, 1473.93469, -1747.15845, 12.49990,   0.00000, 90.00000, 0.00000);
	g_CHMuro[0]= CreateDynamicObject(970, 1495.47351, -1749.90271, 12.72300,   0.00000, 0.00000, 90.00000);
	g_CHMuro[1]= CreateDynamicObject(970, 1495.45081, -1744.43542, 12.72300,   0.00000, 0.00000, 90.00000);
	g_CHMuro[2]= CreateDynamicObject(970, 1468.79492, -1744.44666, 12.72300,   0.00000, 0.00000, 90.00000);
	g_CHMuro[3]= CreateDynamicObject(970, 1468.81604, -1749.89258, 12.72300,   0.00000, 0.00000, 90.00000);
	g_CHMuro[4]= CreateDynamicObject(970, 1493.36304, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	g_CHMuro[5]= CreateDynamicObject(970, 1489.22180, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	g_CHMuro[6]= CreateDynamicObject(970, 1470.88110, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	g_CHMuro[7]= CreateDynamicObject(970, 1475.02820, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	g_CHMuro[8]= CreateDynamicObject(970, 1485.07678, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	g_CHMuro[9]= CreateDynamicObject(970, 1479.18164, -1742.35767, 12.72300,   0.00000, 0.00000, 0.00000);
	for(new i = 0; i != 10; i++) SetDynamicObjectMaterial(g_CHMuro[i],0,6489, "councl_law2", "lanlabra1_M");
	for(new i = 0; i != 10; i++) SetDynamicObjectMaterial(g_CHMuro[i],1,8678, "wddngchplgrnd01", "gnhotelwall02_128", 0xFF3CB371);
	new LogoB= CreateDynamicObject(8044, 1482.92480, -1745.49036, 10.97650,   0.00000, 0.00000, 90.00000);
	SetDynamicObjectMaterial(LogoB, 2,8463, "vgseland", "luxorwall01_128");
	CreateDynamicObject(3532, 1458.21619, -1762.43335, 13.20390,   0.00000, 0.00000, 78.00000);
	CreateDynamicObject(3532, 1456.02734, -1759.38354, 13.20390,   0.00000, 0.00000, 13.57279);
	CreateDynamicObject(3532, 1503.47278, -1762.35474, 13.20718,   0.00000, 0.00000, 290.47391);
	CreateDynamicObject(3532, 1505.51526, -1759.77930, 13.20718,   0.00000, 0.00000, 346.70486);
	CreateDynamicObject(641, 1505.26208, -1769.06494, 8.60640,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(641, 1501.46655, -1769.15613, 8.60640,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(641, 1461.25928, -1769.07947, 8.60640,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(641, 1456.63525, -1769.10254, 8.60640,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(1256, 1472.56958, -1754.13879, 13.22580,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(1256, 1477.48120, -1754.19214, 13.22580,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(1256, 1482.57117, -1754.13940, 13.22580,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(1256, 1487.54260, -1754.16040, 13.22580,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(1256, 1492.50134, -1753.85522, 13.22580,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(1430, 1474.89551, -1754.19934, 12.58585,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(1430, 1479.93823, -1754.29846, 12.58585,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(1430, 1485.19324, -1754.26099, 12.58585,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(1430, 1490.15527, -1754.14758, 12.58585,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(1216, 1479.44666, -1770.70044, 13.26430,   0.00000, 0.00000, 180.00000);
	CreateDynamicObject(1216, 1489.29846, -1770.68188, 13.26430,   0.00000, 0.00000, 180.00000);
	CreateDynamicObject(1216, 1469.28455, -1770.65771, 13.26430,   0.00000, 0.00000, 180.00000);
	CreateDynamicObject(716, 1491.18982, -1747.78735, 8.26839,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(716, 1474.49207, -1748.45935, 7.86551,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(8623, 1489.13318, -1747.90649, 12.75350,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(8623, 1478.57996, -1748.00952, 12.75350,   0.00000, 0.00000, 0.00000);
	CreateDynamicObject(8623, 1474.17505, -1746.95801, 12.75350,   0.00000, 0.00000, 213.95097);
	CreateDynamicObject(8623, 1490.36047, -1747.14636, 12.75350,   0.00000, 0.00000, -213.95100);
	CreateDynamicObject(8623, 1482.89172, -1746.07239, 12.75350,   0.00000, 0.00000, 0.00000);
	g_CHParedeB[20]= CreateDynamicObject(18762, 1446.65405, -1763.72510, 29.55070,   0.00000, 100.00000, 90.00000);
	g_CHParedeB[21]= CreateDynamicObject(18762, 1446.62549, -1764.00464, 28.99550,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[22]= CreateDynamicObject(18762, 1446.50647, -1759.01160, 29.55070,   0.00000, -100.00000, 90.00000);
	g_CHParedeB[23]= CreateDynamicObject(18762, 1446.44788, -1758.96509, 29.03550,   0.00000, -90.00000, 90.00000);
	g_CHParedeB[24]= CreateDynamicObject(18762, 1509.46643, -1763.43994, 29.59050,   0.00000, 100.00000, 90.00000);
	g_CHParedeB[25]= CreateDynamicObject(18762, 1509.46643, -1763.43970, 28.97900,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[26]= CreateDynamicObject(18762, 1509.46411, -1758.49609, 28.89900,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[27]= CreateDynamicObject(18762, 1509.44397, -1758.53491, 29.59050,   0.00000, -100.00000, 90.00000);
	g_CHParedeB[28]= CreateDynamicObject(18762, 1509.47925, -1767.86243, 30.00500,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[29]= CreateDynamicObject(18762, 1509.47925, -1767.86243, 28.98890,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[30]= CreateDynamicObject(18762, 1509.35376, -1754.02600, 30.02540,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[31]= CreateDynamicObject(18762, 1509.35376, -1754.02600, 29.00930,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[32]= CreateDynamicObject(18762, 1446.63550, -1768.44482, 29.99200,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[33]= CreateDynamicObject(18762, 1446.63550, -1768.44482, 28.98670,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[34]= CreateDynamicObject(18762, 1446.64441, -1754.48779, 30.01200,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[35]= CreateDynamicObject(18762, 1446.64441, -1754.48779, 29.02340,   0.00000, 90.00000, 90.00000);
	g_CHParedeB[11]= CreateDynamicObject(18980, 1447.27612, -1766.59485, 18.22670,   0.00000, 0.00000, 0.00000);
	for(new i = 0; i != 36; i++) SetDynamicObjectMaterial(g_CHParedeB[i],0,8678, "wddngchplgrnd01", "gnhotelwall02_128");
	CreateDynamicObject(8841, 1423.09631, -1791.80542, 15.84570,   0.00000, 0.00000, 90.00000);
	CreateDynamicObject(8841, 1533.65332, -1788.70422, 15.84570,   0.00000, 0.00000, 90.00000);
	g_CHParedeV[18]= CreateDynamicObject(18981, 1522.73035, -1836.94397, 3.15870,   0.00000, 0.00000, 90.00000);
	g_CHEsta[0]= CreateDynamicObject(10183, 1540.02637, -1787.81836, 12.57530,   0.00000, 0.00000, 135.00000);
	g_CHEsta[1]= CreateDynamicObject(10183, 1527.31604, -1787.53064, 12.57530,   0.00000, 0.00000, 315.00000);
	g_CHParedeV[19]= CreateDynamicObject(18981, 1522.70166, -1835.95508, 3.15870,   0.00000, 0.00000, 90.00000);
	for(new i = 0; i != 20; i++) SetDynamicObjectMaterial(g_CHParedeV[i],0,8678, "wddngchplgrnd01", "gnhotelwall02_128", 0xFF3CB371);
	g_CHEsta[2]= CreateDynamicObject(10183, 1416.71167, -1790.26294, 12.55970,   0.00000, 0.00000, 315.00000);
	g_CHEsta[3]= CreateDynamicObject(10183, 1429.46033, -1790.89880, 12.55970,   0.00000, 0.00000, 135.00000);
	for(new i = 0; i != 4; i++) SetDynamicObjectMaterial(g_CHEsta[i],0,-1, "none", "none", 0xFFFFFFFF);
	g_CHVidro[0]= CreateDynamicObject(3851, 1446.81213, -1754.56750, 13.96730,   90.00000, 0.00000, 0.00000);
	g_CHVidro[1]= CreateDynamicObject(3851, 1446.81213, -1754.62793, 25.27930,   90.00000, 0.00000, 0.00000);
	g_CHVidro[2]= CreateDynamicObject(3851, 1509.42078, -1754.15332, 25.25930,   90.00000, 0.00000, 0.00000);
	g_CHVidro[3]= CreateDynamicObject(3851, 1509.42078, -1754.10889, 13.96730,   90.00000, 0.00000, 0.00000);
	g_CHVidro[4]= CreateDynamicObject(3851, 1446.81213, -1768.98206, 13.96730,   90.00000, 0.00000, 0.00000);
	g_CHVidro[5]= CreateDynamicObject(3851, 1509.42078, -1768.09363, 13.98730,   90.00000, 0.00000, 0.00000);
	g_CHVidro[6]= CreateDynamicObject(3851, 1509.42078, -1768.09363, 25.28110,   90.00000, 0.00000, 0.00000);
	g_CHVidro[7]= CreateDynamicObject(3851, 1446.81213, -1768.98206, 25.28550,   90.00000, 0.00000, 0.00000);
	g_CHVidro[8]= CreateDynamicObject(3851, 1446.81213, -1763.90039, 23.53790,   90.00000, 0.00000, 0.00000);
	g_CHVidro[9]= CreateDynamicObject(3851, 1446.81213, -1763.90039, 12.23870,   90.00000, 0.00000, 0.00000);
	g_CHVidro[10]= CreateDynamicObject(3851, 1446.81213, -1759.21533, 23.53790,   90.00000, 0.00000, 0.00000);
	g_CHVidro[11]= CreateDynamicObject(3851, 1446.81213, -1759.28040, 12.23870,   90.00000, 0.00000, 0.00000);
	g_CHVidro[12]= CreateDynamicObject(3851, 1509.42078, -1758.68433, 23.94060,   90.00000, 0.00000, 0.00000);
	g_CHVidro[13]= CreateDynamicObject(3851, 1509.42078, -1758.68433, 12.63120,   90.00000, 0.00000, 0.00000);
	g_CHVidro[14]= CreateDynamicObject(3851, 1509.42078, -1763.35974, 12.31600,   90.00000, 0.00000, 0.00000);
	g_CHVidro[15]= CreateDynamicObject(3851, 1509.42078, -1763.35974, 23.58920,   90.00000, 0.00000, 0.00000);
	for(new i = 0; i != 16; i++) SetDynamicObjectMaterial(g_CHVidro[i],0,19325, "lsmall_shops", "lsmall_window01", 0xFF4876FF);
	return 1;
}

stock MapObj_CityHallRemove(playerid)
{
	RemoveBuildingForPlayer(playerid, 4024, 1479.8672, -1790.3984, 56.0234, 0.25);
	RemoveBuildingForPlayer(playerid, 4044, 1481.1875, -1785.0703, 22.3828, 0.25);
	RemoveBuildingForPlayer(playerid, 4045, 1479.3359, -1802.2891, 12.5469, 0.25);
	RemoveBuildingForPlayer(playerid, 1527, 1448.2344, -1755.8984, 14.5234, 0.25);
	RemoveBuildingForPlayer(playerid, 700, 1447.1016, -1832.5000, 12.9141, 0.25);
	RemoveBuildingForPlayer(playerid, 620, 1456.3984, -1832.5313, 11.9844, 0.25);
	RemoveBuildingForPlayer(playerid, 3997, 1479.3359, -1802.2891, 12.5469, 0.25);
	RemoveBuildingForPlayer(playerid, 620, 1504.8438, -1832.5313, 11.9844, 0.25);
	RemoveBuildingForPlayer(playerid, 4173, 1427.2734, -1756.1797, 15.0000, 0.25);
	RemoveBuildingForPlayer(playerid, 4002, 1479.8672, -1790.3984, 56.0234, 0.25);
	RemoveBuildingForPlayer(playerid, 3980, 1481.1875, -1785.0703, 22.3828, 0.25);
	RemoveBuildingForPlayer(playerid, 4003, 1481.0781, -1747.0313, 33.5234, 0.25);
	RemoveBuildingForPlayer(playerid, 1231, 1529.2891, -1832.9141, 15.2891, 0.25);
	return 1;
}

// ============================================================
//  GOUVERNEMENT (factions de type "government")
// ------------------------------------------------------------
//  Commandes (membres d'une faction gouvernement) :
//    /gouv <texte>              annonce gouvernementale a tout le serveur
//    /tresor                    caisse de l'Etat + taux de TVA
//    /taxe <0-30>               TVA appliquee aux achats en boutique   (grade 3+)
//    /subvention <id> <montant> verse de l'argent de la caisse sur le compte bancaire d'un joueur (grade 4+)
//    /delivrer <id> <permis>    delivre un permis : conduire | armes | poidslourds | navire
//    /retirerpermis <id> <permis>
//    /verifier <id>             voir les papiers et les permis d'un joueur proche
//  Aussi depuis le menu d'interaction (double tap sur un joueur ou icone "Joueur").
//  La TVA des boutiques alimente la caisse de l'Etat.
//  Donnees : crestwood_jobs.db (tables gov_settings, gov_licenses)
// ============================================================

stock Gov_Is(playerid) { return Fac_Type(playerid) == FACTION_GOVERNMENT; }

stock Gov_SaveSetting(const key[], value)
{
	if (g_JobDB == DB:0) return 0;
	new q[128];
	format(q, sizeof q, "INSERT OR REPLACE INTO gov_settings (k, v) VALUES ('%s', %d)", key, value);
	db_free_result(db_query(g_JobDB, q));
	return 1;
}

stock Gov_LoadSetting(const key[], def)
{
	new q[96], f[16], v = def;
	format(q, sizeof q, "SELECT v FROM gov_settings WHERE k = '%s' LIMIT 1", key);
	new DBResult:res = db_query(g_JobDB, q);
	if (db_num_rows(res) > 0) { db_get_field(res, 0, f, sizeof f); v = strval(f); }
	db_free_result(res);
	return v;
}

stock Gov_OnInit()
{
	if (g_JobDB == DB:0) return 0;
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS gov_settings (k TEXT PRIMARY KEY, v INTEGER)"));
	db_free_result(db_query(g_JobDB, "CREATE TABLE IF NOT EXISTS gov_licenses (name TEXT COLLATE NOCASE, lic INTEGER, ts INTEGER, PRIMARY KEY (name, lic))"));
	g_GovTax = Gov_LoadSetting("tax", 5);
	g_GovTreasury = Gov_LoadSetting("treasury", 0);
	return 1;
}

// Prix TTC d'un article (boutique)
stock Gov_WithTax(price) { return price + (price * g_GovTax) / 100; }

// Appele par la boutique a chaque achat : la part de TVA va dans la caisse
stock Gov_CollectTax(total)
{
	new taxPart = total - (total * 100) / (100 + g_GovTax);
	if (taxPart <= 0) return 0;
	if (g_GovTreasury < 2000000000 - taxPart) g_GovTreasury += taxPart;
	Gov_SaveSetting("treasury", g_GovTreasury);
	return taxPart;
}

stock Gov_LicFromName(const s[])
{
	for (new i = 0; i < LIC_COUNT; i++) if (!strcmp(s, g_LicKey[i], true)) return i;
	if (!strcmp(s, "permis", true) || !strcmp(s, "voiture", true)) return LIC_DRIVE;
	if (!strcmp(s, "arme", true)) return LIC_WEAPON;
	if (!strcmp(s, "camion", true) || !strcmp(s, "pl", true)) return LIC_TRUCK;
	if (!strcmp(s, "bateau", true)) return LIC_BOAT;
	return -1;
}

// 1 = valide, 0 = non possede ; pour le permis de conduire : 2 = retire (module police)
stock Gov_HasLicense(playerid, lic)
{
	if (lic == LIC_DRIVE)
	{
		new ts;
		return Pol_LicenseInfo(playerid, ts) ? 1 : 2;
	}
	new name[MAX_PLAYER_NAME + 1], q[160], ok;
	GetPlayerName(playerid, name, sizeof name);
	format(q, sizeof q, "SELECT 1 FROM gov_licenses WHERE name = '%s' AND lic = %d LIMIT 1", name, lic);
	new DBResult:res = db_query(g_JobDB, q);
	ok = db_num_rows(res) > 0;
	db_free_result(res);
	return ok;
}

stock Gov_SetLicense(officer, target, lic, give)
{
	new oname[MAX_PLAYER_NAME + 1], tname[MAX_PLAYER_NAME + 1], q[200], m[144];
	GetPlayerName(officer, oname, sizeof oname);
	GetPlayerName(target, tname, sizeof tname);
	if (lic == LIC_DRIVE) Pol_SetLicense(target, give ? 0 : 1, oname);
	else
	{
		if (give) format(q, sizeof q, "INSERT OR REPLACE INTO gov_licenses (name, lic, ts) VALUES ('%s', %d, %d)", tname, lic, gettime());
		else format(q, sizeof q, "DELETE FROM gov_licenses WHERE name = '%s' AND lic = %d", tname, lic);
		db_free_result(db_query(g_JobDB, q));
	}
	Fx_RPName(officer, oname, sizeof oname);
	Fx_RPName(target, tname, sizeof tname);
	format(m, sizeof m, "[Gouvernement] %s : %s %s.", oname, g_LicName[lic], give ? ("delivre") : ("retire"));
	SendClientMessage(target, GOV_COL, m);
	format(m, sizeof m, "%s %s a %s.", g_LicName[lic], give ? ("delivre") : ("retire"), tname);
	SendClientMessage(officer, GOV_COL_OK, m);
	return 1;
}

stock Gov_TargetOk(playerid, t)
{
	if (t < 0 || t >= MAX_PLAYERS || !IsPlayerConnected(t) || t == playerid) return 0;
	new Float:x, Float:y, Float:z;
	GetPlayerPos(t, x, y, z);
	return IsPlayerInRangeOfPoint(playerid, GOV_RANGE, x, y, z);
}

stock Gov_LicenceList(playerid, t, dialogid)
{
	new list[300], line[64];
	for (new i = 0; i < LIC_COUNT; i++)
	{
		new has = Gov_HasLicense(t, i);
		format(line, sizeof line, "%s%s\t%s\n", (has == 1) ? ("{5FDCA0}") : ("{FFFFFF}"), g_LicName[i], (has == 1) ? ("{5FDCA0}Valide") : ((has == 2) ? ("{FF6B72}Retire") : ("{93A4C8}Non possede")));
		strcat(list, line, sizeof list);
	}
	g_GovTarget[playerid] = t;
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_TABLIST, (dialogid == GOV_DIALOG_GIVE) ? ("{FFCC33}Délivrer un permis") : ("{FFCC33}Retirer un permis"), list,
		(dialogid == GOV_DIALOG_GIVE) ? ("Délivrer") : ("Retirer"), "Annuler");
}

// Papiers + permis d'un joueur proche (page assets/ui)
stock Gov_Check(playerid, t)
{
	new age, origin[32];
	if (Ui_LoadId(t, age, origin, sizeof origin)) Ui_ShowId(playerid, t);
	else SendClientMessage(playerid, GOV_COL_ERR, "Ce joueur n'a pas de papiers d'identite.");
	new m[160], n[MAX_PLAYER_NAME + 1];
	Fx_RPName(t, n, sizeof n);
	format(m, sizeof m, "Permis de %s : conduire %s, armes %s, poids lourds %s, navire %s.", n,
		(Gov_HasLicense(t, LIC_DRIVE) == 1) ? ("oui") : ("non"), Gov_HasLicense(t, LIC_WEAPON) ? ("oui") : ("non"),
		Gov_HasLicense(t, LIC_TRUCK) ? ("oui") : ("non"), Gov_HasLicense(t, LIC_BOAT) ? ("oui") : ("non"));
	SendClientMessage(playerid, GOV_COL, m);
	return 1;
}

stock Gov_OnDialog(playerid, dialogid, response, listitem)
{
	if (dialogid != GOV_DIALOG_GIVE && dialogid != GOV_DIALOG_TAKE) return 0;
	if (!response || listitem < 0 || listitem >= LIC_COUNT) return 1;
	new t = g_GovTarget[playerid];
	if (!Gov_Is(playerid)) return 1;
	if (!Gov_TargetOk(playerid, t)) { SendClientMessage(playerid, GOV_COL_ERR, "Ce joueur n'est plus a cote de toi."); return 1; }
	Gov_SetLicense(playerid, t, listitem, dialogid == GOV_DIALOG_GIVE);
	return 1;
}

// Actions du menu d'interaction (page assets/ui) : gov_give / gov_take / gov_check
stock Gov_UiAction(playerid, t, const action[])
{
	if (!Gov_Is(playerid)) { Ui_Toast(playerid, 0, "Reserve au gouvernement."); return 1; }
	if (!Gov_TargetOk(playerid, t)) { Ui_Toast(playerid, 0, "Ce joueur n'est plus a cote de toi."); return 1; }
	Ui_Close(playerid, true);
	if (!strcmp(action, "gov_give", true)) Gov_LicenceList(playerid, t, GOV_DIALOG_GIVE);
	else if (!strcmp(action, "gov_take", true)) Gov_LicenceList(playerid, t, GOV_DIALOG_TAKE);
	else Gov_Check(playerid, t);
	return 1;
}

stock Gov_OnCommand(playerid, const cmdtext[])
{
	new idx = 0;
	if (!strcmp(cmdtext, "/gouv ", true, 6) || !strcmp(cmdtext, "/tresor", true) || !strcmp(cmdtext, "/taxe", true, 5)
		|| !strcmp(cmdtext, "/subvention", true, 11) || !strcmp(cmdtext, "/delivrer", true, 9) || !strcmp(cmdtext, "/retirerpermis", true, 14)
		|| !strcmp(cmdtext, "/verifier", true, 9))
	{
		if (!g_AuthLogged[playerid]) return 1;
		if (!Gov_Is(playerid)) { SendClientMessage(playerid, GOV_COL_ERR, "Reserve aux membres du gouvernement."); return 1; }
	}
	else return 0;

	new m[160], n[MAX_PLAYER_NAME + 1];
	Fx_RPName(playerid, n, sizeof n);
	if (!strcmp(cmdtext, "/gouv ", true, 6))
	{
		idx = 6;
		while (cmdtext[idx] == ' ') idx++;
		if (!cmdtext[idx]) { SendClientMessage(playerid, GOV_COL_ERR, "Usage : /gouv <annonce>"); return 1; }
		SendClientMessageToAll(GOV_COL, "--------------------- [ GOUVERNEMENT DE SAN ANDREAS ] ---------------------");
		format(m, sizeof m, "%s : %s", n, cmdtext[idx]);
		SendClientMessageToAll(0xFFFFFFFF, m);
		return 1;
	}
	if (!strcmp(cmdtext, "/tresor", true))
	{
		format(m, sizeof m, "Caisse de l'Etat : %d $  |  TVA : %d %%", g_GovTreasury, g_GovTax);
		SendClientMessage(playerid, GOV_COL, m);
		return 1;
	}
	if (!strcmp(cmdtext, "/taxe", true, 5))
	{
		if (g_FacRank[playerid] < GOV_RANK_TAX) { format(m, sizeof m, "Il faut le grade %d pour fixer la TVA.", GOV_RANK_TAX); SendClientMessage(playerid, GOV_COL_ERR, m); return 1; }
		if (cmdtext[5] != ' ') { SendClientMessage(playerid, GOV_COL_ERR, "Usage : /taxe <0-30>"); return 1; }
		new t = strval(cmdtext[6]);
		if (t < 0 || t > GOV_TAX_MAX) { SendClientMessage(playerid, GOV_COL_ERR, "TVA : 0 a 30 %."); return 1; }
		g_GovTax = t;
		Gov_SaveSetting("tax", t);
		format(m, sizeof m, "[Gouvernement] La TVA passe a %d %% dans les boutiques (decision de %s).", t, n);
		SendClientMessageToAll(GOV_COL, m);
		return 1;
	}
	if (!strcmp(cmdtext, "/subvention", true, 11))
	{
		if (g_FacRank[playerid] < GOV_RANK_SUBSIDY) { format(m, sizeof m, "Il faut le grade %d pour verser une subvention.", GOV_RANK_SUBSIDY); SendClientMessage(playerid, GOV_COL_ERR, m); return 1; }
		new tok[12], tok2[16];
		idx = 11;
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		Bank_NextToken(cmdtext, idx, tok2, sizeof tok2);
		new t = strval(tok), amount = strval(tok2);
		if (!tok[0] || !tok2[0]) { SendClientMessage(playerid, GOV_COL_ERR, "Usage : /subvention <id> <montant>"); return 1; }
		if (t < 0 || t >= MAX_PLAYERS || !IsPlayerConnected(t) || !g_BankLoaded[t]) { SendClientMessage(playerid, GOV_COL_ERR, "Joueur invalide."); return 1; }
		if (amount <= 0 || amount > GOV_SUBSIDY_MAX) { SendClientMessage(playerid, GOV_COL_ERR, "Montant : 1 a 500000."); return 1; }
		if (amount > g_GovTreasury) { SendClientMessage(playerid, GOV_COL_ERR, "La caisse de l'Etat n'a pas assez d'argent."); return 1; }
		if (g_BankBalance[t] > BANK_MAX_MONEY - amount) { SendClientMessage(playerid, GOV_COL_ERR, "Ce compte ne peut pas recevoir autant."); return 1; }
		g_GovTreasury -= amount;
		Gov_SaveSetting("treasury", g_GovTreasury);
		g_BankBalance[t] += amount;
		Bank_AddHistory(t, "Subvention de l'Etat", amount);
		Bank_SavePlayer(t);
		new tn[MAX_PLAYER_NAME + 1];
		Fx_RPName(t, tn, sizeof tn);
		format(m, sizeof m, "[Gouvernement] Tu recois une subvention de %d $ sur ton compte.", amount);
		SendClientMessage(t, GOV_COL, m);
		format(m, sizeof m, "Subvention de %d $ versee a %s. Caisse : %d $.", amount, tn, g_GovTreasury);
		SendClientMessage(playerid, GOV_COL_OK, m);
		return 1;
	}
	// /delivrer <id> <permis> | /retirerpermis <id> <permis> | /verifier <id>
	new give = !strcmp(cmdtext, "/delivrer", true, 9), check = !strcmp(cmdtext, "/verifier", true, 9);
	idx = give ? 9 : (check ? 9 : 14);
	new tok[12], lic[16];
	Bank_NextToken(cmdtext, idx, tok, sizeof tok);
	Bank_NextToken(cmdtext, idx, lic, sizeof lic);
	new t = strval(tok);
	if (!tok[0]) { SendClientMessage(playerid, GOV_COL_ERR, check ? ("Usage : /verifier <id>") : ("Usage : /delivrer|/retirerpermis <id> [conduire|armes|poidslourds|navire]")); return 1; }
	if (!Gov_TargetOk(playerid, t)) { SendClientMessage(playerid, GOV_COL_ERR, "Ce joueur n'est pas a cote de toi."); return 1; }
	if (check) return Gov_Check(playerid, t);
	if (!lic[0]) return Gov_LicenceList(playerid, t, give ? GOV_DIALOG_GIVE : GOV_DIALOG_TAKE);
	new l = Gov_LicFromName(lic);
	if (l == -1) { SendClientMessage(playerid, GOV_COL_ERR, "Permis : conduire, armes, poidslourds ou navire."); return 1; }
	Gov_SetLicense(playerid, t, l, give);
	return 1;
}

// ============================================================
//  SUPPORT / REPORTS  (casque du menu rotatif -> assets/report/index.html)
//  + onglet "Reports" du panneau admin (assets/admin/index.html)
// ------------------------------------------------------------
//  Le joueur ouvre un report (categorie, joueur signale, message) ; tout le
//  staff connecte est prevenu (chat + notification du HUD). Un admin le prend
//  en charge depuis le panneau et discute avec le joueur : les messages
//  arrivent en direct des deux cotes (page report / panneau admin), sinon en
//  notification + message dans le chat.
//
//  serveur -> client (joueur) : ShowPlayerDialog(9640 ouvrir / 9641 mise a jour / 9642 fermer, "@report", JSON)
//     {"open":1,"id":12,"st":1,"c":0,"by":"","tg":"","msgs":[{"f":0,"n":"Nom","t":"texte","h":"12:30"}],"staff":2,"ok":1,"msg":""}
//     {"open":0,"staff":2,"ok":1,"msg":"..."}           (aucun report en cours)
//  serveur -> client (staff)  : ShowPlayerDialog(9643, "@reports", JSON) -> panneau admin
//     {"reports":[{"id":5,"num":12,"n":"Nom","c":0,"st":1,"by":"","u":1,"m":3,"tg":""}],"view":5,"thread":{...},"ok":1,"msg":""}
//  serveur -> client          : ShowPlayerDialog(9644, "@note", {"type":"admin","title":"..","message":"..","duration":8000})
//                               (notification en bas de l'ecran du HUD)
//  client -> serveur : /repact open | hide | new <categorie> <id signale|-1> <texte> | msg <texte> | cancel
//                      /adminact replist 0 | repview <id> | repclaim <id> | repreply <id> <texte> | repclose <id>
//  Commandes : /report (/support) ouvre la page ; staff : /reports (liste dans le chat)
//  Les reports vivent en memoire (pas de base) : ils disparaissent si le joueur se deconnecte.
// ============================================================

#define REP_DIALOG_OPEN       9640
#define REP_DIALOG_UPDATE     9641
#define REP_DIALOG_CLOSE      9642
#define REP_DIALOG_ADMIN      9643
#define NOTE_DIALOG           9644

#define REP_SLOTS             40          // reports ouverts en meme temps (tout le serveur)
#define REP_MSGS              12          // messages gardes par report (les plus anciens sont retires)
#define REP_TEXT              100         // longueur max d'un message
#define REP_CATS              5           // 0 question, 1 bug, 2 joueur, 3 remboursement, 4 autre
#define REP_MSG_COOLDOWN      2           // secondes entre deux messages du joueur
#define REP_NEW_COOLDOWN      30          // secondes entre deux nouveaux reports
#define REP_LIST_MAX          14          // reports listes dans le panneau (taille du dialogue)

#define REP_COL               0xB44DFFFF
#define REP_COL_ERR           0xFF4444FF

new g_RepSlot[MAX_PLAYERS] = {-1, ...};
new g_RepOwner[REP_SLOTS] = {INVALID_PLAYER_ID, ...};
new g_RepNum[REP_SLOTS];
new g_RepCat[REP_SLOTS];
new g_RepTargetName[REP_SLOTS][MAX_PLAYER_NAME + 1];
new g_RepState[REP_SLOTS];                         // 1 en attente, 2 pris en charge
new g_RepStaff[REP_SLOTS] = {INVALID_PLAYER_ID, ...};
new g_RepStaffName[REP_SLOTS][MAX_PLAYER_NAME + 1];
new g_RepCreated[REP_SLOTS];
new g_RepUnread[REP_SLOTS];
new g_RepMsgN[REP_SLOTS];
new g_RepMsgFrom[REP_SLOTS][REP_MSGS];             // 0 joueur, 1 staff, 2 systeme
new g_RepMsgName[REP_SLOTS][REP_MSGS][MAX_PLAYER_NAME + 1];
new g_RepMsgText[REP_SLOTS][REP_MSGS][REP_TEXT + 4];
new g_RepMsgTime[REP_SLOTS][REP_MSGS][6];
new g_RepPage[MAX_PLAYERS];                        // page report ouverte cote joueur
new g_RepView[MAX_PLAYERS] = {-1, ...};            // staff : conversation ouverte dans le panneau
new g_RepLastMsg[MAX_PLAYERS];
new g_RepLastNew[MAX_PLAYERS];
new g_RepCounter;
new g_RepJson[4000];

stock Rep_CatName(cat, out[], size)
{
	switch (cat)
	{
		case 0: format(out, size, "Question");
		case 1: format(out, size, "Bug");
		case 2: format(out, size, "Signalement");
		case 3: format(out, size, "Remboursement");
		default: format(out, size, "Autre");
	}
	return 1;
}

stock Rep_StaffOnline()
{
	new n = 0;
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i) && Admin_Level(i) >= ADMIN_LVL_ADMIN) n++;
	}
	return n;
}

// Notification en bas de l'ecran du HUD (type : admin, success, warning, denied, system)
stock Note_Send(playerid, const type[], const title[], const text[])
{
	new json[300], t[48], m[200];
	Admin_Clean(title, t, sizeof t);
	Admin_Clean(text, m, sizeof m);
	format(json, sizeof json, "{\"type\":\"%s\",\"title\":\"%s\",\"message\":\"%s\",\"duration\":8000}", type, t, m);
	return ShowPlayerDialog(playerid, NOTE_DIALOG, DIALOG_STYLE_MSGBOX, "@note", json, "OK", "");
}

stock Rep_AddMsg(slot, from, const name[], const text[])
{
	new h, mi, s;
	gettime(h, mi, s);
	if (g_RepMsgN[slot] >= REP_MSGS)
	{
		for (new i = 1; i < REP_MSGS; i++)
		{
			g_RepMsgFrom[slot][i - 1] = g_RepMsgFrom[slot][i];
			format(g_RepMsgName[slot][i - 1], MAX_PLAYER_NAME + 1, "%s", g_RepMsgName[slot][i]);
			format(g_RepMsgText[slot][i - 1], REP_TEXT + 4, "%s", g_RepMsgText[slot][i]);
			format(g_RepMsgTime[slot][i - 1], 6, "%s", g_RepMsgTime[slot][i]);
		}
		g_RepMsgN[slot] = REP_MSGS - 1;
	}
	new k = g_RepMsgN[slot]++;
	g_RepMsgFrom[slot][k] = from;
	format(g_RepMsgName[slot][k], MAX_PLAYER_NAME + 1, "%s", name);
	Admin_Clean(text, g_RepMsgText[slot][k], REP_TEXT + 1);
	format(g_RepMsgTime[slot][k], 6, "%02d:%02d", h, mi);
	return 1;
}

// "msgs":[...] (les plus recents gardes si le dialogue est plein)
stock Rep_AppendThread(slot, out[], size, limit)
{
	new part[200];
	strcat(out, "\"msgs\":[", size);
	new first = 0, total = 0;
	for (new i = g_RepMsgN[slot] - 1; i >= 0; i--)
	{
		total += strlen(g_RepMsgText[slot][i]) + strlen(g_RepMsgName[slot][i]) + 36;
		if (strlen(out) + total > limit) { first = i + 1; break; }
	}
	for (new i = first; i < g_RepMsgN[slot]; i++)
	{
		format(part, sizeof part, "%s{\"f\":%d,\"n\":\"%s\",\"t\":\"%s\",\"h\":\"%s\"}", (i > first) ? (",") : (""),
			g_RepMsgFrom[slot][i], g_RepMsgName[slot][i], g_RepMsgText[slot][i], g_RepMsgTime[slot][i]);
		strcat(out, part, size);
	}
	strcat(out, "]", size);
	return 1;
}

stock Rep_SendPlayer(playerid, dialogid, ok, const msg[])
{
	new part[200], safe[150];
	new slot = g_RepSlot[playerid];
	if (slot == -1)
	{
		format(g_RepJson, sizeof g_RepJson, "{\"open\":0,\"staff\":%d,", Rep_StaffOnline());
	}
	else
	{
		format(g_RepJson, sizeof g_RepJson, "{\"open\":1,\"id\":%d,\"st\":%d,\"c\":%d,\"by\":\"%s\",\"tg\":\"%s\",\"staff\":%d,",
			g_RepNum[slot], g_RepState[slot], g_RepCat[slot], g_RepStaffName[slot], g_RepTargetName[slot], Rep_StaffOnline());
		Rep_AppendThread(slot, g_RepJson, sizeof g_RepJson, 3700);
		strcat(g_RepJson, ",", sizeof g_RepJson);
	}
	Admin_Clean(msg, safe, sizeof safe);
	format(part, sizeof part, "\"ok\":%d,\"msg\":\"%s\"}", ok, safe);
	strcat(g_RepJson, part, sizeof g_RepJson);
	return ShowPlayerDialog(playerid, dialogid, DIALOG_STYLE_MSGBOX, "@report", g_RepJson, "OK", "");
}

stock Rep_SendAdmin(staffid, ok, const msg[])
{
	new part[200], safe[150], listed = 0, now = gettime();
	format(g_RepJson, sizeof g_RepJson, "{\"reports\":[");
	for (new s = 0; s < REP_SLOTS && listed < REP_LIST_MAX; s++)
	{
		new p = g_RepOwner[s];
		if (p == INVALID_PLAYER_ID) continue;
		new pname[MAX_PLAYER_NAME + 1];
		GetPlayerName(p, pname, sizeof pname);
		format(part, sizeof part, "%s{\"id\":%d,\"num\":%d,\"n\":\"%s\",\"c\":%d,\"st\":%d,\"by\":\"%s\",\"u\":%d,\"m\":%d,\"tg\":\"%s\"}",
			listed ? (",") : (""), p, g_RepNum[s], pname, g_RepCat[s], g_RepState[s], g_RepStaffName[s], g_RepUnread[s],
			(now - g_RepCreated[s]) / 60, g_RepTargetName[s]);
		if (strlen(g_RepJson) + strlen(part) > 1700) break;
		strcat(g_RepJson, part, sizeof g_RepJson);
		listed++;
	}
	new view = g_RepView[staffid];
	if (view != -1 && (view < 0 || view >= MAX_PLAYERS || !IsPlayerConnected(view) || g_RepSlot[view] == -1)) { view = -1; g_RepView[staffid] = -1; }
	format(part, sizeof part, "],\"view\":%d", view);
	strcat(g_RepJson, part, sizeof g_RepJson);
	if (view != -1)
	{
		new slot = g_RepSlot[view], pname[MAX_PLAYER_NAME + 1];
		GetPlayerName(view, pname, sizeof pname);
		format(part, sizeof part, ",\"thread\":{\"id\":%d,\"num\":%d,\"n\":\"%s\",\"c\":%d,\"st\":%d,\"by\":\"%s\",\"tg\":\"%s\",",
			view, g_RepNum[slot], pname, g_RepCat[slot], g_RepState[slot], g_RepStaffName[slot], g_RepTargetName[slot]);
		strcat(g_RepJson, part, sizeof g_RepJson);
		Rep_AppendThread(slot, g_RepJson, sizeof g_RepJson, 3700);
		strcat(g_RepJson, "}", sizeof g_RepJson);
	}
	Admin_Clean(msg, safe, sizeof safe);
	format(part, sizeof part, ",\"ok\":%d,\"msg\":\"%s\"}", ok, safe);
	strcat(g_RepJson, part, sizeof g_RepJson);
	return ShowPlayerDialog(staffid, REP_DIALOG_ADMIN, DIALOG_STYLE_MSGBOX, "@reports", g_RepJson, "OK", "");
}

// Met a jour tous les panneaux admin ouverts
stock Rep_PushAdmins()
{
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i) && g_AdminOpen[i] && Admin_Level(i) >= ADMIN_LVL_ADMIN) Rep_SendAdmin(i, 1, "");
	}
	return 1;
}

// Previent le staff (tout le staff, ou seulement celui qui gere le report)
stock Rep_NotifyStaff(slot, const title[], const text[], onlyHandler)
{
	new line[180];
	format(line, sizeof line, "[REPORT #%d] %s", g_RepNum[slot], text);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (!IsPlayerConnected(i) || Admin_Level(i) < ADMIN_LVL_ADMIN) continue;
		if (onlyHandler && g_RepState[slot] == 2 && g_RepStaff[slot] != i) continue;
		SendClientMessage(i, REP_COL, line);
		if (!g_AdminOpen[i]) Note_Send(i, "admin", title, text);
	}
	return 1;
}

// Libere le report d'un joueur (ferme, annule, deconnexion)
stock Rep_Free(playerid)
{
	new slot = g_RepSlot[playerid];
	if (slot == -1) return 0;
	g_RepOwner[slot] = INVALID_PLAYER_ID;
	g_RepStaff[slot] = INVALID_PLAYER_ID;
	g_RepStaffName[slot][0] = 0;
	g_RepTargetName[slot][0] = 0;
	g_RepMsgN[slot] = 0;
	g_RepUnread[slot] = 0;
	g_RepState[slot] = 0;
	g_RepSlot[playerid] = -1;
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (g_RepView[i] == playerid) g_RepView[i] = -1;
	}
	return 1;
}

stock Rep_Open(playerid)
{
	if (!g_AuthLogged[playerid]) return 0;
	g_RepPage[playerid] = 1;
	return Rep_SendPlayer(playerid, REP_DIALOG_OPEN, 1, "");
}

// Message pour le joueur : en direct sur sa page, sinon notification + chat
stock Rep_TellPlayer(playerid, const title[], const text[])
{
	if (g_RepPage[playerid]) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 1, "");
	new line[180];
	format(line, sizeof line, "[SUPPORT] %s (menu > casque pour repondre)", text);
	SendClientMessage(playerid, REP_COL, line);
	return Note_Send(playerid, "admin", title, text);
}

// /repact ... (page du joueur)
stock Rep_Action(playerid, const params[])
{
	if (!g_AuthLogged[playerid]) return 0;
	new idx = 0, action[12], name[MAX_PLAYER_NAME + 1], text[REP_TEXT + 4], line[180], now = gettime();
	Bank_NextToken(params, idx, action, sizeof action);
	GetPlayerName(playerid, name, sizeof name);

	if (!strcmp(action, "open", true)) return Rep_Open(playerid);
	if (!strcmp(action, "hide", true)) { g_RepPage[playerid] = 0; return 1; }

	if (!strcmp(action, "new", true))
	{
		new ctok[8], ttok[8];
		Bank_NextToken(params, idx, ctok, sizeof ctok);
		Bank_NextToken(params, idx, ttok, sizeof ttok);
		while (params[idx] == ' ') idx++;
		Admin_Clean(params[idx], text, sizeof text);
		new cat = strval(ctok), target = strval(ttok);
		if (cat < 0 || cat >= REP_CATS) cat = REP_CATS - 1;
		if (g_RepSlot[playerid] != -1) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Tu as deja un report en cours.");
		if (strlen(text) < 3) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Explique ton probleme en quelques mots.");
		if (g_RepLastNew[playerid] && now - g_RepLastNew[playerid] < REP_NEW_COOLDOWN) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Patiente un peu avant d'ouvrir un nouveau report.");
		if (cat == 2 && (target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target) || target == playerid))
			return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Indique l'ID du joueur a signaler (il doit etre connecte).");
		new slot = -1;
		for (new s = 0; s < REP_SLOTS; s++)
		{
			if (g_RepOwner[s] == INVALID_PLAYER_ID) { slot = s; break; }
		}
		if (slot == -1) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Trop de reports en attente, reessaie dans quelques minutes.");

		g_RepCounter++;
		g_RepOwner[slot] = playerid;
		g_RepSlot[playerid] = slot;
		g_RepNum[slot] = g_RepCounter;
		g_RepCat[slot] = cat;
		g_RepState[slot] = 1;
		g_RepStaff[slot] = INVALID_PLAYER_ID;
		g_RepStaffName[slot][0] = 0;
		g_RepTargetName[slot][0] = 0;
		if (cat == 2) GetPlayerName(target, g_RepTargetName[slot], MAX_PLAYER_NAME + 1);
		g_RepCreated[slot] = now;
		g_RepUnread[slot] = 1;
		g_RepMsgN[slot] = 0;
		g_RepLastNew[playerid] = now;
		g_RepLastMsg[playerid] = now;
		Rep_AddMsg(slot, 0, name, text);

		new cname[16];
		Rep_CatName(cat, cname, sizeof cname);
		if (cat == 2) format(line, sizeof line, "%s (%d) signale %s : %s", name, playerid, g_RepTargetName[slot], text);
		else format(line, sizeof line, "%s (%d) - %s : %s", name, playerid, cname, text);
		Rep_NotifyStaff(slot, "Nouveau report", line, 0);
		printf("[REPORT #%d] %s", g_RepNum[slot], line);
		Rep_PushAdmins();
		if (Rep_StaffOnline() == 0) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 1, "Report envoyé. Aucun membre du staff en ligne pour le moment : il sera traité dès que possible.");
		return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 1, "Report envoyé au staff. Reste sur cette page ou attends la notification.");
	}

	new slot = g_RepSlot[playerid];
	if (!strcmp(action, "msg", true))
	{
		while (params[idx] == ' ') idx++;
		Admin_Clean(params[idx], text, sizeof text);
		if (slot == -1) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Aucun report en cours.");
		if (!text[0]) return 1;
		if (now - g_RepLastMsg[playerid] < REP_MSG_COOLDOWN) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Doucement, un message a la fois.");
		g_RepLastMsg[playerid] = now;
		Rep_AddMsg(slot, 0, name, text);
		g_RepUnread[slot]++;
		format(line, sizeof line, "%s (%d) : %s", name, playerid, text);
		Rep_NotifyStaff(slot, "Message d'un joueur", line, 1);
		Rep_PushAdmins();
		return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 1, "");
	}
	if (!strcmp(action, "cancel", true))
	{
		if (slot == -1) return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 0, "Aucun report en cours.");
		format(line, sizeof line, "%s (%d) a ferme son report.", name, playerid);
		Rep_NotifyStaff(slot, "Report ferme", line, 1);
		Rep_Free(playerid);
		Rep_PushAdmins();
		return Rep_SendPlayer(playerid, REP_DIALOG_UPDATE, 1, "Report fermé. Merci !");
	}
	return 1;
}

// /adminact rep... (panneau admin) ; retourne 1 si l'action a ete traitee
stock Rep_AdminAction(playerid, const action[], const params[])
{
	if (strcmp(action, "rep", true, 3)) return 0;
	if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 1;
	new idx = 0, tid[12], text[REP_TEXT + 4], name[MAX_PLAYER_NAME + 1], tname[MAX_PLAYER_NAME + 1], line[180];
	Bank_NextToken(params, idx, tid, sizeof tid);
	while (params[idx] == ' ') idx++;
	Admin_Clean(params[idx], text, sizeof text);
	GetPlayerName(playerid, name, sizeof name);

	if (!strcmp(action, "replist", true)) return Rep_SendAdmin(playerid, 1, "");

	new target = Admin_Target(tid);
	if (target == INVALID_PLAYER_ID || g_RepSlot[target] == -1)
	{
		if (g_RepView[playerid] == target) g_RepView[playerid] = -1;
		return Rep_SendAdmin(playerid, 0, "Ce report n'existe plus.");
	}
	new slot = g_RepSlot[target];
	GetPlayerName(target, tname, sizeof tname);

	if (!strcmp(action, "repview", true))
	{
		g_RepView[playerid] = target;
		g_RepUnread[slot] = 0;
		Rep_PushAdmins();
		return 1;
	}
	if (!strcmp(action, "repclaim", true))
	{
		if (g_RepState[slot] == 2 && g_RepStaff[slot] == playerid) return Rep_SendAdmin(playerid, 1, "Tu geres deja ce report.");
		g_RepState[slot] = 2;
		g_RepStaff[slot] = playerid;
		format(g_RepStaffName[slot], MAX_PLAYER_NAME + 1, "%s", name);
		g_RepView[playerid] = target;
		g_RepUnread[slot] = 0;
		format(line, sizeof line, "%s prend en charge ton report.", name);
		Rep_AddMsg(slot, 2, "Support", line);
		Rep_TellPlayer(target, "Support", line);
		format(line, sizeof line, "%s prend en charge le report de %s.", name, tname);
		Rep_NotifyStaff(slot, "Report pris en charge", line, 0);
		Rep_PushAdmins();
		return 1;
	}
	if (!strcmp(action, "repreply", true))
	{
		if (!text[0]) return Rep_SendAdmin(playerid, 0, "Ecris un message.");
		if (g_RepState[slot] != 2 || g_RepStaff[slot] != playerid)
		{
			// repondre = prendre en charge
			g_RepState[slot] = 2;
			g_RepStaff[slot] = playerid;
			format(g_RepStaffName[slot], MAX_PLAYER_NAME + 1, "%s", name);
		}
		g_RepView[playerid] = target;
		g_RepUnread[slot] = 0;
		Rep_AddMsg(slot, 1, name, text);
		format(line, sizeof line, "%s : %s", name, text);
		Rep_TellPlayer(target, "Réponse du staff", line);
		printf("[REPORT #%d] %s -> %s : %s", g_RepNum[slot], name, tname, text);
		Rep_PushAdmins();
		return 1;
	}
	if (!strcmp(action, "repclose", true))
	{
		format(line, sizeof line, "Ton report #%d a été fermé par %s. Merci !", g_RepNum[slot], name);
		new num = g_RepNum[slot];
		Rep_Free(target);
		if (g_RepPage[target]) Rep_SendPlayer(target, REP_DIALOG_UPDATE, 1, line);
		else Rep_TellPlayer(target, "Support", line);
		format(line, sizeof line, "%s a ferme le report #%d de %s.", name, num, tname);
		for (new i = 0; i < MAX_PLAYERS; i++)
		{
			if (IsPlayerConnected(i) && Admin_Level(i) >= ADMIN_LVL_ADMIN) SendClientMessage(i, REP_COL, line);
		}
		Rep_PushAdmins();
		return 1;
	}
	return Rep_SendAdmin(playerid, 0, "Action inconnue.");
}

stock Rep_OnConnect(playerid)
{
	g_RepSlot[playerid] = -1;
	g_RepPage[playerid] = 0;
	g_RepView[playerid] = -1;
	g_RepLastMsg[playerid] = 0;
	g_RepLastNew[playerid] = 0;
	return 1;
}

stock Rep_OnDisconnect(playerid)
{
	new slot = g_RepSlot[playerid], line[128], name[MAX_PLAYER_NAME + 1];
	if (slot != -1)
	{
		GetPlayerName(playerid, name, sizeof name);
		format(line, sizeof line, "%s s'est deconnecte : report ferme.", name);
		Rep_NotifyStaff(slot, "Report ferme", line, 1);
		Rep_Free(playerid);
	}
	// le staff qui part rend ses reports
	for (new s = 0; s < REP_SLOTS; s++)
	{
		if (g_RepOwner[s] != INVALID_PLAYER_ID && g_RepStaff[s] == playerid)
		{
			g_RepStaff[s] = INVALID_PLAYER_ID;
			g_RepStaffName[s][0] = 0;
			g_RepState[s] = 1;
			Rep_AddMsg(s, 2, "Support", "Le membre du staff s'est deconnecte, ton report repasse en attente.");
			if (IsPlayerConnected(g_RepOwner[s]) && g_RepPage[g_RepOwner[s]]) Rep_SendPlayer(g_RepOwner[s], REP_DIALOG_UPDATE, 1, "");
		}
	}
	g_RepPage[playerid] = 0;
	g_RepView[playerid] = -1;
	Rep_PushAdmins();
	return 1;
}

stock Rep_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/repact ", true, 8))
	{
		Rep_Action(playerid, cmdtext[8]);
		return 1;
	}
	if (!strcmp(cmdtext, "/report", true) || !strcmp(cmdtext, "/support", true))
	{
		Rep_Open(playerid);
		return 1;
	}
	if (!strcmp(cmdtext, "/reports", true))
	{
		if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 0;
		new line[160], pname[MAX_PLAYER_NAME + 1], cname[16], n = 0;
		SendClientMessage(playerid, REP_COL, "Reports ouverts (panneau admin > onglet Reports pour repondre) :");
		for (new s = 0; s < REP_SLOTS; s++)
		{
			if (g_RepOwner[s] == INVALID_PLAYER_ID) continue;
			GetPlayerName(g_RepOwner[s], pname, sizeof pname);
			Rep_CatName(g_RepCat[s], cname, sizeof cname);
			new who[MAX_PLAYER_NAME + 1];
			if (g_RepState[s] == 2) format(who, sizeof who, "%s", g_RepStaffName[s]);
			else format(who, sizeof who, "en attente");
			format(line, sizeof line, "  #%d %s (%d) - %s - %s", g_RepNum[s], pname, g_RepOwner[s], cname, who);
			SendClientMessage(playerid, 0xFFFFFFFF, line);
			n++;
		}
		if (!n) SendClientMessage(playerid, 0xFFFFFFFF, "  Aucun report ouvert.");
		return 1;
	}
	return 0;
}

// ============================================================
//  OBJECTIFS DE MISSION (panneau en haut a droite du HUD)
// ------------------------------------------------------------
//  serveur -> client : ShowPlayerDialog(9650, "@obj", JSON)
//     {"show":1,"t":"Livreur","s":"Tournee 3 - Niveau 1","l":[["Monte dans le camion",2],["Livre les colis 1/4",1],["Retourne au depot",0]]}
//     {"show":0}
//  etat d'une ligne : 0 a faire, 1 en cours, 2 terminee
//  Utilisation (n'importe quel module) :
//     Obj_Begin("Titre", "Sous-titre"); Obj_Line("Etape 1", 2); Obj_Line("Etape 2", 1); Obj_Send(playerid);
//     Obj_Hide(playerid);
//  Branche sur les 5 metiers (EMPLOIS) : mis a jour a chaque etape.
// ============================================================

#define OBJ_DIALOG            9650

new g_ObjJson[900];
new g_ObjN;
new g_ObjShown[MAX_PLAYERS];

stock Obj_Begin(const title[], const sub[])
{
	new t[48], s[64];
	Admin_Clean(title, t, sizeof t);
	Admin_Clean(sub, s, sizeof s);
	format(g_ObjJson, sizeof g_ObjJson, "{\"show\":1,\"t\":\"%s\",\"s\":\"%s\",\"l\":[", t, s);
	g_ObjN = 0;
	return 1;
}

stock Obj_Line(const text[], st)
{
	new part[96], t[64];
	if (g_ObjN >= 8) return 0;
	Admin_Clean(text, t, sizeof t);
	format(part, sizeof part, "%s[\"%s\",%d]", g_ObjN ? (",") : (""), t, st);
	strcat(g_ObjJson, part, sizeof g_ObjJson);
	g_ObjN++;
	return 1;
}

stock Obj_Send(playerid)
{
	strcat(g_ObjJson, "]}", sizeof g_ObjJson);
	g_ObjShown[playerid] = 1;
	return ShowPlayerDialog(playerid, OBJ_DIALOG, DIALOG_STYLE_MSGBOX, "@obj", g_ObjJson, "OK", "");
}

stock Obj_Hide(playerid)
{
	if (!g_ObjShown[playerid] || !IsPlayerConnected(playerid)) return 0;
	g_ObjShown[playerid] = 0;
	return ShowPlayerDialog(playerid, OBJ_DIALOG, DIALOG_STYLE_MSGBOX, "@obj", "{\"show\":0}", "OK", "");
}

// Objectifs du metier en cours (appele a chaque etape, en montant / descendant du vehicule)
stock Job_SendObjectives(playerid)
{
	if (!g_JobOn[playerid]) return Obj_Hide(playerid);
	new job = g_JobOf[playerid];
	if (!Job_Valid(job)) return 0;
	new step = g_JobStep[playerid];
	new curKind = g_JobSteps[g_JobFirst[job] + step][jsKind];
	new nCut = 0, nDrop = 0, nStop = 0, dCut = 0, dDrop = 0, dStop = 0;
	for (new i = 0; i < g_JobNum[job]; i++)
	{
		new k = g_JobSteps[g_JobFirst[job] + i][jsKind];
		if (k == JK_CUT) { nCut++; if (i < step) dCut++; }
		else if (k == JK_DROP) { nDrop++; if (i < step) dDrop++; }
		else if (k == JK_STOP) { nStop++; if (i < step) dStop++; }
	}
	new sub[64], line[64];
	format(sub, sizeof sub, "Tournée %d · Niveau %d · +%d FCFA", g_JobRoutes[playerid] + 1, Job_Level(g_JobRoutes[playerid]), g_JobShift[playerid]);
	Obj_Begin(g_Jobs[job][jbName], sub);

	if (job == JOB_LUMBER)
	{
		format(line, sizeof line, "Coupe un arbre %d/%d", dCut, nCut);
		Obj_Line(line, (dCut >= nCut) ? 2 : ((curKind == JK_CUT) ? 1 : 0));
		format(line, sizeof line, "Dépose le bois à la scie %d/%d", dDrop, nDrop);
		Obj_Line(line, (dDrop >= nDrop) ? 2 : ((curKind == JK_DROP) ? 1 : 0));
		return Obj_Send(playerid);
	}

	new veh[32], stopTxt[32], back[32];
	switch (job)
	{
		case JOB_DELIVERY: { format(veh, sizeof veh, "ton camion de livraison"); format(stopTxt, sizeof stopTxt, "Livre les colis"); format(back, sizeof back, "Retourne au dépôt"); }
		case JOB_BUS:      { format(veh, sizeof veh, "ton bus"); format(stopTxt, sizeof stopTxt, "Dessers les arrêts"); format(back, sizeof back, "Retourne au terminus"); }
		case JOB_GARBAGE:  { format(veh, sizeof veh, "le camion-poubelle"); format(stopTxt, sizeof stopTxt, "Ramasse les poubelles"); format(back, sizeof back, "Va à la décharge"); }
		default:           { format(veh, sizeof veh, "ton scooter"); format(stopTxt, sizeof stopTxt, "Livre les pizzas"); format(back, sizeof back, "Retourne à la pizzeria"); }
	}
	new inVeh = (g_JobVeh[playerid] != INVALID_VEHICLE_ID && IsPlayerInVehicle(playerid, g_JobVeh[playerid])) ? 1 : 0;
	format(line, sizeof line, "Monte dans %s", veh);
	Obj_Line(line, inVeh ? 2 : 1);
	format(line, sizeof line, "%s %d/%d", stopTxt, dStop, nStop);
	Obj_Line(line, (dStop >= nStop) ? 2 : ((inVeh && curKind == JK_STOP) ? 1 : 0));
	Obj_Line(back, (inVeh && curKind == JK_DRIVE) ? 1 : 0);
	return Obj_Send(playerid);
}

stock Obj_OnConnect(playerid)
{
	g_ObjShown[playerid] = 0;
	return 1;
}

// Monter / descendre du vehicule de service : l'etape "Monte dans..." change
stock Obj_OnStateChange(playerid, newstate, oldstate)
{
	if (!g_JobOn[playerid]) return 0;
	if (newstate == PLAYER_STATE_DRIVER || oldstate == PLAYER_STATE_DRIVER || newstate == PLAYER_STATE_PASSENGER || oldstate == PLAYER_STATE_PASSENGER)
		Job_SendObjectives(playerid);
	return 1;
}

// ============================================================
//  STAFF : /makeadmin, /admins, /a (chat staff), muet, observation
// ------------------------------------------------------------
//  /makeadmin <id> <0-3>  0 joueur, 1 Admin, 2 Rcon, 3 Developpeur
//     autorise : proprietaire (ADMIN_OWNER_NAME), connecte en RCON (/rcon login),
//                ou Developpeur (niveaux 0 a 2 seulement)
//  /admins                staff connecte
//  /a <texte>             chat reserve au staff
// ============================================================

// Chat du staff : en jeu (/a) et dans le panneau admin (onglet Staff)
stock Staff_Chat(playerid, const text[])
{
	new line[160], clean[112], name[MAX_PLAYER_NAME + 1], h, mi, sec;
	GetPlayerName(playerid, name, sizeof name);
	gettime(h, mi, sec);
	format(line, sizeof line, "[STAFF] %s : %s", name, text);
	Fx_StaffMsg(line);
	format(line, sizeof line, "%02d:%02d %s : %s", h, mi, name, text);
	Admin_Clean(line, clean, sizeof clean);
	if (g_StaffChatN < STAFF_CHAT_LINES) format(g_StaffChat[g_StaffChatN++], 112, "%s", clean);
	else
	{
		for (new i = 1; i < STAFF_CHAT_LINES; i++) format(g_StaffChat[i - 1], 112, "%s", g_StaffChat[i]);
		format(g_StaffChat[STAFF_CHAT_LINES - 1], 112, "%s", clean);
	}
	// mise a jour en direct des panneaux admin ouverts
	new json[1400];
	json = "{\"chat\":[";
	Staff_AppendChat(json, sizeof json, sizeof json - 4);
	strcat(json, "]}", sizeof json);
	for (new i = 0; i < MAX_PLAYERS; i++)
	{
		if (IsPlayerConnected(i) && g_AdminOpen[i] && Admin_Level(i) >= ADMIN_LVL_ADMIN)
			ShowPlayerDialog(i, ADMIN_DIALOG_UPDATE, DIALOG_STYLE_MSGBOX, "@admin", json, "OK", "");
	}
	return 1;
}

stock Staff_AppendChat(out[], size, limit)
{
	new part[120];
	for (new i = 0; i < g_StaffChatN; i++)
	{
		format(part, sizeof part, "%s\"%s\"", i ? (",") : (""), g_StaffChat[i]);
		if (strlen(out) + strlen(part) > limit) break;
		strcat(out, part, size);
	}
	return 1;
}

stock Staff_SetLevel(playerid, target, newLevel, msg[], msgsize)
{
	new rcon = IsPlayerAdmin(playerid), owner = Admin_IsOwner(playerid), lvl = Admin_Level(playerid);
	if (!rcon && !owner && lvl < ADMIN_LVL_DEV) { format(msg, msgsize, "Reserve au proprietaire, aux Developpeurs ou a la RCON."); return 0; }
	if (target < 0 || target >= MAX_PLAYERS || !IsPlayerConnected(target)) { format(msg, msgsize, "Joueur introuvable."); return 0; }
	if (newLevel < 0 || newLevel > ADMIN_LVL_DEV) { format(msg, msgsize, "Niveau : 0 joueur, 1 Admin, 2 Rcon, 3 Developpeur."); return 0; }
	if (Admin_IsOwner(target)) { format(msg, msgsize, "Ce joueur est intouchable."); return 0; }
	if (!g_AuthLogged[target]) { format(msg, msgsize, "Ce joueur n'est pas encore connecte a son compte."); return 0; }
	if (!rcon && !owner && (newLevel == ADMIN_LVL_DEV || Admin_Level(target) == ADMIN_LVL_DEV)) { format(msg, msgsize, "Seul le proprietaire (ou la RCON) gere les Developpeurs."); return 0; }
	if (g_AdminDB == DB:0) { format(msg, msgsize, "Base admin indisponible."); return 0; }

	new tname[MAX_PLAYER_NAME + 1], q[128], role[16], line[96];
	GetPlayerName(target, tname, sizeof tname);
	if (newLevel == 0) format(q, sizeof q, "DELETE FROM admins WHERE name = '%s'", tname);
	else format(q, sizeof q, "INSERT OR REPLACE INTO admins (name, level) VALUES ('%s', %d)", tname, newLevel);
	db_free_result(db_query(g_AdminDB, q));
	g_AdminLoaded[target] = 1;
	g_AdminLevel[target] = newLevel;
	Admin_RoleName(newLevel, role, sizeof role);
	format(line, sizeof line, "Ton role staff est maintenant : %s.", role);
	SendClientMessage(target, ADMIN_COL_OK, line);
	format(msg, msgsize, "%s : role %s.", tname, role);
	return 1;
}

stock Staff_OnSpawn(playerid)
{
	if (g_AdmSpec[playerid] == 2)
	{
		g_AdmSpec[playerid] = 0;
		SetPlayerInterior(playerid, g_AdmSpecInt[playerid]);
		SetPlayerVirtualWorld(playerid, g_AdmSpecWorld[playerid]);
		SetPlayerPos(playerid, g_AdmSpecPos[playerid][0], g_AdmSpecPos[playerid][1], g_AdmSpecPos[playerid][2]);
	}
	return 1;
}

stock Staff_OnConnect(playerid)
{
	g_AdmMuted[playerid] = 0;
	g_AdmWarns[playerid] = 0;
	g_AdmSpec[playerid] = 0;
	return 1;
}

// Retourne 0 si le joueur est muet (le message est bloque)
stock Staff_OnText(playerid)
{
	if (g_AdmMuted[playerid])
	{
		SendClientMessage(playerid, ADMIN_COL_ERR, "Tu es muet : le staff t'a retire la parole.");
		return 0;
	}
	return 1;
}

stock Staff_OnCommand(playerid, const cmdtext[])
{
	if (!strcmp(cmdtext, "/makeadmin", true, 10) || !strcmp(cmdtext, "/setadmin", true, 9))
	{
		new idx = (cmdtext[4] == 'e' && cmdtext[5] == 'a') ? 10 : 9;   // /makeadmin ou /setadmin
		if (!strcmp(cmdtext, "/setadmin", true, 9)) idx = 9; else idx = 10;
		new tok[12], tok2[8], msg[128];
		Bank_NextToken(cmdtext, idx, tok, sizeof tok);
		Bank_NextToken(cmdtext, idx, tok2, sizeof tok2);
		if (!tok[0] || !tok2[0]) { SendClientMessage(playerid, ADMIN_COL_INFO, "Usage : /makeadmin <id> <0 joueur | 1 Admin | 2 Rcon | 3 Developpeur>"); return 1; }
		new ok = Staff_SetLevel(playerid, strval(tok), strval(tok2), msg, sizeof msg);
		SendClientMessage(playerid, ok ? ADMIN_COL_OK : ADMIN_COL_ERR, msg);
		if (ok)
		{
			new name[MAX_PLAYER_NAME + 1];
			GetPlayerName(playerid, name, sizeof name);
			printf("[ADMIN] %s : makeadmin %s %s", name, tok, tok2);
		}
		return 1;
	}
	if (!strcmp(cmdtext, "/admins", true))
	{
		new line[96], name[MAX_PLAYER_NAME + 1], role[16], n = 0;
		SendClientMessage(playerid, ADMIN_COL_INFO, "Staff connecte :");
		for (new i = 0; i < MAX_PLAYERS; i++)
		{
			if (!IsPlayerConnected(i) || Admin_Level(i) < ADMIN_LVL_ADMIN) continue;
			GetPlayerName(i, name, sizeof name);
			Admin_RoleName(Admin_Level(i), role, sizeof role);
			format(line, sizeof line, "  %s (%d) - %s", name, i, role);
			SendClientMessage(playerid, 0xFFFFFFFF, line);
			n++;
		}
		if (!n) SendClientMessage(playerid, 0xFFFFFFFF, "  Aucun membre du staff en ligne.");
		return 1;
	}
	if (!strcmp(cmdtext, "/a ", true, 3))
	{
		if (Admin_Level(playerid) < ADMIN_LVL_ADMIN) return 0;
		new idx = 3;
		while (cmdtext[idx] == ' ') idx++;
		if (!cmdtext[idx]) return 1;
		Staff_Chat(playerid, cmdtext[idx]);
		return 1;
	}
	return 0;
}

main()
{
	print("\n----------------------------------");
	print(" Basic freeroam gamemode by meagusp.");
	print(" You can use this script by copied into your own gamemode.");
	print("----------------------------------\n");
}

public OnGameModeInit()
{
	SetGameModeText("BasicGM v1.0a");
	AddPlayerClass(0, 1958.3783, 1343.1572, 15.3746, 269.1425, 0, 0, 0, 0, 0, 0);
	Auth_OnInit();
	Admin_OnInit();
	Inv_OnInit();
	Cloth_OnInit();
	Locker_OnInit();
	Pol_OnInit();
	FacX_OnInit();
	Bank_OnInit();
	Veh_OnInit();
	Interact_OnInit();
	Shop_OnInit();
	Job_OnInit();
	MapObj_OnInit();
	Ui_OnInit();
	Gov_OnInit();
	return 1;
}

public OnGameModeExit()
{
	Job_OnExit();
	Pol_OnExit();
	Locker_OnExit();
	Cloth_OnExit();
	Bank_OnExit();
	Inv_OnExit();
	Admin_OnExit();
	Auth_OnExit();
	return 1;
}

public OnPlayerRequestClass(playerid, classid)
{
	Auth_OnRequestClass(playerid);
	SetPlayerPos(playerid, 1958.3783, 1343.1572, 15.3746);
	SetPlayerCameraPos(playerid, 1958.3783, 1343.1572, 15.3746);
	SetPlayerCameraLookAt(playerid, 1958.3783, 1343.1572, 15.3746);
	return 1;
}

public OnPlayerConnect(playerid)
{
	Auth_OnConnect(playerid);
	Admin_OnConnect(playerid);
	Inv_OnPlayerReset(playerid);
	Cloth_OnConnect(playerid);
	Locker_OnConnect(playerid);
	FacX_OnConnect(playerid);
	Pol_OnConnect(playerid);
	Bank_OnConnect(playerid);
	Veh_OnConnect(playerid);
	Interact_OnConnect(playerid);
	Shop_OnConnect(playerid);
	Job_OnConnect(playerid);
	MapObj_OnConnect(playerid);
	Ui_OnConnect(playerid);
	Staff_OnConnect(playerid);
	Rep_OnConnect(playerid);
	Obj_OnConnect(playerid);
	return 1;
}

public OnPlayerDisconnect(playerid, reason)
{
	Rep_OnDisconnect(playerid);
	Job_OnDisconnect(playerid);
	Shop_OnConnect(playerid);
	Bank_OnDisconnect(playerid);
	Pol_OnDisconnect(playerid);
	FacX_OnDisconnect(playerid);
	Locker_OnDisconnect(playerid);
	Cloth_OnDisconnect(playerid);
	Admin_OnDisconnect(playerid);
	Auth_OnDisconnect(playerid);
	Inv_OnPlayerReset(playerid);
	Veh_OnDisconnect(playerid);
	return 1;
}

public OnPlayerSpawn(playerid)
{
	Bank_OnSpawn(playerid);
	Cloth_OnSpawn(playerid);
	Admin_OnSpawn(playerid);
	Pol_OnSpawn(playerid);
	Job_OnSpawn(playerid);
	Map_OnSpawn(playerid);
	Staff_OnSpawn(playerid);
	return 1;
}

public OnPlayerDeath(playerid, killerid, reason)
{
	Bank_OnDeath(playerid);
	Pol_OnDeath(playerid);
	Shop_Close(playerid, true);
	Ui_Close(playerid, true);
	Job_OnDeath(playerid);
	return 1;
}

public OnVehicleSpawn(vehicleid)
{
	return 1;
}

public OnVehicleDeath(vehicleid, killerid)
{
	Veh_OnDeath(vehicleid);
	Job_OnVehicleDeath(vehicleid);
	return 1;
}

public OnPlayerText(playerid, text[])
{
	if (!g_AuthLogged[playerid]) return 0;
	if (!Staff_OnText(playerid)) return 0;
	return 1;
}

public OnPlayerCommandText(playerid, cmdtext[])
{
	if (Auth_OnCommand(playerid, cmdtext)) return 1;
	if (Inv_OnCommand(playerid, cmdtext)) return 1;
	if (Cloth_OnCommand(playerid, cmdtext)) return 1;
	if (Admin_OnCommand(playerid, cmdtext)) return 1;
	if (Locker_OnCommand(playerid, cmdtext)) return 1;
	if (FacX_OnCommand(playerid, cmdtext)) return 1;
	if (Pol_OnCommand(playerid, cmdtext)) return 1;
	if (Interact_OnCommand(playerid, cmdtext)) return 1;
	if (Bank_OnCommand(playerid, cmdtext)) return 1;
	if (Veh_OnCommand(playerid, cmdtext)) return 1;
	if (Shop_OnCommand(playerid, cmdtext)) return 1;
	if (Job_OnCommand(playerid, cmdtext)) return 1;
	if (Map_OnCommand(playerid, cmdtext)) return 1;
	if (MapObj_OnCommand(playerid, cmdtext)) return 1;
	if (Aide_OnCommand(playerid, cmdtext)) return 1;
	if (Ui_OnCommand(playerid, cmdtext)) return 1;
	if (Gov_OnCommand(playerid, cmdtext)) return 1;
	if (Staff_OnCommand(playerid, cmdtext)) return 1;
	if (Rep_OnCommand(playerid, cmdtext)) return 1;

	if (strcmp("/mycommand", cmdtext, true, 10) == 0)
	{
		// Do something here
		return 1;
	}
	return 0;
}

public OnPlayerEnterVehicle(playerid, vehicleid, ispassenger)
{
	Pol_OnEnterVehicle(playerid);
	return 1;
}

public OnPlayerExitVehicle(playerid, vehicleid)
{
	return 1;
}

public OnPlayerStateChange(playerid, newstate, oldstate)
{
	Job_OnStateChange(playerid, newstate);
	Obj_OnStateChange(playerid, newstate, oldstate);
	return 1;
}

public OnPlayerEnterCheckpoint(playerid)
{
	Job_OnCheckpoint(playerid);
	return 1;
}

public OnPlayerLeaveCheckpoint(playerid)
{
	return 1;
}

public OnPlayerEnterRaceCheckpoint(playerid)
{
	return 1;
}

public OnPlayerLeaveRaceCheckpoint(playerid)
{
	return 1;
}

public OnRconCommand(cmd[])
{
	return 1;
}

public OnPlayerRequestSpawn(playerid)
{
	if (!g_AuthLogged[playerid])
	{
		Auth_Open(playerid);
		return 0;
	}
	return 1;
}

public OnObjectMoved(objectid)
{
	return 1;
}

public OnPlayerObjectMoved(playerid, objectid)
{
	return 1;
}

public OnPlayerPickUpPickup(playerid, pickupid)
{
	Bank_OnPickup(playerid, pickupid);
	return 1;
}

public OnVehicleMod(playerid, vehicleid, componentid)
{
	return 1;
}

public OnVehiclePaintjob(playerid, vehicleid, paintjobid)
{
	return 1;
}

public OnVehicleRespray(playerid, vehicleid, color1, color2)
{
	return 1;
}

public OnPlayerSelectedMenuRow(playerid, row)
{
	return 1;
}

public OnPlayerExitedMenu(playerid)
{
	return 1;
}

public OnPlayerInteriorChange(playerid, newinteriorid, oldinteriorid)
{
	return 1;
}

public OnPlayerKeyStateChange(playerid, newkeys, oldkeys)
{
	Bank_OnKey(playerid, newkeys, oldkeys);
	return 1;
}

public OnRconLoginAttempt(ip[], password[], success)
{
	return 1;
}

public OnPlayerUpdate(playerid)
{
	return 1;
}

public OnPlayerStreamIn(playerid, forplayerid)
{
	return 1;
}

public OnPlayerStreamOut(playerid, forplayerid)
{
	return 1;
}

public OnVehicleStreamIn(vehicleid, forplayerid)
{
	return 1;
}

public OnVehicleStreamOut(vehicleid, forplayerid)
{
	return 1;
}

public OnDialogResponse(playerid, dialogid, response, listitem, inputtext[])
{
	if (Aide_OnDialog(playerid, dialogid, response, listitem)) return 1;
	if (Ui_OnDialog(playerid, dialogid, response, inputtext)) return 1;
	if (Gov_OnDialog(playerid, dialogid, response, listitem)) return 1;
	if (FacX_OnDialog(playerid, dialogid, response)) return 1;
	return 1;
}

public OnPlayerClickPlayer(playerid, clickedplayerid, source)
{
	return 1;
}
