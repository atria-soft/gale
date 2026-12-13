package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.atriasoft.gale.window.CursorImages.Glyph;
import org.junit.jupiter.api.Test;

/** The shapes the windows draw themselves: images without a screen (lot S5.1: moved from the test of the AWT cursors, the SDL window draws two). */
class CursorImagesTest {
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
		assertEquals(0, opaquePixels(CursorImages.draw(Glyph.TRANSPARENT, 32)));
		final Set<Integer> distinct = new HashSet<>();
		for (final Glyph glyph : Glyph.values()) {
			if (glyph == Glyph.TRANSPARENT) {
				continue;
			}
			final BufferedImage image = CursorImages.draw(glyph, 32);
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
		assertEquals(48, CursorImages.draw(Glyph.GRAB, 48).getWidth());
		assertTrue(opaquePixels(CursorImages.draw(Glyph.NW_SE, 64)) > opaquePixels(CursorImages.draw(Glyph.NW_SE, 32)));
	}
}
