package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.key.KeyKeyboard;

/**
 * What the keys of SDL3 stand for in gale's keyboard events, by scancode (lot S1, doc/SDL_S1.md section 2.2): the keys that have
 * no character ({@link KeyKeyboard}), the keys that type a control character, the keypad. Pure: nothing of SDL is loaded. The
 * values are those of {@code SDL_scancode.h} and {@code SDL_keycode.h} (SDL 3.4.20), checked against the headers by the script of
 * lot S1.2, not by {@code mvn test}.
 */
public final class SdlKeys {
	/** {@code SDL_KMOD_LSHIFT}. */
	public static final int KMOD_LSHIFT = 0x0001;
	/** {@code SDL_KMOD_RSHIFT}. */
	public static final int KMOD_RSHIFT = 0x0002;
	/** {@code SDL_KMOD_LCTRL}. */
	public static final int KMOD_LCTRL = 0x0040;
	/** {@code SDL_KMOD_RCTRL}. */
	public static final int KMOD_RCTRL = 0x0080;
	/** {@code SDL_KMOD_LALT}. */
	public static final int KMOD_LALT = 0x0100;
	/** {@code SDL_KMOD_RALT}. */
	public static final int KMOD_RALT = 0x0200;
	/** {@code SDL_KMOD_LGUI}. */
	public static final int KMOD_LGUI = 0x0400;
	/** {@code SDL_KMOD_RGUI}. */
	public static final int KMOD_RGUI = 0x0800;
	/** {@code SDL_KMOD_NUM}: the state of the Num Lock. */
	public static final int KMOD_NUM = 0x1000;
	/** {@code SDL_KMOD_CAPS}: the state of the Caps Lock. */
	public static final int KMOD_CAPS = 0x2000;
	/** {@code SDL_KMOD_MODE}: AltGr, as SDL gives it on a French keyboard (S1.0 facts). */
	public static final int KMOD_MODE = 0x4000;
	/** {@code SDL_KMOD_SHIFT}. */
	public static final int KMOD_SHIFT = KMOD_LSHIFT | KMOD_RSHIFT;
	/** {@code SDL_KMOD_CTRL}. */
	public static final int KMOD_CTRL = KMOD_LCTRL | KMOD_RCTRL;
	/** {@code SDL_KMOD_ALT}. */
	public static final int KMOD_ALT = KMOD_LALT | KMOD_RALT;
	/** {@code SDL_KMOD_GUI}. */
	public static final int KMOD_GUI = KMOD_LGUI | KMOD_RGUI;
	/** What gives the character of a key in the layout: Shift, Caps Lock, AltGr and Num Lock; Ctrl, Alt and Meta are left out. */
	public static final int KMOD_TYPING = KMOD_SHIFT | KMOD_CAPS | KMOD_MODE | KMOD_NUM;

	/** {@code SDLK_SCANCODE_MASK}: a key code without a character, made from a scancode. */
	public static final int KEYCODE_SCANCODE_MASK = 0x40000000;
	/** {@code SDLK_EXTENDED_MASK}: a key code of an extended key, without a character in gale. */
	public static final int KEYCODE_EXTENDED_MASK = 0x20000000;

