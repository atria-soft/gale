package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.context.KeyboardLayout;

/**
 * The family of the layout of the keyboard, read from what the keys Q, W, Y and Z type (lot S4W.1). Pure: the layout is a
 * {@link KeyLayout}, which the window implements with {@code SDL_GetKeyFromScancode} and the tests with a table.
 */
final class KeyboardLayouts {
	private KeyboardLayouts() {}

	/**
	 * The family of a layout. The key codes are those of the keys without modifier: the lower case letter, the Unicode value of the
	 * character; a key that types none, or another alphabet, never matches.
	 * @param layout the keys of the layout
	 * @return the family, {@link KeyboardLayout#UNKNOWN} when the keys Q, W, Y and Z type nothing of Latin QWERTY, AZERTY or QWERTZ
	 */
	static KeyboardLayout detect(final KeyLayout layout) {
		final int q = layout.keyCode(SdlKeys.SC_Q, 0);
		final int w = layout.keyCode(SdlKeys.SC_W, 0);
		if (q == 'a' && w == 'z') {
			return KeyboardLayout.AZERTY;
		}
		final int y = layout.keyCode(SdlKeys.SC_Y, 0);
		final int z = layout.keyCode(SdlKeys.SC_Z, 0);
		if (q == 'q' && w == 'w' && y == 'z' && z == 'y') {
			return KeyboardLayout.QWERTZ;
		}
		if (q == 'q' && w == 'w') {
			return KeyboardLayout.QWERTY;
		}
		return KeyboardLayout.UNKNOWN;
	}
}
