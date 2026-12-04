package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.Set;

import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.junit.jupiter.api.Test;

/**
 * What every backend refuses the same way in copies, blits and mip chains (FrameRules, UploadTracker): what Vulkan cannot do while
 * GL can, in the words of the rules, whatever the backend that runs them.
 */
class TransferRulesTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	/** The null capabilities, but RGBA16F cannot be blitted linearly and R32F cannot be blitted at all. */
	private static NullDevice limitedDevice() {
		final DeviceCapabilities base = NullDevice.defaultCapabilities();
		final Set<TextureFormat> noR32 = EnumSet.allOf(TextureFormat.class);
		noR32.remove(TextureFormat.R32F);
		final Set<TextureFormat> linear = EnumSet.of(TextureFormat.RGBA8, TextureFormat.R8, TextureFormat.RG8, TextureFormat.RGBA8_SRGB, TextureFormat.BGRA8);
		return new NullDevice(new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(), base.maxTextureSize(),
				base.maxSamples(), base.maxPushConstantBytes(), base.maxUniformBlockBytes(), base.uniformOffsetAlignment(), base.maxSamplersPerStage(), true, true,
				true, 16f, base.colorTargetFormats(), base.depthFormats(), base.depthResolves(), base.sampleCounts(), base.blendableFormats(), noR32, noR32,
				linear));
	}

	private static TextureDesc chain(final String label, final TextureFormat format) {
		return new TextureDesc(label, TextureKind.TEXTURE_2D, format, 16, 16, 1, 0, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST));
	}

	@Test
	void aBlitNeedsTheFormatsToBlitAndToFilter() {
		final NullDevice limited = TransferRulesTest.limitedDevice();
		final RenderFixture lfx = new RenderFixture(limited);
		final GpuTexture half = lfx.texture("half", TextureFormat.RGBA16F, 16, 16, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture half2 = lfx.texture("half2", TextureFormat.RGBA16F, 8, 8, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture single = lfx.texture("single", TextureFormat.R32F, 16, 16, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture single2 = lfx.texture("single2", TextureFormat.R32F, 8, 8, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture rgba = lfx.texture("rgba", TextureFormat.RGBA8, 8, 8, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		try (Frame frame = limited.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final PixelRect big = new PixelRect(0, 0, 16, 16);
			final PixelRect small = new PixelRect(0, 0, 8, 8);
			assertDoesNotThrow(() -> encoder.blit(TextureView.of(half), big, TextureView.of(half2), small, Filter.NEAREST), "NEAREST reads any blittable format");
			final IllegalArgumentException linearRefused = assertThrows(IllegalArgumentException.class,
					() -> encoder.blit(TextureView.of(half), big, TextureView.of(half2), small, Filter.LINEAR), "no linear filter for RGBA16F");
			assertTrue(linearRefused.getMessage().contains("RGBA16F") && linearRefused.getMessage().contains("LINEAR"), linearRefused.getMessage());
			final IllegalArgumentException sourceRefused = assertThrows(IllegalArgumentException.class,
					() -> encoder.blit(TextureView.of(single), big, TextureView.of(single2), small, Filter.NEAREST), "R32F is not blitted");
			assertTrue(sourceRefused.getMessage().contains("source") && sourceRefused.getMessage().contains("R32F"), sourceRefused.getMessage());
			final IllegalArgumentException targetRefused = assertThrows(IllegalArgumentException.class,
					() -> encoder.blit(TextureView.of(rgba), small, TextureView.of(single2), small, Filter.NEAREST), "R32F is not a blit target");
			assertTrue(targetRefused.getMessage().contains("target"), targetRefused.getMessage());
		}
		assertThrows(IllegalArgumentException.class, () -> {
			try (Frame frame = limited.beginFrame()) {
				frame.encoder().generateMipmaps(limited.createTexture(TransferRulesTest.chain("halfChain", TextureFormat.RGBA16F)));
			}
		}, "a chain is LINEAR blits: RGBA16F has none here");
		try (Frame frame = limited.beginFrame()) {
			assertDoesNotThrow(() -> frame.encoder().generateMipmaps(limited.createTexture(TransferRulesTest.chain("rgbaChain", TextureFormat.RGBA8))));
		}
		assertTrue(limited.capabilities().supportsMipmaps(TextureFormat.RGBA8));
		assertTrue(!limited.capabilities().supportsMipmaps(TextureFormat.RGBA16F));
		assertTrue(!limited.capabilities().supportsMipmaps(TextureFormat.DEPTH32F), "never depth");
		assertTrue(limited.capabilities().supportsBlit(TextureFormat.RGBA16F, TextureFormat.RGBA16F, Filter.NEAREST));
		assertTrue(!limited.capabilities().supportsBlit(TextureFormat.DEPTH32F, TextureFormat.DEPTH32F, Filter.LINEAR), "depth is NEAREST");
	}

	@Test
	void theWindowIsTheTargetOfABlitAndNeitherASourceNorTheTargetOfACopy() {
		this.device.setWindowSize(32, 32);
		final GpuTexture other = this.fx.texture("other", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture half = this.fx.texture("half", TextureFormat.RGBA8, 16, 16, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final TextureView window = frame.window().color();
			final PixelRect whole = new PixelRect(0, 0, 32, 32);
			final IllegalArgumentException source = assertThrows(IllegalArgumentException.class,
					() -> encoder.blit(window, whole, TextureView.of(other), whole, Filter.NEAREST));
			assertTrue(source.getMessage().contains("window") && source.getMessage().contains("source"), source.getMessage());
			assertThrows(IllegalArgumentException.class, () -> encoder.copyTexture(window, whole, TextureView.of(other), 0, 0), "not a source of a copy");
			final IllegalArgumentException copy = assertThrows(IllegalArgumentException.class, () -> encoder.copyTexture(TextureView.of(other), whole, window, 0, 0),
					"not the target of a copy");
			assertTrue(copy.getMessage().contains("window") && copy.getMessage().contains("blit"), copy.getMessage());
			assertDoesNotThrow(() -> encoder.blit(TextureView.of(other), whole, window, whole, Filter.NEAREST), "the whole window");
			assertDoesNotThrow(() -> encoder.blit(TextureView.of(half), new PixelRect(0, 0, 16, 16), window, new PixelRect(8, 8, 16, 16), Filter.NEAREST),
					"a rectangle of the window");
			assertDoesNotThrow(() -> encoder.blit(TextureView.of(half), new PixelRect(0, 0, 16, 16), window, whole, Filter.LINEAR), "scaled up");
			assertThrows(IllegalArgumentException.class, () -> encoder.blit(TextureView.of(half), new PixelRect(0, 0, 16, 16), window, new PixelRect(24, 24, 16, 16),
					Filter.NEAREST), "past the window");
		}
	}

	@Test
	void twoRectanglesOfOneSubresourceMustNotTouch() {
		final GpuTexture both = this.fx.texture("both", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final TextureView view = TextureView.of(both);
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			assertDoesNotThrow(() -> encoder.copyTexture(view, new PixelRect(0, 0, 16, 16), view, 16, 16), "the corners");
			assertDoesNotThrow(() -> encoder.blit(view, new PixelRect(0, 0, 16, 16), view, new PixelRect(16, 0, 16, 16), Filter.NEAREST), "side by side");
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
					() -> encoder.copyTexture(view, new PixelRect(0, 0, 16, 16), view, 8, 8));
			assertTrue(refused.getMessage().contains("overlap"), refused.getMessage());
			assertThrows(IllegalArgumentException.class, () -> encoder.blit(view, new PixelRect(0, 0, 16, 16), view, new PixelRect(8, 8, 16, 16), Filter.LINEAR));
		}
	}

	@Test
	void aLinearBlitWithinOneSubresourceIsRefusedEvenWhenTheRectanglesAreApart() {
		final GpuTexture both = this.fx.texture("both", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture layers = this.device.createTexture(new TextureDesc("layers", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 16, 16, 2, 1, 1,
				EnumSet.of(TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
		final TextureView view = TextureView.of(both);
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
					() -> encoder.blit(view, new PixelRect(0, 0, 16, 16), view, new PixelRect(16, 0, 8, 8), Filter.LINEAR), "a shared edge: the filter reads across it");
			assertTrue(refused.getMessage().contains("LINEAR") && refused.getMessage().contains("NEAREST"), refused.getMessage());
			assertThrows(IllegalArgumentException.class, () -> encoder.blit(view, new PixelRect(0, 0, 8, 8), view, new PixelRect(20, 20, 4, 4), Filter.LINEAR),
					"even far apart: one rule, no case");
			assertDoesNotThrow(() -> encoder.blit(view, new PixelRect(0, 0, 8, 8), view, new PixelRect(20, 20, 4, 4), Filter.NEAREST), "NEAREST reads the texel it names");
			assertDoesNotThrow(() -> encoder.blit(new TextureView(layers, 0, 0), new PixelRect(0, 0, 16, 16), new TextureView(layers, 0, 1),
					new PixelRect(0, 0, 8, 8), Filter.LINEAR), "two layers are two subresources");
		}
	}

	@Test
	void anUploadAfterACopyOfTheSameFrameIsAllowedBetweenThePassesAndRefusedInsideOne() {
		final GpuBuffer from = this.fx.buffer("from", 64, BufferUpdate.DYNAMIC, BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST);
		final GpuBuffer to = this.fx.buffer("to", 64, BufferUpdate.DYNAMIC, BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST);
		final MemorySegment bytes = MemorySegment.ofArray(new byte[16]);
		final GpuTexture tex = this.fx.texture("tex", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final GpuTexture dst = this.fx.texture("dst", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		final MemorySegment pixels = MemorySegment.ofArray(new byte[16 * 16 * 4]);
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(from, 0, bytes), "an upload before the copy");
			frame.encoder().copyBuffer(from, 0, to, 0, 16);
			assertDoesNotThrow(() -> this.device.upload(to, 0, bytes), "bytes the copy wrote: the upload follows it, in order");
			assertDoesNotThrow(() -> this.device.upload(from, 16, bytes), "bytes 16..32: the copy read 0..16 only");
			final IllegalStateException twice = assertThrows(IllegalStateException.class, () -> this.device.upload(to, 8, bytes), "bytes 8..24 overlap the upload that just followed");
			assertTrue(twice.getMessage().contains("overlap"), twice.getMessage());
			frame.encoder().copyTexture(TextureView.of(tex), new PixelRect(0, 0, 16, 16), TextureView.of(dst), 16, 16);
			assertDoesNotThrow(() -> this.device.upload(dst, new TextureRegion(0, 0, 16, 16, 0, 0), pixels), "texels the copy did not touch");
			assertDoesNotThrow(() -> this.device.upload(dst, new TextureRegion(16, 16, 16, 16, 0, 0), pixels), "texels the copy wrote");
			assertDoesNotThrow(() -> this.device.upload(tex, new TextureRegion(0, 0, 16, 16, 0, 0), pixels), "texels the copy read");
			assertThrows(IllegalStateException.class, () -> this.device.upload(tex, new TextureRegion(8, 8, 16, 16, 0, 0), pixels), "overlaps the upload just made");
		}
		final GpuBuffer inPass = this.fx.buffer("inPass", 64, BufferUpdate.DYNAMIC, BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST, BufferUsage.VERTEX);
		try (Frame frame = this.device.beginFrame()) {
			frame.encoder().copyBuffer(inPass, 0, from, 0, 16);
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				final IllegalStateException refused = assertThrows(IllegalStateException.class, () -> this.device.upload(inPass, 0, bytes),
						"a pass is open: nothing can be copied into it");
				assertTrue(refused.getMessage().contains("pass is open"), refused.getMessage());
				assertDoesNotThrow(() -> this.device.upload(inPass, 32, bytes), "bytes the copy did not touch: before the passes, as always");
			}
			assertDoesNotThrow(() -> this.device.upload(inPass, 0, bytes), "the pass is closed, and the refusal recorded nothing");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(to, 0, bytes), "the next frame starts from scratch");
		}
	}

	@Test
	void anUploadAfterTheMipChainOfTheSameFrameIsAllowed() {
		final GpuTexture chain = this.device.createTexture(TransferRulesTest.chain("chain", TextureFormat.RGBA8));
		final MemorySegment pixels = MemorySegment.ofArray(new byte[16 * 16 * 4]);
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(chain, new TextureRegion(0, 0, 8, 16, 0, 0), MemorySegment.ofArray(new byte[8 * 16 * 4])), "level 0, a first part");
			frame.encoder().generateMipmaps(chain);
			assertDoesNotThrow(() -> this.device.upload(chain, new TextureRegion(8, 0, 8, 16, 0, 0), MemorySegment.ofArray(new byte[8 * 16 * 4])),
					"the rest of level 0, after the chain read it");
			frame.encoder().generateMipmaps(chain);
			assertThrows(IllegalStateException.class, () -> this.device.upload(chain, new TextureRegion(0, 0, 16, 16, 0, 0), pixels), "level 0 was uploaded");
			assertDoesNotThrow(() -> this.device.upload(chain, new TextureRegion(0, 0, 4, 4, 2, 0), MemorySegment.ofArray(new byte[64])), "a level of the chain");
		}
	}
}
