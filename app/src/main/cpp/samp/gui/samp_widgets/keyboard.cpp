#include "main.h"
#include "gui/gui.h"
#include "game/game.h"
#include "log.h"
#include "settings.h"
#include "java/jniutil.h"

#include <cmath>
#include <cstdio>
#include <algorithm>

extern CGame* pGame;
extern UI* pUI;
extern CSettings* pSettings;
extern CJavaWrapper* pJavaWrapper;

/*
	[Crestwood] Clavier de jeu natif : voir keyboard.h.
	Source de reference du comportement : assets/hud/hud-kb.js (clavier HTML).
*/

namespace
{
	const double CW_KB_LONG_PRESS = 0.38;    // appui long sur une touche (accent / effacement continu)
	const double CW_KB_REPEAT = 0.055;       // cadence de l'effacement continu
	const double CW_KB_CHIP_LONG = 0.42;     // appui long sur une phrase : la met dans la saisie
	const size_t CW_KB_MAX_LEN = 127;        // longueur max d'un message (octets Windows-1252)
	const size_t CW_KB_MAX_PHRASES = 24;
	const size_t CW_KB_CHIP_CHARS = 26;

	// charte Crestwood (bleu)
	const ImColor COL_PANEL(12, 12, 13, 248);
	const ImColor COL_KEY(68, 68, 71, 255);
	const ImColor COL_KEY_FN(42, 42, 45, 255);
	const ImColor COL_BLUE(142, 142, 147, 255);
	const ImColor COL_BLUE_DOWN(104, 104, 108, 255);
	const ImColor COL_BLUE_HOLD(142, 142, 147, 170);
	const ImColor COL_BLUE_SOFT(142, 142, 147, 70);
	const ImColor COL_RED_SOFT(255, 107, 114, 90);
	const ImColor COL_TEXT(255, 255, 255, 255);
	const ImColor COL_TEXT_FN(199, 203, 211, 255);
	const ImColor COL_TEXT_DIM(142, 148, 157, 255);

	std::string phrasesPath()
	{
		return std::string(g_pszStorage ? g_pszStorage : "") + "SAMP/cw_kb_phrases.txt";
	}

	bool inRect(const ImVec2& p, const ImVec2& a, const ImVec2& b)
	{
		return p.x >= a.x && p.x < b.x && p.y >= a.y && p.y < b.y;
	}

	ImVec2 centered(ImGuiRenderer* r, const std::string& text, float fontSize, const ImVec2& a, const ImVec2& b)
	{
		ImVec2 ts = r->calculateTextSize(text, fontSize);
		return ImVec2(a.x + ((b.x - a.x) - ts.x) * 0.5f, a.y + ((b.y - a.y) - ts.y) * 0.5f);
	}
}

/* ------------------------------------------------------------------ */
/* KeyboardInput                                                       */
/* ------------------------------------------------------------------ */

KeyboardInput::KeyboardInput()
{
}

void KeyboardInput::addCharToInput(char value)
{
	if (m_input.size() >= CW_KB_MAX_LEN) return;
	m_input += value;
}

void KeyboardInput::popCharFromInput()
{
	if (m_input.empty()) return;
	m_input.pop_back();
}

void KeyboardInput::replaceLastChar(char value)
{
	if (m_input.empty()) { addCharToInput(value); return; }
	m_input[m_input.size() - 1] = value;
}

void KeyboardInput::setInputString(const std::string& string)
{
	m_input = string;
	if (m_input.size() > CW_KB_MAX_LEN) m_input.resize(CW_KB_MAX_LEN);
}

std::string KeyboardInput::cp1252ToUtf8(const std::string& s)
{
	std::string out;
	out.reserve(s.size() + 8);
	for (size_t i = 0; i < s.size(); i++)
	{
		const unsigned char c = (unsigned char)s[i];
		if (c < 0x80) { out += (char)c; continue; }
		if (c < 0xA0)
		{
			// zone 0x80-0x9F de Windows-1252 : equivalents ASCII (le jeu n'a pas ces glyphes)
			switch (c)
			{
				case 0x91: case 0x92: out += '\''; break;
				case 0x93: case 0x94: out += '"'; break;
				case 0x85: out += "..."; break;
				case 0x96: case 0x97: out += '-'; break;
				default: out += '?'; break;
			}
			continue;
		}
		out += (char)(0xC0 | (c >> 6));
		out += (char)(0x80 | (c & 0x3F));
	}
	return out;
}

/* ------------------------------------------------------------------ */
/* Keyboard                                                            */
/* ------------------------------------------------------------------ */

Keyboard::Keyboard()
{
	m_input = new KeyboardInput();
	m_history = new KeyboardHistory();
	m_caller = nullptr;

	m_layer = 0;
	m_shift = 0;
	m_editMode = false;
	m_androidOnce = false;
	m_builtLayer = -1;
	m_builtShift = -1;

	m_phrasesLoaded = false;
	m_chipScroll = 0.0f;
	m_chipTotalW = 0.0f;

	m_pressZone = Z_NONE;
	m_pressRow = m_pressCol = -1;
	m_pressTime = 0.0;
	m_nextRepeat = 0.0;
	m_longDone = false;
	m_dragged = false;
	m_pressStartX = m_lastX = 0.0f;
	m_pendingAlt = 0;
	m_flashUntil = 0.0;
	m_shownW = 0.0f;
	m_shownAvail = 0.0f;
}

