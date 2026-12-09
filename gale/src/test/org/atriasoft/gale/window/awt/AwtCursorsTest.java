package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.window.awt.AwtCursors.Glyph;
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

	private static int opaquePixels(final BufferedImage image) {
		int count = 0;
		for (int y = 0; y < image.getHeight(); y++) {
			for (int x = 0; x < image.getWidth(); x++) {
				if ((image.getRGB(x, y) >>> 24) != 0) {
					count++;
				}
			}
		}
		return count;
	}

	@Test
	void theHiddenCursorIsFullyTransparentAndTheOthersAreDrawn() {
		assertEquals(0, opaquePixels(AwtCursors.draw(Glyph.TRANSPARENT, 32)));
		final Set<Integer> distinct = new HashSet<>();
		for (final Glyph glyph : Glyph.values()) {
			if (glyph == Glyph.TRANSPARENT) {
				continue;
			}
			final BufferedImage image = AwtCursors.draw(glyph, 32);
			assertEquals(32, image.getWidth());
			final int pixels = opaquePixels(image);
			assertTrue(pixels > 40, glyph + " draws something: " + pixels);
			assertTrue(pixels < 32 * 32 * 3 / 4, glyph + " leaves the background: " + pixels);
			distinct.add(Arrays.hashCode(image.getRGB(0, 0, 32, 32, null, 0, 32)));
		}
		assertEquals(Glyph.values().length - 1, distinct.size(), "each shape looks different");
	}

	@Test
	void aShapeIsDrawnAtAnySize() {
		assertEquals(48, AwtCursors.draw(Glyph.GRAB, 48).getWidth());
		assertTrue(opaquePixels(AwtCursors.draw(Glyph.NW_SE, 64)) > opaquePixels(AwtCursors.draw(Glyph.NW_SE, 32)));
	}
}
