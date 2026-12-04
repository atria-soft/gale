package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.vk.BarrierPlanner.Barrier;
import org.atriasoft.gale.render.vk.BarrierPlanner.Role;
import org.atriasoft.gale.render.vk.BarrierPlanner.Use;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The barriers of the passes and of the readbacks (RENDER_VULKAN.md section 6, "Transitions d'images"), planned without Vulkan. */
class BarrierPlannerTest {
	private static final int SAMPLED = Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL;
	private static final int TARGET = Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL;
	private static final int UNDEFINED = Vk.VK_IMAGE_LAYOUT_UNDEFINED;
	private static final long COLOR_OUTPUT = Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT;
	private static final long FRAGMENT_TESTS = Vk.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | Vk.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;
	private static final long SHADERS = Vk.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT | Vk.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
	private static final long COPIES = Vk.VK_PIPELINE_STAGE_2_COPY_BIT | Vk.VK_PIPELINE_STAGE_2_BLIT_BIT;
	private static final PixelRect WHOLE = new PixelRect(0, 0, 64, 64);

	@Test
	void aSampledColourTargetClearedOverItsWholeViewLeavesUndefinedAndWaitsForItsReaders() {
		final List<Use<String>> uses = List.of(new Use<>("color", 0, 0, Role.COLOR, BarrierPlannerTest.SAMPLED, false, false));
		final Barrier<String> begin = BarrierPlanner.begin(uses).get(0);
		assertEquals(BarrierPlannerTest.UNDEFINED, begin.oldLayout(), "its content is not needed");
		assertEquals(BarrierPlannerTest.TARGET, begin.newLayout());
		assertEquals(BarrierPlannerTest.SHADERS | BarrierPlannerTest.COPIES, begin.srcStage(), "the shaders that sampled it, the copies that read it");
		assertEquals(Vk.VK_ACCESS_2_NONE, begin.srcAccess(), "reads only: nothing to make available");
		assertEquals(BarrierPlannerTest.COLOR_OUTPUT, begin.dstStage());
		assertEquals(Vk.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT, begin.dstAccess());
		final Barrier<String> end = BarrierPlanner.end(uses).get(0);
		assertEquals(BarrierPlannerTest.TARGET, end.oldLayout());
		assertEquals(BarrierPlannerTest.SAMPLED, end.newLayout());
		assertEquals(BarrierPlannerTest.COLOR_OUTPUT, end.srcStage());
		assertEquals(Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT, end.srcAccess());
		assertEquals(BarrierPlannerTest.SHADERS | BarrierPlannerTest.COPIES, end.dstStage());
		assertEquals(Vk.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_READ_BIT, end.dstAccess());
	}

	@Test
	void aLoadedAttachmentKeepsItsRestingLayoutAsOldOne() {
		final Barrier<String> begin = BarrierPlanner
				.begin(List.of(new Use<>("window", 0, 0, Role.COLOR, BarrierPlannerTest.TARGET, false, true))).get(0);
		assertEquals(BarrierPlannerTest.TARGET, begin.oldLayout());
		assertEquals(BarrierPlannerTest.TARGET, begin.newLayout(), "a transition to itself: the dependency between two passes");
		assertEquals(BarrierPlannerTest.COLOR_OUTPUT | BarrierPlannerTest.COPIES, begin.srcStage());
	}

	@Test
	void whatTheContentOfAnAttachmentNeedsDependsOnTheLoadAndTheArea() {
		assertFalse(BarrierPlanner.keepsContent(LoadOp.CLEAR, BarrierPlannerTest.WHOLE, 64, 64));
		assertFalse(BarrierPlanner.keepsContent(LoadOp.DONT_CARE, BarrierPlannerTest.WHOLE, 64, 64));
		assertTrue(BarrierPlanner.keepsContent(LoadOp.LOAD, BarrierPlannerTest.WHOLE, 64, 64));
		assertTrue(BarrierPlanner.keepsContent(LoadOp.CLEAR, new PixelRect(0, 0, 32, 64), 64, 64), "the rest of the view is kept");
		assertFalse(BarrierPlanner.resolveKeepsContent(BarrierPlannerTest.WHOLE, 64, 64));
		assertTrue(BarrierPlanner.resolveKeepsContent(new PixelRect(8, 8, 8, 8), 64, 64));
		assertFalse(BarrierPlanner.keepsContent(LoadOp.CLEAR, new PixelRect(0, 0, 32, 32), 32, 32), "a smaller level, covered");
	}

