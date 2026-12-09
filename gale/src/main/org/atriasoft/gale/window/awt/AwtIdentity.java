package org.atriasoft.gale.window.awt;

import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.Taskbar;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the window manager reads to recognize the application behind an AWT window: the class of the window (X11
 * {@code WM_CLASS}) and the icon.
 * <p>
 * AWT has no API for the class: under X11 it comes from the private static field {@code awtAppClassName} of
 * {@code sun.awt.X11.XToolkit}, which the toolkit fills from the name of the main class when it is created and reads when a
 * window is made. Setting it takes {@code --add-opens java.desktop/sun.awt.X11=ALL-UNNAMED} on the command line of the JVM (or
 * {@code Add-Opens: java.desktop/sun.awt.X11} in the manifest of an executable jar). Without it the class stays the toolkit's
 * and one line is logged: the window works, the window manager just groups it by the name of the main class.
 */
final class AwtIdentity {
	private static final Logger LOGGER = LoggerFactory.getLogger(AwtIdentity.class);
	private static final String X_TOOLKIT = "sun.awt.X11.XToolkit";
	private static final String CLASS_FIELD = "awtAppClassName";
	/** The line the application reads when the class can not be set. */
	static final String OPENS_ADVICE = "--add-opens java.desktop/sun.awt.X11=ALL-UNNAMED";

	/** How setting the class went. */
	enum ClassResult {
		/** Nothing asked. */
		NOT_ASKED,
		/** The toolkit is not the X11 one (Windows, macOS, headless): its windows have no X11 class. */
		NOT_X11,
		/** The JVM does not open {@code sun.awt.X11}: the class stays the toolkit's. */
		NOT_OPEN,
		/** The class is set, the next windows carry it. */
		SET
	}

	/**
	 * Set the class of the windows made from now on. Call it before the first window is made, and once the toolkit exists
	 * (this makes it).
	 * @param name the application name, null for none
	 * @return what happened
	 */
	static ClassResult applyClassName(final String name) {
		if (name == null) {
			return ClassResult.NOT_ASKED;
		}
		if (GraphicsEnvironment.isHeadless()) {
			return ClassResult.NOT_X11;
		}
		final Toolkit toolkit = Toolkit.getDefaultToolkit();
		if (!AwtIdentity.X_TOOLKIT.equals(toolkit.getClass().getName())) {
			LOGGER.debug("The AWT toolkit is {}, not the X11 one: no window class to set", toolkit.getClass().getName());
			return ClassResult.NOT_X11;
		}
		try {
			final Field field = toolkit.getClass().getDeclaredField(AwtIdentity.CLASS_FIELD);
			field.setAccessible(true);
			field.set(null, name);
			return ClassResult.SET;
		} catch (final ReflectiveOperationException | RuntimeException ex) {
			// InaccessibleObjectException (the package is not opened), SecurityException, a field gone from a newer JDK
			LOGGER.warn("The window class '{}' is not set ({}): start the JVM with {} so that the window manager groups the windows",
					name, ex.getClass().getSimpleName(), AwtIdentity.OPENS_ADVICE);
			return ClassResult.NOT_OPEN;
		}
	}

	/**
	 * Give the images of the icon to a window and, where the system has one, to its taskbar or dock.
	 * @param window the window
	 * @param icons the images, smallest first; empty gives back the default icon of the window (the taskbar is left as it is)
	 */
	static void applyIcons(final Window window, final List<BufferedImage> icons) {
		if (icons.isEmpty()) {
			window.setIconImages(List.of());
			return;
		}
		window.setIconImages(new ArrayList<Image>(icons));
		try {
			if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_IMAGE)) {
				Taskbar.getTaskbar().setIconImage(icons.get(icons.size() - 1));
			}
		} catch (final UnsupportedOperationException | SecurityException ex) {
			LOGGER.debug("The taskbar takes no icon: {}", ex.toString());
		}
	}

	private AwtIdentity() {}
}
