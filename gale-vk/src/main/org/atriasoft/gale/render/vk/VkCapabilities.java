package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;

import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * The capabilities of a Vulkan device (RENDER_VULKAN.md section 3.4), from its description and the optimal tiling features
 * of the VkFormats of the API. Pure: {@link VkRenderDevice} reads the features from Vulkan, the tests make them up.
 */
final class VkCapabilities {
	/** Frames recorded while the GPU works. */
	static final int FRAMES_IN_FLIGHT = 2;
	/** The push constant range every pipeline layout declares (decision of R2.1), whatever the device has above. */
	static final int PUSH_CONSTANT_BYTES = 128;
	/** The largest uniform block announced, even when the device binds more. */
	static final long MAX_UNIFORM_BLOCK_BYTES = 65536;
	/** The samplers per stage gale's slot scheme uses. */
	static final int MAX_SAMPLERS_PER_STAGE = 16;
	/** The largest anisotropy a sampler asks for. */
	static final float MAX_ANISOTROPY = 16f;
	/** The features a colour target format needs: drawn into, then sampled. */
	static final int COLOR_TARGET = Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
	/** The feature a colour target format needs for a pipeline to blend into it (decision V8, RENDER_VULKAN.md section 6). */
	static final int BLENDABLE = Vk.VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT;
	/** What a format needs to be read by a blit. */
	static final int BLIT_SOURCE = Vk.VK_FORMAT_FEATURE_BLIT_SRC_BIT;
	/** What a format needs to be written by a blit. */
	static final int BLIT_TARGET = Vk.VK_FORMAT_FEATURE_BLIT_DST_BIT;
	/** What a format needs to be read with a LINEAR filter by a blit. */
	static final int LINEAR_FILTER = Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
	/** The features a depth target format needs: drawn into, then sampled (shadow maps). */
	static final int DEPTH_TARGET = Vk.VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT | Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;

	/**
	 * The capabilities and what they rest on.
	 * @param capabilities what the device announces
	 * @param vkFormats the VkFormat of each format of the API
	 * @param features the optimal tiling features of the VkFormat of each format
	 * @param substitutions one line per format made of its second VkFormat (decision V8), to log once
	 */
	record Result(DeviceCapabilities capabilities, Map<TextureFormat, Integer> vkFormats, Map<TextureFormat, Integer> features, List<String> substitutions) {
		Result {
			vkFormats = Collections.unmodifiableMap(new EnumMap<>(vkFormats));
			features = Collections.unmodifiableMap(new EnumMap<>(features));
			substitutions = List.copyOf(substitutions);
		}
	}

	private VkCapabilities() {
	}

