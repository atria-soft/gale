package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.atriasoft.gale.render.gl.GlSwapInterval.GlxPlan;
import org.junit.jupiter.api.Test;

/**
 * Which GLX extension sets the swap interval (the vertical sync, decision V11), without a context: EXT first, then MESA, then SGI,
 * which cannot set 0.
 */
class GlSwapIntervalTest {
	@Test
	void extIsPreferredThenMesaThenSgi() {
		for (final int interval : new int[] { 0, 1 }) {
			assertEquals(GlxPlan.EXT, GlSwapInterval.plan(true, true, true, interval));
			assertEquals(GlxPlan.EXT, GlSwapInterval.plan(true, false, false, interval));
			assertEquals(GlxPlan.MESA, GlSwapInterval.plan(false, true, true, interval));
			assertEquals(GlxPlan.MESA, GlSwapInterval.plan(false, true, false, interval));
			assertEquals(GlxPlan.NONE, GlSwapInterval.plan(false, false, false, interval));
		}
	}

	@Test
	void sgiAloneCannotSetZero() {
		assertEquals(GlxPlan.SGI, GlSwapInterval.plan(false, false, true, 1));
		assertEquals(GlxPlan.SGI_CANNOT_ZERO, GlSwapInterval.plan(false, false, true, 0));
	}
}
