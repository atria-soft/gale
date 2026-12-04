package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The choice of the Vulkan physical device (RENDER_VULKAN.md sections 3.2 and 3.3). Pure: descriptions in, a device or a
 * {@link RenderException} that lists every device with its reason out.
 * <p>
 * {@code -Dgale.vk.device=} asks for one: an index ({@code 0}), a type ({@code discrete}, {@code integrated},
 * {@code virtual}, {@code cpu}) or a piece of the name, case ignored ({@code llvmpipe}, {@code nvidia}). A requested device
 * that misses a requirement is refused, never replaced by another. Without a request: discrete, then integrated, virtual,
 * CPU, then the largest DEVICE_LOCAL heap.
 */
public final class GpuChoice {
	/** The system property that asks for a device. */
	public static final String DEVICE_PROPERTY = "gale.vk.device";
	/** The environment variable that lets the automated checks run on a device that is not a CPU (RENDER_VULKAN.md V6). */
	public static final String ALLOW_GPU_ENV = "GALE_VK_ALLOW_GPU";
	/** Bytes of push constants every pipeline layout declares (RENDER_API.md, decision of R2.1). */
	static final int PUSH_CONSTANT_BYTES = 128;
	/** Descriptor sets: 0, 1, 2 and one spare (the specification guarantees 4). */
	static final int BOUND_SETS = 4;
	/** Samplers per stage the render API offers. */
	static final int SAMPLERS_PER_STAGE = 16;
	/** Dynamic uniform buffers per set (RING_BLOCK bindings). */
	static final int DYNAMIC_UNIFORM_BUFFERS = 8;
	/** Smallest uniform block the render API offers. */
	static final long UNIFORM_BLOCK_BYTES = 16384;
	/** The default order: the type (discrete first), then the largest DEVICE_LOCAL heap, then the index. */
	static final Comparator<GpuInfo> PREFERENCE = Comparator.comparing(GpuInfo::type).thenComparing(Comparator.comparingLong(GpuInfo::deviceLocalBytes).reversed())
			.thenComparingInt(GpuInfo::index);

	private GpuChoice() {
	}

