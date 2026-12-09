package org.atriasoft.gale.context;

/**
 * Where a drag that comes from another program (files from the file manager, a text from a browser) stands over the
 * window ({@code GaleApplication.onExternalDrag}).
 */
public enum DragStatus {
	/** The drag came over the window. */
	ENTER,
	/** The drag moved over the window. */
	OVER,
	/** The drag left the window, or the user cancelled it: nothing was dropped. */
	LEAVE,
	/** The user dropped it on the window: the {@link DropData} holds what was dropped. */
	DROP
}
