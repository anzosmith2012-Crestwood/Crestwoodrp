#pragma once

#include <list>
#include <mutex>
#include <vector>
#include <string>
#include <jni.h>

/*
	[Crestwood] Clavier de jeu NATIF (ImGui) : migration du clavier HTML (assets/hud/hud-kb.js).
	- AZERTY, Maj (1 appui = une majuscule, 2 appuis = verrouillage), couche chiffres / accents ;
	- lettre ecrite AU TOUCHER, appui long sur e a u i o c = accent (e a u i o c -> accentues),
	  appui long sur la touche d'effacement = effacement continu ;
	- barre de phrases enregistrees : toucher = envoyer, maintenir = mettre dans la saisie,
	  "+" = enregistrer la saisie, crayon = mode suppression (fichier SAMP/cw_kb_phrases.txt) ;
	- touche clavier = clavier Android pour ce message (emojis, autres langues).
	Le texte saisi est garde en Windows-1252 (1 octet par caractere) : c'est ce que le serveur attend
	(identique a SAMP.sendChatInput cote Java). L'affichage le convertit en UTF-8.
*/

class KeyboardInput : public Widget
{
public:
	KeyboardInput();

	void clear() { m_input.clear(); }

	void addCharToInput(char value);
	void popCharFromInput();
	void replaceLastChar(char value);

	void setInputString(const std::string& string);
	const std::string& inputString() const { return m_input; }

	// Windows-1252 -> UTF-8 (pour l'affichage ImGui)
	static std::string cp1252ToUtf8(const std::string& s);

	virtual void draw(ImGuiRenderer* rendderer) override {}

private:
	std::string m_input;
};

#define KEYBOARD_MAX_HISTORY_MESSAGES	10
class KeyboardHistory
{
public:
	KeyboardHistory();
	void add(const std::string& message);

	void reset();
	const std::string next();
	const std::string prev();

private:
	std::vector<std::string> m_vMessages;
	int m_index;
	int m_count;
};

class Keyboard : public Widget
{
public:
	Keyboard();

	void show(Widget* caller);
	void hide();
	void send();

	// Clavier Android (touche "clavier" de Crestwood) : le texte saisi dans l'EditText du jeu revient ici (thread UI Java)
	void sendFromAndroid(const std::string& utf8);
	void cancelFromAndroid();
	std::string liveText();                    // texte en cours de frappe (copie protegee par mutex)
	void setLiveText(const std::string& text);

	virtual void performLayout() override;
	virtual void draw(ImGuiRenderer* renderer) override;
	virtual void touchEvent(const ImVec2& pos, TouchType type) override;

	KeyboardInput* input() const { return m_input; }
	KeyboardHistory* history() const { return m_history; }

	void activateEvent(bool active) override;

private:
	// ---- touches ----
	enum KeyKind { K_CHAR, K_SHIFT, K_BACKSPACE, K_LAYER, K_SPACE, K_ANDROID, K_SEND };
	struct KeyDef
	{
		KeyKind kind;
		std::string label;      // UTF-8
		unsigned char value;    // octet Windows-1252 insere
		unsigned char alt;      // octet insere par un appui long (0 = aucun)
		float weight;           // largeur relative dans la rangee
		ImVec2 a, b;            // rectangle ecran (calcule au dessin)
	};
	enum Zone { Z_NONE, Z_KEY, Z_CHIP, Z_SAVE, Z_EDIT, Z_CLOSE, Z_HIST_PREV, Z_HIST_NEXT, Z_SLASH };

	void buildKeys();                     // reconstruit m_rows (couche / Maj courantes)
	void layoutRects();                   // positions ecran de tout (appele a chaque dessin)
	void insertByte(unsigned char c);
	void doBackspace();
	void doKeyDown(KeyDef& k);
	void doKeyUp(KeyDef& k);
	void pressRelease();
	void flash(const std::string& msg);
	void loadPhrases();
	void savePhrases();
	void sendText(const std::string& text);
	void useAndroidKeyboard();
	static unsigned char upperLatin1(unsigned char c);
	static std::string latin1ToUtf8Char(unsigned char c);
	std::string chipLabel(const std::string& phrase) const;

	// ---- etat ----
	KeyboardInput* m_input;
	KeyboardHistory* m_history;
	Widget* m_caller;

	int m_layer;            // 0 lettres, 1 chiffres / accents
	int m_shift;            // 0 off, 1 une majuscule, 2 verrouille
	bool m_editMode;
	bool m_androidOnce;
	std::vector<std::vector<KeyDef>> m_rows;
	int m_builtLayer, m_builtShift;
	bool m_phrasesLoaded;

	// phrases
	std::vector<std::string> m_phrases;   // Windows-1252
	std::vector<std::pair<ImVec2, ImVec2>> m_chipRects;
	float m_chipScroll;
	float m_chipTotalW;
	ImVec2 m_barA, m_barB;                // zone de defilement des phrases
	ImVec2 m_saveA, m_saveB, m_editA, m_editB, m_closeA, m_closeB;
	ImVec2 m_prevA, m_prevB, m_nextA, m_nextB, m_slashA, m_slashB;
	ImVec2 m_inputA, m_inputB;

	// toucher en cours
	Zone m_pressZone;
	int m_pressRow, m_pressCol;           // touche (Z_KEY) ou index de phrase (Z_CHIP: m_pressCol)
	double m_pressTime;
	double m_nextRepeat;
	bool m_longDone;
	bool m_dragged;
	float m_pressStartX, m_lastX;
	unsigned char m_pendingAlt;           // accent de l'appui long (calcule a l'appui)

	// message flash
	std::string m_flash;
	double m_flashUntil;

	// cache d'affichage de la saisie
	std::string m_shownSrc;
	std::string m_shownText;
	float m_shownW;
	float m_shownAvail;

	std::mutex m_liveMutex;
	std::string m_liveText;
};
