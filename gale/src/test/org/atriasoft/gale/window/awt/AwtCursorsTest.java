package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.window.CursorImages.Glyph;
import org.junit.jupiter.api.Test;

/** Each cursor of gale is an AWT predefined cursor or a drawn shape, never nothing (no window needed). */
class AwtCursorsTest {
	@Test
	void everyCursorHasExactlyOneAwtCursor() {
		for (final Cursor cursor : Cursor.values()) {
			final boolean predefined = AwtCursors.predefined(cursor) != AwtCursors.NOT_PREDEFINED;
			final boolean drawn = AwtCursors.glyph(cursor) != null;
			assertTrue(predefined ^ drawn, cursor + " must be a predefined cursor or a drawn one, and not both");
		}
	}

	@Test
	void thePredefinedCursorsAreValidAwtConstants() {
		for (final Cursor cursor : Cursor.values()) {
			final int constant = AwtCursors.predefined(cursor);
			if (constant != AwtCursors.NOT_PREDEFINED) {
				assertTrue(AwtNativeCursors.isPredefined(constant), cursor + " -> " + constant);
			}
		}
	}

	@Test
	void theShapesOfTheResizesAreTheNaturalOnes() {
		assertEquals(AwtNativeCursors.TEXT, AwtCursors.predefined(Cursor.text));
		assertEquals(AwtNativeCursors.HAND, AwtCursors.predefined(Cursor.pointer));
		assertEquals(AwtNativeCursors.MOVE, AwtCursors.predefined(Cursor.move));
		assertEquals(AwtNativeCursors.NW_RESIZE, AwtCursors.predefined(Cursor.cornerTopLeft));
		assertEquals(AwtNativeCursors.SE_RESIZE, AwtCursors.predefined(Cursor.cornerButtomRight));
		assertEquals(Glyph.TRANSPARENT, AwtCursors.glyph(Cursor.none));
		assertEquals(Glyph.COLUMN, AwtCursors.glyph(Cursor.resizeColumn));
		assertEquals(Glyph.COLUMN, AwtCursors.glyph(Cursor.slideLeftRight));
		assertEquals(Glyph.ROW, AwtCursors.glyph(Cursor.resizeRow));
		assertNull(AwtCursors.glyph(Cursor.arrow));
	}
}
