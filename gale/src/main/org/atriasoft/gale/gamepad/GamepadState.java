package org.atriasoft.gale.gamepad;

import java.util.Arrays;
import java.util.Objects;

/**
 * What a gamepad holds at one moment: its buttons and its axes. An immutable copy: it does not follow the pad afterwards.
 * It agrees with the events already delivered to the application (the state moves when an event is handled, on the thread
 * of the application, just before the application hears it).
 */
public final class GamepadState {
	private static final int BUTTONS = GamepadButton.values().length;
	private static final int AXES = GamepadAxis.values().length;

	private final Gamepad pad;
	private final boolean[] buttons;
	private final float[] axes;

	GamepadState(final Gamepad pad, final boolean[] buttons, final float[] axes) {
		this.pad = Objects.requireNonNull(pad, "pad");
		this.buttons = Arrays.copyOf(buttons, GamepadState.BUTTONS);
		this.axes = Arrays.copyOf(axes, GamepadState.AXES);
	}

	/**
	 * The gamepad this state is of.
	 * @return the pad
	 */
	public Gamepad pad() {
		return this.pad;
	}

	/**
	 * Whether a button is held.
	 * @param button the button
	 * @return true while it is down
	 */
	public boolean isDown(final GamepadButton button) {
		return this.buttons[button.ordinal()];
	}

	/**
	 * The value of an axis, with no dead zone.
	 * @param axis the axis
	 * @return -1 to 1 for a stick axis, 0 to 1 for a trigger
	 */
	public float axis(final GamepadAxis axis) {
		return this.axes[axis.ordinal()];
	}

	@Override
	public String toString() {
		final StringBuilder out = new StringBuilder("GamepadState[").append(this.pad.id()).append(" down=");
		boolean first = true;
		for (final GamepadButton button : GamepadButton.values()) {
			if (this.buttons[button.ordinal()]) {
				out.append(first ? "" : ",").append(button);
				first = false;
			}
		}
		return out.append(" axes=").append(Arrays.toString(this.axes)).append(']').toString();
	}
}
