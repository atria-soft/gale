package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** A blending pipeline is refused in a pass whose colour attachment the device cannot blend into (DeviceCapabilities.blendableFormats). */
class BlendTargetTest {
	/** The null device, but RGBA16F is a colour target that does not blend (an integer or float format of a real device). */
	private static DeviceCapabilities withoutBlendOnFloat() {
		final DeviceCapabilities base = NullDevice.defaultCapabilities();
		final EnumSet<TextureFormat> blendable = EnumSet.copyOf(base.colorTargetFormats());
		blendable.remove(TextureFormat.RGBA16F);
		return new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(), base.maxTextureSize(), base.maxSamples(),
				base.maxPushConstantBytes(), base.maxUniformBlockBytes(), base.uniformOffsetAlignment(), base.maxSamplersPerStage(), base.wireframe(),
				base.wideLines(), base.depthBiasClamp(), base.maxAnisotropy(), base.colorTargetFormats(), base.depthFormats(), base.depthResolves(),
				base.sampleCounts(), blendable);
	}

	@Test
	void glAndNullBlendIntoEveryColorTarget() {
		final DeviceCapabilities caps = NullDevice.defaultCapabilities();
		assertEquals(caps.colorTargetFormats(), caps.blendableFormats());
		for (final TextureFormat format : caps.colorTargetFormats()) {
			assertTrue(caps.supportsBlend(format), format.toString());
		}
		assertFalse(caps.supportsBlend(TextureFormat.DEPTH24), "a depth format is no colour target");
	}

	@Test
	void blendableFormatsAreColorTargets() {
		final DeviceCapabilities base = NullDevice.defaultCapabilities();
		assertThrows(IllegalArgumentException.class, () -> new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(),
				base.maxTextureSize(), base.maxSamples(), base.maxPushConstantBytes(), base.maxUniformBlockBytes(), base.uniformOffsetAlignment(),
				base.maxSamplersPerStage(), base.wireframe(), base.wideLines(), base.depthBiasClamp(), base.maxAnisotropy(), EnumSet.of(TextureFormat.RGBA8),
				base.depthFormats(), base.depthResolves(), base.sampleCounts(), EnumSet.of(TextureFormat.RGBA8, TextureFormat.R32F)));
	}

	@Test
	void theRuleRefusesBlendingOnlyIntoANonBlendableTarget() {
		final DeviceCapabilities caps = BlendTargetTest.withoutBlendOnFloat();
		assertDoesNotThrow(() -> RenderRules.checkBlendTarget(caps, BlendState.ALPHA, List.of(TextureFormat.RGBA8, TextureFormat.BGRA8), "p"));
		assertDoesNotThrow(() -> RenderRules.checkBlendTarget(caps, BlendState.OPAQUE, List.of(TextureFormat.RGBA16F), "p"), "no blending: any target");
		assertDoesNotThrow(() -> RenderRules.checkBlendTarget(caps, BlendState.ALPHA, List.of(), "p"), "a depth-only pass");
		final RenderException e = assertThrows(RenderException.class,
				() -> RenderRules.checkBlendTarget(caps, BlendState.ADDITIVE, List.of(TextureFormat.RGBA8, TextureFormat.RGBA16F), "pipeline 'glow'"));
		assertTrue(e.getMessage().contains("RGBA16F") && e.getMessage().contains("glow") && e.getMessage().contains("BlendState.OPAQUE"), e.getMessage());
	}

	@Test
	void aPassRefusesTheBlendingPipelineAtSetPipeline() {
		final NullDevice device = new NullDevice(BlendTargetTest.withoutBlendOnFloat());
		final ShaderProgram program = device.createProgram("p", ProgramReflection.EMPTY);
		final Pipeline blended = device.pipeline(new PipelineState(program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.ALPHA), "blended");
		final Pipeline opaque = device.pipeline(new PipelineState(program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.OPAQUE), "opaque");
		final GpuTexture half = device.createTexture(new TextureDesc("half", TextureKind.TEXTURE_2D, TextureFormat.RGBA16F, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final GpuTexture bytes = device.createTexture(new TextureDesc("bytes", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		try (Frame frame = device.beginFrame()) {
			try (RenderPassEncoder pass = frame.encoder().beginPass(BlendTargetTest.pass(half))) {
				final RenderException e = assertThrows(RenderException.class, () -> pass.setPipeline(blended));
				assertTrue(e.getMessage().contains("RGBA16F") && e.getMessage().contains("blended"), e.getMessage());
				assertDoesNotThrow(() -> pass.setPipeline(opaque));
			}
			try (RenderPassEncoder pass = frame.encoder().beginPass(BlendTargetTest.pass(bytes))) {
				assertDoesNotThrow(() -> pass.setPipeline(blended));
			}
		}
	}

	private static RenderPassDesc pass(final GpuTexture target) {
		return new RenderPassDesc("p", List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null, null);
	}
}
