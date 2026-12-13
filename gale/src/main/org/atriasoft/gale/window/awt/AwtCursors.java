package org.atriasoft.gale.window.awt;

import java.awt.Component;

import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.window.CursorImages;
import org.atriasoft.gale.window.CursorImages.Glyph;

/**
 * The mouse cursors of the AWT window: each {@link Cursor} of gale is one of the predefined cursors of AWT, or a shape drawn
 * here (AWT has no double arrow, no hand that grabs, no circle with a bar, and its only way to hide the cursor is an image).
 * The mapping is a switch over the whole enum, without a default: a value added to {@link Cursor} does not compile until it
 * is mapped here. The shapes are drawn by {@link CursorImages}, shared with the SDL window; making the AWT cursor of one needs a
 * screen, a headless AWT gets the default arrow.
 */
final class AwtCursors {
	/** What {@link #predefined} gives for a cursor that is drawn. */
	static final int NOT_PREDEFINED = -1;

	private final AwtNativeCursors natives = new AwtNativeCursors();

	/**
	 * The predefined AWT cursor of a cursor.
	 * @param cursor the cursor of gale
	 * @return one of the constants {@code AwtNativeCursors} constants, or {@link #NOT_PREDEFINED} when it is drawn
	 */
	static int predefined(final Cursor cursor) {
		return switch (cursor) {
			case arrow, leftArrow, info, help -> AwtNativeCursors.DEFAULT;
			case destroy, spray, crossHair -> AwtNativeCursors.CROSSHAIR;
			case cycle, wait -> AwtNativeCursors.WAIT;
			case text -> AwtNativeCursors.TEXT;
			case resizeUp -> AwtNativeCursors.N_RESIZE;
			case resizeDown -> AwtNativeCursors.S_RESIZE;
			case resizeLeft -> AwtNativeCursors.W_RESIZE;
			case resizeRight -> AwtNativeCursors.E_RESIZE;
			case cornerTopLeft -> AwtNativeCursors.NW_RESIZE;
			case cornerTopRight -> AwtNativeCursors.NE_RESIZE;
			case cornerButtomLeft -> AwtNativeCursors.SW_RESIZE;
			case cornerButtomRight -> AwtNativeCursors.SE_RESIZE;
			case pointer -> AwtNativeCursors.HAND;
			case move -> AwtNativeCursors.MOVE;
			case none, slideUpDown, slideLeftRight, grab, grabbing, notAllowed, resizeColumn, resizeRow, resizeNwSe,
					resizeNeSw -> NOT_PREDEFINED;
		};
	}

	/**
	 * The shape drawn for a cursor.
	 * @param cursor the cursor of gale
	 * @return the shape, null when the cursor is a predefined one of AWT ({@link #predefined})
	 */
	static Glyph glyph(final Cursor cursor) {
		return switch (cursor) {
			case none -> Glyph.TRANSPARENT;
			case grab -> Glyph.GRAB;
			case grabbing -> Glyph.GRABBING;
			case notAllowed -> Glyph.NOT_ALLOWED;
			case slideLeftRight, resizeColumn -> Glyph.COLUMN;
			case slideUpDown, resizeRow -> Glyph.ROW;
			case resizeNwSe -> Glyph.NW_SE;
			case resizeNeSw -> Glyph.NE_SW;
			case arrow, leftArrow, info, destroy, help, cycle, spray, wait, text, crossHair, resizeUp, resizeDown, resizeLeft,
					resizeRight, cornerTopLeft, cornerTopRight, cornerButtomLeft, cornerButtomRight, pointer, move -> null;
		};
	}

	/**
	 * Show a cursor over components (the window and its surface: a cursor of the surface hides the one of the window).
	 * @param cursor the cursor of gale
	 * @param components the components that show it
	 */
	void apply(final Cursor cursor, final Component... components) {
		final Glyph glyph = glyph(cursor);
		// the hand and the arrows point from their middle, the hidden cursor from its corner
		this.natives.apply(cursor.name(), predefined(cursor), size -> CursorImages.draw(glyph, size), glyph != Glyph.TRANSPARENT, components);
	}
}
