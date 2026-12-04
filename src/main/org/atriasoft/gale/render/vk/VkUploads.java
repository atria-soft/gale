package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCopy;
import org.atriasoft.gale.render.vk.ffi.VkBufferImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkDependencyInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkOffset3D;

/**
 * The uploads made outside a frame, waiting for a submission (RENDER_VULKAN.md section 4.4): a staging buffer each, filled
 * at once, and the copy to record; plus the new textures, whose image must leave UNDEFINED for its resting layout before
 * any use. {@link #take()} hands everything over as a {@link Batch}, recorded in one command buffer: a barrier in front
 * (what the earlier submissions did, writes included, before the copies; the textures to TRANSFER_DST_OPTIMAL, or to their
 * resting layout for a new texture not copied), the copies (a barrier between two copies into one object), a barrier at the
 * end (the copies before anything that follows; the textures back to their resting layout). Render thread only.
 */
final class VkUploads {
	/** Bytes waiting above which they are submitted at once (a big load), RENDER_VULKAN.md section 4.4. */
	static final long IMMEDIATE_BYTES = 64L << 20;

	/** A copy waiting. */
	sealed interface Copy permits BufferCopy, ImageCopy {
		/**
		 * Its staging buffer.
		 * @return the buffer
		 */
		HostBuffer staging();

		/**
		 * The object it writes.
		 * @return a buffer or a texture
		 */
		VulkanObject target();
	}

	/**
	 * Bytes for a buffer.
	 * @param target the buffer
	 * @param offset where they go
	 * @param size how many
	 * @param staging where they are
	 */
	record BufferCopy(VulkanBuffer target, long offset, long size, HostBuffer staging) implements Copy {
	}

	/**
	 * Texels for a region of a texture, rows tightly packed.
	 * @param target the texture
	 * @param region the region
	 * @param staging where they are
	 */
	record ImageCopy(VulkanTexture target, TextureRegion region, HostBuffer staging) implements Copy {
	}

	/**
	 * What waited, to record in one command buffer.
	 * @param fresh the new textures, in the order they were made
	 * @param copies the copies, in the order they were asked
	 */
	record Batch(List<VulkanTexture> fresh, List<Copy> copies) {
		/**
		 * The staging buffers, to destroy once the submission is done (the copies of a destroyed object included).
		 * @return them
		 */
		List<HostBuffer> staging() {
			final List<HostBuffer> out = new ArrayList<>();
			for (final Copy copy : this.copies) {
				out.add(copy.staging());
			}
			return out;
		}

		/**
		 * Whether there is nothing to record.
		 * @return true when empty
		 */
		boolean isEmpty() {
			return this.fresh.isEmpty() && this.copies.isEmpty();
		}
	}

	private List<VulkanTexture> fresh = new ArrayList<>();
	private List<Copy> copies = new ArrayList<>();
	private long bytes;

	/**
	 * A new texture: its image leaves UNDEFINED with the next submission.
	 * @param texture the texture
	 */
	void fresh(final VulkanTexture texture) {
		this.fresh.add(texture);
	}

	/**
	 * A copy to record.
	 * @param copy the copy
	 */
	void add(final Copy copy) {
		this.copies.add(copy);
		this.bytes += copy.staging().allocation().size();
	}

	/**
	 * Bytes of staging waiting.
	 * @return the count
	 */
	long bytes() {
		return this.bytes;
	}

	/**
	 * Number of things waiting.
	 * @return new textures plus copies
	 */
	int size() {
		return this.fresh.size() + this.copies.size();
	}

	/**
	 * Whether nothing waits.
	 * @return true when empty
	 */
	boolean isEmpty() {
		return this.fresh.isEmpty() && this.copies.isEmpty();
	}

	/**
	 * Hand everything waiting over, and start again from nothing.
	 * @return what waited
	 */
	Batch take() {
		final Batch batch = new Batch(this.fresh, this.copies);
		this.fresh = new ArrayList<>();
		this.copies = new ArrayList<>();
		this.bytes = 0;
		return batch;
	}

