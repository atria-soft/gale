package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The sub-allocator of the Vulkan memory, in place of VMA (RENDER_VULKAN.md section 4.2). Pure: it decides, a {@link Source}
 * makes and frees the VkDeviceMemory ({@link VkMemory} with Vulkan, a fake in the tests).
 * <ul>
 * <li>A pool per (memory type, linear or optimal): buffers and images never share a block, so bufferImageGranularity
 * never applies.</li>
 * <li>Blocks of {@link #DEVICE_BLOCK_BYTES} on a DEVICE_LOCAL heap, {@link #HOST_BLOCK_BYTES} on another, at most an eighth
 * of the heap. A block of a linear pool in HOST_VISIBLE and HOST_COHERENT memory is mapped once, by the source, when it is
 * made. The host blocks are as big as the others because they hold the staging of the uploads: a 2048 x 2048 texture is
 * 16 MiB, and a level load stages dozens of them, which must find room in blocks kept by {@link #trim()} instead of
 * making and freeing a VkDeviceMemory (and mapping it) each.</li>
 * <li>In a block: the free ranges by offset (merge) and by size (best fit); the alignment is padding at the front of the
 * range taken, which goes with the allocation; a range freed is merged with its free neighbours.</li>
 * <li>A request above half a block has a VkDeviceMemory of its own (dedicated), freed with it; for the staging of the uploads
 * ({@link MemoryUse#STAGING}) the limit is a whole block, a single big upload takes a block that stays for the next ones. An
 * object whose driver requires a VkDeviceMemory of its own ({@link Dedication#REQUIRED}) always gets one, whatever its size; one
 * that it prefers ({@link Dedication#PREFERRED}: a render target) gets one while the memory lasts, then a block.</li>
 * <li>An empty block stays in its pool; {@link #trim()} (at each beginFrame) gives back the empty blocks but one per pool.</li>
 * <li>Out of memory (the source returns 0): every empty block is given back and the allocation tried once more; then the
 * next memory type the use accepts (the ring leaves the BAR for host memory); then a {@link RenderException} with the
 * label, the size and the budget of the heap. No eviction.</li>
 * <li>Budget (VK_EXT_memory_budget, given by the source): a warning when the Vulkan memory of a heap goes above
 * {@link #BUDGET_WARNING} of its budget.</li>
 * </ul>
 * Render thread only (not thread safe).
 */
public final class BlockAllocator {
	/** Size of a block on a DEVICE_LOCAL heap. */
	public static final long DEVICE_BLOCK_BYTES = 64L << 20;
	/** Size of a block on another heap (the staging of the uploads lives there, see the class comment). */
	public static final long HOST_BLOCK_BYTES = 64L << 20;
	/** Share of the budget of a heap above which a warning is logged. */
	public static final double BUDGET_WARNING = 0.9;
	private static final Logger LOGGER = LoggerFactory.getLogger(BlockAllocator.class);
	/**
	 * Types never used: protected memory needs a feature gale does not enable, lazily allocated memory is for transient attachments
	 * only, and the AMD coherent and uncached device memory (VK_AMD_device_coherent_memory, RADV lists such types) and the RDMA
	 * memory of NVIDIA need a feature or an extension gale never enables (using them without it is invalid, and an uncached type is slow).
	 */
	private static final int EXCLUDED = Vk.VK_MEMORY_PROPERTY_PROTECTED_BIT | Vk.VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT
			| Vk.VK_MEMORY_PROPERTY_DEVICE_COHERENT_BIT_AMD | Vk.VK_MEMORY_PROPERTY_DEVICE_UNCACHED_BIT_AMD | Vk.VK_MEMORY_PROPERTY_RDMA_CAPABLE_BIT_NV;

	/**
	 * A memory type of the device.
	 * @param flags its VkMemoryPropertyFlags
	 * @param heap the index of its heap
	 */
	public record MemoryType(int flags, int heap) {
	}

	/**
	 * A memory heap of the device.
	 * @param size its size in bytes
	 * @param flags its VkMemoryHeapFlags
	 */
	public record Heap(long size, int flags) {
		/**
		 * Whether the heap is the memory of the GPU.
		 * @return true for VK_MEMORY_HEAP_DEVICE_LOCAL_BIT
		 */
		public boolean deviceLocal() {
			return (this.flags & Vk.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0;
		}
	}

	/** What the allocator asks of Vulkan (VkMemory) or of a test. */
	public interface Source {
		/**
		 * Make a VkDeviceMemory.
		 * @param type the memory type
		 * @param size its size
		 * @param mapped whether to map it whole, once (a linear block of coherent host-visible memory)
		 * @param label what it is for, for the debug tools
		 * @return its handle, 0 when the memory is exhausted (VK_ERROR_OUT_OF_DEVICE_MEMORY or VK_ERROR_OUT_OF_HOST_MEMORY)
		 */
		long allocate(int type, long size, boolean mapped, String label);

		/**
		 * Make a VkDeviceMemory for one buffer or image (VkMemoryDedicatedAllocateInfo). A source that has no such thing makes an
		 * ordinary one.
		 * @param type the memory type
		 * @param size its size
		 * @param mapped whether to map it whole, once
		 * @param label what it is for, for the debug tools
		 * @param linear true when {@code object} is a VkBuffer, false for a VkImage
		 * @param object the VkBuffer or VkImage the memory is for
		 * @return its handle, 0 when the memory is exhausted
		 */
		default long allocateDedicated(final int type, final long size, final boolean mapped, final String label, final boolean linear, final long object) {
			return this.allocate(type, size, mapped, label);
		}

		/**
		 * Why the last allocation returned 0 when it is not the memory of a heap (the count limit of VkDeviceMemory).
		 * @return a short reason for the message of the exception, null when it was the memory
		 */
		default String exhaustion() {
			return null;
		}

		/**
		 * Free a VkDeviceMemory (unmapped first when it was mapped).
		 * @param memory its handle
		 */
		void free(long memory);

		/**
		 * The budget of a heap now.
		 * @param heap the heap
		 * @return its heapBudget of VK_EXT_memory_budget, -1 without the extension
		 */
		long budget(int heap);
	}

	/** Whether an object wants a VkDeviceMemory of its own (VkMemoryDedicatedRequirements). */
	public enum Dedication {
		/** A block or a dedicated allocation by size, as for any object. */
		NONE,
		/** The driver prefers it (a render target): tried first, a block when the memory is exhausted. */
		PREFERRED,
		/** The driver requires it: no block, or the allocation fails. */
		REQUIRED
	}

	/**
	 * A request.
	 * @param label the object it is for (messages)
	 * @param size the bytes wanted (VkMemoryRequirements.size)
	 * @param alignment the alignment of the offset, a power of two (VkMemoryRequirements.alignment)
	 * @param typeBits the memory types the object accepts (VkMemoryRequirements.memoryTypeBits)
	 * @param use what the memory is for
	 * @param linear true for a buffer, false for an optimal image
	 * @param dedication whether the object wants a VkDeviceMemory of its own
	 * @param object the VkBuffer (linear) or VkImage the memory is for, given to the source of a dedicated allocation; 0 when unknown
	 */
	public record Request(String label, long size, long alignment, int typeBits, MemoryUse use, boolean linear, Dedication dedication, long object) {
		/**
		 * A request without a wish for dedicated memory.
		 * @param label the object it is for (messages)
		 * @param size the bytes wanted
		 * @param alignment the alignment of the offset, a power of two
		 * @param typeBits the memory types the object accepts
		 * @param use what the memory is for
		 * @param linear true for a buffer, false for an optimal image
		 */
		public Request(final String label, final long size, final long alignment, final int typeBits, final MemoryUse use, final boolean linear) {
			this(label, size, alignment, typeBits, use, linear, Dedication.NONE, 0);
		}

		public Request {
			Objects.requireNonNull(label, "label");
			Objects.requireNonNull(use, "use");
			Objects.requireNonNull(dedication, "dedication");
			if (size <= 0) {
				throw new IllegalArgumentException(label + ": memory size must be positive, got " + size);
			}
			if (alignment <= 0 || Long.bitCount(alignment) != 1) {
				throw new IllegalArgumentException(label + ": memory alignment must be a power of two, got " + alignment);
			}
		}
	}

	/**
	 * What the allocator holds now.
	 * @param allocations allocations not freed
	 * @param bytesInUse bytes they take, the padding of their alignment included
	 * @param blocks blocks (VkDeviceMemory shared by sub-allocations)
	 * @param emptyBlocks blocks without an allocation
	 * @param dedicated dedicated allocations (a VkDeviceMemory each)
	 * @param deviceMemoryBytes bytes of every VkDeviceMemory held
	 */
	public record Stats(int allocations, long bytesInUse, int blocks, int emptyBlocks, int dedicated, long deviceMemoryBytes) {
		/**
		 * Number of VkDeviceMemory held.
		 * @return blocks plus dedicated allocations
		 */
		public int memoryObjects() {
			return this.blocks + this.dedicated;
		}
	}

	/** A part of a VkDeviceMemory, handed back to {@link #free}. */
	public static final class Allocation {
		private final String label;
		private final long memory;
		private final long offset;
		private final long size;
		private final int type;
		private final boolean mapped;
		private final Block block;
		private final long rangeStart;
		private final long rangeEnd;
		private boolean freed;

		Allocation(final String label, final long memory, final long offset, final long size, final int type, final boolean mapped, final Block block,
				final long rangeStart, final long rangeEnd) {
			this.label = label;
			this.memory = memory;
			this.offset = offset;
			this.size = size;
			this.type = type;
			this.mapped = mapped;
			this.block = block;
			this.rangeStart = rangeStart;
			this.rangeEnd = rangeEnd;
		}

		/**
		 * The VkDeviceMemory.
		 * @return its handle
		 */
		public long memory() {
			return this.memory;
		}

		/**
		 * Where the allocation starts in its memory, aligned as asked.
		 * @return the offset
		 */
		public long offset() {
			return this.offset;
		}

		/**
		 * The bytes asked.
		 * @return the size
		 */
		public long size() {
			return this.size;
		}

		/**
		 * The memory type.
		 * @return its index
		 */
		public int memoryType() {
			return this.type;
		}

		/**
		 * Whether the memory has a VkDeviceMemory of its own.
		 * @return true for a dedicated allocation
		 */
		public boolean dedicated() {
			return this.block == null;
		}

		/**
		 * Whether the memory is mapped (by the source, when it made it).
		 * @return true for a linear allocation in coherent host-visible memory
		 */
		public boolean mapped() {
			return this.mapped;
		}

		/**
		 * The object it is for.
		 * @return the label of the request
		 */
		public String label() {
			return this.label;
		}

		@Override
		public String toString() {
			return "Allocation(" + this.label + ", memory " + this.memory + " +" + this.offset + ", " + this.size + " bytes" + (this.dedicated() ? ", dedicated" : "")
					+ ")";
		}
	}

	/** A free range of a block. */
	record Range(long offset, long size) {
		long end() {
			return this.offset + this.size;
		}
	}

	/** The pools of a memory type: linear (buffers) and optimal (images). */
	private record PoolKey(int type, boolean linear) {
	}

	/** The blocks of a memory type and a tiling. */
	private static final class Pool {
		private final int type;
		private final int heap;
		private final long blockSize;
		private final boolean mapped;
		private final List<Block> blocks = new ArrayList<>();

		Pool(final int type, final int heap, final long blockSize, final boolean mapped) {
			this.type = type;
			this.heap = heap;
			this.blockSize = blockSize;
			this.mapped = mapped;
		}
	}

	/** A VkDeviceMemory shared by sub-allocations. */
	static final class Block {
		private static final Comparator<Range> BY_SIZE = Comparator.comparingLong(Range::size).thenComparingLong(Range::offset);
		private final long memory;
		private final long size;
		private final TreeMap<Long, Range> byOffset = new TreeMap<>();
		private final TreeSet<Range> bySize = new TreeSet<>(Block.BY_SIZE);
		private int allocations;

		Block(final long memory, final long size) {
			this.memory = memory;
			this.size = size;
			this.add(new Range(0, size));
		}

		private void add(final Range range) {
			this.byOffset.put(range.offset(), range);
			this.bySize.add(range);
		}

		private void remove(final Range range) {
			this.byOffset.remove(range.offset());
			this.bySize.remove(range);
		}

		/** The smallest free range where {@code size} bytes fit once aligned, null when none. */
		Range bestFit(final long wanted, final long alignment) {
			for (final Range range : this.bySize.tailSet(new Range(Long.MIN_VALUE, wanted), true)) {
				if (BlockAllocator.alignUp(range.offset(), alignment) + wanted <= range.end()) {
					return range;
				}
			}
			return null;
		}

		/** Give back [start, end), merged with the free ranges that touch it. */
		void release(final long start, final long end) {
			long from = start;
			long to = end;
			final Map.Entry<Long, Range> before = this.byOffset.floorEntry(start);
			if (before != null && before.getValue().end() > start) {
				throw new IllegalStateException("block " + this.memory + ": the range " + start + "-" + end + " is already free");
			}
			if (before != null && before.getValue().end() == start) {
				this.remove(before.getValue());
				from = before.getValue().offset();
			}
			final Map.Entry<Long, Range> after = this.byOffset.ceilingEntry(start);
			if (after != null && after.getKey() < end) {
				throw new IllegalStateException("block " + this.memory + ": the range " + start + "-" + end + " is already free");
			}
			if (after != null && after.getKey() == end) {
				this.remove(after.getValue());
				to = after.getValue().end();
			}
			this.add(new Range(from, to - from));
		}

		/** The free ranges, by offset. */
		List<Range> freeRanges() {
			return new ArrayList<>(this.byOffset.values());
		}
	}

	private final List<MemoryType> types;
	private final List<Heap> heaps;
	private final Source source;
	private final Map<PoolKey, Pool> pools = new HashMap<>();
	private final Set<Allocation> dedicated = Collections.newSetFromMap(new IdentityHashMap<>());
	private final long[] heapBytes;
	private final boolean[] budgetWarned;
	/** The (best, taken) pairs of memory types whose fallback was warned about: one warning per pair, not per allocation. */
	private final Set<Long> fallbackWarned = new HashSet<>();
	private int allocations;
	private long bytesInUse;
	private int budgetWarnings;
	private int fallbacks;
	private boolean closed;

	/**
	 * Build an allocator.
	 * @param types the memory types of the device, by index
	 * @param heaps its memory heaps, by index
	 * @param source what makes and frees the memory
	 */
	public BlockAllocator(final List<MemoryType> types, final List<Heap> heaps, final Source source) {
		this.types = List.copyOf(types);
		this.heaps = List.copyOf(heaps);
		this.source = Objects.requireNonNull(source, "source");
		for (final MemoryType type : this.types) {
			if (type.heap() < 0 || type.heap() >= this.heaps.size()) {
				throw new IllegalArgumentException("memory type " + type + ": no heap " + type.heap());
			}
		}
		this.heapBytes = new long[this.heaps.size()];
		this.budgetWarned = new boolean[this.heaps.size()];
	}

	static long alignUp(final long value, final long alignment) {
		return value + alignment - 1 & -alignment;
	}

	/**
	 * The memory types a use may take among those an object accepts, the best first.
	 * @param types the memory types of the device
	 * @param typeBits the types the object accepts (VkMemoryRequirements.memoryTypeBits)
	 * @param use what the memory is for
	 * @return the indices of the types with the flags the use requires, by score then index; empty when none
	 */
	public static int[] candidates(final List<MemoryType> types, final int typeBits, final MemoryUse use) {
		final List<Integer> found = new ArrayList<>();
		for (int i = 0; i < types.size() && i < Integer.SIZE; i++) {
			final int flags = types.get(i).flags();
			if ((typeBits & 1 << i) != 0 && (flags & use.required()) == use.required() && (flags & BlockAllocator.EXCLUDED) == 0) {
				found.add(i);
			}
		}
		// stable: two types of one score keep the order of the device
		found.sort(Comparator.comparingInt(index -> use.score(types.get(index).flags())));
		return found.stream().mapToInt(Integer::intValue).toArray();
	}

	/**
	 * The size of the blocks of a memory type.
	 * @param type the memory type
	 * @return 64 MiB, at most an eighth of the heap
	 */
	public long blockSize(final int type) {
		final Heap heap = this.heaps.get(this.types.get(type).heap());
		final long base = heap.deviceLocal() ? BlockAllocator.DEVICE_BLOCK_BYTES : BlockAllocator.HOST_BLOCK_BYTES;
		return Math.max(1, Math.min(base, heap.size() / 8));
	}

	private Pool pool(final int type, final boolean linear) {
		return this.pools.computeIfAbsent(new PoolKey(type, linear), key -> {
			final int flags = this.types.get(type).flags();
			final boolean mapped = linear && (flags & MemoryUse.HOST) == MemoryUse.HOST;
			return new Pool(type, this.types.get(type).heap(), this.blockSize(type), mapped);
		});
	}

	/**
	 * Allocate memory: in a block of its pool, in a new block, or in a VkDeviceMemory of its own above half a block.
	 * @param request what is wanted
	 * @return the allocation, to {@link #free} once the object it backs is destroyed
	 * @throws RenderException when no memory type suits the request, or when the memory is exhausted in every one
	 */
	public Allocation allocate(final Request request) {
		if (this.closed) {
			throw new IllegalStateException(request.label() + ": the allocator is closed");
		}
		final int[] candidates = BlockAllocator.candidates(this.types, request.typeBits(), request.use());
		if (candidates.length == 0) {
			throw new RenderException(request.label(), "no memory type for " + request.use() + " among the types 0x" + Integer.toHexString(request.typeBits())
					+ " the object accepts (memory types " + this.types + ")", "");
		}
		for (int i = 0; i < candidates.length; i++) {
			final Allocation allocation = this.allocateIn(candidates[i], request);
			if (allocation != null) {
				if (i > 0) {
					this.fallbacks++;
					if (this.fallbackWarned.add((long) candidates[0] << 32 | candidates[i])) {
						LOGGER.warn("{}: memory type {} is exhausted, {} bytes for {} taken in memory type {} instead (the next ones are not logged again)", request.label(),
								candidates[0], request.size(), request.use(), candidates[i]);
					} else {
						LOGGER.debug("{}: memory type {} is exhausted, {} bytes for {} taken in memory type {} instead", request.label(), candidates[0], request.size(),
								request.use(), candidates[i]);
					}
				}
				return allocation;
			}
		}
		final int heap = this.types.get(candidates[0]).heap();
		final long budget = this.source.budget(heap);
		final String reason = this.source.exhaustion();
		throw new RenderException(request.label(), "out of Vulkan memory: " + request.size() + " bytes for " + request.use() + "; heap " + heap + " ("
				+ this.heaps.get(heap).size() + " bytes) holds " + this.heapBytes[heap] + " bytes of gale, budget " + (budget < 0 ? "unknown" : budget + " bytes")
				+ (reason == null ? "" : "; " + reason), "");
	}

	private Allocation allocateIn(final int type, final Request request) {
		final Pool pool = this.pool(type, request.linear());
		if (request.dedication() != Dedication.NONE) {
			// the driver wants this object alone in its memory (required), or prefers it (a render target)
			final Allocation own = this.allocateOwn(pool, type, request, request.object());
			if (own != null || request.dedication() == Dedication.REQUIRED) {
				return own;
			}
		} else if (request.size() > (request.use() == MemoryUse.STAGING ? pool.blockSize : pool.blockSize / 2)) {
			// the staging of an upload takes a whole block rather than a VkDeviceMemory of its own (made and freed with each upload)
			return this.allocateOwn(pool, type, request, 0);
		}
		Block bestBlock = null;
		Range bestRange = null;
		for (final Block block : pool.blocks) {
			final Range range = block.bestFit(request.size(), request.alignment());
			if (range != null && (bestRange == null || range.size() < bestRange.size())) {
				bestBlock = block;
				bestRange = range;
			}
		}
		if (bestBlock == null) {
			final long memory = this.newMemory(pool, pool.blockSize, "gale memory block (type " + type + (pool.mapped ? ", mapped" : "") + ")", request.linear(), 0);
			if (memory == 0) {
				return null;
			}
			bestBlock = new Block(memory, pool.blockSize);
			pool.blocks.add(bestBlock);
			bestRange = bestBlock.bestFit(request.size(), request.alignment());
			if (bestRange == null) {
				throw new IllegalStateException(request + " does not fit in a new block of " + pool.blockSize + " bytes");
			}
		}
		final long start = BlockAllocator.alignUp(bestRange.offset(), request.alignment());
		final long end = start + request.size();
		bestBlock.remove(bestRange);
		if (end < bestRange.end()) {
			bestBlock.add(new Range(end, bestRange.end() - end));
		}
		bestBlock.allocations++;
		this.allocations++;
		this.bytesInUse += end - bestRange.offset();
		return new Allocation(request.label(), bestBlock.memory, start, request.size(), type, pool.mapped, bestBlock, bestRange.offset(), end);
	}

	/** A VkDeviceMemory of its own for the request, for the object when it is not 0. */
	private Allocation allocateOwn(final Pool pool, final int type, final Request request, final long object) {
		final long memory = this.newMemory(pool, request.size(), request.label(), request.linear(), object);
		if (memory == 0) {
			return null;
		}
		final Allocation allocation = new Allocation(request.label(), memory, 0, request.size(), type, pool.mapped, null, 0, request.size());
		this.dedicated.add(allocation);
		this.allocations++;
		this.bytesInUse += request.size();
		return allocation;
	}

	/** A VkDeviceMemory from the source; on exhaustion every empty block is given back and it is asked once more. 0 when none. */
	private long newMemory(final Pool pool, final long size, final String label, final boolean linear, final long object) {
		this.checkBudget(pool.heap, size);
		long memory = this.make(pool, size, label, linear, object);
		if (memory == 0) {
			final int released = this.releaseEmptyBlocks(false);
			LOGGER.info("{}: out of memory for {} bytes in memory type {}, {} empty blocks given back, asked once more", label, size, pool.type, released);
			memory = this.make(pool, size, label, linear, object);
		}
		if (memory != 0) {
			this.heapBytes[pool.heap] += size;
		}
		return memory;
	}

	private long make(final Pool pool, final long size, final String label, final boolean linear, final long object) {
		return object == 0 ? this.source.allocate(pool.type, size, pool.mapped, label)
				: this.source.allocateDedicated(pool.type, size, pool.mapped, label, linear, object);
	}

	private void checkBudget(final int heap, final long size) {
		final long budget = this.source.budget(heap);
		if (budget <= 0) {
			return;
		}
		final long after = this.heapBytes[heap] + size;
		if (after <= budget * BlockAllocator.BUDGET_WARNING) {
			this.budgetWarned[heap] = false;
			return;
		}
		if (!this.budgetWarned[heap]) {
			this.budgetWarned[heap] = true;
			this.budgetWarnings++;
			LOGGER.warn("Vulkan memory of heap {} goes to {} MiB, above {} % of its budget of {} MiB", heap, after >> 20, Math.round(BlockAllocator.BUDGET_WARNING * 100),
					budget >> 20);
		}
	}

	/**
	 * Give an allocation back: a dedicated one frees its memory now, a sub-allocation returns to its block (an empty block stays
	 * until {@link #trim()}).
	 * @param allocation the allocation
	 * @throws IllegalStateException when it was already freed; a free after {@link #close()} does nothing (the memory went with it)
	 */
	public void free(final Allocation allocation) {
		if (this.closed) {
			// late: close() gave every VkDeviceMemory back and zeroed the counters, which must not go negative
			allocation.freed = true;
			return;
		}
		if (allocation.freed) {
			throw new IllegalStateException("the memory of " + allocation.label + " is freed twice");
		}
		allocation.freed = true;
		this.allocations--;
		if (allocation.block == null) {
			this.dedicated.remove(allocation);
			this.bytesInUse -= allocation.size;
			this.heapBytes[this.types.get(allocation.type).heap()] -= allocation.size;
			this.source.free(allocation.memory);
			return;
		}
		allocation.block.release(allocation.rangeStart, allocation.rangeEnd);
		allocation.block.allocations--;
		this.bytesInUse -= allocation.rangeEnd - allocation.rangeStart;
	}

	/**
	 * Give back the empty blocks but one per pool (RENDER_VULKAN.md section 4.2: at each beginFrame).
	 * @return the number of blocks given back
	 */
	public int trim() {
		return this.releaseEmptyBlocks(true);
	}

	private int releaseEmptyBlocks(final boolean keepOne) {
		int released = 0;
		for (final Pool pool : this.pools.values()) {
			boolean kept = !keepOne;
			final Iterator<Block> blocks = pool.blocks.iterator();
			while (blocks.hasNext()) {
				final Block block = blocks.next();
				if (block.allocations != 0) {
					continue;
				}
				if (!kept) {
					kept = true;
					continue;
				}
				blocks.remove();
				this.heapBytes[pool.heap] -= block.size;
				this.source.free(block.memory);
				released++;
			}
		}
		return released;
	}

	/**
	 * Free every VkDeviceMemory (the device closes). The allocations still held become invalid.
	 * @return the number of allocations that were still held (objects not destroyed)
	 */
	public int close() {
		this.closed = true;
		final int leaked = this.allocations;
		for (final Allocation allocation : this.dedicated) {
			allocation.freed = true;
			this.source.free(allocation.memory);
		}
		this.dedicated.clear();
		for (final Pool pool : this.pools.values()) {
			for (final Block block : pool.blocks) {
				this.source.free(block.memory);
			}
			pool.blocks.clear();
		}
		this.pools.clear();
		Arrays.fill(this.heapBytes, 0);
		this.allocations = 0;
		this.bytesInUse = 0;
		return leaked;
	}

	/**
	 * What the allocator holds now.
	 * @return the counters
	 */
	public Stats stats() {
		int blocks = 0;
		int empty = 0;
		long memoryBytes = 0;
		for (final Pool pool : this.pools.values()) {
			for (final Block block : pool.blocks) {
				blocks++;
				memoryBytes += block.size;
				if (block.allocations == 0) {
					empty++;
				}
			}
		}
		for (final Allocation allocation : this.dedicated) {
			memoryBytes += allocation.size;
		}
		return new Stats(this.allocations, this.bytesInUse, blocks, empty, this.dedicated.size(), memoryBytes);
	}

	/**
	 * Bytes of VkDeviceMemory held in a heap.
	 * @param heap the heap
	 * @return the bytes of its blocks and dedicated allocations
	 */
	public long heapBytes(final int heap) {
		return this.heapBytes[heap];
	}

	/**
	 * Number of warnings about a budget so far.
	 * @return the count
	 */
	public int budgetWarnings() {
		return this.budgetWarnings;
	}

	/**
	 * Number of allocations taken in another memory type than the best one, the best being exhausted.
	 * @return the count
	 */
	public int fallbacks() {
		return this.fallbacks;
	}

	/**
	 * The memory types.
	 * @return them, by index
	 */
	public List<MemoryType> types() {
		return this.types;
	}

	/**
	 * The heaps.
	 * @return them, by index
	 */
	public List<Heap> heaps() {
		return this.heaps;
	}

	/**
	 * The free ranges of the block that holds an allocation (tests).
	 * @param allocation a sub-allocation
	 * @return its block's free ranges by offset, empty for a dedicated allocation
	 */
	List<Range> freeRanges(final Allocation allocation) {
		return allocation.block == null ? List.of() : allocation.block.freeRanges();
	}
}
