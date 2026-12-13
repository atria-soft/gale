package org.atriasoft.gale.window;

import java.awt.image.BufferedImage;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;

/**
 * What the application asks of its window before it opens.
 * @param title the title
 * @param size the size of the drawing surface, in pixels
 * @param position the top-left corner, absolute screen coordinates; null to let the window system (or the monitor) place it
 * @param monitorIndex the monitor to center the window on when no position is given, -1 for none
 * @param vsync whether the frames wait for the vertical blank ({@link VsyncSetting}, the property applied already)
 * @param applicationName the name that groups the windows of the application for the window manager (X11 {@code WM_CLASS}),
 *            null for the toolkit's own
 * @param icons the images of the window icon, smallest first ({@link WindowIcons}); empty for none
 * @param screenSaverAllowed whether the screen saver and the power saving of the display may start while the window is open (true
 *            is what an AWT window always did; false is for a game, whose player does not touch the keyboard for minutes)
 */
public record WindowConfig(String title, Vector2f size, Vector2f position, int monitorIndex, boolean vsync, String applicationName,
		List<BufferedImage> icons, boolean screenSaverAllowed) {
	/**
	 * With the screen saver allowed (the default of gale).
	 * @param title the title
	 * @param size the size of the drawing surface, in pixels
	 * @param position the top-left corner, null to let the window system place it
	 * @param monitorIndex the monitor to center the window on, -1 for none
	 * @param vsync whether the frames wait for the vertical blank
	 * @param applicationName the name of the application for the window manager, null for none
	 * @param icons the images of the icon, null for none
	 */
	public WindowConfig(final String title, final Vector2f size, final Vector2f position, final int monitorIndex, final boolean vsync,
			final String applicationName, final List<BufferedImage> icons) {
		this(title, size, position, monitorIndex, vsync, applicationName, icons, true);
	}

	/**
	 * Without a name nor an icon.
	 * @param title the title
	 * @param size the size of the drawing surface, in pixels
	 * @param position the top-left corner, null to let the window system place it
	 * @param monitorIndex the monitor to center the window on, -1 for none
	 * @param vsync whether the frames wait for the vertical blank
	 */
	public WindowConfig(final String title, final Vector2f size, final Vector2f position, final int monitorIndex,
			final boolean vsync) {
		this(title, size, position, monitorIndex, vsync, null, List.of());
	}

	/**
	 * Without vertical sync (the default of gale), a name nor an icon.
	 * @param title the title
	 * @param size the size of the drawing surface, in pixels
	 * @param position the top-left corner, null to let the window system place it
	 * @param monitorIndex the monitor to center the window on, -1 for none
	 */
	public WindowConfig(final String title, final Vector2f size, final Vector2f position, final int monitorIndex) {
		this(title, size, position, monitorIndex, false);
	}

	/**
	 * A null list of icons is no icon.
	 * @param title the title
	 * @param size the size of the drawing surface, in pixels
	 * @param position the top-left corner, null to let the window system place it
	 * @param monitorIndex the monitor to center the window on, -1 for none
	 * @param vsync whether the frames wait for the vertical blank
	 * @param applicationName the name of the application for the window manager, null for none
	 * @param icons the images of the icon, null for none
	 * @param screenSaverAllowed whether the screen saver may start
	 */
	public WindowConfig {
		icons = icons == null ? List.of() : List.copyOf(icons);
	}
}
