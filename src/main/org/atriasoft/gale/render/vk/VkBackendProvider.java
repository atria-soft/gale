package org.atriasoft.gale.render.vk;

import java.util.List;

import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.VulkanSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Vulkan backend ({@code -Dgale.backend=vulkan}, RENDER_VULKAN.md section 2): a {@link VkRenderDevice} on an instance and a
 * device of its own, whose render thread is the thread of the window that makes it. Priority 50 until Vulkan becomes the
 * default (R6bis): {@code gl} (100) stays the default. No window shows it by default before R6.7 (the SDL3 window): ask for the
 * headless one, {@code -Dgale.window=headless}, which draws off screen (no swapchain, the window is an image of the device).
 * Debug ({@code -Dgale.debug=true}): the validation layer and its messenger. The device: {@code -Dgale.vk.device}
 * ({@link GpuChoice}). The instance closes with the device.
 */
public final class VkBackendProvider implements RenderBackendProvider {
	/** Its name. */
	public static final String NAME = "vulkan";
	/** Its priority: below gl (100) until R6bis. */
	public static final int PRIORITY = 50;
	private static final Logger LOGGER = LoggerFactory.getLogger(VkBackendProvider.class);

	@Override
	public String name() {
		return VkBackendProvider.NAME;
	}

	@Override
	public int priority() {
		return VkBackendProvider.PRIORITY;
	}

	@Override
	public RenderApi api() {
		return RenderApi.VULKAN;
	}

	/**
	 * The probe of the choice (RENDER_VULKAN.md section 2): an instance of its own without surface extension, the device chosen
	 * with the requirements of section 3 outside any presentation (no surface exists yet), then the instance is destroyed. The
	 * presentation is checked by {@link #create}, whose failure stops the application.
	 * @return the reason (no loader, no device, the requirement that fails with the list of devices), null when a device fits
	 */
	@Override
	public String unavailable() {
		try (VulkanInstance instance = VulkanInstance.create("gale", List.of(), false)) {
			GpuChoice.choose(instance.describeDevices(), System.getProperty(GpuChoice.DEVICE_PROPERTY), false);
			return null;
		} catch (final RenderException e) {
			return e.getMessage();
		}
	}

	@Override
	public RenderDevice create(final WindowBackend window) {
		final RenderSurface surface = window.surface();
		if (!(surface instanceof final VulkanSurface vulkan)) {
			throw new RenderException(VkBackendProvider.NAME, "the window '" + window.name() + "' gives no Vulkan surface (" + surface + ")", "");
		}
		final boolean debug = Boolean.getBoolean(VulkanInstance.DEBUG_PROPERTY);
		final VulkanInstance instance = VulkanInstance.create("gale", vulkan.instanceExtensions(), debug);
		try {
			// R6.7 destroys a VkSurfaceKHR with the instance (vkDestroySurfaceKHR); none of the windows of today makes one
			if (vulkan.createSurface(instance.handle()) != 0L) {
				throw new RenderException(VkBackendProvider.NAME, "the window '" + window.name()
						+ "' gives a VkSurfaceKHR: no swapchain before lot R6.7 of the Vulkan backend (RENDER_VULKAN.md section 9), use -Dgale.window=headless", "");
			}
			final GpuInfo gpu = GpuChoice.choose(instance.describeDevices(), System.getProperty(GpuChoice.DEVICE_PROPERTY), false);
			LOGGER.info("Vulkan on {} ({}), off screen{}", gpu.name(), gpu.type(), debug ? ", validation layer on" : "");
			final VulkanDevice device = new VulkanDevice(instance, gpu, false);
			try {
				final VkRenderDevice render = new VkRenderDevice(device, true);
				final Vector2i size = vulkan.pixelSize();
				if (size.x() > 0 && size.y() > 0) {
					render.setWindowSize(size.x(), size.y());
				}
				return render;
			} catch (final RuntimeException | Error e) {
				device.close();
				throw e;
			}
		} catch (final RuntimeException | Error e) {
			instance.close();
			throw e;
		}
	}
}
