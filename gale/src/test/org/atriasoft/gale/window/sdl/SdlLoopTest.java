package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.IntPredicate;

import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The loop of the SDL window (lot S1.3, doc/SDL_S1.md section 2.6) on a fake clock: the pacing of a frame that drew, the idle wait,
 * the events served the moment they arrive, no wait for a frame that overran. Nothing of SDL is loaded.
 */
@Timeout(30)
class SdlLoopTest {
	private static final long MS = 1_000_000L;
	/** 60 images a second. */
	private static final long FRAME_NS = 1_000_000_000L / 60;

	/** A clock that only moves when the loop waits or the fake application works; and the events that arrive on it. */
	private static final class FakeSource implements SdlLoop.Source {
		long now = 1_000_000_000L;
		/** The times (clock) at which an event reaches SDL, ascending. */
		final List<Long> arrivals = new ArrayList<>();
		final List<Integer> waits = new ArrayList<>();
		/** The clock when each wait of {@link #waits} began. */
		final List<Long> waitStarts = new ArrayList<>();
		final List<Long> sleeps = new ArrayList<>();
		final List<Long> handledAt = new ArrayList<>();
		/** How late a wait ends, nanoseconds (the real waits and sleeps end a little after their time); 0 by default. */
		long overshootBound;
		private final Random jitter = new Random(11);
		/** The refresh period of the display when the presentation blocks on the vertical sync, 0 when it does not. */
		long vsyncPeriod;
		/** False for a minimised window: nothing is presented. */
		boolean presenting = true;

		@Override
		public long vsyncPeriodNanos() {
			return this.vsyncPeriod;
		}

		@Override
		public boolean presenting() {
			return this.presenting;
		}

		private long overshoot() {
			return this.overshootBound == 0 ? 0 : (long) (this.jitter.nextDouble() * this.overshootBound);
		}

		@Override
		public boolean poll() {
			if (!this.arrivals.isEmpty() && this.arrivals.get(0) <= this.now) {
				this.arrivals.remove(0);
				this.handledAt.add(this.now);
				return true;
			}
			return false;
		}

		@Override
		public boolean waitEvent(final int timeoutMs) {
			this.waits.add(timeoutMs);
			this.waitStarts.add(this.now);
			final long end = this.now + timeoutMs * SdlLoopTest.MS;
			if (!this.arrivals.isEmpty() && this.arrivals.get(0) <= end) {
				this.now = Math.max(this.now, this.arrivals.remove(0));
				this.handledAt.add(this.now);
				return true;
			}
			this.now = end + this.overshoot();
			return false;
		}

		@Override
		public long nanoTime() {
			return this.now;
		}

		@Override
		public void sleep(final long nanos) {
			this.sleeps.add(nanos);
			this.now += nanos + this.overshoot();
		}
	}

	/** An application that draws for {@code drawNs} each turn that needs a redraw, and stops after {@code frames} frames. */
	private static class FakeDriver implements FrameDriver {
		final FakeSource source;
		final long drawNs;
		final int frames;
		final IntPredicate draws;
		final List<Long> frameStarts = new ArrayList<>();
		final List<Long> actionsAt = new ArrayList<>();
		boolean stop;

		FakeDriver(final FakeSource source, final long drawNs, final int frames, final IntPredicate draws) {
			this.source = source;
			this.drawNs = drawNs;
			this.frames = frames;
			this.draws = draws;
		}

		@Override
		public void surfaceCreated() {
		}

		@Override
		public boolean canDraw() {
			return true;
		}

		@Override
		public boolean drawFrame() {
			final int index = this.frameStarts.size();
			if (!this.draws.test(index)) {
				this.frameStarts.add(this.source.now);
				if (this.frameStarts.size() >= this.frames) {
					this.stop = true;
				}
				return false;
			}
			this.frameStarts.add(this.source.now);
			this.source.now += this.drawNsAt(index);
			if (this.frameStarts.size() >= this.frames) {
				this.stop = true;
			}
			return true;
		}

		/** How long the frame of this index takes to draw. */
		long drawNsAt(final int index) {
			return this.drawNs;
		}

		@Override
		public void processEvents() {
			this.actionsAt.add(this.source.now);
		}

		@Override
		public void waitForEvents(final long timeoutMs) {
		}

		@Override
		public long frameTimeMs() {
			return SdlLoopTest.FRAME_NS / SdlLoopTest.MS;
		}

		@Override
		public long frameTimeNanos() {
			return SdlLoopTest.FRAME_NS;
		}

