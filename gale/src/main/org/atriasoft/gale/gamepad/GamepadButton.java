package org.atriasoft.gale.gamepad;

/**
 * The buttons of a standard gamepad, named by their place and not by their label (the south button is A on an Xbox pad,
 * the cross on a PlayStation one). The order is the one of {@code SDL_GamepadButton}: {@link #ordinal()} is SDL's value.
 */
public enum GamepadButton {
	/** The bottom face button. */
	SOUTH,
	/** The right face button. */
	EAST,
	/** The left face button. */
	WEST,
	/** The top face button. */
	NORTH,
	/** Back, select, view. */
	BACK,
	/** The logo button in the middle. */
	GUIDE,
	/** Start, options, menu. */
	START,
	/** The click of the left stick. */
	LEFT_STICK,
	/** The click of the right stick. */
	RIGHT_STICK,
	/** The left shoulder button (not the trigger). */
	LEFT_SHOULDER,
	/** The right shoulder button (not the trigger). */
	RIGHT_SHOULDER,
	/** Up on the directional pad. */
	DPAD_UP,
	/** Down on the directional pad. */
	DPAD_DOWN,
	/** Left on the directional pad. */
	DPAD_LEFT,
	/** Right on the directional pad. */
	DPAD_RIGHT;

	private static final GamepadButton[] VALUES = GamepadButton.values();

	/**
	 * The button of an index of {@code SDL_GamepadButton}.
	 * @param index the value SDL gives
	 * @return the button, or null for a button outside the standard ones (paddles, touchpad click, misc)
	 */
	public static GamepadButton fromIndex(final int index) {
		if (index < 0 || index >= GamepadButton.VALUES.length) {
			return null;
		}
		return GamepadButton.VALUES[index];
	}
}
