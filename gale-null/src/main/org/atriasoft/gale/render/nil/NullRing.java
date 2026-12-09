package org.atriasoft.gale.render.nil;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.Set;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.TransientSlice;

/** One ring of the null device (vertices, indices or uniforms): one region per frame in flight, a bump allocator each. */
final class NullRing {
	private final NullBuffer buffer;
	private final MemorySegment memory;
	private final long regionBytes;
	private final int slots;
	private final long alignment;
	private long cursor;

	NullRing(final NullDevice owner, final String label, final BufferUsage usage, final long regionBytes, final int slots,
			final long alignment) {
		this.regionBytes = regionBytes;
		this.slots = slots;
		this.alignment = alignment;
		this.buffer = new NullBuffer(owner, new BufferDesc(label, regionBytes * slots, Set.of(usage), BufferUpdate.DYNAMIC));
		this.memory = Arena.ofAuto().allocate(regionBytes * slots, 16);
	}

	NullBuffer buffer() {
		return this.buffer;
	}

	/** Recycle the region of a frame. */
	void beginFrame() {
		this.cursor = 0;
	}

	TransientSlice allocate(final long frameIndex, final long bytes) {
		final long start = (this.cursor + this.alignment - 1) / this.alignment * this.alignment;
		if (start + bytes > this.regionBytes) {
			throw new RenderException(this.buffer.label(), "ring exhausted: " + bytes + " bytes asked, " + (this.regionBytes - start)
					+ " left in this frame", "");
		}
		this.cursor = start + bytes;
		final long offset = (frameIndex % this.slots) * this.regionBytes + start;
		return new TransientSlice(this.buffer, offset, bytes, this.memory.asSlice(offset, bytes), frameIndex);
	}
}
