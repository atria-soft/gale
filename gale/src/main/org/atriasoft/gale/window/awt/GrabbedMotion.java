package org.atriasoft.gale.window.awt;

import org.atriasoft.etk.math.Vector2f;

/**
 * The rules of the pointer while it is grabbed, the ones of {@code SdlInput}, pure (no window, no Robot needed):
 * <ul>
 * <li>the window sends the move from the centre of the window, as {@code (-dx, +dy)}; the centre is one integer point,
 * the one the Robot goes to and the one the delta is counted from (a centre of {@code width / 2.0f} would count the
 * moves to the left and up half a pixel more than the ones to the right and down on an odd size);</li>
 * <li>the first motion that follows the grab (or the return of the focus during it) is the jump from where the pointer
 * was to the centre, not a move of the aim: it is dropped, once per grab and once per return of the focus while
 * grabbed (the pointer is recentred all the same);</li>
 * <li>while the window has not the focus, a grabbed pointer is the one of the desktop, not an aim: its motions are
 * ignored and it is not recentred;</li>
 * <li>while grabbed, the pointer entering or leaving the window is not sent: its position is absolute, and the
 * listener turns it into a move that the aim would read as a delta (a fast flick leaves the canvas before the Robot
 * recentres, at x = 1300 that is 6 rad of yaw), and ewol releases its grab of the events at a leave. The aim never
 * moves by more than the real motion.</li>
 * </ul>
 * Everything runs on the event dispatch thread (the events of the window, the focus, and the grab, which the context
 * posts to the GUI thread): no state is shared with another thread.
 */
final class GrabbedMotion {
	/** What to do with a motion of the grabbed pointer. */
	record Result(boolean recentre, Vector2f delta) {
		/** Nothing to do: not an aim, and the pointer stays where it is. */
		static final Result IGNORED = new Result(false, null);
		/** The Robot's own recentring coming back: nothing to send, nothing to do. */
		static final Result ECHO = new Result(false, null);
	}

	private boolean grabbed = false;
	/** The window has the keyboard focus (it has, until told it has not). */
	private boolean focused = true;
	/** The next motion is the jump to the centre that follows the grab. */
	private boolean dropNext = false;

	/**
	 * The centre of the window on an axis, the integer point the Robot goes to.
	 * @param origin the position of the window on the screen
	 * @param extent the size of the window
	 * @return the integer centre
	 */
	static int centre(final int origin, final int extent) {
		return origin + extent / 2;
	}

	/**
	 * The pointer was grabbed or released. A grab already taken does not arm the drop again: the pointer is at the centre.
	 * @param status true while the pointer is grabbed
	 */
	void grab(final boolean status) {
		if (this.grabbed == status) {
			return;
		}
		this.grabbed = status;
		this.dropNext = status;
	}

	/** The window gained the keyboard focus: while the pointer is grabbed, the jump to the centre follows. */
	void focusGained() {
		this.focused = true;
		if (this.grabbed) {
			this.dropNext = true;
		}
	}

	/** The window lost the keyboard focus: a grabbed pointer is the one of the desktop until it comes back. */
	void focusLost() {
		this.focused = false;
	}

	/**
	 * A motion of the grabbed pointer arrives.
	 * @param screenX the pointer on the screen
	 * @param screenY the pointer on the screen
	 * @param centreX the integer centre of the window (see {@link #centre})
	 * @param centreY the integer centre of the window
	 * @return what to do: ignore it, wait for the Robot's echo, or recentre the pointer and send the delta (null when
	 *         the motion is the dropped jump to the centre)
	 */
	Result motion(final int screenX, final int screenY, final int centreX, final int centreY) {
		if (!this.focused) {
			return Result.IGNORED;
		}
		if (screenX == centreX && screenY == centreY) {
			return Result.ECHO;
		}
		if (this.dropNext) {
			this.dropNext = false;
			return new Result(true, null);
		}
		// integers: a null move is +0.0, never -0.0
		return new Result(true, new Vector2f(centreX - screenX, screenY - centreY));
	}

	/**
	 * The pointer enters or leaves the window.
	 * @param position its absolute position in the window
	 * @return the position to send, or null when nothing is sent: while grabbed, the aim reads positions as deltas
	 */
	Vector2f crossing(final Vector2f position) {
		return this.grabbed ? null : position;
	}

	/**
	 * Whether the pointer is grabbed.
	 * @return true while grabbed
	 */
	boolean isGrabbed() {
		return this.grabbed;
	}
}
