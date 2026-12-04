package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** What a pass binds again after a pipeline of another layout (the specification, "Pipeline Layout Compatibility"). */
class VkPassSetsTest {
	private static final List<VkSetLayoutKey> KEYS = List.of(VkSetLayoutKey.EMPTY, VkSetLayoutKey.EMPTY, VkSetLayoutKey.EMPTY);

	private static VkLayouts.ProgramLayout layout(final long set0, final long set1, final long set2, final long handle) {
		return new VkLayouts.ProgramLayout(VkPassSetsTest.KEYS, List.of(set0, set1, set2), handle);
	}

	@Test
	void aSetStaysUsableWhileItsLayoutAndEveryLowerOneAreTheSame() {
		final VkLayouts.ProgramLayout lit = VkPassSetsTest.layout(10, 20, 30, 1);
		final VkLayouts.ProgramLayout otherMaterial = VkPassSetsTest.layout(10, 21, 30, 2);
		assertTrue(VkPass.compatible(lit, otherMaterial, 0), "set 0 (the view) survives a program of another material");
		assertFalse(VkPass.compatible(lit, otherMaterial, 1));
		assertFalse(VkPass.compatible(lit, otherMaterial, 2), "set 2 is disturbed by the set 1 below it, though its own layout is the same");
		assertTrue(VkPass.compatible(lit, lit, 2));
	}

	@Test
	void nothingBoundIsNeverCompatible() {
		assertFalse(VkPass.compatible(null, VkPassSetsTest.layout(10, 20, 30, 1), 0));
	}

	@Test
	void twoProgramsWhoseSetsMatchShareTheirSetsThoughTheirPipelineLayoutsDiffer() {
		// the pipeline layouts are interned by their set layouts, so this is the case of two handles made apart
		assertTrue(VkPass.compatible(VkPassSetsTest.layout(10, 20, 30, 1), VkPassSetsTest.layout(10, 20, 30, 2), 2));
	}
}
