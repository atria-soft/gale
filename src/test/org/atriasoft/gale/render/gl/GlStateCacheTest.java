package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import org.atriasoft.gale.backend3d.BlendFactor;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.PolygonMode;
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

/** The diffing of the state cache shared by the facade and the OpenGL device, without a context: the writer records the calls. */
class GlStateCacheTest {
	/** Records what the cache says must be written. */
	private static final class Recorder implements GlStateCache.Writer {
		final List<String> calls = new ArrayList<>();

		@Override
		public void flag(final Flag flag, final boolean enabled) {
			this.calls.add(flag + "=" + enabled);
		}

		@Override
		public void blendFunc(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
				final BlendFactor destinationAlpha) {
			this.calls.add("blendFunc=" + source + "," + destination + "," + sourceAlpha + "," + destinationAlpha);
		}

		@Override
		public void blendEquation(final BlendOp color, final BlendOp alpha) {
			this.calls.add("blendEquation=" + color + "," + alpha);
		}

		@Override
		public void depthFunc(final CompareFunc func) {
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
		public void polygonMode(final PolygonMode mode) {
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
		public void clearColor(final float r, final float g, final float b, final float a) {
			this.calls.add("clearColor=" + r + "," + g + "," + b + "," + a);
		}

		@Override
		public void clearDepth(final float depth) {
			this.calls.add("clearDepth=" + depth);
		}

		@Override
		public void activeTexture(final int unit) {
			this.calls.add("activeTexture=" + unit);
		}

		@Override
		public void bindTexture2D(final int texture) {
			this.calls.add("texture2D=" + texture);
		}

		@Override
		public void bindTextureUnit(final int unit, final int texture) {
			this.calls.add("textureUnit" + unit + "=" + texture);
		}

		@Override
		public void bindTextureTarget(final int unit, final int target, final int texture, final int activeUnit) {
			this.calls.add("textureTarget" + unit + "/" + Integer.toHexString(target) + "=" + texture);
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
		assertEquals(CompareFunc.LESS, translated.depthFunc());
		assertTrue(translated.blend());
		assertEquals(BlendFactor.SRC_ALPHA, translated.blendSource());
		assertEquals(BlendFactor.ONE_MINUS_SRC_ALPHA, translated.blendDestinationAlpha());
		assertEquals(PolygonMode.FILL, translated.polygonMode());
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
	void theFacadeAndTheDeviceSeeTheSameTracker() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		final GlPipelineState alpha = gl(5, CullMode.BACK, DepthState.LESS_WRITE, BlendState.ALPHA, DepthBias.NONE);
		cache.apply(alpha, recorder);
		assertEquals(5, cache.tracker().getProgram());
		assertEquals(BlendFactor.SRC_ALPHA, cache.tracker().getBlendSource());
		assertTrue(cache.tracker().isDepthMask());
		assertTrue(cache.flagStates().get(Flag.flag_blend).current);
		// the facade changes the blend function and the program behind the device's back: the next draw writes both again
		cache.tracker().setBlendFunc(BlendFactor.ONE, BlendFactor.ONE);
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
		assertEquals(BlendFactor.ONE, cache.tracker().getBlendSourceAlpha());
		assertEquals(BlendFactor.SRC_ALPHA, cache.tracker().getBlendSource());
		assertTrue(recorder.calls.contains("blendEquation=ADD,MAX"));
	}

	@Test
	void theFlagsAppliedAreSharedAndTheFacadeIsToldTheyChanged() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.takeFlagsDirty();
		cache.apply(gl(1, CullMode.BACK, DepthState.LESS_WRITE, BlendState.ALPHA, DepthBias.NONE), recorder);
		assertTrue(cache.takeFlagsDirty());
		assertFalse(cache.takeFlagsDirty());
		// the facade asks for no blend: the flag asked for stays apart from the flag applied
		assertFalse(cache.flagStates().get(Flag.flag_blend).mustBeSet);
		assertTrue(cache.flagStates().get(Flag.flag_blend).current);
	}

	@Test
	void theDepthBiasFlagFollowsThePolygonMode() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.apply(gl(1, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, new DepthBias(1f, 1f, 0f)), recorder);
		assertTrue(recorder.calls.contains("flag_polygonOffsetFill=true"));
		assertTrue(recorder.calls.contains("polygonOffset=1.0,1.0"));
		assertFalse(cache.flagStates().get(Flag.flag_polygonOffsetLine).current);
	}

