package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** The window class and the icon of an AWT window: what can be checked without a screen. */
class AwtIdentityTest {
	@Test
	void noNameAsksNothing() {
		assertEquals(AwtIdentity.ClassResult.NOT_ASKED, AwtIdentity.applyClassName(null));
	}

	@Test
	void aHeadlessToolkitHasNoX11ClassAndDoesNotFail() {
		Assumptions.assumeTrue(GraphicsEnvironment.isHeadless(), "the tests run headless");
		assertEquals(AwtIdentity.ClassResult.NOT_X11, AwtIdentity.applyClassName("Showcase"));
	}

	@Test
	void noIconLeavesTheWindowAlone() {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "a Frame needs a screen");
		final Frame frame = new Frame();
		try {
			AwtIdentity.applyIcons(frame, List.of());
			assertEquals(0, frame.getIconImages().size());
		} finally {
			frame.dispose();
		}
	}

	@Test
	void anEmptyListTakesTheIconOffAWindowThatHadOne() {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "a Frame needs a screen");
		final Frame frame = new Frame();
		try {
			AwtIdentity.applyIcons(frame, List.of(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)));
			assertEquals(1, frame.getIconImages().size());
			AwtIdentity.applyIcons(frame, List.of());
			assertEquals(0, frame.getIconImages().size());
		} finally {
			frame.dispose();
		}
	}

	@Test
	void theAdviceNamesTheOpenToAdd() {
		assertEquals("--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED", AwtIdentity.OPENS_ADVICE);
	}
}
