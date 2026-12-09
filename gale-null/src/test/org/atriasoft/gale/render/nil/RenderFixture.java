package org.atriasoft.gale.render.nil;

import java.lang.foreign.MemorySegment;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.VertexLayout;

/** Everything a valid draw needs, on a null device: a program with sets 0 to 2 and push constants, resources, a target. */
final class RenderFixture {
	final NullDevice device;
	final ShaderProgram program;
	final Pipeline pipeline;
	final GpuBuffer[] vertexBuffers = new GpuBuffer[4];
	final GpuBuffer indexBuffer;
	final GpuBuffer materialBuffer;
	final GpuTexture shadowMap;
	final GpuTexture albedo;
	final GpuTexture color;
	final GpuTexture depth;
	final ResourceSet set0;
	final ResourceSet set1;
	final ResourceSet set2;
	final UniformData view;
	final UniformData drawBlock;
	final UniformData push;

	RenderFixture(final NullDevice device) {
		this.device = device;
		this.program = device.createProgram("fixture", TestLayouts.program());
		this.pipeline = device.pipeline(new PipelineState(this.program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES,
				RasterState.DEFAULT, DepthState.LESS_WRITE, BlendState.ALPHA), "fixture");
		final int[] sizes = { 36, 24, 36, 48 };
		for (int i = 0; i < 4; i++) {
			this.vertexBuffers[i] = buffer("vertex" + i, sizes[i], BufferUpdate.STATIC, BufferUsage.VERTEX);
		}
		this.indexBuffer = buffer("index", 12, BufferUpdate.STATIC, BufferUsage.INDEX);
		this.materialBuffer = buffer("material", 256, BufferUpdate.STATIC, BufferUsage.UNIFORM);
		this.shadowMap = texture("shadow", TextureFormat.DEPTH24, 32, 32, TextureUsage.SAMPLED, TextureUsage.DEPTH_TARGET);
		this.albedo = texture("albedo", TextureFormat.RGBA8, 16, 16, TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);
		this.color = texture("color", TextureFormat.RGBA8, 64, 64, TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED,
				TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
		this.depth = texture("depth", TextureFormat.DEPTH24, 64, 64, TextureUsage.DEPTH_TARGET);
		final BindingLayout shadows = TestLayouts.set0().binding(1);
		this.set0 = device.createResourceSet(TestLayouts.set0(), List.of(new ResourceBinding.Ring(0),
				new ResourceBinding.Textures(1, Collections.nCopies(shadows.count(), this.shadowMap), device.sampler(SamplerDesc.SHADOW))));
		this.set1 = device.createResourceSet(TestLayouts.set1(), List.of(
				new ResourceBinding.Textures(0, List.of(this.albedo), device.sampler(SamplerDesc.LINEAR_CLAMP)),
				new ResourceBinding.Block(1, this.materialBuffer, 0)));
		this.set2 = device.createResourceSet(TestLayouts.set2(), List.of(new ResourceBinding.Ring(0)));
		this.view = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		this.drawBlock = UniformData.forBinding(2, TestLayouts.set2().binding(0));
		this.push = UniformData.forPushConstants(TestLayouts.push());
	}

	GpuBuffer buffer(final String label, final long size, final BufferUpdate update, final BufferUsage... usage) {
		final Set<BufferUsage> usages = EnumSet.copyOf(List.of(usage));
		return this.device.createBuffer(new BufferDesc(label, size, usages, update),
				update == BufferUpdate.STATIC ? MemorySegment.ofArray(new byte[(int) size]) : null);
	}

	GpuTexture texture(final String label, final TextureFormat format, final int width, final int height, final TextureUsage... usage) {
		return this.device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D, format, width, height, 1, 1, 1,
				EnumSet.copyOf(List.of(usage))));
	}

	/** A pass on the colour and depth textures of the fixture, clearing both. */
	RenderPassEncoder mainPass(final Frame frame) {
		return frame.encoder().beginPass(mainPassDesc());
	}

	RenderPassDesc mainPassDesc() {
		return new RenderPassDesc("main",
				List.of(new ColorAttachment(TextureView.of(this.color), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)),
				new DepthAttachment(TextureView.of(this.depth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, DepthResolve.ANY), null);
	}

	/** Bind everything a draw of the fixture program needs. */
	void bindAll(final RenderPassEncoder pass) {
		pass.setPipeline(this.pipeline);
		for (int i = 0; i < 4; i++) {
			pass.setVertexBuffer(i, this.vertexBuffers[i], 0);
		}
		pass.setIndexBuffer(this.indexBuffer, 0, IndexType.UINT16);
		pass.bindSet(0, this.set0, this.view);
		pass.bindSet(1, this.set1);
		pass.bindSet(2, this.set2, this.drawBlock);
		pass.pushConstants(this.push);
	}
}
