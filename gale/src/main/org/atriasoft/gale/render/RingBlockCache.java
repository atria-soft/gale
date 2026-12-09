package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * The "a program keeps its uniforms" rule (§2.5), the same for every backend: a block bound twice in a frame without
 * change (same {@link UniformData}, same version) reuses the slice of the ring it was copied to the first time. One
 * cache per frame.
 */
public final class RingBlockCache {
	private record Entry(long version, TransientSlice slice) {
	}

	private final Map<UniformData, Entry> entries = new IdentityHashMap<>();
	private int copies;
	private int reuses;

	/**
	 * The slice holding the current content of a block.
	 * @param data the block values
	 * @param allocator takes a slice of the ring of the given size, when a copy is needed
	 * @return the slice, written with the data
	 */
	public TransientSlice slice(final UniformData data, final LongFunction<TransientSlice> allocator) {
		final Entry known = this.entries.get(data);
		if (known != null && known.version() == data.version()) {
			this.reuses++;
			return known.slice();
		}
		final long size = data.layout().size();
		final TransientSlice slice = allocator.apply(size);
		MemorySegment.copy(data.data(), 0, slice.memory(), 0, size);
		this.entries.put(data, new Entry(data.version(), slice));
		this.copies++;
		return slice;
	}

	/**
	 * Number of copies made to the ring.
	 * @return the count
	 */
	public int copies() {
		return this.copies;
	}

	/**
	 * Number of binds that reused a slice.
	 * @return the count
	 */
	public int reuses() {
		return this.reuses;
	}
}
