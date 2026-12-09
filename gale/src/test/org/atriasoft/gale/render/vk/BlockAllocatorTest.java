package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;
import org.atriasoft.gale.render.vk.BlockAllocator.Heap;
import org.atriasoft.gale.render.vk.BlockAllocator.MemoryType;
import org.atriasoft.gale.render.vk.BlockAllocator.Range;
import org.atriasoft.gale.render.vk.BlockAllocator.Request;
import org.atriasoft.gale.render.vk.BlockAllocator.Stats;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** The sub-allocator of the Vulkan memory, without Vulkan (RENDER_VULKAN.md section 4.2, decision V9). */
class BlockAllocatorTest {
	private static final long MIB = 1L << 20;
	private static final int DL = Vk.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
	private static final int HV = Vk.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
	private static final int HC = Vk.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
	private static final int CACHED = Vk.VK_MEMORY_PROPERTY_HOST_CACHED_BIT;
	private static final int HEAP_DL = Vk.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT;
	/** A discrete GPU: VRAM, host memory, the 256 MiB BAR. */
	private static final List<Heap> DISCRETE_HEAPS = List.of(new Heap(8192 * BlockAllocatorTest.MIB, BlockAllocatorTest.HEAP_DL),
			new Heap(16384 * BlockAllocatorTest.MIB, 0), new Heap(256 * BlockAllocatorTest.MIB, BlockAllocatorTest.HEAP_DL));
	private static final List<MemoryType> DISCRETE_TYPES = List.of(new MemoryType(BlockAllocatorTest.DL, 0),
			new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC, 1), new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC | BlockAllocatorTest.CACHED, 1),
			new MemoryType(BlockAllocatorTest.DL | BlockAllocatorTest.HV | BlockAllocatorTest.HC, 2));
	/** lavapipe: one heap, one type with every flag. */
	private static final List<Heap> CPU_HEAPS = List.of(new Heap(31744 * BlockAllocatorTest.MIB, BlockAllocatorTest.HEAP_DL));
	private static final List<MemoryType> CPU_TYPES = List
			.of(new MemoryType(BlockAllocatorTest.DL | BlockAllocatorTest.HV | BlockAllocatorTest.HC | BlockAllocatorTest.CACHED, 0));
	private static final int ALL = 0xF;

	/** Memory without Vulkan: handles from 1, a capacity per heap (exhaustion), a budget per heap. */
	private static final class FakeSource implements BlockAllocator.Source {
		private final Map<Long, Long> live = new HashMap<>();
		private final Map<Long, Boolean> mapped = new HashMap<>();
		private final Map<Long, Integer> heapOf = new HashMap<>();
		private final List<Long> freed = new ArrayList<>();
		private final long[] capacity;
		private final long[] used;
		private final long[] budget;
		private final List<MemoryType> types;
		private final List<String> dedicatedFor = new ArrayList<>();
		private long next = 1;
		private int attempts;
		/** VkDeviceMemory allowed at once (maxMemoryAllocationCount), then 0 and a reason. */
		private long countLimit = Long.MAX_VALUE;
		/** Whether the memory of one object is refused while a block would do. */
		private boolean refuseDedicated;
		private String reason;

		FakeSource(final List<MemoryType> types, final int heaps) {
			this.types = types;
			this.capacity = new long[heaps];
			this.used = new long[heaps];
			this.budget = new long[heaps];
			Arrays.fill(this.capacity, Long.MAX_VALUE);
			Arrays.fill(this.budget, -1);
		}

		@Override
		public long allocateDedicated(final int type, final long size, final boolean map, final String label, final boolean linear, final long object) {
			if (this.refuseDedicated) {
				return 0;
			}
			final long memory = this.allocate(type, size, map, label);
			if (memory != 0) {
				this.dedicatedFor.add((linear ? "buffer " : "image ") + object);
			}
			return memory;
		}

		@Override
		public String exhaustion() {
			return this.reason;
		}

		@Override
		public long allocate(final int type, final long size, final boolean map, final String label) {
			this.attempts++;
			this.reason = null;
			if (this.live.size() >= this.countLimit) {
				this.reason = "the device allows " + this.countLimit + " VkDeviceMemory";
				return 0;
			}
			final int heap = this.types.get(type).heap();
			if (this.used[heap] + size > this.capacity[heap]) {
				return 0;
			}
			this.used[heap] += size;
			final long handle = this.next++;
			this.live.put(handle, size);
			this.mapped.put(handle, map);
			this.heapOf.put(handle, heap);
			return handle;
		}

		@Override
		public void free(final long memory) {
			final Long size = this.live.remove(memory);
			assertTrue(size != null, "memory " + memory + " freed but not allocated (or twice)");
			this.used[this.heapOf.get(memory)] -= size;
			this.freed.add(memory);
		}

		@Override
		public long budget(final int heap) {
			return this.budget[heap];
		}
	}

	private static Request request(final long size, final long alignment, final MemoryUse use, final boolean linear) {
		return new Request("test", size, alignment, BlockAllocatorTest.ALL, use, linear);
	}

	@Test
	void eachUseTakesTheMemoryTypeOfTheTable() {
		// section 4.1: GPU in VRAM (not the BAR), the ring in the BAR, staging in host memory, readback in cached host memory
		assertArrayEquals(new int[] { 0, 3, 1, 2 }, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.ALL, MemoryUse.GPU));
		assertEquals(3, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.ALL, MemoryUse.RING)[0]);
		assertArrayEquals(new int[] { 1, 2, 3 }, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.ALL, MemoryUse.STAGING));
		assertArrayEquals(new int[] { 2, 1, 3 }, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.ALL, MemoryUse.READBACK));
		for (final MemoryUse use : MemoryUse.values()) {
			assertArrayEquals(new int[] { 0 }, BlockAllocator.candidates(BlockAllocatorTest.CPU_TYPES, 1, use), use.name());
		}
		// the types the object accepts first: a GPU object without a DEVICE_LOCAL type goes to any type
		assertArrayEquals(new int[] { 1, 2 }, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, 0b0110, MemoryUse.GPU));
		// staging needs host-visible coherent memory
		assertEquals(0, BlockAllocator.candidates(BlockAllocatorTest.DISCRETE_TYPES, 0b0001, MemoryUse.STAGING).length);
		final List<MemoryType> withProtected = List.of(new MemoryType(BlockAllocatorTest.DL | Vk.VK_MEMORY_PROPERTY_PROTECTED_BIT, 0),
				new MemoryType(BlockAllocatorTest.DL | Vk.VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT, 0), new MemoryType(BlockAllocatorTest.DL, 0));
		assertArrayEquals(new int[] { 2 }, BlockAllocator.candidates(withProtected, 0b111, MemoryUse.GPU));
	}

	/** RADV: VRAM, the visible VRAM (BAR), host memory, cached host memory, then the two types that deviceCoherentMemory unlocks. */
	private static final List<MemoryType> RADV_TYPES = List.of(new MemoryType(BlockAllocatorTest.DL, 0),
			new MemoryType(BlockAllocatorTest.DL | BlockAllocatorTest.HV | BlockAllocatorTest.HC, 2), new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC, 1),
			new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC | BlockAllocatorTest.CACHED, 1),
			new MemoryType(BlockAllocatorTest.DL | Vk.VK_MEMORY_PROPERTY_DEVICE_COHERENT_BIT_AMD | Vk.VK_MEMORY_PROPERTY_DEVICE_UNCACHED_BIT_AMD, 0),
			new MemoryType(BlockAllocatorTest.DL | BlockAllocatorTest.HV | BlockAllocatorTest.HC | Vk.VK_MEMORY_PROPERTY_DEVICE_COHERENT_BIT_AMD
					| Vk.VK_MEMORY_PROPERTY_DEVICE_UNCACHED_BIT_AMD, 2));
	private static final List<Heap> RADV_HEAPS = BlockAllocatorTest.DISCRETE_HEAPS;
	/** NVIDIA: a type without any flag (system memory the GPU reaches), VRAM, host memory, cached host memory, the BAR. */
	private static final List<MemoryType> NVIDIA_TYPES = List.of(new MemoryType(0, 1), new MemoryType(BlockAllocatorTest.DL, 0),
			new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC, 1), new MemoryType(BlockAllocatorTest.HV | BlockAllocatorTest.HC | BlockAllocatorTest.CACHED, 1),
			new MemoryType(BlockAllocatorTest.DL | BlockAllocatorTest.HV | BlockAllocatorTest.HC, 2));

	@Test
	void theTypesOfAnAmdListDeviceCoherentOrUncachedAreNeverCandidatesNotEvenToFallBackTo() {
		// without the exclusion the BAR type with the AMD flags (5) would rank second for the ring, ahead of host memory
		assertArrayEquals(new int[] { 0, 1, 2, 3 }, BlockAllocator.candidates(BlockAllocatorTest.RADV_TYPES, 0x3F, MemoryUse.GPU));
		assertArrayEquals(new int[] { 1, 2, 3 }, BlockAllocator.candidates(BlockAllocatorTest.RADV_TYPES, 0x3F, MemoryUse.RING));
		assertArrayEquals(new int[] { 2, 3, 1 }, BlockAllocator.candidates(BlockAllocatorTest.RADV_TYPES, 0x3F, MemoryUse.STAGING));
		assertArrayEquals(new int[] { 3, 1, 2 }, BlockAllocator.candidates(BlockAllocatorTest.RADV_TYPES, 0x3F, MemoryUse.READBACK));
		// an object that only accepts the AMD types has no memory at all
		assertEquals(0, BlockAllocator.candidates(BlockAllocatorTest.RADV_TYPES, 0b110000, MemoryUse.GPU).length);
		// the RDMA type of NVIDIA, on its own flag
		final List<MemoryType> rdma = List.of(new MemoryType(BlockAllocatorTest.DL | Vk.VK_MEMORY_PROPERTY_RDMA_CAPABLE_BIT_NV, 0), new MemoryType(BlockAllocatorTest.DL, 0));
		assertArrayEquals(new int[] { 1 }, BlockAllocator.candidates(rdma, 0b11, MemoryUse.GPU));
	}

	@Test
	void aNvidiaListKeepsItsTypeWithoutFlagsAsAGpuFallbackAndTheBarForTheRing() {
		assertArrayEquals(new int[] { 1, 0, 4, 2, 3 }, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0x1F, MemoryUse.GPU));
		assertArrayEquals(new int[] { 4, 2, 3 }, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0x1F, MemoryUse.RING));
		assertArrayEquals(new int[] { 2, 3, 4 }, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0x1F, MemoryUse.STAGING));
		assertArrayEquals(new int[] { 3, 2, 4 }, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0x1F, MemoryUse.READBACK));
		// a type without flag serves an object that accepts nothing else, but never a use that needs the host
		assertArrayEquals(new int[] { 0 }, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0b00001, MemoryUse.GPU));
		assertEquals(0, BlockAllocator.candidates(BlockAllocatorTest.NVIDIA_TYPES, 0b00001, MemoryUse.STAGING).length);
	}

	@Test
	void whenVramAndTheBarAreExhaustedAnRadvAllocationFallsBackToHostMemoryNeverToAnAmdType() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.RADV_TYPES, 3);
		source.capacity[0] = 0;
		source.capacity[2] = 0;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.RADV_TYPES, BlockAllocatorTest.RADV_HEAPS, source);
		final Allocation texture = allocator.allocate(new Request("texture", 1 * BlockAllocatorTest.MIB, 256, 0x3F, MemoryUse.GPU, false));
		assertEquals(2, texture.memoryType(), "VRAM, then the BAR (heap 2) are exhausted: host memory");
		final Allocation ring = allocator.allocate(new Request("ring", 1 * BlockAllocatorTest.MIB, 256, 0x3F, MemoryUse.RING, true));
		assertEquals(2, ring.memoryType());
		source.capacity[1] = 0;
		assertThrows(RenderException.class, () -> allocator.allocate(new Request("more", 64 * BlockAllocatorTest.MIB, 256, 0x3F, MemoryUse.GPU, false)),
				"the AMD types (VRAM heap, exhausted too) are not tried");
	}

	@Test
	void aRequestNoTypeSuitsIsRefusedWithItsLabel() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		final RenderException error = assertThrows(RenderException.class,
				() -> allocator.allocate(new Request("staging of glyphs", 64, 4, 0b0001, MemoryUse.STAGING, true)));
		assertTrue(error.getMessage().contains("staging of glyphs"), error.getMessage());
		assertThrows(IllegalArgumentException.class, () -> new Request("x", 64, 3, 1, MemoryUse.GPU, true));
		assertThrows(IllegalArgumentException.class, () -> new Request("x", 0, 4, 1, MemoryUse.GPU, true));
	}

	@Test
	void blocksAre64MiBInVramAndInHostMemoryAndAtMostAnEighthOfTheHeap() {
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS,
				new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3));
		assertEquals(64 * BlockAllocatorTest.MIB, allocator.blockSize(0));
		assertEquals(64 * BlockAllocatorTest.MIB, allocator.blockSize(1), "the staging lives in host blocks: as big as the others");
		assertEquals(32 * BlockAllocatorTest.MIB, allocator.blockSize(3), "the BAR heap of 256 MiB: an eighth");
	}

	@Test
	void theSmallestFreeRangeThatFitsIsTaken() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation a = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation b = allocator.allocate(BlockAllocatorTest.request(4 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation c = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation d = allocator.allocate(BlockAllocatorTest.request(2 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation e = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(List.of(0L, BlockAllocatorTest.MIB, 5 * BlockAllocatorTest.MIB, 6 * BlockAllocatorTest.MIB, 8 * BlockAllocatorTest.MIB),
				List.of(a.offset(), b.offset(), c.offset(), d.offset(), e.offset()));
		allocator.free(b);
		allocator.free(d);
		// holes of 4 MiB (at 1) and 2 MiB (at 6), and the tail: 2 MiB goes to the 2 MiB hole, 3 MiB to the 4 MiB one
		final Allocation two = allocator.allocate(BlockAllocatorTest.request(2 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(6 * BlockAllocatorTest.MIB, two.offset());
		final Allocation three = allocator.allocate(BlockAllocatorTest.request(3 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(BlockAllocatorTest.MIB, three.offset());
		assertEquals(1, allocator.stats().blocks());
		assertEquals(1, source.live.size());
	}

	@Test
	void aFreedRangeMergesWithItsFreeNeighbours() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final long quarter = 16 * BlockAllocatorTest.MIB;
		final List<Allocation> parts = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			parts.add(allocator.allocate(BlockAllocatorTest.request(quarter, 4096, MemoryUse.GPU, false)));
		}
		assertEquals(List.of(), allocator.freeRanges(parts.get(0)), "the block is full");
		allocator.free(parts.get(1));
		allocator.free(parts.get(3));
		assertEquals(List.of(new Range(quarter, quarter), new Range(3 * quarter, quarter)), allocator.freeRanges(parts.get(0)));
		allocator.free(parts.get(2));
		assertEquals(List.of(new Range(quarter, 3 * quarter)), allocator.freeRanges(parts.get(0)), "merged with the range before and the one after");
		allocator.free(parts.get(0));
		assertEquals(List.of(new Range(0, 4 * quarter)), allocator.freeRanges(parts.get(0)));
		// the whole block is one range again: half of it fits at offset 0, in the same memory
		final Allocation half = allocator.allocate(BlockAllocatorTest.request(2 * quarter, 4096, MemoryUse.GPU, false));
		assertEquals(0, half.offset());
		assertEquals(parts.get(0).memory(), half.memory());
		assertEquals(1, allocator.stats().blocks());
		assertThrows(IllegalStateException.class, () -> allocator.free(parts.get(0)), "freed twice");
	}

	@Test
	void aRequestAboveHalfABlockHasItsOwnMemoryFreedWithIt() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation big = allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB + 1, 256, MemoryUse.GPU, true));
		assertTrue(big.dedicated());
		assertEquals(0, big.offset());
		assertEquals(32 * BlockAllocatorTest.MIB + 1, source.live.get(big.memory()));
		assertEquals(new Stats(1, 32 * BlockAllocatorTest.MIB + 1, 0, 0, 1, 32 * BlockAllocatorTest.MIB + 1), allocator.stats());
		final Allocation half = allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertFalse(half.dedicated(), "exactly half a block is sub-allocated");
		allocator.free(big);
		assertFalse(source.live.containsKey(big.memory()), "a dedicated memory goes at once");
		assertEquals(0, allocator.stats().dedicated());
	}

	@Test
	void buffersAndImagesNeverShareABlockSoTheGranularityNeverApplies() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation buffer = allocator.allocate(BlockAllocatorTest.request(1000, 16, MemoryUse.GPU, true));
		final Allocation image = allocator.allocate(BlockAllocatorTest.request(1000, 16, MemoryUse.GPU, false));
		final Allocation staging = allocator.allocate(BlockAllocatorTest.request(1000, 16, MemoryUse.STAGING, true));
		assertNotEquals(buffer.memory(), image.memory());
		assertEquals(0, image.offset());
		assertEquals(buffer.memory(), staging.memory(), "one type, one tiling: one pool, whatever the use");
		assertEquals(2, allocator.stats().blocks());
		// a linear block of coherent host-visible memory is mapped once, an optimal one never
		assertTrue(source.mapped.get(buffer.memory()));
		assertFalse(source.mapped.get(image.memory()));
		assertTrue(buffer.mapped());
		assertFalse(image.mapped());
		final FakeSource discrete = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		final BlockAllocator vram = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, discrete);
		assertFalse(vram.allocate(BlockAllocatorTest.request(1000, 16, MemoryUse.GPU, true)).mapped(), "VRAM is not mapped");
		assertTrue(vram.allocate(BlockAllocatorTest.request(1000, 16, MemoryUse.STAGING, true)).mapped());
	}

	@Test
	void offsetsAreAlignedByPaddingAndNeverOverlap() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation small = allocator.allocate(BlockAllocatorTest.request(100, 1, MemoryUse.GPU, true));
		final Allocation aligned = allocator.allocate(BlockAllocatorTest.request(64, 256, MemoryUse.GPU, true));
		assertEquals(0, small.offset());
		assertEquals(256, aligned.offset());
		assertEquals(100 + 256 - 100 + 64, allocator.stats().bytesInUse(), "the padding goes with the allocation");
		allocator.free(small);
		allocator.free(aligned);
		final Random random = new Random(42);
		final List<Allocation> held = new ArrayList<>();
		for (int i = 0; i < 2000; i++) {
			if (!held.isEmpty() && random.nextInt(3) == 0) {
				allocator.free(held.remove(random.nextInt(held.size())));
				continue;
			}
			final long alignment = 1L << random.nextInt(17);
			final long size = 1 + random.nextInt(256 * 1024);
			final Allocation allocation = allocator.allocate(BlockAllocatorTest.request(size, alignment, MemoryUse.GPU, random.nextBoolean()));
			assertEquals(0, allocation.offset() % alignment, "aligned on " + alignment);
			held.add(allocation);
		}
		final List<Allocation> sorted = new ArrayList<>(held);
		sorted.sort(Comparator.comparingLong(Allocation::memory).thenComparingLong(Allocation::offset));
		for (int i = 1; i < sorted.size(); i++) {
			final Allocation before = sorted.get(i - 1);
			final Allocation after = sorted.get(i);
			if (before.memory() == after.memory()) {
				assertTrue(before.offset() + before.size() <= after.offset(), before + " overlaps " + after);
			}
		}
		for (final Allocation allocation : held) {
			allocator.free(allocation);
		}
		final Stats stats = allocator.stats();
		assertEquals(0, stats.allocations());
		assertEquals(0, stats.bytesInUse());
		assertEquals(stats.blocks(), stats.emptyBlocks());
		// every block is one free range again
		final Allocation probe = allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 1, MemoryUse.GPU, true));
		assertEquals(List.of(new Range(32 * BlockAllocatorTest.MIB, 32 * BlockAllocatorTest.MIB)), allocator.freeRanges(probe));
	}

	@Test
	void fragmentedFreeSpaceDoesNotTakeABiggerRequestAndMergesBackWhenFreed() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final List<Allocation> parts = new ArrayList<>();
		for (int i = 0; i < 64; i++) {
			parts.add(allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		}
		assertEquals(1, allocator.stats().blocks());
		for (int i = 0; i < 64; i += 2) {
			allocator.free(parts.get(i));
		}
		// 32 MiB free in holes of 1 MiB: 2 MiB fits in none, a second block is made
		final Allocation two = allocator.allocate(BlockAllocatorTest.request(2 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertNotEquals(parts.get(1).memory(), two.memory());
		assertEquals(2, allocator.stats().blocks());
		assertEquals(32, allocator.freeRanges(parts.get(1)).size());
		for (int i = 1; i < 64; i += 2) {
			allocator.free(parts.get(i));
		}
		assertEquals(List.of(new Range(0, 64 * BlockAllocatorTest.MIB)), allocator.freeRanges(parts.get(1)));
		allocator.free(two);
		assertEquals(2, allocator.stats().emptyBlocks());
	}

	@Test
	void trimGivesBackTheEmptyBlocksButOnePerPool() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final List<Allocation> parts = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			parts.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
			parts.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		}
		final Allocation image = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		assertEquals(4, allocator.stats().blocks());
		assertEquals(0, allocator.trim(), "no empty block");
		for (final Allocation part : parts) {
			allocator.free(part);
		}
		allocator.free(image);
		assertEquals(4, allocator.stats().emptyBlocks(), "freeing does not give blocks back");
		assertEquals(2, allocator.trim(), "three empty linear blocks: one kept; the optimal one kept");
		assertEquals(new Stats(0, 0, 2, 2, 0, 128 * BlockAllocatorTest.MIB), allocator.stats());
		assertEquals(2, source.live.size());
		assertEquals(0, allocator.trim());
	}

	@Test
	void outOfMemoryGivesBackTheEmptyBlocksAndAsksOnceMore() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		source.capacity[0] = 128 * BlockAllocatorTest.MIB;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		// an empty block of the optimal pool (kept as its pool's spare), a full linear one
		allocator.free(allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false)));
		allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(2, source.live.size());
		final int before = source.attempts;
		final Allocation third = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(2, source.attempts - before, "refused, then asked once more");
		assertEquals(1, source.freed.size(), "the empty spare was given back in between");
		assertEquals(2, allocator.stats().blocks());
		assertTrue(source.live.containsKey(third.memory()));
		// nothing left to give back: exhausted, the label, the size and the heap in the message
		final RenderException error = assertThrows(RenderException.class,
				() -> allocator.allocate(new Request("terrain chunk 12", 40 * BlockAllocatorTest.MIB, 256, 1, MemoryUse.GPU, true)));
		assertTrue(error.getMessage().contains("terrain chunk 12") && error.getMessage().contains(Long.toString(40 * BlockAllocatorTest.MIB))
				&& error.getMessage().contains("heap 0") && error.getMessage().contains("budget unknown"), error.getMessage());
		assertEquals(3, allocator.stats().allocations(), "the failed request holds nothing");
	}

	@Test
	void anExhaustedTypeFallsBackToTheNextOneTheUseAccepts() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		source.capacity[2] = 32 * BlockAllocatorTest.MIB;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		// the ring: the BAR (type 3) while it has room, then host memory (type 1)
		final Allocation first = allocator.allocate(BlockAllocatorTest.request(16 * BlockAllocatorTest.MIB, 256, MemoryUse.RING, true));
		assertEquals(3, first.memoryType());
		final Allocation second = allocator.allocate(BlockAllocatorTest.request(40 * BlockAllocatorTest.MIB, 256, MemoryUse.RING, true));
		assertEquals(1, second.memoryType());
		assertEquals(1, allocator.fallbacks());
		assertEquals(32 * BlockAllocatorTest.MIB, allocator.heapBytes(2));
		assertEquals(40 * BlockAllocatorTest.MIB, allocator.heapBytes(1), "above half a 64 MiB host block: dedicated");
	}

	@Test
	void twentyUploadsOf16MiBFlushedEveryFiveReuseTwoHostBlocksInsteadOfMakingTwentyMemories() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		final List<Allocation> waiting = new ArrayList<>();
		Allocation last = null;
		for (int i = 0; i < 20; i++) {
			last = allocator.allocate(BlockAllocatorTest.request(16 * BlockAllocatorTest.MIB, 16, MemoryUse.STAGING, true));
			waiting.add(last);
			if (waiting.stream().mapToLong(Allocation::size).sum() > VkUploads.IMMEDIATE_BYTES) {
				// the submission of a big load: the staging goes back; the trim waits for the next frame
				waiting.forEach(allocator::free);
				waiting.clear();
			}
		}
		assertEquals(2, allocator.stats().blocks());
		assertEquals(1, allocator.trim(), "at the next frame: one empty block stays");
		assertEquals(2, source.attempts, "20 stagings of 16 MiB: two blocks of 64 MiB, kept between the flushes");
		assertFalse(last.dedicated());
		assertEquals(1, last.memoryType());
		assertTrue(last.mapped());
	}

	@Test
	void aStagingBiggerThanHalfABlockTakesABlockThatStaysAndOnlyOneBiggerThanABlockIsDedicated() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		for (int i = 0; i < 5; i++) {
			final Allocation big = allocator.allocate(BlockAllocatorTest.request(48 * BlockAllocatorTest.MIB, 16, MemoryUse.STAGING, true));
			assertFalse(big.dedicated(), "48 MiB of staging in a 64 MiB block");
			allocator.free(big);
			allocator.trim();
		}
		assertEquals(1, source.attempts, "the block stayed through the five uploads");
		// the 72 MiB of a load that is submitted at once: dedicated, given back with it
		final Allocation huge = allocator.allocate(BlockAllocatorTest.request(72 * BlockAllocatorTest.MIB, 16, MemoryUse.STAGING, true));
		assertTrue(huge.dedicated() && huge.mapped());
		allocator.free(huge);
		assertEquals(0, allocator.stats().dedicated());
		assertEquals(1, allocator.stats().blocks(), "the kept block is the only memory left");
		// any other use keeps the half-block rule: 48 MiB of ring is dedicated
		assertTrue(allocator.allocate(BlockAllocatorTest.request(48 * BlockAllocatorTest.MIB, 16, MemoryUse.RING, true)).dedicated());
	}

	@Test
	void anObjectWhoseDriverRequiresItsOwnMemoryGetsItWhateverItsSizeAndItIsGivenWithTheObject() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		final Allocation image = allocator.allocate(new Request("image", BlockAllocatorTest.MIB, 256, BlockAllocatorTest.ALL, MemoryUse.GPU, false,
				BlockAllocator.Dedication.REQUIRED, 77));
		assertTrue(image.dedicated(), "1 MiB, far below half a block, and dedicated");
		assertEquals(0, image.offset());
		assertEquals(List.of("image 77"), source.dedicatedFor);
		final Allocation buffer = allocator.allocate(new Request("buffer", 64, 16, BlockAllocatorTest.ALL, MemoryUse.GPU, true,
				BlockAllocator.Dedication.REQUIRED, 78));
		assertTrue(buffer.dedicated());
		assertEquals(List.of("image 77", "buffer 78"), source.dedicatedFor);
		assertEquals(2, allocator.stats().dedicated());
		allocator.free(image);
		allocator.free(buffer);
		assertEquals(0, allocator.stats().memoryObjects());
		assertEquals(0, source.live.size());
		// without a wish: the block, no object given
		allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		assertEquals(2, source.dedicatedFor.size());
		assertEquals(1, allocator.stats().blocks());
	}

	@Test
	void aPreferredDedicatedMemoryFallsBackToABlockWhenExhaustedARequiredOneFails() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation target = allocator.allocate(new Request("target", 8 * BlockAllocatorTest.MIB, 256, 1, MemoryUse.GPU, false,
				BlockAllocator.Dedication.PREFERRED, 5));
		assertTrue(target.dedicated(), "a render target the driver prefers alone");
		source.refuseDedicated = true;
		final Allocation second = allocator.allocate(new Request("target 2", 8 * BlockAllocatorTest.MIB, 256, 1, MemoryUse.GPU, false,
				BlockAllocator.Dedication.PREFERRED, 6));
		assertFalse(second.dedicated(), "the memory of its own is refused: a block");
		assertThrows(RenderException.class, () -> allocator.allocate(new Request("required", 8 * BlockAllocatorTest.MIB, 256, 1, MemoryUse.GPU, false,
				BlockAllocator.Dedication.REQUIRED, 7)), "no block for an object that requires its own memory");
		assertEquals(2, allocator.stats().allocations());
	}

	@Test
	void theCountLimitOfDeviceMemoryTrimsTheEmptyBlocksAndRetriesOnceThenSaysSo() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		source.countLimit = 2;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation small = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation own = allocator.allocate(BlockAllocatorTest.request(40 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(2, source.live.size(), "at the limit");
		// a second block of the linear pool is wanted: the block holding `small` is full of nothing else, so nothing to trim yet
		final RenderException refused = assertThrows(RenderException.class,
				() -> allocator.allocate(BlockAllocatorTest.request(41 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		assertTrue(refused.getMessage().contains("the device allows 2 VkDeviceMemory"), refused.getMessage());
		assertEquals(2, allocator.stats().allocations(), "the refused request holds nothing");
		// the block of `small` empties: the next request gets the memory by giving that block back, without an exception
		allocator.free(small);
		final int before = source.freed.size();
		final Allocation again = allocator.allocate(BlockAllocatorTest.request(41 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertTrue(again.dedicated());
		assertEquals(before + 1, source.freed.size(), "the empty block was given back");
		allocator.free(own);
		allocator.free(again);
	}

	@Test
	void aFallbackIsWarnedOncePerPairOfTypesNotPerAllocation() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		source.capacity[2] = 0;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		final Logger logger = (Logger) LoggerFactory.getLogger(BlockAllocator.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			for (int i = 0; i < 5; i++) {
				// the ring: the BAR (type 3) has no room, host memory (type 1) takes it
				assertEquals(1, allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.RING, true)).memoryType());
			}
			assertEquals(5, allocator.fallbacks(), "counted every time");
			assertEquals(1, appender.list.stream().filter(event -> event.getLevel() == Level.WARN && event.getFormattedMessage().contains("is exhausted")).count(),
					"warned once");
		} finally {
			logger.detachAppender(appender);
		}
	}

	@Test
	void aFreeAfterCloseDoesNothingInsteadOfDrivingTheCountersNegative() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		final Allocation sub = allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		final Allocation own = allocator.allocate(BlockAllocatorTest.request(40 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		assertEquals(2, allocator.close());
		allocator.free(sub);
		allocator.free(own);
		assertEquals(0, allocator.stats().allocations());
		assertEquals(0, allocator.stats().bytesInUse());
		assertEquals(0, source.live.size());
		allocator.free(sub);
		assertEquals(0, allocator.stats().allocations(), "even twice: nothing is counted any more");
		assertThrows(IllegalStateException.class, () -> allocator.allocate(BlockAllocatorTest.request(1, 1, MemoryUse.GPU, true)), "no allocation once closed");
	}

	@Test
	void aHeapAboveNinetyPercentOfItsBudgetIsReportedOnce() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.DISCRETE_TYPES, 3);
		source.budget[0] = 160 * BlockAllocatorTest.MIB;
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.DISCRETE_TYPES, BlockAllocatorTest.DISCRETE_HEAPS, source);
		final List<Allocation> blocks = new ArrayList<>();
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		assertEquals(0, allocator.budgetWarnings(), "128 MiB of 160: 80 %");
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		assertEquals(1, allocator.budgetWarnings(), "192 MiB of 160");
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		blocks.add(allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true)));
		assertEquals(1, allocator.budgetWarnings(), "once, while it stays above");
		for (final Allocation block : blocks) {
			allocator.free(block);
		}
		allocator.trim();
		allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		allocator.allocate(BlockAllocatorTest.request(32 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		assertEquals(2, allocator.budgetWarnings(), "below, then above again: a new warning");
	}

	@Test
	void closeFreesEveryMemoryAndCountsWhatWasStillHeld() {
		final FakeSource source = new FakeSource(BlockAllocatorTest.CPU_TYPES, 1);
		final BlockAllocator allocator = new BlockAllocator(BlockAllocatorTest.CPU_TYPES, BlockAllocatorTest.CPU_HEAPS, source);
		allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, true));
		allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		allocator.allocate(BlockAllocatorTest.request(48 * BlockAllocatorTest.MIB, 256, MemoryUse.GPU, false));
		allocator.free(allocator.allocate(BlockAllocatorTest.request(BlockAllocatorTest.MIB, 256, MemoryUse.READBACK, true)));
		assertEquals(3, source.live.size());
		assertEquals(3, allocator.close());
		assertEquals(0, source.live.size());
		assertEquals(new Stats(0, 0, 0, 0, 0, 0), allocator.stats());
		assertEquals(0, allocator.heapBytes(0));
	}
}
