package org.atriasoft.gale.window.sdl;

/**
 * The character a key types in the keyboard layout in use (lot S1, doc/SDL_S1.md section 2.2). The window implements it with
 * {@code SDL_GetKeyFromScancode(scancode, mod, false)}, never with the {@code key} field of the event: SDL's default option
 * {@code french_numbers} turns the key {@code &} of an AZERTY keyboard into {@code '1'} there. The tests replace it by a table.
 */
@FunctionalInterface
public interface KeyLayout {
	/**
	 * The key code of a key under some modifiers.
	 * @param scancode the physical key ({@code SDL_Scancode})
	 * @param mod the modifiers to apply ({@code SDL_Keymod}): Shift, Caps Lock, AltGr and Num Lock only
	 * @return the key code ({@code SDL_Keycode}): the Unicode value of the character, 0 or a value with
	 *         {@link SdlKeys#KEYCODE_SCANCODE_MASK} or {@link SdlKeys#KEYCODE_EXTENDED_MASK} set when the key types none
	 */
	int keyCode(final int scancode, final int mod);
}