	/** {@code SDL_SCANCODE_A}: the keys of the letters are the scancodes 4 (A) to 29 (Z), in the order of the alphabet of a QWERTY keyboard. */
	public static final int SC_A = 4;
	/** {@code SDL_SCANCODE_M}. */
	public static final int SC_M = 16;
	/** {@code SDL_SCANCODE_Q}. */
	public static final int SC_Q = 20;
	/** {@code SDL_SCANCODE_W}. */
	public static final int SC_W = 26;
	/** {@code SDL_SCANCODE_Y}. */
	public static final int SC_Y = 28;
	/** {@code SDL_SCANCODE_Z}. */
	public static final int SC_Z = 29;
	/** {@code SDL_SCANCODE_RETURN}. */
	public static final int SC_RETURN = 40;
	/** {@code SDL_SCANCODE_ESCAPE}. */
	public static final int SC_ESCAPE = 41;
	/** {@code SDL_SCANCODE_BACKSPACE}. */
	public static final int SC_BACKSPACE = 42;
	/** {@code SDL_SCANCODE_TAB}. */
	public static final int SC_TAB = 43;
	/** {@code SDL_SCANCODE_CAPSLOCK}. */
	public static final int SC_CAPSLOCK = 57;
	/** {@code SDL_SCANCODE_F1}; F2 to F12 follow. */
	public static final int SC_F1 = 58;
	/** {@code SDL_SCANCODE_PRINTSCREEN}. */
	public static final int SC_PRINTSCREEN = 70;
	/** {@code SDL_SCANCODE_PAUSE}. */
	public static final int SC_PAUSE = 72;
	/** {@code SDL_SCANCODE_INSERT}. */
	public static final int SC_INSERT = 73;
	/** {@code SDL_SCANCODE_HOME}. */
	public static final int SC_HOME = 74;
	/** {@code SDL_SCANCODE_PAGEUP}. */
	public static final int SC_PAGEUP = 75;
	/** {@code SDL_SCANCODE_DELETE}. */
	public static final int SC_DELETE = 76;
	/** {@code SDL_SCANCODE_END}. */
	public static final int SC_END = 77;
	/** {@code SDL_SCANCODE_PAGEDOWN}. */
	public static final int SC_PAGEDOWN = 78;
	/** {@code SDL_SCANCODE_RIGHT}. */
	public static final int SC_RIGHT = 79;
	/** {@code SDL_SCANCODE_LEFT}. */
	public static final int SC_LEFT = 80;
	/** {@code SDL_SCANCODE_DOWN}. */
	public static final int SC_DOWN = 81;
	/** {@code SDL_SCANCODE_UP}. */
	public static final int SC_UP = 82;
	/** {@code SDL_SCANCODE_NUMLOCKCLEAR}. */
	public static final int SC_NUMLOCKCLEAR = 83;
	/** {@code SDL_SCANCODE_KP_DIVIDE}. */
	public static final int SC_KP_DIVIDE = 84;
	/** {@code SDL_SCANCODE_KP_MULTIPLY}. */
	public static final int SC_KP_MULTIPLY = 85;
	/** {@code SDL_SCANCODE_KP_MINUS}. */
	public static final int SC_KP_MINUS = 86;
	/** {@code SDL_SCANCODE_KP_PLUS}. */
	public static final int SC_KP_PLUS = 87;
	/** {@code SDL_SCANCODE_KP_ENTER}. */
	public static final int SC_KP_ENTER = 88;
	/** {@code SDL_SCANCODE_KP_1}; KP_2 to KP_9 follow. */
	public static final int SC_KP_1 = 89;
	/** {@code SDL_SCANCODE_KP_9}. */
	public static final int SC_KP_9 = 97;
	/** {@code SDL_SCANCODE_KP_0}. */
	public static final int SC_KP_0 = 98;
	/** {@code SDL_SCANCODE_KP_PERIOD}. */
	public static final int SC_KP_PERIOD = 99;
	/** {@code SDL_SCANCODE_APPLICATION}. */
	public static final int SC_APPLICATION = 101;
	/** {@code SDL_SCANCODE_POWER}. */
	public static final int SC_POWER = 102;
	/** {@code SDL_SCANCODE_KP_EQUALS}. */
	public static final int SC_KP_EQUALS = 103;
	/** {@code SDL_SCANCODE_MENU}. */
	public static final int SC_MENU = 118;
	/** {@code SDL_SCANCODE_VOLUMEUP}. */
	public static final int SC_VOLUMEUP = 128;
	/** {@code SDL_SCANCODE_VOLUMEDOWN}. */
	public static final int SC_VOLUMEDOWN = 129;
	/** {@code SDL_SCANCODE_KP_COMMA}. */
	public static final int SC_KP_COMMA = 133;
	/** {@code SDL_SCANCODE_LCTRL}. */
	public static final int SC_LCTRL = 224;
	/** {@code SDL_SCANCODE_LSHIFT}. */
	public static final int SC_LSHIFT = 225;
	/** {@code SDL_SCANCODE_LALT}. */
	public static final int SC_LALT = 226;
	/** {@code SDL_SCANCODE_LGUI}. */
	public static final int SC_LGUI = 227;
	/** {@code SDL_SCANCODE_RCTRL}. */
	public static final int SC_RCTRL = 228;
	/** {@code SDL_SCANCODE_RSHIFT}. */
	public static final int SC_RSHIFT = 229;
	/** {@code SDL_SCANCODE_RALT}: AltGr on a French keyboard. */
	public static final int SC_RALT = 230;
	/** {@code SDL_SCANCODE_RGUI}. */
	public static final int SC_RGUI = 231;
	/** {@code SDL_SCANCODE_MODE}. */
	public static final int SC_MODE = 257;
	/** {@code SDL_SCANCODE_AC_HOME}. */
	public static final int SC_AC_HOME = 281;
	/** {@code SDL_SCANCODE_AC_BACK}. */
	public static final int SC_AC_BACK = 282;

