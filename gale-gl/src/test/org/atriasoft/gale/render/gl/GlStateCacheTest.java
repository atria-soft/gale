package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.Test;

/** The diffing of the state cache of the OpenGL device, without a context: the writer records the calls. */
class GlStateCacheTest {
	/** Records what the cache says must be written. */
	private static final class Recorder implements GlStateCache.Writer {
		final List<String> calls = new ArrayList<>();

		@Override
		public void flag(final GlFlag flag, final boolean enabled) {
			this.calls.add(flag + "=" + enabled);
		}

		@Override
		public void blendFunc(final GlBlendFactor source, final GlBlendFactor destination, final GlBlendFactor sourceAlpha,
				final GlBlendFactor destinationAlpha) {
			this.calls.add("blendFunc=" + source + "," + destination + "," + sourceAlpha + "," + destinationAlpha);
		}

		@Override
		public void blendEquation(final BlendOp color, final BlendOp alpha) {
			this.calls.add("blendEquation=" + color + "," + alpha);
		}

		@Override
		public void depthFunc(final GlCompareFunc func) {
			this.calls.add("depthFunc=" + func);
		}

		@Override
		public void depthMask(final boolean mask) {
			this.calls.add("depthMask=" + mask);
		}

		@Override
		public void polygonOffset(final float factor, final float units, final float clamp) {
			this.calls.add("polygonOffset=" + factor + "," + units + (clamp == 0f ? "" : "," + clamp));
		}

		@Override
		public void polygonMode(final GlPolygonMode mode) {
			this.calls.add("polygonMode=" + mode);
		}

		@Override
		public void cullFace(final CullMode mode) {
			this.calls.add("cullFace=" + mode);
		}

		@Override
		public void frontFace(final FrontFace frontFace) {
			this.calls.add("frontFace=" + frontFace);
		}

		@Override
		public void lineWidth(final float width) {
			this.calls.add("lineWidth=" + width);
		}

		@Override
		public void colorMask(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
			this.calls.add("colorMask=" + red + green + blue + alpha);
		}

		@Override
		public void clipControl(final boolean zeroToOne) {
			this.calls.add("clipControl=" + zeroToOne);
		}

		@Override
		public void useProgram(final int program) {
			this.calls.add("program=" + program);
		}

		@Override
		public void bindVertexArray(final int vertexArray) {
			this.calls.add("vao=" + vertexArray);
		}

		@Override
		public void bindSampler(final int unit, final int sampler) {
			this.calls.add("sampler" + unit + "=" + sampler);
		}

		@Override
		public void bindUniformRange(final int point, final int buffer, final long offset, final long size) {
			this.calls.add("ubo" + point + "=" + buffer + "," + offset + "," + size);
		}

		@Override
		public void viewport(final int x, final int y, final int width, final int height) {
			this.calls.add("viewport=" + x + "," + y + "," + width + "," + height);
		}

		@Override
		public void scissor(final int x, final int y, final int width, final int height) {
			this.calls.add("scissor=" + x + "," + y + "," + width + "," + height);
		}

		@Override
		public void blendColor(final float r, final float g, final float b, final float a) {
			this.calls.add("blendColor=" + r + "," + g + "," + b + "," + a);
		}

		@Override
		public void bindTextureUnit(final int unit, final int texture) {
			this.calls.add("textureUnit" + unit + "=" + texture);
		}

		@Override
		public void bindDrawFramebuffer(final int framebuffer) {
			this.calls.add("drawFb=" + framebuffer);
		}

		@Override
		public void bindReadFramebuffer(final int framebuffer) {
			this.calls.add("readFb=" + framebuffer);
		}

		@Override
		public void unpackAlignment(final int alignment) {
			this.calls.add("unpack=" + alignment);
		}

		@Override
		public void packAlignment(final int alignment) {
			this.calls.add("pack=" + alignment);
		}

		@Override
		public void stencilFunc(final int func, final int reference, final int mask) {
			this.calls.add("stencilFunc=" + func + "," + reference + "," + mask);
		}

		@Override
		public void stencilOp(final int stencilFail, final int depthFail, final int depthPass) {
			this.calls.add("stencilOp=" + stencilFail + "," + depthFail + "," + depthPass);
		}

		@Override
		public void stencilMask(final int mask) {
			this.calls.add("stencilMask=" + mask);
		}
	}

	private static PipelineState state(final CullMode cull, final DepthState depth, final BlendState blend, final DepthBias bias) {
		try (NullDevice device = new NullDevice()) {
			final ShaderProgram program = device.createProgram("p", ProgramReflection.EMPTY);
			return new PipelineState(program, VertexLayout.NONE, Topology.TRIANGLES,
					new RasterState(cull, FrontFace.CCW, org.atriasoft.gale.render.PolygonMode.FILL, bias, 1f), depth, blend);
		}
	}

