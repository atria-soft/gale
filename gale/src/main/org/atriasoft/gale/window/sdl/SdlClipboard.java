package org.atriasoft.gale.window.sdl;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.gale.context.ClipBoard;
import org.atriasoft.gale.context.ClipboardBackend;
import org.atriasoft.gale.context.ClipboardList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The clipboard of the system through SDL (lot S5.1, decision Q-S5-2): text, the clipboard of copy and paste and the primary
 * selection of the middle button. SDL's clipboard belongs to its video thread (X11 and Wayland talk to the server on it), which is the
 * thread of the window's loop, where the widgets of ewol run.
 * <ul>
 * <li>A read from any other thread is not made, says so once in a {@code WARN}, and answers null: {@link org.atriasoft.gale.context.ClipBoard}
 * then gives the text of the process.</li>
 * <li>A write from any other thread is queued and the loop is woken ({@code wake}): the window's thread gives it to SDL before its
 * next turn ends, and before any read, so a read made on the loop after the write sees it.</li>
 * <li>SDL's "no text" is the empty string, which {@link org.atriasoft.gale.context.ClipBoard} gives as null, whatever the process holds.
 * Only a buffer SDL refused a text for (this video driver has no primary selection) answers null, so that the process copy, the only one
 * there is, serves.</li>
 * </ul>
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
	private final Runnable wake;
	private final AtomicBoolean warned = new AtomicBoolean();
	/** The writes made from another thread, waiting for the window's (the last text of each buffer). */
	private final Map<ClipboardList, String> pending = new ConcurrentHashMap<>();
	/** The buffers SDL refused a text for: the process holds their text. */
	private final Set<ClipboardList> refused = ConcurrentHashMap.newKeySet();

	/**
	 * @param video the thread of SDL's video, the only one that may call it
	 * @param natives SDL
	 * @param wake wakes the loop of the window, which then calls {@link #flush} (any thread)
	 */
	SdlClipboard(final Thread video, final Natives natives, final Runnable wake) {
		this.video = video;
		this.natives = natives;
		this.wake = wake;
	}

	private boolean onVideoThread() {
		return Thread.currentThread() == this.video;
	}

	private void warnOtherThread() {
		if (this.warned.compareAndSet(false, true)) {
			LOGGER.warn("The clipboard of the system is read on the thread of the window only ('{}' is not): the process keeps the text instead",
					Thread.currentThread().getName());
		}
	}

	/**
	 * Give SDL the texts written from other threads. The window's thread only (a call from another does nothing).
	 */
	void flush() {
		if (!this.onVideoThread() || this.pending.isEmpty()) {
			return;
		}
		for (final ClipboardList list : this.pending.keySet()) {
			final String text = this.pending.remove(list);
			if (text != null) {
				this.send(list, text);
			}
		}
	}

	/**
	 * Another program took the clipboard of copy and paste ({@code SDL_EVENT_CLIPBOARD_UPDATE} with no owner): the text the process kept
	 * for it is stale.
	 * @param owner whether the update is ours (SDL's {@code owner})
	 */
	void updated(final boolean owner) {
		if (!owner) {
			ClipBoard.forget(ClipboardList.CLIPBOARD_STD);
		}
	}

	@Override
	public String read(final ClipboardList list) {
		if (!this.onVideoThread()) {
			this.warnOtherThread();
			return null;
		}
		this.flush();
		if (this.refused.contains(list)) {
			return null;
		}
		try {
			return this.natives.read(list == ClipboardList.CLIPBOARD_SELECTION);
		} catch (final RuntimeException ex) {
			LOGGER.warn("SDL could not give the {} clipboard", list, ex);
			return null;
		}
	}

	@Override
	public boolean write(final ClipboardList list, final String text) {
		if (!this.onVideoThread()) {
			this.pending.put(list, text);
			this.wake.run();
			return true;
		}
		this.pending.remove(list);
		return this.send(list, text);
	}

	private boolean send(final ClipboardList list, final String text) {
		try {
			final boolean taken = this.natives.write(list == ClipboardList.CLIPBOARD_SELECTION, text);
			if (taken) {
				this.refused.remove(list);
			} else {
				this.refused.add(list);
				LOGGER.debug("SDL does not take a text for the {} clipboard on this video driver: the process keeps it", list);
			}
			return taken;
		} catch (final RuntimeException ex) {
			this.refused.add(list);
			LOGGER.warn("SDL could not set the {} clipboard", list, ex);
			return false;
		}
	}
}
