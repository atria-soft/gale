package org.atriasoft.gale.window;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceConfigurationError;

import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.junit.jupiter.api.Test;

/** The images of a window icon and the name of the application: what the window manager is given (headless). */
class WindowIconsTest {
	private static List<Integer> sizesOf(final List<BufferedImage> images) {
		final List<Integer> sizes = new ArrayList<>();
		for (final BufferedImage image : images) {
			assertEquals(image.getWidth(), image.getHeight(), "an icon image is square");
			sizes.add(image.getWidth());
		}
		return sizes;
	}

	@Test
	void theSizesAreTheUsualOnesSmallestFirst() {
		assertEquals(List.of(16, 32, 48, 64, 128, 256), WindowIcons.SIZES);
	}

	@Test
	void aRasterIsNeverScaledUp() {
		assertEquals(List.of(16, 32, 48, 64), WindowIcons.sizesFor(64, 64));
		assertEquals(List.of(16, 32, 48, 64, 128, 256), WindowIcons.sizesFor(512, 300));
		assertEquals(List.of(16, 32), WindowIcons.sizesFor(40, 20), "the longest side counts");
	}

	@Test
	void aRasterSmallerThanTheSmallestKeepsItsSize() {
		assertEquals(List.of(12), WindowIcons.sizesFor(12, 8));
		assertEquals(List.of(), WindowIcons.sizesFor(0, 0));
	}

	@Test
	void aScaledRasterGivesOneSquareImagePerSize() {
		final BufferedImage source = new BufferedImage(100, 50, BufferedImage.TYPE_INT_ARGB);
		assertEquals(List.of(16, 32, 48, 64), WindowIconsTest.sizesOf(WindowIcons.scaled(source)));
	}

	@Test
	void aWideRasterIsCenteredInATransparentSquare() {
		final BufferedImage source = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
		for (int yyy = 0; yyy < 32; yyy++) {
			for (int xxx = 0; xxx < 64; xxx++) {
				source.setRGB(xxx, yyy, 0xFFFF0000);
			}
		}
		final BufferedImage icon = WindowIcons.scaled(source).get(1);
		assertEquals(32, icon.getWidth());
		assertEquals(0, icon.getRGB(16, 2) >>> 24, "above the picture: transparent");
		assertEquals(255, icon.getRGB(16, 16) >>> 24, "in the picture: opaque");
		assertEquals(0, icon.getRGB(16, 30) >>> 24, "below the picture: transparent");
	}

	@Test
	void anSvgIsDrawnAtEverySize() {
		Gale.init();
		final List<BufferedImage> images = WindowIcons.load(new Uri("DATA", "window/icon.svg", "gale"));
		assertEquals(WindowIcons.SIZES, WindowIconsTest.sizesOf(images));
		final BufferedImage large = images.get(images.size() - 1);
		assertEquals(255, large.getRGB(128, 128) >>> 24, "the disc is opaque");
		assertEquals(0xFFFFFF, large.getRGB(128, 128) & 0xFFFFFF, "and white");
	}

	@Test
	void aMissingFileGivesNoIconAndNoFailure() {
		Gale.init();
		assertTrue(WindowIcons.load(new Uri("DATA", "window/missing.svg", "gale")).isEmpty());
		assertTrue(WindowIcons.load(new Uri("DATA", "window/missing.png", "gale")).isEmpty());
		assertTrue(WindowIcons.load(null).isEmpty());
	}

	@Test
	void aLinkageErrorOrAStackOverflowOfTheRendererGivesNoIcon() {
		final Uri source = new Uri("DATA", "window/icon.svg", "gale");
		assertTrue(WindowIcons.guarded(source, () -> {
			throw new NoClassDefFoundError("org/apache/batik/Missing");
		}).isEmpty());
		assertTrue(WindowIcons.guarded(source, () -> {
			throw new StackOverflowError();
		}).isEmpty());
		assertTrue(WindowIcons.guarded(source, () -> {
			throw new ServiceConfigurationError("bad provider");
		}).isEmpty());
		assertTrue(WindowIcons.guarded(source, () -> {
			throw new IOException("unreadable");
		}).isEmpty());
	}

	@Test
	void theSuffixTellsAnSvg() {
		assertTrue(WindowIcons.isSvg("icon.svg"));
		assertTrue(WindowIcons.isSvg("ICON.SVG"));
		assertFalse(WindowIcons.isSvg("icon.png"));
		assertFalse(WindowIcons.isSvg(null));
	}

	@Test
	void theApplicationNameIsTrimmedAndBlankIsNone() {
		assertEquals("Showcase", WindowIdentity.cleanName("  Showcase "));
		assertNull(WindowIdentity.cleanName("   "));
		assertNull(WindowIdentity.cleanName(null));
	}

	@Test
	void theConfigWithoutIconsHasAnEmptyListNotNull() {
		final WindowConfig config = new WindowConfig("t", new Vector2f(10, 10), null, -1, false, null, null);
		assertEquals(List.of(), config.icons());
		assertNull(config.applicationName());
	}

	@Test
	void theConfigAllowsTheScreenSaverUnlessItIsToldNot() {
		assertEquals(true, new WindowConfig("t", new Vector2f(10, 10), null, -1, false, null, null).screenSaverAllowed());
		assertEquals(true, new WindowConfig("t", new Vector2f(10, 10), null, -1).screenSaverAllowed());
		assertEquals(false, new WindowConfig("t", new Vector2f(10, 10), null, -1, false, null, null, false).screenSaverAllowed());
	}
}