	@Test
	void theDepthBiasClampIsWrittenAgainAfterAFacadePolygonOffset() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		final GlPipelineState clamped = gl(1, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, new DepthBias(1f, 2f, 0.5f));
		cache.apply(clamped, recorder);
		assertTrue(recorder.calls.contains("polygonOffset=2.0,1.0,0.5"), recorder.calls.toString());
		recorder.calls.clear();
		cache.apply(clamped, recorder);
		assertFalse(recorder.calls.stream().anyMatch(call -> call.startsWith("polygonOffset")));
		// the facade's glPolygonOffset with the same factors sets the clamp back to 0
		cache.polygonOffsetClampSet(0f);
		cache.apply(clamped, recorder);
		assertTrue(recorder.calls.contains("polygonOffset=2.0,1.0,0.5"), recorder.calls.toString());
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
	void aCacheIsNotTouchedUntilTheApiWrites() {
		final GlStateCache cache = new GlStateCache();
		assertFalse(cache.isApiTouched(), "a new cache: the facade path must not change while the API is unused");
		cache.forgetApiState();
		assertFalse(cache.isApiTouched(), "a new device forgets what the API set, it writes nothing");
		final Recorder recorder = new Recorder();
		cache.restoreForFacade(recorder);
		assertEquals(List.of(), recorder.calls);
		assertEquals(0, cache.handBackCount(), "nothing to give back is not a hand-back");
		cache.clipControl(false, recorder);
		assertTrue(cache.isApiTouched(), "an unknown clip control written is a write");
		cache.restoreForFacade(recorder);
		cache.restoreForFacade(recorder);
		assertEquals(1, cache.handBackCount(), "one hand-back per write of the API, however often the facade asks");
	}

	@Test
	void whatAPassGivesBackItselfIsNotAWriteOfTheApi() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.beginOwnWrites();
		cache.bindDrawFramebuffer(5, recorder);
		cache.viewport(0, 0, 64, 64, recorder);
		cache.scissor(0, 0, 64, 64, recorder);
		cache.useProgram(7, recorder);
		cache.endOwnWrites();
		assertFalse(cache.isApiTouched(), "the pass's framebuffer, viewport, scissor box and program: it gives them back itself");
		assertEquals(5, cache.tracker().getDrawFramebuffer(), "but they are written, and tracked");
		cache.restoreForFacade(recorder);
		assertEquals(0, cache.handBackCount(), "nothing to hand back");
		// outside the brackets the writes count again
		cache.viewport(0, 0, 32, 32, recorder);
		assertTrue(cache.isApiTouched());
		cache.restoreForFacade(recorder);
		assertEquals(1, cache.handBackCount());
		// brackets nest, and an unbalanced end is harmless
		cache.beginOwnWrites();
		cache.beginOwnWrites();
		cache.endOwnWrites();
		cache.scissor(1, 1, 2, 2, recorder);
		assertFalse(cache.isApiTouched(), "still inside the outer bracket");
		cache.endOwnWrites();
		cache.endOwnWrites();
		cache.scissor(3, 3, 2, 2, recorder);
		assertTrue(cache.isApiTouched());
	}