	private static final KeyKeyboard[] FUNCTION_KEYS = { KeyKeyboard.F1, KeyKeyboard.F2, KeyKeyboard.F3, KeyKeyboard.F4,
			KeyKeyboard.F5, KeyKeyboard.F6, KeyKeyboard.F7, KeyKeyboard.F8, KeyKeyboard.F9, KeyKeyboard.F10, KeyKeyboard.F11,
			KeyKeyboard.F12 };
	/** The keypad keys 1 to 9 without Num Lock, from KP_1: End, Down, Page down, Left, none, Right, Home, Up, Page up. */
	private static final KeyKeyboard[] KEYPAD_MOVES = { KeyKeyboard.END, KeyKeyboard.DOWN, KeyKeyboard.PAGE_DOWN,
			KeyKeyboard.LEFT, null, KeyKeyboard.RIGHT, KeyKeyboard.START, KeyKeyboard.UP, KeyKeyboard.PAGE_UP };

	private SdlKeys() {
	}

	/**
	 * The key of gale a scancode stands for when it types no character: arrows, pages, function keys, modifiers, locks...
	 * @param scancode the physical key ({@code SDL_Scancode})
	 * @param numLock whether the Num Lock is on: without it the keypad moves the cursor
	 * @return the key, null when the key is not one of them (a character key, a control character, or unknown)
	 */
	public static KeyKeyboard special(final int scancode, final boolean numLock) {
		if (scancode >= SC_F1 && scancode < SC_F1 + FUNCTION_KEYS.length) {
			return FUNCTION_KEYS[scancode - SC_F1];
		}
		if (!numLock) {
			if (scancode >= SC_KP_1 && scancode <= SC_KP_9) {
				return KEYPAD_MOVES[scancode - SC_KP_1];
			}
			if (scancode == SC_KP_0) {
				return KeyKeyboard.INSERT;
			}
		}
		switch (scancode) {
			case SC_UP:
				return KeyKeyboard.UP;
			case SC_DOWN:
				return KeyKeyboard.DOWN;
			case SC_LEFT:
				return KeyKeyboard.LEFT;
			case SC_RIGHT:
				return KeyKeyboard.RIGHT;
			case SC_PAGEUP:
				return KeyKeyboard.PAGE_UP;
			case SC_PAGEDOWN:
				return KeyKeyboard.PAGE_DOWN;
			case SC_HOME:
				return KeyKeyboard.START;
			case SC_END:
				return KeyKeyboard.END;
			case SC_PRINTSCREEN:
				return KeyKeyboard.STOP_DEFIL;
			case SC_PAUSE:
				return KeyKeyboard.WAIT;
			case SC_INSERT:
				return KeyKeyboard.INSERT;
			case SC_CAPSLOCK:
				return KeyKeyboard.CAP_LOCK;
			case SC_NUMLOCKCLEAR:
				return KeyKeyboard.NUM_LOCK;
			case SC_LSHIFT:
				return KeyKeyboard.SHIFT_LEFT;
			case SC_RSHIFT:
				return KeyKeyboard.SHIFT_RIGHT;
			case SC_LCTRL:
				return KeyKeyboard.CTRL_LEFT;
			case SC_RCTRL:
				return KeyKeyboard.CTRL_RIGHT;
			case SC_LGUI:
				return KeyKeyboard.META_LEFT;
			case SC_RGUI:
				return KeyKeyboard.META_RIGHT;
			case SC_LALT:
				return KeyKeyboard.ALT_LEFT;
			case SC_RALT:
			case SC_MODE:
				return KeyKeyboard.ALT_RIGHT;
			case SC_APPLICATION:
				return KeyKeyboard.CONTEXT_MENU;
			case SC_MENU:
				return KeyKeyboard.MENU;
			case SC_VOLUMEUP:
				return KeyKeyboard.VOLUME_UP;
			case SC_VOLUMEDOWN:
				return KeyKeyboard.VOLUME_DOWN;
			case SC_AC_HOME:
				return KeyKeyboard.HOME;
			case SC_AC_BACK:
				return KeyKeyboard.BACK;
			case SC_POWER:
				return KeyKeyboard.POWER;
			default:
				return null;
		}
	}

