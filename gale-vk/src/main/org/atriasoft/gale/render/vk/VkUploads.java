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
 * The uploads waiting for a submission (RENDER_VULKAN.md section 4.4): their staging, filled at once (a buffer of their own
 * outside a frame or when the staging ring of the frame has no room, a slice of that ring inside a frame), and the copy to
 * record; plus the new textures, whose image must leave UNDEFINED for its resting layout before any use. The device records
 * them in the upload command buffer of the next frame that closes, submitted before its passes (or at once for a big load
 * outside a frame). {@link #take()} hands everything over as a {@link Batch}, which {@link #plan} turns into barriers and
 * copies (pure) and {@link #record} writes into one command buffer: a barrier in front
 * (what the earlier submissions did, writes included, before the copies; the textures to TRANSFER_DST_OPTIMAL, or to their
 * resting layout for a new texture not copied), the copies (a barrier between two copies into one object), a barrier at the
 * end (the copies before anything that follows; the textures back to their resting layout). Render thread only.
 */
final class VkUploads {
	/** Bytes waiting above which they are submitted at once (a big load), RENDER_VULKAN.md section 4.4. */
	static final long IMMEDIATE_BYTES = 64L << 20;

	/**
	 * Where the bytes of a copy wait.
	 * @param buffer the VkBuffer (TRANSFER_SRC, host memory)
	 * @param offset where they start in it
	 * @param size how many
	 * @param owned the buffer of their own, destroyed once the copy is done; null for a slice of the staging ring, which the
	 *        ring recycles
	 */
	record Staging(long buffer, long offset, long size, HostBuffer owned) {
		/**
		 * A host buffer of its own, from its start.
		 * @param host the buffer
		 * @param size the bytes used
		 * @return the staging
		 */
		static Staging of(final HostBuffer host, final long size) {
			return new Staging(host.buffer(), 0L, size, host);
		}
	}

	/** A copy waiting. */
	sealed interface Copy permits BufferCopy, ImageCopy {
		/**
		 * Where its bytes are.
		 * @return the staging
		 */
		Staging staging();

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
	record BufferCopy(VulkanBuffer target, long offset, long size, Staging staging) implements Copy {
	}

	/**
	 * Texels for a region of a texture, rows tightly packed.
	 * @param target the texture
	 * @param region the region
	 * @param staging where they are
	 */
	record ImageCopy(VulkanTexture target, TextureRegion region, Staging staging) implements Copy {
	}

	/**
	 * What waited, to record in one command buffer.
	 * @param fresh the new textures, in the order they were made
	 * @param copies the copies, in the order they were asked
	 */
	record Batch(List<VulkanTexture> fresh, List<Copy> copies) {
		/**
		 * The staging buffers of their own, to destroy once the submission is done (the copies of a destroyed object included);
		 * the slices of the staging ring are not among them.
		 * @return them
		 */
		List<HostBuffer> staging() {
			final List<HostBuffer> out = new ArrayList<>();
			for (final Copy copy : this.copies) {
				if (copy.staging().owned() != null) {
					out.add(copy.staging().owned());
				}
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
		if (copy.staging().owned() != null) {
			this.bytes += copy.staging().owned().allocation().size();
		}
	}

	/**
	 * Bytes of staging of their own waiting (the slices of the staging ring are not counted: the ring is recycled).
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
	 * A barrier of a whole texture.
	 * @param texture the texture
	 * @param srcStage VkPipelineStageFlags2 before
	 * @param srcAccess VkAccessFlags2 before
	 * @param oldLayout layout before
	 * @param dstStage VkPipelineStageFlags2 after
	 * @param dstAccess VkAccessFlags2 after
	 * @param newLayout layout after
	 */
	record ImageBarrier(VulkanTexture texture, long srcStage, long srcAccess, int oldLayout, long dstStage, long dstAccess, int newLayout) {
	}

	/**
	 * One copy of the plan.
	 * @param copy the copy
	 * @param hazard whether a barrier COPY to COPY comes first (the object was written by an earlier copy: write after write)
	 */
	record Step(Copy copy, boolean hazard) {
	}

	/**
	 * What {@link #record} writes, decided without Vulkan: the barriers in front, the copies in order with their hazards, the
	 * barriers at the end.
	 * @param buffers whether a copy writes a buffer (a global barrier in front and at the end)
	 * @param before the image barriers in front: to TRANSFER_DST_OPTIMAL for a texture copied, to its resting layout for a new
	 *        texture not copied (from UNDEFINED while its layout is not known)
	 * @param steps the copies, destroyed targets left out
	 * @param after the image barriers at the end: the textures copied, back to their resting layout
	 * @param touched every texture of the plan, which is at its resting layout once the command buffer has run
	 */
	record Plan(boolean buffers, List<ImageBarrier> before, List<Step> steps, List<ImageBarrier> after, List<VulkanTexture> touched) {
	}

	/**
	 * Decide what to record for a batch submitted outside a frame (pure: no Vulkan call, nothing marked). The objects destroyed
	 * since are skipped.
	 * @param batch what waited
	 * @return the barriers and the copies
	 */
	static Plan plan(final Batch batch) {
		return VkUploads.plan(batch, Long.MAX_VALUE);
	}

	/**
	 * Decide what to record for a batch submitted with a frame (pure: no Vulkan call, nothing marked). An object destroyed before
	 * the frame began is skipped (it is destroyed when the next frame begins, maybe while this one runs); one destroyed while the
	 * frame was open is kept (it lives until frame + 2 begins): a texture made, attached to a pass and destroyed in the frame
	 * leaves UNDEFINED before the passes, as the barriers of its pass expect.
	 * @param batch what waited
	 * @param frame the index of the frame, {@link Long#MAX_VALUE} outside a frame
	 * @return the barriers and the copies
	 */
	static Plan plan(final Batch batch, final long frame) {
		// every texture touched, once, in order: true when a copy writes it
		final Map<VulkanTexture, Boolean> textures = new LinkedHashMap<>();
		for (final VulkanTexture texture : batch.fresh()) {
			if (texture.usableBy(frame)) {
				textures.put(texture, false);
			}
		}
		boolean buffers = false;
		final List<Copy> copies = new ArrayList<>();
		for (final Copy copy : batch.copies()) {
			if (!copy.target().usableBy(frame)) {
				continue;
			}
			copies.add(copy);
			if (copy instanceof final ImageCopy image) {
				textures.put(image.target(), true);
			} else {
				buffers = true;
			}
		}
		final List<ImageBarrier> before = new ArrayList<>();
		final List<ImageBarrier> after = new ArrayList<>();
		for (final Map.Entry<VulkanTexture, Boolean> entry : textures.entrySet()) {
			final VulkanTexture texture = entry.getKey();
			final boolean copied = entry.getValue();
			final boolean known = texture.layoutKnown();
			before.add(new ImageBarrier(texture, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, known ? Vk.VK_ACCESS_2_MEMORY_WRITE_BIT : Vk.VK_ACCESS_2_NONE,
					known ? texture.restLayout() : Vk.VK_IMAGE_LAYOUT_UNDEFINED, copied ? Vk.VK_PIPELINE_STAGE_2_COPY_BIT : Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
					copied ? Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT : Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
					copied ? Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL : texture.restLayout()));
			if (copied) {
				after.add(new ImageBarrier(texture, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
						Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, texture.restLayout()));
			}
		}
		final List<Step> steps = new ArrayList<>();
		final Set<VulkanObject> written = Collections.newSetFromMap(new IdentityHashMap<>());
		for (final Copy copy : copies) {
			boolean hazard = false;
			if (!written.add(copy.target())) {
				// a second copy into the same object: after the first one (write after write)
				hazard = true;
				written.clear();
				written.add(copy.target());
			}
			steps.add(new Step(copy, hazard));
		}
		return new Plan(buffers, before, steps, after, new ArrayList<>(textures.keySet()));
	}

	/**
	 * Record a plan into a command buffer that is recording. Nothing is marked here: once the command buffer has run, the caller
	 * tells every {@link Plan#touched()} texture that it {@link VulkanTexture#layoutReached() reached} its resting layout (a
	 * submission that fails leaves the layouts as they were).
	 * @param plan what to record
	 * @param vk the functions of the device
	 * @param commandBuffer the command buffer
	 * @param scratch the temporary memory
	 */
	static void record(final Plan plan, final VkDeviceFunctions vk, final MemorySegment commandBuffer, final VkScratch scratch) {
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment before = VkUploads.imageBarriers(plan.before(), scratch);
			VkUploads.barrier(vk, commandBuffer, scratch, plan.buffers(), Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
					Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before, plan.before().size());

			for (final Step step : plan.steps()) {
				if (step.hazard()) {
					VkUploads.barrier(vk, commandBuffer, scratch, true, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
							Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, MemorySegment.NULL, 0);
				}
				VkUploads.recordCopy(step.copy(), vk, commandBuffer, scratch);
			}

			final MemorySegment after = VkUploads.imageBarriers(plan.after(), scratch);
			VkUploads.barrier(vk, commandBuffer, scratch, plan.buffers(), Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
					Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, after, plan.after().size());
		}
	}

	/**
	 * Record the copy of one waiting upload from its staging (the vkCmd only: the barriers around it are the caller's). The target
	 * is at TRANSFER_DST_OPTIMAL for a texture.
	 * @param copy the copy
	 * @param vk the functions of the device
	 * @param commandBuffer the command buffer, recording
	 * @param scratch the temporary memory
	 */
	static void recordCopy(final Copy copy, final VkDeviceFunctions vk, final MemorySegment commandBuffer, final VkScratch scratch) {
		switch (copy) {
		case final BufferCopy buffer -> {
			final MemorySegment region = VkBufferCopy.allocate(scratch);
			VkBufferCopy.srcOffset(region, buffer.staging().offset());
			VkBufferCopy.dstOffset(region, buffer.offset());
			VkBufferCopy.size(region, buffer.size());
			vk.vkCmdCopyBuffer(commandBuffer, buffer.staging().buffer(), buffer.target().handle(), 1, region);
		}
		case final ImageCopy image -> {
			final TextureRegion area = image.region();
			final MemorySegment region = VkBufferImageCopy.allocate(scratch);
			VkBufferImageCopy.bufferOffset(region, image.staging().offset());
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

	private static MemorySegment imageBarriers(final List<ImageBarrier> barriers, final VkScratch scratch) {
		final MemorySegment array = VkImageMemoryBarrier2.allocateArray(scratch, Math.max(1, barriers.size()));
		for (int i = 0; i < barriers.size(); i++) {
			final ImageBarrier barrier = barriers.get(i);
			VkUploads.imageBarrier(VkImageMemoryBarrier2.at(array, i), barrier.texture(), barrier.srcStage(), barrier.srcAccess(), barrier.oldLayout(), barrier.dstStage(),
					barrier.dstAccess(), barrier.newLayout());
		}
		return array;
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
