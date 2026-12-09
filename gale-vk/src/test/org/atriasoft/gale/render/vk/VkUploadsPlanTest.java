package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.VkUploads.Batch;
import org.atriasoft.gale.render.vk.VkUploads.BufferCopy;
import org.atriasoft.gale.render.vk.VkUploads.ImageBarrier;
import org.atriasoft.gale.render.vk.VkUploads.ImageCopy;
import org.atriasoft.gale.render.vk.VkUploads.Plan;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The barriers and the copies the uploads of a batch write (VkUploads.plan), decided without Vulkan (RENDER_VULKAN.md section 4.4). */
class VkUploadsPlanTest {
	private static final long ALL = Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT;
	private static final long COPY = Vk.VK_PIPELINE_STAGE_2_COPY_BIT;
	private static final long RW = Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT;
	private static final TextureRegion REGION = new TextureRegion(0, 0, 4, 4, 0, 0);
	private static final VkUploads.Staging STAGING = new VkUploads.Staging(1, 0, 16, new HostBuffer(1, null, null));
	/** A slice of the staging ring: no buffer of its own to destroy. */
	private static final VkUploads.Staging RING_SLICE = new VkUploads.Staging(2, 4096, 16, null);
	private static final Set<TextureUsage> SAMPLED = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);

	private static VulkanTexture texture(final String label, final Set<TextureUsage> usage) {
		return new VulkanTexture(null, new TextureDesc(label, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 4, 4, 1, 1, 1, usage), Vk.VK_FORMAT_R8G8B8A8_UNORM, 1, null,
				0);
	}

	private static VulkanBuffer buffer(final String label) {
		return new VulkanBuffer(null, new BufferDesc(label, 64, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), 1, null);
	}

	private static ImageCopy copy(final VulkanTexture texture) {
		return new ImageCopy(texture, VkUploadsPlanTest.REGION, VkUploadsPlanTest.STAGING);
	}

	private static BufferCopy copy(final VulkanBuffer buffer) {
		return new BufferCopy(buffer, 0, 16, VkUploadsPlanTest.STAGING);
	}

	@Test
	void aNewTextureNotCopiedLeavesUndefinedForItsRestingLayoutAndNothingElse() {
		final VulkanTexture fresh = VkUploadsPlanTest.texture("fresh", VkUploadsPlanTest.SAMPLED);
		final Plan plan = VkUploads.plan(new Batch(List.of(fresh), List.of()));
		assertEquals(List.of(new ImageBarrier(fresh, VkUploadsPlanTest.ALL, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_UNDEFINED, VkUploadsPlanTest.ALL, VkUploadsPlanTest.RW,
				Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL)), plan.before());
		assertTrue(plan.after().isEmpty() && plan.steps().isEmpty());
		assertFalse(plan.buffers());
		assertEquals(List.of(fresh), plan.touched());
		assertFalse(fresh.layoutKnown(), "planning marks nothing: the layout is reached once the submission worked");
	}

	@Test
	void aTextureCopiedGoesToTransferDstThenBackToItsRestingLayout() {
		final VulkanTexture fresh = VkUploadsPlanTest.texture("fresh", VkUploadsPlanTest.SAMPLED);
		final ImageCopy copy = VkUploadsPlanTest.copy(fresh);
		final Plan plan = VkUploads.plan(new Batch(List.of(fresh), List.of(copy)));
		assertEquals(List.of(new ImageBarrier(fresh, VkUploadsPlanTest.ALL, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_UNDEFINED, VkUploadsPlanTest.COPY,
				Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)), plan.before());
		assertEquals(List.of(new ImageBarrier(fresh, VkUploadsPlanTest.COPY, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
				VkUploadsPlanTest.ALL, VkUploadsPlanTest.RW, Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL)), plan.after());
		assertEquals(1, plan.steps().size());
		assertSame(copy, plan.steps().get(0).copy());
		assertFalse(plan.steps().get(0).hazard());
		assertFalse(plan.buffers(), "an image copy needs no global barrier");
	}

	@Test
	void aTextureAtItsRestingLayoutWaitsForTheWritesBeforeItAndKeepsItsLayoutAsOldOne() {
		final VulkanTexture known = VkUploadsPlanTest.texture("known", VkUploadsPlanTest.SAMPLED);
		known.layoutReached();
		final Plan plan = VkUploads.plan(new Batch(List.of(), List.of(VkUploadsPlanTest.copy(known))));
		assertEquals(List.of(new ImageBarrier(known, VkUploadsPlanTest.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL, VkUploadsPlanTest.COPY,
				Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)), plan.before());
	}

	@Test
	void theRestingLayoutFollowsTheUsage() {
		final VulkanTexture target = VkUploadsPlanTest.texture("target", EnumSet.of(TextureUsage.COLOR_TARGET));
		final VulkanTexture copyOnly = VkUploadsPlanTest.texture("copy only", EnumSet.of(TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC));
		final Plan plan = VkUploads.plan(new Batch(List.of(target, copyOnly), List.of()));
		assertEquals(Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, plan.before().get(0).newLayout());
		assertEquals(Vk.VK_IMAGE_LAYOUT_GENERAL, plan.before().get(1).newLayout());
		assertEquals(List.of(target, copyOnly), plan.touched(), "in the order the textures were made");
	}

	@Test
	void aBufferCopyAsksForTheGlobalBarriersAndTwoCopiesIntoOneObjectForAHazardBetweenThem() {
		final VulkanBuffer a = VkUploadsPlanTest.buffer("a");
		final VulkanBuffer b = VkUploadsPlanTest.buffer("b");
		final Plan plan = VkUploads.plan(new Batch(List.of(), List.of(VkUploadsPlanTest.copy(a), VkUploadsPlanTest.copy(a), VkUploadsPlanTest.copy(b),
				VkUploadsPlanTest.copy(a), VkUploadsPlanTest.copy(b))));
		assertTrue(plan.buffers());
		assertEquals(List.of(false, true, false, true, false), plan.steps().stream().map(VkUploads.Step::hazard).toList(),
				"a second write into an object written since the last hazard is ordered after it");
		assertTrue(plan.before().isEmpty() && plan.after().isEmpty());
	}

	@Test
	void theObjectsDestroyedSinceAreSkippedButTheirStagingStaysForTheRelease() {
		final VulkanTexture gone = VkUploadsPlanTest.texture("gone", VkUploadsPlanTest.SAMPLED);
		final VulkanTexture kept = VkUploadsPlanTest.texture("kept", VkUploadsPlanTest.SAMPLED);
		final VulkanBuffer goneBuffer = VkUploadsPlanTest.buffer("gone buffer");
		gone.markDestroyed();
		goneBuffer.markDestroyed();
		final Batch batch = new Batch(List.of(gone, kept), List.of(VkUploadsPlanTest.copy(gone), VkUploadsPlanTest.copy(goneBuffer), VkUploadsPlanTest.copy(kept)));
		final Plan plan = VkUploads.plan(batch);
		assertEquals(List.of(kept), plan.touched());
		assertEquals(1, plan.steps().size());
		assertFalse(plan.buffers(), "the only buffer copy is of a destroyed buffer");
		assertEquals(3, batch.staging().size());
	}

	@Test
	void aTextureMadeAttachedAndDestroyedInTheFrameIsKeptByThePlanOfThatFrame() {
		// the limit case of R6.3: made, attached to a pass and given to destroyLater in frame 7; its pass expects it at its
		// resting layout, so the uploads of frame 7 still bring it there from UNDEFINED (it lives until frame 9 begins)
		final VulkanTexture inFrame = VkUploadsPlanTest.texture("in frame", VkUploadsPlanTest.SAMPLED);
		final VulkanTexture before = VkUploadsPlanTest.texture("before", VkUploadsPlanTest.SAMPLED);
		inFrame.markDestroyed();
		inFrame.retiredAt(7);
		before.markDestroyed();
		before.retiredAt(6);
		final Batch batch = new Batch(List.of(inFrame, before), List.of(VkUploadsPlanTest.copy(before)));
		final Plan plan = VkUploads.plan(batch, 7);
		assertEquals(List.of(inFrame), plan.touched(), "the one destroyed before frame 7 began is gone when frame 8 begins");
		assertEquals(Vk.VK_IMAGE_LAYOUT_UNDEFINED, plan.before().get(0).oldLayout());
		assertEquals(Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL, plan.before().get(0).newLayout());
		assertTrue(plan.steps().isEmpty());
		assertTrue(VkUploads.plan(batch, 8).touched().isEmpty(), "a later frame skips both");
		assertTrue(VkUploads.plan(batch).touched().isEmpty(), "outside a frame, every destroyed object is skipped");
	}

	@Test
	void theSlicesOfTheStagingRingAreNotReleasedWithTheBatch() {
		final VulkanBuffer target = VkUploadsPlanTest.buffer("in frame");
		final Batch batch = new Batch(List.of(), List.of(new BufferCopy(target, 0, 16, VkUploadsPlanTest.RING_SLICE), VkUploadsPlanTest.copy(target)));
		assertEquals(List.of(VkUploadsPlanTest.STAGING.owned()), batch.staging(), "only the buffer of its own");
		assertEquals(2, VkUploads.plan(batch).steps().size());
	}
}
