package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.diag.RenderReport;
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
 * device of its own, whose render thread is the thread of the window that makes it. Priority 200 since R6bis: Vulkan is the
 * default and {@code gl} (100) the automatic fallback. Its default window is {@code sdl} (lot R6.7) when SDL3 is installed: the
 * device presents to it through a swapchain ({@link VkSwapchain}); the headless one, {@code -Dgale.window=headless}, draws off
 * screen (no swapchain, the window is an image of the device). Debug ({@code -Dgale.debug=true}): the validation layer and its messenger. The device: {@code -Dgale.vk.device}
 * ({@link GpuChoice}). The instance closes with the device.
 */
public final class VkBackendProvider implements RenderBackendProvider {
	/** Its name. */
	public static final String NAME = "vulkan";
	/** Its priority: above gl (100) since R6bis (Vulkan by default, OpenGL the fallback). */
	public static final int PRIORITY = 200;
	private static final Logger LOGGER = LoggerFactory.getLogger(VkBackendProvider.class);
	/** The device the last successful probe ({@link #unavailable()}) would take, for {@link #unsuitableByDefault()}. */
	private volatile GpuInfo probed = null;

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

	/** Links the Vulkan functions ({@link VkLinking}): how the vkCmd* ones are depends on the debug mode, as in {@link #create}. */
	@Override
	public void prepare() {
		VkLinking.start(!DebugSetting.enabled());
	}

	/**
	 * The probe of the choice (RENDER_VULKAN.md section 2): an instance of its own without surface extension, the device chosen
	 * with the requirements of section 3 outside any presentation (no surface exists yet), then the instance is destroyed. The
	 * presentation is checked by {@link #create}, whose failure stops the application.
	 * @return the reason (no loader, no device, the requirement that fails with the list of devices), null when a device fits
	 */
	@Override
	public String unavailable() {
		// linked by other threads while the loader and the driver open: the device then waits for less
		this.prepare();
		try (VulkanInstance instance = VulkanInstance.create("gale", List.of(), false)) {
			final GpuInfo gpu = GpuChoice.choose(instance.describeDevices(), System.getProperty(GpuChoice.DEVICE_PROPERTY), false);
			this.probed = gpu;
			return null;
		} catch (final RenderException e) {
			this.probed = null;
			return e.getMessage();
		}
	}

	/**
	 * Whether a device is the processor drawing (R6bis): a CPU type, or a name of Mesa's software rasterizers (llvmpipe, lavapipe) in
	 * its name or its driver's, the rule of {@code RenderReport.software()}.
	 * @param gpu the device
	 * @return true for a software device
	 */
	static boolean isSoftware(final GpuInfo gpu) {
		return RenderReport.isSoftware(gpu.type() == GpuType.CPU ? "CPU" : "", gpu.name(), gpu.driverName());
	}

	/**
	 * The rule of the default (R6bis): never a software Vulkan device when OpenGL could be used. Said of the device the choice would
	 * take (the one the last probe chose, discrete before integrated before virtual before CPU): when it is software, the default
	 * choice takes OpenGL instead, and takes Vulkan only when OpenGL is not there. A device asked for ({@code -Dgale.vk.device}, for
	 * instance {@code cpu}) is wanted: it is accepted, and so is any device with {@code -Dgale.backend=vulkan}.
	 * @param gpu the device the choice would take
	 * @param deviceRequest the value of {@code -Dgale.vk.device}, null or blank when none
	 * @return the reason, null when the device is suitable
	 */
	static String softwareReason(final GpuInfo gpu, final String deviceRequest) {
		if (deviceRequest != null && !deviceRequest.isBlank() || !VkBackendProvider.isSoftware(gpu)) {
			return null;
		}
		return "the Vulkan device it would take is a software one (" + gpu.name() + ", " + gpu.type().propertyName()
				+ "): the processor would draw every frame; ask for it with -Dgale.backend=vulkan (or -D" + GpuChoice.DEVICE_PROPERTY
				+ "=" + gpu.type().propertyName() + ") to run on it";
	}

	/**
	 * The rule of the default when the device is chosen again with the surface of the window ({@link #create}): the probe chose the
	 * device outside any presentation, the creation chooses among those whose queue family presents to the surface. A real GPU that
	 * cannot present to that surface, with a software device that can, would take the software one silently: it is refused here, with
	 * the way out, unless the backend or the device was named (a software device asked for is wanted).
	 * @param probed the device the probe chose, null when there was no probe
	 * @param chosen the device chosen with the surface
	 * @param deviceRequest the value of {@code -Dgale.vk.device}, null or blank when none
	 * @param backendRequest the value of {@code -Dgale.backend}, null or blank when none
	 * @param windowName the name of the window, for the message
	 * @return the reason to stop the start, null when the device may be taken
	 */
	static String presentationReason(final GpuInfo probed, final GpuInfo chosen, final String deviceRequest, final String backendRequest,
			final String windowName) {
		final boolean named = deviceRequest != null && !deviceRequest.isBlank() || backendRequest != null && !backendRequest.isBlank();
		if (named || probed == null || VkBackendProvider.isSoftware(probed) || !VkBackendProvider.isSoftware(chosen)) {
			return null;
		}
		return "the Vulkan device probed (" + probed.name() + ") cannot present to the window '" + windowName + "' and the one that can is a software one ("
				+ chosen.name() + ", " + chosen.type().propertyName() + "): the processor would draw every frame; use -D" + Backends.BACKEND_PROPERTY
				+ "=gl to run OpenGL, or -D" + Backends.BACKEND_PROPERTY + "=vulkan (or -D" + GpuChoice.DEVICE_PROPERTY + "=" + chosen.type().propertyName()
				+ ") to run on the software device";
	}

	@Override
	public String unsuitableByDefault() {
		final GpuInfo gpu = this.probed;
		return gpu == null ? null : VkBackendProvider.softwareReason(gpu, System.getProperty(GpuChoice.DEVICE_PROPERTY));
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
			final String software = VkBackendProvider.presentationReason(this.probed, gpu, System.getProperty(GpuChoice.DEVICE_PROPERTY),
					System.getProperty(Backends.BACKEND_PROPERTY), window.name());
			if (software != null) {
				throw new RenderException(VkBackendProvider.NAME, software, "");
			}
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
