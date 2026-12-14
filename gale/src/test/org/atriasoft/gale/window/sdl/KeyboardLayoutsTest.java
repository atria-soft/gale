package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.atriasoft.gale.context.KeyboardLayout;
import org.junit.jupiter.api.Test;

/** The family of a keyboard layout from what its keys type (lot S4W.1): tables of the keys, no SDL. */
class KeyboardLayoutsTest {
	private static KeyLayout keys(final char q, final char w, final char y, final char z) {
		final Map<Integer, Integer> table = Map.of(SdlKeys.SC_Q, (int) q, SdlKeys.SC_W, (int) w, SdlKeys.SC_Y, (int) y, SdlKeys.SC_Z, (int) z);
		return (scancode, mod) -> table.getOrDefault(scancode, 0);
	}

	@Test
	void frenchAndBelgianKeyboardsAreAzerty() {
		// the French layout: Q types a, W types z, Y types y, Z types w
		assertEquals(KeyboardLayout.AZERTY, KeyboardLayouts.detect(KeyboardLayoutsTest.keys('a', 'z', 'y', 'w')));
	}

	@Test
	void germanAndSwissKeyboardsAreQwertz() {
		assertEquals(KeyboardLayout.QWERTZ, KeyboardLayouts.detect(KeyboardLayoutsTest.keys('q', 'w', 'z', 'y')));
	}

	@Test
	void englishAndCanadianFrenchKeyboardsAreQwerty() {
		assertEquals(KeyboardLayout.QWERTY, KeyboardLayouts.detect(KeyboardLayoutsTest.keys('q', 'w', 'y', 'z')));
	}

	@Test
	void anotherAlphabetOrDvorakIsUnknown() {
		// Dvorak: Q types an apostrophe; Russian: Q types a Cyrillic letter; a key that types nothing is 0
		assertEquals(KeyboardLayout.UNKNOWN, KeyboardLayouts.detect(KeyboardLayoutsTest.keys('\'', ',', 'f', ';')));
		assertEquals(KeyboardLayout.UNKNOWN, KeyboardLayouts.detect(KeyboardLayoutsTest.keys('й', 'ц', 'н', 'я')));
		assertEquals(KeyboardLayout.UNKNOWN, KeyboardLayouts.detect((scancode, mod) -> 0));
	}

	@Test
	void theScancodesAreThoseOfTheLettersOfSdl() {
		// SDL_SCANCODE_A is 4 and the letters follow in the order of the alphabet: Q is the 17th, W the 23rd, Y the 25th, Z the 26th
		assertEquals(4 + 'q' - 'a', SdlKeys.SC_Q);
		assertEquals(4 + 'w' - 'a', SdlKeys.SC_W);
		assertEquals(4 + 'y' - 'a', SdlKeys.SC_Y);
		assertEquals(4 + 'z' - 'a', SdlKeys.SC_Z);
		assertEquals(4 + 'm' - 'a', SdlKeys.SC_M);
		assertEquals(4, SdlKeys.SC_A);
	}

	@Test
	void theKeysAreAskedWithoutModifier() {
		final int[] seen = { -1 };
		KeyboardLayouts.detect((scancode, mod) -> {
			seen[0] = mod;
			return 0;
		});
		assertEquals(0, seen[0]);
	}
}
