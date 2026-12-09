package org.atriasoft.gale.window.pick;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.context.ColorPickResult;

/**
 * The {@code Response} signal of a request of the freedesktop portal, read as the result of a pick: its code (0 the user
 * picked, 1 the user cancelled, 2 anything else) and, for 0, the {@code color} entry, a {@code (ddd)} of red, green and blue
 * in 0..1.
 */
final class PortalResponse {
	private PortalResponse() {
	}

	/**
	 * Read a {@code Response} signal.
	 * @param reply the signal
	 * @return the result of the pick
	 */
	static ColorPickResult parse(final PortalReply reply) {
		if (reply.code() == 1) {
			return ColorPickResult.cancelled();
		}
		if (reply.code() != 0) {
			return ColorPickResult.failed("the portal ended the pick (code " + reply.code() + ")");
		}
		final Object color = reply.results().get("color");
		final List<?> parts = color instanceof final Object[] array ? List.of(array) : color instanceof final List<?> list ? list : null;
		if (parts == null || parts.size() != 3 || !(parts.get(0) instanceof final Number red)
				|| !(parts.get(1) instanceof final Number green) || !(parts.get(2) instanceof final Number blue)) {
			return ColorPickResult.failed("the portal gave no color");
		}
		return ColorPickResult.picked(new Color(clamp(red.doubleValue()), clamp(green.doubleValue()), clamp(blue.doubleValue()), 1.0f));
	}

	private static float clamp(final double value) {
		if (Double.isNaN(value)) {
			return 0.0f;
		}
		return (float) Math.max(0.0, Math.min(1.0, value));
	}
}
