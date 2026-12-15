package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.window.CursorImages.Glyph;

/**
 * The cursors of the SDL window (lot S5.1, doc/SDL_S5.md section 2.1): each {@link Cursor} of gale is one of the 20 cursors of the
 * theme of the system that SDL3 names, the hidden cursor, or a shape drawn by {@code CursorImages} (the two hands, the arrow that points left, the arrows with an "i" and a "?": SDL has none).
 * Pure, no SDL needed. The mapping is a {@code switch} over the whole enum, without a default: a value added to {@link Cursor} does
 * not compile until it is mapped here.
 */
final class SdlCursors {
	/** What {@link #system} gives for {@link Cursor#none}: SDL hides the cursor. */
	static final int HIDDEN = -1;
	/** What {@link #system} gives for a cursor that is drawn ({@link #glyph}). */
	static final int DRAWN = -2;
	/** The side of the image of a drawn cursor, in pixels (the pointing spot is its middle, the tip for the arrows: {@code CursorImages.hotspotX}). */
	static final int DRAWN_SIZE = 32;

	private SdlCursors() {
	}

	/**
	 * The system cursor of SDL that stands for a cursor.
	 * @param cursor the cursor of gale
	 * @return one of the {@code Sdl.SYSTEM_CURSOR_*} values, {@link #HIDDEN} or {@link #DRAWN}
	 */
	static int system(final Cursor cursor) {
		return switch (cursor) {
			case arrow -> Sdl.SYSTEM_CURSOR_DEFAULT;
			case destroy, spray, crossHair -> Sdl.SYSTEM_CURSOR_CROSSHAIR;
			case cycle -> Sdl.SYSTEM_CURSOR_PROGRESS;
			case wait -> Sdl.SYSTEM_CURSOR_WAIT;
			case text -> Sdl.SYSTEM_CURSOR_TEXT;
			case slideUpDown, resizeRow -> Sdl.SYSTEM_CURSOR_NS_RESIZE;
			case slideLeftRight, resizeColumn -> Sdl.SYSTEM_CURSOR_EW_RESIZE;
			case resizeUp -> Sdl.SYSTEM_CURSOR_N_RESIZE;
			case resizeDown -> Sdl.SYSTEM_CURSOR_S_RESIZE;
			case resizeLeft -> Sdl.SYSTEM_CURSOR_W_RESIZE;
			case resizeRight -> Sdl.SYSTEM_CURSOR_E_RESIZE;
			case cornerTopLeft -> Sdl.SYSTEM_CURSOR_NW_RESIZE;
			case cornerTopRight -> Sdl.SYSTEM_CURSOR_NE_RESIZE;
			case cornerButtomLeft -> Sdl.SYSTEM_CURSOR_SW_RESIZE;
			case cornerButtomRight -> Sdl.SYSTEM_CURSOR_SE_RESIZE;
			case pointer -> Sdl.SYSTEM_CURSOR_POINTER;
			case move -> Sdl.SYSTEM_CURSOR_MOVE;
			case notAllowed -> Sdl.SYSTEM_CURSOR_NOT_ALLOWED;
			case resizeNwSe -> Sdl.SYSTEM_CURSOR_NWSE_RESIZE;
			case resizeNeSw -> Sdl.SYSTEM_CURSOR_NESW_RESIZE;
			case none -> HIDDEN;
			case grab, grabbing, leftArrow, info, help -> DRAWN;
		};
	}

	/**
	 * The shape drawn for a cursor.
	 * @param cursor the cursor of gale
	 * @return the shape, null when the cursor is a system one or hidden ({@link #system})
	 */
	static Glyph glyph(final Cursor cursor) {
		return switch (cursor) {
			case grab -> Glyph.GRAB;
			case grabbing -> Glyph.GRABBING;
			case leftArrow -> Glyph.LEFT_ARROW;
			case info -> Glyph.INFO;
			case help -> Glyph.HELP;
			case arrow, destroy, spray, crossHair, cycle, wait, text, slideUpDown, resizeRow, slideLeftRight, resizeColumn,
					resizeUp, resizeDown, resizeLeft, resizeRight, cornerTopLeft, cornerTopRight, cornerButtomLeft, cornerButtomRight, pointer, move,
					notAllowed, resizeNwSe, resizeNeSw, none -> null;
		};
	}
}
