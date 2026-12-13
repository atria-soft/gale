package org.atriasoft.gale.window;

/**
 * What the loop of a window drives: the context of gale. The window calls it on its GUI thread, which is also the render
 * thread (the thread of the surface's context).
 */
public interface FrameDriver {
	/**
	 * How long before the end of a display period a loop whose frames follow the display may start the next frame: 1.5 ms. A swap that
	 * really blocks on the vertical sync has spent the period already; a swap that returns at once (a driver that ignores the interval it
	 * reports) is held to the period by this floor of wait instead of free-running.
	 */
	long VSYNC_FLOOR_NANOS = 1_500_000L;

	/**
	 * The surface has a new context (the first one, or a new one when the window made its surface again): the render device
	 * is made on it, the one of the old context abandoned. When no device can be made, the application stops and nothing is
	 * drawn any more ({@link #canDraw()} is false). Render thread, context current.
	 */
	void surfaceCreated();

	/**
	 * Whether a frame may be drawn: false once the render device could not be made (the application is stopping, its draw
	 * needs the device). The window then draws nothing, not even what it does before a frame (a resize).
	 * @return true when a device exists or none was asked for yet
	 */
	boolean canDraw();

	/**
	 * Draw a frame when one is due (the application needs a redraw). Render thread, context current.
	 * @return true when something was drawn: the window presents it (swaps)
	 */
	boolean drawFrame();

	/** Run the events posted to the GUI thread. */
	void processEvents();

	/**
	 * Wait for an event posted to the GUI thread.
	 * @param timeoutMs the longest wait, in milliseconds
	 */
	void waitForEvents(final long timeoutMs);

	/**
	 * The time a frame should take: the frame limit, or the refresh period of the display when the present paces the frames. Never
	 * 0: it is also the length of the waits of a loop that draws nothing.
	 * @return milliseconds, at least 1
	 */
	long frameTimeMs();

	/**
	 * The time a frame should take, to the nanosecond: a loop that paces its frames to a budget (the SDL window) takes this one,
	 * so that 60 images a second is 16.67 ms and not the 16 ms of the integer division.
	 * @return nanoseconds, {@link #frameTimeMs()} in nanoseconds by default
	 */
	default long frameTimeNanos() {
		return frameTimeMs() * 1_000_000L;
	}

	/**
	 * The frame time a loop that drew sleeps to, now: 0 for no sleep limiter at all (the frame limit is off, or follows the display
	 * with the vertical sync on, where the present paces the loop). The loop asks it at each frame: it follows the vertical sync and
	 * the display.
	 * @return nanoseconds, 0 for no sleep, {@link #frameTimeNanos()} by default
	 */
	default long paceNanos() {
		return frameTimeNanos();
	}

	/**
	 * Whether the frame limit follows the display (it is the present that paces the frames when {@link #paceNanos()} is 0): the loop
	 * then keeps only a floor of one refresh period ({@link #VSYNC_FLOOR_NANOS}) from the start of its frame, and its own limit at
	 * {@link #frameTimeNanos()} when it knows the present does not block.
	 * @return true when the limit follows the display
	 */
	default boolean followsDisplay() {
		return false;
	}

	/**
	 * Whether the application asked its end.
	 * @return true once asked: the window ends its loop
	 */
	boolean isStopRequested();

	/**
	 * A frame of the loop failed (or the shutdown did): the application ends (exit code -1), the error goes to the default
	 * uncaught exception handler at {@link #finish()}. The window ends its loop at its next turn (the headless window at
	 * once, the AWT window at the next run of its loop) and shuts down: the actions still queued are dropped.
	 * @param error the error
	 */
	void frameFailed(final Throwable error);

	/**
	 * End of the application, once, on the GUI thread: the periodic thread stops, then the application is closed with the
	 * context of the surface current when it is still valid (its objects are deleted), without it otherwise.
	 * @param surface the surface of the window
	 */
	void shutdown(final RenderSurface surface);

	/**
	 * After {@link #shutdown}: the error that ended the loop, if any, goes to the default uncaught exception handler.
	 * @return the exit code of the process
	 */
	int finish();
}