unsigned char Keyboard::upperLatin1(unsigned char c)
{
	if (c >= 0xE0 && c <= 0xFE && c != 0xF7) return (unsigned char)(c - 0x20);
	return c;
}

std::string Keyboard::latin1ToUtf8Char(unsigned char c)
{
	std::string s;
	if (c < 0x80) { s += (char)c; return s; }
	s += (char)(0xC0 | (c >> 6));
	s += (char)(0x80 | (c & 0x3F));
	return s;
}

void Keyboard::buildKeys()
{
	m_rows.clear();
	m_builtLayer = m_layer;
	m_builtShift = m_shift;

	const bool up = (m_layer == 0 && m_shift > 0);

	auto add = [](std::vector<KeyDef>& row, KeyKind kind, const std::string& label, unsigned char value, unsigned char alt, float weight)
	{
		KeyDef d;
		d.kind = kind;
		d.label = label;
		d.value = value;
		d.alt = alt;
		d.weight = weight;
		d.a = d.b = ImVec2(0.0f, 0.0f);
		row.push_back(d);
	};

	auto addChar = [&](std::vector<KeyDef>& row, unsigned char c)
	{
		unsigned char v = c;
		unsigned char alt = 0;
		if (m_layer == 0)
		{
			// appui long : e a u i o c -> accent
			switch (c)
			{
				case 'e': alt = 0xE9; break;   // e acute
				case 'a': alt = 0xE0; break;   // a grave
				case 'u': alt = 0xF9; break;   // u grave
				case 'i': alt = 0xEE; break;   // i circonflexe
				case 'o': alt = 0xF4; break;   // o circonflexe
				case 'c': alt = 0xE7; break;   // c cedille
			}
			if (up)
			{
				if (c >= 'a' && c <= 'z') v = (unsigned char)(c - 32);
				if (alt) alt = upperLatin1(alt);
			}
		}
		add(row, K_CHAR, latin1ToUtf8Char(v), v, alt, 1.0f);
	};

	if (m_layer == 0)
	{
		static const char* L1[2] = { "azertyuiop", "qsdfghjklm" };
		for (int i = 0; i < 2; i++)
		{
			std::vector<KeyDef> row;
			for (const char* p = L1[i]; *p; p++) addChar(row, (unsigned char)*p);
			m_rows.push_back(row);
		}
		std::vector<KeyDef> r2;
		add(r2, K_SHIFT, "", 0, 0, 1.5f);
		for (const char* p = "wxcvbn'"; *p; p++) addChar(r2, (unsigned char)*p);
		add(r2, K_BACKSPACE, "", 0, 0, 1.5f);
		m_rows.push_back(r2);
	}
	else
	{
		std::vector<KeyDef> r0, r1, r2;
		for (const char* p = "1234567890"; *p; p++) addChar(r0, (unsigned char)*p);
		// e aigu, e grave, e circ., a grave, c cedille, u grave, o circ., i circ., ! ?
		static const unsigned char ACC[10] = { 0xE9, 0xE8, 0xEA, 0xE0, 0xE7, 0xF9, 0xF4, 0xEE, '!', '?' };
		for (int i = 0; i < 10; i++) addChar(r1, ACC[i]);
		add(r2, K_CHAR, "=+", '+', 0, 1.5f);
		for (const char* p = "-_():;\"@"; *p; p++) addChar(r2, (unsigned char)*p);
		add(r2, K_BACKSPACE, "", 0, 0, 1.5f);
		m_rows.push_back(r0);
		m_rows.push_back(r1);
		m_rows.push_back(r2);
	}

	// rangee du bas
	std::vector<KeyDef> r3;
	add(r3, K_LAYER, m_layer == 0 ? "?123" : "ABC", 0, 0, 1.5f);
	add(r3, K_CHAR, "/", '/', 0, 1.0f);
	add(r3, K_CHAR, ",", ',', 0, 1.0f);
	add(r3, K_SPACE, "espace", ' ', 0, 4.6f);
	add(r3, K_CHAR, ".", '.', 0, 1.0f);
	add(r3, K_ANDROID, "", 0, 0, 1.0f);
	add(r3, K_SEND, "Envoyer", 0, 0, 2.2f);
	m_rows.push_back(r3);
}

void Keyboard::performLayout()
{
	Widget::performLayout();
}

