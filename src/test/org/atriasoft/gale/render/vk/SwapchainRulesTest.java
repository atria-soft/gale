package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.vk.SwapchainRules.Acquired;
import org.atriasoft.gale.render.vk.SwapchainRules.Extent;
import org.atriasoft.gale.render.vk.SwapchainRules.Presented;
import org.atriasoft.gale.render.vk.SwapchainRules.SurfaceFormat;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The decisions of the swapchain (lot R6.7, RENDER_VULKAN.md section 5 and decision V11), without Vulkan. */
class SwapchainRulesTest {
	private static final int FIFO = Vk.VK_PRESENT_MODE_FIFO_KHR;
	private static final int MAILBOX = Vk.VK_PRESENT_MODE_MAILBOX_KHR;
	private static final int IMMEDIATE = Vk.VK_PRESENT_MODE_IMMEDIATE_KHR;
	private static final int RELAXED = Vk.VK_PRESENT_MODE_FIFO_RELAXED_KHR;
	private static final Extent UNDEFINED = new Extent(SwapchainRules.UNDEFINED_EXTENT, SwapchainRules.UNDEFINED_EXTENT);
	private static final Extent MIN = new Extent(1, 1);
	private static final Extent MAX = new Extent(16384, 16384);

	@Test
	void withVsyncTheFramesWaitInFifo() {
		assertEquals(SwapchainRulesTest.FIFO, SwapchainRules.presentMode(true, List.of(SwapchainRulesTest.IMMEDIATE, SwapchainRulesTest.MAILBOX, SwapchainRulesTest.FIFO)));
		assertEquals(SwapchainRulesTest.FIFO, SwapchainRules.presentMode(true, List.of(SwapchainRulesTest.FIFO)));
		// FIFO is always offered, even when a surface forgets to say so
		assertEquals(SwapchainRulesTest.FIFO, SwapchainRules.presentMode(true, List.of(SwapchainRulesTest.MAILBOX)));
	}

	@Test
	void withoutVsyncMailboxThenImmediateThenFifo() {
		assertEquals(SwapchainRulesTest.MAILBOX,
				SwapchainRules.presentMode(false, List.of(SwapchainRulesTest.FIFO, SwapchainRulesTest.IMMEDIATE, SwapchainRulesTest.MAILBOX)));
		assertEquals(SwapchainRulesTest.MAILBOX, SwapchainRules.presentMode(false, List.of(SwapchainRulesTest.MAILBOX, SwapchainRulesTest.FIFO)));
		assertEquals(SwapchainRulesTest.IMMEDIATE,
				SwapchainRules.presentMode(false, List.of(SwapchainRulesTest.FIFO, SwapchainRulesTest.RELAXED, SwapchainRulesTest.IMMEDIATE)));
		assertEquals(SwapchainRulesTest.FIFO, SwapchainRules.presentMode(false, List.of(SwapchainRulesTest.FIFO, SwapchainRulesTest.RELAXED)));
		assertEquals(SwapchainRulesTest.FIFO, SwapchainRules.presentMode(false, List.of()));
	}

	@Test
	void oneImageMoreThanTheMinimumWithinTheMaximum() {
		assertEquals(3, SwapchainRules.imageCount(2, 8));
		assertEquals(5, SwapchainRules.imageCount(4, 0));
		assertEquals(3, SwapchainRules.imageCount(3, 3));
		assertEquals(2, SwapchainRules.imageCount(0, 0));
		assertEquals(4, SwapchainRules.imageCount(3, 0));
	}

	@Test
	void theCurrentExtentOfTheSurfaceWinsElseTheWindowWithinTheBounds() {
		assertEquals(new Extent(800, 600), SwapchainRules.extent(new Extent(800, 600), SwapchainRulesTest.MIN, SwapchainRulesTest.MAX, new Extent(640, 480)));
		assertEquals(new Extent(640, 480), SwapchainRules.extent(SwapchainRulesTest.UNDEFINED, SwapchainRulesTest.MIN, SwapchainRulesTest.MAX, new Extent(640, 480)));
		assertEquals(new Extent(16384, 1), SwapchainRules.extent(SwapchainRulesTest.UNDEFINED, SwapchainRulesTest.MIN, SwapchainRulesTest.MAX, new Extent(20000, 1)));
		assertEquals(new Extent(64, 64), SwapchainRules.extent(SwapchainRulesTest.UNDEFINED, new Extent(64, 64), SwapchainRulesTest.MAX, new Extent(10, 20)));
	}

	@Test
	void aMinimisedWindowHasNothingToPresent() {
		// X11 and Windows report 0 x 0 while minimised
		assertTrue(SwapchainRules.extent(new Extent(0, 0), SwapchainRulesTest.MIN, SwapchainRulesTest.MAX, new Extent(640, 480)).isEmpty());
		assertTrue(SwapchainRules.extent(SwapchainRulesTest.UNDEFINED, SwapchainRulesTest.MIN, SwapchainRulesTest.MAX, new Extent(0, 0)).isEmpty());
		assertTrue(new Extent(10, 0).isEmpty());
		assertFalse(new Extent(1, 1).isEmpty());
	}

