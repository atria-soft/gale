package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
