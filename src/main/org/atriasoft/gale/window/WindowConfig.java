package org.atriasoft.gale.window;

import org.atriasoft.etk.math.Vector2f;

/**
 * What the application asks of its window before it opens.
 * @param title the title
 * @param size the size of the drawing surface, in pixels
 * @param position the top-left corner, absolute screen coordinates; null to let the window system (or the monitor) place it
 * @param monitorIndex the monitor to center the window on when no position is given, -1 for none
 * @param vsync whether the frames wait for the vertical blank ({@link VsyncSetting}, the property applied already)
 */
public record WindowConfig(String title, Vector2f size, Vector2f position, int monitorIndex, boolean vsync) {
	/**
	 * Without vertical sync (the default of gale).
	 * @param title the title
	 * @param size the size of the drawing surface, in pixels
	 * @param position the top-left corner, null to let the window system place it
	 * @param monitorIndex the monitor to center the window on, -1 for none
	 */
	public WindowConfig(final String title, final Vector2f size, final Vector2f position, final int monitorIndex) {
		this(title, size, position, monitorIndex, false);
	}
}
