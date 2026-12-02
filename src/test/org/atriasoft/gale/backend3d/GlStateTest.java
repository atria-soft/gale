package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.junit.jupiter.api.Test;

/** The tracking and the restore of the OpenGL state, without a context: the sink records what would be set. */
class GlStateTest {
	/** Records the calls and applies them to the state, as the facade does. */
	private static final class Recorder implements GlState.Sink {
		final GlState state;
		final List<String> calls = new ArrayList<>();

		Recorder(final GlState state) {
			this.state = state;
		}

		@Override
		public void bindDrawFramebuffer(final int framebuffer) {
			this.calls.add("draw=" + framebuffer);
			this.state.setDrawFramebuffer(framebuffer);
		}

		@Override
		public void bindReadFramebuffer(final int framebuffer) {
			this.calls.add("read=" + framebuffer);
			this.state.setReadFramebuffer(framebuffer);
		}

		@Override
		public void viewport(final PixelRect rect) {
			this.calls.add("viewport=" + rect);
			this.state.setViewport(rect);
		}

		@Override
		public void scissor(final PixelRect rect) {
			this.calls.add("scissor=" + rect);
			this.state.setScissor(rect);
		}

		@Override
		public void blendFunc(final BlendFactor source, final BlendFactor destination) {
			this.calls.add("blend=" + source + "," + destination);
			this.state.setBlendFunc(source, destination);
		}

		@Override
		public void blendColor(final float r, final float g, final float b, final float a) {
			this.calls.add("blendColor=" + r + "," + g + "," + b + "," + a);
			this.state.setBlendColor(r, g, b, a);
		}

		@Override
		public void depthFunc(final CompareFunc func) {
			this.calls.add("depthFunc=" + func);
			this.state.setDepthFunc(func);
		}

		@Override
		public void depthMask(final boolean mask) {
			this.calls.add("depthMask=" + mask);
			this.state.setDepthMask(mask);
		}

		@Override
		public void polygonOffset(final float factor, final float units) {
			this.calls.add("offset=" + factor + "," + units);
			this.state.setPolygonOffset(factor, units);
		}

		@Override
		public void polygonMode(final PolygonMode mode) {
			this.calls.add("mode=" + mode);
			this.state.setPolygonMode(mode);
		}

		@Override
		public void clearColor(final float r, final float g, final float b, final float a) {
			this.calls.add("clearColor=" + r + "," + g + "," + b + "," + a);
			this.state.setClearColor(r, g, b, a);
		}

		@Override
		public void clearDepth(final float depth) {
			this.calls.add("clearDepth=" + depth);
			this.state.setClearDepth(depth);
		}

		@Override
		public void useProgram(final int program) {
			this.calls.add("program=" + program);
			this.state.setProgram(program);
		}

		@Override
		public void bindTexture2D(final int texture) {
			this.calls.add("texture=" + texture);
			this.state.setTexture2D(texture);
		}

		@Override
		public void flag(final Flag flag, final boolean enabled) {
			this.calls.add(flag + "=" + enabled);
			this.state.setFlag(flag, enabled);
		}

		@Override
		public void flagsDone() {
			this.calls.add("flagsDone");
		}
	}

	@Test
	void startsInTheStateOfOpenGL() {
		final GlState state = new GlState();
		assertEquals(0, state.getDrawFramebuffer());
		assertEquals(0, state.getReadFramebuffer());
		assertNull(state.getViewport());
		assertNull(state.getScissor());
		assertEquals(BlendFactor.ONE, state.getBlendSource());
		assertEquals(BlendFactor.ZERO, state.getBlendDestination());
		assertEquals(CompareFunc.LESS, state.getDepthFunc());
		assertTrue(state.isDepthMask());
		assertEquals(PolygonMode.FILL, state.getPolygonMode());
		assertEquals(1.0f, state.getClearDepth());
		assertFalse(state.isEnabled(Flag.flag_depthTest));
	}

	@Test
	void nothingChangedNothingSet() {
		final GlState state = new GlState();
		state.setViewport(new PixelRect(0, 0, 640, 480));
		state.setFlag(Flag.flag_blend, true);
		final GlState saved = state.copy();
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertTrue(recorder.calls.isEmpty(), recorder.calls.toString());
	}

	@Test
	void copyIsIndependent() {
		final GlState state = new GlState();
		state.setBlendColor(1, 2, 3, 4);
		state.setFlag(Flag.flag_blend, true);
		final GlState saved = state.copy();
		state.setBlendColor(0, 0, 0, 0);
		state.setFlag(Flag.flag_blend, false);
		state.setDrawFramebuffer(7);
		assertEquals(3.0f, saved.getBlendColor().b());
		assertTrue(saved.isEnabled(Flag.flag_blend));
		assertEquals(0, saved.getDrawFramebuffer());
	}

