package org.atriasoft.gale.window.awt;

import java.awt.AWTError;
import java.awt.GraphicsDevice;
import java.awt.Window;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The full screen of the AWT window: the window handed to the screen it is on ({@link GraphicsDevice#setFullScreenWindow}), which
 * takes it over without a change of its decoration (a window that is shown cannot be made undecorated: AWT throws). Whatever the
 * toolkit does, it never throws out of here: a refusal is logged and the window keeps its state, which the result says.
 */
final class AwtFullScreen {
	private static final Logger LOGGER = LoggerFactory.getLogger(AwtFullScreen.class);

	/** What the full screen needs of a screen and its window: the real one is a {@link GraphicsDevice}, a test makes its own. */
	interface Screen {
		/** @return true when the screen can show a window full screen */
		boolean isFullScreenSupported();

		/** @return true when the window fills the screen */
		boolean isFilled();

		/**
		 * @param fill true to have the window fill the screen, false to give it back
		 */
		void fill(boolean fill);
	}

	private AwtFullScreen() {
	}

	/**
	 * The screen as AWT gives it.
	 * @param device the graphics device the window is on
	 * @param window the window
	 * @return the screen
	 */
	static Screen of(final GraphicsDevice device, final Window window) {
		Objects.requireNonNull(device, "device");
		Objects.requireNonNull(window, "window");
		return new Screen() {
			@Override
			public boolean isFullScreenSupported() {
				return device.isFullScreenSupported();
			}

			@Override
			public boolean isFilled() {
				return device.getFullScreenWindow() == window;
			}

			@Override
			public void fill(final boolean fill) {
				device.setFullScreenWindow(fill ? window : null);
			}
		};
	}

	/**
	 * Enter or leave the full screen. Never throws.
	 * @param screen the screen the window is on
	 * @param wanted true to fill the screen, false to give it back
	 * @return whether the window fills the screen now: the state it has, which is not the wanted one when the toolkit refused
	 */
	static boolean apply(final Screen screen, final boolean wanted) {
		try {
			final boolean now = screen.isFilled();
			if (now == wanted) {
				return now;
			}
			if (wanted && !screen.isFullScreenSupported()) {
				LOGGER.warn("The screen of the AWT window cannot show a window full screen: the window keeps its size (SDL does, --window=sdl)");
				return false;
			}
			screen.fill(wanted);
			final boolean reached = screen.isFilled();
			if (reached != wanted) {
				LOGGER.warn("The screen of the AWT window did not {} full screen: the window keeps its state", wanted ? "enter" : "leave");
			}
			return reached;
		} catch (final RuntimeException | AWTError ex) {
			LOGGER.warn("Full screen {} failed in AWT: the window keeps its state", wanted ? "on" : "off", ex);
			try {
				return screen.isFilled();
			} catch (final RuntimeException | AWTError again) {
				return false;
			}
		}
	}
}
