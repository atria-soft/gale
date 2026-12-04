package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;

/** A buffer of the Vulkan device: a VkBuffer in GPU memory (RENDER_VULKAN.md section 6), filled through staging copies. */
final class VulkanBuffer extends VulkanObject implements GpuBuffer {
	private final BufferDesc desc;
	private final long handle;
	private final Allocation allocation;

	VulkanBuffer(final VkRenderDevice owner, final BufferDesc desc, final long handle, final Allocation allocation) {
		super(owner, desc.label());
		this.desc = desc;
		this.handle = handle;
		this.allocation = allocation;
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

	@Override
	void release() {
		owner().raw().functions().vkDestroyBuffer(owner().raw().handle(), this.handle, MemorySegment.NULL);
		owner().memory().free(this.allocation);
	}
}
