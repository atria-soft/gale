package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SegmentAllocator;

import org.atriasoft.gale.render.RenderException;

/**
 * The temporary memory of the Vulkan calls (RENDER_VULKAN.md section 1.5): a bump allocator on one native segment, for the
 * render thread only. Creations and recordings take their structures here, between a {@link #mark()} and its close, which
 * gives the memory back: no malloc per call. What must outlive the call (mapped memory, callbacks) lives in an arena.
 * <p>
 * The memory is not zeroed: the generated {@code allocate} of each structure zeroes it.
 */
public final class VkScratch implements SegmentAllocator {
	/** Default size. */
	public static final long DEFAULT_BYTES = 256L * 1024;

	private final MemorySegment memory;
	private long used;

	/** A position to come back to: closing it gives back what was allocated since. */
	public final class Mark implements AutoCloseable {
		private final long position;

		private Mark(final long position) {
			this.position = position;
		}

		@Override
		public void close() {
			VkScratch.this.used = this.position;
		}
	}

	/**
	 * Build a scratch allocator.
	 * @param arena owns the memory
	 * @param bytes its size
	 */
	public VkScratch(final Arena arena, final long bytes) {
		this.memory = arena.allocate(bytes, 16);
	}

	@Override
	public MemorySegment allocate(final long byteSize, final long byteAlignment) {
		if (byteSize < 0 || byteAlignment <= 0 || (byteAlignment & byteAlignment - 1) != 0) {
			throw new IllegalArgumentException("size " + byteSize + ", alignment " + byteAlignment);
		}
		final long base = this.memory.address();
		final long start = (base + this.used + byteAlignment - 1 & -byteAlignment) - base;
		if (start + byteSize > this.memory.byteSize()) {
			throw new RenderException("vulkan", "the scratch memory is exhausted: " + byteSize + " bytes asked, " + (this.memory.byteSize() - this.used) + " of "
					+ this.memory.byteSize() + " left (a mark not closed?)", "");
		}
		this.used = start + byteSize;
		return this.memory.asSlice(start, byteSize);
	}

	/**
	 * Remember the current position.
	 * @return the mark, to close (try-with-resources) when the allocations made since are no longer used
	 */
	public Mark mark() {
		return new Mark(this.used);
	}

	/**
	 * Bytes in use.
	 * @return the bytes allocated and not given back
	 */
	public long used() {
		return this.used;
	}
}
