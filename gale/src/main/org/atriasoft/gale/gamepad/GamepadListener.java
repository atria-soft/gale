package org.atriasoft.gale.gamepad;

/** Who hears the gamepads of a {@link GamepadRegistry}: the context, which hands them to the application. */
public interface GamepadListener {
	/**
	 * A gamepad was plugged (or was there when the window opened).
	 * @param pad the new pad
	 */
	void gamepadAdded(Gamepad pad);

	/**
	 * A gamepad was unplugged. Its held buttons were released and its axes brought back to 0 just before, by ordinary
	 * events.
	 * @param pad the pad, no longer in the list
	 */
	void gamepadRemoved(Gamepad pad);

	/**
	 * A button went down or up.
	 * @param pad the pad
	 * @param button the button
	 * @param down true when pressed, false when released
	 */
	void gamepadButton(Gamepad pad, GamepadButton button, boolean down);

	/**
	 * An axis moved.
	 * @param pad the pad
	 * @param axis the axis
	 * @param value its new value, -1 to 1 for a stick axis, 0 to 1 for a trigger
	 */
	void gamepadAxis(Gamepad pad, GamepadAxis axis, float value);
}
