package org.atriasoft.gale.context;

import java.util.Objects;

import org.atriasoft.etk.Color;

/**
 * The end of a pick of a color anywhere on the screen ({@link GaleContext#pickScreenColor}): the color the user clicked, or
 * why there is none. The application gets exactly one result per pick.
 * @param status how the pick ended
 * @param color the color picked, opaque; {@link Color#NONE} unless {@code status} is {@link Status#PICKED}
 * @param message for {@link Status#FAILED}, what went wrong (for a log or a toast); empty otherwise
 */
public record ColorPickResult(Status status, Color color, String message) {
	/** How a pick ended. */
	public enum Status {
		/** The user clicked a point: {@link ColorPickResult#color()} is its color. */
		PICKED,
		/** The user gave up (Escape, the dialog of the system closed), or the application cancelled the pick. */
		CANCELLED,
		/** This platform cannot pick a color from the screen (or no backend of it is usable now). */
		UNSUPPORTED,
		/** The platform tried and failed (no answer in time, an error of the system): the message says what. */
		FAILED
	}

	/** Check the parts of the result. */
	public ColorPickResult {
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(color, "color");
		Objects.requireNonNull(message, "message");
	}

	/**
	 * A color picked.
	 * @param color the color; its alpha is ignored, a point of the screen is opaque
	 * @return the result
	 */
	public static ColorPickResult picked(final Color color) {
		return new ColorPickResult(Status.PICKED, new Color(color.r(), color.g(), color.b(), 1.0f), "");
	}

	/**
	 * A color picked, given as a packed integer.
	 * @param rgb {@code 0xRRGGBB}, the bits above are ignored
	 * @return the result
	 */
	public static ColorPickResult pickedRgb(final int rgb) {
		return picked(new Color(((rgb >> 16) & 0xFF) / 255.0f, ((rgb >> 8) & 0xFF) / 255.0f, (rgb & 0xFF) / 255.0f, 1.0f));
	}

	/**
	 * The user gave up.
	 * @return the result
	 */
	public static ColorPickResult cancelled() {
		return new ColorPickResult(Status.CANCELLED, Color.NONE, "");
	}

	/**
	 * The platform cannot pick.
	 * @return the result
	 */
	public static ColorPickResult unsupported() {
		return new ColorPickResult(Status.UNSUPPORTED, Color.NONE, "");
	}

	/**
	 * The platform failed.
	 * @param message what went wrong
	 * @return the result
	 */
	public static ColorPickResult failed(final String message) {
		return new ColorPickResult(Status.FAILED, Color.NONE, message);
	}

	/**
	 * Whether a color was picked.
	 * @return true for {@link Status#PICKED}
	 */
	public boolean isPicked() {
		return this.status == Status.PICKED;
	}
}
