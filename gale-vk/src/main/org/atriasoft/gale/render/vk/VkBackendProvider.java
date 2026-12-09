package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.render.DebugSetting;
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
 * default (R6bis): {@code gl} (100) stays the default. Its default window is {@code sdl} (lot R6.7) when SDL3 is installed: the
 * device presents to it through a swapchain ({@link VkSwapchain}); the headless one, {@code -Dgale.window=headless}, draws off
 * screen (no swapchain, the window is an image of the device). Debug ({@code -Dgale.debug=true}): the validation layer and its messenger. The device: {@code -Dgale.vk.device}
 * ({@link GpuChoice}). The instance closes with the device.
 */
public final class VkBackendProvider implements RenderBackendProvider {
	/** Its name. */
	public static final String NAME = "vulkan";
	/** Its priority: below gl (100) until R6bis. */
	public static final int PRIORITY = 50;
	private static final Logger LOGGER = LoggerFactory.getLogger(VkBackendProvider.class);

	/**
	 * What the start-up line says of the validation layer: only what the instance really did.
	 * @param requested whether the debug mode asked for the layer ({@code -Dgale.debug=true})
	 * @param enabled whether the instance enabled it (it is not when it is not installed)
	 * @return the text to append to the line: empty when not requested
	 */
	static String validationNote(final boolean requested, final boolean enabled) {
		if (!requested) {
			return "";
		}
		return enabled ? ", validation layer on" : ", validation layer requested but not installed";
	}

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

	/**
	 * The device of a window: an instance with the extensions the window asks, its surface (none off screen), the device chosen
	 * among those whose queue family presents to it, then a {@link VkRenderDevice} that owns the instance, and the surface from
	 * {@link VkRenderDevice#presentTo} (lot R6.7). A failure destroys what was made: the surface (vkDestroySurfaceKHR) before the
	 * instance.
	 */
	@Override
	public RenderDevice create(final WindowBackend window) {
		final RenderSurface surface = window.surface();
		if (!(surface instanceof final VulkanSurface vulkan)) {
			throw new RenderException(VkBackendProvider.NAME, "the window '" + window.name() + "' gives no Vulkan surface (" + surface + ")", "");
		}
		final boolean debug = DebugSetting.enabled();
		final VulkanInstance instance = VulkanInstance.create("gale", vulkan.instanceExtensions(), debug);
		// the surface while this method owns it
		long owned = 0L;
		final VkRenderDevice render;
		try {
			owned = vulkan.createSurface(instance.handle());
			final boolean presents = owned != 0L;
			final GpuInfo gpu = GpuChoice.choose(instance.describeDevices(owned), System.getProperty(GpuChoice.DEVICE_PROPERTY), presents);
			LOGGER.info("Vulkan on {} ({}), {}{}", gpu.name(), gpu.type(), presents ? "presenting to the window '" + window.name() + "'" : "off screen",
					VkBackendProvider.validationNote(debug, instance.layers().contains(VulkanInstance.VALIDATION_LAYER)));
			final VulkanDevice device = new VulkanDevice(instance, gpu, presents);
			try {
				render = new VkRenderDevice(device, true);
			} catch (final RuntimeException | Error e) {
				device.close();
				throw e;
			}
		} catch (final RuntimeException | Error e) {
			if (owned != 0L) {
				instance.functions().vkDestroySurfaceKHR(instance.handle(), owned, MemorySegment.NULL);
			}
			instance.close();
			throw e;
		}
		// the device owns the instance now, and the surface from presentTo (even when it fails): its close destroys them
		try {
			if (owned != 0L) {
				render.presentTo(vulkan, owned);
			}
			final Vector2i size = vulkan.pixelSize();
			if (size.x() > 0 && size.y() > 0) {
				render.setWindowSize(size.x(), size.y());
			}
			return render;
		} catch (final RuntimeException | Error e) {
			render.close();
			throw e;
		}
	}
}
