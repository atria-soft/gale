package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.HashMap;
import java.util.Map;

import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * A texture of the Vulkan device (RENDER_VULKAN.md section 6): an optimal VkImage in GPU memory (CUBE_COMPATIBLE for a
 * cube), a view of the whole image when it is sampled, and a view per (level, layer) made on demand for the attachments,
 * kept with the texture. Between two operations the image is in its resting layout ({@link #restLayout()}); a new texture
 * reaches it with the first submission of the waiting uploads.
 */
final class VulkanTexture extends VulkanObject implements GpuTexture {
	private final TextureDesc desc;
	private final int vkFormat;
	private final long image;
	private final Allocation allocation;
	private final long sampledView;
	private final int restLayout;
	private final Map<Long, Long> views = new HashMap<>();
	private final boolean window;
	private boolean layoutKnown;

	VulkanTexture(final VkRenderDevice owner, final TextureDesc desc, final int vkFormat, final long image, final Allocation allocation, final long sampledView) {
		this(owner, desc, vkFormat, image, allocation, sampledView, false);
	}

	/**
	 * @param window whether it is an image of the window of the device (its colour, its depth, the single sample copy of a
	 *        capture): the device's own
	 */
	VulkanTexture(final VkRenderDevice owner, final TextureDesc desc, final int vkFormat, final long image, final Allocation allocation, final long sampledView,
			final boolean window) {
		super(owner, desc.label());
		this.desc = desc;
		this.vkFormat = vkFormat;
		this.image = image;
		this.allocation = allocation;
		this.sampledView = sampledView;
		this.restLayout = VkFormats.restLayout(desc.usage());
		this.window = window;
	}

	@Override
	public TextureDesc desc() {
		return this.desc;
	}

	/** The images of the window: a pass draws into them alone (PassRules), never with textures of the device. */
	@Override
	public boolean isWindow() {
		return this.window;
	}

	/** The images of the window belong to the device. */
	@Override
	boolean internal() {
		return this.window;
	}

	/**
	 * The VkFormat (DEPTH24 may be D32_SFLOAT, decision V8).
	 * @return the format
	 */
	int vkFormat() {
		return this.vkFormat;
	}

	/**
	 * The VkImage.
	 * @return its handle
	 */
	long image() {
		return this.image;
	}

	/**
	 * Every aspect of the image (barriers, attachment views).
	 * @return COLOR, DEPTH, or DEPTH and STENCIL
	 */
	int aspects() {
		return VkFormats.aspects(this.vkFormat);
	}

	/**
	 * The view of the whole image, for the sampling (the depth aspect of a depth and stencil format).
	 * @return its handle, 0 when the texture is not SAMPLED
	 */
	long sampledView() {
		return this.sampledView;
	}

	/**
	 * The layout of the image between two operations.
	 * @return READ_ONLY_OPTIMAL, ATTACHMENT_OPTIMAL or GENERAL
	 */
	int restLayout() {
		return this.restLayout;
	}

	/**
	 * Whether the image left UNDEFINED for its resting layout (a submission of the waiting uploads did it).
	 * @return true once it did
	 */
	boolean layoutKnown() {
		return this.layoutKnown;
	}

	/** The waiting uploads brought the image to its resting layout. */
	void layoutReached() {
		this.layoutKnown = true;
	}

	/**
	 * The 2D view of one level and one layer, every aspect: what a pass attaches. Made on first use, kept with the texture.
	 * Render thread.
	 * @param level the mip level
	 * @param layer the layer (a cube face, an array layer)
	 * @return the VkImageView
	 */
	long view(final int level, final int layer) {
		RenderRules.requireAlive(this, "view");
		if (level < 0 || level >= this.desc.levelCount() || layer < 0 || layer >= this.desc.layers()) {
			throw new IllegalArgumentException("view: level " + level + ", layer " + layer + " of '" + this.desc.label() + "' (" + this.desc.levelCount()
					+ " levels, " + this.desc.layers() + " layers)");
		}
		return this.views.computeIfAbsent((long) level << 32 | layer, key -> owner().createView(this.image, Vk.VK_IMAGE_VIEW_TYPE_2D, this.vkFormat,
				this.aspects(), level, 1, layer, 1, this.desc.label() + " level " + level + " layer " + layer));
	}

	/**
	 * Number of views made for the attachments.
	 * @return the count
	 */
	int viewCount() {
		return this.views.size();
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
		final MemorySegment device = owner().raw().handle();
		for (final long view : this.views.values()) {
			owner().raw().functions().vkDestroyImageView(device, view, MemorySegment.NULL);
		}
		this.views.clear();
		if (this.sampledView != 0) {
			owner().raw().functions().vkDestroyImageView(device, this.sampledView, MemorySegment.NULL);
		}
		owner().raw().functions().vkDestroyImage(device, this.image, MemorySegment.NULL);
		owner().memory().free(this.allocation);
	}
}
