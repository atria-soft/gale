package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.atriasoft.gale.key.KeyKeyboard;
import org.junit.jupiter.api.Test;

/** The scancode tables of the SDL window, without SDL (lot S1.1). */
class SdlKeysTest {

	@Test
	void theKeysWithoutCharacterAreNamedByScancode() {
		assertEquals(KeyKeyboard.UP, SdlKeys.special(SdlKeys.SC_UP, true));
		assertEquals(KeyKeyboard.LEFT, SdlKeys.special(SdlKeys.SC_LEFT, true));
		assertEquals(KeyKeyboard.PAGE_DOWN, SdlKeys.special(SdlKeys.SC_PAGEDOWN, true));
		assertEquals(KeyKeyboard.START, SdlKeys.special(SdlKeys.SC_HOME, true), "Origine is START");
		assertEquals(KeyKeyboard.END, SdlKeys.special(SdlKeys.SC_END, true));
		assertEquals(KeyKeyboard.STOP_DEFIL, SdlKeys.special(SdlKeys.SC_PRINTSCREEN, true));
		assertEquals(KeyKeyboard.WAIT, SdlKeys.special(SdlKeys.SC_PAUSE, true));
		assertEquals(KeyKeyboard.INSERT, SdlKeys.special(SdlKeys.SC_INSERT, true));
		assertEquals(KeyKeyboard.CONTEXT_MENU, SdlKeys.special(SdlKeys.SC_APPLICATION, true));
		assertEquals(KeyKeyboard.HOME, SdlKeys.special(SdlKeys.SC_AC_HOME, true));
		assertEquals(KeyKeyboard.BACK, SdlKeys.special(SdlKeys.SC_AC_BACK, true));
	}

	@Test
	void theTwelveFunctionKeysFollowEachOther() {
		final KeyKeyboard[] expected = { KeyKeyboard.F1, KeyKeyboard.F2, KeyKeyboard.F3, KeyKeyboard.F4, KeyKeyboard.F5,
				KeyKeyboard.F6, KeyKeyboard.F7, KeyKeyboard.F8, KeyKeyboard.F9, KeyKeyboard.F10, KeyKeyboard.F11, KeyKeyboard.F12 };
		for (int index = 0; index < expected.length; index++) {
			assertEquals(expected[index], SdlKeys.special(SdlKeys.SC_F1 + index, true));
		}
		assertNull(SdlKeys.special(104, true), "F13 (scancode 104) is no key of gale");
	}

	@Test
	void theModifiersAreLeftOrRight() {
		assertEquals(KeyKeyboard.SHIFT_LEFT, SdlKeys.special(SdlKeys.SC_LSHIFT, true));
		assertEquals(KeyKeyboard.SHIFT_RIGHT, SdlKeys.special(SdlKeys.SC_RSHIFT, true));
		assertEquals(KeyKeyboard.CTRL_LEFT, SdlKeys.special(SdlKeys.SC_LCTRL, true));
		assertEquals(KeyKeyboard.CTRL_RIGHT, SdlKeys.special(SdlKeys.SC_RCTRL, true));
		assertEquals(KeyKeyboard.META_LEFT, SdlKeys.special(SdlKeys.SC_LGUI, true));
		assertEquals(KeyKeyboard.META_RIGHT, SdlKeys.special(SdlKeys.SC_RGUI, true));
		assertEquals(KeyKeyboard.ALT_LEFT, SdlKeys.special(SdlKeys.SC_LALT, true));
		assertEquals(KeyKeyboard.ALT_RIGHT, SdlKeys.special(SdlKeys.SC_RALT, true), "AltGr of a French keyboard");
		assertEquals(KeyKeyboard.CAP_LOCK, SdlKeys.special(SdlKeys.SC_CAPSLOCK, true));
		assertEquals(KeyKeyboard.NUM_LOCK, SdlKeys.special(SdlKeys.SC_NUMLOCKCLEAR, true));
	}

	@Test
	void aLetterKeyIsNotSpecial() {
		assertNull(SdlKeys.special(4, true), "A");
		assertNull(SdlKeys.special(30, true), "the first key of the digit row");
		assertNull(SdlKeys.special(SdlKeys.SC_RETURN, true), "Return types a character");
	}

	@Test
	void theControlCharactersAreTheOnesOfAwt() {
		assertEquals('\n', SdlKeys.fixedCharacter(SdlKeys.SC_RETURN, false), "Enter is '\\n', not SDL's '\\r'");
		assertEquals('\n', SdlKeys.fixedCharacter(SdlKeys.SC_KP_ENTER, false));
		assertEquals(0x09, SdlKeys.fixedCharacter(SdlKeys.SC_TAB, false));
		assertEquals(0x1B, SdlKeys.fixedCharacter(SdlKeys.SC_ESCAPE, false));
		assertEquals(0x08, SdlKeys.fixedCharacter(SdlKeys.SC_BACKSPACE, false));
		assertEquals(0x7F, SdlKeys.fixedCharacter(SdlKeys.SC_DELETE, false));
		assertEquals(0, SdlKeys.fixedCharacter(4, false), "the layout gives the letters");
	}

	@Test
	void theKeypadTypesDigitsWithTheNumLockAndMovesTheCursorWithout() {
		assertEquals('1', SdlKeys.fixedCharacter(SdlKeys.SC_KP_1, true));
		assertEquals('9', SdlKeys.fixedCharacter(SdlKeys.SC_KP_9, true));
		assertEquals('0', SdlKeys.fixedCharacter(SdlKeys.SC_KP_0, true));
		assertEquals('.', SdlKeys.fixedCharacter(SdlKeys.SC_KP_PERIOD, true));
		assertEquals('+', SdlKeys.fixedCharacter(SdlKeys.SC_KP_PLUS, false), "an operator needs no Num Lock");
		assertNull(SdlKeys.special(SdlKeys.SC_KP_1 + 3, true));
		assertEquals(KeyKeyboard.LEFT, SdlKeys.special(SdlKeys.SC_KP_1 + 3, false));
		assertEquals(KeyKeyboard.UP, SdlKeys.special(SdlKeys.SC_KP_1 + 7, false));
		assertEquals(KeyKeyboard.START, SdlKeys.special(SdlKeys.SC_KP_1 + 6, false));
		assertEquals(KeyKeyboard.PAGE_UP, SdlKeys.special(SdlKeys.SC_KP_9, false));
		assertEquals(KeyKeyboard.INSERT, SdlKeys.special(SdlKeys.SC_KP_0, false));
		assertNull(SdlKeys.special(SdlKeys.SC_KP_1 + 4, false), "the middle key does nothing");
		assertEquals(0, SdlKeys.fixedCharacter(SdlKeys.SC_KP_1 + 3, false));
		assertEquals(0x7F, SdlKeys.fixedCharacter(SdlKeys.SC_KP_PERIOD, false), "the point of the keypad deletes");
	}

	@Test
	void aKeyCodeIsACharacterOnlyWhenItFitsAChar() {
		assertEquals('&', SdlKeys.characterOf('&'));
		assertEquals('€', SdlKeys.characterOf(0x20ac), "the euro sign");
		assertEquals(0, SdlKeys.characterOf(0), "no code");
		assertEquals(0, SdlKeys.characterOf(0x4000002f), "the dead key ^ has the mask of a scancode");
		assertEquals(0, SdlKeys.characterOf(0x40000101), "AltGr itself");
		assertEquals(0, SdlKeys.characterOf(0x20000000 | 'a'), "an extended key code");
		assertEquals(0, SdlKeys.characterOf(0x1F600), "past the basic plane");
	}
}
