package org.atriasoft.gale.window.awt;

import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Toolkit;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * The cursors of AWT, made once. {@link AwtCursors} maps the cursors of gale on these: both are named {@code Cursor}, so
 * the one of AWT is kept in this class, which never sees the one of gale, and the other does not need a qualified name.
 */
final class AwtNativeCursors {
	static final int DEFAULT = Cursor.DEFAULT_CURSOR;
	static final int CROSSHAIR = Cursor.CROSSHAIR_CURSOR;
	static final int WAIT = Cursor.WAIT_CURSOR;
	static final int TEXT = Cursor.TEXT_CURSOR;
	static final int N_RESIZE = Cursor.N_RESIZE_CURSOR;
	static final int S_RESIZE = Cursor.S_RESIZE_CURSOR;
	static final int W_RESIZE = Cursor.W_RESIZE_CURSOR;
	static final int E_RESIZE = Cursor.E_RESIZE_CURSOR;
	static final int NW_RESIZE = Cursor.NW_RESIZE_CURSOR;
	static final int NE_RESIZE = Cursor.NE_RESIZE_CURSOR;
	static final int SW_RESIZE = Cursor.SW_RESIZE_CURSOR;
	static final int SE_RESIZE = Cursor.SE_RESIZE_CURSOR;
	static final int HAND = Cursor.HAND_CURSOR;
	static final int MOVE = Cursor.MOVE_CURSOR;

	/** The side of the grid the shapes are drawn on, in pixels. */
	private static final int GRID = 32;

	private final Map<String, Cursor> made = new HashMap<>();

	/**
	 * Whether a number is one of the predefined cursors of AWT.
	 * @param constant the number
	 * @return true when AWT knows it
	 */
	static boolean isPredefined(final int constant) {
		return constant >= Cursor.DEFAULT_CURSOR && constant <= Cursor.MOVE_CURSOR && Cursor.getPredefinedCursor(constant) != null;
	}

	/**
	 * Show a cursor over components (the window and its surface: a cursor of the surface hides the one of the window).
	 * @param name the name of the cursor, the key of the cache
	 * @param predefined the predefined cursor, or {@link AwtCursors#NOT_PREDEFINED} when the cursor is drawn
	 * @param drawer draws the cursor on an image of the given side, used when it is not predefined
	 * @param hotInMiddle whether the point of the cursor is the middle of the image (else its corner)
	 * @param components the components that show it
	 */
	void apply(final String name, final int predefined, final IntFunction<BufferedImage> drawer, final boolean hotInMiddle,
			final Component... components) {
		Cursor shown = this.made.get(name);
		if (shown == null) {
			shown = make(name, predefined, drawer, hotInMiddle);
			this.made.put(name, shown);
		}
		for (final Component component : components) {
			component.setCursor(shown);
		}
	}

	private static Cursor make(final String name, final int predefined, final IntFunction<BufferedImage> drawer,
			final boolean hotInMiddle) {
		if (predefined != AwtCursors.NOT_PREDEFINED) {
			return Cursor.getPredefinedCursor(predefined);
		}
		// no screen: AWT cannot make an image cursor, the default arrow stays
		if (GraphicsEnvironment.isHeadless()) {
			return Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR);
		}
		final Toolkit toolkit = Toolkit.getDefaultToolkit();
		final Dimension best = toolkit.getBestCursorSize(GRID, GRID);
		final int size = best.width > 0 && best.height > 0 ? Math.min(best.width, best.height) : GRID;
		final int hot = hotInMiddle ? size / 2 : 0;
		return toolkit.createCustomCursor(drawer.apply(size), new Point(hot, hot), "gale-" + name);
	}
}
