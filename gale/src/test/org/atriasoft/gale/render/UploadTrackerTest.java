package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/** What {@link UploadTracker} tells a backend that defers its uploads: whether one follows a copy of the frame, byte by byte and texel by texel. */
class UploadTrackerTest {
	private final NullDevice device = new NullDevice();
	private final UploadTracker tracker = new UploadTracker();

	private GpuBuffer buffer(final String label) {
		return this.device.createBuffer(new BufferDesc(label, 256, EnumSet.of(BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST), BufferUpdate.DYNAMIC), null);
	}

	private GpuTexture texture(final String label) {
		return this.device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 32, 32, 2, 3, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
	}

	@Test
	void theRefusalsOfTheRulesOfTheFrameAreOfTheirOwnType() {
		final GpuBuffer buffer = this.buffer("twice");
		this.tracker.onUpload(buffer, 0, 16);
		assertThrows(FrameRuleException.class, () -> this.tracker.onUpload(buffer, 8, 16), "the same bytes written twice in a frame");
		final GpuBuffer drawn = this.buffer("drawn");
		this.tracker.onDraw(drawn);
		assertThrows(FrameRuleException.class, () -> this.tracker.onUpload(drawn, 0, 16), "a buffer drawn in the frame is written in the next");
		final GpuTexture texture = this.texture("twice");
		this.tracker.onUpload(texture, new TextureRegion(0, 0, 8, 8, 0, 0));
		assertThrows(FrameRuleException.class, () -> this.tracker.onUpload(texture, new TextureRegion(4, 4, 8, 8, 0, 0)));
		assertTrue(new FrameRuleException("x") instanceof IllegalStateException, "the callers that catch IllegalStateException keep working");
	}

	@Test
	void aBufferUploadIsOrderedOnlyWhenACopyTouchedItsBytes() {
		final GpuBuffer buffer = this.buffer("ordered");
		assertFalse(this.tracker.onUpload(buffer, 0, 16), "nothing copied yet");
		this.tracker.onCopy(buffer, 64, 32);
		assertFalse(this.tracker.onUpload(buffer, 16, 48), "bytes 16..64 end where the copy starts");
		assertFalse(this.tracker.onUpload(buffer, 96, 8), "bytes 96..104 start where it ends");
		assertTrue(this.tracker.onUpload(buffer, 80, 8), "bytes 80..88 are inside the copied range");
		assertTrue(this.tracker.onUpload(buffer, 95, 1), "the last byte of the copied range");
		assertFalse(this.tracker.onUpload(buffer, 200, 0), "nothing written is in no one's way");
		this.tracker.frameEnded();
		assertFalse(this.tracker.onUpload(buffer, 80, 8), "a new frame starts from scratch");
	}

	@Test
	void aTextureUploadIsOrderedOnlyWhenACopyTouchedItsTexelsOfThatLevelAndLayer() {
		final GpuTexture texture = this.texture("ordered");
		this.tracker.onCopy(texture, new TextureRegion(0, 0, 16, 16, 0, 1));
		assertFalse(this.tracker.onUpload(texture, new TextureRegion(0, 0, 16, 16, 0, 0)), "another layer");
		assertFalse(this.tracker.onUpload(texture, new TextureRegion(0, 0, 8, 8, 1, 1)), "another level");
		assertFalse(this.tracker.onUpload(texture, new TextureRegion(16, 0, 16, 16, 0, 1)), "the same layer, the next texels");
		assertTrue(this.tracker.onUpload(texture, new TextureRegion(14, 14, 2, 2, 0, 1)), "the corner of the copied rectangle");
	}

	private GpuTexture target(final String label) {
		return this.device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
	}

	private RenderPassDesc pass(final GpuTexture target, final Runnable onInterrupt) {
		return new RenderPassDesc("pass", List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null,
				null, onInterrupt);
	}

	@Test
	void anUploadThatFollowsACopyIsRefusedInAPassThatCannotBeInterruptedAndTheRefusalRecordsNothing() {
		final GpuBuffer buffer = this.buffer("pass");
		final FrameRules rules = new FrameRules(this.device.capabilities(), 1, this.tracker, new RenderThreadGuard());
		this.tracker.onCopy(buffer, 0, 32);
		final PassRules open = rules.beginPass(this.pass(this.target("ordinary"), null));
		final IllegalStateException refused = assertThrows(IllegalStateException.class, () -> this.tracker.onUpload(buffer, 8, 8));
		assertTrue(refused.getMessage().contains("pass is open") && refused.getMessage().contains("close the pass 'pass'"), refused.getMessage());
		assertFalse(this.tracker.onUpload(buffer, 64, 8), "bytes the copy did not touch are not ordered: they wait for the passes as always");
		open.end();
		assertTrue(this.tracker.onUpload(buffer, 8, 8), "the pass is over, and the refused call left no range behind");
	}

	@Test
	void anUploadThatFollowsACopyEndsAnInterruptiblePassAsTheCopyDid() {
		final GpuBuffer buffer = this.buffer("interrupted");
		final GpuTexture texture = this.texture("interrupted texture");
		final FrameRules rules = new FrameRules(this.device.capabilities(), 1, this.tracker, new RenderThreadGuard());
		final AtomicInteger interruptions = new AtomicInteger();
		final GpuTexture side = this.target("side");
		this.tracker.onCopy(buffer, 0, 32);
		this.tracker.onCopy(texture, new TextureRegion(0, 0, 16, 16, 0, 0));
		rules.beginPass(this.pass(side, interruptions::incrementAndGet));
		assertFalse(this.tracker.onUpload(buffer, 64, 8), "bytes no copy touched: the pass stays open, the upload waits for the passes");
		assertFalse(this.tracker.onUpload(texture, new TextureRegion(0, 0, 16, 16, 1, 0)), "another level of the texture");
		assertEquals(0, interruptions.get());
		assertTrue(this.tracker.onUpload(buffer, 8, 8), "after the copy");
		assertEquals(1, interruptions.get(), "the pass was ended and its owner told");
		// the next pass opens without the refusal of a pass left open
		final PassRules again = rules.beginPass(this.pass(side, interruptions::incrementAndGet));
		assertTrue(this.tracker.onUpload(texture, new TextureRegion(4, 4, 4, 4, 0, 0)), "a texture follows the same rule");
		assertEquals(2, interruptions.get());
		assertFalse(again.end(), "an interrupted pass is already ended");
	}
}
