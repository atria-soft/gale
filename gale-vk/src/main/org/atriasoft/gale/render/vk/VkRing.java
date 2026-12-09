package org.atriasoft.gale.render.vk;

import java.util.Set;

import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RingAllocator;
import org.atriasoft.gale.render.TransientSlice;

/**
 * A ring of the Vulkan device (RENDER_VULKAN.md sections 4.3 and 4.4): one buffer in host memory, mapped for good, with a region
 * per frame in flight ({@link RingAllocator}, the one of GL), recycled when its frame begins again (the timeline reached the
 * frame that used it before). Two of them: the <b>frame ring</b> ({@code VERTEX | INDEX | UNIFORM}, the transient slices of
 * the frames) grows when a frame needs more, by doubling up to {@link RingAllocator#MAX_REGION_BYTES}: a new buffer, the old one
 * destroyed two frames later with the slices it holds; the <b>staging ring</b> ({@code TRANSFER_SRC}, the uploads made inside a
 * frame) never grows: what does not fit in what is left of the region of the frame gets a staging buffer of its own. Render
 * thread only.
 */
final class VkRing {
	/**
	 * Where a request of a ring goes (pure).
	 * @param offset where the slice starts in the buffer, -1 when it is not in the buffer
	 * @param grownRegion the region the ring must grow to first, 0 when it need not
	 */
	record Placement(long offset, long grownRegion) {
		/** The request does not go into the ring: a staging buffer of its own. */
		static final Placement OUTSIDE = new Placement(-1L, 0L);

		/**
		 * Whether the slice is in the buffer as it is.
		 * @return true when it fits
		 */
		boolean fits() {
			return this.offset >= 0;
		}

		/**
		 * Whether the ring must grow first.
		 * @return true when a larger buffer is needed
		 */
		boolean grows() {
			return this.grownRegion > 0;
		}
	}

	/**
	 * Decide where a request goes (pure: the allocator is the state, no Vulkan call). The slice is taken when the region of the
	 * frame has room; otherwise a ring that grows doubles its region until the request fits (the caller makes the new buffer,
	 * {@link RingAllocator#grow} it, then asks again), and one that does not sends the request outside.
	 * @param allocator the regions of the ring
	 * @param bytes size of the request
	 * @param alignment alignment of its offset
	 * @param grows whether the ring grows
	 * @return the placement
	 * @throws RenderException when a ring that grows would pass {@link RingAllocator#MAX_REGION_BYTES}
	 */
	static Placement place(final RingAllocator allocator, final long bytes, final long alignment, final boolean grows) {
		final long offset = allocator.allocate(bytes, alignment);
		if (offset >= 0) {
			return new Placement(offset, 0L);
		}
		if (!grows) {
			return Placement.OUTSIDE;
		}
		return new Placement(-1L, allocator.grownRegion(bytes));
	}

	private final VkRenderDevice device;
	private final String name;
	private final Set<BufferUsage> usage;
	private final int vkUsage;
	private final MemoryUse use;
	private final boolean grows;
	private final RingAllocator allocator;
	private VulkanBuffer buffer;
	private int generation;

	/**
	 * Make the ring and its first buffer.
	 * @param device the device
	 * @param name the start of the labels of its buffers
	 * @param usage the usages its buffers declare
	 * @param vkUsage the VkBufferUsageFlags of its buffers
	 * @param use the memory it takes
	 * @param regionBytes the region of one frame
	 * @param slots the frames in flight
	 * @param grows whether it grows when a frame needs more
	 * @param frame the frame begun now (its region is the first one used)
	 */
	VkRing(final VkRenderDevice device, final String name, final Set<BufferUsage> usage, final int vkUsage, final MemoryUse use, final long regionBytes,
			final int slots, final boolean grows, final long frame) {
		this.device = device;
		this.name = name;
		this.usage = Set.copyOf(usage);
		this.vkUsage = vkUsage;
		this.use = use;
		this.grows = grows;
		this.allocator = new RingAllocator(regionBytes, slots);
		this.buffer = this.makeBuffer(this.allocator.bufferBytes());
		this.allocator.beginFrame(frame);
	}

	private VulkanBuffer makeBuffer(final long size) {
		this.generation++;
		return this.device.createRingBuffer(this.name + "." + this.generation, size, this.usage, this.vkUsage, this.use);
	}

	/**
	 * A frame begins: its region is recycled (the timeline reached the frame that used it before).
	 * @param frame the frame
	 */
	void beginFrame(final long frame) {
		this.allocator.beginFrame(frame);
	}

	/**
	 * A slice of the region of the frame, growing the ring when it must and can.
	 * @param frame the frame
	 * @param bytes size
	 * @param alignment alignment of the offset
	 * @return the slice, its memory mapped for writing; null when it does not fit and the ring does not grow
	 */
	TransientSlice allocate(final long frame, final long bytes, final long alignment) {
		Placement placement = VkRing.place(this.allocator, bytes, alignment, this.grows);
		if (placement.grows()) {
			// the new buffer first: when it cannot be made, the ring is as it was
			final VulkanBuffer grown = this.makeBuffer(this.allocator.bufferBytesFor(placement.grownRegion()));
			// the slices already taken in this frame stay in the old buffer, destroyed once the frames in flight are over
			this.device.retireInternal(this.buffer, false);
			this.buffer = grown;
			this.allocator.grow(placement.grownRegion());
			placement = VkRing.place(this.allocator, bytes, alignment, false);
		}
		if (!placement.fits()) {
			return null;
		}
		return new TransientSlice(this.buffer, placement.offset(), bytes, this.buffer.memory().asSlice(placement.offset(), bytes), frame);
	}

	/**
	 * The buffer the slices are taken from now.
	 * @return the buffer
	 */
	VulkanBuffer buffer() {
		return this.buffer;
	}

	/**
	 * Size of the region of one frame now.
	 * @return bytes
	 */
	long regionBytes() {
		return this.allocator.regionBytes();
	}

	/**
	 * Number of buffers the ring made so far.
	 * @return 1, more once it grew
	 */
	int generation() {
		return this.generation;
	}
}
