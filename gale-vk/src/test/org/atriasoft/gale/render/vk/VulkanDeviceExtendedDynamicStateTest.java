package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The workaround for Mesa issue 16948 (RADV 26.3.0 and 26.3.1): when the device enables VK_EXT_extended_dynamic_state. */
class VulkanDeviceExtendedDynamicStateTest {
	private static final GpuLimits LIMITS = new GpuLimits(16384, 128, 8, 16, 16, 8, 65536, 64, 128, 16.0f, 0x5, 0x5, 0xF);

	private static GpuInfo gpu(final Set<String> extensions, final Set<GpuFeature> features) {
		return new GpuInfo(0, "radv", GpuType.DISCRETE, Vk.API_VERSION_1_3, 1, "radv", "Mesa 26.3.1", extensions, features,
				List.of(new QueueFamily(Vk.VK_QUEUE_GRAPHICS_BIT, 1, true)), EnumSet.allOf(GpuFormat.class), VulkanDeviceExtendedDynamicStateTest.LIMITS, 0);
	}

	@Test
	void theExtensionAndItsFeatureEnableTheWorkaround() {
		assertTrue(VulkanDevice.needsExtendedDynamicState(VulkanDeviceExtendedDynamicStateTest.gpu(Set.of(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME),
				EnumSet.allOf(GpuFeature.class))));
	}

	@Test
	void anExtensionWithoutItsFeatureOrAFeatureWithoutItsExtensionDoesNot() {
		final Set<GpuFeature> without = EnumSet.allOf(GpuFeature.class);
		without.remove(GpuFeature.EXTENDED_DYNAMIC_STATE);
		assertFalse(VulkanDevice.needsExtendedDynamicState(
				VulkanDeviceExtendedDynamicStateTest.gpu(Set.of(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME), without)));
		assertFalse(VulkanDevice.needsExtendedDynamicState(VulkanDeviceExtendedDynamicStateTest.gpu(Set.of(), EnumSet.allOf(GpuFeature.class))));
	}

	@Test
	void theFeatureIsOptionalSoADeviceWithoutItIsNotRefused() {
		final Set<GpuFeature> required = EnumSet.noneOf(GpuFeature.class);
		for (final GpuFeature feature : GpuFeature.values()) {
			if (feature.required()) {
				required.add(feature);
			}
		}
		assertFalse(GpuFeature.EXTENDED_DYNAMIC_STATE.required());
		assertTrue(GpuChoice.unmet(VulkanDeviceExtendedDynamicStateTest.gpu(Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME), required), true).isEmpty());
	}
}
