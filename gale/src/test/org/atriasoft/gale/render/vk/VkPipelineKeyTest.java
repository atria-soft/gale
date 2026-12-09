package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/**
 * The key of a VkPipeline leaves the dynamic states out (RENDER_VULKAN.md section 6), the disposition of a pass, and the values
 * of the dynamic states a draw sets.
 */
class VkPipelineKeyTest {
	private static final PassLayout WINDOW = new PassLayout(List.of(TextureFormat.BGRA8), TextureFormat.DEPTH24, 4);
	private static final PassLayout TARGET = new PassLayout(List.of(TextureFormat.RGBA8), null, 1);

	private final NullDevice device = new NullDevice();
	private final ShaderProgram program = this.device.createProgram("program", ProgramReflection.EMPTY);

	private PipelineState state(final RasterState raster, final DepthState depth, final BlendState blend) {
		return new PipelineState(this.program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES, raster, depth, blend);
	}

	@Test
	void theDynamicStatesShareAKey() {
		final PipelineState base = this.state(RasterState.DEFAULT, DepthState.OFF, BlendState.ALPHA);
		final PipelineState other = this.state(new RasterState(CullMode.BACK, FrontFace.CW, PolygonMode.FILL, new DepthBias(1f, 2f, 0.5f), 3f),
				new DepthState(true, true, CompareFunc.GREATER), BlendState.ALPHA);
		assertNotEquals(base, other, "two states of the API");
		assertEquals(VkPipelineKey.of(base, VkPipelineKeyTest.WINDOW), VkPipelineKey.of(other, VkPipelineKeyTest.WINDOW),
				"culling, front face, depth bias, line width, depth test, write and function are dynamic");
		assertEquals(VkPipelineKey.of(base, VkPipelineKeyTest.WINDOW).hashCode(), VkPipelineKey.of(other, VkPipelineKeyTest.WINDOW).hashCode());
	}

