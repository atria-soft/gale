package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDependencyInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkImageMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkMemoryBarrier2;

/**
 * One {@code vkCmdPipelineBarrier2} built in the scratch memory (synchronization2): image barriers of one level and one layer (the layers of
 * one level for a mip chain), and at most one global memory barrier. What the passes, the readbacks and the captures record is decided by the pure
 * {@link BarrierPlanner} (lot R6.5). Render thread, inside a scratch mark.
 */
final class VkBarriers {
	/** Every read and write of memory: what follows a barrier to the resting layout may be anything. */
	static final long ANY_ACCESS = Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT;

	private final VkScratch scratch;
	private final MemorySegment images;
	private final int capacity;
	private int count;
	private MemorySegment global;

	/**
	 * @param scratch where the structures go
	 * @param capacity the most image barriers
	 */
	VkBarriers(final VkScratch scratch, final int capacity) {
		this.scratch = scratch;
		this.capacity = Math.max(1, capacity);
		this.images = VkImageMemoryBarrier2.allocateArray(scratch, this.capacity);
	}

	/**
	 * A barrier of one level and one layer of a texture, every aspect.
	 * @param texture the texture
	 * @param level the mip level
	 * @param layer the layer
	 * @param srcStage VkPipelineStageFlags2 before
	 * @param srcAccess VkAccessFlags2 before
	 * @param oldLayout layout before (UNDEFINED drops the content)
	 * @param dstStage VkPipelineStageFlags2 after
	 * @param dstAccess VkAccessFlags2 after
	 * @param newLayout layout after
	 * @return this
	 */
	VkBarriers image(final VulkanTexture texture, final int level, final int layer, final long srcStage, final long srcAccess, final int oldLayout,
			final long dstStage, final long dstAccess, final int newLayout) {
		return this.image(texture.image(), texture.aspects(), level, layer, srcStage, srcAccess, oldLayout, dstStage, dstAccess, newLayout);
	}

	/**
	 * A barrier of one level and one layer of an image that is not a texture of the device (an image of the swapchain).
	 * @param image the VkImage
	 * @param aspects its VkImageAspectFlags
	 * @param level the mip level
	 * @param layer the layer
	 * @param srcStage VkPipelineStageFlags2 before
	 * @param srcAccess VkAccessFlags2 before
	 * @param oldLayout layout before (UNDEFINED drops the content)
	 * @param dstStage VkPipelineStageFlags2 after
	 * @param dstAccess VkAccessFlags2 after
	 * @param newLayout layout after
	 * @return this
	 */
	VkBarriers image(final long image, final int aspects, final int level, final int layer, final long srcStage, final long srcAccess, final int oldLayout,
			final long dstStage, final long dstAccess, final int newLayout) {
		return this.image(image, aspects, level, layer, 1, srcStage, srcAccess, oldLayout, dstStage, dstAccess, newLayout);
	}

	/**
	 * A barrier of one level and of several layers of an image, from the layer given.
	 * @param image the VkImage
	 * @param aspects its VkImageAspectFlags
	 * @param level the mip level
	 * @param layer the first layer
	 * @param layerCount the layers covered
	 * @param srcStage VkPipelineStageFlags2 before
	 * @param srcAccess VkAccessFlags2 before
	 * @param oldLayout layout before (UNDEFINED drops the content)
	 * @param dstStage VkPipelineStageFlags2 after
	 * @param dstAccess VkAccessFlags2 after
	 * @param newLayout layout after
	 * @return this
	 */
	VkBarriers image(final long image, final int aspects, final int level, final int layer, final int layerCount, final long srcStage, final long srcAccess,
			final int oldLayout, final long dstStage, final long dstAccess, final int newLayout) {
		if (this.count == this.capacity) {
			throw new IllegalStateException("more than " + this.capacity + " image barriers");
		}
		final MemorySegment barrier = VkImageMemoryBarrier2.at(this.images, this.count++);
		VkImageMemoryBarrier2.srcStageMask(barrier, srcStage);
		VkImageMemoryBarrier2.srcAccessMask(barrier, srcAccess);
		VkImageMemoryBarrier2.dstStageMask(barrier, dstStage);
		VkImageMemoryBarrier2.dstAccessMask(barrier, dstAccess);
		VkImageMemoryBarrier2.oldLayout(barrier, oldLayout);
		VkImageMemoryBarrier2.newLayout(barrier, newLayout);
		VkImageMemoryBarrier2.srcQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.dstQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.image(barrier, image);
		final MemorySegment range = VkImageMemoryBarrier2.subresourceRange(barrier);
		VkImageSubresourceRange.aspectMask(range, aspects);
		VkImageSubresourceRange.baseMipLevel(range, level);
		VkImageSubresourceRange.levelCount(range, 1);
		VkImageSubresourceRange.baseArrayLayer(range, layer);
		VkImageSubresourceRange.layerCount(range, layerCount);
		return this;
	}

	/**
	 * A barrier the planner decided.
	 * @param barrier the barrier
	 * @return this
	 */
	VkBarriers add(final BarrierPlanner.Barrier<VulkanTexture> barrier) {
		return this.image(barrier.image().image(), barrier.image().aspects(), barrier.level(), barrier.layer(), barrier.layerCount(), barrier.srcStage(),
				barrier.srcAccess(), barrier.oldLayout(), barrier.dstStage(), barrier.dstAccess(), barrier.newLayout());
	}

	/**
	 * Every barrier the planner decided.
	 * @param barriers the barriers
	 * @return this
	 */
	VkBarriers addAll(final List<BarrierPlanner.Barrier<VulkanTexture>> barriers) {
		for (final BarrierPlanner.Barrier<VulkanTexture> barrier : barriers) {
			this.add(barrier);
		}
		return this;
	}

	/**
	 * The global memory barrier (one per call).
	 * @param srcStage VkPipelineStageFlags2 before
	 * @param srcAccess VkAccessFlags2 before
	 * @param dstStage VkPipelineStageFlags2 after
	 * @param dstAccess VkAccessFlags2 after
	 * @return this
	 */
	VkBarriers memory(final long srcStage, final long srcAccess, final long dstStage, final long dstAccess) {
		if (this.global != null) {
			throw new IllegalStateException("one global barrier per vkCmdPipelineBarrier2");
		}
		this.global = VkMemoryBarrier2.allocate(this.scratch);
		VkMemoryBarrier2.srcStageMask(this.global, srcStage);
		VkMemoryBarrier2.srcAccessMask(this.global, srcAccess);
		VkMemoryBarrier2.dstStageMask(this.global, dstStage);
		VkMemoryBarrier2.dstAccessMask(this.global, dstAccess);
		return this;
	}

	/**
	 * Record the barrier; nothing when it holds none.
	 * @param vk the functions of the device
	 * @param commandBuffer the command buffer, recording
	 */
	void record(final VkDeviceFunctions vk, final MemorySegment commandBuffer) {
		if (this.count == 0 && this.global == null) {
			return;
		}
		final MemorySegment dependency = VkDependencyInfo.allocate(this.scratch);
		if (this.global != null) {
			VkDependencyInfo.memoryBarrierCount(dependency, 1);
			VkDependencyInfo.pMemoryBarriers(dependency, this.global);
		}
		if (this.count > 0) {
			VkDependencyInfo.imageMemoryBarrierCount(dependency, this.count);
			VkDependencyInfo.pImageMemoryBarriers(dependency, this.images);
		}
		vk.vkCmdPipelineBarrier2(commandBuffer, dependency);
	}
}
