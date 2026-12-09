package org.atriasoft.gale.render.vk;

import java.util.Locale;

import org.atriasoft.gale.render.vk.ffi.Vk;

/** The type of a Vulkan physical device (VkPhysicalDeviceType), in the order gale prefers them. */
public enum GpuType {
	DISCRETE(Vk.VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU),
	INTEGRATED(Vk.VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU),
	VIRTUAL(Vk.VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU),
	CPU(Vk.VK_PHYSICAL_DEVICE_TYPE_CPU),
	OTHER(Vk.VK_PHYSICAL_DEVICE_TYPE_OTHER);

	private final int vkValue;

	GpuType(final int vkValue) {
		this.vkValue = vkValue;
	}

	/**
	 * The type of a VkPhysicalDeviceType value.
	 * @param vkValue the value Vulkan gave
	 * @return its type, OTHER for an unknown value
	 */
	public static GpuType of(final int vkValue) {
		for (final GpuType type : GpuType.values()) {
			if (type.vkValue == vkValue) {
				return type;
			}
		}
		return OTHER;
	}

	/**
	 * Name of the type in {@code -Dgale.vk.device} and in the messages.
	 * @return "discrete", "integrated", "virtual", "cpu" or "other"
	 */
	public String propertyName() {
		return name().toLowerCase(Locale.ROOT);
	}
}