	/**
	 * What a device misses to be used.
	 * @param gpu the device
	 * @param surface whether something is presented (a queue that presents, VK_KHR_swapchain)
	 * @return the reasons, empty when it can be used
	 */
	public static List<String> unmet(final GpuInfo gpu, final boolean surface) {
		final List<String> reasons = new ArrayList<>();
		if (Integer.compareUnsigned(gpu.apiVersion(), Vk.API_VERSION_1_3) < 0) {
			reasons.add("Vulkan " + Vk.versionText(gpu.apiVersion()) + " < 1.3");
		}
		for (final GpuFeature feature : GpuFeature.values()) {
			if (feature.required() && !gpu.features().contains(feature)) {
				reasons.add("no " + feature.vkName());
			}
		}
		if (GpuChoice.queueFamily(gpu, surface) < 0) {
			reasons.add(surface ? "no graphics queue that presents to the window" : "no graphics queue");
		}
		if (surface && !gpu.extensions().contains(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
			reasons.add("no " + Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME);
		}
		for (final GpuFormat format : List.of(GpuFormat.RGBA8, GpuFormat.BGRA8)) {
			if (!gpu.formats().contains(format)) {
				reasons.add(format + " is not sampled, attachable and blittable");
			}
		}
		if (!gpu.formats().contains(GpuFormat.D24) && !gpu.formats().contains(GpuFormat.D32F)) {
			reasons.add("no depth format (D24 or D32F, sampled and attachable)");
		}
		final GpuLimits limits = gpu.limits();
		GpuChoice.atLeast(reasons, "maxPushConstantsSize", limits.maxPushConstantsSize(), GpuChoice.PUSH_CONSTANT_BYTES);
		GpuChoice.atLeast(reasons, "maxBoundDescriptorSets", limits.maxBoundDescriptorSets(), GpuChoice.BOUND_SETS);
		GpuChoice.atLeast(reasons, "maxPerStageDescriptorSamplers", limits.maxPerStageDescriptorSamplers(), GpuChoice.SAMPLERS_PER_STAGE);
		GpuChoice.atLeast(reasons, "maxPerStageDescriptorSampledImages", limits.maxPerStageDescriptorSampledImages(), GpuChoice.SAMPLERS_PER_STAGE);
		GpuChoice.atLeast(reasons, "maxDescriptorSetUniformBuffersDynamic", limits.maxDescriptorSetUniformBuffersDynamic(), GpuChoice.DYNAMIC_UNIFORM_BUFFERS);
		GpuChoice.atLeast(reasons, "maxUniformBufferRange", limits.maxUniformBufferRange(), GpuChoice.UNIFORM_BLOCK_BYTES);
		return reasons;
	}

	private static void atLeast(final List<String> reasons, final String name, final long value, final long minimum) {
		if (value < minimum) {
			reasons.add(name + " " + value + " < " + minimum);
		}
	}

	/**
	 * The queue family gale uses: the first graphics one (that presents, when there is a surface).
	 * @param gpu the device
	 * @param surface whether something is presented
	 * @return its index, -1 when there is none
	 */
	public static int queueFamily(final GpuInfo gpu, final boolean surface) {
		final List<QueueFamily> families = gpu.queueFamilies();
		for (int i = 0; i < families.size(); i++) {
			if (families.get(i).graphics() && (!surface || families.get(i).presents())) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Whether a device is the one {@code -Dgale.vk.device} asks for.
	 * @param gpu the device
	 * @param request the value: an index, a type or a piece of the name
	 * @return true when it matches
	 */
	public static boolean matches(final GpuInfo gpu, final String request) {
		final String wanted = request.trim().toLowerCase(Locale.ROOT);
		if (wanted.matches("\\d+")) {
			try {
				return Integer.parseInt(wanted) == gpu.index();
			} catch (final NumberFormatException tooLarge) {
				return false; // an index no device has: "no device matches", not a NumberFormatException
			}
		}
		for (final GpuType type : GpuType.values()) {
			if (type.propertyName().equals(wanted)) {
				return gpu.type() == type;
			}
		}
		return gpu.name().toLowerCase(Locale.ROOT).contains(wanted);
	}

	/**
	 * Refuse a device that presents to a window, which R6.1 cannot describe: {@link VulkanInstance#describeDevices} reports no queue
	 * family that presents until the surface support of lot R6.7 (TODO(R6.7): query vkGetPhysicalDeviceSurfaceSupportKHR per
	 * family, then drop this refusal).
	 * @param surface whether something is presented
	 * @throws RenderException naming R6.7 when it is
	 */
	static void refuseSurface(final boolean surface) {
		if (surface) {
			throw new RenderException("vulkan", "presenting to a window is not supported yet: the queue families that present are queried in lot R6.7 "
					+ "(RENDER_VULKAN.md section 9)", "");
		}
	}

	/**
	 * Choose the device.
	 * @param gpus every device of the instance
	 * @param request the value of {@code -Dgale.vk.device}, null or blank for the default order
	 * @param surface whether something is presented
	 * @return the device
	 * @throws RenderException when no device fits, or the requested one does not: the message lists every device and why; when
	 *         something is presented (not before R6.7)
	 */
	public static GpuInfo choose(final List<GpuInfo> gpus, final String request, final boolean surface) {
		GpuChoice.refuseSurface(surface);
		final boolean requested = request != null && !request.isBlank();
		final List<GpuInfo> eligible = new ArrayList<>();
		boolean anyMatch = false;
		for (final GpuInfo gpu : gpus) {
			if (requested && !GpuChoice.matches(gpu, request)) {
				continue;
			}
			anyMatch = true;
			if (GpuChoice.unmet(gpu, surface).isEmpty()) {
				eligible.add(gpu);
			}
		}
		if (!eligible.isEmpty()) {
			eligible.sort(GpuChoice.PREFERENCE);
			return eligible.get(0);
		}
		final String what;
		if (gpus.isEmpty()) {
			what = "no Vulkan device";
		} else if (!requested) {
			what = "no Vulkan device fits";
		} else if (!anyMatch) {
			what = "no Vulkan device matches " + GpuChoice.DEVICE_PROPERTY + "=" + request;
		} else {
			what = "the Vulkan device " + GpuChoice.DEVICE_PROPERTY + "=" + request + " asks for does not fit, and no other is taken in its place";
		}
		throw new RenderException("vulkan", what + GpuChoice.report(gpus, surface), "");
	}

	/**
	 * Every device and why it can or cannot be used, one per line.
	 * @param gpus the devices
	 * @param surface whether something is presented
	 * @return the lines, each starting with a line break
	 */
	public static String report(final List<GpuInfo> gpus, final boolean surface) {
		final StringBuilder out = new StringBuilder();
		for (final GpuInfo gpu : gpus) {
			final List<String> reasons = GpuChoice.unmet(gpu, surface);
			out.append("\n  ").append(gpu.summary()).append(": ").append(reasons.isEmpty() ? "fits" : String.join(", ", reasons));
		}
		return out.toString();
	}

	/**
	 * The guard of the automated checks (RENDER_VULKAN.md V6): they run on lavapipe only, never on a real GPU, unless
	 * {@code GALE_VK_ALLOW_GPU=1}.
	 * @param gpu the chosen device
	 * @param allowGpu the value of {@link #ALLOW_GPU_ENV}, may be null
	 * @return why the check must stop, null when it may go on
	 */
	public static String automatedCheckRefusal(final GpuInfo gpu, final String allowGpu) {
		if (gpu.type() == GpuType.CPU || "1".equals(allowGpu)) {
			return null;
		}
		return gpu.summary() + " is not a CPU device: the automated checks run on lavapipe (VK_DRIVER_FILES) only; " + GpuChoice.ALLOW_GPU_ENV
				+ "=1 lets them run on it";
	}
}
