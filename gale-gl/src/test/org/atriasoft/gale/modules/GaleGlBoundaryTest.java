package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** gale-gl (doc/RENDER_R5.md): the only module of gale that brings LWJGL; its tests take the three backends. */
class GaleGlBoundaryTest {
	@Test
	void lwjglComesWithTheOpenGlBackend() {
		ModuleBoundary.assertPresent("gale-gl", ModuleBoundary.LWJGL);
	}

	@Test
	void theNativesOfLwjglComeWithIt() {
		final String natives = "linux/x64/org/lwjgl/liblwjgl.so";
		assertTrue(ModuleBoundary.class.getClassLoader().getResource(natives) != null, natives + " is not on the class path");
		final String opengl = "linux/x64/org/lwjgl/opengl/liblwjgl_opengl.so";
		assertTrue(ModuleBoundary.class.getClassLoader().getResource(opengl) != null, opengl + " is not on the class path");
	}

	@Test
	void itsTestsTakeTheThreeBackends() {
		ModuleBoundary.assertPresent("gale-gl", List.of(ModuleBoundary.GL, ModuleBoundary.VULKAN, ModuleBoundary.NULL));
		assertEquals(List.of("gl", "vulkan", "null"), ModuleBoundary.renderBackends());
	}
}
