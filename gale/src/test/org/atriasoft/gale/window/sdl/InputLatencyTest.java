package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The latency of the inputs of the SDL window (lot S1.3): from SDL's stamp to the end of the actions. */
class InputLatencyTest {
	private static final long MS = 1_000_000L;

	@Test
	void nothingMeasuredIsZero() {
		final InputLatency latency = new InputLatency();
		assertFalse(latency.hasPending());
		assertEquals(0, latency.summary().count());
		assertEquals(0.0, latency.summary().maxMs());
	}

	@Test
	void theDelayIsTheEndOfTheActionsMinusTheStampOfEachInput() {
		final InputLatency latency = new InputLatency();
		latency.stamped(10 * InputLatencyTest.MS);
		latency.stamped(12 * InputLatencyTest.MS);
		assertTrue(latency.hasPending());
		latency.delivered(16 * InputLatencyTest.MS);
		assertFalse(latency.hasPending());
		final InputLatency.Summary summary = latency.summary();
		assertEquals(2, summary.count());
		assertEquals(5.0, summary.meanMs(), 1e-9, "(6 + 4) / 2");
		assertEquals(4.0, summary.p50Ms(), 1e-9);
		assertEquals(6.0, summary.maxMs(), 1e-9);
	}

	@Test
	void aStampAheadOfTheClockCountsAsZero() {
		final InputLatency latency = new InputLatency();
		latency.stamped(20 * InputLatencyTest.MS);
		latency.delivered(15 * InputLatencyTest.MS);
		assertEquals(0.0, latency.summary().maxMs());
		assertEquals(1, latency.summary().count());
	}

	@Test
	void thePercentilesComeFromTheOrderedDelays() {
		final InputLatency latency = new InputLatency();
		for (int i = 1; i <= 100; i++) {
			latency.stamped(0);
			latency.delivered(i * InputLatencyTest.MS);
		}
		final InputLatency.Summary summary = latency.summary();
		assertEquals(100, summary.count());
		assertEquals(50.0, summary.p50Ms(), 1e-9);
		assertEquals(99.0, summary.p99Ms(), 1e-9);
		assertEquals(100.0, summary.maxMs(), 1e-9);
		assertEquals(50.5, summary.meanMs(), 1e-9);
	}

	@Test
	void theWindowKeepsTheLastSamplesButTheTotalsKeepEverything() {
		final InputLatency latency = new InputLatency();
		latency.stamped(0);
		latency.delivered(1000 * InputLatencyTest.MS);
		for (int i = 0; i < InputLatency.WINDOW; i++) {
			latency.stamped(0);
			latency.delivered(InputLatencyTest.MS);
		}
		final InputLatency.Summary summary = latency.summary();
		assertEquals(InputLatency.WINDOW + 1, summary.count());
		assertEquals(1.0, summary.p99Ms(), 1e-9, "the 1000 ms sample left the window");
		assertEquals(1000.0, summary.maxMs(), 1e-9, "the worst is kept whole");
	}

	@Test
	void tooManyPendingStampsDropTheOldestAndCountThem() {
		final InputLatency latency = new InputLatency();
		for (int i = 0; i < InputLatency.PENDING_MAX + 3; i++) {
			latency.stamped(i);
		}
		assertEquals(3, latency.dropped());
		latency.delivered(1);
		assertEquals(InputLatency.PENDING_MAX, latency.summary().count());
	}

	@Test
	void theReportComesOnceASecondAndOnlyWithNewInputs() {
		final InputLatency latency = new InputLatency();
		assertNull(latency.reportIfDue(5_000_000_000L), "no input yet");
		latency.stamped(4_000_000_000L);
		latency.delivered(4_001_000_000L);
		final String line = latency.reportIfDue(5_000_000_000L);
		assertTrue(line != null && line.contains("1 inputs"), line);
		assertNull(latency.reportIfDue(6_500_000_000L), "no new input");
		latency.stamped(6_000_000_000L);
		latency.delivered(6_001_000_000L);
		assertNull(latency.reportIfDue(5_500_000_000L), "less than a second after the last report");
		assertTrue(latency.reportIfDue(6_100_000_000L).contains("2 inputs"));
	}

	@Test
	void theMaxOfTheReportIsThatOfTheLastSecondNotOfTheWholeRun() {
		final InputLatency latency = new InputLatency();
		latency.stamped(1_000_000_000L);
		latency.delivered(14_000_000_000L);
		final String first = latency.reportIfDue(14_000_000_000L);
		assertTrue(first != null && first.contains("max 13000.00 ms since the last report"), first);
		latency.stamped(15_000_000_000L);
		latency.delivered(15_002_000_000L);
		final String second = latency.reportIfDue(15_100_000_000L);
		assertTrue(second != null && second.contains("max 2.00 ms since the last report (13000.00 ms over the run)"), "the outlier of 13 s does not stick: " + second);
		assertEquals(13000.0, latency.summary().maxMs(), 1e-9, "the whole-run max stays available");
		assertEquals(0.0, latency.summary().recentMaxMs(), 1e-9, "and the window starts again after a report");
	}

	@Test
	void aStampOffTheClockOfSdlIsTimedFromItsReading() {
		// x11's raw motions: the X server's milliseconds given as nanoseconds, so the stamp is far behind the clock of SDL
		final InputLatency latency = new InputLatency();
		latency.stamped(34 * InputLatencyTest.MS, 34_000 * InputLatencyTest.MS);
		latency.stamped(34_001 * InputLatencyTest.MS, 34_001 * InputLatencyTest.MS);
		latency.delivered(34_003 * InputLatencyTest.MS);
		assertEquals(1, latency.restamped());
		assertEquals(3.0, latency.summary().maxMs(), 1e-9, "from the reading, not 33 966 ms from the stamp");
		assertTrue(latency.reportIfDue(34_003 * InputLatencyTest.MS + 1_000_000_000L).contains("1 inputs had a timestamp off SDL's clock"));
	}

	@Test
	void aStampALittleAheadOrUnderASecondBehindIsBelieved() {
		final InputLatency latency = new InputLatency();
		latency.stamped(102 * InputLatencyTest.MS, 100 * InputLatencyTest.MS);
		latency.stamped(200 * InputLatencyTest.MS, 1_100 * InputLatencyTest.MS);
		latency.delivered(1_100 * InputLatencyTest.MS);
		assertEquals(0, latency.restamped());
		assertEquals(998.0, latency.summary().maxMs(), 1e-9, "the stamp 2 ms ahead of its reading is believed too");
		assertEquals(900.0, latency.summary().p50Ms(), 1e-9);
	}
}
