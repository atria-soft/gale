package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import org.atriasoft.gale.render.RenderException;
import org.junit.jupiter.api.Test;

/** The scratch memory of the OpenGL calls: marks give memory back, alignment holds, exhaustion is named. */
class GlScratchTest {
	@Test
	void aMarkGivesBackWhatWasAllocatedSince() {
		final GlScratch scratch = new GlScratch(256);
		assertEquals(0, scratch.used());
		try (GlScratch.Mark mark = scratch.mark()) {
			scratch.allocate(100, 4);
			assertTrue(scratch.used() >= 100);
			try (GlScratch.Mark inner = scratch.mark()) {
				scratch.allocate(50, 4);
			}
			assertTrue(scratch.used() < 160);
		}
		assertEquals(0, scratch.used());
	}

	@Test
	void anAllocationIsAlignedAndWritable() {
		final GlScratch scratch = new GlScratch(256);
		scratch.allocate(3, 1);
		final MemorySegment ints = scratch.allocate(16, 16);
		assertEquals(0, ints.address() % 16);
		ints.set(ValueLayout.JAVA_INT, 12, 42);
		assertEquals(42, ints.get(ValueLayout.JAVA_INT, 12));
		assertEquals(16, ints.byteSize());
	}

	@Test
	void aStringIsCopiedWithItsTerminator() {
		final GlScratch scratch = new GlScratch(256);
		final MemorySegment text = scratch.allocateFrom("gale_push.in_colors");
		assertEquals("gale_push.in_colors", text.getString(0));
		assertEquals(20, text.byteSize());
	}

	@Test
	void theMemoryIsNamedWhenItRunsOut() {
		final GlScratch scratch = new GlScratch(64);
		scratch.allocate(60, 1);
		final RenderException error = assertThrows(RenderException.class, () -> scratch.allocate(16, 1));
		assertTrue(error.getMessage().contains("scratch memory is exhausted"), error.getMessage());
		assertThrows(IllegalArgumentException.class, () -> scratch.allocate(-1, 1));
		assertThrows(IllegalArgumentException.class, () -> scratch.allocate(4, 3));
	}
}