	@Test
	void theFacadeGetsBackWhatItHadWhenTheApiFirstWrote() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		// the facade's state: depth LEQUAL without write, alpha blending, a mask without alpha, wide lines, texture 30 on
		// unit 3 (unit 1 selected), a cube on unit 5, depth test and blend applied, a viewport and a program
		cache.tracker().setDepthFunc(CompareFunc.LEQUAL);
		cache.tracker().setDepthMask(false);
		cache.tracker().setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
		cache.colorMaskSet(true, true, true, false);
		cache.lineWidthSet(2f);
		cache.tracker().setActiveTexture(3);
		cache.tracker().setTexture2D(30);
		cache.tracker().setActiveTexture(5);
		cache.cubeTextureSet(31);
		cache.tracker().setActiveTexture(1);
		cache.flagStates().get(Flag.flag_depthTest).current = true;
		cache.flagStates().get(Flag.flag_blend).current = true;
		cache.tracker().setViewport(0, 0, 640, 480);
		cache.tracker().setProgram(9);
		// the API draws: its pipeline, a texture on unit 3, a cube on unit 5, its viewport, scissor, blend constant
		cache.apply(gl(4, CullMode.FRONT, DepthState.LESS_WRITE, BlendState.ADDITIVE, new DepthBias(1f, 1f, 0.25f)), recorder);
		cache.bindTexture(3, GlStateCache.TARGET_2D, 40, recorder);
		cache.bindTexture(5, GlStateCache.TARGET_CUBE, 41, recorder);
		cache.bindVertexArray(12, recorder);
		cache.flag(Flag.flag_scissorTest, true, recorder);
		cache.viewport(8, 8, 64, 64, recorder);
		cache.scissor(8, 8, 32, 32, recorder);
		cache.blendColor(0.5f, 0.5f, 0.5f, 0.5f, recorder);
		assertEquals(40, cache.tracker().getTexture2D(3), "the API's binds go through the facade's tracker");
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		final List<String> calls = recorder.calls;
		for (final String expected : List.of("depthFunc=LEQUAL", "depthMask=false", "colorMask=truetruetruefalse", "lineWidth=2.0",
				"blendFunc=SRC_ALPHA,ONE_MINUS_SRC_ALPHA,SRC_ALPHA,ONE_MINUS_SRC_ALPHA", "blendColor=0.0,0.0,0.0,0.0", "vao=0",
				"polygonOffset=0.0,0.0", "activeTexture=3", "texture2D=30", "activeTexture=1", "textureTarget5/8513=31",
				"flag_scissorTest=false", "flag_cullFace=false", "flag_polygonOffsetFill=false", "cullFace=BACK",
				"clipControl=false")) {
			assertTrue(calls.contains(expected), expected + " in " + calls);
		}
		assertFalse(calls.stream().anyMatch(call -> call.startsWith("viewport") || call.startsWith("scissor") || call.startsWith("program")),
				"the viewport, the scissor box and the program are the pass's: " + calls);
		assertEquals(1, cache.tracker().getActiveTexture());
		assertEquals(30, cache.tracker().getTexture2D(3));
		assertEquals(CompareFunc.LEQUAL, cache.tracker().getDepthFunc());
		assertTrue(cache.flagStates().get(Flag.flag_depthTest).current);
		assertFalse(cache.isApiTouched());
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertEquals(List.of(), recorder.calls, "nothing to give back twice");
	}

	@Test
	void aTextureDeletedSinceIsNotBoundAgainAndTheNextWriteTakesANewSnapshot() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.tracker().setActiveTexture(2);
		cache.tracker().setTexture2D(30);
		cache.bindTexture(2, GlStateCache.TARGET_2D, 40, recorder);
		cache.textureDeleted(30);
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertFalse(recorder.calls.contains("texture2D=30"), recorder.calls.toString());
		// the facade sets a depth function of its own after that: the next API write remembers it
		cache.tracker().setDepthFunc(CompareFunc.GREATER);
		cache.apply(gl(4, CullMode.NONE, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertTrue(recorder.calls.contains("depthFunc=GREATER"), recorder.calls.toString());
	}

	@Test
	void theFacadeGetsItsAssumptionsBack() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.clipControl(true, recorder);
		cache.bindSampler(2, 8, recorder);
		cache.apply(gl(1, CullMode.FRONT, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		assertTrue(cache.isApiTouched());
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertTrue(recorder.calls.contains("clipControl=false"), recorder.calls.toString());
		assertTrue(recorder.calls.contains("cullFace=BACK"));
		assertTrue(recorder.calls.contains("sampler2=0"));
		assertFalse(cache.isApiTouched());
		assertEquals(0, cache.clipControl());
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void vertexArrayAndPixelAlignmentAreTrackedFromTheFacadeToo() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.vertexArraySet(4);
		cache.bindVertexArray(4, recorder);
		cache.unpackAlignmentSet(1);
		cache.unpackAlignment(1, recorder);
		cache.unpackAlignment(4, recorder);
		cache.colorMaskSet(true, true, true, false);
		assertEquals(List.of("unpack=4"), recorder.calls);
		assertEquals(7, cache.colorMask());
		cache.vertexArrayDeleted(4);
		assertEquals(0, cache.vertexArray());
	}

	@Test
	void theDrawsOfTheApiForceWhatThePipelinesDoNotModelAndTheFacadeGetsItBack() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		// the facade has the stencil test and alpha-to-coverage on, a stencil of its own, another unpack alignment
		cache.flagStates().get(Flag.flag_stencilTest).current = true;
		cache.flagStates().get(Flag.flag_sampleAlphaToCoverage).current = true;
		cache.flagStates().get(Flag.flag_depthClamp).current = true;
		cache.stencilFuncSet(0x0202, 3, 0x0F);
		cache.stencilOpSet(0x1E01, 0x1E00, 0x1E02);
		cache.stencilMaskSet(0x0F);
		cache.unpackAlignmentSet(8);
		cache.apply(gl(4, CullMode.BACK, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		for (final String expected : List.of("flag_stencilTest=false", "flag_sampleAlphaToCoverage=false", "flag_depthClamp=false",
				"stencilFunc=519,0,-1", "stencilOp=7680,7680,7680", "stencilMask=-1")) {
			assertTrue(recorder.calls.contains(expected), expected + " in " + recorder.calls);
		}
		assertFalse(cache.flagStates().get(Flag.flag_stencilTest).current);
		cache.unpackAlignment(1, recorder);
		recorder.calls.clear();
		cache.apply(gl(4, CullMode.BACK, DepthState.LESS_WRITE, BlendState.OPAQUE, DepthBias.NONE), recorder);
		assertEquals(List.of(), recorder.calls, "forced once, written once");
		cache.restoreForFacade(recorder);
		for (final String expected : List.of("flag_stencilTest=true", "flag_sampleAlphaToCoverage=true", "flag_depthClamp=true",
				"stencilFunc=514,3,15", "stencilOp=7681,7680,7682", "stencilMask=15", "unpack=8")) {
			assertTrue(recorder.calls.contains(expected), expected + " in " + recorder.calls);
		}
		assertTrue(cache.flagStates().get(Flag.flag_stencilTest).current);
		assertEquals(8, cache.unpackAlignment());
	}

	@Test
	void aPixelAlignmentOfTheApiIsGivenBackAsTheFacadesOrTheDefault() {
		final GlStateCache cache = new GlStateCache();
		final Recorder recorder = new Recorder();
		cache.packAlignment(1, recorder);
		cache.unpackAlignment(1, recorder);
		assertTrue(cache.isApiTouched(), "an alignment written is a write of the API");
		recorder.calls.clear();
		cache.restoreForFacade(recorder);
		assertTrue(recorder.calls.contains("pack=4") && recorder.calls.contains("unpack=4"), recorder.calls.toString());
		assertEquals(4, cache.unpackAlignment());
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
	void whatTheFacadeChangesInAFramebufferIsToldToTheListeners() {
		final GlStateCache cache = new GlStateCache();
		final List<String> told = new ArrayList<>();
		final GlStateCache.FramebufferListener listener = new GlStateCache.FramebufferListener() {
			@Override
			public void framebufferChanged(final int framebuffer) {
				told.add("framebuffer " + framebuffer);
			}

			@Override
			public void attachmentChanged(final int name, final boolean renderbuffer) {
				told.add((renderbuffer ? "renderbuffer " : "texture ") + name);
			}
		};
		cache.addFramebufferListener(listener);
		cache.framebufferGenerated(4);
		cache.tracker().setDrawFramebuffer(4);
		cache.framebufferAttached();
		cache.renderbufferBound(9);
		cache.renderbufferStorageSet();
		cache.tracker().setActiveTexture(2);
		cache.tracker().setTexture2D(2, 12);
		cache.textureImageSet();
		cache.textureDeleted(12);
		cache.renderbufferDeleted(9);
		cache.renderbufferStorageSet();
		cache.framebufferDeleted(4);
		assertEquals(0, cache.tracker().getDrawFramebuffer(), "a framebuffer deleted is not bound any more");
		cache.removeFramebufferListener(listener);
		cache.framebufferDeleted(5);
		assertEquals(List.of("framebuffer 4", "framebuffer 4", "renderbuffer 9", "texture 12", "texture 12", "renderbuffer 9", "renderbuffer 0",
				"framebuffer 4"), told);
	}

	@Test
	void theSharedCacheIsOneObject() {
		assertSame(GlStateCache.shared(), GlStateCache.shared());
		assertSame(GlStateCache.shared().tracker(), GlStateCache.shared().tracker());
	}
}
