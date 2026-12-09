package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.vk.BarrierPlanner.Command;
import org.atriasoft.gale.render.vk.BarrierPlanner.Sub;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCopy;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageBlit;
import org.atriasoft.gale.render.vk.ffi.VkImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkOffset3D;

/**
 * What the encoder records for a copy between buffers, a copy or a blit between textures and a mip chain (RENDER_VULKAN.md section
 * 6): the barriers {@link BarrierPlanner} decided around the {@code vkCmd*} call, outside a pass. The textures are at their resting
 * layout before and after; an off-screen texture has the memory of OpenGL (bottom row first), so the rectangles of the API are the
 * rectangles of the image. The window, top row first in memory, is only the target of a blit (the rules): its rectangle is mirrored in
 * Y so that the rows keep the order of the API. Render thread, the frame's command buffer
 * recording; the rules have been through.
 */
final class VkTransfers {
	private final VkDeviceFunctions vk;
	private final VkScratch scratch;
	private final MemorySegment commands;

	/**
	 * @param vk the functions of the device
	 * @param scratch where the structures go
	 * @param commands the command buffer of the frame, recording
	 */
	VkTransfers(final VkDeviceFunctions vk, final VkScratch scratch, final MemorySegment commands) {
		this.vk = vk;
		this.scratch = scratch;
		this.commands = commands;
	}

