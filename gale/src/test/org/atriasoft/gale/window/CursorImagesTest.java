package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import javax.imageio.ImageIO;

import org.atriasoft.gale.window.CursorImages.Glyph;
import org.junit.jupiter.api.Test;

/** The shapes the windows draw themselves: images without a screen (lot S5.1, the SDL window draws two). */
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
	void theArrowsPointFromTheirTip() {
		for (final Glyph glyph : new Glyph[] {Glyph.LEFT_ARROW, Glyph.INFO, Glyph.HELP}) {
			final BufferedImage image = CursorImages.draw(glyph, 32);
			final int x = CursorImages.hotspotX(glyph, 32);
			final int y = CursorImages.hotspotY(glyph, 32);
			assertTrue((image.getRGB(x, y) >>> 24) != 0, glyph + " has a pixel at its hotspot " + x + "," + y);
			assertTrue(x < 8, glyph + " hotspot is at the left: " + x);
		}
		assertEquals(16, CursorImages.hotspotX(Glyph.GRAB, 32));
		assertEquals(16, CursorImages.hotspotY(Glyph.GRABBING, 32));
		assertEquals(16, CursorImages.hotspotY(Glyph.LEFT_ARROW, 32));
	}

	/** Writes the new shapes (and a hand) scaled 4 times to target/cursors, to look at them. */
	@Test
	void theShapesCanBeLookedAt() throws IOException {
		final Path dir = Path.of("target", "cursors");
		Files.createDirectories(dir);
		for (final Glyph glyph : new Glyph[] {Glyph.LEFT_ARROW, Glyph.INFO, Glyph.HELP, Glyph.GRAB}) {
			final BufferedImage small = CursorImages.draw(glyph, 32);
			final BufferedImage big = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
			final Graphics2D g = big.createGraphics();
			try {
				g.setColor(new Color(200, 200, 200));
				g.fillRect(0, 0, 128, 128);
				g.drawImage(small, 0, 0, 128, 128, null);
			} finally {
				g.dispose();
			}
			final Path file = dir.resolve(glyph.name().toLowerCase() + ".png");
			assertTrue(ImageIO.write(big, "png", file.toFile()), glyph + " has a PNG writer");
			final BufferedImage back = ImageIO.read(file.toFile());
			assertEquals(128, back.getWidth(), glyph + " is written at 4 times its size");
			final int grey = new Color(200, 200, 200).getRGB();
			int drawn = 0;
			for (int y = 0; y < back.getHeight(); y++) {
				for (int x = 0; x < back.getWidth(); x++) {
					if (back.getRGB(x, y) != grey) {
						drawn++;
					}
				}
			}
			assertTrue(drawn > 40 * 16, glyph + " is drawn on the grey: " + drawn);
		}
	}

	@Test
	void aShapeIsDrawnAtAnySize() {
		assertEquals(48, CursorImages.draw(Glyph.GRAB, 48).getWidth());
		assertTrue(opaquePixels(CursorImages.draw(Glyph.NW_SE, 64)) > opaquePixels(CursorImages.draw(Glyph.NW_SE, 32)));
	}
}
