package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.SetLayout;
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

	@Test
	void theFirstSetToBindIsTheLowestOneThatChanged() {
		final VkLayouts.ProgramLayout lit = VkPassSetsTest.layout(10, 20, 30, 1);
		final VkLayouts.ProgramLayout[] boundWith = { lit, lit, lit };
		final long[] handles = { 100, 200, 300 };
		final int[] offsets = { 0, -1, 64 };
		assertEquals(SetLayout.SET_COUNT, VkPass.firstToBind(handles.clone(), offsets.clone(), handles, offsets, boundWith, lit), "nothing changed");
		assertEquals(2, VkPass.firstToBind(handles.clone(), new int[] { 0, -1, 128 }, handles, offsets, boundWith, lit),
				"only the offset of the ring block of set 2 moved");
		assertEquals(1, VkPass.firstToBind(new long[] { 100, 201, 300 }, offsets.clone(), handles, offsets, boundWith, lit), "set 1 has another handle");
		assertEquals(0, VkPass.firstToBind(new long[] { 101, 201, 300 }, offsets.clone(), handles, offsets, boundWith, lit), "the lowest wins");
		assertEquals(1, VkPass.firstToBind(new long[] { 100, 200, 300 }, offsets.clone(), handles, offsets,
				new VkLayouts.ProgramLayout[] { lit, null, lit }, lit), "set 1 was never bound with a layout");
		final VkLayouts.ProgramLayout otherMaterial = VkPassSetsTest.layout(10, 21, 30, 2);
		assertEquals(1, VkPass.firstToBind(handles.clone(), offsets.clone(), handles, offsets, boundWith, otherMaterial),
				"the same handles, but the layout of set 1 is not the one they were bound with");
	}

	@Test
	void aSetTheProgramDoesNotUseNeverForcesABinding() {
		final VkLayouts.ProgramLayout lit = VkPassSetsTest.layout(10, 20, 30, 1);
		final long[] handles = { 100, 200, 300 };
		final int[] offsets = { 0, -1, 64 };
		assertEquals(SetLayout.SET_COUNT, VkPass.firstToBind(new long[] { 100, 0, 300 }, new int[] { 0, -1, 64 }, handles, offsets,
				new VkLayouts.ProgramLayout[] { lit, null, lit }, lit), "set 1 is unused: its stale binding does not matter");
		assertEquals(0, VkPass.firstToBind(new long[] { 100, 0, 300 }, new int[] { 0, -1, 64 }, new long[3], new int[3],
				new VkLayouts.ProgramLayout[3], lit), "nothing bound yet: from the first set used");
	}
}
