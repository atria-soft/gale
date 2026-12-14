package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;

import org.atriasoft.gale.render.RenderException;

/**
 * The temporary memory of the OpenGL calls (doc/SDL_S5.md section 3.4): a bump allocator on one native segment, for the render thread
 * only, as the Vulkan backend has ({@code VkScratch}). A call that needs an integer out, a string or an array takes its memory
 * here, between a {@link #mark()} and its close, which gives the memory back: no malloc per call. What must outlive the call (mapped
 * memory) lives in an arena of its own. It replaces {@code MemoryStack} and the array overloads of LWJGL.
 * <p>
 * The memory is not zeroed. It is owned by an automatic arena (freed with the device that holds it): a device given up from
 * another thread (the context lost) has nothing to close.
 */
final class GlScratch implements SegmentAllocator {
	/** Default size: the largest thing it carries is a block of uniforms or a label. */
	static final long DEFAULT_BYTES = 64L * 1024;

	private final MemorySegment memory;
	private long used;

	/** A position to come back to: closing it gives back what was allocated since. */
	final class Mark implements AutoCloseable {
		private final long position;

		private Mark(final long position) {
			this.position = position;
		}

		@Override
		public void close() {
			GlScratch.this.used = this.position;
		}
	}

	/**
	 * Build a scratch allocator.
	 * @param bytes its size
	 */
	GlScratch(final long bytes) {
		this.memory = Arena.ofAuto().allocate(bytes, 16);
	}

	@Override
	public MemorySegment allocate(final long byteSize, final long byteAlignment) {
		if (byteSize < 0 || byteAlignment <= 0 || (byteAlignment & byteAlignment - 1) != 0) {
			throw new IllegalArgumentException("size " + byteSize + ", alignment " + byteAlignment);
		}
		final long base = this.memory.address();
		final long start = (base + this.used + byteAlignment - 1 & -byteAlignment) - base;
		if (start + byteSize > this.memory.byteSize()) {
			throw new RenderException("gl", "the scratch memory is exhausted: " + byteSize + " bytes asked, " + (this.memory.byteSize() - this.used)
					+ " of " + this.memory.byteSize() + " left (a mark not closed?)", "");
		}
		this.used = start + byteSize;
		return this.memory.asSlice(start, byteSize);
	}

	/**
	 * Remember the current position.
	 * @return the mark, to close (try-with-resources) when the allocations made since are no longer used
	 */
	Mark mark() {
		return new Mark(this.used);
	}

	/**
	 * Bytes in use.
	 * @return the bytes allocated and not given back
	 */
	long used() {
		return this.used;
	}

	/**
	 * Bytes left.
	 * @return the size of the memory minus the bytes in use
	 */
	long remaining() {
		return this.memory.byteSize() - this.used;
	}
}