	/**
	 * Build the capabilities.
	 * @param gpu the description of the device
	 * @param optimalFeatures the optimalTilingFeatures of a VkFormat on the device
	 * @return the capabilities, the VkFormat chosen for each format and the substitutions
	 */
	static Result of(final GpuInfo gpu, final IntUnaryOperator optimalFeatures) {
		final Map<TextureFormat, Integer> vkFormats = new EnumMap<>(TextureFormat.class);
		final Map<TextureFormat, Integer> features = new EnumMap<>(TextureFormat.class);
		final List<String> substitutions = new ArrayList<>();
		final Set<TextureFormat> color = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> depth = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> blendable = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> blitSources = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> blitTargets = EnumSet.noneOf(TextureFormat.class);
		final Set<TextureFormat> linear = EnumSet.noneOf(TextureFormat.class);
		for (final TextureFormat format : TextureFormat.values()) {
			final int wanted = format.isDepth() ? VkCapabilities.DEPTH_TARGET : Vk.VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
			final int[] candidates = VkFormats.candidates(format);
			int chosen = candidates[0];
			for (final int candidate : candidates) {
				if ((optimalFeatures.applyAsInt(candidate) & wanted) == wanted) {
					chosen = candidate;
					break;
				}
			}
			if (chosen != candidates[0]) {
				substitutions.add(format + " is " + VkFormats.name(chosen) + " on this device, which has no " + VkFormats.name(candidates[0])
						+ " to draw into and sample (RENDER_VULKAN.md V8)" + (format == TextureFormat.DEPTH24 ? ": the unit of the depth bias differs" : ""));
			}
			final int formatFeatures = optimalFeatures.applyAsInt(chosen);
			vkFormats.put(format, chosen);
			features.put(format, formatFeatures);
			if ((formatFeatures & VkCapabilities.BLIT_SOURCE) != 0) {
				blitSources.add(format);
			}
			if ((formatFeatures & VkCapabilities.BLIT_TARGET) != 0) {
				blitTargets.add(format);
			}
			if ((formatFeatures & VkCapabilities.LINEAR_FILTER) != 0) {
				linear.add(format);
			}
			if (format.isDepth() && (formatFeatures & VkCapabilities.DEPTH_TARGET) == VkCapabilities.DEPTH_TARGET) {
				depth.add(format);
			} else if (!format.isDepth() && (formatFeatures & VkCapabilities.COLOR_TARGET) == VkCapabilities.COLOR_TARGET) {
				color.add(format);
				if ((formatFeatures & VkCapabilities.BLENDABLE) != 0) {
					blendable.add(format);
				}
			}
		}
		final GpuLimits limits = gpu.limits();
		final Set<DepthResolve> resolves = EnumSet.noneOf(DepthResolve.class);
		if ((limits.supportedDepthResolveModes() & Vk.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT) != 0) {
			// ANY (one value between the min and the max) is done as SAMPLE_ZERO: lavapipe has nothing else
			resolves.add(DepthResolve.ANY);
			resolves.add(DepthResolve.SAMPLE_ZERO);
		}
		if ((limits.supportedDepthResolveModes() & Vk.VK_RESOLVE_MODE_MIN_BIT) != 0) {
			resolves.add(DepthResolve.MIN);
		}
		if ((limits.supportedDepthResolveModes() & Vk.VK_RESOLVE_MODE_MAX_BIT) != 0) {
			resolves.add(DepthResolve.MAX);
		}
		final float anisotropy = gpu.features().contains(GpuFeature.SAMPLER_ANISOTROPY)
				? Math.max(1f, Math.min(VkCapabilities.MAX_ANISOTROPY, limits.maxSamplerAnisotropy()))
				: 1f;
		final Set<Integer> counts = VkCapabilities.commonSampleCounts(limits);
		final DeviceCapabilities capabilities = new DeviceCapabilities("vulkan",
				Vk.versionText(gpu.apiVersion()) + " (" + gpu.driverName() + (gpu.driverInfo().isEmpty() ? "" : " " + gpu.driverInfo()) + ")", gpu.name(),
				VkCapabilities.FRAMES_IN_FLIGHT, limits.maxImageDimension2D(), Collections.max(counts), VkCapabilities.PUSH_CONSTANT_BYTES,
				(int) Math.min(limits.maxUniformBufferRange(), VkCapabilities.MAX_UNIFORM_BLOCK_BYTES), (int) limits.minUniformBufferOffsetAlignment(),
				Math.min(VkCapabilities.MAX_SAMPLERS_PER_STAGE, Math.min(limits.maxPerStageDescriptorSamplers(), limits.maxPerStageDescriptorSampledImages())),
				gpu.features().contains(GpuFeature.FILL_MODE_NON_SOLID), gpu.features().contains(GpuFeature.WIDE_LINES),
				gpu.features().contains(GpuFeature.DEPTH_BIAS_CLAMP), anisotropy, color, depth, resolves, counts, blendable, blitSources, blitTargets, linear);
		return new Result(capabilities, vkFormats, features, substitutions);
	}

	/**
	 * The sample counts of a target of a format.
	 * @param limits the limits of the device
	 * @param depth true for a depth format
	 * @return the VkSampleCountFlags (the bit of a count is the count)
	 */
	static int sampleCounts(final GpuLimits limits, final boolean depth) {
		return depth ? limits.framebufferDepthSampleCounts() : limits.framebufferColorSampleCounts();
	}

	/**
	 * The counts both a colour and a depth target have, 1 included: Vulkan guarantees 1 and 4 only, so the set may have holes (lavapipe
	 * has 1, 4 and 8, no 2).
	 */
	static Set<Integer> commonSampleCounts(final GpuLimits limits) {
		final int flags = limits.framebufferColorSampleCounts() & limits.framebufferDepthSampleCounts() & 0x7F | Vk.VK_SAMPLE_COUNT_1_BIT;
		final Set<Integer> counts = new TreeSet<>();
		for (int bit = 1; bit <= 0x40; bit <<= 1) {
			if ((flags & bit) != 0) {
				// the bit of a count is the count
				counts.add(bit);
			}
		}
		return counts;
	}
}
