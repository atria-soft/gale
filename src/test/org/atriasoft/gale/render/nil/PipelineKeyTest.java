package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CompareFunc;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.junit.jupiter.api.Test;

/** Pipeline states are cache keys: equal states give the same pipeline, the label does not count, each field does. */
class PipelineKeyTest {
	private final NullDevice device = new NullDevice();
	private final ShaderProgram program = this.device.createProgram("p", ProgramReflection.EMPTY);

	private PipelineState base() {
		return new PipelineState(this.program, VertexLayout.SEPARATE_STREAMS, Topology.TRIANGLES, RasterState.DEFAULT,
				DepthState.LESS_WRITE, BlendState.OPAQUE);
	}

	@Test
	void equalStatesAreEqualAndHashTheSame() {
		final PipelineState first = base();
		final PipelineState second = new PipelineState(this.program, new VertexLayout(VertexLayout.SEPARATE_STREAMS.bindings(),
				VertexLayout.SEPARATE_STREAMS.attributes()), Topology.TRIANGLES,
				new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, new DepthBias(0f, 0f, 0f), 1f),
				new DepthState(true, true, CompareFunc.LESS), BlendState.OPAQUE);
		assertEquals(first, second);
		assertEquals(first.hashCode(), second.hashCode());
	}

	@Test
	void equalStatesGiveTheSamePipelineAndTheFirstLabelWins() {
		final Pipeline first = this.device.pipeline(base(), "first");
		final Pipeline second = this.device.pipeline(base(), "second");
		assertSame(first, second);
		assertEquals("first", second.label());
		assertEquals(1, this.device.pipelineCount());
		assertEquals(base(), first.state());
	}

	@Test
	void eachFieldChangesTheKey() {
		final PipelineState base = base();
		final ShaderProgram other = this.device.createProgram("q", ProgramReflection.EMPTY);
		final VertexLayout interleaved = new VertexLayout(List.of(new VertexBinding(0, 20, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12)));
		final List<PipelineState> variants = new ArrayList<>();
		variants.add(new PipelineState(other, base.vertexLayout(), base.topology(), base.raster(), base.depth(), base.blend()));
		variants.add(new PipelineState(this.program, interleaved, base.topology(), base.raster(), base.depth(), base.blend()));
		variants.add(new PipelineState(this.program, base.vertexLayout(), Topology.TRIANGLE_STRIP, base.raster(), base.depth(), base.blend()));
		variants.add(withRaster(new RasterState(CullMode.BACK, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f)));
		variants.add(withRaster(new RasterState(CullMode.NONE, FrontFace.CW, PolygonMode.FILL, DepthBias.NONE, 1f)));
		variants.add(withRaster(new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.LINE, DepthBias.NONE, 1f)));
		variants.add(withRaster(new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, new DepthBias(1f, 1f, 0f), 1f)));
		variants.add(withRaster(new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 2f)));
		variants.add(withDepth(DepthState.OFF));
		variants.add(withDepth(new DepthState(true, false, CompareFunc.LESS)));
		variants.add(withDepth(new DepthState(true, true, CompareFunc.ALWAYS)));
		variants.add(withBlend(BlendState.ALPHA));
		variants.add(withBlend(BlendState.ADDITIVE));
		variants.add(withBlend(BlendState.CONSTANT_ALPHA));
		variants.add(withBlend(new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, BlendFactor.ONE, BlendFactor.ZERO,
				BlendOp.ADD, ColorMask.NONE)));
		variants.add(withBlend(new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.MAX, BlendFactor.ONE, BlendFactor.ZERO,
				BlendOp.ADD, ColorMask.ALL)));
		variants.add(withBlend(new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, BlendFactor.ONE, BlendFactor.ZERO,
				BlendOp.SUBTRACT, ColorMask.ALL)));
		final Set<PipelineState> distinct = new HashSet<>(variants);
		distinct.add(base);
		assertEquals(variants.size() + 1, distinct.size(), "every variant is a different key");
		for (final PipelineState variant : variants) {
			assertNotEquals(base, variant);
			assertNotSame(this.device.pipeline(base, "base"), this.device.pipeline(variant, "variant"));
		}
		assertEquals(variants.size() + 1, this.device.pipelineCount());
	}

	private PipelineState withRaster(final RasterState raster) {
		final PipelineState base = base();
		return new PipelineState(base.program(), base.vertexLayout(), base.topology(), raster, base.depth(), base.blend());
	}

	private PipelineState withDepth(final DepthState depth) {
		final PipelineState base = base();
		return new PipelineState(base.program(), base.vertexLayout(), base.topology(), base.raster(), depth, base.blend());
	}

	private PipelineState withBlend(final BlendState blend) {
		final PipelineState base = base();
		return new PipelineState(base.program(), base.vertexLayout(), base.topology(), base.raster(), base.depth(), blend);
	}

	@Test
	void destroyingTheProgramDestroysItsPipelines() {
		final Pipeline pipeline = this.device.pipeline(base(), "p");
		final Pipeline other = this.device.pipeline(withDepth(DepthState.OFF), "other");
		final ShaderProgram unrelated = this.device.createProgram("unrelated", ProgramReflection.EMPTY);
		final Pipeline kept = this.device.pipeline(new PipelineState(unrelated, VertexLayout.NONE, Topology.POINTS, RasterState.DEFAULT,
				DepthState.OFF, BlendState.OPAQUE), "kept");
		this.device.destroyLater(this.program);
		assertTrue(pipeline.isDestroyed());
		assertTrue(other.isDestroyed());
		assertTrue(!kept.isDestroyed());
		assertEquals(1, this.device.pipelineCount());
		assertThrows(IllegalStateException.class, () -> this.device.pipeline(base(), "again"), "a destroyed program makes no pipeline");
	}

	@Test
	void aProgramOfAnotherDeviceIsRefused() {
		final NullDevice elsewhere = new NullDevice();
		final ShaderProgram foreign = elsewhere.createProgram("foreign", ProgramReflection.EMPTY);
		assertThrows(IllegalArgumentException.class, () -> this.device.pipeline(new PipelineState(foreign, VertexLayout.NONE,
				Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF, BlendState.OPAQUE), "foreign"));
	}

	@Test
	void theSamplerCacheSharesEqualDescriptions() {
		assertSame(this.device.sampler(SamplerDesc.SHADOW), this.device.sampler(SamplerDesc.SHADOW));
		assertNotSame(this.device.sampler(SamplerDesc.SHADOW),
				this.device.sampler(SamplerDesc.NEAREST_CLAMP));
	}
}
