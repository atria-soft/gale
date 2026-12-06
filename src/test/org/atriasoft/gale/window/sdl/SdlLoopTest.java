package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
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
		final List<Long> sleeps = new ArrayList<>();
		final List<Long> handledAt = new ArrayList<>();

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
			final long end = this.now + timeoutMs * SdlLoopTest.MS;
			if (!this.arrivals.isEmpty() && this.arrivals.get(0) <= end) {
				this.now = Math.max(this.now, this.arrivals.remove(0));
				this.handledAt.add(this.now);
				return true;
			}
			this.now = end;
			return false;
		}

		@Override
		public long nanoTime() {
			return this.now;
		}

		@Override
		public void sleep(final long nanos) {
			this.sleeps.add(nanos);
			this.now += nanos;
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
			this.source.now += this.drawNs;
			if (this.frameStarts.size() >= this.frames) {
				this.stop = true;
			}
			return true;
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
		source.arrivals.add(source.now + 4 * SdlLoopTest.MS);
		new SdlLoop(source, driver, () -> driver.stop = true).run();
		assertEquals(1, driver.frameStarts.size(), "one frame, then the stop asked while it waited");
	}
}