void Keyboard::layoutRects()
{
	const ImVec2 ap = absolutePosition();
	const ImVec2 sz = size();
	const float pad = sz.x * 0.012f;
	const float gap = std::max(2.0f, sz.y * 0.014f);

	const float barH = sz.y * 0.115f;
	const float inputH = sz.y * 0.135f;
	const float keyH = (sz.y - pad * 2.0f - barH - inputH - gap * 5.0f) / 4.0f;

	float y = ap.y + pad;

	// --- barre de phrases : [ phrases ........ ] [+] [crayon] [x] ---
	const float btn = barH;
	float rx = ap.x + sz.x - pad;
	m_closeB = ImVec2(rx, y + barH);  m_closeA = ImVec2(rx - btn, y);  rx -= btn + gap;
	m_editB = ImVec2(rx, y + barH);   m_editA = ImVec2(rx - btn, y);   rx -= btn + gap;
	m_saveB = ImVec2(rx, y + barH);   m_saveA = ImVec2(rx - btn, y);   rx -= btn + gap;
	m_barA = ImVec2(ap.x + pad, y);
	m_barB = ImVec2(rx, y + barH);
	y += barH + gap;

	// --- ligne de saisie : [ texte ...... ] [/] [<<] [>>] ---
	const float hb = inputH * 1.25f;
	float ix = ap.x + sz.x - pad;
	m_nextB = ImVec2(ix, y + inputH);   m_nextA = ImVec2(ix - hb, y);   ix -= hb + gap;
	m_prevB = ImVec2(ix, y + inputH);   m_prevA = ImVec2(ix - hb, y);   ix -= hb + gap;
	m_slashB = ImVec2(ix, y + inputH);  m_slashA = ImVec2(ix - hb, y);  ix -= hb + gap;
	m_inputA = ImVec2(ap.x + pad, y);
	m_inputB = ImVec2(ix + gap, y + inputH);
	y += inputH + gap;

	// --- touches ---
	for (size_t r = 0; r < m_rows.size(); r++)
	{
		std::vector<KeyDef>& row = m_rows[r];
		float total = 0.0f;
		for (size_t i = 0; i < row.size(); i++) total += row[i].weight;

		float sidePad = (m_layer == 0 && r == 1) ? sz.x * 0.024f : 0.0f;
		const float rowW = sz.x - pad * 2.0f - sidePad * 2.0f;
		const float unit = (rowW - gap * (float)(row.size() - 1)) / total;

		float x = ap.x + pad + sidePad;
		for (size_t i = 0; i < row.size(); i++)
		{
			const float w = unit * row[i].weight;
			row[i].a = ImVec2(x, y);
			row[i].b = ImVec2(x + w, y + keyH);
			x += w + gap;
		}
		y += keyH + gap;
	}
}

void Keyboard::insertByte(unsigned char c)
{
	m_input->addCharToInput((char)c);
	if (m_shift == 1) m_shift = 0;
}

void Keyboard::doBackspace()
{
	m_input->popCharFromInput();
}

void Keyboard::flash(const std::string& msg)
{
	m_flash = msg;
	m_flashUntil = ImGui::GetTime() + 1.6;
}

std::string Keyboard::chipLabel(const std::string& phrase) const
{
	std::string p = phrase;
	if (p.size() > CW_KB_CHIP_CHARS) p = p.substr(0, CW_KB_CHIP_CHARS - 1) + "...";
	return KeyboardInput::cp1252ToUtf8(p);
}

void Keyboard::loadPhrases()
{
	m_phrasesLoaded = true;
	m_phrases.clear();

	FILE* f = fopen(phrasesPath().c_str(), "rb");
	if (f)
	{
		char line[256];
		while (fgets(line, sizeof(line), f) && m_phrases.size() < CW_KB_MAX_PHRASES)
		{
			std::string s(line);
			while (!s.empty() && (s[s.size() - 1] == '\n' || s[s.size() - 1] == '\r')) s.erase(s.size() - 1);
			if (s.empty()) continue;
			if (s.size() > CW_KB_MAX_LEN) s.resize(CW_KB_MAX_LEN);
			m_phrases.push_back(s);
		}
		fclose(f);
		return;
	}

	// premiere ouverture : phrases par defaut (comme le clavier HTML)
	m_phrases.push_back("Bonjour tout le monde !");
	m_phrases.push_back("Merci beaucoup !");
	m_phrases.push_back("/me ");
	m_phrases.push_back("/do ");
	m_phrases.push_back("J'arrive, 2 minutes.");
	m_phrases.push_back(std::string("Bien re") + "\xE7" + "u.");
}

void Keyboard::savePhrases()
{
	FILE* f = fopen(phrasesPath().c_str(), "wb");
	if (!f) return;
	for (size_t i = 0; i < m_phrases.size(); i++)
	{
		fwrite(m_phrases[i].data(), 1, m_phrases[i].size(), f);
		fputc('\n', f);
	}
	fclose(f);
}

void Keyboard::show(Widget* caller)
{
	if (!m_phrasesLoaded) loadPhrases();

	m_history->reset();
	m_input->clear();
	m_layer = 0;
	m_shift = 0;
	m_editMode = false;
	m_androidOnce = false;
	m_pressZone = Z_NONE;
	m_chipScroll = 0.0f;
	m_shownSrc.clear();
	m_shownText.clear();
	m_builtLayer = -1;
	setLiveText("");

	this->setVisible(true);
	pGame->EnableGameInput(false);
	m_caller = caller;

	// le HUD HTML est prevenu : il affiche son journal de chat pendant la saisie
	if (pJavaWrapper && pUI && caller == pUI->chat()) pJavaWrapper->NativeKeyboardState(true);

	// [Crestwood] saisie avec le clavier Android normal (le clavier du jeu ne sert qu'en secours)
	if (pJavaWrapper && pJavaWrapper->s_showAndroidInput) useAndroidKeyboard();
}

void Keyboard::hide()
{
	const bool wasVisible = this->visible();

	if (m_androidOnce)
	{
		if (pJavaWrapper) pJavaWrapper->HideAndroidInput();
		m_androidOnce = false;
	}

	this->setVisible(false);
	pGame->EnableGameInput(true);
	m_caller = nullptr;
	m_pressZone = Z_NONE;

	if (wasVisible && pJavaWrapper) pJavaWrapper->NativeKeyboardState(false);
}

