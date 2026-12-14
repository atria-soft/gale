package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** gale-gl (doc/RENDER_R5.md): OpenGL through FFM, no LWJGL since lot S5.8; its tests take the three backends. */
class GaleGlBoundaryTest {
	@Test
	void lwjglIsGone() {
		ModuleBoundary.assertAbsent("gale-gl", ModuleBoundary.LWJGL);
	}

	@Test
	void noNativeOfLwjglComesWithIt() {
		for (final String natives : ModuleBoundary.LWJGL_NATIVES) {
			assertTrue(ModuleBoundary.class.getClassLoader().getResource(natives) == null, natives + " is on the class path");
		}
	}

	@Test
	void itsTestsTakeTheThreeBackends() {
		ModuleBoundary.assertPresent("gale-gl", List.of(ModuleBoundary.GL, ModuleBoundary.VULKAN, ModuleBoundary.NULL));
		assertEquals(List.of("vulkan", "gl", "null"), ModuleBoundary.renderBackends());
	}
}
