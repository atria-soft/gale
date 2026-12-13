package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The effective limit of a context follows the vertical sync and the display it is told about, and the old target API keeps working. */
class FrameLimitContextTest {
	@Test
	void theDefaultFollowsTheDisplayAndTheEffectiveRateFollowsTheDeviceState() {
		final GaleContextTest context = new GaleContextTest();
		assertEquals(FrameLimit.display(), context.getFrameLimit());
		assertEquals(60, context.getTargetFps(), "before any window: 60");
		context.setDisplayPacing(true, 165.0);
		assertEquals(0L, context.framePaceNanos(), "vsync on: the present paces, no sleep");
		assertEquals(165, context.getTargetFps());
		assertEquals(6L, context.getTargetFrameTimeMs());
		context.setDisplayPacing(false, 165.0);
		assertEquals(6_060_606L, context.framePaceNanos(), "vsync off: the loop keeps to the refresh rate");
		context.setDisplayPacing(true, 144.0);
		assertEquals(144, context.getTargetFps(), "the window moved to another display");
		context.setDisplayPacing(true, 0.0);
		assertEquals(16_666_666L, context.framePaceNanos(), "a display that does not say its rate: 60");
	}

	@Test
	void setTargetFpsIsAFixedLimit() {
		final GaleContextTest context = new GaleContextTest();
		context.setDisplayPacing(true, 165.0);
		context.setTargetFps(60);
		assertEquals(FrameLimit.fixed(60), context.getFrameLimit());
		assertEquals(60, context.getTargetFps());
		assertEquals(16L, context.getTargetFrameTimeMs());
		assertEquals(16_666_666L, context.framePaceNanos());
		context.setTargetFps(5000);
		assertEquals(1000, context.getTargetFps());
		context.setFrameLimit(FrameLimit.unlimited());
		assertEquals(0L, context.framePaceNanos());
		assertEquals(165, context.getTargetFps(), "unlimited: the rate frames are judged against");
	}
}
