package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.BlockLeaves.Leaf;
import org.junit.jupiter.api.Test;

/** What is sent to a program, and what is not: only the uniforms that changed for THAT program. */
class UniformBlockWriterTest {
	private static final class Recorder implements UniformBlockWriter.Sink {
		final List<String> calls = new ArrayList<>();

		@Override
		public void floats(final int location, final UniformType type, final int count, final float[] values) {
			this.calls.add(location + ":" + type + "x" + count + "=" + java.util.Arrays.toString(values));
		}

		@Override
		public void ints(final int location, final UniformType type, final int count, final int[] values) {
			this.calls.add(location + ":" + type + "x" + count + "=" + java.util.Arrays.toString(values));
		}
	}

	private static final BlockLayout LAYOUT = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("color", UniformType.VEC4)
			.addArray("w", UniformType.FLOAT, 2).add("n", UniformType.INT).build();

	private static UniformBlockWriter writer(final int... locations) {
		final List<Leaf> leaves = BlockLeaves.flatten(LAYOUT, "p.");
		return new UniformBlockWriter(leaves, locations, LAYOUT.size());
	}

	private static MemorySegment block(final Arena arena, final float r, final float w0, final int n) {
		final MemorySegment data = arena.allocate(LAYOUT.size());
		data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 0, r);
		data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 16, w0);
		data.set(ValueLayout.JAVA_INT_UNALIGNED, 24, n);
		return data;
	}

	@Test
	void theFirstSendWritesEveryActiveUniformThenOnlyTheChangedOnes() {
		try (Arena arena = Arena.ofConfined()) {
			final UniformBlockWriter writer = writer(3, 4, 5);
			final Recorder recorder = new Recorder();
			final Object source = new Object();
			assertEquals(3, writer.write(source, 1, block(arena, 1f, 2f, 3), recorder));
			assertEquals(3, recorder.calls.size());
			recorder.calls.clear();
			// same version of the same data: nothing to look at
			assertEquals(0, writer.write(source, 1, block(arena, 9f, 9f, 9), recorder));
			// a new version with one value changed: one uniform
			assertEquals(1, writer.write(source, 2, block(arena, 1f, 2f, 4), recorder));
			assertEquals(List.of("5:INTx1=[4]"), recorder.calls);
		}
	}

	@Test
	void aUniformTheLinkerDroppedIsNeverWritten() {
		try (Arena arena = Arena.ofConfined()) {
			final UniformBlockWriter writer = writer(3, -1, 5);
			assertEquals(2, writer.activeCount());
			final Recorder recorder = new Recorder();
			assertEquals(2, writer.write(new Object(), 1, block(arena, 1f, 2f, 3), recorder));
			assertEquals(List.of("3:VEC4x1=[1.0, 0.0, 0.0, 0.0]", "5:INTx1=[3]"), recorder.calls);
		}
	}

	@Test
	void eachProgramKeepsItsOwnMemory() {
		try (Arena arena = Arena.ofConfined()) {
			// two programs share the push constants; the second one was not used while the values changed
			final UniformBlockWriter first = writer(1, 2, 3);
			final UniformBlockWriter second = writer(1, 2, 3);
			final Recorder recorder = new Recorder();
			final Object source = new Object();
			first.write(source, 1, block(arena, 1f, 2f, 3), recorder);
			recorder.calls.clear();
			assertEquals(0, first.write(source, 1, block(arena, 1f, 2f, 3), recorder));
			// the second program gets everything the first one already has
			assertEquals(3, second.write(source, 1, block(arena, 1f, 2f, 3), recorder));
		}
	}

	@Test
	void forgettingSendsEverythingAgain() {
		try (Arena arena = Arena.ofConfined()) {
			final UniformBlockWriter writer = writer(1, 2, 3);
			final Recorder recorder = new Recorder();
			final Object source = new Object();
			writer.write(source, 1, block(arena, 1f, 2f, 3), recorder);
			writer.forget();
			assertEquals(3, writer.write(source, 1, block(arena, 1f, 2f, 3), recorder));
		}
	}
}
