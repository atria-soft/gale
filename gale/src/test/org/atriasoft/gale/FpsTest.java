package org.atriasoft.gale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/** The periodic statistics: off unless asked, and their times in milliseconds. */
class FpsTest {

	@Test
	void theStatisticsAreOffUnlessAskedAndThePropertyWins() {
		assertFalse(Fps.enabled(null, false));
		assertTrue(Fps.enabled(null, true));
		assertTrue(Fps.enabled(" TRUE ", false));
		assertFalse(Fps.enabled("false", true));
		assertFalse(Fps.enabled("yes", false));
		assertTrue(Fps.enabled("yes", true));
	}

	@Test
	void theTimesArePrintedInMilliseconds() {
		final AtomicLong clock = new AtomicLong(1);
		final Fps fps = new Fps("System", false, clock::get);
		// two turns that draw, of 2.5 ms and 150 ms, the second one ten seconds after the first
		fps.tic();
		fps.incrementCounter();
		clock.addAndGet(2_500_000L);
		fps.toc();
		clock.addAndGet(11_000_000_000L);
		fps.tic();
		fps.incrementCounter();
		clock.addAndGet(150_000_000L);
		fps.toc();

		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		final PrintStream previous = System.out;
		System.setOut(new PrintStream(bytes, true, StandardCharsets.UTF_8));
		try {
			fps.draw();
		} finally {
			System.setOut(previous);
		}
		assertEquals("System : Active : min 2.500 ms / avg 76.250 ms / max 150.000 ms", bytes.toString(StandardCharsets.UTF_8).strip());
	}
}
