package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;

/**
 * A sampler of the Vulkan device: a VkSampler, cached by its description and destroyed with the device.
 * @param desc its description
 * @param handle the VkSampler
 */
record VulkanSampler(SamplerDesc desc, long handle) implements Sampler {
}