	/**
	 * Record a batch into a command buffer that is recording. The objects destroyed since are skipped (their staging is still
	 * in {@link Batch#staging()}). The new textures and the textures copied are at their resting layout once the command
	 * buffer has run.
	 * @param batch what to record
	 * @param vk the functions of the device
	 * @param commandBuffer the command buffer
	 * @param scratch the temporary memory
	 */
	static void record(final Batch batch, final VkDeviceFunctions vk, final MemorySegment commandBuffer, final VkScratch scratch) {
		// every texture touched, once, in order: true when a copy writes it
		final Map<VulkanTexture, Boolean> textures = new LinkedHashMap<>();
		for (final VulkanTexture texture : batch.fresh()) {
			if (!texture.isDestroyed()) {
				textures.put(texture, false);
			}
		}
		boolean buffers = false;
		final List<Copy> copies = new ArrayList<>();
		for (final Copy copy : batch.copies()) {
			if (copy.target().isDestroyed()) {
				continue;
			}
			copies.add(copy);
			if (copy instanceof final ImageCopy image) {
				textures.put(image.target(), true);
			} else {
				buffers = true;
			}
		}
		try (VkScratch.Mark mark = scratch.mark()) {
			final List<VulkanTexture> order = new ArrayList<>(textures.keySet());
			final MemorySegment before = VkImageMemoryBarrier2.allocateArray(scratch, Math.max(1, order.size()));
			for (int i = 0; i < order.size(); i++) {
				final VulkanTexture texture = order.get(i);
				final boolean copied = textures.get(texture);
				final boolean known = texture.layoutKnown();
				VkUploads.imageBarrier(VkImageMemoryBarrier2.at(before, i), texture, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
						known ? Vk.VK_ACCESS_2_MEMORY_WRITE_BIT : Vk.VK_ACCESS_2_NONE, known ? texture.restLayout() : Vk.VK_IMAGE_LAYOUT_UNDEFINED,
						copied ? Vk.VK_PIPELINE_STAGE_2_COPY_BIT : Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
						copied ? Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT : Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
						copied ? Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL : texture.restLayout());
			}
			VkUploads.barrier(vk, commandBuffer, scratch, buffers, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
					Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before, order.size());

			final Set<VulkanObject> written = Collections.newSetFromMap(new IdentityHashMap<>());
			for (final Copy copy : copies) {
				if (!written.add(copy.target())) {
					// a second copy into the same object: after the first one (write after write)
					VkUploads.barrier(vk, commandBuffer, scratch, true, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
							Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, MemorySegment.NULL, 0);
					written.clear();
					written.add(copy.target());
				}
				switch (copy) {
				case final BufferCopy buffer -> {
					final MemorySegment region = VkBufferCopy.allocate(scratch);
					VkBufferCopy.dstOffset(region, buffer.offset());
					VkBufferCopy.size(region, buffer.size());
					vk.vkCmdCopyBuffer(commandBuffer, buffer.staging().buffer(), buffer.target().handle(), 1, region);
				}
				case final ImageCopy image -> {
					final TextureRegion area = image.region();
					final MemorySegment region = VkBufferImageCopy.allocate(scratch);
					final MemorySegment layers = VkBufferImageCopy.imageSubresource(region);
					VkImageSubresourceLayers.aspectMask(layers, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
					VkImageSubresourceLayers.mipLevel(layers, area.mipLevel());
					VkImageSubresourceLayers.baseArrayLayer(layers, area.layer());
					VkImageSubresourceLayers.layerCount(layers, 1);
					VkOffset3D.x(VkBufferImageCopy.imageOffset(region), area.x());
					VkOffset3D.y(VkBufferImageCopy.imageOffset(region), area.y());
					VkExtent3D.width(VkBufferImageCopy.imageExtent(region), area.width());
					VkExtent3D.height(VkBufferImageCopy.imageExtent(region), area.height());
					VkExtent3D.depth(VkBufferImageCopy.imageExtent(region), 1);
					vk.vkCmdCopyBufferToImage(commandBuffer, image.staging().buffer(), image.target().image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, region);
				}
				}
			}

			int copied = 0;
			final MemorySegment after = VkImageMemoryBarrier2.allocateArray(scratch, Math.max(1, order.size()));
			for (final VulkanTexture texture : order) {
				if (textures.get(texture)) {
					VkUploads.imageBarrier(VkImageMemoryBarrier2.at(after, copied++), texture, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
							Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
							texture.restLayout());
				}
			}
			VkUploads.barrier(vk, commandBuffer, scratch, buffers, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
					Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, after, copied);
		}
		for (final VulkanTexture texture : textures.keySet()) {
			texture.layoutReached();
		}
	}

	/** Fill a barrier of a whole texture. */
	private static void imageBarrier(final MemorySegment barrier, final VulkanTexture texture, final long srcStage, final long srcAccess, final int oldLayout,
			final long dstStage, final long dstAccess, final int newLayout) {
		VkImageMemoryBarrier2.srcStageMask(barrier, srcStage);
		VkImageMemoryBarrier2.srcAccessMask(barrier, srcAccess);
		VkImageMemoryBarrier2.dstStageMask(barrier, dstStage);
		VkImageMemoryBarrier2.dstAccessMask(barrier, dstAccess);
		VkImageMemoryBarrier2.oldLayout(barrier, oldLayout);
		VkImageMemoryBarrier2.newLayout(barrier, newLayout);
		VkImageMemoryBarrier2.srcQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.dstQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.image(barrier, texture.image());
		final MemorySegment range = VkImageMemoryBarrier2.subresourceRange(barrier);
		VkImageSubresourceRange.aspectMask(range, texture.aspects());
		VkImageSubresourceRange.levelCount(range, Vk.VK_REMAINING_MIP_LEVELS);
		VkImageSubresourceRange.layerCount(range, Vk.VK_REMAINING_ARRAY_LAYERS);
	}

	/** One vkCmdPipelineBarrier2: a global memory barrier when asked, and image barriers; nothing when both are absent. */
	private static void barrier(final VkDeviceFunctions vk, final MemorySegment commandBuffer, final VkScratch scratch, final boolean memory, final long srcStage,
			final long srcAccess, final long dstStage, final long dstAccess, final MemorySegment images, final int imageCount) {
		if (!memory && imageCount == 0) {
			return;
		}
		final MemorySegment dependency = VkDependencyInfo.allocate(scratch);
		if (memory) {
			final MemorySegment global = VkMemoryBarrier2.allocate(scratch);
			VkMemoryBarrier2.srcStageMask(global, srcStage);
			VkMemoryBarrier2.srcAccessMask(global, srcAccess);
			VkMemoryBarrier2.dstStageMask(global, dstStage);
			VkMemoryBarrier2.dstAccessMask(global, dstAccess);
			VkDependencyInfo.memoryBarrierCount(dependency, 1);
			VkDependencyInfo.pMemoryBarriers(dependency, global);
		}
		if (imageCount > 0) {
			VkDependencyInfo.imageMemoryBarrierCount(dependency, imageCount);
			VkDependencyInfo.pImageMemoryBarriers(dependency, images);
		}
		vk.vkCmdPipelineBarrier2(commandBuffer, dependency);
	}
}
