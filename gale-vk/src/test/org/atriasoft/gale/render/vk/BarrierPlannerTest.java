package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.vk.BarrierPlanner.Barrier;
import org.atriasoft.gale.render.vk.BarrierPlanner.Command;
import org.atriasoft.gale.render.vk.BarrierPlanner.Role;
import org.atriasoft.gale.render.vk.BarrierPlanner.Sub;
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

	/** Replay barriers on the layouts of (image, level, layer): each must start from the layout the subresource is in (UNDEFINED drops it). */
	private static void apply(final Map<String, Integer> layouts, final List<Barrier<String>> barriers) {
		for (final Barrier<String> barrier : barriers) {
			for (int layer = barrier.layer(); layer < barrier.layer() + barrier.layerCount(); layer++) {
				final String key = barrier.image() + ":" + barrier.level() + ":" + layer;
				if (barrier.oldLayout() != BarrierPlannerTest.UNDEFINED) {
					assertEquals(layouts.get(key), barrier.oldLayout(), "the barrier of " + key + " starts from the layout it is in");
				}
				layouts.put(key, barrier.newLayout());
			}
		}
	}

	private static Sub<String> sub(final String image, final int level, final int layer, final int rest) {
		return new Sub<>(image, level, layer, rest, false);
	}

	@Test
	void aCopyTakesTheSourceToTransferSourceAndTheTargetToTransferTargetAndBackToRest() {
		final Sub<String> source = BarrierPlannerTest.sub("source", 0, 0, BarrierPlannerTest.SAMPLED);
		final Sub<String> target = BarrierPlannerTest.sub("target", 3, 1, BarrierPlannerTest.TARGET);
		final List<Barrier<String>> before = BarrierPlanner.beforeTransfer(Command.COPY, source, target);
		assertEquals(2, before.size());
		assertEquals(BarrierPlannerTest.SAMPLED, before.get(0).oldLayout());
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, before.get(0).newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT, before.get(0).dstAccess());
		assertEquals(BarrierPlannerTest.TARGET, before.get(1).oldLayout(), "the target keeps what it holds (the copy writes a rectangle)");
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, before.get(1).newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before.get(1).dstAccess());
		assertEquals(3, before.get(1).level());
		assertEquals(1, before.get(1).layer());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, before.get(1).dstStage());
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.TARGET, false).stages(), before.get(1).srcStage(), "waits for what may use it at rest");
		assertEquals(Vk.VK_ACCESS_2_NONE, before.get(1).srcAccess());
		final List<Barrier<String>> after = BarrierPlanner.afterTransfer(Command.COPY, source, target);
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, after.get(0).oldLayout());
		assertEquals(BarrierPlannerTest.SAMPLED, after.get(0).newLayout());
		assertEquals(Vk.VK_ACCESS_2_NONE, after.get(0).srcAccess(), "the source was only read");
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, after.get(1).oldLayout());
		assertEquals(BarrierPlannerTest.TARGET, after.get(1).newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, after.get(1).srcAccess(), "the target's writes are made available");
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.TARGET, false).stages(), after.get(1).dstStage());
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.TARGET, false).access(), after.get(1).dstAccess());
		final Map<String, Integer> layouts = new HashMap<>(Map.of("source:0:0", BarrierPlannerTest.SAMPLED, "target:3:1", BarrierPlannerTest.TARGET));
		BarrierPlannerTest.apply(layouts, before);
		BarrierPlannerTest.apply(layouts, after);
		assertEquals(Map.of("source:0:0", BarrierPlannerTest.SAMPLED, "target:3:1", BarrierPlannerTest.TARGET), layouts, "back at rest");
	}

	@Test
	void aBlitUsesTheBlitStageAndTwoLevelsOfOneImageAreTwoSubresources() {
		final List<Barrier<String>> before = BarrierPlanner.beforeTransfer(Command.BLIT, BarrierPlannerTest.sub("image", 0, 0, BarrierPlannerTest.SAMPLED),
				BarrierPlannerTest.sub("image", 1, 0, BarrierPlannerTest.SAMPLED));
		assertEquals(2, before.size(), "one barrier per subresource");
		assertEquals(Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, before.get(0).dstStage());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, before.get(1).dstStage());
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, before.get(0).newLayout());
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, before.get(1).newLayout());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, BarrierPlanner.afterTransfer(Command.BLIT, BarrierPlannerTest.sub("image", 0, 0, BarrierPlannerTest.SAMPLED),
				BarrierPlannerTest.sub("image", 1, 0, BarrierPlannerTest.SAMPLED)).get(1).srcStage());
	}

	@Test
	void aSubresourceThatIsBothSourceAndTargetGoesToGeneralAndBack() {
		final Sub<String> both = BarrierPlannerTest.sub("atlas", 0, 2, BarrierPlannerTest.SAMPLED);
		final List<Barrier<String>> before = BarrierPlanner.beforeTransfer(Command.COPY, both, both);
		assertEquals(1, before.size());
		assertEquals(Vk.VK_IMAGE_LAYOUT_GENERAL, before.get(0).newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before.get(0).dstAccess());
		final List<Barrier<String>> after = BarrierPlanner.afterTransfer(Command.COPY, both, both);
		assertEquals(1, after.size());
		assertEquals(Vk.VK_IMAGE_LAYOUT_GENERAL, after.get(0).oldLayout());
		assertEquals(BarrierPlannerTest.SAMPLED, after.get(0).newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, after.get(0).srcAccess());
	}

	@Test
	void anUploadAmongTheCommandsTakesTheSubresourceToTransferTargetKeepingItsContentAndBackToRest() {
		final Sub<String> target = BarrierPlannerTest.sub("atlas", 0, 0, BarrierPlannerTest.SAMPLED);
		final Barrier<String> before = BarrierPlanner.beforeUpload(target);
		assertEquals(BarrierPlannerTest.SAMPLED, before.oldLayout(), "a region is written: the rest of the level is kept");
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, before.newLayout());
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, before.dstStage());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before.dstAccess());
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.SAMPLED, false).stages(), before.srcStage(), "waits for what may use it at rest (a blit that read it)");
		assertEquals(1, before.layerCount());
		final Barrier<String> after = BarrierPlanner.afterUpload(target);
		assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, after.oldLayout());
		assertEquals(BarrierPlannerTest.SAMPLED, after.newLayout());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, after.srcAccess(), "the upload's writes are made available");
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.SAMPLED, false).stages(), after.dstStage(), "to the shaders and the copies that follow");
		assertEquals(BarrierPlanner.rest(BarrierPlannerTest.SAMPLED, false).access(), after.dstAccess());
	}

	@Test
	void aMipChainReadsEachLevelInTransferSourceAfterWritingItAndEndsAtRest() {
		for (final int levels : new int[] { 2, 3, 7 }) {
			for (final int layers : new int[] { 1, 3, 6 }) {
				final Map<String, Integer> layouts = new HashMap<>();
				for (int level = 0; level < levels; level++) {
					for (int layer = 0; layer < layers; layer++) {
						layouts.put("chain:" + level + ":" + layer, BarrierPlannerTest.SAMPLED);
					}
				}
				final List<Barrier<String>> before = BarrierPlanner.beforeMips("chain", layers, levels, BarrierPlannerTest.SAMPLED);
				assertEquals(levels, before.size(), "one barrier per level, whatever the layers");
				assertEquals(BarrierPlannerTest.SAMPLED, before.get(0).oldLayout(), "level 0 is the source: its content is kept");
				assertEquals(BarrierPlannerTest.UNDEFINED, before.get(1).oldLayout(), "the other levels are overwritten");
				for (final Barrier<String> barrier : before) {
					assertEquals(0, barrier.layer());
					assertEquals(layers, barrier.layerCount(), "every layer at once");
				}
				BarrierPlannerTest.apply(layouts, before);
				for (int level = 1; level < levels; level++) {
					for (int layer = 0; layer < layers; layer++) {
						assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, layouts.get("chain:" + (level - 1) + ":" + layer),
								"the blit of level " + level + " reads level " + (level - 1) + ", layer " + layer);
						assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, layouts.get("chain:" + level + ":" + layer), "and writes level " + level);
					}
					final List<Barrier<String>> after = BarrierPlanner.afterMipBlit("chain", layers, level, levels, BarrierPlannerTest.SAMPLED);
					assertEquals(layers, after.get(0).layerCount());
					assertEquals(layers, after.get(1).layerCount());
					assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, after.get(1).srcAccess(), "the level written is made available");
					assertEquals(Vk.VK_PIPELINE_STAGE_2_BLIT_BIT, after.get(1).srcStage());
					if (level < levels - 1) {
						assertEquals(Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, after.get(1).newLayout(), "the next blit reads it");
						assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT, after.get(1).dstAccess());
					} else {
						assertEquals(BarrierPlannerTest.SAMPLED, after.get(1).newLayout(), "the last level goes back to rest");
						assertEquals(BarrierPlanner.rest(BarrierPlannerTest.SAMPLED, false).stages(), after.get(1).dstStage());
					}
					BarrierPlannerTest.apply(layouts, after);
				}
				for (int level = 0; level < levels; level++) {
					for (int layer = 0; layer < layers; layer++) {
						assertEquals(BarrierPlannerTest.SAMPLED, layouts.get("chain:" + level + ":" + layer), "level " + level + ", layer " + layer + " is back at rest");
					}
				}
			}
		}
	}

	@Test
	void aCopyBetweenBuffersWaitsForTheUsersOfBothAndFeedsTheDrawsThatFollow() {
		final BarrierPlanner.MemoryBarrier before = BarrierPlanner.beforeBufferCopy();
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, before.dstStage());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_READ_BIT | Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before.dstAccess());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, before.srcAccess(), "earlier copies and uploads wrote");
		assertTrue((before.srcStage() & Vk.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT) != 0, "draws of the frames in flight read as vertices and indices");
		assertTrue((before.srcStage() & Vk.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT) != 0, "and as blocks");
		final BarrierPlanner.MemoryBarrier after = BarrierPlanner.afterBufferCopy();
		assertEquals(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, after.srcStage());
		assertEquals(Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, after.srcAccess());
		assertTrue((after.dstAccess() & Vk.VK_ACCESS_2_INDEX_READ_BIT) != 0 && (after.dstAccess() & Vk.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT) != 0
				&& (after.dstAccess() & Vk.VK_ACCESS_2_UNIFORM_READ_BIT) != 0);
	}
}
