package org.atriasoft.gale.window.sdl;

import java.util.concurrent.locks.LockSupport;

import org.atriasoft.gale.window.FrameDriver;

/**
 * The loop of the SDL window, apart from SDL so that a fake clock and a fake source of events test it (doc/SDL_S1.md section 2.6).
 * One turn: every event pending, the actions posted to the GUI queue, a frame when the application needs a redraw, the actions
 * again. Then the pacing of AWT's {@code runFrame}:
 * <ul>
 * <li>a turn that <b>drew</b> waits for the rest of the frame budget ({@link FrameDriver#paceNanos()}: 16.67 ms for a fixed limit of
 * 60 images a second) in slices of the event wait, and serves each event, and the actions it posted, the moment it arrives, as AWT
 * does when its wait wakes on the GUI queue; the next frame comes at the end of the budget. When the presentation is reported to
 * block on the vertical sync ({@link Source#vsyncPeriodNanos()}) and the budget is not longer than the refresh period, the loop
 * waits only for a <b>floor</b>: until {@value #VSYNC_FLOOR_NANOS} ns (1.5 ms) before the end of the budget. A swap that really
 * blocks returns after that already, so the loop never waits on top of it (a wait of its own, beating against the display's clock,
 * would show a frame twice every few seconds); a swap that returns at once, because the driver ignores the interval it reports
 * (GLX answers {@code SDL_GL_GetSwapInterval} with the value asked whatever Mesa's {@code vblank_mode=0}, the NVIDIA
 * {@code __GL_SYNC_TO_VBLANK=0} or a compositor do), cannot free-run: the loop keeps to the target rate. A target rate under the
 * refresh rate (30 images a second on a 60 Hz display) waits the whole budget. With <b>no budget</b> (0: the frame limit is off, or
 * follows the display and the present blocks on it) a turn that drew goes on to the next frame at once, the events of the next turn
 * polled as usual.</li>
 * <li>a turn that drew nothing waits for an event at most {@value #IDLE_SLICE_MS} ms (less when the frame time is shorter); an event of
 * SDL, or the wake-up another thread pushes when it posts an action ({@code WindowBackend.wakeUp}), ends the wait at once.</li>
 * </ul>
 * The budget is waited whole milliseconds by the event wait, then the sub-millisecond tail by a sleep: the loop never beats its
 * target, and the tail is under 1 ms. The frames are scheduled <b>absolutely</b>: the deadline of a frame is the deadline of the
 * previous one plus the budget, never the instant the previous wait really ended, so the overshoot of each wait (the event wait
 * and the sleep end a little late) does not add up and the average period is the budget. A loop that is more than one budget late
 * (a long frame, a stall) starts its schedule again from now: it catches up with one frame at most, never a burst.
 */
final class SdlLoop {
	/** The longest wait for an event when nothing was drawn. */
	static final int IDLE_SLICE_MS = 10;
	/**
	 * How long before the end of its budget a frame whose presentation is reported to block on the vertical sync may start the next
	 * one: 1.5 ms, the floor of the wait of such a frame.
	 */
	static final long VSYNC_FLOOR_NANOS = 1_500_000L;
	private static final long NANOS_PER_MS = 1_000_000L;
	private static final long NOT_SCHEDULED = Long.MIN_VALUE;

	/** What the loop needs of SDL, and of the clock. */
	interface Source {
		/**
		 * Take one event of the queue and handle it.
		 * @return false when none was pending
		 */
		boolean poll();

		/**
		 * Wait for an event at most the time given, and handle it.
		 * @param timeoutMs the longest wait, at least 1
		 * @return true when an event was handled
		 */
		boolean waitEvent(int timeoutMs);

		/**
		 * @return the monotonic clock, nanoseconds
		 */
		long nanoTime();

		/**
		 * Sleep, less than a millisecond.
		 * @param nanos the time to sleep
		 */
		void sleep(long nanos);

