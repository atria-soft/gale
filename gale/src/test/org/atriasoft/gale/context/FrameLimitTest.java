package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The frame limit and what it makes of the vertical sync and the display: pure. */
class FrameLimitTest {
	private static final long SIXTY = 16_666_666L;
	private static final long HZ_165 = 6_060_606L;

	@Test
	void theDisplayWithTheVsyncOnHasNoSleepLimiter() {
		final FrameLimit limit = FrameLimit.display();
		assertEquals(0L, limit.sleepNanos(true, 165.0));
		assertFalse(limit.sleeps(true, 165.0));
		assertEquals(FrameLimitTest.HZ_165, limit.budgetNanos(true, 165.0), "judged against the refresh period");
	}

	@Test
	void theDisplayWithTheVsyncOffKeepsToTheRefreshRateOr60() {
		final FrameLimit limit = FrameLimit.display();
		assertEquals(FrameLimitTest.HZ_165, limit.sleepNanos(false, 165.0));
		assertEquals(FrameLimitTest.SIXTY, limit.sleepNanos(false, 0.0), "a display that does not say its rate: 60");
		assertEquals(FrameLimitTest.SIXTY, limit.budgetNanos(false, 0.0));
	}

	@Test
	void theDisplayWithTheVsyncOnAndNoKnownRateKeepsTo60BecauseNothingProvesThePresentPaces() {
		assertEquals(FrameLimitTest.SIXTY, FrameLimit.display().sleepNanos(true, 0.0));
	}

	@Test
	void unlimitedNeverSleepsAndIsJudgedAgainstTheDisplay() {
		final FrameLimit limit = FrameLimit.unlimited();
		assertEquals(0L, limit.sleepNanos(false, 165.0));
		assertEquals(0L, limit.sleepNanos(true, 0.0));
		assertEquals(FrameLimitTest.HZ_165, limit.budgetNanos(false, 165.0));
		assertEquals(FrameLimitTest.SIXTY, limit.budgetNanos(true, 0.0));
	}

	@Test
	void aFixedLimitSleepsToItsRateWhateverTheDeviceSays() {
		final FrameLimit limit = FrameLimit.fixed(60);
		assertEquals(FrameLimitTest.SIXTY, limit.sleepNanos(true, 165.0));
		assertEquals(FrameLimitTest.SIXTY, limit.sleepNanos(false, 0.0));
		assertEquals(FrameLimitTest.SIXTY, limit.budgetNanos(true, 165.0));
		assertEquals(1, FrameLimit.fixed(-4).fps());
		assertEquals(FrameLimit.MAX_FPS, FrameLimit.fixed(100_000).fps());
	}

	@Test
	void theTextIsReadBack() {
		assertEquals("display", FrameLimit.display().toString());
		assertEquals("unlimited", FrameLimit.unlimited().toString());
		assertEquals("144", FrameLimit.fixed(144).toString());
		assertEquals(FrameLimit.display(), FrameLimit.parse(" Display "));
		assertEquals(FrameLimit.unlimited(), FrameLimit.parse("UNLIMITED"));
		assertEquals(FrameLimit.fixed(120), FrameLimit.parse("120"));
		assertNull(FrameLimit.parse("0"));
		assertNull(FrameLimit.parse("5000"));
		assertNull(FrameLimit.parse("fast"));
		assertNull(FrameLimit.parse(null));
		assertTrue(FrameLimit.fixed(30).equals(FrameLimit.fixed(30)) && !FrameLimit.fixed(30).equals(FrameLimit.fixed(60)));
	}
}
