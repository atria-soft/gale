package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The decisions of the swapchain (RENDER_VULKAN.md section 5, lot R6.7), without Vulkan: the surface format, the present mode
 * for the vertical sync (decision V11), the number of images, the extent, the composite alpha, and what an acquisition or a
 * presentation that answers {@code VK_SUBOPTIMAL_KHR} or {@code VK_ERROR_OUT_OF_DATE_KHR} leads to. Pure, tested alone.
 */
final class SwapchainRules {
	/** The value of {@code currentExtent} that lets the swapchain decide the size of the surface (Wayland, headless). */
	static final int UNDEFINED_EXTENT = 0xFFFFFFFF;
	/** The frames between two remakes that answer {@code VK_SUBOPTIMAL_KHR} alone (the surface unchanged): about 2 s at 60 Hz. */
	static final long SUBOPTIMAL_RETRY_FRAMES = 120;

	/**
	 * A width and a height in pixels.
	 * @param width the width
	 * @param height the height
	 */
	record Extent(int width, int height) {
		/**
		 * Whether nothing can be presented at this size (a minimised window).
		 * @return true when a side is 0
		 */
		boolean isEmpty() {
			return this.width <= 0 || this.height <= 0;
		}
	}

	/**
	 * A format and a colour space a surface offers.
	 * @param format the VkFormat
	 * @param colorSpace the VkColorSpaceKHR
	 */
	record SurfaceFormat(int format, int colorSpace) {
	}

	/** What follows an acquisition. */
	enum Acquired {
		/** The image is acquired: drawn and presented. */
		PRESENT,
		/** The image is acquired, the swapchain no longer matches the surface exactly: presented, then made again. */
		PRESENT_THEN_REMAKE,
		/** No image, the swapchain is out of date: made again, then a new acquisition. */
		REMAKE_AND_RETRY,
		/** No image in time: nothing is presented for this frame (the frame is submitted all the same). */
		SKIP,
		/** An error: thrown. */
		FAIL
	}

	/** What follows a presentation. */
	enum Presented {
		/** Presented. */
		DONE,
		/** Presented, but the swapchain no longer matches the surface exactly: made again when {@link #suboptimalDue} says so. */
		SUBOPTIMAL,
		/** Not presented, the swapchain is out of date: made again at the next frame close, always. */
		OUT_OF_DATE,
		/** An error: thrown. */
		FAIL
	}

	private SwapchainRules() {
	}

	/**
	 * The format of the swapchain: {@code B8G8R8A8_UNORM} in the sRGB non-linear colour space, the format of the window of the
	 * device (no sRGB conversion, as OpenGL), so that its colour resolves into the image as it is.
	 * @param offered the formats the surface offers
	 * @return the format, null when the surface does not offer it (a single {@code VK_FORMAT_UNDEFINED} means any format)
	 */
	static SurfaceFormat format(final List<SurfaceFormat> offered) {
		if (offered.size() == 1 && offered.get(0).format() == Vk.VK_FORMAT_UNDEFINED) {
			return new SurfaceFormat(Vk.VK_FORMAT_B8G8R8A8_UNORM, Vk.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR);
		}
		for (final SurfaceFormat format : offered) {
			if (format.format() == Vk.VK_FORMAT_B8G8R8A8_UNORM && format.colorSpace() == Vk.VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
				return format;
			}
		}
		return null;
	}

	/**
	 * The present mode (decision V11): with the vertical sync {@code FIFO} (always offered); without it {@code MAILBOX} (no
	 * tearing, no wait), else {@code IMMEDIATE}, else {@code FIFO}.
	 * @param vsync whether the frames wait for the vertical blank
	 * @param offered the present modes the surface offers
	 * @return the VkPresentModeKHR
	 */
	static int presentMode(final boolean vsync, final List<Integer> offered) {
		if (vsync) {
			return Vk.VK_PRESENT_MODE_FIFO_KHR;
		}
		if (offered.contains(Vk.VK_PRESENT_MODE_MAILBOX_KHR)) {
			return Vk.VK_PRESENT_MODE_MAILBOX_KHR;
		}
		if (offered.contains(Vk.VK_PRESENT_MODE_IMMEDIATE_KHR)) {
			return Vk.VK_PRESENT_MODE_IMMEDIATE_KHR;
		}
		return Vk.VK_PRESENT_MODE_FIFO_KHR;
	}

	/**
	 * The number of images: one more than the minimum (the frame drawn while another waits to be shown), within the maximum.
	 * @param minImageCount the minimum of the surface
	 * @param maxImageCount the maximum of the surface, 0 when there is none
	 * @return the count asked
	 */
	static int imageCount(final int minImageCount, final int maxImageCount) {
		final int wanted = Math.max(1, minImageCount) + 1;
		if (maxImageCount > 0 && Integer.compareUnsigned(wanted, maxImageCount) > 0) {
			return maxImageCount;
		}
		return wanted;
	}