	private static GlPipelineState gl(final int program, final CullMode cull, final DepthState depth, final BlendState blend,
			final DepthBias bias) {
		return GlPipelineState.of(program, state(cull, depth, blend, bias));
	}

	@Test
	void aPipelineIsTranslatedToTheOpenGlState() {
		final GlPipelineState translated = gl(7, CullMode.BACK, DepthState.LESS_WRITE, BlendState.ALPHA, new DepthBias(1f, 2f, 0f));
		assertEquals(7, translated.program());
		assertEquals(GlFormats.primitive(Topology.TRIANGLES), translated.primitive());
		assertEquals(GlCompareFunc.LESS, translated.depthFunc());
		assertTrue(translated.blend());
		assertEquals(GlBlendFactor.SRC_ALPHA, translated.blendSource());
		assertEquals(GlBlendFactor.ONE_MINUS_SRC_ALPHA, translated.blendDestinationAlpha());
		assertEquals(GlPolygonMode.FILL, translated.polygonMode());
		assertEquals(1f, translated.biasConstant());
		assertEquals(2f, translated.biasSlope());
		assertTrue(translated.biasEnabled());
		assertEquals(15, translated.colorMaskBits());
	}

	@Test
	void theFirstDrawWritesEverythingTheSecondNothing() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		final GlPipelineState pipeline = gl(5, CullMode.BACK, DepthState.LESS_WRITE, BlendState.ALPHA, DepthBias.NONE);
		cache.apply(pipeline, recorder);
		assertTrue(recorder.calls.contains("program=5"), recorder.calls.toString());
		assertTrue(recorder.calls.contains("cullFace=BACK"));
		assertTrue(recorder.calls.contains("frontFace=CCW"));
		assertTrue(recorder.calls.contains("flag_blend=true"), recorder.calls.toString());
		assertTrue(recorder.calls.contains("blendFunc=SRC_ALPHA,ONE_MINUS_SRC_ALPHA,SRC_ALPHA,ONE_MINUS_SRC_ALPHA"));
		assertTrue(recorder.calls.contains("blendEquation=ADD,ADD"));
		assertTrue(recorder.calls.contains("colorMask=truetruetruetrue"));
		recorder.calls.clear();
		cache.apply(pipeline, recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void onlyWhatDiffersIsWritten() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.apply(gl(5, CullMode.BACK, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		recorder.calls.clear();
		cache.apply(gl(5, CullMode.BACK, DepthState.LEQUAL_READ, BlendState.OPAQUE, DepthBias.NONE), recorder);
		assertEquals(List.of("depthFunc=LEQUAL", "depthMask=false"), recorder.calls);
		recorder.calls.clear();
		cache.apply(gl(6, CullMode.NONE, DepthState.LEQUAL_READ, BlendState.OPAQUE, DepthBias.NONE), recorder);
		assertEquals(List.of("program=6", "flag_cullFace=false"), recorder.calls);
	}

	@Test
	void theCacheKeepsTheTrackerOfWhatItWrote() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		final GlPipelineState alpha = gl(5, CullMode.BACK, DepthState.LESS_WRITE, BlendState.ALPHA, DepthBias.NONE);
		cache.apply(alpha, recorder);
		assertEquals(5, cache.tracker().getProgram());
		assertEquals(GlBlendFactor.SRC_ALPHA, cache.tracker().getBlendSource());
		assertTrue(cache.tracker().isDepthMask());
		assertTrue(cache.isFlagApplied(GlFlag.flag_blend));
		// the tracker is changed behind the cache's back: the next draw writes both again
		cache.tracker().setBlendFunc(GlBlendFactor.ONE, GlBlendFactor.ONE);
		cache.tracker().setProgram(9);
		recorder.calls.clear();
		cache.apply(alpha, recorder);
		assertEquals(List.of("program=5", "blendFunc=SRC_ALPHA,ONE_MINUS_SRC_ALPHA,SRC_ALPHA,ONE_MINUS_SRC_ALPHA"), recorder.calls);
	}

	@Test
	void aSeparateAlphaBlendIsKeptApartInTheTracker() {
		final GlStateCache cache = new GlStateCache();
		final BlendState separate = new BlendState(true, org.atriasoft.gale.render.BlendFactor.SRC_ALPHA,
				org.atriasoft.gale.render.BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD, org.atriasoft.gale.render.BlendFactor.ONE,
				org.atriasoft.gale.render.BlendFactor.ZERO, BlendOp.MAX, org.atriasoft.gale.render.ColorMask.ALL);
		final Recorder recorder = new Recorder();
		cache.apply(gl(1, CullMode.NONE, DepthState.OFF, separate, DepthBias.NONE), recorder);
		assertEquals(GlBlendFactor.ONE, cache.tracker().getBlendSourceAlpha());
		assertEquals(GlBlendFactor.SRC_ALPHA, cache.tracker().getBlendSource());
		assertTrue(recorder.calls.contains("blendEquation=ADD,MAX"));
	}

	@Test
	void theDepthBiasFlagFollowsThePolygonMode() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.apply(gl(1, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, new DepthBias(1f, 1f, 0f)), recorder);
		assertTrue(recorder.calls.contains("flag_polygonOffsetFill=true"));
		assertTrue(recorder.calls.contains("polygonOffset=1.0,1.0"));
		assertFalse(cache.isFlagApplied(GlFlag.flag_polygonOffsetLine));
	}

