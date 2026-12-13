package org.atriasoft.gale.window.awt;

import java.util.function.DoubleSupplier;

import org.atriasoft.gale.window.FrameDriver;

/**
 * The pacing decisions of the AWT loop, apart from AWT so that they are tested: how long a turn of {@code AwtWindow.runFrame} holds
 * the loop, and the read of the refresh rate of the display.
 */
final class AwtPacing {
	private AwtPacing() {
	}

	/**
	 * How long a turn is held, counted from its start. A limit with a sleep ({@code pace} above 0) holds it that long. With no sleep:
	 * <ul>
	 * <li>a turn that drew nothing, or a window that is not on a screen (iconified, hidden: the swap may return at once), waits one
	 * frame time, so the loop never spins on the event dispatch thread;</li>
	 * <li>a limit that follows the display ({@code followsDisplay}: the frame time is then the refresh period) keeps the period minus
	 * the floor {@link FrameDriver#VSYNC_FLOOR_NANOS}: a swap that really blocks spent it already, a swap that returns at once (a driver
	 * that ignores the vertical sync it reports) is held to the period instead of free-running;</li>
	 * <li>else (the limit is off) the next frame follows at once.</li>
	 * </ul>
	 * @param pace the sleep of the frame limit, 0 for none
	 * @param drawn whether the turn drew a frame
	 * @param showing whether the window is on a screen and not iconified
	 * @param followsDisplay whether the frame limit follows the display
	 * @param frameTimeNanos the frame time of the loop (never 0)
	 * @return nanoseconds from the start of the turn, 0 for no wait
	 */
	static long holdNanos(final long pace, final boolean drawn, final boolean showing, final boolean followsDisplay, final long frameTimeNanos) {
		if (pace > 0L) {
			return pace;
		}
		if (!drawn || !showing) {
			return frameTimeNanos;
		}
		if (followsDisplay) {
			return Math.max(0L, frameTimeNanos - FrameDriver.VSYNC_FLOOR_NANOS);
		}
		return 0L;
	}

	/**
	 * The refresh rate of a display, read again only when the display it is read from changes. {@code GraphicsDevice.getDisplayMode()}
	 * may probe the outputs on a native X server (tens of ms): the loop asks the rate once a second, which must not hitch.
	 */
	static final class RefreshRate {
		private Object source;
		private double hertz;

		/**
		 * @param from the display the window is on (its graphics configuration): the rate is read again when it is not the one of the last call
		 * @param read reads the refresh rate of that display, 0 or less when it does not say
		 * @return hertz, 0 when unknown
		 */
		synchronized double get(final Object from, final DoubleSupplier read) {
			if (this.source != from) {
				this.hertz = Math.max(0.0, read.getAsDouble());
				this.source = from;
			}
			return this.hertz;
		}
	}
}
