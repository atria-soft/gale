package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * gale-vk (doc/RENDER_R5.md): Vulkan through FFM, no LWJGL, no OpenGL backend; its tests take the null backend
 * (VkPipelineKeyTest), nothing else.
 */
class GaleVkBoundaryTest {
	@Test
	void noClassOfLwjglIsOnTheClassPath() {
		ModuleBoundary.assertAbsent("gale-vk", ModuleBoundary.LWJGL);
	}

	@Test
	void theVulkanBackendIsHereWithoutTheOpenGlOne() {
		ModuleBoundary.assertAbsent("gale-vk", List.of(ModuleBoundary.GL));
		assertEquals(List.of("vulkan", "null"), ModuleBoundary.renderBackends());
	}
}