	/**
	 * The character a key types whatever the layout and the modifiers: the control characters AWT gives (Return and Enter
	 * {@code '\n'}, Tab {@code 0x09}, Escape {@code 0x1B}, Backspace {@code 0x08}, Delete {@code 0x7F}) and the keypad.
	 * @param scancode the physical key ({@code SDL_Scancode})
	 * @param numLock whether the Num Lock is on: without it the keypad moves the cursor and its point deletes
	 * @return the character, 0 when the key has none of its own (the layout gives it)
	 */
	public static char fixedCharacter(final int scancode, final boolean numLock) {
		if (scancode >= SC_KP_1 && scancode <= SC_KP_9) {
			return numLock ? (char) ('1' + scancode - SC_KP_1) : 0;
		}
		switch (scancode) {
			case SC_RETURN:
			case SC_KP_ENTER:
				return '\n';
			case SC_TAB:
				return 0x09;
			case SC_ESCAPE:
				return 0x1B;
			case SC_BACKSPACE:
				return 0x08;
			case SC_DELETE:
				return 0x7F;
			case SC_KP_0:
				return numLock ? '0' : 0;
			case SC_KP_PERIOD:
				return numLock ? '.' : 0x7F;
			case SC_KP_DIVIDE:
				return '/';
			case SC_KP_MULTIPLY:
				return '*';
			case SC_KP_MINUS:
				return '-';
			case SC_KP_PLUS:
				return '+';
			case SC_KP_EQUALS:
				return '=';
			case SC_KP_COMMA:
				return ',';
			default:
				return 0;
		}
	}

	/**
	 * The character of a key code the layout gave, when it is one gale can carry in a {@code char}.
	 * @param keyCode the key code ({@code SDL_Keycode})
	 * @return the character, 0 for a key without one (no code, a scancode or extended key code, past the basic plane)
	 */
	public static char characterOf(final int keyCode) {
		if (keyCode <= 0 || (keyCode & (KEYCODE_SCANCODE_MASK | KEYCODE_EXTENDED_MASK)) != 0 || keyCode > 0xFFFF) {
			return 0;
		}
		return (char) keyCode;
	}
}
