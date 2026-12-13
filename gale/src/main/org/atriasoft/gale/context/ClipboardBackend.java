package org.atriasoft.gale.context;

/**
 * The clipboard of the window system, behind {@link ClipBoard} (lot S5.1): a window that has one installs it while it is open, and
 * {@link ClipBoard} sends the two external buffers ({@link ClipboardList#CLIPBOARD_STD} and {@link ClipboardList#CLIPBOARD_SELECTION})
 * to it. The ten internal ones never leave the process. Text only.
 */
public interface ClipboardBackend {
	/**
	 * The text of an external buffer, now.
	 * @param list {@link ClipboardList#CLIPBOARD_STD} or {@link ClipboardList#CLIPBOARD_SELECTION}
	 * @return the text; an empty string when the system holds no text (it was asked and has none: {@link ClipBoard} then gives null);
	 *         null when it cannot be asked or cannot hold the text (another thread than the window's, no such buffer on this window
	 *         system): {@link ClipBoard} then answers what the process holds
	 */
	String read(ClipboardList list);

	/**
	 * Give a text to an external buffer.
	 * @param list {@link ClipboardList#CLIPBOARD_STD} or {@link ClipboardList#CLIPBOARD_SELECTION}
	 * @param text the text
	 * @return whether the system took it, or will take it (a write made from another thread is queued for the window's); false leaves
	 *         the text in the process only
	 */
	boolean write(ClipboardList list, String text);
}
