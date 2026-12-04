package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.util.List;

import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureRegion;
import org.junit.jupiter.api.Test;

/** The once-per-frame upload rule, for the buffers a draw reads and for the textures it samples. */
class UploadRulesTest {
	private static final TextureRegion TOP_LEFT = new TextureRegion(0, 0, 4, 4, 0, 0);
	private static final TextureRegion BOTTOM_RIGHT = new TextureRegion(8, 8, 4, 4, 0, 0);

	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	@Test
	void aDynamicUniformBufferDrawnInAFrameIsNotUploadedInThatFrame() {
		final GpuBuffer dynamic = this.fx.buffer("dyn", 256, BufferUpdate.DYNAMIC, BufferUsage.UNIFORM);
		final ResourceSet set1 = this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, dynamic, 0)));
		final MemorySegment data = MemorySegment.ofArray(new byte[16]);
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(dynamic, 0, data), "before the draws");
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.bindSet(1, set1);
				assertDoesNotThrow(() -> this.device.upload(this.fx.buffer("other", 16, BufferUpdate.DYNAMIC, BufferUsage.VERTEX), 0, data));
				pass.draw(3, 0);
			}
			assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, data), "drawn as a block of set 1");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(dynamic, 0, data), "next frame");
		}
	}

	@Test
	void aBufferIsUploadedOncePerRangeAndNeverAfterBeingDrawn() {
		final GpuBuffer dynamic = this.fx.buffer("ranges", 256, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		final MemorySegment sixteen = MemorySegment.ofArray(new byte[16]);
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(dynamic, 0, sixteen));
			assertDoesNotThrow(() -> this.device.upload(dynamic, 16, sixteen), "the next 16 bytes: another range of the buffer");
			assertDoesNotThrow(() -> this.device.upload(dynamic, 128, sixteen), "a gap in between");
			final IllegalStateException overlap = assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 8, sixteen),
					"bytes 8..24 overlap the first two");
			assertTrue(overlap.getMessage().contains("overlap"), overlap.getMessage());
			assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, MemorySegment.ofArray(new byte[1])), "the first byte again");
			assertDoesNotThrow(() -> this.device.upload(dynamic, 8, MemorySegment.ofArray(new byte[0])), "nothing written, nothing in the way, even inside a range");
			assertDoesNotThrow(() -> this.device.upload(dynamic, 100, MemorySegment.ofArray(new byte[28])), "bytes 100..128 end where the third range starts");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(dynamic, 0, sixteen), "a new frame, a new right to upload");
		}
	}

	@Test
	void aTextureIsUploadedOncePerRegionAndNeverAfterBeingSampled() {
		final MemorySegment pixels = MemorySegment.ofArray(new byte[4 * 4 * 4]);
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(this.fx.albedo, TOP_LEFT, pixels));
			assertDoesNotThrow(() -> this.device.upload(this.fx.albedo, BOTTOM_RIGHT, pixels), "another region of the atlas");
			assertThrows(IllegalStateException.class, () -> this.device.upload(this.fx.albedo, new TextureRegion(2, 2, 4, 4, 0, 0), pixels),
					"overlaps the first upload of the frame");
			assertThrows(IllegalStateException.class, () -> this.device.upload(this.fx.albedo, TOP_LEFT, pixels), "same region twice");
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.draw(3, 0);
			}
			assertThrows(IllegalStateException.class, () -> this.device.upload(this.fx.albedo, new TextureRegion(4, 4, 2, 2, 0, 0),
					MemorySegment.ofArray(new byte[2 * 2 * 4])), "the draw sampled the texture");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(this.fx.albedo, TOP_LEFT, pixels), "a new frame, a new right to upload");
		}
	}
}
