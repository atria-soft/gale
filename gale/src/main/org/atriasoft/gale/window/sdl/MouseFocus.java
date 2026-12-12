package org.atriasoft.gale.window.sdl;

import java.util.function.LongSupplier;

/**
 * What the SDL window knows of SDL's mouse focus while the pointer is grabbed (doc/SDL_S1.md section 7, the trial of 2026-12-12), apart
 * from SDL so that a fake clock tests it (as {@link SdlLoop} and {@link InputLatency}): whether SDL lost it, and when it may be given
 * back. SDL loses its mouse focus when its x11 driver clears it on a {@code LeaveNotify}; its mouse events then name no window, the
 * window takes them all the same ({@link #lost()}), and gives the focus back by turning SDL's relative mode off and on, which makes SDL
 * take the window of the keyboard focus as its mouse focus. The window makes the calls to SDL; this class tells it when.
 * <p>
 * At most one gift per {@value #INTERVAL_NS} ns: when the focus is lost again within that second, SDL keeps dropping the buttons (and
 * shows its default cursor) until the next gift, which is due one second after the previous one; the events without a window are taken
 * meanwhile. One thread (the loop's).
 */
final class MouseFocus {
	/** The shortest time between two gifts of its mouse focus to SDL: a focus SDL keeps losing does not make the pointer flicker. */
	static final long INTERVAL_NS = 1_000_000_000L;

	private final LongSupplier clock;
	private boolean lost;
	/** When SDL was last given its mouse focus back, valid once {@link #givenBack} is true. */
	private long givenBackAt;
	private boolean givenBack;

	/**
	 * @param clock a monotonic clock, nanoseconds ({@code System::nanoTime})
	 */
	MouseFocus(final LongSupplier clock) {
		this.clock = clock;
	}

	/**
	 * SDL sent a mouse event of the grab without a window: it lost its mouse focus.
	 * @return true when it is news (the focus was not already known lost), for one log line
	 */
	boolean lost() {
		final boolean news = !this.lost;
		this.lost = true;
		return news;
	}

	/** SDL's mouse focus is on the window again (the mouse enters, or the keyboard focus returns), it got it back on its own: nothing to give. */
	void regained() {
		this.lost = false;
	}

	/**
	 * Whether SDL's mouse focus is to be given back now. A grab released or a window closed since the loss clears it: nothing to
	 * give. A gift still too close to the previous one waits: the loss stays known and the answer is true once the second is over.
	 * @param grabbed whether the pointer is grabbed
	 * @param windowOpen whether the window is still open
	 * @return true to turn SDL's relative mode off and on, then call {@link #givenBack()}
	 */
	boolean due(final boolean grabbed, final boolean windowOpen) {
		if (!this.lost) {
			return false;
		}
		if (!windowOpen || !grabbed) {
			this.lost = false;
			return false;
		}
		return !this.givenBack || this.clock.getAsLong() - this.givenBackAt >= MouseFocus.INTERVAL_NS;
	}

	/**
	 * The window gave SDL its mouse focus back (the events that were queued were served before): the loss is cleared, one that
	 * those events brought again included, since the focus was given after them, and the next gift is due one second from now.
	 */
	void givenBack() {
		this.lost = false;
		this.givenBack = true;
		this.givenBackAt = this.clock.getAsLong();
	}
}
