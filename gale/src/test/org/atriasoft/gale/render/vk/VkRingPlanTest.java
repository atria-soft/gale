package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RingAllocator;
import org.atriasoft.gale.render.vk.VkRing.Placement;
import org.junit.jupiter.api.Test;

/** Where a request of a ring goes (RENDER_VULKAN.md sections 4.3 and 4.4): the frame ring grows, the staging ring does not. */
class VkRingPlanTest {
	private static final long MIB = 1L << 20;

	@Test
	void aRequestThatFitsTakesTheNextSliceOfTheRegionOfTheFrame() {
		final RingAllocator ring = new RingAllocator(4 * VkRingPlanTest.MIB, 2);
		ring.beginFrame(3);
		final Placement first = VkRing.place(ring, 100, 16, true);
		final Placement second = VkRing.place(ring, 100, 256, true);
		assertEquals(4 * VkRingPlanTest.MIB, first.offset(), "frame 3 is in the second region");
		assertEquals(4 * VkRingPlanTest.MIB + 256, second.offset());
		assertTrue(first.fits() && !first.grows());
	}

	@Test
	void theFrameRingDoublesUntilTheRequestFitsUpTo256MiB() {
		final RingAllocator ring = new RingAllocator(4 * VkRingPlanTest.MIB, 2);
		ring.beginFrame(1);
		VkRing.place(ring, 3 * VkRingPlanTest.MIB, 16, true);
		final Placement more = VkRing.place(ring, 2 * VkRingPlanTest.MIB, 16, true);
		assertFalse(more.fits());
		assertEquals(8 * VkRingPlanTest.MIB, more.grownRegion(), "doubled once");
		assertEquals(32 * VkRingPlanTest.MIB, VkRing.place(ring, 20 * VkRingPlanTest.MIB, 16, true).grownRegion(), "doubled until it holds the request");
		ring.grow(more.grownRegion());
		final Placement after = VkRing.place(ring, 2 * VkRingPlanTest.MIB, 16, false);
		assertEquals(8 * VkRingPlanTest.MIB, after.offset(), "the frame goes on at the start of its region in the new buffer");
		assertThrows(RenderException.class, () -> VkRing.place(ring, 300 * VkRingPlanTest.MIB, 16, true));
	}

	@Test
	void theStagingRingSendsWhatDoesNotFitOutsideAndKeepsItsRoom() {
		final RingAllocator ring = new RingAllocator(8 * VkRingPlanTest.MIB, 2);
		ring.beginFrame(2);
		VkRingPlanTest.assertOutside(VkRing.place(ring, 9 * VkRingPlanTest.MIB, 16, false));
		final Placement small = VkRing.place(ring, 4096, 16, false);
		assertEquals(0, small.offset(), "the big one took nothing");
		ring.beginFrame(4);
		assertEquals(0, VkRing.place(ring, 8 * VkRingPlanTest.MIB, 16, false).offset(), "the region of frame 2 is recycled for frame 4");
	}

	private static void assertOutside(final Placement placement) {
		assertTrue(!placement.fits() && !placement.grows(), placement.toString());
	}
}