	/**
	 * Copy bytes between two buffers (or two ranges of one that do not touch).
	 * @param source the buffer read
	 * @param sourceOffset first byte read
	 * @param target the buffer written
	 * @param targetOffset first byte written
	 * @param size bytes copied
	 */
	void copyBuffer(final VulkanBuffer source, final long sourceOffset, final VulkanBuffer target, final long targetOffset, final long size) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			this.memoryBarrier(BarrierPlanner.beforeBufferCopy());
			final MemorySegment region = VkBufferCopy.allocate(this.scratch);
			VkBufferCopy.srcOffset(region, sourceOffset);
			VkBufferCopy.dstOffset(region, targetOffset);
			VkBufferCopy.size(region, size);
			this.vk.vkCmdCopyBuffer(this.commands, source.handle(), target.handle(), 1, region);
			this.memoryBarrier(BarrierPlanner.afterBufferCopy());
		}
	}

	private void memoryBarrier(final BarrierPlanner.MemoryBarrier barrier) {
		new VkBarriers(this.scratch, 1).memory(barrier.srcStage(), barrier.srcAccess(), barrier.dstStage(), barrier.dstAccess()).record(this.vk, this.commands);
	}

	private static Sub<VulkanTexture> sub(final TextureView view) {
		final VulkanTexture texture = (VulkanTexture) view.texture();
		return new Sub<>(texture, view.mipLevel(), view.layer(), texture.restLayout(), texture.desc().format().isDepth());
	}

	private void barriers(final List<BarrierPlanner.Barrier<VulkanTexture>> barriers) {
		new VkBarriers(this.scratch, barriers.size()).addAll(barriers).record(this.vk, this.commands);
	}

	private static void subresource(final MemorySegment layers, final int aspects, final TextureView view) {
		VkTransfers.subresource(layers, aspects, view.mipLevel(), view.layer(), 1);
	}

	private static void subresource(final MemorySegment layers, final int aspects, final int level, final int firstLayer, final int layerCount) {
		VkImageSubresourceLayers.aspectMask(layers, aspects);
		VkImageSubresourceLayers.mipLevel(layers, level);
		VkImageSubresourceLayers.baseArrayLayer(layers, firstLayer);
		VkImageSubresourceLayers.layerCount(layers, layerCount);
	}

	/**
	 * Write staged bytes into a buffer or texels into a region of a texture at this place of the frame (an upload that follows a copy,
	 * a blit or a mip chain of the frame: the usual ones are recorded before the passes by {@link VkUploads}). The staging is filled.
	 * @param copy the upload: its target, its range or region, its staging
	 */
	void upload(final VkUploads.Copy copy) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			switch (copy) {
			case final VkUploads.BufferCopy buffer -> {
				this.memoryBarrier(BarrierPlanner.beforeBufferCopy());
				VkUploads.recordCopy(copy, this.vk, this.commands, this.scratch);
				this.memoryBarrier(BarrierPlanner.afterBufferCopy());
			}
			case final VkUploads.ImageCopy image -> {
				final VulkanTexture texture = image.target();
				final Sub<VulkanTexture> sub = new Sub<>(texture, image.region().mipLevel(), image.region().layer(), texture.restLayout(), false);
				this.barriers(List.of(BarrierPlanner.beforeUpload(sub)));
				VkUploads.recordCopy(copy, this.vk, this.commands, this.scratch);
				this.barriers(List.of(BarrierPlanner.afterUpload(sub)));
			}
			}
		}
	}

	/**
	 * Copy a rectangle of one level and layer into another, same format, same size (every aspect of the format).
	 * @param source the view read
	 * @param rect the rectangle read
	 * @param target the view written
	 * @param x left edge in the target
	 * @param y first row in the target
	 */
	void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
		final VulkanTexture from = (VulkanTexture) source.texture();
		final VulkanTexture to = (VulkanTexture) target.texture();
		final Sub<VulkanTexture> src = VkTransfers.sub(source);
		final Sub<VulkanTexture> dst = VkTransfers.sub(target);
		final boolean same = src.same(dst);
		try (VkScratch.Mark mark = this.scratch.mark()) {
			this.barriers(BarrierPlanner.beforeTransfer(Command.COPY, src, dst));
			final MemorySegment region = VkImageCopy.allocate(this.scratch);
			VkTransfers.subresource(VkImageCopy.srcSubresource(region), from.aspects(), source);
			VkTransfers.subresource(VkImageCopy.dstSubresource(region), to.aspects(), target);
			VkOffset3D.x(VkImageCopy.srcOffset(region), rect.x());
			VkOffset3D.y(VkImageCopy.srcOffset(region), rect.y());
			VkOffset3D.x(VkImageCopy.dstOffset(region), x);
			VkOffset3D.y(VkImageCopy.dstOffset(region), y);
			VkExtent3D.width(VkImageCopy.extent(region), rect.width());
			VkExtent3D.height(VkImageCopy.extent(region), rect.height());
			VkExtent3D.depth(VkImageCopy.extent(region), 1);
			this.vk.vkCmdCopyImage(this.commands, from.image(), same ? Vk.VK_IMAGE_LAYOUT_GENERAL : Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.image(),
					same ? Vk.VK_IMAGE_LAYOUT_GENERAL : Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, region);
			this.barriers(BarrierPlanner.afterTransfer(Command.COPY, src, dst));
		}
	}

	/**
	 * Scale a rectangle of one level and layer into a rectangle of another (the depth or the colour aspect: GL's mask).
	 * @param source the view read
	 * @param sourceRect the rectangle read
	 * @param target the view written
	 * @param targetRect the rectangle written
	 * @param filter the filter of the scaling
	 */
	void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect, final Filter filter) {
		final VulkanTexture from = (VulkanTexture) source.texture();
		final VulkanTexture to = (VulkanTexture) target.texture();
		final Sub<VulkanTexture> src = VkTransfers.sub(source);
		final Sub<VulkanTexture> dst = VkTransfers.sub(target);
		final boolean same = src.same(dst);
		try (VkScratch.Mark mark = this.scratch.mark()) {
			this.barriers(BarrierPlanner.beforeTransfer(Command.BLIT, src, dst));
			final MemorySegment region = VkImageBlit.allocate(this.scratch);
			VkTransfers.subresource(VkImageBlit.srcSubresource(region), VkFormats.readAspect(from.vkFormat()), source);
			VkTransfers.subresource(VkImageBlit.dstSubresource(region), VkFormats.readAspect(to.vkFormat()), target);
			VkTransfers.corners(region, true, sourceRect);
			if (to.isWindow()) {
				// the window is top row first in memory, the API's rectangle bottom row first: the rows of the rectangle in reverse order, so
				// that the bottom row of the source lands on the bottom row of the rectangle (a blit mirrors when its corners are swapped)
				VkTransfers.mirroredCorners(region, targetRect, target.height());
			} else {
				VkTransfers.corners(region, false, targetRect);
			}
			this.vk.vkCmdBlitImage(this.commands, from.image(), same ? Vk.VK_IMAGE_LAYOUT_GENERAL : Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.image(),
					same ? Vk.VK_IMAGE_LAYOUT_GENERAL : Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, region,
					filter == Filter.LINEAR ? Vk.VK_FILTER_LINEAR : Vk.VK_FILTER_NEAREST);
			this.barriers(BarrierPlanner.afterTransfer(Command.BLIT, src, dst));
		}
	}

	/** The target corners of a rectangle of the window, bottom row first: y from the bottom of a window of this height, the corners swapped. */
	private static void mirroredCorners(final MemorySegment region, final PixelRect rect, final int windowHeight) {
		final MemorySegment low = VkImageBlit.dstOffsets(region, 0);
		final MemorySegment high = VkImageBlit.dstOffsets(region, 1);
		VkOffset3D.x(low, rect.x());
		VkOffset3D.y(low, windowHeight - rect.y());
		VkOffset3D.z(low, 0);
		VkOffset3D.x(high, rect.x() + rect.width());
		VkOffset3D.y(high, windowHeight - (rect.y() + rect.height()));
		VkOffset3D.z(high, 1);
	}

	private static void corners(final MemorySegment region, final boolean source, final PixelRect rect) {
		final MemorySegment low = source ? VkImageBlit.srcOffsets(region, 0) : VkImageBlit.dstOffsets(region, 0);
		final MemorySegment high = source ? VkImageBlit.srcOffsets(region, 1) : VkImageBlit.dstOffsets(region, 1);
		VkOffset3D.x(low, rect.x());
		VkOffset3D.y(low, rect.y());
		VkOffset3D.z(low, 0);
		VkOffset3D.x(high, rect.x() + rect.width());
		VkOffset3D.y(high, rect.y() + rect.height());
		VkOffset3D.z(high, 1);
	}

	/**
	 * Make every level of a texture from the level 0: level n is a LINEAR blit of the whole of level n - 1, every layer in one region
	 * (the array layers are blitted together), with the barriers of {@link BarrierPlanner#beforeMips} and
	 * {@link BarrierPlanner#afterMipBlit} between the blits.
	 * @param texture the texture, at least two levels, a colour format that blits and filters (the rules)
	 */
	void generateMipmaps(final VulkanTexture texture) {
		final TextureDesc desc = texture.desc();
		final int levels = desc.levelCount();
		final int layers = desc.layers();
		final int aspect = VkFormats.readAspect(texture.vkFormat());
		try (VkScratch.Mark mark = this.scratch.mark()) {
			this.barriers(BarrierPlanner.beforeMips(texture, layers, levels, texture.restLayout()));
		}
		for (int level = 1; level < levels; level++) {
			try (VkScratch.Mark mark = this.scratch.mark()) {
				final MemorySegment region = VkImageBlit.allocate(this.scratch);
				VkTransfers.subresource(VkImageBlit.srcSubresource(region), aspect, level - 1, 0, layers);
				VkTransfers.subresource(VkImageBlit.dstSubresource(region), aspect, level, 0, layers);
				VkTransfers.corners(region, true, new PixelRect(0, 0, desc.levelWidth(level - 1), desc.levelHeight(level - 1)));
				VkTransfers.corners(region, false, new PixelRect(0, 0, desc.levelWidth(level), desc.levelHeight(level)));
				this.vk.vkCmdBlitImage(this.commands, texture.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, texture.image(),
						Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, region, Vk.VK_FILTER_LINEAR);
				this.barriers(BarrierPlanner.afterMipBlit(texture, layers, level, levels, texture.restLayout()));
			}
		}
	}
}