void Keyboard::send()
{
	const std::string input = this->input()->inputString();

	m_history->add(input);
	// [v30] commande tapee dans le chat : marqueur (octet 1) lu par le serveur (les boutons du HUD n'en ont pas)
	// Le chat attend de l'UTF-8 (il convertit lui-meme en Windows-1252) ; les autres widgets (EditBox...) du Windows-1252.
	const bool isChat = pUI && pUI->chat() && m_caller == pUI->chat();
	std::string out = isChat ? KeyboardInput::cp1252ToUtf8(input) : input;
	if (isChat && !out.empty() && out[0] == '/') out += '\x01';
	if (m_caller) m_caller->keyboardEvent(out);
	this->hide();
}

void Keyboard::sendText(const std::string& text)
{
	m_input->setInputString(text);
	send();
}

void Keyboard::sendFromAndroid(const std::string& utf8)
{
	Widget* caller = m_caller;
	if (caller)
	{
		// Le chat attend de l'UTF-8 (il convertit lui-meme) ; les autres widgets (EditBox...) du Windows-1252.
		const bool isChat = pUI && pUI->chat() && caller == pUI->chat();
		std::string out = isChat ? utf8 : Encoding::utf2cp(utf8);
		// commande tapee dans le chat : marqueur (octet 1) lu par le serveur
		if (isChat && !out.empty() && out[0] == '/') out += '\x01';
		caller->keyboardEvent(out);
	}
	this->hide();
}

void Keyboard::cancelFromAndroid()
{
	this->hide();
}

std::string Keyboard::liveText()
{
	// clavier Crestwood natif ouvert : la saisie est dans m_input (Windows-1252) -> UTF-8
	if (this->visible() && !m_androidOnce) return KeyboardInput::cp1252ToUtf8(m_input->inputString());
	std::lock_guard<std::mutex> lock(m_liveMutex);
	return m_liveText;
}

void Keyboard::setLiveText(const std::string& text)
{
	std::lock_guard<std::mutex> lock(m_liveMutex);
	m_liveText = text;
}

void Keyboard::useAndroidKeyboard()
{
	// clavier Android pour CE message (emojis, autres langues) : la saisie revient par sendFromAndroid
	if (!pJavaWrapper || !pJavaWrapper->s_showAndroidInput) { flash("Clavier Android indisponible"); return; }
	m_androidOnce = true;
	pJavaWrapper->ShowAndroidInput();
}

void Keyboard::activateEvent(bool active)
{
}

/* ---- toucher ---- */

void Keyboard::doKeyDown(KeyDef& k)
{
	switch (k.kind)
	{
		case K_CHAR:
		case K_SPACE:
			// saisie pleine : l'appui long ne doit pas remplacer la lettre precedente
			m_pendingAlt = (m_input->inputString().size() >= CW_KB_MAX_LEN) ? 0 : k.alt;
			insertByte(k.value);
			break;

		case K_SHIFT:
			m_shift = (m_shift + 1) % 3;
			break;

		case K_BACKSPACE:
			doBackspace();
			break;

		default:
			break;   // couche / clavier Android / envoyer : au relachement
	}
}

void Keyboard::doKeyUp(KeyDef& k)
{
	if (m_longDone) return;

	switch (k.kind)
	{
		case K_LAYER:
			m_layer = m_layer ? 0 : 1;
			break;

		case K_ANDROID:
			useAndroidKeyboard();
			break;

		case K_SEND:
		{
			// message vide : rien a envoyer
			bool empty = true;
			const std::string& s = m_input->inputString();
			for (size_t i = 0; i < s.size(); i++) if (s[i] != ' ') { empty = false; break; }
			if (!empty) send();
			break;
		}

		default:
			break;
	}
}

