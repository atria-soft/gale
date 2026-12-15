package org.atriasoft.gale.window.sdl;

/**
 * Where a window goes on a display once its size is known, without SDL: centred in the usable bounds of the display (what the taskbar, the
 * dock and the panels leave), then kept inside them, decorations included (a title bar above the top of the screen cannot be grabbed).
 * The window is made small and centred, then the application sets the size of the player's settings: without this the larger window
 * keeps its top left corner and overflows a small screen. A window that was centred stays centred when it is resized; one the player moved is only kept inside the bounds.
 */
final class SdlPlacement {
	private SdlPlacement() {}

	/**
	 * Whether a window with these {@code SDL_WindowFlags} may be placed after a resize: a full screen, a maximized or a minimized window
	 * has its place from the window system, and moving it would fight that.
	 * @param flags the flags of the window ({@code SDL_GetWindowFlags})
	 * @return false for a full screen, maximized or minimized window
	 */
	static boolean mayPlace(final long flags) {
		return (flags & (Sdl.WINDOW_FULLSCREEN | Sdl.WINDOW_MAXIMIZED | Sdl.WINDOW_MINIMIZED)) == 0;
	}

	/**
	 * The position (of the client area, as {@code SDL_SetWindowPosition} takes it) that centres the window, decorations included, in the
	 * usable bounds, then keeps it inside: a window larger than the bounds has its top left decorations on the top left corner.
	 * @param width the width of the client area
	 * @param height the height of the client area
	 * @param borders top, left, bottom and right decorations, null for none
	 * @param usable x, y, width and height of the usable bounds
	 * @return x and y
	 */
	static int[] centred(final int width, final int height, final int[] borders, final int[] usable) {
		final int[] b = SdlPlacement.borders(borders);
		final int outerWidth = width + b[1] + b[3];
		final int outerHeight = height + b[0] + b[2];
		final int x = usable[0] + (usable[2] - outerWidth) / 2 + b[1];
		final int y = usable[1] + (usable[3] - outerHeight) / 2 + b[0];
		return SdlPlacement.clamped(x, y, width, height, borders, usable);
	}

	/**
	 * The position nearest to {@code (x, y)} that keeps the whole window, decorations included, in the usable bounds; a window larger
	 * than the bounds is put on their top left corner (its title bar and its left side stay reachable).
	 * @param x the left of the client area
	 * @param y the top of the client area
	 * @param width the width of the client area
	 * @param height the height of the client area
	 * @param borders top, left, bottom and right decorations, null for none
	 * @param usable x, y, width and height of the usable bounds
	 * @return x and y
	 */
	static int[] clamped(final int x, final int y, final int width, final int height, final int[] borders, final int[] usable) {
		final int[] b = SdlPlacement.borders(borders);
		return new int[] { SdlPlacement.clamp(x, usable[0] + b[1], usable[0] + usable[2] - b[3] - width),
				SdlPlacement.clamp(y, usable[1] + b[0], usable[1] + usable[3] - b[2] - height) };
	}

	/** How far, in pixels, a window may be from a centre and still count as centred (the window systems round, and decorations differ by a pixel or two). */
	static final int TOLERANCE = 3;

	/**
	 * Whether a window sits where gale or SDL centres a window of its size: the centre of the display bounds or of the usable bounds, of the
	 * client area (what {@code SDL_WINDOWPOS_CENTERED} does) or with its decorations. A window the player dragged is not, and is only kept
	 * inside the bounds when it is resized.
	 * @param x the left of the client area
	 * @param y the top of the client area
	 * @param width the width of the client area
	 * @param height the height of the client area
	 * @param borders top, left, bottom and right decorations, null for none
	 * @param bounds the bounds to compare with, each x, y, width and height (the display, the usable part of it)
	 * @return true when it is centred in one of them
	 */
	static boolean isCentred(final int x, final int y, final int width, final int height, final int[] borders, final int[]... bounds) {
		for (final int[] area : bounds) {
			final int[][] candidates = { { area[0] + (area[2] - width) / 2, area[1] + (area[3] - height) / 2 }, SdlPlacement.centred(width, height, borders, area) };
			for (final int[] candidate : candidates) {
				if (Math.abs(candidate[0] - x) <= SdlPlacement.TOLERANCE && Math.abs(candidate[1] - y) <= SdlPlacement.TOLERANCE) {
					return true;
				}
			}
		}
		return false;
	}

	/** {@code value} between {@code low} and {@code high}; {@code low} wins when there is no room. */
	private static int clamp(final int value, final int low, final int high) {
		return Math.max(low, Math.min(value, high));
	}

	private static int[] borders(final int[] borders) {
		return borders == null || borders.length < 4 ? new int[4] : borders;
	}
}