	@Test
	void theFormatIsTheOneOfTheWindowWithoutSrgb() {
		final SurfaceFormat unorm = new SurfaceFormat(Vk.VK_FORMAT_B8G8R8A8_UNORM, Vk.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR);
		// the formats lavapipe offers to a headless surface, in its order
		assertEquals(unorm, SwapchainRules.format(List.of(new SurfaceFormat(Vk.VK_FORMAT_R8G8B8A8_UNORM, 0), unorm, new SurfaceFormat(Vk.VK_FORMAT_R8G8B8A8_SRGB, 0),
				new SurfaceFormat(Vk.VK_FORMAT_B8G8R8A8_SRGB, 0))));
		assertEquals(unorm, SwapchainRules.format(List.of(new SurfaceFormat(Vk.VK_FORMAT_UNDEFINED, Vk.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR))));
		assertNull(SwapchainRules.format(List.of(new SurfaceFormat(Vk.VK_FORMAT_B8G8R8A8_SRGB, 0), new SurfaceFormat(Vk.VK_FORMAT_R8G8B8A8_UNORM, 0))));
		assertNull(SwapchainRules.format(List.of()));
	}

	@Test
	void theWindowIsShownOpaqueWhenTheSurfaceAllowsIt() {
		assertEquals(Vk.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR, SwapchainRules.compositeAlpha(Vk.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR | Vk.VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR));
		assertEquals(Vk.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR, SwapchainRules.compositeAlpha(Vk.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR | Vk.VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR));
		assertEquals(Vk.VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR,
				SwapchainRules.compositeAlpha(Vk.VK_COMPOSITE_ALPHA_PRE_MULTIPLIED_BIT_KHR | Vk.VK_COMPOSITE_ALPHA_POST_MULTIPLIED_BIT_KHR));
	}

	@Test
	void theSwapchainIsMadeAgainWhenItIsStaleTheVsyncChangedOrTheWindowResized() {
		final Extent size = new Extent(640, 480);
		assertTrue(SwapchainRules.mustRemake(false, false, false, false, size, size));
		assertFalse(SwapchainRules.mustRemake(true, false, false, false, size, size));
		assertTrue(SwapchainRules.mustRemake(true, true, false, false, size, size));
		assertTrue(SwapchainRules.mustRemake(true, false, false, true, size, size));
		assertTrue(SwapchainRules.mustRemake(true, false, true, false, size, size));
		assertTrue(SwapchainRules.mustRemake(true, false, false, false, size, new Extent(641, 480)));
	}

	@Test
	void whatFollowsAnAcquisition() {
		assertEquals(Acquired.PRESENT, SwapchainRules.afterAcquire(Vk.VK_SUCCESS));
		assertEquals(Acquired.PRESENT_THEN_REMAKE, SwapchainRules.afterAcquire(Vk.VK_SUBOPTIMAL_KHR));
		assertEquals(Acquired.REMAKE_AND_RETRY, SwapchainRules.afterAcquire(Vk.VK_ERROR_OUT_OF_DATE_KHR));
		assertEquals(Acquired.SKIP, SwapchainRules.afterAcquire(Vk.VK_TIMEOUT));
		assertEquals(Acquired.SKIP, SwapchainRules.afterAcquire(Vk.VK_NOT_READY));
		assertEquals(Acquired.FAIL, SwapchainRules.afterAcquire(Vk.VK_ERROR_SURFACE_LOST_KHR));
		assertEquals(Acquired.FAIL, SwapchainRules.afterAcquire(Vk.VK_ERROR_DEVICE_LOST));
	}

	@Test
	void whatFollowsAPresentation() {
		assertEquals(Presented.DONE, SwapchainRules.afterPresent(Vk.VK_SUCCESS));
		assertEquals(Presented.SUBOPTIMAL, SwapchainRules.afterPresent(Vk.VK_SUBOPTIMAL_KHR));
		assertEquals(Presented.OUT_OF_DATE, SwapchainRules.afterPresent(Vk.VK_ERROR_OUT_OF_DATE_KHR));
		assertEquals(Presented.FAIL, SwapchainRules.afterPresent(Vk.VK_ERROR_SURFACE_LOST_KHR));
	}

	@Test
	void aSuboptimalSwapchainIsNotMadeAgainAtEachFrame() {
		// the surface changed (extent, transform): made again at once
		assertTrue(SwapchainRules.suboptimalDue(true, 0));
		// the surface is as it was: not at each frame, once the retry delay is over
		assertFalse(SwapchainRules.suboptimalDue(false, 0));
		assertFalse(SwapchainRules.suboptimalDue(false, 1));
		assertFalse(SwapchainRules.suboptimalDue(false, SwapchainRules.SUBOPTIMAL_RETRY_FRAMES - 1));
		assertTrue(SwapchainRules.suboptimalDue(false, SwapchainRules.SUBOPTIMAL_RETRY_FRAMES));
	}

	@Test
	void theModesAreNamedForTheLog() {
		assertEquals(List.of("MAILBOX", "FIFO", "IMMEDIATE", "FIFO_RELAXED", "mode 7"),
				SwapchainRules.modeNames(List.of(SwapchainRulesTest.MAILBOX, SwapchainRulesTest.FIFO, SwapchainRulesTest.IMMEDIATE, SwapchainRulesTest.RELAXED, 7)));
	}
}
