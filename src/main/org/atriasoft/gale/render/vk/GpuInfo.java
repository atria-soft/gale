package org.atriasoft.gale.render.vk;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * What gale knows of a Vulkan physical device: enough to choose one ({@link GpuChoice}) and to build the capabilities of the
 * device later. Pure data: {@link VulkanInstance#describeDevices()} reads it from Vulkan, the tests make it by hand.
 * @param index position in vkEnumeratePhysicalDevices
 * @param name deviceName
 * @param type deviceType
 * @param apiVersion apiVersion of the device (packed, {@link Vk#versionText})
 * @param driverVersion driverVersion (packed in a vendor-specific way)
 * @param driverName driverName of VkPhysicalDeviceVulkan12Properties ("llvmpipe" for lavapipe)
 * @param driverInfo driverInfo of VkPhysicalDeviceVulkan12Properties (Mesa version)
 * @param extensions names of the device extensions
 * @param features the features of interest the device has
 * @param queueFamilies its queue families, by index
 * @param formats the formats usable as gale needs them
 * @param limits the limits gale checks or reports
 * @param deviceLocalBytes size of its largest DEVICE_LOCAL heap
 */
public record GpuInfo(int index, String name, GpuType type, int apiVersion, int driverVersion, String driverName, String driverInfo, Set<String> extensions,
		Set<GpuFeature> features, List<QueueFamily> queueFamilies, Set<GpuFormat> formats, GpuLimits limits, long deviceLocalBytes) {
	/**
	 * A queue family.
	 * @param flags its VkQueueFlags
	 * @param queueCount its number of queues
	 * @param presents whether it presents to the surface (false when there is none)
	 */
	public record QueueFamily(int flags, int queueCount, boolean presents) {
		/**
		 * Whether it runs graphics commands.
		 * @return true when VK_QUEUE_GRAPHICS_BIT is set
		 */
		public boolean graphics() {
			return (this.flags & Vk.VK_QUEUE_GRAPHICS_BIT) != 0 && this.queueCount > 0;
		}
	}

	/** Formats, each usable as gale needs it (optimal tiling). */
	public enum GpuFormat {
		/** R8G8B8A8_UNORM: sampled, color attachment, blit source and destination. */
		RGBA8,
		/** B8G8R8A8_UNORM: sampled, color attachment, blit source and destination. */
		BGRA8,
		/** X8_D24_UNORM_PACK32: sampled and depth attachment. */
		D24,
		/** D32_SFLOAT: sampled and depth attachment. */
		D32F
	}

	/**
	 * The limits of VkPhysicalDeviceLimits (and one of VkPhysicalDeviceVulkan12Properties) that gale checks or reports.
	 * @param maxImageDimension2D maxImageDimension2D
	 * @param maxPushConstantsSize maxPushConstantsSize
	 * @param maxBoundDescriptorSets maxBoundDescriptorSets
	 * @param maxPerStageDescriptorSamplers maxPerStageDescriptorSamplers
	 * @param maxPerStageDescriptorSampledImages maxPerStageDescriptorSampledImages
	 * @param maxDescriptorSetUniformBuffersDynamic maxDescriptorSetUniformBuffersDynamic
	 * @param maxUniformBufferRange maxUniformBufferRange (unsigned, so a long)
	 * @param minUniformBufferOffsetAlignment minUniformBufferOffsetAlignment
	 * @param maxVertexOutputComponents maxVertexOutputComponents
	 * @param maxSamplerAnisotropy maxSamplerAnisotropy
	 * @param framebufferColorSampleCounts framebufferColorSampleCounts (VkSampleCountFlags)
	 * @param framebufferDepthSampleCounts framebufferDepthSampleCounts (VkSampleCountFlags)
	 * @param supportedDepthResolveModes supportedDepthResolveModes (VkResolveModeFlags)
	 * @param maxMemoryAllocationCount maxMemoryAllocationCount (unsigned, so a long): the VkDeviceMemory a device may hold at once (4096 at least)
	 */
	public record GpuLimits(int maxImageDimension2D, int maxPushConstantsSize, int maxBoundDescriptorSets, int maxPerStageDescriptorSamplers,
			int maxPerStageDescriptorSampledImages, int maxDescriptorSetUniformBuffersDynamic, long maxUniformBufferRange, long minUniformBufferOffsetAlignment,
			int maxVertexOutputComponents, float maxSamplerAnisotropy, int framebufferColorSampleCounts, int framebufferDepthSampleCounts,
			int supportedDepthResolveModes, long maxMemoryAllocationCount) {
		/** What the specification guarantees of maxMemoryAllocationCount. */
		public static final long MIN_MEMORY_ALLOCATION_COUNT = 4096;

		/**
		 * The limits with the least maxMemoryAllocationCount the specification allows (a description made by hand).
		 * @param maxImageDimension2D maxImageDimension2D
		 * @param maxPushConstantsSize maxPushConstantsSize
		 * @param maxBoundDescriptorSets maxBoundDescriptorSets
		 * @param maxPerStageDescriptorSamplers maxPerStageDescriptorSamplers
		 * @param maxPerStageDescriptorSampledImages maxPerStageDescriptorSampledImages
		 * @param maxDescriptorSetUniformBuffersDynamic maxDescriptorSetUniformBuffersDynamic
		 * @param maxUniformBufferRange maxUniformBufferRange
		 * @param minUniformBufferOffsetAlignment minUniformBufferOffsetAlignment
		 * @param maxVertexOutputComponents maxVertexOutputComponents
		 * @param maxSamplerAnisotropy maxSamplerAnisotropy
		 * @param framebufferColorSampleCounts framebufferColorSampleCounts
		 * @param framebufferDepthSampleCounts framebufferDepthSampleCounts
		 * @param supportedDepthResolveModes supportedDepthResolveModes
		 */
		public GpuLimits(final int maxImageDimension2D, final int maxPushConstantsSize, final int maxBoundDescriptorSets, final int maxPerStageDescriptorSamplers,
				final int maxPerStageDescriptorSampledImages, final int maxDescriptorSetUniformBuffersDynamic, final long maxUniformBufferRange,
				final long minUniformBufferOffsetAlignment, final int maxVertexOutputComponents, final float maxSamplerAnisotropy,
				final int framebufferColorSampleCounts, final int framebufferDepthSampleCounts, final int supportedDepthResolveModes) {
			this(maxImageDimension2D, maxPushConstantsSize, maxBoundDescriptorSets, maxPerStageDescriptorSamplers, maxPerStageDescriptorSampledImages,
					maxDescriptorSetUniformBuffersDynamic, maxUniformBufferRange, minUniformBufferOffsetAlignment, maxVertexOutputComponents,
					maxSamplerAnisotropy, framebufferColorSampleCounts, framebufferDepthSampleCounts, supportedDepthResolveModes,
					GpuLimits.MIN_MEMORY_ALLOCATION_COUNT);
		}
	}

	/**
	 * Build a description; the collections are copied (the features and formats keep the order of their enumeration).
	 */
	public GpuInfo {
		extensions = Set.copyOf(extensions);
		final Set<GpuFeature> featureCopy = EnumSet.noneOf(GpuFeature.class);
		featureCopy.addAll(features);
		features = Collections.unmodifiableSet(featureCopy);
		queueFamilies = List.copyOf(queueFamilies);
		final Set<GpuFormat> formatCopy = EnumSet.noneOf(GpuFormat.class);
		formatCopy.addAll(formats);
		formats = Collections.unmodifiableSet(formatCopy);
	}

	/**
	 * One line for the messages: index, name, type, version.
	 * @return the line
	 */
	public String summary() {
		return "#" + this.index + " " + this.name + " (" + this.type.propertyName() + ", Vulkan " + Vk.versionText(this.apiVersion) + ")";
	}
}