		@Override
		public boolean isStopRequested() {
			return this.stop;
		}

		@Override
		public void frameFailed(final Throwable error) {
		}

		@Override
		public void shutdown(final RenderSurface surface) {
		}

		@Override
		public int finish() {
			return 0;
		}
	}

	private static long gapOf(final List<Long> starts, final int index) {
		return starts.get(index + 1) - starts.get(index);
	}

	@Test
	void aFrameThatDrewWaitsForTheRestOfItsBudgetToTheNanosecond() {
		final FakeSource source = new FakeSource();
		final FakeDriver driver = new FakeDriver(source, 2 * SdlLoopTest.MS, 12, index -> true);
		new SdlLoop(source, driver, () -> {
		}).run();
		for (int i = 0; i < 10; i++) {
			assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, i), "frame " + i + " starts one budget after the previous one: 60 images a second, not 62");
		}
		assertTrue(source.sleeps.stream().allMatch(sleep -> sleep < SdlLoopTest.MS), "the sub-millisecond tail is slept, the whole milliseconds are the event wait");
	}

	@Test
	void aFrameThatOverranItsBudgetIsFollowedByTheNextAtOnce() {
		final FakeSource source = new FakeSource();
		final FakeDriver driver = new FakeDriver(source, 25 * SdlLoopTest.MS, 5, index -> true);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(25 * SdlLoopTest.MS, SdlLoopTest.gapOf(driver.frameStarts, 0), "no wait: the budget is spent");
		assertTrue(source.waits.isEmpty() && source.sleeps.isEmpty());
	}

	@Test
	void theOvershootOfTheWaitsDoesNotAddUpTheAveragePeriodIsTheBudget() {
		final FakeSource source = new FakeSource();
		source.overshootBound = 900_000L;
		final int frames = 600;
		final FakeDriver driver = new FakeDriver(source, 2 * SdlLoopTest.MS, frames, index -> true);
		new SdlLoop(source, driver, () -> {
		}).run();
		final double average = (double) (driver.frameStarts.get(frames - 1) - driver.frameStarts.get(0)) / (frames - 1);
		assertEquals(SdlLoopTest.FRAME_NS, average, 3_000.0, "each wait ends up to 0.9 ms late, the schedule is absolute: 16.667 ms on average (relative to the end of the previous wait it would be 17.1 ms)");
		for (int i = 0; i < frames - 1; i++) {
			assertTrue(SdlLoopTest.gapOf(driver.frameStarts, i) > SdlLoopTest.FRAME_NS - 1_000_000L, "frame " + i + " is never much early");
		}
	}

	@Test
	void aLateFrameCatchesUpWithoutShiftingTheScheduleAndALongOneStartsItAgainWithoutABurst() {
		final FakeSource source = new FakeSource();
		final FakeDriver late = new FakeDriver(source, 2 * SdlLoopTest.MS, 4, index -> true) {
			@Override
			long drawNsAt(final int index) {
				return index == 1 ? 25 * SdlLoopTest.MS : super.drawNsAt(index);
			}
		};
		new SdlLoop(source, late, () -> {
		}).run();
		assertEquals(3 * SdlLoopTest.FRAME_NS, late.frameStarts.get(3) - late.frameStarts.get(0), "a frame 8 ms late is caught up by the next, the schedule keeps its beat");

		final FakeSource source2 = new FakeSource();
		final FakeDriver stalled = new FakeDriver(source2, 2 * SdlLoopTest.MS, 12, index -> true) {
			@Override
			long drawNsAt(final int index) {
				return index == 3 ? 200 * SdlLoopTest.MS : super.drawNsAt(index);
			}
		};
		new SdlLoop(source2, stalled, () -> {
		}).run();
		assertEquals(200 * SdlLoopTest.MS, SdlLoopTest.gapOf(stalled.frameStarts, 3), "the long frame is followed at once");
		for (int i = 4; i < 11; i++) {
			assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(stalled.frameStarts, i), "frame " + i + ": the schedule starts again from the end of the stall, no burst of catch-up frames");
		}
	}

	/**
	 * An application whose swap really blocks on the vertical sync: a frame ends at the first vertical blank after its drawing, the
	 * blanks every {@code period} from {@code phase} on. The instants the swaps returned are in {@link #presentedAt}.
	 */
	private static class BlockingDriver extends FakeDriver {
		final long period;
		final long phase;
		final List<Long> presentedAt = new ArrayList<>();

		BlockingDriver(final FakeSource source, final long drawNs, final int frames, final long period, final long phase) {
			super(source, drawNs, frames, index -> true);
			this.period = period;
			this.phase = phase;
		}

		@Override
		public boolean drawFrame() {
			final boolean drawn = super.drawFrame();
			final long sinceBlank = this.source.now - this.phase;
			final long blanks = Math.floorDiv(sinceBlank + this.period - 1, this.period);
			this.source.now = this.phase + blanks * this.period;
			this.presentedAt.add(this.source.now);
			return drawn;
		}
	}

	@Test
	void aSwapThatReturnsAtOnceWhileReportedBlockingStillPacesTheLoopAtTheTargetRate() {
		// the context says it has an interval of 1 (GLX answers with the value asked), the driver ignores it: the swap does not wait
		final FakeSource source = new FakeSource();
		source.vsyncPeriod = SdlLoopTest.FRAME_NS;
		final int frames = 120;
		final FakeDriver driver = new FakeDriver(source, 2 * SdlLoopTest.MS, frames, index -> true);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(SdlLoopTest.FRAME_NS - SdlLoop.VSYNC_FLOOR_NANOS, SdlLoopTest.gapOf(driver.frameStarts, 0), "the first wait stops 1.5 ms short of the budget: the floor");
		for (int i = 1; i < frames - 1; i++) {
			assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, i), "frame " + i + ": the schedule is absolute, one budget after the previous frame, not an unbounded loop");
		}
		assertEquals(frames - 1, source.waits.size(), "one wait for each frame but the last: the loop does wait, though the context says the swap does");
	}

	@Test
	void aSwapThatBlocksOnTheVsyncPacesTheLoopAtTheDisplayPeriodWithoutAnExtraWait() {
		// 60.00 Hz, 59.94 Hz (a display a little slower than the budget: the loop is behind its schedule more and more), 50 Hz;
		// the first blank at different phases of the schedule, a short and a long drawing
		for (final long period : new long[] { SdlLoopTest.FRAME_NS, 16_683_350L, 20_000_000L }) {
			for (final long phase : new long[] { 0L, 5 * SdlLoopTest.MS, 12 * SdlLoopTest.MS }) {
				for (final long drawMs : new long[] { 2L, 12L }) {
					final FakeSource source = new FakeSource();
					source.vsyncPeriod = period;
					final int frames = 600;
					final BlockingDriver driver = new BlockingDriver(source, drawMs * SdlLoopTest.MS, frames, period, source.now + phase);
					new SdlLoop(source, driver, () -> {
					}).run();
					for (int i = 1; i < frames; i++) {
						assertEquals(period, driver.presentedAt.get(i) - driver.presentedAt.get(i - 1), "the display at " + period + " ns, first blank at +" + phase
								+ " ns, drawing " + drawMs + " ms: frame " + i + " is shown at the very next blank, none is missed nor shown twice (no wait on top of the swap)");
					}
					assertEquals(frames, driver.presentedAt.size());
				}
			}
		}
	}

	@Test
	void aDisplayFasterThanTheBudgetStillMakesTheLoopWait() {
		final FakeSource source = new FakeSource();
		source.vsyncPeriod = 8_333_333L;
		final FakeDriver driver = new FakeDriver(source, 2 * SdlLoopTest.MS, 6, index -> true);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, 0), "120 Hz for 60 images a second: one frame in two, the loop waits");
	}

	@Test
	void aTargetUnderTheRefreshRateAndAnUnsyncedPresentationStillWait() {
		final FakeSource source = new FakeSource();
		source.vsyncPeriod = SdlLoopTest.FRAME_NS;
		final FakeDriver driver = new FakeDriver(source, 2 * SdlLoopTest.MS, 6, index -> true) {
			@Override
			public long frameTimeNanos() {
				return 2 * SdlLoopTest.FRAME_NS;
			}
		};
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(2 * SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, 0), "30 images a second on a 60 Hz display: the loop waits for its budget");
		final FakeSource off = new FakeSource();
		final FakeDriver plain = new FakeDriver(off, 2 * SdlLoopTest.MS, 6, index -> true);
		new SdlLoop(off, plain, () -> {
		}).run();
		assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(plain.frameStarts, 0), "vsync off (no period): the loop waits for its budget");
	}

	@Test
	void anEventDuringTheWaitIsServedWhenItArrivesAndTheNextFrameStillWaitsForTheBudget() {
		final FakeSource source = new FakeSource();
		final long start = source.now;
		source.arrivals.add(start + 5 * SdlLoopTest.MS);
		final FakeDriver driver = new FakeDriver(source, 1 * SdlLoopTest.MS, 3, index -> true);
		final List<Long> afterEvents = new ArrayList<>();
		new SdlLoop(source, driver, () -> afterEvents.add(source.now)).run();
		assertTrue(driver.actionsAt.contains(start + 5 * SdlLoopTest.MS), "the actions run at the moment of the event, in the middle of the budget");
		assertTrue(afterEvents.contains(start + 5 * SdlLoopTest.MS), "and the inputs they carried are reported then");
		assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, 0), "but the next frame is at the end of the budget, not at the event");
	}

	@Test
	void aTurnThatDrewNothingWaitsForAnEventAtMostTenMilliseconds() {
		final FakeSource source = new FakeSource();
		final FakeDriver driver = new FakeDriver(source, 0, 4, index -> false);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(List.of(SdlLoop.IDLE_SLICE_MS, SdlLoop.IDLE_SLICE_MS, SdlLoop.IDLE_SLICE_MS), source.waits);
	}

	@Test
	void anEventEndsTheIdleWaitAtOnce() {
		final FakeSource source = new FakeSource();
		final long start = source.now;
		source.arrivals.add(start + 3 * SdlLoopTest.MS);
		final FakeDriver driver = new FakeDriver(source, 0, 2, index -> false);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(start + 3 * SdlLoopTest.MS, driver.frameStarts.get(1), "the next turn starts when the wake-up arrived, not 10 ms later");
	}

	@Test
	void aShortFrameTimeShortensTheIdleWait() {
		final FakeSource source = new FakeSource();
		final FakeDriver driver = new FakeDriver(source, 0, 2, index -> false) {
			@Override
			public long frameTimeNanos() {
				return 4 * SdlLoopTest.MS;
			}
		};
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(List.of(4), source.waits);
	}

	@Test
	void theApplicationEndingDuringTheWaitEndsTheLoop() {
		final FakeSource source = new FakeSource();
		final FakeDriver driver = new FakeDriver(source, 1 * SdlLoopTest.MS, 100, index -> true);
		final long arrival = source.now + 4 * SdlLoopTest.MS;
		source.arrivals.add(arrival);
		// the application asks its end only once the event of the wait reached it: before, the loop must not stop on its own
		new SdlLoop(source, driver, () -> driver.stop = driver.stop || source.now >= arrival).run();
		assertEquals(1, driver.frameStarts.size(), "one frame, then the stop asked while it waited");
		assertEquals(arrival, source.now, "the wait ended with the event that carried the stop, not at the end of the budget");
		assertEquals(1, source.waits.size(), "and nothing waited after it");
	}

	/** A driver whose frame limit follows the display (or is off): no sleep limiter of its own. */
	private static final class NoLimitDriver extends FakeDriver {
		private final boolean follows;

		NoLimitDriver(final FakeSource source, final long drawNs, final int frames, final boolean follows) {
			super(source, drawNs, frames, index -> true);
			this.follows = follows;
		}

		@Override
		public long paceNanos() {
			return 0L;
		}

		@Override
		public boolean followsDisplay() {
			return this.follows;
		}
	}

	@Test
	void withNoSleepLimiterTheNextFrameFollowsAtOnce() {
		final FakeSource source = new FakeSource();
		final NoLimitDriver driver = new NoLimitDriver(source, 2 * SdlLoopTest.MS, 8, false);
		new SdlLoop(source, driver, () -> {
		}).run();
		for (int i = 0; i < 6; i++) {
			assertEquals(2 * SdlLoopTest.MS, SdlLoopTest.gapOf(driver.frameStarts, i), "an unlimited loop never waits: the frame takes its own time");
		}
		assertTrue(source.waits.isEmpty() && source.sleeps.isEmpty());
	}

	/** {@link BlockingDriver} whose frame limit follows the display (no sleep of its own). */
	private static final class BlockingNoLimitDriver extends BlockingDriver {
		BlockingNoLimitDriver(final FakeSource source, final long drawNs, final int frames, final long period, final long phase) {
			super(source, drawNs, frames, period, phase);
		}

		@Override
		public long paceNanos() {
			return 0L;
		}

		@Override
		public boolean followsDisplay() {
			return true;
		}
	}

	@Test
	void aLimitThatFollowsTheDisplayAndASwapThatReturnsAtOnceWhileReportedBlockingKeepsTheDisplayPeriod() {
		// the context says it has an interval of 1, the driver ignores it (Mesa vblank_mode=0, NVIDIA sync off, a compositor): the
		// swap does not wait. 165 Hz, 60 Hz, 50 Hz.
		for (final long period : new long[] { 6_060_606L, SdlLoopTest.FRAME_NS, 20_000_000L }) {
			final FakeSource source = new FakeSource();
			source.vsyncPeriod = period;
			source.overshootBound = 300_000L;
			final int frames = 200;
			final NoLimitDriver driver = new NoLimitDriver(source, 2 * SdlLoopTest.MS, frames, true);
			new SdlLoop(source, driver, () -> {
			}).run();
			for (int i = 0; i < frames - 1; i++) {
				assertTrue(SdlLoopTest.gapOf(driver.frameStarts, i) >= period - SdlLoop.VSYNC_FLOOR_NANOS - 1,
						"period " + period + " ns, frame " + i + ": a frame is at least a refresh period minus the floor after the previous one: no free run");
			}
			assertTrue(SdlLoopTest.gapOf(driver.frameStarts, 0) < period, "period " + period + " ns: the floor is waited, not the whole period");
		}
	}

	@Test
	void aLimitThatFollowsTheDisplayAddsNoWaitOnTopOfASwapThatReallyBlocks() {
		// 165 Hz, 60.00 Hz, 59.94 Hz and 50 Hz displays, the first blank at different phases, a short and a long drawing
		for (final long period : new long[] { 6_060_606L, SdlLoopTest.FRAME_NS, 16_683_350L, 20_000_000L }) {
			for (final long phase : new long[] { 0L, 2 * SdlLoopTest.MS, 5 * SdlLoopTest.MS }) {
				for (final long drawMs : new long[] { 1L, 4L }) {
					final FakeSource source = new FakeSource();
					source.vsyncPeriod = period;
					final int frames = 400;
					final BlockingNoLimitDriver driver = new BlockingNoLimitDriver(source, drawMs * SdlLoopTest.MS, frames, period, source.now + phase);
					new SdlLoop(source, driver, () -> {
					}).run();
					for (int i = 1; i < frames; i++) {
						assertEquals(period, driver.presentedAt.get(i) - driver.presentedAt.get(i - 1), "period " + period + " ns, phase " + phase + ", drawing " + drawMs
								+ " ms: frame " + i + " is shown at the very next blank, none is held");
					}
					// the loop starts out of phase with the blanks and locks on them, 1.5 ms of floor a frame: it waits during that, never after
					final long locked = driver.presentedAt.get(0) + (period / SdlLoop.VSYNC_FLOOR_NANOS + 2) * period;
					assertTrue(source.waitStarts.stream().allMatch(at -> at < locked), "period " + period + " ns, phase " + phase
							+ ": the swap spent the period, the loop adds no wait of its own once locked on the blanks: " + source.waitStarts);
				}
			}
		}
	}

	@Test
	void anUnlimitedLoopOfAMinimisedWindowKeepsTheFrameTimeButAPresentedOneNeverWaits() {
		final FakeSource hidden = new FakeSource();
		hidden.presenting = false;
		final NoLimitDriver minimised = new NoLimitDriver(hidden, 2 * SdlLoopTest.MS, 8, false);
		new SdlLoop(hidden, minimised, () -> {
		}).run();
		for (int i = 0; i < 6; i++) {
			assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(minimised.frameStarts, i), "nothing is presented: no spin, whatever the limit");
		}
		final FakeSource shown = new FakeSource();
		final NoLimitDriver presented = new NoLimitDriver(shown, 2 * SdlLoopTest.MS, 8, false);
		new SdlLoop(shown, presented, () -> {
		}).run();
		assertEquals(2 * SdlLoopTest.MS, SdlLoopTest.gapOf(presented.frameStarts, 0), "presented: unlimited goes on at once");
	}

	@Test
	void aLimitThatFollowsTheDisplayKeepsTheFrameTimeWhenThePresentDoesNotBlock() {
		final FakeSource source = new FakeSource();
		final NoLimitDriver driver = new NoLimitDriver(source, 2 * SdlLoopTest.MS, 8, true);
		new SdlLoop(source, driver, () -> {
		}).run();
		assertEquals(SdlLoopTest.FRAME_NS, SdlLoopTest.gapOf(driver.frameStarts, 0), "a minimised window, a swap that returns at once: the loop does not run free");
	}
}
