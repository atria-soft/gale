package org.atriasoft.gale.window.sdl;

import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.gale.context.ClipboardBackend;
import org.atriasoft.gale.context.ClipboardList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The clipboard of the system through SDL (lot S5.1, decision Q-S5-2): text, the clipboard of copy and paste and the primary
 * selection of the middle button. SDL's clipboard belongs to its video thread (X11 and Wayland talk to the server on it), which is the
 * thread of the window's loop, where the widgets of ewol run: a call from any other thread is not made, says so once in a {@code WARN},
 * and {@link org.atriasoft.gale.context.ClipBoard} then answers from the process.
 */
final class SdlClipboard implements ClipboardBackend {
	private static final Logger LOGGER = LoggerFactory.getLogger(SdlClipboard.class);

	/** What SDL does with a text (the tests give another). */
	interface Natives {
		/**
		 * @param primary true for the primary selection
		 * @return the text, "" for none
		 */
		String read(boolean primary);

		/**
		 * @param primary true for the primary selection
		 * @param text the text
		 * @return false when SDL refuses
		 */
		boolean write(boolean primary, String text);
	}

	private final Thread video;
	private final Natives natives;
	private final AtomicBoolean warned = new AtomicBoolean();

	/**
	 * @param video the thread of SDL's video, the only one that may call it
	 * @param natives SDL
	 */
	SdlClipboard(final Thread video, final Natives natives) {
		this.video = video;
		this.natives = natives;
	}

	private boolean onVideoThread() {
		if (Thread.currentThread() == this.video) {
			return true;
		}
		if (this.warned.compareAndSet(false, true)) {
			LOGGER.warn("The clipboard of the system is read and written on the thread of the window only ('{}' is not): the process keeps the text instead",
					Thread.currentThread().getName());
		}
		return false;
	}

	@Override
	public String read(final ClipboardList list) {
		if (!this.onVideoThread()) {
			return null;
		}
		try {
			final String text = this.natives.read(list == ClipboardList.CLIPBOARD_SELECTION);
			return text == null || text.isEmpty() ? null : text;
		} catch (final RuntimeException ex) {
			LOGGER.warn("SDL could not give the {} clipboard", list, ex);
			return null;
		}
	}

	@Override
	public boolean write(final ClipboardList list, final String text) {
		if (!this.onVideoThread()) {
			return false;
		}
		try {
			final boolean taken = this.natives.write(list == ClipboardList.CLIPBOARD_SELECTION, text);
			if (!taken) {
				LOGGER.debug("SDL does not take a text for the {} clipboard on this video driver: the process keeps it", list);
			}
			return taken;
		} catch (final RuntimeException ex) {
			LOGGER.warn("SDL could not set the {} clipboard", list, ex);
			return false;
		}
	}
}
