package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.gale.window.FrameDriver;
import org.junit.jupiter.api.Test;

/** How long a turn of the AWT loop is held, and when the refresh rate of the display is read. No window needed. */
class AwtPacingTest {
	private static final long PERIOD = 6_060_606L;
	private static final long FRAME_60 = 16_666_666L;

	@Test
	void aLimitWithASleepHoldsTheTurnThatLong() {
		assertEquals(AwtPacingTest.FRAME_60, AwtPacing.holdNanos(AwtPacingTest.FRAME_60, true, true, false, 1L));
		assertEquals(AwtPacingTest.FRAME_60, AwtPacing.holdNanos(AwtPacingTest.FRAME_60, false, false, true, 1L), "the sleep is the frame time already");
	}

	@Test
	void aLimitThatFollowsTheDisplayKeepsAFloorOfOnePeriodWhateverTheSwapDoes() {
		// the swap returns at once (a driver that ignores the vsync it reports): the loop is held to the period minus the floor
		assertEquals(AwtPacingTest.PERIOD - FrameDriver.VSYNC_FLOOR_NANOS, AwtPacing.holdNanos(0L, true, true, true, AwtPacingTest.PERIOD));
		// a very fast display: never a negative wait
		assertEquals(0L, AwtPacing.holdNanos(0L, true, true, true, 1_000_000L));
	}

	@Test
	void anUnlimitedLoopThatDrewGoesOnAtOnce() {
		assertEquals(0L, AwtPacing.holdNanos(0L, true, true, false, AwtPacingTest.PERIOD));
	}

	@Test
	void aTurnThatDrewNothingOrAWindowNotOnScreenWaitsTheFrameTimeWhateverTheLimit() {
		for (final boolean follows : new boolean[] { true, false }) {
			assertEquals(AwtPacingTest.PERIOD, AwtPacing.holdNanos(0L, false, true, follows, AwtPacingTest.PERIOD), "nothing drawn, follows " + follows);
			assertEquals(AwtPacingTest.PERIOD, AwtPacing.holdNanos(0L, true, false, follows, AwtPacingTest.PERIOD), "iconified, follows " + follows);
		}
	}

	@Test
	void theRefreshRateIsReadAgainOnlyWhenTheDisplayChanges() {
		final AwtPacing.RefreshRate rate = new AwtPacing.RefreshRate();
		final Object first = new Object();
		final Object second = new Object();
		final AtomicInteger reads = new AtomicInteger();
		for (int i = 0; i < 100; i++) {
			assertEquals(60.0, rate.get(first, () -> {
				reads.incrementAndGet();
				return 60.0;
			}));
		}
		assertEquals(1, reads.get(), "once a second for the same display costs nothing");
		assertEquals(144.0, rate.get(second, () -> {
			reads.incrementAndGet();
			return 144.0;
		}), "the window moved to another display");
		assertEquals(2, reads.get());
		assertEquals(0.0, rate.get(new Object(), () -> -1.0), "a display that does not say its rate");
	}
}
