package org.atriasoft.gale.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/** gale-null (doc/RENDER_R5.md): the null backend on gale alone, no LWJGL, no other backend. */
class GaleNullBoundaryTest {
	@Test
	void noClassOfLwjglIsOnTheClassPath() {
		ModuleBoundary.assertAbsent("gale-null", ModuleBoundary.LWJGL);
	}

	@Test
	void theNullBackendIsTheOnlyOne() {
		ModuleBoundary.assertAbsent("gale-null", List.of(ModuleBoundary.GL, ModuleBoundary.VULKAN));
		assertEquals(List.of("null"), ModuleBoundary.renderBackends());
	}
}
