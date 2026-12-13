package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.IllegalComponentStateException;
import java.awt.Window;

import javax.swing.JFrame;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The full screen of the AWT window never throws (a shown frame cannot be made undecorated, which killed the game), reports the
 * state it really has, and a refusal leaves the window as it was.
 */
class AwtFullScreenTest {

	/** A screen with the behaviour of the test. */
	private static final class FakeScreen implements AwtFullScreen.Screen {
		boolean supported = true;
		boolean filled = false;
		/** What fill() does: it fills, does nothing, or throws. */
		String mode = "fills";
		int calls = 0;

		@Override
		public boolean isFullScreenSupported() {
			return this.supported;
		}

		@Override
		public boolean isFilled() {
			return this.filled;
		}

		@Override
		public void fill(final boolean fill) {
			this.calls++;
			switch (this.mode) {
				case "fills" -> this.filled = fill;
				case "ignores" -> {
				}
				case "throws" -> throw new IllegalComponentStateException("The frame is displayable.");
				default -> throw new IllegalStateException(this.mode);
			}
		}
	}

	@Test
	void entersAndLeaves() {
		final FakeScreen screen = new FakeScreen();
		assertTrue(AwtFullScreen.apply(screen, true));
		assertTrue(screen.filled);
		assertFalse(AwtFullScreen.apply(screen, false));
		assertFalse(screen.filled);
	}

	@Test
	void aStateThatIsAlreadyThereCallsNothing() {
		final FakeScreen screen = new FakeScreen();
		assertFalse(AwtFullScreen.apply(screen, false));
		screen.filled = true;
		assertTrue(AwtFullScreen.apply(screen, true));
		assertEquals(0, screen.calls);
	}

	@Test
	void theExceptionOfTheToolkitIsNotThrownAndTheStateIsTheRealOne() {
		final FakeScreen screen = new FakeScreen();
		screen.mode = "throws";
		assertDoesNotThrow(() -> assertFalse(AwtFullScreen.apply(screen, true)));
		screen.filled = true;
		assertDoesNotThrow(() -> assertTrue(AwtFullScreen.apply(screen, false)), "leaving failed: the window is still full screen");
		screen.mode = "bug";
		assertDoesNotThrow(() -> AwtFullScreen.apply(screen, false));
	}

	@Test
	void aScreenThatCannotIsOffWithoutBeingAsked() {
		final FakeScreen screen = new FakeScreen();
		screen.supported = false;
		assertFalse(AwtFullScreen.apply(screen, true));
		assertEquals(0, screen.calls);
	}

	@Test
	void aScreenThatIgnoresTheRequestReportsOff() {
		final FakeScreen screen = new FakeScreen();
		screen.mode = "ignores";
		assertFalse(AwtFullScreen.apply(screen, true));
		screen.filled = true;
		assertTrue(AwtFullScreen.apply(screen, false), "it did not leave: the state says so");
	}

	/**
	 * The real toolkit with a frame that is shown, as the game has it: where the old code threw. It opens a window on the screen of
	 * the session, so it only runs when asked ({@code -Dgale.test.realScreen=true}, on a virtual screen of one's own).
	 */
	@Test
	void aShownFrameDoesNotThrow() throws Exception {
		Assumptions.assumeTrue(Boolean.getBoolean("gale.test.realScreen") && !GraphicsEnvironment.isHeadless(),
				"opens a window: -Dgale.test.realScreen=true on a virtual screen (the smoke run of the game covers it)");
		final JFrame frame = new JFrame("full screen");
		try {
			frame.setSize(320, 200);
			frame.setVisible(true);
			final Window window = frame;
			final AwtFullScreen.Screen screen = AwtFullScreen.of(frame.getGraphicsConfiguration().getDevice(), window);
			final Dimension before = frame.getSize();
			assertDoesNotThrow(() -> AwtFullScreen.apply(screen, true));
			assertEquals(screen.isFullScreenSupported(), AwtFullScreen.apply(screen, true), "it fills the screen when the screen can");
			assertEquals(screen.isFullScreenSupported(), screen.isFilled(), "the state it says is the one it has");
			assertDoesNotThrow(() -> assertFalse(AwtFullScreen.apply(screen, false)));
			assertFalse(screen.isFilled());
			assertEquals(before, frame.getSize(), "the window it had comes back");
		} finally {
			frame.dispose();
		}
	}
}
