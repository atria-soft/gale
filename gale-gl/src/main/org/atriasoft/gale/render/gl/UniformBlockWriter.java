package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;

import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.BlockLeaves.Leaf;

/**
 * Sends a block of values (the push constants, the Draw block of a legacy program) to the uniforms of one program, only
 * the uniforms whose bytes changed since the last send to <em>that</em> program: OpenGL keeps the values of a uniform per
 * program, so the memory of what was sent lives here, with the program, and a program that was not used for a while gets
 * what it missed when it is used again (the push constants of Vulkan survive a pipeline switch, the uniforms of a
 * GL program do not follow it: RENDER_API.md section 5.2). Pure: the OpenGL calls are the {@link Sink}.
 */
final class UniformBlockWriter {
	/** Where the values go: {@code glProgramUniform*v}. */
	interface Sink {
		/**
		 * Float values of a uniform.
		 * @param location the uniform location
		 * @param type type of one element
		 * @param count number of elements
		 * @param values packed values
		 */
		void floats(int location, UniformType type, int count, float[] values);

		/**
		 * Integer, unsigned or bool values of a uniform.
		 * @param location the uniform location
		 * @param type type of one element
		 * @param count number of elements
		 * @param values packed values
		 */
		void ints(int location, UniformType type, int count, int[] values);
	}

	private final Leaf[] leaves;
	private final int[] locations;
	private final byte[] sent;
	private final boolean[] known;
	private WeakReference<Object> lastSource = new WeakReference<>(null);
	private long lastVersion = -1L;

	/**
	 * @param leaves the uniforms of the block
	 * @param locations the location of each leaf in the program, -1 for one the linker dropped (never written)
	 * @param blockSize size of the block in bytes
	 */
	UniformBlockWriter(final List<Leaf> leaves, final int[] locations, final int blockSize) {
		this.leaves = leaves.toArray(new Leaf[0]);
		this.locations = locations.clone();
		this.sent = new byte[blockSize];
		this.known = new boolean[this.leaves.length];
	}

	/**
	 * Number of uniforms the program really has (their location is known).
	 * @return the count
	 */
	int activeCount() {
		int count = 0;
		for (final int location : this.locations) {
			if (location >= 0) {
				count++;
			}
		}
		return count;
	}

	/**
	 * Send what changed.
	 * @param source the object holding the values (a UniformData): with {@code version}, what identifies them
	 * @param version version of the values; the same source and version as the last call means nothing changed
	 * @param data the block, laid out as its layout says
	 * @param sink where the uniforms go
	 * @return the number of uniforms written
	 */
	int write(final Object source, final long version, final MemorySegment data, final Sink sink) {
		if (source == this.lastSource.get() && version == this.lastVersion) {
			return 0;
		}
		int written = 0;
		for (int i = 0; i < this.leaves.length; i++) {
			final Leaf leaf = this.leaves[i];
			if (this.locations[i] < 0) {
				continue;
			}
			final int extent = leaf.extent();
			final MemorySegment current = data.asSlice(leaf.offset(), extent);
			final MemorySegment before = MemorySegment.ofArray(this.sent).asSlice(leaf.offset(), extent);
			if (this.known[i] && current.mismatch(before) < 0) {
				continue;
			}
			if (leaf.type().isFloat()) {
				sink.floats(this.locations[i], leaf.type(), leaf.count(), BlockLeaves.floats(leaf, data));
			} else {
				sink.ints(this.locations[i], leaf.type(), leaf.count(), BlockLeaves.ints(leaf, data));
			}
			before.copyFrom(current);
			this.known[i] = true;
			written++;
		}
		this.lastSource = new WeakReference<>(source);
		this.lastVersion = version;
		return written;
	}

	/** Forget what was sent: the next {@link #write} sends everything (the program was linked again, the context is new). */
	void forget() {
		Arrays.fill(this.known, false);
		this.lastSource = new WeakReference<>(null);
		this.lastVersion = -1L;
	}
}