void Keyboard::touchEvent(const ImVec2& pos, TouchType type)
{
	if (!visible()) return;

	// clavier Android demande pour ce message : un toucher a l'ecran revient au clavier Crestwood
	if (m_androidOnce)
	{
		if (type == TouchType::push)
		{
			if (pJavaWrapper) pJavaWrapper->HideAndroidInput();
			m_androidOnce = false;
		}
		return;
	}

	if (type == TouchType::push)
	{
		if (!contains(pos)) return;

		if (m_builtLayer != m_layer || m_builtShift != m_shift) buildKeys();
		layoutRects();

		m_pressZone = Z_NONE;
		m_pressRow = m_pressCol = -1;
		m_longDone = false;
		m_dragged = false;
		m_pressStartX = m_lastX = pos.x;
		m_pressTime = ImGui::GetTime();
		m_nextRepeat = 0.0;

		if (inRect(pos, m_saveA, m_saveB)) m_pressZone = Z_SAVE;
		else if (inRect(pos, m_editA, m_editB)) m_pressZone = Z_EDIT;
		else if (inRect(pos, m_closeA, m_closeB)) m_pressZone = Z_CLOSE;
		else if (inRect(pos, m_prevA, m_prevB)) m_pressZone = Z_HIST_PREV;
		else if (inRect(pos, m_nextA, m_nextB)) m_pressZone = Z_HIST_NEXT;
		else if (inRect(pos, m_slashA, m_slashB)) m_pressZone = Z_SLASH;
		else if (inRect(pos, m_barA, m_barB))
		{
			m_pressZone = Z_CHIP;
			for (size_t i = 0; i < m_chipRects.size(); i++)
			{
				if (inRect(pos, m_chipRects[i].first, m_chipRects[i].second)) { m_pressCol = (int)i; break; }
			}
		}
		else
		{
			// touches : on prend la rangee qui contient y (gouttieres comprises), puis la touche la plus proche en x
			const float gap = std::max(2.0f, size().y * 0.014f);
			for (size_t r = 0; r < m_rows.size() && m_pressZone == Z_NONE; r++)
			{
				std::vector<KeyDef>& row = m_rows[r];
				if (row.empty()) continue;
				if (pos.y < row[0].a.y - gap * 0.5f || pos.y >= row[0].b.y + gap * 0.5f) continue;

				for (size_t i = 0; i < row.size(); i++)
				{
					if (pos.x >= row[i].a.x - gap * 0.5f && pos.x < row[i].b.x + gap * 0.5f)
					{
						m_pressZone = Z_KEY;
						m_pressRow = (int)r;
						m_pressCol = (int)i;
						break;
					}
				}
			}
			if (m_pressZone == Z_KEY) doKeyDown(m_rows[m_pressRow][m_pressCol]);
		}
		return;
	}

	if (m_pressZone == Z_NONE) return;

	if (type == TouchType::move)
	{
		if (m_pressZone == Z_CHIP)
		{
			if (std::fabs(pos.x - m_pressStartX) > 10.0f) m_dragged = true;
			if (m_dragged) m_chipScroll -= (pos.x - m_lastX);
			m_lastX = pos.x;
		}
		else if (m_pressZone == Z_KEY)
		{
			// le doigt sort de la touche : on annule (comme pointerleave du clavier HTML)
			const KeyDef& k = m_rows[m_pressRow][m_pressCol];
			const float m = 6.0f;
			if (pos.x < k.a.x - m || pos.x > k.b.x + m || pos.y < k.a.y - m || pos.y > k.b.y + m)
				m_pressZone = Z_NONE;
		}
		return;
	}

	if (type == TouchType::pop)
	{
		const Zone zone = m_pressZone;
		const bool inside = contains(pos);
		m_pressZone = Z_NONE;

		switch (zone)
		{
			case Z_KEY:
				if (m_pressRow >= 0 && m_pressRow < (int)m_rows.size() && m_pressCol >= 0 && m_pressCol < (int)m_rows[m_pressRow].size())
					doKeyUp(m_rows[m_pressRow][m_pressCol]);
				break;

			case Z_CHIP:
				if (m_dragged || m_longDone || m_pressCol < 0 || m_pressCol >= (int)m_phrases.size()) break;
				if (m_editMode)
				{
					m_phrases.erase(m_phrases.begin() + m_pressCol);
					savePhrases();
				}
				else
				{
					const std::string p = m_phrases[m_pressCol];
					// une phrase qui finit par un espace (ex. "/me ") se complete avant l'envoi
					if (!p.empty() && p[p.size() - 1] == ' ') m_input->setInputString(p);
					else sendText(p);
				}
				break;

			case Z_SAVE:
			{
				if (!inside) break;
				std::string v = m_input->inputString();
				while (!v.empty() && v[v.size() - 1] == ' ') v.erase(v.size() - 1);
				while (!v.empty() && v[0] == ' ') v.erase(0, 1);
				if (v.empty()) { flash("Écris d'abord la phrase à garder"); break; }
				if (std::find(m_phrases.begin(), m_phrases.end(), v) == m_phrases.end())
				{
					m_phrases.insert(m_phrases.begin(), v);
					if (m_phrases.size() > CW_KB_MAX_PHRASES) m_phrases.resize(CW_KB_MAX_PHRASES);
					savePhrases();
				}
				m_editMode = false;
				m_chipScroll = 0.0f;
				flash("Phrase enregistrée");
				break;
			}

			case Z_EDIT:
				if (!inside) break;
				m_editMode = !m_editMode;
				if (m_editMode) flash("Touche une phrase pour la supprimer");
				break;

			case Z_CLOSE:
				if (inside) hide();
				break;

			case Z_HIST_PREV:
				if (inside) m_input->setInputString(m_history->prev());
				break;

			case Z_HIST_NEXT:
				if (inside) m_input->setInputString(m_history->next());
				break;

			case Z_SLASH:
				if (inside) m_input->setInputString("/");
				break;

			default:
				break;
		}
	}
}

/* ---- dessin ---- */

