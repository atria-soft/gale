package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.WindowTarget;

/**
 * The window of the Vulkan device (RENDER_VULKAN.md section 5): images of the device, not of a swapchain, as the framebuffer 0
 * of GL: a multisample colour (BGRA8, the format of a swapchain, so that the pipelines are the same with a screen or without)
 * and a multisample depth (DEPTH24), with the count the device has closest to 4. The passes on {@code frame.window()} draw into
 * them; a capture resolves the colour into a single-sample image of the device ({@link #capture()}, made on the first capture)
 * and copies it. Made again when the size changes, the old images destroyed once the frames in flight are over.
 */
final class VkWindow implements WindowTarget {
	private final VulkanTexture color;
	private final VulkanTexture depth;
	private final int width;
	private final int height;
	private final int samples;
	private VulkanTexture capture;

	VkWindow(final VulkanTexture color, final VulkanTexture depth, final int width, final int height, final int samples) {
		this.color = color;
		this.depth = depth;
		this.width = width;
		this.height = height;
		this.samples = samples;
	}

	@Override
	public TextureView color() {
		return TextureView.of(this.color);
	}

	@Override
	public TextureView depth() {
		return TextureView.of(this.depth);
	}

	@Override
	public int width() {
		return this.width;
	}

	@Override
	public int height() {
		return this.height;
	}

	@Override
	public int samples() {
		return this.samples;
	}

	/**
	 * The colour image.
	 * @return it
	 */
	VulkanTexture colorTexture() {
		return this.color;
	}

	/**
	 * The depth image.
	 * @return it
	 */
	VulkanTexture depthTexture() {
		return this.depth;
	}

	/**
	 * The single-sample image a capture resolves the colour into.
	 * @return it, null before the first capture (or when the colour has a single sample: it is copied as it is)
	 */
	VulkanTexture capture() {
		return this.capture;
	}

	/**
	 * Keep the image of the captures.
	 * @param image the image
	 */
	void capture(final VulkanTexture image) {
		this.capture = image;
	}
}
