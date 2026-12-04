package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;

/**
 * A buffer of the Vulkan device: a VkBuffer in GPU memory (RENDER_VULKAN.md section 6), filled through staging copies; or a
 * buffer of a ring of the device (section 4.3), mapped for good in host memory, seen through an arena of its own that closes
 * with it (a slice kept past its destruction throws instead of writing into freed memory).
 */
final class VulkanBuffer extends VulkanObject implements GpuBuffer {
	private final BufferDesc desc;
	private final long handle;
	private final Allocation allocation;
	private final Arena mapping;
	private final MemorySegment memory;

	VulkanBuffer(final VkRenderDevice owner, final BufferDesc desc, final long handle, final Allocation allocation) {
		this(owner, desc, handle, allocation, null, null);
	}

	/**
	 * A buffer of a ring.
	 * @param mapping the arena of its mapped memory, closed by {@link #release()}; null for a buffer of the GPU
	 * @param memory its mapped memory, seen through {@code mapping}; null for a buffer of the GPU
	 */
	VulkanBuffer(final VkRenderDevice owner, final BufferDesc desc, final long handle, final Allocation allocation, final Arena mapping,
			final MemorySegment memory) {
		super(owner, desc.label());
		this.desc = desc;
		this.handle = handle;
		this.allocation = allocation;
		this.mapping = mapping;
		this.memory = memory;
	}

	@Override
	public BufferDesc desc() {
		return this.desc;
	}

	/**
	 * The VkBuffer.
	 * @return its handle
	 */
	long handle() {
		return this.handle;
	}

	/**
	 * Its memory.
	 * @return the allocation
	 */
	Allocation allocation() {
		return this.allocation;
	}

	/**
	 * The mapped memory of a buffer of a ring.
	 * @return the whole buffer, null for a buffer of the GPU
	 */
	MemorySegment memory() {
		return this.memory;
	}

	/** A buffer of a ring belongs to the device. */
	@Override
	boolean internal() {
		return this.mapping != null;
	}

	@Override
	void release() {
		owner().raw().functions().vkDestroyBuffer(owner().raw().handle(), this.handle, MemorySegment.NULL);
		owner().memory().free(this.allocation);
		if (this.mapping != null) {
			this.mapping.close();
		}
	}
}