	@Test
	void onlyWhatChangedIsSetAgain() {
		final GlState state = new GlState();
		state.setViewport(new PixelRect(10, 20, 640, 480));
		state.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
		state.setFlag(Flag.flag_blend, true);
		state.setFlag(Flag.flag_depthTest, true);
		final GlState saved = state.copy();

		state.setDrawFramebuffer(3);
		state.setReadFramebuffer(3);
		state.setViewport(new PixelRect(0, 0, 100, 100));
		state.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE);
		state.setBlendColor(0, 0, 0, 0.5f);
		state.setDepthFunc(CompareFunc.ALWAYS);
		state.setDepthMask(false);
		state.setPolygonOffset(1, 1);
		state.setPolygonMode(PolygonMode.LINE);
		state.setClearColor(1, 0, 0, 1);
		state.setClearDepth(0.5f);
		state.setProgram(9);
		state.setTexture2D(4);
		state.setScissor(new PixelRect(1, 2, 3, 4));
		state.setFlag(Flag.flag_blend, false);
		state.setFlag(Flag.flag_scissorTest, true);

		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("draw=0", "read=0", "viewport=PixelRect[x=10, y=20, width=640, height=480]",
				"blend=SRC_ALPHA,ONE_MINUS_SRC_ALPHA", "blendColor=0.0,0.0,0.0,0.0", "depthFunc=LESS", "depthMask=true",
				"offset=0.0,0.0", "mode=FILL", "clearColor=0.0,0.0,0.0,0.0", "clearDepth=1.0", "program=0", "texture=0",
				Flag.flag_blend + "=true", Flag.flag_scissorTest + "=false", "flagsDone"), recorder.calls);
		// What the state was not told about stays: the scissor box was unknown at the start.
		assertEquals(new PixelRect(1, 2, 3, 4), state.getScissor());
		// Set again, there is nothing left to do.
		recorder.calls.clear();
		saved.applyDifferences(state, recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void unknownStatesAreLeftAlone() {
		final GlState state = new GlState();
		state.setBlendFunc(null, null);
		state.setDepthFunc(null);
		final GlState saved = state.copy();
		state.setBlendFunc(BlendFactor.ONE, BlendFactor.ONE);
		state.setDepthFunc(CompareFunc.GREATER);
		state.setViewport(new PixelRect(0, 0, 1, 1));
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void deletedObjectsAreUnbound() {
		final GlState state = new GlState();
		state.setDrawFramebuffer(5);
		state.setReadFramebuffer(6);
		state.setTexture2D(8);
		state.framebufferDeleted(5);
		state.textureDeleted(7);
		assertEquals(0, state.getDrawFramebuffer());
		assertEquals(6, state.getReadFramebuffer());
		assertEquals(8, state.getTexture2D());
		state.textureDeleted(8);
		assertEquals(0, state.getTexture2D());
	}

	@Test
	void rawConstantsMapToTheEnums() {
		assertEquals(BlendFactor.CONSTANT_ALPHA, BlendFactor.fromGl(BlendFactor.CONSTANT_ALPHA.glValue()));
		assertNull(BlendFactor.fromGl(-1));
		assertEquals(CompareFunc.LEQUAL, CompareFunc.fromGl(CompareFunc.LEQUAL.glValue()));
		assertNull(CompareFunc.fromGl(-1));
	}

	@Test
	void scopeRestoresOnceWhenClosed() {
		final GlState state = new GlState();
		state.setDrawFramebuffer(2);
		final GlState saved = state.copy();
		final Recorder recorder = new Recorder(state);
		final OpenGL.StateScope scope = new OpenGL.StateScope(saved, () -> saved.applyDifferences(state, recorder));
		state.setDrawFramebuffer(9);
		assertTrue(recorder.calls.isEmpty());
		scope.close();
		assertEquals(List.of("draw=2"), recorder.calls);
		assertEquals(2, state.getDrawFramebuffer());
		state.setDrawFramebuffer(9);
		scope.close();
		assertEquals(List.of("draw=2"), recorder.calls);
		assertEquals(2, scope.saved().getDrawFramebuffer());
	}

	@Test
	void scopeRestoresWhenTheBlockThrows() {
		final GlState state = new GlState();
		final GlState saved = state.copy();
		final Recorder recorder = new Recorder(state);
		try (OpenGL.StateScope scope = new OpenGL.StateScope(saved, () -> saved.applyDifferences(state, recorder))) {
			state.setDepthMask(false);
			throw new IllegalStateException("draw failed");
		} catch (final IllegalStateException expected) {
			assertEquals("draw failed", expected.getMessage());
		}
		assertEquals(List.of("depthMask=true"), recorder.calls);
	}
}