void Keyboard::draw(ImGuiRenderer* r)
{
	if (!visible() || m_androidOnce) return;

	if (m_builtLayer != m_layer || m_builtShift != m_shift) buildKeys();
	layoutRects();

	const double now = ImGui::GetTime();
	const ImVec2 ap = absolutePosition();
	const ImVec2 sz = size();
	// [Crestwood] police bornee par la taille du clavier (sinon 45 px sur des touches de ~50 px = texte trop zoome)
	const float fs = std::min(UISettings::fontSize(), sz.y * 0.085f);
	const float gap = std::max(2.0f, sz.y * 0.014f);

	// ---- appuis longs (accent, effacement continu, phrase) ----
	if (m_pressZone == Z_KEY && m_pressRow >= 0 && m_pressRow < (int)m_rows.size() && m_pressCol >= 0 && m_pressCol < (int)m_rows[m_pressRow].size())
	{
		KeyDef& k = m_rows[m_pressRow][m_pressCol];
		if (!m_longDone && now - m_pressTime > CW_KB_LONG_PRESS)
		{
			if (k.kind == K_CHAR && m_pendingAlt)
			{
				m_input->replaceLastChar((char)m_pendingAlt);
				m_longDone = true;
			}
			else if (k.kind == K_BACKSPACE)
			{
				m_longDone = true;
				m_nextRepeat = now;
			}
		}
		if (k.kind == K_BACKSPACE && m_longDone && now >= m_nextRepeat)
		{
			doBackspace();
			m_nextRepeat = now + CW_KB_REPEAT;
		}
	}
	else if (m_pressZone == Z_CHIP && !m_longDone && !m_dragged && !m_editMode && m_pressCol >= 0 && m_pressCol < (int)m_phrases.size()
		&& now - m_pressTime > CW_KB_CHIP_LONG)
	{
		m_input->setInputString(m_phrases[m_pressCol]);
		m_longDone = true;
	}

	// ---- fond ----
	r->drawRectRounded(ap, ap + sz, COL_PANEL, 6.0f);

	// ---- barre de phrases ----
	{
		const float barH = m_barB.y - m_barA.y;
		const float fsChip = fs * 0.72f;
		const float chipTop = m_barA.y + barH * 0.08f;
		const float chipBottom = m_barB.y - barH * 0.08f;

		r->pushClipRect(m_barA, m_barB, true);
		m_chipRects.clear();

		if (m_phrases.empty())
		{
			r->drawText(ImVec2(m_barA.x + 6.0f, m_barA.y + (barH - fsChip) * 0.5f), COL_TEXT_DIM,
				"Écris une phrase puis touche + pour l'enregistrer", false, fsChip);
			m_chipTotalW = 0.0f;
		}
		else
		{
			float x = m_barA.x - m_chipScroll;
			for (size_t i = 0; i < m_phrases.size(); i++)
			{
				std::string lab = chipLabel(m_phrases[i]);
				if (m_editMode) lab += "  x";
				const ImVec2 ts = r->calculateTextSize(lab, fsChip);
				const float w = ts.x + fsChip * 1.4f;
				const ImVec2 a(x, chipTop), b(x + w, chipBottom);
				m_chipRects.push_back(std::make_pair(a, b));

				const bool held = (m_pressZone == Z_CHIP && m_pressCol == (int)i && !m_dragged);
				r->drawRectRounded(a, b, held ? COL_BLUE : (m_editMode ? COL_RED_SOFT : COL_BLUE_SOFT), (chipBottom - chipTop) * 0.5f);
				r->drawText(centered(r, lab, fsChip, a, b), COL_TEXT, lab, false, fsChip);
				x += w + gap * 1.5f;
			}
			m_chipTotalW = (x + m_chipScroll) - m_barA.x;
		}
		r->popClipRect();

		const float maxScroll = std::max(0.0f, m_chipTotalW - (m_barB.x - m_barA.x));
		if (m_chipScroll < 0.0f) m_chipScroll = 0.0f;
		if (m_chipScroll > maxScroll) m_chipScroll = maxScroll;

		// boutons : + (enregistrer), crayon (supprimer), croix (fermer)
		auto drawBtn = [&](const ImVec2& a, const ImVec2& b, const ImColor& bg)
		{
			r->drawRectRounded(a, b, bg, 5.0f);
		};
		const float t = std::max(2.0f, barH * 0.07f);

		// +
		drawBtn(m_saveA, m_saveB, (m_pressZone == Z_SAVE) ? COL_BLUE_DOWN : COL_BLUE);
		{
			const ImVec2 c((m_saveA.x + m_saveB.x) * 0.5f, (m_saveA.y + m_saveB.y) * 0.5f);
			const float h = barH * 0.22f;
			r->drawLine(ImVec2(c.x - h, c.y), ImVec2(c.x + h, c.y), COL_TEXT, t);
			r->drawLine(ImVec2(c.x, c.y - h), ImVec2(c.x, c.y + h), COL_TEXT, t);
		}

		// crayon
		drawBtn(m_editA, m_editB, m_editMode ? ImColor(255, 107, 114, 255) : COL_KEY);
		{
			const ImVec2 c((m_editA.x + m_editB.x) * 0.5f, (m_editA.y + m_editB.y) * 0.5f);
			const float h = barH * 0.2f;
			r->drawLine(ImVec2(c.x - h, c.y + h), ImVec2(c.x + h * 0.6f, c.y - h * 0.6f), COL_TEXT, t * 1.6f);
			r->drawTriangle(ImVec2(c.x - h, c.y + h), ImVec2(c.x - h * 1.25f, c.y + h * 1.25f), ImVec2(c.x - h * 0.55f, c.y + h * 1.0f), COL_TEXT, true);
		}

		// croix
		drawBtn(m_closeA, m_closeB, (m_pressZone == Z_CLOSE) ? COL_BLUE_HOLD : COL_KEY);
		{
			const ImVec2 c((m_closeA.x + m_closeB.x) * 0.5f, (m_closeA.y + m_closeB.y) * 0.5f);
			const float h = barH * 0.2f;
			r->drawLine(ImVec2(c.x - h, c.y - h), ImVec2(c.x + h, c.y + h), COL_TEXT, t);
			r->drawLine(ImVec2(c.x - h, c.y + h), ImVec2(c.x + h, c.y - h), COL_TEXT, t);
		}
	}

	// ---- ligne de saisie ----
	{
		const float inputH = m_inputB.y - m_inputA.y;
		r->drawRectRounded(m_inputA, m_inputB, COL_KEY_FN, 5.0f);

		const float padX = fs * 0.5f;
		const float avail = (m_inputB.x - m_inputA.x) - padX * 2.0f - fs * 0.4f;
		const std::string& src = m_input->inputString();

		if (src != m_shownSrc || std::fabs(avail - m_shownAvail) > 1.0f)
		{
			m_shownSrc = src;
			m_shownAvail = avail;
			std::string s = src;
			std::string u = KeyboardInput::cp1252ToUtf8(s);
			// trop long : on montre la fin du texte
			while (!s.empty() && r->calculateTextSize(u, fs).x > avail)
			{
				s.erase(0, 1);
				u = KeyboardInput::cp1252ToUtf8(s);
			}
			m_shownText = u;
			m_shownW = r->calculateTextSize(u, fs).x;
		}

		const float ty = m_inputA.y + (inputH - fs) * 0.5f;
		if (src.empty())
		{
			r->drawText(ImVec2(m_inputA.x + padX, ty), COL_TEXT_DIM, "Écrire un message...", false, fs);
		}
		else
		{
			r->drawText(ImVec2(m_inputA.x + padX, ty), COL_TEXT, m_shownText, false, fs);
		}
		// curseur clignotant
		if (std::fmod(now, 1.0) < 0.6)
		{
			const float cx = m_inputA.x + padX + (src.empty() ? 0.0f : m_shownW) + 1.0f;
			r->drawRect(ImVec2(cx, m_inputA.y + inputH * 0.2f), ImVec2(cx + 2.0f, m_inputA.y + inputH * 0.8f), COL_BLUE, true);
		}
		// filet bleu sous la saisie
		r->drawLine(ImVec2(m_inputA.x, m_inputB.y), ImVec2(m_inputB.x, m_inputB.y), COL_BLUE, 2.0f);

		// "/" , "<<" , ">>"
		struct HB { const ImVec2* a; const ImVec2* b; const char* t; Zone z; };
		const HB hbs[3] = {
			{ &m_slashA, &m_slashB, "/", Z_SLASH },
			{ &m_prevA, &m_prevB, "<<", Z_HIST_PREV },
			{ &m_nextA, &m_nextB, ">>", Z_HIST_NEXT }
		};
		for (int i = 0; i < 3; i++)
		{
			r->drawRectRounded(*hbs[i].a, *hbs[i].b, (m_pressZone == hbs[i].z) ? COL_BLUE_HOLD : COL_KEY, 5.0f);
			r->drawText(centered(r, hbs[i].t, fs * 0.85f, *hbs[i].a, *hbs[i].b), COL_TEXT_FN, hbs[i].t, false, fs * 0.85f);
		}
	}

	// ---- touches ----
	for (size_t ri = 0; ri < m_rows.size(); ri++)
	{
		for (size_t ci = 0; ci < m_rows[ri].size(); ci++)
		{
			KeyDef& k = m_rows[ri][ci];
			const bool pressed = (m_pressZone == Z_KEY && m_pressRow == (int)ri && m_pressCol == (int)ci);
			const float kw = k.b.x - k.a.x;
			const float kh = k.b.y - k.a.y;

			ImColor bg = COL_KEY;
			ImColor fg = COL_TEXT;
			if (k.kind == K_SEND) { bg = pressed ? COL_BLUE_DOWN : COL_BLUE; }
			else if (pressed) { bg = COL_BLUE_HOLD; }
			else if (k.kind == K_SHIFT) { bg = (m_shift > 0) ? ImColor(142, 142, 147, 110) : COL_KEY_FN; fg = COL_TEXT_FN; }
			else if (k.kind == K_BACKSPACE || k.kind == K_LAYER || k.kind == K_ANDROID) { bg = COL_KEY_FN; fg = COL_TEXT_FN; }

			r->drawRectRounded(k.a, k.b, bg, 4.0f);

			switch (k.kind)
			{
				case K_SHIFT:
				{
					const ImColor ic = (m_shift > 0) ? COL_TEXT : COL_TEXT_FN;
					r->drawTriangle(
						ImVec2(k.a.x + kw * 0.30f, k.a.y + kh * 0.52f),
						ImVec2(k.a.x + kw * 0.50f, k.a.y + kh * 0.24f),
						ImVec2(k.a.x + kw * 0.70f, k.a.y + kh * 0.52f), ic, true);
					r->drawRect(ImVec2(k.a.x + kw * 0.42f, k.a.y + kh * 0.50f), ImVec2(k.a.x + kw * 0.58f, k.a.y + kh * 0.72f), ic, true);
					if (m_shift == 2)   // verrouillage majuscules : barre sous la fleche
						r->drawRect(ImVec2(k.a.x + kw * 0.36f, k.a.y + kh * 0.80f), ImVec2(k.a.x + kw * 0.64f, k.a.y + kh * 0.86f), ic, true);
					break;
				}

				case K_BACKSPACE:
				{
					ImVec2 pts[5];
					pts[0] = ImVec2(k.a.x + kw * 0.30f, k.a.y + kh * 0.50f);
					pts[1] = ImVec2(k.a.x + kw * 0.42f, k.a.y + kh * 0.26f);
					pts[2] = ImVec2(k.a.x + kw * 0.70f, k.a.y + kh * 0.26f);
					pts[3] = ImVec2(k.a.x + kw * 0.70f, k.a.y + kh * 0.74f);
					pts[4] = ImVec2(k.a.x + kw * 0.42f, k.a.y + kh * 0.74f);
					r->drawConvexPolyFilled(pts, 5, fg);
					const float cx = k.a.x + kw * 0.56f, cy = k.a.y + kh * 0.50f, h = kh * 0.11f;
					r->drawLine(ImVec2(cx - h, cy - h), ImVec2(cx + h, cy + h), COL_PANEL, 2.0f);
					r->drawLine(ImVec2(cx - h, cy + h), ImVec2(cx + h, cy - h), COL_PANEL, 2.0f);
					break;
				}

				case K_ANDROID:
				{
					// icone clavier : contour + deux rangees de points
					const ImVec2 a(k.a.x + kw * 0.20f, k.a.y + kh * 0.30f), b(k.a.x + kw * 0.80f, k.a.y + kh * 0.70f);
					r->drawRect(a, b, fg, false, 1.5f);
					const float dw = (b.x - a.x) * 0.10f;
					for (int row = 0; row < 2; row++)
						for (int c = 0; c < 4; c++)
						{
							const float x0 = a.x + (b.x - a.x) * (0.14f + 0.21f * c);
							const float y0 = a.y + (b.y - a.y) * (0.20f + 0.38f * row);
							r->drawRect(ImVec2(x0, y0), ImVec2(x0 + dw, y0 + dw), fg, true);
						}
					break;
				}

				case K_SPACE:
				{
					const float f = fs * 0.62f;
					r->drawText(centered(r, k.label, f, k.a, k.b), COL_TEXT_DIM, k.label, false, f);
					break;
				}

				case K_SEND:
				case K_LAYER:
				{
					const float f = fs * 0.78f;
					r->drawText(centered(r, k.label, f, k.a, k.b), fg, k.label, false, f);
					break;
				}

				default:   // lettre / chiffre / ponctuation
					r->drawText(centered(r, k.label, fs, k.a, k.b), fg, k.label, false, fs);
					break;
			}
		}
	}

	// ---- bulle d'apercu au-dessus de la lettre appuyee ----
	if (m_pressZone == Z_KEY && m_pressRow >= 0 && m_pressRow < (int)m_rows.size() && m_pressCol >= 0 && m_pressCol < (int)m_rows[m_pressRow].size())
	{
		const KeyDef& k = m_rows[m_pressRow][m_pressCol];
		if (k.kind == K_CHAR && !k.label.empty() && k.label != "=+")
		{
			const float kw = k.b.x - k.a.x;
			const float kh = k.b.y - k.a.y;
			const float bw = kw * 1.35f, bh = kh * 1.15f;
			const float cx = (k.a.x + k.b.x) * 0.5f;
			ImVec2 a(cx - bw * 0.5f, k.a.y - bh - gap);
			ImVec2 b(cx + bw * 0.5f, k.a.y - gap);
			// reste dans l'ecran
			if (a.x < 2.0f) { b.x += 2.0f - a.x; a.x = 2.0f; }
			r->drawRectRounded(a, b, ImColor(32, 32, 34, 250), 6.0f);
			r->drawRectRounded(ImVec2(a.x, b.y - 3.0f), b, COL_BLUE, 2.0f);
			// apercu de l'accent si l'appui long va le produire
			std::string shown = k.label;
			if (k.alt && now - m_pressTime > CW_KB_LONG_PRESS * 0.6 && !m_longDone) shown += "  " + latin1ToUtf8Char(k.alt);
			r->drawText(centered(r, shown, fs * 1.5f, a, b), COL_TEXT, shown, false, fs * 1.5f);
		}
	}

	// ---- message flash ----
	if (now < m_flashUntil && !m_flash.empty())
	{
		const float f = fs * 0.75f;
		const ImVec2 ts = r->calculateTextSize(m_flash, f);
		const float w = ts.x + f * 2.0f, h = f * 1.9f;
		const ImVec2 a(ap.x + (sz.x - w) * 0.5f, ap.y - h - gap);
		r->drawRectRounded(a, ImVec2(a.x + w, a.y + h), COL_BLUE, h * 0.5f);
		r->drawText(ImVec2(a.x + f, a.y + (h - ts.y) * 0.5f), COL_TEXT, m_flash, false, f);
	}
}

/* ------------------------------------------------------------------ */
/* KeyboardHistory                                                     */
/* ------------------------------------------------------------------ */

KeyboardHistory::KeyboardHistory()
{
	m_index = 0;
	m_count = 0;
	m_vMessages.resize(KEYBOARD_MAX_HISTORY_MESSAGES);
}

void KeyboardHistory::add(const std::string& input)
{
	if (input.empty()) return;

	for (int i = KEYBOARD_MAX_HISTORY_MESSAGES - 1; i > 0; i--)
		m_vMessages[i] = m_vMessages[i - 1];

	m_vMessages[0] = input;
	if (m_count < KEYBOARD_MAX_HISTORY_MESSAGES) m_count++;
}

void KeyboardHistory::reset()
{
	m_index = 0;
}

const std::string KeyboardHistory::next()
{
	if (m_count == 0) return "";

	std::string str = m_vMessages[m_index];

	if (m_index < m_count - 1) m_index++;
	return str;
}

const std::string KeyboardHistory::prev()
{
	if (m_count == 0) return "";

	std::string str = m_vMessages[m_index];
	if (m_index > 0) m_index--;
	return str;
}