	@Test
	void theLimitCaseOfATextureThatNeverReachedItsRestingLayoutLeavesUndefined() {
		// made, attached to a pass that clears it and destroyed in one frame: the pass does not rely on its resting layout
		final Use<String> made = new Use<>("made", 0, 0, Role.COLOR, BarrierPlannerTest.SAMPLED, false,
				BarrierPlanner.keepsContent(LoadOp.CLEAR, BarrierPlannerTest.WHOLE, 64, 64));
		assertEquals(BarrierPlannerTest.UNDEFINED, BarrierPlanner.begin(List.of(made)).get(0).oldLayout());
	}

	@Test
	void aMultisamplePassWithResolvesWaitsAtTheColourOutputForBothResolves() {
		final List<Use<String>> uses = List.of(new Use<>("msaa color", 0, 0, Role.COLOR, BarrierPlannerTest.TARGET, false, false),
				new Use<>("resolved color", 0, 0, Role.COLOR_RESOLVE, BarrierPlannerTest.SAMPLED, false, false),
				new Use<>("msaa depth", 0, 0, Role.DEPTH, BarrierPlannerTest.TARGET, true, false),
				new Use<>("resolved depth", 0, 0, Role.DEPTH_RESOLVE, BarrierPlannerTest.SAMPLED, true, false));
		final List<Barrier<String>> begin = BarrierPlanner.begin(uses);
		assertEquals(4, begin.size());
		assertEquals(BarrierPlannerTest.COLOR_OUTPUT, begin.get(1).dstStage(), "a resolve writes at the colour output");
		assertEquals(BarrierPlannerTest.FRAGMENT_TESTS, begin.get(2).dstStage());
		assertEquals(Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, begin.get(2).dstAccess());
		assertTrue((begin.get(3).dstStage() & BarrierPlannerTest.COLOR_OUTPUT) != 0, "a depth resolve is a colour output for the specification");
		assertTrue((begin.get(3).dstAccess() & Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT) != 0);
		final List<Barrier<String>> end = BarrierPlanner.end(uses);
		assertEquals(BarrierPlannerTest.FRAGMENT_TESTS | BarrierPlannerTest.COLOR_OUTPUT, end.get(2).srcStage(),
				"the depth is read by its resolve at the colour output");
		assertEquals(Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT, end.get(2).srcAccess());
		assertTrue((end.get(3).srcStage() & BarrierPlannerTest.COLOR_OUTPUT) != 0);
		assertEquals(BarrierPlannerTest.SAMPLED, end.get(3).newLayout());
		assertEquals(BarrierPlannerTest.SHADERS | BarrierPlannerTest.COPIES, end.get(3).dstStage(), "sampled next (cell 9 of apicheck)");
	}

	@Test
	void theRestingScopesFollowTheLayout() {
		final BarrierPlanner.Scope depthTarget = BarrierPlanner.rest(BarrierPlannerTest.TARGET, true);
		assertEquals(BarrierPlannerTest.FRAGMENT_TESTS | BarrierPlannerTest.COLOR_OUTPUT | BarrierPlannerTest.COPIES, depthTarget.stages());
		final BarrierPlanner.Scope copied = BarrierPlanner.rest(Vk.VK_IMAGE_LAYOUT_GENERAL, false);
		assertEquals(BarrierPlannerTest.COPIES, copied.stages());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, copied.access());
		final BarrierPlanner.Scope unknown = BarrierPlanner.rest(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, false);
		assertEquals(Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, unknown.stages(), "anything else stays wide");
	}

	@Test
	void aReadbackTakesTheImageFromRestToTransferSourceAndBack() {
		final Barrier<String> before = BarrierPlanner.beforeCopyOut("image", 2, 1, BarrierPlannerTest.SAMPLED, false);
		assertEquals(2, before.level());
		assertEquals(1, before.layer());
		assertEquals(BarrierPlannerTest.SAMPLED, before.oldLayout());
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, before.newLayout());
		assertEquals(BarrierPlannerTest.SHADERS | BarrierPlannerTest.COPIES, before.srcStage());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, before.dstStage());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT, before.dstAccess());
		final Barrier<String> after = BarrierPlanner.afterCopyOut("image", 2, 1, BarrierPlannerTest.SAMPLED, false);
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, after.oldLayout());
		assertEquals(BarrierPlannerTest.SAMPLED, after.newLayout());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, after.srcStage());
		assertEquals(Vk.VK_ACCESS_2_NONE, after.srcAccess(), "a copy out writes nothing in the image");
	}
}