	@Test
	void theDepthBiasClampIsWrittenOnlyWhenItChanges() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		final GlPipelineState clamped = gl(1, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, new DepthBias(1f, 2f, 0.5f));
		cache.apply(clamped, recorder);
		assertTrue(recorder.calls.contains("polygonOffset=2.0,1.0,0.5"), recorder.calls.toString());
		recorder.calls.clear();
		cache.apply(clamped, recorder);
		assertFalse(recorder.calls.stream().anyMatch(call -> call.startsWith("polygonOffset")));
		final GlPipelineState wider = gl(1, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, new DepthBias(1f, 2f, 0.75f));
		cache.apply(wider, recorder);
		assertTrue(recorder.calls.contains("polygonOffset=2.0,1.0,0.75"), recorder.calls.toString());
	}

	@Test
	void samplersAndUniformRangesAreDiffed() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.bindSampler(3, 11, recorder);
		cache.bindSampler(3, 11, recorder);
		cache.bindUniformRange(16, 4, 256, 1024, recorder);
		cache.bindUniformRange(16, 4, 256, 1024, recorder);
		cache.bindUniformRange(16, 4, 512, 1024, recorder);
		assertEquals(List.of("sampler3=11", "ubo16=4,256,1024", "ubo16=4,512,1024"), recorder.calls);
		cache.bufferDeleted(4);
		cache.samplerDeleted(11);
		assertEquals(0, cache.sampler(3));
		recorder.calls.clear();
		cache.bindUniformRange(16, 4, 512, 1024, recorder);
		assertEquals(1, recorder.calls.size());
	}

	@Test
	void aTextureDeletedIsToldToTheListeners() {
		final GlStateCache cache = new GlStateCache();
		final List<Integer> names = new ArrayList<>();
		final IntConsumer listener = names::add;
		cache.addTextureDeletedListener(listener);
		cache.textureDeleted(12);
		cache.removeTextureDeletedListener(listener);
		cache.textureDeleted(13);
		assertEquals(List.of(12), names);
	}

	@Test
	void theDrawsForceWhatThePipelinesDoNotModelOnce() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.apply(gl(4, CullMode.BACK, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		for (final String expected : List.of("stencilFunc=519,0,-1", "stencilOp=7680,7680,7680", "stencilMask=-1")) {
			assertTrue(recorder.calls.contains(expected), expected + " in " + recorder.calls);
		}
		recorder.calls.clear();
		cache.apply(gl(4, CullMode.BACK, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		assertEquals(List.of(), recorder.calls, "forced once, written once");
	}

	@Test
	void theClipControlTheVertexArrayAndThePixelAlignmentAreDiffed() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.clipControl(true, recorder);
		cache.clipControl(true, recorder);
		cache.bindVertexArray(4, recorder);
		cache.bindVertexArray(4, recorder);
		cache.unpackAlignment(1, recorder);
		cache.unpackAlignment(1, recorder);
		cache.packAlignment(4, recorder);
		assertEquals(List.of("clipControl=true", "vao=4", "unpack=1", "pack=4"), recorder.calls);
		assertEquals(1, cache.clipControl());
		assertEquals(1, cache.unpackAlignment());
		cache.vertexArrayDeleted(4);
		assertEquals(0, cache.vertexArray());
		cache.forgetApiState();
		assertEquals(-1, cache.clipControl(), "a new context: unknown");
		assertEquals(-1, cache.vertexArray());
	}

	@Test
	void aFramebufferDeletedIsNotBoundAnyMore() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.bindDrawFramebuffer(4, recorder);
		cache.bindReadFramebuffer(4, recorder);
		cache.framebufferDeleted(4);
		assertEquals(0, cache.tracker().getDrawFramebuffer());
		assertEquals(0, cache.tracker().getReadFramebuffer());
	}
}