	@Test
	void whatIsFixedMakesAnotherKey() {
		final PipelineState base = this.state(RasterState.DEFAULT, DepthState.OFF, BlendState.ALPHA);
		final VkPipelineKey key = VkPipelineKey.of(base, VkPipelineKeyTest.WINDOW);
		assertNotEquals(key, VkPipelineKey.of(base, VkPipelineKeyTest.TARGET), "the disposition of the pass");
		assertNotEquals(key, VkPipelineKey.of(base, new PassLayout(List.of(TextureFormat.BGRA8), TextureFormat.DEPTH24, 1)), "the samples");
		assertNotEquals(key, VkPipelineKey.of(base, new PassLayout(List.of(TextureFormat.BGRA8), TextureFormat.DEPTH32F, 4)), "the depth format");
		assertNotEquals(key, VkPipelineKey.of(this.state(RasterState.DEFAULT, DepthState.OFF, BlendState.ADDITIVE), VkPipelineKeyTest.WINDOW), "the blending");
		final BlendState noAlpha = new BlendState(true, BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD, BlendFactor.SRC_ALPHA,
				BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD, new ColorMask(true, true, true, false));
		assertNotEquals(key, VkPipelineKey.of(this.state(RasterState.DEFAULT, DepthState.OFF, noAlpha), VkPipelineKeyTest.WINDOW), "the colour mask");
		assertNotEquals(key, VkPipelineKey.of(this.state(new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.LINE, DepthBias.NONE, 1f), DepthState.OFF,
				BlendState.ALPHA), VkPipelineKeyTest.WINDOW), "the polygon mode");
		assertNotEquals(key, VkPipelineKey.of(new PipelineState(this.program, VertexLayout.SEPARATE_STREAMS, Topology.LINES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.ALPHA), VkPipelineKeyTest.WINDOW), "the topology");
		assertNotEquals(key, VkPipelineKey.of(new PipelineState(this.program, VertexLayout.NONE, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.ALPHA), VkPipelineKeyTest.WINDOW), "the vertex layout");
	}

	@Test
	void theDynamicValuesOfAState() {
		final VkDynamicState values = VkDynamicState.of(this.state(new RasterState(CullMode.BACK, FrontFace.CCW, PolygonMode.FILL, new DepthBias(1f, 2f, 0.5f), 3f),
				new DepthState(true, false, CompareFunc.LEQUAL), BlendState.OPAQUE));
		assertEquals(Vk.VK_CULL_MODE_BACK_BIT, values.cullMode());
		assertEquals(Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE, values.frontFace(true), "the window keeps the winding of OpenGL");
		assertEquals(Vk.VK_FRONT_FACE_CLOCKWISE, values.frontFace(false), "an off-screen target is seen upside down: the front face is inverted");
		assertTrue(values.depthTest());
		assertFalse(values.depthWrite());
		assertEquals(Vk.VK_COMPARE_OP_LESS_OR_EQUAL, values.depthCompareOp());
		assertTrue(values.depthBias());
		assertEquals(1f, values.biasConstant());
		assertEquals(0.5f, values.biasClamp());
		assertEquals(2f, values.biasSlope());
		assertEquals(3f, values.lineWidth());
		final VkDynamicState plain = VkDynamicState.of(this.state(new RasterState(CullMode.NONE, FrontFace.CW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.OFF,
				BlendState.OPAQUE));
		assertFalse(plain.depthBias(), "DepthBias.NONE is off");
		assertEquals(Vk.VK_CULL_MODE_NONE, plain.cullMode());
		assertEquals(Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE, plain.frontFace(false));
	}

	private GpuTexture texture(final String label, final TextureFormat format, final int samples, final TextureUsage usage) {
		return this.device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D, format, 8, 8, 1, 1, samples, EnumSet.of(usage)));
	}

	@Test
	void theLayoutOfAPassComesFromItsAttachments() {
		final GpuTexture color = this.texture("color", TextureFormat.RGBA16F, 4, TextureUsage.COLOR_TARGET);
		final GpuTexture normal = this.texture("normal", TextureFormat.RGBA8, 4, TextureUsage.COLOR_TARGET);
		final GpuTexture depth = this.texture("depth", TextureFormat.DEPTH32F, 4, TextureUsage.DEPTH_TARGET);
		final RenderPassDesc pass = new RenderPassDesc("pass",
				List.of(new ColorAttachment(TextureView.of(color), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null),
						new ColorAttachment(TextureView.of(normal), LoadOp.LOAD, StoreOp.STORE, null, null)),
				new DepthAttachment(TextureView.of(depth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null);
		final PassLayout layout = PassLayout.of(pass);
		assertEquals(List.of(TextureFormat.RGBA16F, TextureFormat.RGBA8), layout.colors());
		assertEquals(TextureFormat.DEPTH32F, layout.depth());
		assertEquals(4, layout.samples());
		assertEquals("RGBA16F+RGBA8+DEPTH32F x4", layout.toString());
		final PassLayout shadow = PassLayout.of(new RenderPassDesc("shadow", List.of(),
				new DepthAttachment(TextureView.of(this.texture("map", TextureFormat.DEPTH24, 1, TextureUsage.DEPTH_TARGET)), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null),
				null));
		assertEquals(List.of(), shadow.colors());
		assertEquals(TextureFormat.DEPTH24, shadow.depth());
		assertEquals(1, shadow.samples());
		assertNull(VkPipelineKeyTest.TARGET.depth());
	}

	@Test
	void aLayoutOfFormatsInTheWrongPlaceIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> new PassLayout(List.of(TextureFormat.DEPTH24), null, 1));
		assertThrows(IllegalArgumentException.class, () -> new PassLayout(List.of(TextureFormat.RGBA8), TextureFormat.RGBA8, 1));
		assertThrows(IllegalArgumentException.class, () -> new PassLayout(List.of(), null, 1));
		assertThrows(IllegalArgumentException.class, () -> new PassLayout(List.of(TextureFormat.RGBA8), null, 3));
		final IllegalArgumentException samples = assertThrows(IllegalArgumentException.class,
				() -> new PassLayout(List.of(TextureFormat.RGBA8), null, 16).check(this.device.capabilities()));
		assertTrue(samples.getMessage().contains("16 samples"), samples.getMessage());
	}

	@Test
	void aDepthOnlyPassKeysWithoutItsBlending() {
		final PassLayout depthOnly = new PassLayout(List.of(), TextureFormat.DEPTH32F, 1);
		final PipelineState alpha = this.state(RasterState.DEFAULT, DepthState.LESS_WRITE, BlendState.ALPHA);
		final PipelineState masked = this.state(RasterState.DEFAULT, DepthState.LESS_WRITE,
				new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, new ColorMask(false, true, false, true)));
		assertEquals(VkPipelineKey.of(alpha, depthOnly), VkPipelineKey.of(masked, depthOnly), "nothing to blend into: one VkPipeline");
		assertEquals(BlendState.OPAQUE, VkPipelineKey.of(alpha, depthOnly).blend());
		// with a colour attachment the blending is part of the key, as before
		assertNotEquals(VkPipelineKey.of(alpha, VkPipelineKeyTest.TARGET), VkPipelineKey.of(masked, VkPipelineKeyTest.TARGET));
		assertEquals(BlendState.ALPHA, VkPipelineKey.of(alpha, VkPipelineKeyTest.TARGET).blend());
	}

	@Test
	void aBlendingPipelineIsRefusedIntoATargetThatDoesNotBlend() {
		final DeviceCapabilities base = this.device.capabilities();
		final EnumSet<TextureFormat> blendable = EnumSet.copyOf(base.colorTargetFormats());
		blendable.remove(TextureFormat.R32F);
		final DeviceCapabilities caps = new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(), base.maxTextureSize(),
				base.maxSamples(), base.maxPushConstantBytes(), base.maxUniformBlockBytes(), base.uniformOffsetAlignment(), base.maxSamplersPerStage(),
				base.wireframe(), base.wideLines(), base.depthBiasClamp(), base.maxAnisotropy(), base.colorTargetFormats(), base.depthFormats(),
				base.depthResolves(), base.sampleCounts(), blendable);
		final PassLayout single = new PassLayout(List.of(TextureFormat.R32F), null, 1);
		final RenderException refused = assertThrows(RenderException.class, () -> single.check(caps, BlendState.ALPHA, "lit"));
		assertTrue(refused.getMessage().contains("R32F") && refused.getMessage().contains("lit") && refused.getMessage().contains("cannot blend"),
				refused.getMessage());
		assertDoesNotThrow(() -> single.check(caps, BlendState.OPAQUE, "lit"), "no blending into it is fine");
		assertDoesNotThrow(() -> VkPipelineKeyTest.TARGET.check(caps, BlendState.ALPHA, "lit"));
		// a mix: the first attachment blends, the second does not
		assertThrows(RenderException.class, () -> new PassLayout(List.of(TextureFormat.RGBA8, TextureFormat.R32F), null, 1).check(caps, BlendState.ADDITIVE, "lit"));
		// the layout itself is still checked first
		assertThrows(IllegalArgumentException.class, () -> new PassLayout(List.of(TextureFormat.RGBA8), null, 16).check(caps, BlendState.OPAQUE, "lit"));
	}
}
