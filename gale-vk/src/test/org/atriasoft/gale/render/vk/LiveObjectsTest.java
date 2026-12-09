package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.RenderException;
import org.junit.jupiter.api.Test;

/** The refusal of an instance to close before its devices (RENDER_VULKAN.md section 9.1), without Vulkan. */
class LiveObjectsTest {
	@Test
	void nothingAliveLetsTheOwnerClose() {
		final LiveObjects live = new LiveObjects();
		assertDoesNotThrow(() -> live.requireNone("the instance", "vulkan"));
		final Object device = new Object();
		live.add(device, "the device A");
		live.remove(device);
		assertDoesNotThrow(() -> live.requireNone("the instance", "vulkan"));
	}

	@Test
	void anObjectAliveRefusesTheCloseAndIsNamed() {
		final LiveObjects live = new LiveObjects();
		final Object first = new Object();
		final Object second = new Object();
		live.add(first, "the device A");
		live.add(second, "the device B");
		final RenderException refused = assertThrows(RenderException.class, () -> live.requireNone("the Vulkan instance", "vulkan"));
		assertTrue(refused.getMessage().contains("the device A, the device B are open"), refused.getMessage());
		assertTrue(refused.getMessage().contains("the Vulkan instance cannot be closed"), refused.getMessage());
		live.remove(first);
		assertEquals(List.of("the device B"), live.names());
		assertTrue(assertThrows(RenderException.class, () -> live.requireNone("the Vulkan instance", "vulkan")).getMessage().contains("the device B is open"));
		live.remove(second);
		assertDoesNotThrow(() -> live.requireNone("the Vulkan instance", "vulkan"));
	}
}
