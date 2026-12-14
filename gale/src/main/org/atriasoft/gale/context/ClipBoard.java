package org.atriasoft.gale.context;

import java.util.EnumMap;
import java.util.Map;

/**
 * The clipboards of gale: the ten internal buffers, and the two of the window system, the one of copy and paste
 * ({@link ClipboardList#CLIPBOARD_STD}) and the selection of the middle button ({@link ClipboardList#CLIPBOARD_SELECTION}). The
 * process keeps the last text of each; the window that has a system clipboard installs it ({@link ClipboardBackend}, lot S5.1: the SDL
 * window), and the two external buffers then go through it, in both directions, so that a text copied in another program pastes here
 * and the other way round. Without one (the headless window, a test) everything stays in the process.
 * <p>With a system clipboard the process copy is a fallback and nothing more: it answers only when the system could not be asked (another
 * thread than the window's) or when it cannot hold the text (a driver without a primary selection). When the system answers that it holds
 * no text (another program copied an image, the owner of the selection quit), {@link #get} gives null: gale never pastes a text the
 * system no longer holds.</p>
 */
public final class ClipBoard {
	private static final Map<ClipboardList, String> LOCAL = new EnumMap<>(ClipboardList.class);
	private static volatile ClipboardBackend backend = null;

	private ClipBoard() {}

	/**
	 * Install the clipboard of the window system (the window calls it when it opens, with {@link #remove} when it closes).
	 * @param installed the clipboard
	 */
	public static void install(final ClipboardBackend installed) {
		ClipBoard.backend = installed;
	}

	/**
	 * Remove the clipboard of the window system.
	 * @param installed the clipboard the window installed: another one, installed since, stays
	 */
	public static void remove(final ClipboardBackend installed) {
		if (ClipBoard.backend == installed) {
			ClipBoard.backend = null;
		}
	}

	private static boolean external(final ClipboardList clipboardID) {
		return clipboardID == ClipboardList.CLIPBOARD_STD || clipboardID == ClipboardList.CLIPBOARD_SELECTION;
	}

	/**
	 * Set the text of a clipboard. An external one is given to the window system when there is one.
	 * @param clipboardID the clipboard
	 * @param data the text, null leaves the clipboard as it is
	 */
	public static void set(final ClipboardList clipboardID, final String data) {
		if (clipboardID == null || data == null) {
			return;
		}
		ClipBoard.setSystem(clipboardID, data);
		final ClipboardBackend system = ClipBoard.backend;
		if (system != null && ClipBoard.external(clipboardID)) {
			system.write(clipboardID, data);
		}
	}

	/**
	 * Ask for the current clipboard: the widget that has the focus is told ({@code onEventClipboard}) that it can {@link #get} it (the
	 * text is read from the window system then, once).
	 * @param clipboardID the clipboard
	 */
	public static void request(final ClipboardList clipboardID) {
		if (clipboardID == null) {
			return;
		}
		final GaleContext context = GaleContext.getContext();
		if (context != null) {
			context.clipBoardGet(clipboardID);
		}
	}

	/**
	 * Set the buffer of the process only, with no call to the window system (the window gives here what it received from it).
	 * @param clipboardID the clipboard
	 * @param data the text
	 */
	public static void setSystem(final ClipboardList clipboardID, final String data) {
		if (clipboardID == null || data == null) {
			return;
		}
		synchronized (ClipBoard.LOCAL) {
			ClipBoard.LOCAL.put(clipboardID, data);
		}
	}

	/**
	 * Forget the text the process keeps for a buffer: the window system says another program took it, so the copy of the process is
	 * stale. The window calls it; it does not touch the system.
	 * @param clipboardID the clipboard
	 */
	public static void forget(final ClipboardList clipboardID) {
		if (clipboardID == null) {
			return;
		}
		synchronized (ClipBoard.LOCAL) {
			ClipBoard.LOCAL.remove(clipboardID);
		}
	}

	/**
	 * The text of a clipboard: for an external one with a window system, what it holds now (a text copied in another program), null
	 * when it holds none; the last text of the process when the system could not be asked or cannot hold the text, and for the other
	 * buffers.
	 * @param clipboardID the clipboard
	 * @return the text, null when there is none
	 */
	public static String get(final ClipboardList clipboardID) {
		if (clipboardID == null) {
			return null;
		}
		final ClipboardBackend system = ClipBoard.backend;
		if (system != null && ClipBoard.external(clipboardID)) {
			final String text = system.read(clipboardID);
			if (text != null) {
				if (text.isEmpty()) {
					// the system holds no text: what the process kept is stale
					ClipBoard.forget(clipboardID);
					return null;
				}
				ClipBoard.setSystem(clipboardID, text);
				return text;
			}
		}
		synchronized (ClipBoard.LOCAL) {
			return ClipBoard.LOCAL.get(clipboardID);
		}
	}
}
