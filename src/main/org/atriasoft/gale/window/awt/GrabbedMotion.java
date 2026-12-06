package org.atriasoft.gale.window.awt;

import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.etk.math.Vector2f;

/**
 * The rule of the first motion of a grabbed pointer, the one of {@code SdlInput}: under a grab the window sends the move
 * from the centre of the window, and the first motion that follows the grab (or the return of the focus during it) is
 * the jump from where the pointer was to the centre, not a move of the aim. It is dropped, once per grab and once per
 * return of the focus while grabbed. Pure: no window needed.
 * <p>
 * The grab is turned on by the thread of the application and the motions come from the input thread: the state is atomic.
 */
final class GrabbedMotion {
	private final AtomicBoolean grabbed = new AtomicBoolean(false);
	/** The next motion is the jump to the centre that follows the grab. */
	private final AtomicBoolean dropNext = new AtomicBoolean(false);

	/**
	 * The pointer was grabbed or released. A grab already taken does not arm the drop again: the pointer is at the centre.
	 * @param status true while the pointer is grabbed
	 */
	void grab(final boolean status) {
		if (this.grabbed.getAndSet(status) == status) {
			return;
		}
		this.dropNext.set(status);
	}

	/** The window gained the keyboard focus: while the pointer is grabbed, the jump to the centre follows. */
	void focusGained() {
		if (this.grabbed.get()) {
			this.dropNext.set(true);
		}
	}

	/**
	 * A motion of the grabbed pointer, away from the centre, arrives: is it the jump that follows the grab?
	 * @return true when the motion is to be dropped (the drop is spent), false when it is a move of the aim
	 */
	boolean dropsMotion() {
		return this.grabbed.get() && this.dropNext.getAndSet(false);
	}

	/**
	 * The pointer enters or leaves the window.
	 * @param position its absolute position in the window
	 * @return the position to send, or null when nothing is sent: while grabbed, the aim reads positions as deltas (a fast
	 *         flick leaves the canvas before the Robot recentres: at x = 1300 that is about 6 rad of yaw), and ewol's leave
	 *         releases its grab of the events. The aim never moves by more than the real motion.
	 */
	Vector2f crossing(final Vector2f position) {
		return this.grabbed.get() ? null : position;
	}

	/**
	 * Whether the pointer is grabbed.
	 * @return true while grabbed
	 */
	boolean isGrabbed() {
		return this.grabbed.get();
	}
}
