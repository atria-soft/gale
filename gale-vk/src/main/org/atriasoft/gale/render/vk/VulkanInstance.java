package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkApplicationInfo;
import org.atriasoft.gale.render.vk.ffi.VkExtensionProperties;
import org.atriasoft.gale.render.vk.ffi.VkFormatProperties;
import org.atriasoft.gale.render.vk.ffi.VkFormatProperties2;
import org.atriasoft.gale.render.vk.ffi.VkGlobalFunctions;
import org.atriasoft.gale.render.vk.ffi.VkInstanceCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkInstanceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkLayerProperties;
import org.atriasoft.gale.render.vk.ffi.VkMemoryHeap;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceExtendedDynamicStateFeaturesEXT;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceFeatures;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceFeatures2;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceLimits;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties2;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceProperties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceProperties2;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceVulkan12Features;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceVulkan12Properties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceVulkan13Features;
import org.atriasoft.gale.render.vk.ffi.VkQueueFamilyProperties;
import org.atriasoft.gale.render.vk.ffi.VkQueueFamilyProperties2;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A Vulkan instance (RENDER_VULKAN.md section 3.1): the loader opened by FFM, API 1.3, the extensions of the surface,
 * {@code VK_EXT_debug_utils} when the loader offers it; under {@code -Dgale.debug=true} the validation layer and a debug
 * messenger. It describes its physical devices ({@link #describeDevices()}) for {@link GpuChoice}.
 * <p>
 * The synchronization validation is not set here: the layer reads it from its settings
 * ({@code VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true}, or a {@code vk_layer_settings.txt}), which the checks set.
 */
public final class VulkanInstance implements AutoCloseable {
	/** The system property of the debug mode, neutral between the backends (RENDER_VULKAN.md V7). */
	public static final String DEBUG_PROPERTY = DebugSetting.PROPERTY;
	/** The validation layer. */
	public static final String VALIDATION_LAYER = "VK_LAYER_KHRONOS_validation";
	private static final Logger LOGGER = LoggerFactory.getLogger(VulkanInstance.class);
	private static final String LABEL = "vulkan";

	private final Arena arena;
	private final VkGlobalFunctions global;
	private final MemorySegment instance;
	private final VkInstanceFunctions functions;
	private final VkDebugMessenger messenger;
	private final long messengerHandle;
	private final int loaderVersion;
	private final Set<String> extensions;
	private final Set<String> offeredExtensions;
	private final Set<String> layers;
	private final LiveObjects devices = new LiveObjects();
	private boolean closed;

	private VulkanInstance(final Arena arena, final VkGlobalFunctions global, final MemorySegment instance, final VkDebugMessenger messenger,
			final int loaderVersion, final Set<String> extensions, final Set<String> offeredExtensions, final Set<String> layers,
			final boolean failAtMessenger) {
		this.arena = arena;
		this.global = global;
		this.instance = instance;
		this.functions = new VkInstanceFunctions(global, instance);
		this.messenger = messenger;
		this.loaderVersion = loaderVersion;
		this.extensions = Set.copyOf(extensions);
		this.offeredExtensions = Set.copyOf(offeredExtensions);
		this.layers = Set.copyOf(layers);
		long handle = 0;
		if (failAtMessenger) {
			throw new RenderException(VulkanInstance.LABEL, "failure on purpose when the messenger is made (check of the cleanup)", "");
		}
		if (messenger != null) {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment out = call.allocate(ValueLayout.JAVA_LONG);
				VkErrors.check(this.functions.vkCreateDebugUtilsMessengerEXT(instance, messenger.createInfo(call), MemorySegment.NULL, out), VulkanInstance.LABEL,
						"vkCreateDebugUtilsMessengerEXT");
				handle = out.get(ValueLayout.JAVA_LONG, 0);
			}
		}
		this.messengerHandle = handle;
	}

	/**
	 * Create an instance.
	 * @param applicationName name given to the drivers
	 * @param surfaceExtensions instance extensions the surface needs (VK_KHR_surface and the platform's), empty when nothing is
	 *        presented
	 * @param debug whether the validation layer and the messenger are wanted ({@code -Dgale.debug=true})
	 * @return the instance
	 * @throws RenderException without a loader, below Vulkan 1.3, without a surface extension, or when vkCreateInstance fails
	 */
	public static VulkanInstance create(final String applicationName, final List<String> surfaceExtensions, final boolean debug) {
		return VulkanInstance.create(applicationName, surfaceExtensions, debug, false);
	}

	/**
	 * Same, failing on purpose when the messenger is made (after vkCreateInstance), for the check of the cleanup
	 * (VkDeviceSmoke).
	 * @param applicationName name given to the drivers
	 * @param surfaceExtensions instance extensions the surface needs
	 * @param debug whether the validation layer and the messenger are wanted
	 * @param failAtMessenger whether to throw a {@link RenderException} once vkCreateInstance succeeded
	 * @return the instance
	 */
	static VulkanInstance create(final String applicationName, final List<String> surfaceExtensions, final boolean debug, final boolean failAtMessenger) {
		final Arena arena = Arena.ofShared();
		try {
			final VkGlobalFunctions global = VulkanLoader.load();
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment versionOut = call.allocate(ValueLayout.JAVA_INT);
				VkErrors.check(global.vkEnumerateInstanceVersion(versionOut), VulkanInstance.LABEL, "vkEnumerateInstanceVersion");
				final int loaderVersion = versionOut.get(ValueLayout.JAVA_INT, 0);
				if (Integer.compareUnsigned(loaderVersion, Vk.API_VERSION_1_3) < 0) {
					throw new RenderException(VulkanInstance.LABEL, "the Vulkan loader is " + Vk.versionText(loaderVersion) + ", gale needs 1.3", "");
				}
				final Set<String> available = VulkanInstance.instanceExtensions(global, call);
				final Set<String> extensions = new LinkedHashSet<>();
				for (final String needed : surfaceExtensions) {
					if (!available.contains(needed)) {
						throw new RenderException(VulkanInstance.LABEL, "the instance extension " + needed + " the window needs is not offered", "");
					}
					extensions.add(needed);
				}
				final boolean debugUtils = available.contains(Vk.VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
				if (debugUtils) {
					extensions.add(Vk.VK_EXT_DEBUG_UTILS_EXTENSION_NAME);
				}
				final boolean portability = available.contains(Vk.VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
				if (portability) {
					extensions.add(Vk.VK_KHR_PORTABILITY_ENUMERATION_EXTENSION_NAME);
				}
				final Set<String> layers = new LinkedHashSet<>();
				if (debug) {
					if (VulkanInstance.instanceLayers(global, call).contains(VulkanInstance.VALIDATION_LAYER)) {
						layers.add(VulkanInstance.VALIDATION_LAYER);
					} else {
						VulkanInstance.LOGGER.warn("{} is not installed (package vulkan-validation-layers): Vulkan runs without validation", VulkanInstance.VALIDATION_LAYER);
					}
				}
				final VkDebugMessenger messenger = debug && debugUtils ? new VkDebugMessenger(arena) : null;
				final MemorySegment application = VkApplicationInfo.allocate(call);
				VkApplicationInfo.pApplicationName(application, call.allocateFrom(applicationName));
				VkApplicationInfo.pEngineName(application, call.allocateFrom("gale"));
				VkApplicationInfo.apiVersion(application, Vk.API_VERSION_1_3);
				final MemorySegment info = VkInstanceCreateInfo.allocate(call);
				VkInstanceCreateInfo.flags(info, portability ? Vk.VK_INSTANCE_CREATE_ENUMERATE_PORTABILITY_BIT_KHR : 0);
				VkInstanceCreateInfo.pApplicationInfo(info, application);
				VkInstanceCreateInfo.enabledExtensionCount(info, extensions.size());
				VkInstanceCreateInfo.ppEnabledExtensionNames(info, VulkanInstance.strings(call, extensions));
				VkInstanceCreateInfo.enabledLayerCount(info, layers.size());
				VkInstanceCreateInfo.ppEnabledLayerNames(info, VulkanInstance.strings(call, layers));
				if (messenger != null) {
					Vk.chain(info, messenger.createInfo(call));
				}
				final MemorySegment instanceOut = call.allocate(ValueLayout.ADDRESS);
				final int result = global.vkCreateInstance(info, MemorySegment.NULL, instanceOut);
				if (result == Vk.VK_ERROR_INCOMPATIBLE_DRIVER) {
					throw new RenderException(VulkanInstance.LABEL, "no Vulkan 1.3 driver (vkCreateInstance: VK_ERROR_INCOMPATIBLE_DRIVER)", "");
				}
				VkErrors.check(result, VulkanInstance.LABEL, "vkCreateInstance");
				final MemorySegment instance = instanceOut.get(ValueLayout.ADDRESS, 0);
				try {
					return new VulkanInstance(arena, global, instance, messenger, loaderVersion, extensions, available, layers, failAtMessenger);
				} catch (final RuntimeException | Error e) {
					// The instance exists but nothing owns it: destroy it before the arena (and its messenger stub) goes.
					try {
						new VkInstanceFunctions(global, instance).vkDestroyInstance(instance, MemorySegment.NULL);
					} catch (final RuntimeException | Error cleanup) {
						e.addSuppressed(cleanup);
					}
					throw e;
				}
			}
		} catch (final RuntimeException | Error e) {
			arena.close();
			throw e;
		}
	}

	private static MemorySegment strings(final Arena call, final Set<String> values) {
		final MemorySegment array = call.allocate(ValueLayout.ADDRESS, Math.max(1, values.size()));
		int i = 0;
		for (final String value : values) {
			array.setAtIndex(ValueLayout.ADDRESS, i++, call.allocateFrom(value));
		}
		return array;
	}

	private static Set<String> instanceExtensions(final VkGlobalFunctions global, final Arena call) {
		final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
		VkErrors.check(global.vkEnumerateInstanceExtensionProperties(MemorySegment.NULL, count, MemorySegment.NULL), VulkanInstance.LABEL,
				"vkEnumerateInstanceExtensionProperties");
		final MemorySegment array = VkExtensionProperties.allocateArray(call, count.get(ValueLayout.JAVA_INT, 0));
		VulkanInstance.checkEnumeration(global.vkEnumerateInstanceExtensionProperties(MemorySegment.NULL, count, array), "vkEnumerateInstanceExtensionProperties");
		final Set<String> names = new LinkedHashSet<>();
		for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
			names.add(VkExtensionProperties.extensionName(VkExtensionProperties.at(array, i)));
		}
		return names;
	}

	private static Set<String> instanceLayers(final VkGlobalFunctions global, final Arena call) {
		final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
		VkErrors.check(global.vkEnumerateInstanceLayerProperties(count, MemorySegment.NULL), VulkanInstance.LABEL, "vkEnumerateInstanceLayerProperties");
		final MemorySegment array = VkLayerProperties.allocateArray(call, count.get(ValueLayout.JAVA_INT, 0));
		VulkanInstance.checkEnumeration(global.vkEnumerateInstanceLayerProperties(count, array), "vkEnumerateInstanceLayerProperties");
		final Set<String> names = new LinkedHashSet<>();
		for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
			names.add(VkLayerProperties.layerName(VkLayerProperties.at(array, i)));
		}
		return names;
	}

	/** An enumeration may answer VK_INCOMPLETE when the list grew between the two calls: what fitted is kept. */
	private static void checkEnumeration(final int result, final String call) {
		if (result != Vk.VK_INCOMPLETE) {
			VkErrors.check(result, VulkanInstance.LABEL, call);
		}
	}

	/**
	 * The physical devices.
	 * @return their handles, in the order of vkEnumeratePhysicalDevices
	 */
	public List<MemorySegment> physicalDevices() {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
			VkErrors.check(this.functions.vkEnumeratePhysicalDevices(this.instance, count, MemorySegment.NULL), VulkanInstance.LABEL, "vkEnumeratePhysicalDevices");
			final MemorySegment array = call.allocate(ValueLayout.ADDRESS, Math.max(1, count.get(ValueLayout.JAVA_INT, 0)));
			VulkanInstance.checkEnumeration(this.functions.vkEnumeratePhysicalDevices(this.instance, count, array), "vkEnumeratePhysicalDevices");
			final List<MemorySegment> devices = new ArrayList<>();
			for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
				devices.add(array.getAtIndex(ValueLayout.ADDRESS, i));
			}
			return devices;
		}
	}

	/**
	 * Describe every physical device, without a surface: no queue family presents.
	 * @return the descriptions, by index
	 */
	public List<GpuInfo> describeDevices() {
		return this.describeDevices(0);
	}

	/**
	 * Describe every physical device, the queue families that present to a surface marked
	 * ({@code vkGetPhysicalDeviceSurfaceSupportKHR}, lot R6.7).
	 * @param surface the VkSurfaceKHR, 0 for none (no family presents)
	 * @return the descriptions, by index
	 */
	public List<GpuInfo> describeDevices(final long surface) {
		final List<MemorySegment> devices = this.physicalDevices();
		final List<GpuInfo> out = new ArrayList<>();
		for (int i = 0; i < devices.size(); i++) {
			out.add(this.describe(i, devices.get(i), surface));
		}
		return out;
	}

	/** Whether a queue family presents to a surface; false when the query fails (the device is then refused with its reason). */
	private boolean presents(final MemorySegment device, final int family, final long surface, final Arena call) {
		if (surface == 0) {
			return false;
		}
		final MemorySegment supported = call.allocate(ValueLayout.JAVA_INT);
		final int result = this.functions.vkGetPhysicalDeviceSurfaceSupportKHR(device, family, surface, supported);
		return result == Vk.VK_SUCCESS && supported.get(ValueLayout.JAVA_INT, 0) == Vk.VK_TRUE;
	}

	private GpuInfo describe(final int index, final MemorySegment device, final long surface) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment properties2 = VkPhysicalDeviceProperties2.allocate(call);
			final MemorySegment vulkan12 = VkPhysicalDeviceVulkan12Properties.allocate(call);
			this.functions.vkGetPhysicalDeviceProperties2(device, properties2);
			final MemorySegment properties = VkPhysicalDeviceProperties2.properties(properties2);
			final int apiVersion = VkPhysicalDeviceProperties.apiVersion(properties);
			final boolean has12 = Integer.compareUnsigned(apiVersion, Vk.makeApiVersion(0, 1, 2, 0)) >= 0;
			final boolean has13 = Integer.compareUnsigned(apiVersion, Vk.API_VERSION_1_3) >= 0;
			if (has12) {
				// The structures of a version the device does not have are not chained (nothing to fill, a layer may complain).
				Vk.chain(properties2, vulkan12);
				this.functions.vkGetPhysicalDeviceProperties2(device, properties2);
			}
			final MemorySegment limits = VkPhysicalDeviceProperties.limits(properties);

			final MemorySegment features2 = VkPhysicalDeviceFeatures2.allocate(call);
			final MemorySegment features12 = VkPhysicalDeviceVulkan12Features.allocate(call);
			final MemorySegment features13 = VkPhysicalDeviceVulkan13Features.allocate(call);
			final Set<String> deviceExtensions = this.deviceExtensions(device, call);
			// Only when the device offers the extension: the structure of an extension it lacks is not chained.
			final MemorySegment featuresEds = VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.allocate(call);
			final boolean hasEds = deviceExtensions.contains(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME);
			final List<MemorySegment> chained = new ArrayList<>();
			if (has12) {
				chained.add(features12);
			}
			if (has13) {
				chained.add(features13);
			}
			if (hasEds) {
				chained.add(featuresEds);
			}
			Vk.chain(features2, chained.toArray(new MemorySegment[0]));
			this.functions.vkGetPhysicalDeviceFeatures2(device, features2);
			final MemorySegment features = VkPhysicalDeviceFeatures2.features(features2);
			final Set<GpuFeature> found = EnumSet.noneOf(GpuFeature.class);
			VulkanInstance.feature(found, GpuFeature.DYNAMIC_RENDERING, VkPhysicalDeviceVulkan13Features.dynamicRendering(features13));
			VulkanInstance.feature(found, GpuFeature.SYNCHRONIZATION2, VkPhysicalDeviceVulkan13Features.synchronization2(features13));
			VulkanInstance.feature(found, GpuFeature.TIMELINE_SEMAPHORE, VkPhysicalDeviceVulkan12Features.timelineSemaphore(features12));
			VulkanInstance.feature(found, GpuFeature.SAMPLED_IMAGE_ARRAY_DYNAMIC_INDEXING, VkPhysicalDeviceFeatures.shaderSampledImageArrayDynamicIndexing(features));
			VulkanInstance.feature(found, GpuFeature.FILL_MODE_NON_SOLID, VkPhysicalDeviceFeatures.fillModeNonSolid(features));
			VulkanInstance.feature(found, GpuFeature.WIDE_LINES, VkPhysicalDeviceFeatures.wideLines(features));
			VulkanInstance.feature(found, GpuFeature.DEPTH_BIAS_CLAMP, VkPhysicalDeviceFeatures.depthBiasClamp(features));
			VulkanInstance.feature(found, GpuFeature.SAMPLER_ANISOTROPY, VkPhysicalDeviceFeatures.samplerAnisotropy(features));
			if (hasEds) {
				VulkanInstance.feature(found, GpuFeature.EXTENDED_DYNAMIC_STATE, VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.extendedDynamicState(featuresEds));
			}

			final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
			this.functions.vkGetPhysicalDeviceQueueFamilyProperties2(device, count, MemorySegment.NULL);
			final MemorySegment families = VkQueueFamilyProperties2.allocateArray(call, count.get(ValueLayout.JAVA_INT, 0));
			this.functions.vkGetPhysicalDeviceQueueFamilyProperties2(device, count, families);
			final List<QueueFamily> queueFamilies = new ArrayList<>();
			for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
				final MemorySegment family = VkQueueFamilyProperties2.queueFamilyProperties(VkQueueFamilyProperties2.at(families, i));
				queueFamilies.add(new QueueFamily(VkQueueFamilyProperties.queueFlags(family), VkQueueFamilyProperties.queueCount(family),
						this.presents(device, i, surface, call)));
			}

			final MemorySegment memory2 = VkPhysicalDeviceMemoryProperties2.allocate(call);
			this.functions.vkGetPhysicalDeviceMemoryProperties2(device, memory2);
			final MemorySegment memory = VkPhysicalDeviceMemoryProperties2.memoryProperties(memory2);
			long deviceLocal = 0;
			for (int i = 0; i < VkPhysicalDeviceMemoryProperties.memoryHeapCount(memory); i++) {
				final MemorySegment heap = VkPhysicalDeviceMemoryProperties.memoryHeaps(memory, i);
				if ((VkMemoryHeap.flags(heap) & Vk.VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) != 0) {
					deviceLocal = Math.max(deviceLocal, VkMemoryHeap.size(heap));
				}
			}

			final Set<GpuFormat> formats = EnumSet.noneOf(GpuFormat.class);
			final int color = Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | Vk.VK_FORMAT_FEATURE_BLIT_SRC_BIT
					| Vk.VK_FORMAT_FEATURE_BLIT_DST_BIT;
			final int depth = Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT;
			this.format(formats, GpuFormat.RGBA8, device, Vk.VK_FORMAT_R8G8B8A8_UNORM, color, call);
			this.format(formats, GpuFormat.BGRA8, device, Vk.VK_FORMAT_B8G8R8A8_UNORM, color, call);
			this.format(formats, GpuFormat.D24, device, Vk.VK_FORMAT_X8_D24_UNORM_PACK32, depth, call);
			this.format(formats, GpuFormat.D32F, device, Vk.VK_FORMAT_D32_SFLOAT, depth, call);

			final GpuLimits gpuLimits = new GpuLimits(VkPhysicalDeviceLimits.maxImageDimension2D(limits), VkPhysicalDeviceLimits.maxPushConstantsSize(limits),
					VkPhysicalDeviceLimits.maxBoundDescriptorSets(limits), VkPhysicalDeviceLimits.maxPerStageDescriptorSamplers(limits),
					VkPhysicalDeviceLimits.maxPerStageDescriptorSampledImages(limits), VkPhysicalDeviceLimits.maxDescriptorSetUniformBuffersDynamic(limits),
					Integer.toUnsignedLong(VkPhysicalDeviceLimits.maxUniformBufferRange(limits)), VkPhysicalDeviceLimits.minUniformBufferOffsetAlignment(limits),
					VkPhysicalDeviceLimits.maxVertexOutputComponents(limits), VkPhysicalDeviceLimits.maxSamplerAnisotropy(limits),
					VkPhysicalDeviceLimits.framebufferColorSampleCounts(limits), VkPhysicalDeviceLimits.framebufferDepthSampleCounts(limits),
					VkPhysicalDeviceVulkan12Properties.supportedDepthResolveModes(vulkan12),
					Integer.toUnsignedLong(VkPhysicalDeviceLimits.maxMemoryAllocationCount(limits)));
			return new GpuInfo(index, VkPhysicalDeviceProperties.deviceName(properties), GpuType.of(VkPhysicalDeviceProperties.deviceType(properties)),
					VkPhysicalDeviceProperties.apiVersion(properties), VkPhysicalDeviceProperties.driverVersion(properties),
					VkPhysicalDeviceVulkan12Properties.driverName(vulkan12), VkPhysicalDeviceVulkan12Properties.driverInfo(vulkan12), deviceExtensions,
					found, queueFamilies, formats, gpuLimits, deviceLocal);
		}
	}

	private static void feature(final Set<GpuFeature> found, final GpuFeature feature, final int value) {
		if (value != Vk.VK_FALSE) {
			found.add(feature);
		}
	}

	private void format(final Set<GpuFormat> formats, final GpuFormat format, final MemorySegment device, final int vkFormat, final int needed, final Arena call) {
		final MemorySegment properties2 = VkFormatProperties2.allocate(call);
		this.functions.vkGetPhysicalDeviceFormatProperties2(device, vkFormat, properties2);
		final int optimal = VkFormatProperties.optimalTilingFeatures(VkFormatProperties2.formatProperties(properties2));
		if ((optimal & needed) == needed) {
			formats.add(format);
		}
	}

	/**
	 * The extensions of a physical device.
	 * @param device the physical device
	 * @param call where the temporary structures go
	 * @return their names
	 */
	Set<String> deviceExtensions(final MemorySegment device, final Arena call) {
		final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
		VkErrors.check(this.functions.vkEnumerateDeviceExtensionProperties(device, MemorySegment.NULL, count, MemorySegment.NULL), VulkanInstance.LABEL,
				"vkEnumerateDeviceExtensionProperties");
		final MemorySegment array = VkExtensionProperties.allocateArray(call, count.get(ValueLayout.JAVA_INT, 0));
		VulkanInstance.checkEnumeration(this.functions.vkEnumerateDeviceExtensionProperties(device, MemorySegment.NULL, count, array),
				"vkEnumerateDeviceExtensionProperties");
		final Set<String> names = new LinkedHashSet<>();
		for (int i = 0; i < count.get(ValueLayout.JAVA_INT, 0); i++) {
			names.add(VkExtensionProperties.extensionName(VkExtensionProperties.at(array, i)));
		}
		return names;
	}

	/**
	 * Note a device made on this instance: the instance refuses to close while it is open.
	 * @param device the device
	 */
	void register(final VulkanDevice device) {
		this.devices.add(device, "the device " + device.gpu().summary());
	}

	/**
	 * Forget a device that was closed.
	 * @param device the device
	 */
	void unregister(final VulkanDevice device) {
		this.devices.remove(device);
	}

	/**
	 * The devices made on this instance and not closed yet.
	 * @return their descriptions, in the order they were made
	 */
	public List<String> openDevices() {
		return this.devices.names();
	}

	/**
	 * The global functions.
	 * @return the table
	 */
	public VkGlobalFunctions global() {
		return this.global;
	}

	/**
	 * The functions of the instance.
	 * @return the table
	 */
	public VkInstanceFunctions functions() {
		return this.functions;
	}

	/**
	 * The VkInstance.
	 * @return the handle
	 */
	public MemorySegment handle() {
		return this.instance;
	}

	/**
	 * The debug messenger.
	 * @return it, null when not in debug mode or without VK_EXT_debug_utils
	 */
	public VkDebugMessenger messenger() {
		return this.messenger;
	}

	/**
	 * The version of the loader.
	 * @return the packed version ({@link Vk#versionText})
	 */
	public int loaderVersion() {
		return this.loaderVersion;
	}

	/**
	 * The enabled instance extensions.
	 * @return their names
	 */
	public Set<String> extensions() {
		return this.extensions;
	}

	/**
	 * The instance extensions the loader, its drivers and implicit layers offer.
	 * @return their names
	 */
	public Set<String> offeredExtensions() {
		return this.offeredExtensions;
	}

	/**
	 * The enabled layers.
	 * @return their names (the validation layer in debug mode, when installed)
	 */
	public Set<String> layers() {
		return this.layers;
	}

	/**
	 * Throw the validation error a call raised, under {@code -Dgale.vk.validationFatal=true}.
	 * @param call the call that just returned
	 */
	public void raiseIfFatal(final String call) {
		if (this.messenger != null) {
			this.messenger.raiseIfFatal(call);
		}
	}

	/**
	 * Destroy the messenger and the instance.
	 * @throws RenderException naming the devices when some are still open (close them first); the instance stays usable
	 */
	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		this.devices.requireNone("the Vulkan instance", VulkanInstance.LABEL);
		this.closed = true;
		if (this.messengerHandle != 0) {
			this.functions.vkDestroyDebugUtilsMessengerEXT(this.instance, this.messengerHandle, MemorySegment.NULL);
		}
		this.functions.vkDestroyInstance(this.instance, MemorySegment.NULL);
		this.arena.close();
	}
}
