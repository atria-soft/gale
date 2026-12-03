package org.atriasoft.gale.window;

import org.atriasoft.etk.math.Vector2f;

/**
 * What the application asks of its window before it opens.
 * @param title the title
 * @param size the size of the drawing surface, in pixels
 * @param position the top-left corner, absolute screen coordinates; null to let the window system (or the monitor) place it
 * @param monitorIndex the monitor to center the window on when no position is given, -1 for none
 */
public record WindowConfig(String title, Vector2f size, Vector2f position, int monitorIndex) {
}
