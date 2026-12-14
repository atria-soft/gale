package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.foreign.MemorySegment;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** The common validation, as the null device enforces it: every misuse the design lists is refused with the right error. */
class NullDeviceValidationTest {
	private final NullDevice device = new NullDevice();
	private final RenderFixture fx = new RenderFixture(this.device);

	private RenderPassDesc passOf(final String label, final List<ColorAttachment> colors, final DepthAttachment depth) {
		return new RenderPassDesc(label, colors, depth, null);
	}

	private ColorAttachment colorOf(final GpuTexture texture) {
		return new ColorAttachment(TextureView.of(texture), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null);
	}

	private DepthAttachment depthOf(final GpuTexture texture) {
		return new DepthAttachment(TextureView.of(texture), LoadOp.CLEAR, StoreOp.STORE, 1f, null, DepthResolve.ANY);
	}

	@Test
	void aCompleteDrawIsAccepted() {
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setViewport(new PixelRect(0, 0, 64, 64));
				pass.setScissor(new PixelRect(8, 8, 16, 16));
				pass.setBlendConstant(1f, 1f, 1f, 0.5f);
				pass.clearColor(new PixelRect(0, 0, 8, 8), 0, Color.RED);
				pass.clearDepth(new PixelRect(0, 0, 8, 8), 1f);
				pass.draw(3, 0);
				pass.drawIndexed(6, 0, 0);
			}
		}
		assertEquals(2, this.device.drawCalls());
		assertEquals(9, this.device.drawnVertexCount());
		assertEquals(1, this.device.passCount());
		assertEquals(1, this.device.frameCount());
	}

	@Test
	void setsAreChecked() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(3, this.fx.set2, this.fx.drawBlock), "set 3 does not exist");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(-1, this.fx.set2, this.fx.drawBlock));
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(1, this.fx.set0, this.fx.view), "resources made for set 0");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(0, this.fx.set0), "a ring block needs its data");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(1, this.fx.set1, this.fx.drawBlock), "set 1 has no ring block");
			assertThrows(IllegalArgumentException.class, () -> pass.bindSet(0, this.fx.set0, this.fx.drawBlock), "the Draw data in set 0");
			assertThrows(IllegalArgumentException.class, () -> pass.setDrawUniforms(this.fx.view), "View data as the Draw block");
			assertDoesNotThrow(() -> pass.bindSet(0, this.fx.set0, this.fx.view));
		}
	}

	@Test
	void aSetOfAnIncompatibleLayoutIsRefused() {
		final BlockLayout other = BlockLayout.builder("Draw").add("x", UniformType.FLOAT).build();
		final SetLayout layout = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, other, 16)));
		final ResourceSet resources = this.device.createResourceSet(layout, List.of(new ResourceBinding.Ring(0)));
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalArgumentException.class,
					() -> pass.bindSet(2, resources, UniformData.forBinding(2, layout.binding(0))));
		}
	}

	@Test
	void pushConstantsAreLimitedTo128Bytes() {
		final BlockLayout big = BlockLayout.builder("Big").addArray("m", UniformType.MAT4, 2).add("v", UniformType.VEC4).build();
		assertEquals(144, big.size());
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertThrows(IllegalArgumentException.class, () -> pass.pushConstants(UniformData.forPushConstants(big)));
			assertThrows(IllegalArgumentException.class, () -> pass.pushConstants(this.fx.drawBlock), "a block is not push constants");
			final BlockLayout exactly = BlockLayout.builder("Max").addArray("m", UniformType.MAT4, 2).build();
			assertDoesNotThrow(() -> pass.pushConstants(UniformData.forPushConstants(exactly)), "128 bytes is the limit, no pipeline to compare to");
		}
	}

	@Test
	void pushConstantsMustMatchTheProgram() {
		final BlockLayout other = BlockLayout.builder("Other").add("m", UniformType.MAT4).build();
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalArgumentException.class, () -> pass.pushConstants(UniformData.forPushConstants(other)));
		}
	}

	@Test
	void buffersAreCheckedAgainstTheirUsage() {
		final GpuBuffer vertexOnly = this.fx.buffer("v", 64, BufferUpdate.STATIC, BufferUsage.VERTEX);
		final GpuBuffer indexOnly = this.fx.buffer("i", 64, BufferUpdate.STATIC, BufferUsage.INDEX);
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertThrows(IllegalArgumentException.class, () -> pass.setVertexBuffer(0, indexOnly, 0));
			assertThrows(IllegalArgumentException.class, () -> pass.setIndexBuffer(vertexOnly, 0, IndexType.UINT16));
			assertThrows(IllegalArgumentException.class, () -> pass.setIndexBuffer(indexOnly, 2, IndexType.UINT32), "offset must follow the index size");
			assertThrows(IllegalArgumentException.class, () -> pass.setVertexBuffer(0, vertexOnly, 65));
			assertThrows(IllegalArgumentException.class, () -> pass.setVertexBuffer(16, vertexOnly, 0));
		}
	}

	@Test
	void bufferCreationAndUploadRules() {
		final Set<BufferUsage> vertex = EnumSet.of(BufferUsage.VERTEX);
		assertThrows(IllegalArgumentException.class, () -> this.device.createBuffer(new BufferDesc("s", 16, vertex, BufferUpdate.STATIC), null),
				"a STATIC buffer takes its content at creation");
		assertThrows(IllegalArgumentException.class, () -> this.device.createBuffer(new BufferDesc("s", 16, vertex, BufferUpdate.STATIC),
				MemorySegment.ofArray(new byte[8])));
		assertThrows(IllegalArgumentException.class, () -> this.device.createBuffer(new BufferDesc("d", 16, vertex, BufferUpdate.DYNAMIC),
				MemorySegment.ofArray(new byte[32])));
		assertDoesNotThrow(() -> this.fx.buffer("u", 1 << 20, BufferUpdate.DYNAMIC, BufferUsage.UNIFORM), "the limit is on the bound block, not on the buffer");
		assertThrows(IllegalArgumentException.class, () -> new BufferDesc("e", 16, EnumSet.noneOf(BufferUsage.class), BufferUpdate.STATIC));
		assertThrows(IllegalArgumentException.class, () -> new BufferDesc("z", 0, vertex, BufferUpdate.STATIC));
		final GpuBuffer fixed = this.fx.vertexBuffers[0];
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(fixed, 0, MemorySegment.ofArray(new byte[4])), "STATIC cannot be uploaded");
		final GpuBuffer dynamic = this.fx.buffer("dyn", 16, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(dynamic, 8, MemorySegment.ofArray(new byte[16])), "past the end");
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(dynamic, -1, MemorySegment.ofArray(new byte[4])));
		assertDoesNotThrow(() -> this.device.upload(dynamic, 4, MemorySegment.ofArray(new byte[12])));
		assertEquals(12, this.device.uploadedBytes());
	}

	@Test
	void aDynamicBufferChangesAtMostOncePerFrameAndNeverAfterBeingDrawn() {
		final GpuBuffer dynamic = this.fx.buffer("dyn", 36, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		final MemorySegment data = MemorySegment.ofArray(new byte[36]);
		try (Frame frame = this.device.beginFrame()) {
			this.device.upload(dynamic, 0, data);
			assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, data), "twice in the same frame");
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setVertexBuffer(0, dynamic, 0);
				pass.draw(3, 0);
			}
		}
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setVertexBuffer(0, dynamic, 0);
				pass.draw(3, 0);
			}
			assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, data), "after a draw that read it");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> this.device.upload(dynamic, 0, data), "a new frame, a new right to upload");
		}
	}

	@Test
	void anIndexBufferIsNotedByADrawIndexedThatFollowsADrawWithNothingBoundBetween() {
		final GpuBuffer index = this.fx.buffer("dyn index", 36, BufferUpdate.DYNAMIC, BufferUsage.INDEX);
		final MemorySegment data = MemorySegment.ofArray(new byte[12]);
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setIndexBuffer(index, 0, IndexType.UINT16);
				pass.draw(3, 0);
				pass.drawIndexed(6, 0, 0);
			}
			assertThrows(IllegalStateException.class, () -> this.device.upload(index, 0, data), "the index buffer was drawn");
		}
	}

	@Test
	void aSetMemberDestroyedBetweenTwoIdenticalDrawsRefusesTheThird() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			pass.draw(3, 0);
			pass.draw(3, 0);
			this.device.destroyLater(this.fx.materialBuffer);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "a member of set 1 is destroyed");
		}
	}

	@Test
	void aVertexBufferIsNotedByADrawThatFollowsADrawIndexed() {
		final GpuBuffer dynamic = this.fx.buffer("dyn vertex", 36, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		final MemorySegment data = MemorySegment.ofArray(new byte[36]);
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setVertexBuffer(0, dynamic, 0);
				pass.drawIndexed(6, 0, 0);
				pass.draw(3, 0);
			}
			assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, data), "the vertex buffer was drawn");
		}
	}

	@Test
	void passAttachmentsMustAgree() {
		final GpuTexture small = this.fx.texture("small", TextureFormat.RGBA8, 32, 32, TextureUsage.COLOR_TARGET);
		final GpuTexture sampledOnly = this.fx.texture("sampledOnly", TextureFormat.RGBA8, 64, 64, TextureUsage.SAMPLED);
		final GpuTexture msaa = this.device.createTexture(new TextureDesc("msaa", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 4,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final GpuTexture other = this.fx.texture("other", TextureFormat.RGBA8, 64, 64, TextureUsage.COLOR_TARGET);
		final GpuTexture r8 = this.fx.texture("r8", TextureFormat.R8, 64, 64, TextureUsage.COLOR_TARGET);
		final GpuTexture mips = this.device.createTexture(new TextureDesc("mips", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 0, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("none", List.of(), null)), "no attachment");
			assertThrows(IllegalArgumentException.class,
					() -> encoder.beginPass(passOf("sizes", List.of(colorOf(this.fx.color)), depthOf(this.fx.shadowMap))), "64x64 and 32x32");
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("samples", List.of(colorOf(msaa)), depthOf(this.fx.depth))),
					"4 samples and 1");
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("sizes2", List.of(colorOf(this.fx.color), colorOf(small)), null)));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("usage", List.of(colorOf(sampledOnly)), null)),
					"not a COLOR_TARGET");
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("depthAsColor", List.of(colorOf(this.fx.shadowMap)), null)));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("colorAsDepth", List.of(), depthOf(this.fx.color))));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("twice", List.of(colorOf(this.fx.color), colorOf(this.fx.color)), null)));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("clear",
					List.of(new ColorAttachment(TextureView.of(other), LoadOp.CLEAR, StoreOp.STORE, null, null)), null)), "CLEAR needs a colour");
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("resolve1",
					List.of(new ColorAttachment(TextureView.of(other), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, TextureView.of(this.fx.color))), null)),
					"nothing to resolve on a single sample texture");
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("resolveFormat",
					List.of(new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.BLACK, TextureView.of(r8))), null)));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("level",
					List.of(new ColorAttachment(new TextureView(mips, 7, 0), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null)));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(passOf("clearDepth", List.of(), new DepthAttachment(
					TextureView.of(this.fx.depth), LoadOp.CLEAR, StoreOp.STORE, 2f, null, null))));
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(new RenderPassDesc("area",
					List.of(colorOf(this.fx.color)), null, new PixelRect(32, 32, 64, 64))));
			assertDoesNotThrow(() -> encoder.beginPass(passOf("msaaResolve", List.of(
					new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.BLACK, TextureView.of(this.fx.color))), null)).close());
		}
	}

	@Test
	void aSampledTextureCannotBeAttachedToTheSamePass() {
		final ResourceSet sampledColor = this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.color), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, this.fx.materialBuffer, 0)));
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				assertThrows(IllegalStateException.class, () -> pass.bindSet(1, sampledColor), "the colour attachment is in the set");
			}
			try (RenderPassEncoder pass = frame.encoder().beginPass(passOf("shadow", List.of(), depthOf(this.fx.shadowMap)))) {
				assertThrows(IllegalStateException.class, () -> pass.bindSet(0, this.fx.set0, this.fx.view), "the shadow map is drawn and sampled");
			}
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				assertDoesNotThrow(() -> pass.bindSet(0, this.fx.set0, this.fx.view), "other textures are fine");
			}
		}
	}

	@Test
	void destroyedObjectsCannotBeUsed() {
		final GpuBuffer buffer = this.fx.buffer("short-lived", 36, BufferUpdate.STATIC, BufferUsage.VERTEX, BufferUsage.TRANSFER_SRC);
		final GpuTexture texture = this.fx.texture("short-lived", TextureFormat.RGBA8, 4, 4, TextureUsage.SAMPLED);
		final GpuBuffer dynamic = this.fx.buffer("dynamic", 36, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		this.device.destroyLater(buffer);
		this.device.destroyLater(texture);
		this.device.destroyLater(dynamic);
		this.device.destroyLater(this.fx.set1);
		assertEquals(true, buffer.isDestroyed());
		assertThrows(IllegalStateException.class, () -> this.device.destroyLater(buffer), "destroyed twice");
		assertThrows(IllegalStateException.class, () -> this.device.upload(dynamic, 0, MemorySegment.ofArray(new byte[4])));
		assertThrows(IllegalStateException.class, () -> this.device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(texture), this.device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, this.fx.materialBuffer, 0))));
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				assertThrows(IllegalStateException.class, () -> pass.setVertexBuffer(0, buffer, 0));
				assertThrows(IllegalStateException.class, () -> pass.bindSet(1, this.fx.set1));
			}
			assertThrows(IllegalStateException.class, () -> frame.encoder().beginPass(passOf("dead", List.of(colorOf(texture)), null)));
			assertThrows(IllegalStateException.class, () -> frame.encoder().copyBuffer(buffer, 0, dynamic, 0, 4));
		}
	}

	@Test
	void destroyedPipelinesAndProgramsCannotDraw() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			this.fx.bindAll(pass);
			this.device.destroyLater(this.fx.pipeline);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0));
			assertThrows(IllegalStateException.class, () -> pass.setPipeline(this.fx.pipeline));
		}
	}

	@Test
	void framesAndPassesAreStateMachines() {
		final Frame frame = this.device.beginFrame();
		assertThrows(IllegalStateException.class, this.device::beginFrame, "a frame is still open");
		final RenderPassEncoder pass = this.fx.mainPass(frame);
		assertThrows(IllegalStateException.class, () -> this.fx.mainPass(frame), "passes do not nest");
		assertThrows(IllegalStateException.class, () -> frame.encoder().copyBuffer(this.fx.vertexBuffers[0], 0, this.fx.vertexBuffers[1], 0, 4),
				"no copy inside a pass");
		assertThrows(IllegalStateException.class, () -> frame.encoder().pushDebugGroup("inside"));
		assertThrows(IllegalStateException.class, () -> frame.encoder().generateMipmaps(this.fx.color));
		assertThrows(IllegalStateException.class, () -> frame.encoder().readback(TextureView.of(this.fx.color), new PixelRect(0, 0, 4, 4)));
		pass.close();
		pass.close();
		assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "the pass is closed");
		assertThrows(IllegalStateException.class, () -> pass.setViewport(new PixelRect(0, 0, 1, 1)));
		frame.close();
		frame.close();
		assertThrows(IllegalStateException.class, frame::encoder, "the frame is closed");
		assertThrows(IllegalStateException.class, frame::window);
		assertThrows(IllegalStateException.class, () -> frame.transientVertices(16));
		assertThrows(IllegalStateException.class, () -> frame.captureWindow(pixels -> {
		}));
		assertDoesNotThrow(() -> this.device.beginFrame().close(), "the device carries on");
	}

	@Test
	void aFrameClosedWithAnOpenPassIsAnError() {
		final Frame frame = this.device.beginFrame();
		final RenderPassEncoder pass = this.fx.mainPass(frame);
		assertThrows(IllegalStateException.class, frame::close);
		assertThrows(IllegalStateException.class, () -> pass.draw(3, 0));
		assertDoesNotThrow(() -> this.device.beginFrame().close(), "the frame is closed anyway");
	}

	@Test
	void debugGroupsMustBalance() {
		try (Frame frame = this.device.beginFrame()) {
			assertThrows(IllegalStateException.class, () -> frame.encoder().popDebugGroup());
			frame.encoder().pushDebugGroup("a");
			frame.encoder().popDebugGroup();
		}
		final Frame frame = this.device.beginFrame();
		frame.encoder().pushDebugGroup("left open");
		assertThrows(IllegalStateException.class, frame::close);
	}

	@Test
	void aDrawNeedsItsStateToBeComplete() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "no pipeline");
			pass.setPipeline(this.fx.pipeline);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "no set");
			pass.bindSet(0, this.fx.set0, this.fx.view);
			pass.bindSet(1, this.fx.set1);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "set 2 missing");
			pass.setDrawUniforms(this.fx.drawBlock);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "no push constants");
			pass.pushConstants(this.fx.push);
			assertThrows(IllegalStateException.class, () -> pass.draw(3, 0), "no vertex buffer");
			for (int i = 0; i < 4; i++) {
				pass.setVertexBuffer(i, this.fx.vertexBuffers[i], 0);
			}
			assertDoesNotThrow(() -> pass.draw(3, 0), "setDrawUniforms stands for set 2");
			assertThrows(IllegalStateException.class, () -> pass.drawIndexed(3, 0, 0), "no index buffer");
			pass.setIndexBuffer(this.fx.indexBuffer, 0, IndexType.UINT16);
			assertDoesNotThrow(() -> pass.drawIndexed(6, 0, 0));
			assertThrows(IllegalArgumentException.class, () -> pass.drawIndexed(7, 0, 0), "past the index buffer");
			assertThrows(IllegalArgumentException.class, () -> pass.draw(4, 0), "past the vertex buffer");
			assertThrows(IllegalArgumentException.class, () -> pass.draw(0, 0));
			assertThrows(IllegalArgumentException.class, () -> pass.draw(1, -1));
		}
	}

	@Test
	void rectangleClearsAreChecked() {
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertThrows(IllegalArgumentException.class, () -> pass.clearColor(new PixelRect(0, 0, 8, 8), 1, Color.RED), "one attachment only");
			assertThrows(IllegalArgumentException.class, () -> pass.clearColor(new PixelRect(60, 60, 8, 8), 0, Color.RED), "outside");
			assertThrows(IllegalArgumentException.class, () -> pass.clearColor(new PixelRect(0, 0, 8, 8), 0, null));
			assertThrows(IllegalArgumentException.class, () -> pass.clearDepth(new PixelRect(0, 0, 8, 8), 1.5f));
			assertThrows(IllegalArgumentException.class, () -> pass.setViewport(new PixelRect(0, 0, -1, 8)));
			assertThrows(IllegalArgumentException.class, () -> pass.setViewport(new PixelRect(0, 0, 0, 8)), "Vulkan refuses an empty viewport");
			assertThrows(IllegalArgumentException.class, () -> pass.setViewport(new PixelRect(0, 0, 8, 0)), "Vulkan refuses an empty viewport");
			assertDoesNotThrow(() -> pass.setScissor(new PixelRect(0, 0, 0, 0)), "an empty scissor draws nothing");
		}
		try (Frame frame = this.device.beginFrame();
				RenderPassEncoder pass = frame.encoder().beginPass(passOf("colorOnly", List.of(colorOf(this.fx.color)), null))) {
			assertThrows(IllegalArgumentException.class, () -> pass.clearDepth(new PixelRect(0, 0, 8, 8), 1f), "no depth attachment");
		}
	}

	@Test
	void transientSlicesLiveOneFrame() {
		final TransientSlice[] old = new TransientSlice[1];
		try (Frame frame = this.device.beginFrame()) {
			old[0] = frame.transientVertices(36);
			assertEquals(36, old[0].memory().byteSize());
			assertEquals(frame.index(), old[0].frame());
			final TransientSlice indices = frame.transientIndices(12);
			final TransientSlice uniforms = frame.transientUniforms(100);
			final TransientSlice more = frame.transientUniforms(100);
			assertEquals(0, more.offset() % this.device.capabilities().uniformOffsetAlignment(), "aligned for dynamic offsets");
			assertEquals(this.device.capabilities().uniformOffsetAlignment(), more.offset() - uniforms.offset());
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.setVertexBuffer(0, old[0]);
				pass.setIndexBuffer(indices, IndexType.UINT16);
				assertThrows(IllegalArgumentException.class, () -> pass.setVertexBuffer(0, indices), "an index slice is not a vertex buffer");
				assertThrows(IllegalArgumentException.class, () -> pass.setIndexBuffer(old[0], IndexType.UINT16));
			}
			assertThrows(IllegalArgumentException.class, () -> frame.transientVertices(0));
			assertThrows(RenderException.class, () -> frame.transientVertices(1L << 30), "the ring is finite");
		}
		try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = this.fx.mainPass(frame)) {
			assertThrows(IllegalStateException.class, () -> pass.setVertexBuffer(0, old[0]), "the slice of the previous frame");
		}
	}

	@Test
	void ringBlocksAreReusedWhileTheirVersionIsUnchanged() {
		try (Frame frame = this.device.beginFrame()) {
			final NullFrame nullFrame = (NullFrame) frame;
			try (RenderPassEncoder pass = this.fx.mainPass(frame)) {
				this.fx.bindAll(pass);
				pass.bindSet(0, this.fx.set0, this.fx.view);
				assertEquals(0, nullFrame.ringCopies(), "nothing is copied before a draw needs it");
				pass.draw(3, 0);
				assertEquals(2, nullFrame.ringCopies(), "the View and the Draw blocks");
				pass.draw(3, 0);
				assertEquals(2, nullFrame.ringCopies());
				assertEquals(2, nullFrame.ringReuses());
				this.fx.view.set(TestLayouts.program().uniform("in_cascadeCount"), 3);
				pass.bindSet(0, this.fx.set0, this.fx.view);
				pass.bindSet(0, this.fx.set0, this.fx.view);
				pass.draw(3, 0);
				assertEquals(3, nullFrame.ringCopies(), "only the View changed, once for the two binds");
				pass.setDrawUniforms(this.fx.drawBlock);
				pass.setDrawUniforms(this.fx.drawBlock);
				pass.draw(3, 0);
				assertEquals(3, nullFrame.ringCopies());
				assertEquals(5, nullFrame.ringReuses());
			}
		}
	}

	@Test
	void resourceSetsAreCheckedAgainstTheirLayout() {
		final Sampler sampler = this.device.sampler(SamplerDesc.LINEAR_CLAMP);
		final Sampler shadowSampler = this.device.sampler(SamplerDesc.SHADOW);
		final SetLayout set1 = TestLayouts.set1();
		final ResourceBinding.Block material = new ResourceBinding.Block(1, this.fx.materialBuffer, 0);
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(material)), "binding 0 missing");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), sampler), material, new ResourceBinding.Ring(2))), "no binding 2");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), sampler), new ResourceBinding.Ring(1))), "binding 1 is a buffer block");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo, this.fx.albedo), sampler), material)), "one texture expected");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), shadowSampler), material)), "a comparing sampler on a plain sampler");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.depth), sampler), material)), "not SAMPLED");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(TestLayouts.set0(), List.of(new ResourceBinding.Ring(0),
				new ResourceBinding.Textures(1, Collections.nCopies(12, this.fx.shadowMap), sampler))), "a shadow binding needs a comparing sampler");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(TestLayouts.set0(), List.of(new ResourceBinding.Ring(0),
				new ResourceBinding.Textures(1, Collections.nCopies(12, this.fx.color), shadowSampler))), "a colour texture on a shadow binding");
		final GpuBuffer notUniform = this.fx.buffer("vertex", 256, BufferUpdate.STATIC, BufferUsage.VERTEX);
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), sampler), new ResourceBinding.Block(1, notUniform, 0))));
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), sampler), new ResourceBinding.Block(1, this.fx.materialBuffer, 16))),
				"offset not aligned");
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(this.fx.albedo), sampler), new ResourceBinding.Block(1, this.fx.materialBuffer, 256))),
				"the block goes past the buffer");
		final GpuTexture cube = this.device.createTexture(new TextureDesc("cube", TextureKind.CUBE, TextureFormat.RGBA8, 8, 8, 6, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED)));
		assertThrows(IllegalArgumentException.class, () -> this.device.createResourceSet(set1, List.of(
				new ResourceBinding.Textures(0, List.of(cube), sampler), material)), "a cube map in a 2D binding");
	}

	@Test
	void textureDescriptionsAreChecked() {
		final Set<TextureUsage> sampled = EnumSet.of(TextureUsage.SAMPLED);
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("c", TextureKind.CUBE, TextureFormat.RGBA8, 8, 4, 6, 1, 1, sampled)));
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("c", TextureKind.CUBE, TextureFormat.RGBA8, 8, 8, 1, 1, 1, sampled)));
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("a", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 2, 1, 1, sampled)));
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("m", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 5, 1, sampled)), "8x8 has 4 levels");
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("s", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 3,
				EnumSet.of(TextureUsage.COLOR_TARGET))), "3 samples");
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("s", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 4,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED))), "a multisample texture is resolved, not sampled");
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("d", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET))), "depth format as colour target");
		assertThrows(IllegalArgumentException.class, () -> this.device.createTexture(new TextureDesc("d", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.DEPTH_TARGET))), "colour format as depth target");
		assertThrows(RenderException.class, () -> this.device.createTexture(new TextureDesc("big", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 20000, 8, 1, 1, 1, sampled)));
		assertThrows(RenderException.class, () -> this.device.createTexture(new TextureDesc("s", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 16,
				EnumSet.of(TextureUsage.COLOR_TARGET))), "more samples than the device has");
		assertDoesNotThrow(() -> this.device.createTexture(new TextureDesc("ok", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.DEPTH32F, 8, 8, 4, 1, 1,
				EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED))));
	}

	@Test
	void formatsOutsideTheCapabilitiesAreARenderException() {
		final DeviceCapabilities base = NullDevice.defaultCapabilities();
		final DeviceCapabilities noD24 = new DeviceCapabilities(base.backend(), base.apiVersion(), base.deviceName(), base.framesInFlight(),
				base.maxTextureSize(), base.maxSamples(), base.maxPushConstantBytes(), base.maxUniformBlockBytes(),
				base.uniformOffsetAlignment(), base.maxSamplersPerStage(), false, false, false, 1f, base.colorTargetFormats(),
				EnumSet.of(TextureFormat.DEPTH32F), EnumSet.of(DepthResolve.SAMPLE_ZERO));
		final NullDevice limited = new NullDevice(noD24);
		assertThrows(RenderException.class, () -> limited.createTexture(new TextureDesc("d24", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.DEPTH_TARGET))), "DEPTH24 is often missing (AMD)");
		assertDoesNotThrow(() -> limited.createTexture(new TextureDesc("d32", TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.DEPTH_TARGET))));
		final RenderFixtureLite lite = new RenderFixtureLite(limited);
		assertThrows(RenderException.class, () -> lite.wireframePipeline(), "no wireframe capability");
		assertThrows(RenderException.class, () -> lite.wideLinePipeline(), "no wide lines");
		assertThrows(RenderException.class, () -> lite.clampedBiasPipeline(), "no depth bias clamp");
		assertDoesNotThrow(() -> new RenderFixtureLite(this.device).clampedBiasPipeline());
		assertThrows(IllegalArgumentException.class, () -> limited.sampler(new SamplerDesc(Filter.LINEAR, Filter.LINEAR,
				org.atriasoft.gale.render.MipFilter.LINEAR, org.atriasoft.gale.render.Wrap.REPEAT, org.atriasoft.gale.render.Wrap.REPEAT,
				org.atriasoft.gale.render.Wrap.REPEAT, org.atriasoft.gale.render.BorderColor.TRANSPARENT_BLACK, null, 4f)),
				"no anisotropic filtering: the caller asks min(wanted, caps.maxAnisotropy())");
		try (Frame frame = limited.beginFrame()) {
			final GpuTexture msaaColor = limited.createTexture(new TextureDesc("c", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 4,
					EnumSet.of(TextureUsage.COLOR_TARGET)));
			final GpuTexture msaaDepth = limited.createTexture(new TextureDesc("d", TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 8, 8, 1, 1, 4,
					EnumSet.of(TextureUsage.DEPTH_TARGET)));
			final GpuTexture singleDepth = limited.createTexture(new TextureDesc("d1", TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 8, 8, 1, 1, 1,
					EnumSet.of(TextureUsage.DEPTH_TARGET)));
			assertThrows(RenderException.class, () -> frame.encoder().beginPass(new RenderPassDesc("minResolve", List.of(),
					new DepthAttachment(TextureView.of(msaaDepth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, TextureView.of(singleDepth), DepthResolve.MIN), null)),
					"MIN is not supported by this device");
			assertDoesNotThrow(() -> frame.encoder().beginPass(new RenderPassDesc("zeroResolve", List.of(),
					new DepthAttachment(TextureView.of(msaaDepth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, TextureView.of(singleDepth), DepthResolve.SAMPLE_ZERO), null))
					.close());
			assertEquals(8, msaaColor.desc().width());
		}
	}

	@Test
	void vertexInputsMustMatchTheLayout() {
		final VertexLayout noUv = new VertexLayout(
				List.of(new VertexBinding(0, 12, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));
		assertThrows(IllegalArgumentException.class, () -> this.device.pipeline(new PipelineState(this.fx.program, noUv,
				Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.OPAQUE), "no uv"), "the program reads location 1");
		final VertexLayout intUv = new VertexLayout(
				List.of(new VertexBinding(0, 20, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0),
						new VertexAttribute(1, 0, VertexFormat.INT2, 12)));
		assertThrows(IllegalArgumentException.class, () -> this.device.pipeline(new PipelineState(this.fx.program, intUv,
				Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF,
				BlendState.OPAQUE), "int uv"), "INT attribute into a vec2");
		assertThrows(IllegalArgumentException.class, () -> new VertexLayout(
				List.of(new VertexBinding(0, 8, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0))), "attribute past the stride");
		assertThrows(IllegalArgumentException.class, () -> new VertexLayout(List.of(),
				List.of(new VertexAttribute(0, 2, VertexFormat.FLOAT, 0))), "undeclared binding");
	}

	@Test
	void textureUploadsAndCopiesAreChecked() {
		final TextureRegion whole = new TextureRegion(0, 0, 16, 16, 0, 0);
		final MemorySegment pixels = MemorySegment.ofArray(new byte[16 * 16 * 4]);
		assertDoesNotThrow(() -> this.device.upload(this.fx.albedo, whole, pixels));
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(this.fx.albedo, whole, MemorySegment.ofArray(new byte[16 * 16 * 3])), "RGB is widened to RGBA first");
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(this.fx.albedo, new TextureRegion(8, 8, 16, 16, 0, 0), pixels), "outside");
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(this.fx.albedo, new TextureRegion(0, 0, 16, 16, 1, 0), pixels), "no level 1");
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(this.fx.albedo, new TextureRegion(0, 0, 16, 16, 0, 1), pixels), "no layer 1");
		assertThrows(IllegalArgumentException.class, () -> this.device.upload(this.fx.shadowMap, new TextureRegion(0, 0, 1, 1, 0, 0), MemorySegment.ofArray(new byte[4])), "not TRANSFER_DST");
		final GpuTexture dst = this.fx.texture("dst", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_DST);
		final GpuTexture src = this.fx.texture("src", TextureFormat.RGBA8, 32, 32, TextureUsage.TRANSFER_SRC, TextureUsage.SAMPLED);
		final GpuTexture other = this.fx.texture("other", TextureFormat.R8, 32, 32, TextureUsage.TRANSFER_DST);
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			assertDoesNotThrow(() -> encoder.copyTexture(TextureView.of(src), new PixelRect(0, 0, 16, 16), TextureView.of(dst), 16, 16));
			assertThrows(IllegalArgumentException.class, () -> encoder.copyTexture(TextureView.of(src), new PixelRect(0, 0, 16, 16), TextureView.of(dst), 24, 24), "target outside");
			assertThrows(IllegalArgumentException.class, () -> encoder.copyTexture(TextureView.of(src), new PixelRect(0, 0, 16, 16), TextureView.of(other), 0, 0), "formats differ");
			assertThrows(IllegalArgumentException.class, () -> encoder.copyTexture(TextureView.of(dst), new PixelRect(0, 0, 16, 16), TextureView.of(dst), 0, 0), "not TRANSFER_SRC");
			assertDoesNotThrow(() -> encoder.blit(TextureView.of(src), new PixelRect(0, 0, 32, 32), TextureView.of(dst), new PixelRect(0, 0, 8, 8), Filter.LINEAR));
			assertThrows(IllegalArgumentException.class, () -> encoder.generateMipmaps(src), "one level only");
			final GpuBuffer plain = this.fx.buffer("plain", 16, BufferUpdate.STATIC, BufferUsage.VERTEX);
			assertThrows(IllegalArgumentException.class, () -> encoder.copyBuffer(plain, 0, plain, 8, 4), "not a transfer buffer");
			final GpuBuffer transfer = this.fx.buffer("transfer", 16, BufferUpdate.STATIC, BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST);
			assertDoesNotThrow(() -> encoder.copyBuffer(transfer, 0, transfer, 8, 8));
			assertThrows(IllegalArgumentException.class, () -> encoder.copyBuffer(transfer, 0, transfer, 4, 8), "overlap");
			assertThrows(IllegalArgumentException.class, () -> encoder.copyBuffer(transfer, 0, transfer, 12, 8), "past the end");
		}
	}

	@Test
	void aPassDoesNotMixTheWindowAndTexturesOfTheDevice() {
		this.device.setWindowSize(64, 64);
		try (Frame frame = this.device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final TextureView windowColor = frame.window().color();
			assertEquals(true, windowColor.texture().isWindow());
			assertEquals(false, this.fx.color.isWindow());
			assertThrows(IllegalArgumentException.class, () -> encoder.beginPass(new RenderPassDesc("mixed",
					List.of(new ColorAttachment(windowColor, LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)),
					new DepthAttachment(TextureView.of(this.fx.depth), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null)),
					"the window colour with a depth texture of the device");
			assertDoesNotThrow(() -> encoder.beginPass(new RenderPassDesc("window",
					List.of(new ColorAttachment(windowColor, LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)),
					new DepthAttachment(frame.window().depth(), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null)).close());
		}
	}

	@Test
	void mipmapsNeedAChain() {
		final GpuTexture chain = this.device.createTexture(new TextureDesc("chain", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 0, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
		final GpuTexture noSource = this.device.createTexture(new TextureDesc("noSource", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 0,
				1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
		assertEquals(5, chain.desc().levelCount());
		try (Frame frame = this.device.beginFrame()) {
			assertDoesNotThrow(() -> frame.encoder().generateMipmaps(chain));
			assertThrows(IllegalArgumentException.class, () -> frame.encoder().generateMipmaps(noSource),
					"Vulkan blits the levels: TRANSFER_SRC and TRANSFER_DST");
		}
	}

	@Test
	void readbacksAndCapturesAreBlackAndReadyAtTheEndOfTheFrame() {
		final AtomicReference<PixelData> captured = new AtomicReference<>();
		final ReadbackTicket ticket;
		try (Frame frame = this.device.beginFrame()) {
			ticket = frame.encoder().readback(TextureView.of(this.fx.color), new PixelRect(0, 0, 4, 2));
			assertEquals(false, ticket.isReady());
			assertThrows(IllegalStateException.class, ticket::await);
			frame.captureWindow(captured::set);
			assertThrows(IllegalArgumentException.class, () -> frame.encoder().readback(TextureView.of(this.fx.depth), new PixelRect(0, 0, 4, 2)),
					"a depth texture without TRANSFER_SRC");
			assertThrows(IllegalArgumentException.class, () -> frame.encoder().readback(TextureView.of(this.fx.color), new PixelRect(60, 0, 8, 2)));
		}
		assertEquals(true, ticket.isReady());
		final PixelData data = ticket.await();
		assertEquals(4, data.width());
		assertEquals(2, data.height());
		assertEquals(32, data.data().length);
		assertEquals((byte) 0xFF, data.data()[3], "opaque black");
		assertEquals(0, data.data()[0]);
		assertEquals(NullDevice.DEFAULT_WIDTH, captured.get().width());
		assertEquals(NullDevice.DEFAULT_HEIGHT, captured.get().height());
	}

	@Test
	void theRenderThreadIsEnforced() throws InterruptedException {
		final AtomicReference<Throwable> beginFrame = new AtomicReference<>();
		final AtomicReference<Throwable> create = new AtomicReference<>();
		final AtomicReference<Throwable> destroy = new AtomicReference<>();
		final GpuBuffer buffer = this.fx.buffer("b", 16, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
		final Thread other = new Thread(() -> {
			try {
				this.device.beginFrame();
			} catch (final RuntimeException e) {
				beginFrame.set(e);
			}
			try {
				this.fx.buffer("x", 16, BufferUpdate.DYNAMIC, BufferUsage.VERTEX);
			} catch (final RuntimeException e) {
				create.set(e);
			}
			try {
				this.device.destroyLater(buffer);
			} catch (final RuntimeException e) {
				destroy.set(e);
			}
		});
		other.start();
		other.join();
		assertEquals(IllegalStateException.class, beginFrame.get().getClass());
		assertEquals(IllegalStateException.class, create.get().getClass());
		assertEquals(null, destroy.get(), "destroyLater is allowed from any thread");
		assertEquals(true, buffer.isDestroyed());
		try (Frame frame = this.device.beginFrame()) {
			final AtomicReference<Throwable> encoder = new AtomicReference<>();
			final Thread worker = new Thread(() -> {
				try {
					frame.encoder().pushDebugGroup("x");
				} catch (final RuntimeException e) {
					encoder.set(e);
				}
			});
			worker.start();
			worker.join();
			assertEquals(IllegalStateException.class, encoder.get().getClass());
		}
	}

	@Test
	void aClosedDeviceRefusesEverything() {
		this.device.close();
		assertThrows(IllegalStateException.class, this.device::beginFrame);
		assertThrows(IllegalStateException.class, () -> this.fx.buffer("late", 16, BufferUpdate.DYNAMIC, BufferUsage.VERTEX));
		assertEquals(true, this.fx.vertexBuffers[0].isDestroyed());
		assertEquals(0, this.device.liveObjectCount());
	}

	/** A tiny helper for pipelines the limited device cannot make. */
	private static final class RenderFixtureLite {
		private final NullDevice device;
		private final ShaderProgram program;

		RenderFixtureLite(final NullDevice device) {
			this.device = device;
			this.program = device.createProgram("lite", ProgramReflection.EMPTY);
		}

		void wireframePipeline() {
			this.device.pipeline(state(new RasterState(CullMode.NONE,
					FrontFace.CCW, PolygonMode.LINE, DepthBias.NONE, 1f)), "wire");
		}

		void clampedBiasPipeline() {
			this.device.pipeline(state(new RasterState(CullMode.NONE,
					FrontFace.CCW, PolygonMode.FILL, new DepthBias(1f, 1f, 0.01f), 1f)), "clamped");
		}

		void wideLinePipeline() {
			this.device.pipeline(state(new RasterState(CullMode.NONE,
					FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 3f)), "wide");
		}

		private PipelineState state(final RasterState raster) {
			return new PipelineState(this.program, VertexLayout.NONE,
					Topology.LINES, raster, DepthState.OFF, BlendState.OPAQUE);
		}
	}
}
