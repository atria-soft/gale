package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.SwapchainRules.Extent;
import org.atriasoft.gale.render.vk.SwapchainRules.SurfaceFormat;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent2D;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkImageViewCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkInstanceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkPresentInfoKHR;
import org.atriasoft.gale.render.vk.ffi.VkRect2D;
import org.atriasoft.gale.render.vk.ffi.VkRenderingAttachmentInfo;
import org.atriasoft.gale.render.vk.ffi.VkRenderingInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSurfaceCapabilitiesKHR;
import org.atriasoft.gale.render.vk.ffi.VkSurfaceFormatKHR;
import org.atriasoft.gale.render.vk.ffi.VkSwapchainCreateInfoKHR;
import org.atriasoft.gale.window.VulkanSurface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The swapchain of the window (RENDER_VULKAN.md section 5, lot R6.7): it owns the VkSurfaceKHR of the window, its swapchain, the
 * views of its images, a binary semaphore per frame slot for the acquisitions and one per image for the presentations. The
 * acquisition is late: at the close of the frame, after its passes are recorded, the image is acquired, the colour of the window
 * of the device resolved into it (copied with a single sample) and the image presented after the submission. It is made on the
 * first close, and again before an acquisition when it is out of date: the window resized (the size of the window of the device
 * changed), the vertical sync of the window changed (another present mode, decision V11), or the presentation engine answered
 * {@code VK_SUBOPTIMAL_KHR} or {@code VK_ERROR_OUT_OF_DATE_KHR}; the queue is idle first (vkQueueWaitIdle), the old swapchain is
 * given as {@code oldSwapchain} then retired: it and its presentation semaphores (whose wait by vkQueuePresentKHR the idle queue does
 * not cover) are destroyed {@code framesInFlight + 1} frames later. A {@code VK_SUBOPTIMAL_KHR} remakes it when the surface changed or
 * after {@link SwapchainRules#SUBOPTIMAL_RETRY_FRAMES} frames. While the window has no pixel (minimised) nothing is acquired nor presented: the
 * frame is recorded and submitted all the same. The decisions are {@link SwapchainRules}. Render thread.
 */
final class VkSwapchain {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkSwapchain.class);
	private static final String LABEL = "vulkan swapchain";
	/** The longest wait for an image (1 s): past it the frame is not presented (a window system that holds its images). */
	private static final long ACQUIRE_TIMEOUT_NANOS = 1_000_000_000L;

	/**
	 * An image acquired for a frame.
	 * @param index its index in the swapchain
	 * @param image the VkImage
	 * @param view its VkImageView
	 * @param extent the extent of the swapchain
	 * @param acquired the semaphore the acquisition signals (waited by the submission at the colour output)
	 * @param rendered the semaphore the submission signals (waited by the presentation)
	 */
	record Acquisition(int index, long image, long view, Extent extent, long acquired, long rendered) {
	}

	/**
	 * What a remake leaves to die later: the old swapchain and its presentation semaphores. vkQueueWaitIdle waits for the
	 * submissions, not for the wait of vkQueuePresentKHR on a semaphore, so they live a few frames (the frames in flight and one
	 * more) after the remake, like the objects deferred by the frame queue, before they are destroyed.
	 * @param swapchain the old swapchain (0 for none)
	 * @param semaphores its presentation semaphores
	 * @param frame the frame of the remake
	 */
	private record Retired(long swapchain, long[] semaphores, long frame) {
	}

	private final VulkanDevice device;
	private final VulkanSurface window;
	private final long surface;
	/** One per frame slot, made on first use. */
	private final long[] acquired;
	private long swapchain;
	private long[] images = new long[0];
	private long[] views = new long[0];
	/** One per image. */
	private long[] rendered = new long[0];
	/** The swapchains of the earlier remakes and their semaphores, in order, not destroyed yet. */
	private final List<Retired> retired = new ArrayList<>();
	private Extent extent = new Extent(0, 0);
	/** The size of the window of the device the swapchain was made for. */
	private Extent madeFor = new Extent(0, 0);
	private boolean madeVsync;
	private int presentMode = -1;
	private boolean stale;
	/** The presentation engine answered VK_SUBOPTIMAL_KHR: made again when the surface changed or after a while ({@link SwapchainRules#suboptimalDue}). */
	private boolean suboptimal;
	/** The current extent and the transform of the surface when it was made. */
	private Extent madeSurfaceExtent = new Extent(0, 0);
	private int madeTransform;
	private long madeFrame;
	private int remakes;
	private int presented;
	private int skipped;
	private boolean closed;

	/**
	 * Take a surface: destroyed by {@link #close()} (vkDestroySurfaceKHR), whatever happens.
	 * @param device the device, made with VK_KHR_swapchain on a queue family that presents to the surface
	 * @param window the window the surface is of (its pixel size, its vertical sync)
	 * @param surface the VkSurfaceKHR
	 * @param framesInFlight the frames in flight of the device (one acquisition semaphore each)
	 */
	VkSwapchain(final VulkanDevice device, final VulkanSurface window, final long surface, final int framesInFlight) {
		this.device = device;
		this.window = window;
		this.surface = surface;
		this.acquired = new long[framesInFlight];
	}

	/** The swapchain is made again before the next acquisition (the window was resized). */
	void markStale() {
		this.stale = true;
	}

	/**
	 * How many times it was made again (not counting the first).
	 * @return the count
	 */
	int remakes() {
		return this.remakes;
	}

	/**
	 * How many frames were presented.
	 * @return the count
	 */
	int presented() {
		return this.presented;
	}

	/**
	 * How many frames were not presented (minimised window, no image in time).
	 * @return the count
	 */
	int skipped() {
		return this.skipped;
	}

	/**
	 * The present mode in use.
	 * @return the VkPresentModeKHR, -1 before the first
	 */
	int presentMode() {
		return this.presentMode;
	}

	/**
	 * Acquire the image of a frame, the swapchain made (again) first when it must be.
	 * @param frame the index of the frame
	 * @param slot the frame slot (its acquisition semaphore)
	 * @param windowWidth the width of the window of the device
	 * @param windowHeight the height of the window of the device
	 * @param windowSamples the samples of the window of the device (1: its colour is copied into the image, which needs TRANSFER_DST)
	 * @return the image, null when nothing is presented for this frame (minimised, no image in time)
	 * @throws RenderException when the window has 1 sample and the surface does not offer TRANSFER_DST usage
	 */
	Acquisition acquire(final long frame, final int slot, final int windowWidth, final int windowHeight, final int windowSamples) {
		this.reap(frame);
		final Vector2i pixels = this.window.pixelSize();
		final Extent windowExtent = new Extent(windowWidth, windowHeight);
		if (pixels == null || pixels.x() <= 0 || pixels.y() <= 0 || windowExtent.isEmpty()) {
			this.skipped++;
			return null;
		}
		final boolean vsync = this.window.vsync();
		final boolean suboptimalDue = this.suboptimal && this.swapchain != 0 && SwapchainRules.suboptimalDue(this.surfaceChanged(), frame - this.madeFrame);
		if (SwapchainRules.mustRemake(this.swapchain != 0, this.stale || suboptimalDue, this.madeVsync, vsync, this.madeFor, windowExtent)) {
			if (!this.make(frame, vsync, windowExtent, windowSamples)) {
				this.skipped++;
				return null;
			}
		}
		final long semaphore = this.acquireSemaphore(slot);
		for (int attempt = 0; attempt < 2; attempt++) {
			final int result;
			final int index;
			try (VkScratch.Mark mark = this.device.scratch().mark()) {
				final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_INT);
				final long start = System.nanoTime();
				result = this.vk().vkAcquireNextImageKHR(this.device.handle(), this.swapchain, VkSwapchain.ACQUIRE_TIMEOUT_NANOS, semaphore, 0, out);
				// the wait for an image is the presentation's (vsync) or the GPU's: the Perf: lines
				Diagnostics.perf().gpuWait(System.nanoTime() - start);
				index = out.get(ValueLayout.JAVA_INT, 0);
			}
			this.device.instance().raiseIfFatal("vkAcquireNextImageKHR");
			switch (SwapchainRules.afterAcquire(result)) {
				case PRESENT_THEN_REMAKE:
					this.suboptimal = true;
					return new Acquisition(index, this.images[index], this.views[index], this.extent, semaphore, this.rendered[index]);
				case PRESENT:
					return new Acquisition(index, this.images[index], this.views[index], this.extent, semaphore, this.rendered[index]);
				case REMAKE_AND_RETRY:
					LOGGER.debug("Frame {}: the swapchain is out of date at the acquisition, made again", frame);
					if (attempt > 0 || !this.make(frame, vsync, windowExtent, windowSamples)) {
						this.stale = true;
						this.skipped++;
						return null;
					}
					break;
				case SKIP:
					LOGGER.warn("Frame {}: no image of the swapchain in {} ms ({}), the frame is not presented", frame, VkSwapchain.ACQUIRE_TIMEOUT_NANOS / 1_000_000,
							Vk.resultName(result));
					this.skipped++;
					return null;
				case FAIL:
				default:
					throw VkErrors.error(result, VkSwapchain.LABEL, "vkAcquireNextImageKHR");
			}
		}
		this.stale = true;
		this.skipped++;
		return null;
	}

	/**
	 * Record the copy of the window of the device into the image acquired: its colour resolved (copied with a single sample)
	 * into the image, on the intersection of both sizes (a resize races the window system), then the image moved to
	 * {@code PRESENT_SRC_KHR}. The window's rows are top-down already (its Y flip), as the presentation reads them.
	 * @param commands the command buffer of the passes, recording, after the last pass of the frame
	 * @param window the window of the device
	 * @param image the image acquired
	 */
	void record(final MemorySegment commands, final VkWindow window, final Acquisition image) {
		final int width = Math.min(window.width(), image.extent().width());
		final int height = Math.min(window.height(), image.extent().height());
		final VulkanTexture color = window.colorTexture();
		final VkDeviceFunctions vk = this.vk();
		final VkScratch scratch = this.device.scratch();
		try (VkScratch.Mark mark = scratch.mark()) {
			if (window.samples() > 1) {
				final List<BarrierPlanner.Use<VulkanTexture>> uses = List.of(new BarrierPlanner.Use<>(color, 0, 0, BarrierPlanner.Role.COLOR, color.restLayout(), false, true));
				final VkBarriers begin = new VkBarriers(scratch, 2).addAll(BarrierPlanner.begin(uses));
				// the image leaves UNDEFINED after its acquisition, whose semaphore the submission waits at the colour output
				begin.image(image.image(), Vk.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, Vk.VK_ACCESS_2_NONE,
						Vk.VK_IMAGE_LAYOUT_UNDEFINED, Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
						Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
				begin.record(vk, commands);
				final MemorySegment info = VkRenderingInfo.allocate(scratch);
				final MemorySegment renderArea = VkRenderingInfo.renderArea(info);
				VkExtent2D.width(VkRect2D.extent(renderArea), width);
				VkExtent2D.height(VkRect2D.extent(renderArea), height);
				VkRenderingInfo.layerCount(info, 1);
				final MemorySegment one = VkRenderingAttachmentInfo.allocate(scratch);
				VkRenderingAttachmentInfo.imageView(one, color.view(0, 0));
				VkRenderingAttachmentInfo.imageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
				VkRenderingAttachmentInfo.loadOp(one, Vk.VK_ATTACHMENT_LOAD_OP_LOAD);
				VkRenderingAttachmentInfo.storeOp(one, Vk.VK_ATTACHMENT_STORE_OP_STORE);
				VkRenderingAttachmentInfo.resolveMode(one, Vk.VK_RESOLVE_MODE_AVERAGE_BIT);
				VkRenderingAttachmentInfo.resolveImageView(one, image.view());
				VkRenderingAttachmentInfo.resolveImageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
				VkRenderingInfo.colorAttachmentCount(info, 1);
				VkRenderingInfo.pColorAttachments(info, one);
				vk.vkCmdBeginRendering(commands, info);
				vk.vkCmdEndRendering(commands);
				final VkBarriers end = new VkBarriers(scratch, 2).addAll(BarrierPlanner.end(uses));
				end.image(image.image(), Vk.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
						Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_NONE, Vk.VK_ACCESS_2_NONE,
						Vk.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
				end.record(vk, commands);
				return;
			}
			// a single sample: copied (the colour of the window has TRANSFER_SRC then)
			final VkBarriers begin = new VkBarriers(scratch, 2).add(BarrierPlanner.beforeCopyOut(color, 0, 0, color.restLayout(), false));
			// the first scope of the transition is the stage the submission waits the acquisition at (the colour output, as the resolve
			// above): a COPY source stage would not follow that wait, the transition and the copy could run before the presentation
			// engine released the image
			begin.image(image.image(), Vk.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, Vk.VK_ACCESS_2_NONE,
					Vk.VK_IMAGE_LAYOUT_UNDEFINED, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
			begin.record(vk, commands);
			final MemorySegment region = VkImageCopy.allocate(scratch);
			for (final MemorySegment layers : new MemorySegment[] { VkImageCopy.srcSubresource(region), VkImageCopy.dstSubresource(region) }) {
				VkImageSubresourceLayers.aspectMask(layers, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
				VkImageSubresourceLayers.layerCount(layers, 1);
			}
			VkExtent3D.width(VkImageCopy.extent(region), width);
			VkExtent3D.height(VkImageCopy.extent(region), height);
			VkExtent3D.depth(VkImageCopy.extent(region), 1);
			vk.vkCmdCopyImage(commands, color.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, image.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, region);
			final VkBarriers end = new VkBarriers(scratch, 2).add(BarrierPlanner.afterCopyOut(color, 0, 0, color.restLayout(), false));
			end.image(image.image(), Vk.VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT,
					Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_NONE, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
			end.record(vk, commands);
		}
	}

	/**
	 * Present an image once its frame is submitted (the submission signals its rendered semaphore). An answer
	 * {@code VK_ERROR_OUT_OF_DATE_KHR} (the image is not presented) makes the swapchain again at the next close; {@code VK_SUBOPTIMAL_KHR}
	 * (presented) when the surface changed or after a while ({@link SwapchainRules#suboptimalDue}).
	 * @param frame the index of the frame
	 * @param image the image
	 */
	void present(final long frame, final Acquisition image) {
		final int result;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final VkScratch scratch = this.device.scratch();
			final MemorySegment info = VkPresentInfoKHR.allocate(scratch);
			VkPresentInfoKHR.waitSemaphoreCount(info, 1);
			VkPresentInfoKHR.pWaitSemaphores(info, scratch.allocateFrom(ValueLayout.JAVA_LONG, image.rendered()));
			VkPresentInfoKHR.swapchainCount(info, 1);
			VkPresentInfoKHR.pSwapchains(info, scratch.allocateFrom(ValueLayout.JAVA_LONG, this.swapchain));
			VkPresentInfoKHR.pImageIndices(info, scratch.allocateFrom(ValueLayout.JAVA_INT, image.index()));
			final long start = System.nanoTime();
			result = this.vk().vkQueuePresentKHR(this.device.queue(), info);
			Diagnostics.perf().gpuWait(System.nanoTime() - start);
		}
		this.device.instance().raiseIfFatal("vkQueuePresentKHR");
		switch (SwapchainRules.afterPresent(result)) {
			case DONE:
				this.presented++;
				return;
			case SUBOPTIMAL:
				LOGGER.debug("Frame {}: the presentation answered {}, the swapchain is made again when the surface changes", frame, Vk.resultName(result));
				this.presented++;
				this.suboptimal = true;
				return;
			case OUT_OF_DATE:
				LOGGER.debug("Frame {}: the presentation answered {}, the image is not shown, the swapchain is made again at the next close", frame, Vk.resultName(result));
				this.skipped++;
				this.stale = true;
				return;
			case FAIL:
			default:
				throw VkErrors.error(result, VkSwapchain.LABEL, "vkQueuePresentKHR");
		}
	}

	/**
	 * The frame of an image acquired was not submitted: the signal of its acquisition is waited by an empty submission (the
	 * semaphore can be used again), the queue made idle, the swapchain made again at the next close (the image stays acquired).
	 * @param image the image
	 */
	void abandon(final Acquisition image) {
		this.stale = true;
		try {
			this.device.consume(image.acquired());
		} catch (final RuntimeException e) {
			LOGGER.error("The acquisition semaphore of an abandoned frame cannot be waited", e);
		}
	}

	/**
	 * Make the swapchain (again): the queue idle first when one exists, the old one given as {@code oldSwapchain} then destroyed.
	 * @return false when nothing can be presented at this size (the surface has no pixel: minimised)
	 * @throws RenderException when the window has 1 sample and the surface does not offer TRANSFER_DST usage
	 */
	private boolean make(final long frame, final boolean vsync, final Extent windowExtent, final int windowSamples) {
		final VkInstanceFunctions instance = this.device.instance().functions();
		final MemorySegment physical = this.device.physicalDevice();
		final VkScratch scratch = this.device.scratch();
		final int minImages;
		final int maxImages;
		final Extent wanted;
		final int alpha;
		final int transform;
		final int usage;
		final Extent current;
		final SurfaceFormat format;
		final List<Integer> modes = new ArrayList<>();
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment caps = VkSurfaceCapabilitiesKHR.allocate(scratch);
			VkErrors.check(instance.vkGetPhysicalDeviceSurfaceCapabilitiesKHR(physical, this.surface, caps), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
			minImages = VkSurfaceCapabilitiesKHR.minImageCount(caps);
			maxImages = VkSurfaceCapabilitiesKHR.maxImageCount(caps);
			wanted = SwapchainRules.extent(VkSwapchain.extent(VkSurfaceCapabilitiesKHR.currentExtent(caps)),
					VkSwapchain.extent(VkSurfaceCapabilitiesKHR.minImageExtent(caps)), VkSwapchain.extent(VkSurfaceCapabilitiesKHR.maxImageExtent(caps)), windowExtent);
			alpha = SwapchainRules.compositeAlpha(VkSurfaceCapabilitiesKHR.supportedCompositeAlpha(caps));
			transform = VkSurfaceCapabilitiesKHR.currentTransform(caps);
			current = VkSwapchain.extent(VkSurfaceCapabilitiesKHR.currentExtent(caps));
			usage = VkSurfaceCapabilitiesKHR.supportedUsageFlags(caps);

			final MemorySegment count = scratch.allocate(ValueLayout.JAVA_INT);
			VkErrors.check(instance.vkGetPhysicalDeviceSurfaceFormatsKHR(physical, this.surface, count, MemorySegment.NULL), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfaceFormatsKHR");
			final MemorySegment formats = VkSurfaceFormatKHR.allocateArray(scratch, Math.max(1, count.get(ValueLayout.JAVA_INT, 0)));
			VkErrors.check(instance.vkGetPhysicalDeviceSurfaceFormatsKHR(physical, this.surface, count, formats), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfaceFormatsKHR");
			final List<SurfaceFormat> offered = new ArrayList<>();
			for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
				final MemorySegment one = VkSurfaceFormatKHR.at(formats, i);
				offered.add(new SurfaceFormat(VkSurfaceFormatKHR.format(one), VkSurfaceFormatKHR.colorSpace(one)));
			}
			format = SwapchainRules.format(offered);
			if (format == null) {
				throw new RenderException(VkSwapchain.LABEL, "the surface does not offer B8G8R8A8_UNORM in the sRGB non-linear colour space (it offers " + offered + ")", "");
			}

			VkErrors.check(instance.vkGetPhysicalDeviceSurfacePresentModesKHR(physical, this.surface, count, MemorySegment.NULL), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfacePresentModesKHR");
			final MemorySegment presentModes = scratch.allocate(ValueLayout.JAVA_INT, Math.max(1, count.get(ValueLayout.JAVA_INT, 0)));
			VkErrors.check(instance.vkGetPhysicalDeviceSurfacePresentModesKHR(physical, this.surface, count, presentModes), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfacePresentModesKHR");
			for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
				modes.add(presentModes.getAtIndex(ValueLayout.JAVA_INT, i));
			}
		}
		if (wanted.isEmpty()) {
			return false;
		}
		// a single-sample window is copied into the image: no copy pass is drawn in its place, the surface must allow the copy
		if (windowSamples == 1 && (usage & Vk.VK_IMAGE_USAGE_TRANSFER_DST_BIT) == 0) {
			throw new RenderException(VkSwapchain.LABEL, "the surface does not offer TRANSFER_DST image usage, which a window of 1 sample needs (its colour is copied into the "
					+ "image of the swapchain): keep the default of 4 samples, which are resolved into the image", "");
		}
		final int imageUsage = Vk.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | (usage & Vk.VK_IMAGE_USAGE_TRANSFER_DST_BIT);
		final int mode = SwapchainRules.presentMode(vsync, modes);
		final int imageCount = SwapchainRules.imageCount(minImages, maxImages);
		final long old = this.swapchain;
		if (old != 0) {
			// the submissions that use the old images are over (the presentations still wait on their semaphores: those are retired)
			VkErrors.check(this.vk().vkQueueWaitIdle(this.device.queue()), VkSwapchain.LABEL, "vkQueueWaitIdle");
		}
		final long made;
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment info = VkSwapchainCreateInfoKHR.allocate(scratch);
			VkSwapchainCreateInfoKHR.surface(info, this.surface);
			VkSwapchainCreateInfoKHR.minImageCount(info, imageCount);
			VkSwapchainCreateInfoKHR.imageFormat(info, format.format());
			VkSwapchainCreateInfoKHR.imageColorSpace(info, format.colorSpace());
			VkExtent2D.width(VkSwapchainCreateInfoKHR.imageExtent(info), wanted.width());
			VkExtent2D.height(VkSwapchainCreateInfoKHR.imageExtent(info), wanted.height());
			VkSwapchainCreateInfoKHR.imageArrayLayers(info, 1);
			VkSwapchainCreateInfoKHR.imageUsage(info, imageUsage);
			VkSwapchainCreateInfoKHR.imageSharingMode(info, Vk.VK_SHARING_MODE_EXCLUSIVE);
			VkSwapchainCreateInfoKHR.preTransform(info, transform);
			VkSwapchainCreateInfoKHR.compositeAlpha(info, alpha);
			VkSwapchainCreateInfoKHR.presentMode(info, mode);
			VkSwapchainCreateInfoKHR.clipped(info, Vk.VK_TRUE);
			VkSwapchainCreateInfoKHR.oldSwapchain(info, old);
			final MemorySegment out = scratch.allocate(ValueLayout.JAVA_LONG);
			final int result = this.vk().vkCreateSwapchainKHR(this.device.handle(), info, MemorySegment.NULL, out);
			this.device.instance().raiseIfFatal("vkCreateSwapchainKHR");
			if (result != Vk.VK_SUCCESS) {
				// the old one is retired by the call all the same: gone, made again at the next close
				this.retire(old, frame);
				this.swapchain = 0;
				this.stale = true;
				if (result == Vk.VK_ERROR_OUT_OF_DATE_KHR) {
					return false;
				}
				throw VkErrors.error(result, VkSwapchain.LABEL, "vkCreateSwapchainKHR");
			}
			made = out.get(ValueLayout.JAVA_LONG, 0);
		}
		this.retire(old, frame);
		this.swapchain = made;
		this.device.name(Vk.VK_OBJECT_TYPE_SWAPCHAIN_KHR, made, "gale swapchain");
		this.images(format.format());
		final boolean first = old == 0 && this.remakes == 0 && this.presentMode < 0;
		if (old != 0) {
			this.remakes++;
			Diagnostics.perf().swapchainRecreated();
		}
		final boolean modeChanged = mode != this.presentMode;
		this.extent = wanted;
		this.madeSurfaceExtent = current;
		this.madeTransform = transform;
		this.madeFrame = frame;
		this.suboptimal = false;
		this.madeFor = windowExtent;
		this.madeVsync = vsync;
		this.presentMode = mode;
		this.stale = false;
		if (first || modeChanged) {
			LOGGER.info("Vulkan swapchain {}x{}, {} images, {} (vsync {}, the surface offers {}), B8G8R8A8_UNORM", wanted.width(), wanted.height(), this.images.length,
					SwapchainRules.modeName(mode), vsync ? "on" : "off", SwapchainRules.modeNames(modes));
		} else {
			LOGGER.debug("Vulkan swapchain made again: {}x{}, {} images, {}", wanted.width(), wanted.height(), this.images.length, SwapchainRules.modeName(mode));
		}
		return true;
	}

	/** Whether the current extent or the transform of the surface differ from the ones the swapchain was made with. */
	private boolean surfaceChanged() {
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment caps = VkSurfaceCapabilitiesKHR.allocate(this.device.scratch());
			VkErrors.check(this.device.instance().functions().vkGetPhysicalDeviceSurfaceCapabilitiesKHR(this.device.physicalDevice(), this.surface, caps), VkSwapchain.LABEL,
					"vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
			return !this.madeSurfaceExtent.equals(VkSwapchain.extent(VkSurfaceCapabilitiesKHR.currentExtent(caps))) || this.madeTransform != VkSurfaceCapabilitiesKHR.currentTransform(caps);
		}
	}

	/** The images of the new swapchain, a view and a presentation semaphore each. */
	private void images(final int format) {
		final VkScratch scratch = this.device.scratch();
		final int count;
		final long[] handles;
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment number = scratch.allocate(ValueLayout.JAVA_INT);
			VkErrors.check(this.vk().vkGetSwapchainImagesKHR(this.device.handle(), this.swapchain, number, MemorySegment.NULL), VkSwapchain.LABEL,
					"vkGetSwapchainImagesKHR");
			count = number.get(ValueLayout.JAVA_INT, 0);
			final MemorySegment array = scratch.allocate(ValueLayout.JAVA_LONG, Math.max(1, count));
			VkErrors.check(this.vk().vkGetSwapchainImagesKHR(this.device.handle(), this.swapchain, number, array), VkSwapchain.LABEL, "vkGetSwapchainImagesKHR");
			handles = array.asSlice(0, (long) count * Long.BYTES).toArray(ValueLayout.JAVA_LONG);
		}
		this.images = handles;
		this.views = new long[count];
		this.rendered = new long[count];
		for (int i = 0; i < count; i++) {
			this.views[i] = this.createView(handles[i], format, "gale swapchain image " + i);
			this.rendered[i] = this.createSemaphore("gale swapchain rendered " + i);
		}
	}

	private long createView(final long image, final int format, final String label) {
		final VkScratch scratch = this.device.scratch();
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment info = VkImageViewCreateInfo.allocate(scratch);
			VkImageViewCreateInfo.image(info, image);
			VkImageViewCreateInfo.viewType(info, Vk.VK_IMAGE_VIEW_TYPE_2D);
			VkImageViewCreateInfo.format(info, format);
			final MemorySegment range = VkImageViewCreateInfo.subresourceRange(info);
			VkImageSubresourceRange.aspectMask(range, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
			VkImageSubresourceRange.levelCount(range, 1);
			VkImageSubresourceRange.layerCount(range, 1);
			final MemorySegment out = scratch.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.vk().vkCreateImageView(this.device.handle(), info, MemorySegment.NULL, out), VkSwapchain.LABEL, "vkCreateImageView");
			final long view = out.get(ValueLayout.JAVA_LONG, 0);
			this.device.name(Vk.VK_OBJECT_TYPE_IMAGE_VIEW, view, label);
			return view;
		}
	}

	private long createSemaphore(final String label) {
		final VkScratch scratch = this.device.scratch();
		try (VkScratch.Mark mark = scratch.mark()) {
			final MemorySegment info = VkSemaphoreCreateInfo.allocate(scratch);
			final MemorySegment out = scratch.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.vk().vkCreateSemaphore(this.device.handle(), info, MemorySegment.NULL, out), VkSwapchain.LABEL, "vkCreateSemaphore");
			final long semaphore = out.get(ValueLayout.JAVA_LONG, 0);
			this.device.name(Vk.VK_OBJECT_TYPE_SEMAPHORE, semaphore, label);
			return semaphore;
		}
	}

	/** The acquisition semaphore of a slot: the submission of the frame that used it last is over (the slot came back). */
	private long acquireSemaphore(final int slot) {
		if (this.acquired[slot] == 0) {
			this.acquired[slot] = this.createSemaphore("gale swapchain acquired " + slot);
		}
		return this.acquired[slot];
	}

	/**
	 * The views of the current images are destroyed (the queue is idle: no submission uses them), the old swapchain and the
	 * presentation semaphores of its images are kept until {@link #reap} finds them old enough.
	 */
	private void retire(final long old, final long frame) {
		this.destroyViews();
		if (old != 0 || this.rendered.length > 0) {
			this.retired.add(new Retired(old, this.rendered, frame));
		}
		this.images = new long[0];
		this.rendered = new long[0];
	}

	/** Destroy what the remakes retired {@code framesInFlight + 1} frames ago or more. */
	private void reap(final long frame) {
		final long delay = this.acquired.length + 1L;
		while (!this.retired.isEmpty() && frame - this.retired.get(0).frame() >= delay) {
			this.destroyRetired(this.retired.remove(0));
		}
	}

	private void destroyRetired(final Retired old) {
		for (final long semaphore : old.semaphores()) {
			if (semaphore != 0) {
				this.vk().vkDestroySemaphore(this.device.handle(), semaphore, MemorySegment.NULL);
			}
		}
		this.destroySwapchain(old.swapchain());
	}

	private void destroyViews() {
		for (final long view : this.views) {
			if (view != 0) {
				this.vk().vkDestroyImageView(this.device.handle(), view, MemorySegment.NULL);
			}
		}
		this.views = new long[0];
	}

	private void destroySwapchain(final long handle) {
		if (handle != 0) {
			this.vk().vkDestroySwapchainKHR(this.device.handle(), handle, MemorySegment.NULL);
		}
	}

	/**
	 * Destroy everything, the surface last (vkDestroySurfaceKHR), the device idle already; once.
	 */
	void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		try {
			// the device is idle: the retired and the current go together
			this.retire(this.swapchain, 0);
			this.swapchain = 0;
			for (final Retired old : this.retired) {
				this.destroyRetired(old);
			}
			this.retired.clear();
			for (int i = 0; i < this.acquired.length; i++) {
				if (this.acquired[i] != 0) {
					this.vk().vkDestroySemaphore(this.device.handle(), this.acquired[i], MemorySegment.NULL);
					this.acquired[i] = 0;
				}
			}
		} finally {
			this.device.instance().functions().vkDestroySurfaceKHR(this.device.instance().handle(), this.surface, MemorySegment.NULL);
		}
		LOGGER.debug("Vulkan swapchain closed: {} frames presented, {} not presented, made again {} times", this.presented, this.skipped, this.remakes);
	}

	private VkDeviceFunctions vk() {
		return this.device.functions();
	}

	private static Extent extent(final MemorySegment extent) {
		return new Extent(VkExtent2D.width(extent), VkExtent2D.height(extent));
	}
}