		/**
		 * The period of the display when presenting a frame is reported to block until the vertical sync (a FIFO swapchain, a swap
		 * interval of 1 that the context says it has), 0 when it does not or when the display's rate is unknown. A report, not a
		 * proof: the loop keeps a floor of wait in case the swap returns at once.
		 * @return nanoseconds, 0 when the presentation does not pace the loop
		 */
		default long vsyncPeriodNanos() {
			return 0L;
		}
	}

	private final Source source;
	private final FrameDriver driver;
	private final Runnable afterEvents;

	/**
	 * @param source the events and the clock
	 * @param driver the frames and the actions of the application
	 * @param afterEvents called after each run of the actions the application posted (the inputs it was given have reached it)
	 */
	SdlLoop(final Source source, final FrameDriver driver, final Runnable afterEvents) {
		this.source = source;
		this.driver = driver;
		this.afterEvents = afterEvents;
	}

	/** Run until the application asks its end. */
	void run() {
		// the deadline of the frame in progress; unset (NOT_SCHEDULED) while the loop idles, a frame then starts a schedule at its turn
		long schedule = SdlLoop.NOT_SCHEDULED;
		while (!this.driver.isStopRequested()) {
			if (schedule == SdlLoop.NOT_SCHEDULED) {
				schedule = this.source.nanoTime();
			}
			while (this.source.poll()) {
				// every event pending
			}
			processEvents();
			final boolean drawn = this.driver.drawFrame();
			processEvents();
			if (this.driver.isStopRequested()) {
				return;
			}
			if (drawn) {
				final long budget = paceBudget();
				if (budget == 0L) {
					// no sleep limiter (the frame limit is off, or follows the display and the present blocks on it): the next frame at once
					schedule = SdlLoop.NOT_SCHEDULED;
					continue;
				}
				schedule += budget;
				if (this.source.nanoTime() - schedule > budget) {
					schedule = this.source.nanoTime();
				}
				// the presentation is said to pace the frames: the wait is only the floor, which a truly blocking swap has already spent
				paceUntil(presentationPaces(budget) ? schedule - SdlLoop.VSYNC_FLOOR_NANOS : schedule);
			} else {
				schedule = SdlLoop.NOT_SCHEDULED;
				this.source.waitEvent(idleWaitMs());
			}
		}
	}

	/**
	 * The frame time the loop sleeps to after a frame that drew: the driver's, 0 for none. A limit that follows the display, with
	 * nothing reported to block on the vertical sync (a minimised window, a swap that does not take the interval, a display of unknown
	 * rate), keeps the frame time of the driver: a loop with neither limiter nor blocking present would run free.
	 */
	private long paceBudget() {
		final long budget = this.driver.paceNanos();
		if (budget == 0L && this.driver.followsDisplay() && this.source.vsyncPeriodNanos() == 0L) {
			return this.driver.frameTimeNanos();
		}
		return budget;
	}

	/** Whether the vertical sync is said to pace the frames (the swap blocks, the display's period is known): the budget is not longer than a refresh period (1 % of slack for a rate given as 59.94 or 60.00). */
	private boolean presentationPaces(final long budget) {
		final long period = this.source.vsyncPeriodNanos();
		return period > 0 && budget <= period + period / 100;
	}

	private void processEvents() {
		this.driver.processEvents();
		this.afterEvents.run();
	}

	private int idleWaitMs() {
		final long frameMs = this.driver.frameTimeNanos() / SdlLoop.NANOS_PER_MS;
		return (int) Math.max(1, Math.min(SdlLoop.IDLE_SLICE_MS, frameMs));
	}

	/** The rest of the budget of a frame that drew, each event served as it arrives. */
	private void paceUntil(final long deadline) {
		while (!this.driver.isStopRequested()) {
			final long remaining = deadline - this.source.nanoTime();
			if (remaining <= 0) {
				return;
			}
			final int wholeMs = (int) Math.min(Integer.MAX_VALUE, remaining / SdlLoop.NANOS_PER_MS);
			if (wholeMs >= 1) {
				if (this.source.waitEvent(wholeMs)) {
					processEvents();
				}
			} else {
				this.source.sleep(remaining);
			}
		}
	}

	/** The sleep of the real clock. */
	static void parkFor(final long nanos) {
		LockSupport.parkNanos(nanos);
	}
}
