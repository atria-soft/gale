package org.atriasoft.gale.window;

import org.atriasoft.etk.Uri;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What tells the window manager which application a window belongs to: the application name (the class of the window, X11
 * {@code WM_CLASS}, to group the windows and match a {@code .desktop} file) and the icon (taskbar, title bar). They are
 * settings of the application, read when the window opens: {@link org.atriasoft.gale.Gale#setApplicationName} and
 * {@link org.atriasoft.gale.Gale#setIcon} set them before {@link org.atriasoft.gale.Gale#run}. The icon alone can change
 * afterwards ({@link org.atriasoft.gale.GaleApplication#setIcon}, straight to the window); a window class cannot. They belong
 * to one run: {@link #clear()} forgets them when it ends.
 */
public final class WindowIdentity {
	private static volatile String applicationName = null;
	private static volatile Uri icon = null;
	private static volatile String preferredWindow = null;
	/** Whether the screen saver may start: true unless a {@code main} said no (lot S5.1). */
	private static volatile boolean screenSaverAllowed = true;
	/** True once a run chose its window ({@link #windowChosen()}): a preference given after that comes too late. */
	private static volatile boolean windowChosen = false;
	private static final Logger LOGGER = LoggerFactory.getLogger(WindowIdentity.class);

	/**
	 * The name set by the application.
	 * @return the name, null when none (the toolkit then derives its own from the main class)
	 */
	public static String applicationName() {
		return WindowIdentity.applicationName;
	}

	/**
	 * Remember the name of the application.
	 * @param name the name, null or blank to forget it
	 */
	public static void applicationName(final String name) {
		WindowIdentity.applicationName = WindowIdentity.cleanName(name);
	}

	/**
	 * What a name becomes: trimmed, null when it is null or blank.
	 * @param name the name given by the application
	 * @return the name to give to the window system, null for none
	 */
	public static String cleanName(final String name) {
		if (name == null) {
			return null;
		}
		final String trimmed = name.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}

	/**
	 * The icon set by the application.
	 * @return the file (SVG or raster), null when none
	 */
	public static Uri icon() {
		return WindowIdentity.icon;
	}

	/**
	 * Remember the icon of the application.
	 * @param source the SVG or raster file, null to forget it
	 */
	public static void icon(final Uri source) {
		WindowIdentity.icon = source;
	}

	/**
	 * The window the application prefers, set by {@link org.atriasoft.gale.Gale#setPreferredWindow} from a {@code main} that has
	 * no {@link org.atriasoft.gale.GaleApplication} yet (ewol makes its own inside {@code Ewol.run}).
	 * @return the name of the window, null when none
	 */
	public static String preferredWindow() {
		return WindowIdentity.preferredWindow;
	}

	/**
	 * Remember the window the application prefers.
	 * @param name the name of the window ({@code sdl}, {@code headless}), null or blank to forget it
	 */
	public static void preferredWindow(final String name) {
		WindowIdentity.warnIfLate(name);
		WindowIdentity.preferredWindow = WindowIdentity.cleanName(name);
	}

	/**
	 * Whether the screen saver may start, as a {@code main} that holds no {@link org.atriasoft.gale.GaleApplication} said it.
	 * @return false when the {@code main} stopped it
	 */
	public static boolean screenSaverAllowed() {
		return WindowIdentity.screenSaverAllowed;
	}

	/**
	 * Remember whether the screen saver may start.
	 * @param allowed false to stop it
	 */
	public static void screenSaverAllowed(final boolean allowed) {
		WindowIdentity.screenSaverAllowed = allowed;
	}

	/**
	 * The run chose its window: from now on a preference is too late to count.
	 */
	public static void windowChosen() {
		WindowIdentity.windowChosen = true;
	}

	/**
	 * Tell, with one {@code WARN}, that a preference of window set after the window of the run was chosen cannot count for this run.
	 * @param name the preference set
	 */
	public static void warnIfLate(final String name) {
		if (WindowIdentity.windowChosen && cleanName(name) != null) {
			LOGGER.warn("The preferred window '{}' is set after Gale.run chose the window of this run: it is ignored (set it before Gale.run)",
					cleanName(name));
		}
	}

	/**
	 * Forget the name, the icon and the preferred window. The context that read them calls it when its run ends, so that a later run in the same JVM
	 * (tests, a launcher) does not inherit what the first one asked.
	 */
	public static void clear() {
		WindowIdentity.applicationName = null;
		WindowIdentity.icon = null;
		WindowIdentity.preferredWindow = null;
		WindowIdentity.screenSaverAllowed = true;
		WindowIdentity.windowChosen = false;
	}

	private WindowIdentity() {}
}
