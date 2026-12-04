package org.atriasoft.gale.window;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.etk.math.Vector2i;

/**
 * The surface of a window for Vulkan (RENDER_VULKAN.md section 7): what the instance needs and the surface made from it. No
 * Vulkan type here: the handles are {@link MemorySegment} (dispatchable) and {@code long}. A window that presents nothing (the
 * headless one) gives no extension and no surface: the device draws off screen. {@link #runWithContext} runs the work as it
 * is, there is no context to make current.
 */
public interface VulkanSurface extends RenderSurface {
	/**
	 * The instance extensions the surface needs ({@code VK_KHR_surface} and the platform's).
	 * @return their names, empty when nothing is presented
	 */
	List<String> instanceExtensions();

	/**
	 * The {@code VkSurfaceKHR} of the window, made from the instance (SDL_Vulkan_CreateSurface); the caller destroys it.
	 * @param instance the VkInstance
	 * @return the handle, 0 when the window presents nothing (the device draws off screen)
	 */
	long createSurface(final MemorySegment instance);

	/**
	 * Whether a queue family presents to this window (SDL_Vulkan_GetPresentationSupport).
	 * @param instance the VkInstance
	 * @param physicalDevice the VkPhysicalDevice
	 * @param queueFamily the index of the queue family
	 * @return true when it does; false when nothing is presented
	 */
	boolean presentationSupported(final MemorySegment instance, final MemorySegment physicalDevice, final int queueFamily);

	/**
	 * The size in pixels of what is presented (SDL_GetWindowSizeInPixels), or of the off-screen window.
	 * @return the size, 0 x 0 while the window has none (minimised: nothing is presented then)
	 */
	Vector2i pixelSize();

	/**
	 * Whether the frames wait for the vertical blank ({@link WindowBackend#setVsync}): read by the device at each frame close,
	 * the swapchain made again with another present mode when it changes. Render thread.
	 * @return the setting of the window now
	 */
	boolean vsync();
}