	/**
	 * The extent of the swapchain: the current extent of the surface when it has one, else the size of the window of the device
	 * within the bounds of the surface.
	 * @param current the current extent of the surface, {@link #UNDEFINED_EXTENT} on both sides when the swapchain decides
	 * @param min the smallest extent
	 * @param max the largest extent
	 * @param window the size of the window of the device
	 * @return the extent, empty when nothing can be presented (a surface or a window of size 0: minimised)
	 */
	static Extent extent(final Extent current, final Extent min, final Extent max, final Extent window) {
		if (current.width() != SwapchainRules.UNDEFINED_EXTENT || current.height() != SwapchainRules.UNDEFINED_EXTENT) {
			return current;
		}
		if (window.isEmpty()) {
			return new Extent(0, 0);
		}
		return new Extent(SwapchainRules.clamp(window.width(), min.width(), max.width()), SwapchainRules.clamp(window.height(), min.height(), max.height()));
	}

	private static int clamp(final int value, final int min, final int max) {
		return Math.max(min, Math.min(max, value));
	}

	/**
	 * The composite alpha: opaque when offered (the window is shown opaque, whatever alpha its image holds), else inherited from
	 * the window system, else the first offered.
	 * @param supported the VkCompositeAlphaFlagsKHR of the surface
	 * @return the VkCompositeAlphaFlagBitsKHR
	 */
	static int compositeAlpha(final int supported) {
		if ((supported & Vk.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR) != 0) {
			return Vk.VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
		}
		if ((supported & Vk.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR) != 0) {
			return Vk.VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;
		}
		return Integer.lowestOneBit(supported);
	}

	/**
	 * Whether the swapchain must be made before the next acquisition.
	 * @param made whether one exists
	 * @param stale whether it was marked out of date (a resize, an answer of the presentation engine)
	 * @param madeVsync the vertical sync it was made with
	 * @param vsync the vertical sync of the window now
	 * @param madeExtent the extent it was made with
	 * @param extent the extent it should have now
	 * @return true when it is made (again)
	 */
	static boolean mustRemake(final boolean made, final boolean stale, final boolean madeVsync, final boolean vsync, final Extent madeExtent, final Extent extent) {
		return !made || stale || madeVsync != vsync || !madeExtent.equals(extent);
	}

	/**
	 * Whether a swapchain that answered {@code VK_SUBOPTIMAL_KHR} is made again now. The answer can come again after each remake
	 * (a window system that wants another transform or size it does not report, a rotated display): remaking at each frame costs a
	 * vkQueueWaitIdle each time. It is made again when the surface changed since (its current extent or its transform), else at
	 * most once per {@link #SUBOPTIMAL_RETRY_FRAMES} frames. {@code VK_ERROR_OUT_OF_DATE_KHR} is not concerned: always made again.
	 * @param surfaceChanged whether the current extent or the transform of the surface differs from the ones of the swapchain
	 * @param framesSinceMade the frames closed since the swapchain was made
	 * @return true when it is made again now
	 */
	static boolean suboptimalDue(final boolean surfaceChanged, final long framesSinceMade) {
		return surfaceChanged || framesSinceMade >= SwapchainRules.SUBOPTIMAL_RETRY_FRAMES;
	}

	/**
	 * What follows {@code vkAcquireNextImageKHR}.
	 * @param result its VkResult
	 * @return the decision
	 */
	static Acquired afterAcquire(final int result) {
		return switch (result) {
			case Vk.VK_SUCCESS -> Acquired.PRESENT;
			case Vk.VK_SUBOPTIMAL_KHR -> Acquired.PRESENT_THEN_REMAKE;
			case Vk.VK_ERROR_OUT_OF_DATE_KHR -> Acquired.REMAKE_AND_RETRY;
			case Vk.VK_TIMEOUT, Vk.VK_NOT_READY -> Acquired.SKIP;
			default -> Acquired.FAIL;
		};
	}

	/**
	 * What follows {@code vkQueuePresentKHR}.
	 * @param result its VkResult
	 * @return the decision
	 */
	static Presented afterPresent(final int result) {
		return switch (result) {
			case Vk.VK_SUCCESS -> Presented.DONE;
			case Vk.VK_SUBOPTIMAL_KHR -> Presented.SUBOPTIMAL;
			case Vk.VK_ERROR_OUT_OF_DATE_KHR -> Presented.OUT_OF_DATE;
			default -> Presented.FAIL;
		};
	}

	/**
	 * The names of present modes, for the log.
	 * @param modes the VkPresentModeKHR
	 * @return their names
	 */
	static List<String> modeNames(final List<Integer> modes) {
		final List<String> names = new ArrayList<>();
		for (final int mode : modes) {
			names.add(SwapchainRules.modeName(mode));
		}
		return names;
	}

	/**
	 * The name of a present mode.
	 * @param mode the VkPresentModeKHR
	 * @return {@code FIFO}, {@code MAILBOX}, ...
	 */
	static String modeName(final int mode) {
		return switch (mode) {
			case Vk.VK_PRESENT_MODE_IMMEDIATE_KHR -> "IMMEDIATE";
			case Vk.VK_PRESENT_MODE_MAILBOX_KHR -> "MAILBOX";
			case Vk.VK_PRESENT_MODE_FIFO_KHR -> "FIFO";
			case Vk.VK_PRESENT_MODE_FIFO_RELAXED_KHR -> "FIFO_RELAXED";
			default -> "mode " + mode;
		};
	}
}
