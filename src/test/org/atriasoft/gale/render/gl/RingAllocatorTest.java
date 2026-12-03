package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.RenderException;
import org.junit.jupiter.api.Test;

/** The allocator of the frame ring, without a context. */
class RingAllocatorTest {
	@Test
	void eachFrameHasItsOwnRegionRecycledWhenItBeginsAgain() {
		final RingAllocator ring = new RingAllocator(4096, 2);
		assertEquals(8192, ring.bufferBytes());
		ring.beginFrame(1);
		assertEquals(4096, ring.allocate(100, 16));
		assertEquals(4096 + 112, ring.allocate(10, 16), "aligned on 16 after 100 bytes");
		ring.beginFrame(2);
		assertEquals(0, ring.allocate(64, 256));
		ring.beginFrame(3);
		assertEquals(4096, ring.allocate(64, 256), "frame 3 takes the region of frame 1 again");
	}

	@Test
	void theAllocatorIsLeftAloneUntilTheNewBufferExists() {
		final RingAllocator ring = new RingAllocator(4096, 2);
		ring.beginFrame(1);
		assertEquals(4096, ring.allocate(100, 16));
		final long region = ring.grownRegion(5000);
		// the backend asks for the size of the new buffer before it changes anything, and may fail to make it
		assertEquals(8192 * 2, ring.bufferBytesFor(region));
		assertEquals(4096 * 2, ring.bufferBytes(), "nothing changed yet");
		assertEquals(4096, ring.regionBytes());
		assertEquals(4096 + 112, ring.allocate(10, 16), "the frame goes on in the old region");
		ring.grow(region);
		assertEquals(region, ring.regionBytes());
	}

	@Test
	void uniformBlocksAreAlignedForDynamicOffsets() {
		final RingAllocator ring = new RingAllocator(4096, 2);
		ring.beginFrame(2);
		assertEquals(0, ring.allocate(4, 16));
		assertEquals(256, ring.allocate(972, 256));
		assertEquals(256 + 972, ring.used());
		assertEquals(1280, ring.allocate(16, 256));
	}

	@Test
	void aFullRegionAsksTheRingToGrow() {
		final RingAllocator ring = new RingAllocator(4096, 2);
		ring.beginFrame(1);
		assertEquals(4096, ring.allocate(4000, 16));
		assertEquals(-1, ring.allocate(200, 16), "no room left in the region of frame 1");
		final long grown = ring.grownRegion(200);
		assertEquals(8192, grown);
		ring.grow(grown);
		assertEquals(16384, ring.bufferBytes());
		assertEquals(8192, ring.allocate(200, 16), "frame 1 goes on at the start of its region in the new buffer");
		assertEquals(20000 > 8192 * 4 ? -1 : 32768, ring.grownRegion(20000), "doubled until the request fits");
	}

	@Test
	void aRequestPastTheLimitIsANamedError() {
		final RingAllocator ring = new RingAllocator(4096, 2);
		ring.beginFrame(1);
		final RenderException error = assertThrows(RenderException.class, () -> ring.grownRegion(RingAllocator.MAX_REGION_BYTES + 1));
		assertTrue(error.getMessage().contains("exhausted"), error.getMessage());
	}

	@Test
	void misuseIsRefused() {
		final RingAllocator ring = new RingAllocator(100, 2);
		assertEquals(4096, ring.regionBytes(), "a region is rounded to 4096 bytes");
		assertThrows(IllegalStateException.class, () -> ring.allocate(4, 4), "no frame yet");
		ring.beginFrame(1);
		assertThrows(IllegalArgumentException.class, () -> ring.allocate(0, 4));
		assertThrows(IllegalArgumentException.class, () -> ring.allocate(4, 3), "not a power of two");
		assertThrows(IllegalArgumentException.class, () -> ring.grow(4096), "a ring only grows");
	}
}
