package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The input events of another window are traced at the first one and at each power of ten. Nothing of SDL is loaded. */
class SdlWindowTraceTest {
	@Test
	void thePowersOfTenAreTraced() {
		for (final long value : new long[] { 1L, 10L, 100L, 1000L, 1_000_000L }) {
			assertTrue(SdlWindow.isPowerOfTen(value), Long.toString(value));
		}
	}

	@Test
	void theOthersAreNot() {
		for (final long value : new long[] { 0L, 2L, 9L, 11L, 20L, 101L, 110L, 999L, 1001L }) {
			assertFalse(SdlWindow.isPowerOfTen(value), Long.toString(value));
		}
	}
}
