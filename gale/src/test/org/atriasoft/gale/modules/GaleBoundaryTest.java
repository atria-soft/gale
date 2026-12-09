package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The base of gale (doc/RENDER_R5.md): no LWJGL at all, not even for its tests, and no render backend. */
class GaleBoundaryTest {
	@Test
	void noClassOfLwjglIsOnTheClassPath() {
		ModuleBoundary.assertAbsent("gale", ModuleBoundary.LWJGL);
	}

	@Test
	void noRenderBackendIsOnTheClassPath() {
		ModuleBoundary.assertAbsent("gale", List.of(ModuleBoundary.GL, ModuleBoundary.VULKAN, ModuleBoundary.NULL));
		assertEquals(List.of(), ModuleBoundary.renderBackends());
	}
}
