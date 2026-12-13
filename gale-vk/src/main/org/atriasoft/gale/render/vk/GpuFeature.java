package org.atriasoft.gale.render.vk;

/**
 * The device features gale looks at (RENDER_VULKAN.md section 3.2): the first four are required, the others are enabled
 * when the device has them.
 */
public enum GpuFeature {
	/** VkPhysicalDeviceVulkan13Features.dynamicRendering: passes without VkRenderPass. Required. */
	DYNAMIC_RENDERING("dynamicRendering", true),
	/** VkPhysicalDeviceVulkan13Features.synchronization2: the barriers. Required. */
	SYNCHRONIZATION2("synchronization2", true),
	/** VkPhysicalDeviceVulkan12Features.timelineSemaphore: the frames. Required. */
	TIMELINE_SEMAPHORE("timelineSemaphore", true),
	/** VkPhysicalDeviceFeatures.shaderSampledImageArrayDynamicIndexing: {@code in_shadowMap[cascade]}. Required. */
	SAMPLED_IMAGE_ARRAY_DYNAMIC_INDEXING("shaderSampledImageArrayDynamicIndexing", true),
	/** VkPhysicalDeviceFeatures.fillModeNonSolid: the wireframe capability. */
	FILL_MODE_NON_SOLID("fillModeNonSolid", false),
	/** VkPhysicalDeviceFeatures.wideLines: the wideLines capability. */
	WIDE_LINES("wideLines", false),
	/** VkPhysicalDeviceFeatures.depthBiasClamp: the depthBiasClamp capability. */
	DEPTH_BIAS_CLAMP("depthBiasClamp", false),
	/** VkPhysicalDeviceFeatures.samplerAnisotropy: the maxAnisotropy capability. */
	SAMPLER_ANISOTROPY("samplerAnisotropy", false),
	/**
	 * VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.extendedDynamicState, read when the device offers
	 * {@code VK_EXT_extended_dynamic_state}: enabled only for the Mesa RADV 26.3 workaround (see {@link VulkanDevice}), no capability.
	 */
	EXTENDED_DYNAMIC_STATE("extendedDynamicState", false);

	private final String vkName;
	private final boolean required;

	GpuFeature(final String vkName, final boolean required) {
		this.vkName = vkName;
		this.required = required;
	}

	/**
	 * Name of the member of the Vulkan feature structure.
	 * @return the name, for the messages
	 */
	public String vkName() {
		return this.vkName;
	}

	/**
	 * Whether a device without it is refused.
	 * @return true for the required features
	 */
	public boolean required() {
		return this.required;
	}
}
