package org.atriasoft.gale.gamepad;

/**
 * The axes of a standard gamepad. The order is the one of {@code SDL_GamepadAxis}: {@link #ordinal()} is SDL's value.
 * A stick axis goes from -1 to 1, negative to the left and up (SDL's convention: y grows downwards); a trigger goes from 0
 * (released) to 1 (fully pressed). gale applies no dead zone: a stick at rest may read a little off 0.
 */
public enum GamepadAxis {
	/** The left stick, -1 left to 1 right. */
	LEFT_X(false),
	/** The left stick, -1 up to 1 down. */
	LEFT_Y(false),
	/** The right stick, -1 left to 1 right. */
	RIGHT_X(false),
	/** The right stick, -1 up to 1 down. */
	RIGHT_Y(false),
	/** The left trigger, 0 to 1. */
	LEFT_TRIGGER(true),
	/** The right trigger, 0 to 1. */
	RIGHT_TRIGGER(true);

	private static final GamepadAxis[] VALUES = GamepadAxis.values();

	/**
	 * The axis of an index of {@code SDL_GamepadAxis}.
	 * @param index the value SDL gives
	 * @return the axis, or null for an index SDL may add later
	 */
	public static GamepadAxis fromIndex(final int index) {
		if (index < 0 || index >= GamepadAxis.VALUES.length) {
			return null;
		}
		return GamepadAxis.VALUES[index];
	}

	private final boolean trigger;

	GamepadAxis(final boolean trigger) {
		this.trigger = trigger;
	}

	/**
	 * Whether the axis is a trigger.
	 * @return true for a trigger (0 to 1), false for a stick axis (-1 to 1)
	 */
	public boolean isTrigger() {
		return this.trigger;
	}

	/**
	 * A value brought into the range of this axis.
	 * @param value any value (NaN reads as 0)
	 * @return the value in [-1, 1] for a stick axis, in [0, 1] for a trigger
	 */
	public float clamp(final float value) {
		if (Float.isNaN(value)) {
			return 0.0f;
		}
		final float low = this.trigger ? 0.0f : -1.0f;
		return Math.max(low, Math.min(1.0f, value));
	}
}
