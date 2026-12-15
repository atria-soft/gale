package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The validation note of the start-up line says what the instance did, not what was asked. */
class VkBackendProviderTest {
	@Test
	void saysNothingWhenNotRequested() {
		assertEquals("", VkBackendProvider.validationNote(false, false));
	}

	@Test
	void saysOnWhenTheLayerIsEnabled() {
		assertEquals(", validation layer on", VkBackendProvider.validationNote(true, true));
	}

	@Test
	void saysNotInstalledWhenRequestedButAbsent() {
		assertEquals(", validation layer requested but not installed", VkBackendProvider.validationNote(true, false));
	}

	/**
	 * A machine without a Vulkan loader (Windows without a driver has no {@code vulkan-1.dll}): the probe of the backend, the one the default
	 * choice runs, comes back with the reason instead of throwing, from the real path down to the library that is not found. The default
	 * choice then takes OpenGL (BackendsTest in gale-gl).
	 */
	@Test
	void theProbeOfAMachineWithoutALoaderGivesTheReasonNotAnException() {
		final String reason = VulkanLoader.withLibraryNames(List.of("vulkan-1-gale-test-missing.dll"), () -> new VkBackendProvider().unavailable());
		assertTrue(reason != null && reason.contains("no Vulkan loader: vulkan-1-gale-test-missing.dll ("), String.valueOf(reason));
	}
}
