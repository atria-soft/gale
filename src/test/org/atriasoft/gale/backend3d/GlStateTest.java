package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
		public void viewport(final int x, final int y, final int width, final int height) {
			this.calls.add("viewport=" + x + "," + y + "," + width + "," + height);
			this.state.setViewport(x, y, width, height);
		}

		@Override
		public void scissor(final int x, final int y, final int width, final int height) {
			this.calls.add("scissor=" + x + "," + y + "," + width + "," + height);
			this.state.setScissor(x, y, width, height);
		}

		@Override
		public void blendFunc(final BlendFactor source, final BlendFactor destination) {
			this.calls.add("blend=" + source + "," + destination);
			this.state.setBlendFunc(source, destination);
		}

		@Override
		public void blendFuncSeparate(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
				final BlendFactor destinationAlpha) {
			this.calls.add("blendSeparate=" + source + "," + destination + "," + sourceAlpha + "," + destinationAlpha);
			this.state.setBlendFuncSeparate(source, destination, sourceAlpha, destinationAlpha);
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
		public void activeTexture(final int unit) {
			this.calls.add("unit=" + unit);
			this.state.setActiveTexture(unit);
		}

		@Override
		public void bindTexture2D(final int texture) {
			this.calls.add("texture=" + texture + "@" + this.state.getActiveTexture());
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
		state.setViewport(0, 0, 640, 480);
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
	void rectanglesAndColoursAreUpdatedInPlaceAndCopiedApart() {
		final GlState state = new GlState();
		assertNull(state.getViewport());
		state.setViewport(1, 2, 30, 40);
		state.setScissor(5, 6, 7, 8);
		state.setClearColor(0.1f, 0.2f, 0.3f, 0.4f);
		final GlState saved = state.copy();
		state.setViewport(0, 0, 9, 9);
		state.setScissor(0, 0, 1, 1);
		state.setClearColor(1, 1, 1, 1);
		assertEquals(new PixelRect(1, 2, 30, 40), saved.getViewport());
		assertEquals(new PixelRect(5, 6, 7, 8), saved.getScissor());
		assertEquals(0.3f, saved.getClearColor().b());
		assertEquals(new PixelRect(0, 0, 9, 9), state.getViewport());
		assertEquals(30, saved.getViewportWidth());
		assertEquals(40, saved.getViewportHeight());
		assertEquals(0, new GlState().getViewportWidth());
		// A state that knows no viewport sets none, one that knows it sets it where the other has none.
		final Recorder recorder = new Recorder(new GlState());
		saved.applyDifferences(recorder.state, recorder);
		assertEquals(List.of("viewport=1,2,30,40", "scissor=5,6,7,8", "clearColor=0.1,0.2,0.3,0.4"), recorder.calls);
	}

	@Test
	void onlyWhatChangedIsSetAgain() {
		final GlState state = new GlState();
		state.setViewport(10, 20, 640, 480);
		state.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
		state.setFlag(Flag.flag_blend, true);
		state.setFlag(Flag.flag_depthTest, true);
		final GlState saved = state.copy();

		state.setDrawFramebuffer(3);
		state.setReadFramebuffer(3);
		state.setViewport(0, 0, 100, 100);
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
		state.setScissor(1, 2, 3, 4);
		state.setFlag(Flag.flag_blend, false);
		state.setFlag(Flag.flag_scissorTest, true);

		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("draw=0", "read=0", "viewport=10,20,640,480",
				"blend=SRC_ALPHA,ONE_MINUS_SRC_ALPHA", "blendColor=0.0,0.0,0.0,0.0", "depthFunc=LESS", "depthMask=true",
				"offset=0.0,0.0", "mode=FILL", "clearColor=0.0,0.0,0.0,0.0", "clearDepth=1.0", "program=0", "texture=0@0",
				Flag.flag_blend + "=true", Flag.flag_scissorTest + "=false", "flagsDone"), recorder.calls);
		// What the state was not told about stays: the scissor box was unknown at the start.
		assertEquals(new PixelRect(1, 2, 3, 4), state.getScissor());
		// Set again, there is nothing left to do.
		recorder.calls.clear();
		saved.applyDifferences(state, recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void aSeparateAlphaBlendIsRestoredApart() {
		final GlState state = new GlState();
		state.setBlendFuncSeparate(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendFactor.ONE, BlendFactor.ZERO);
		final GlState saved = state.copy();
		state.setBlendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("blendSeparate=SRC_ALPHA,ONE_MINUS_SRC_ALPHA,ONE,ZERO"), recorder.calls);
		// a plain glBlendFunc sets the alpha factors too
		state.setBlendFunc(BlendFactor.ONE, BlendFactor.ONE);
		assertEquals(BlendFactor.ONE, state.getBlendSourceAlpha());
		assertEquals(BlendFactor.ONE, state.getBlendDestinationAlpha());
	}

	@Test
	void unknownStatesAreLeftAlone() {
		final GlState state = new GlState();
		state.setBlendFunc(null, null);
		state.setDepthFunc(null);
		final GlState saved = state.copy();
		state.setBlendFunc(BlendFactor.ONE, BlendFactor.ONE);
		state.setDepthFunc(CompareFunc.GREATER);
		state.setViewport(0, 0, 1, 1);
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
	void textureBindingsAreKeptPerUnit() {
		final GlState state = new GlState();
		state.setTexture2D(3);
		state.setActiveTexture(4);
		state.setTexture2D(9);
		assertEquals(4, state.getActiveTexture());
		assertEquals(9, state.getTexture2D());
		assertEquals(3, state.getTexture2D(0));
		state.setActiveTexture(0);
		assertEquals(3, state.getTexture2D());
		state.textureDeleted(9);
		assertEquals(0, state.getTexture2D(4));
		assertEquals(3, state.getTexture2D(0));
		assertThrows(IllegalArgumentException.class, () -> state.setActiveTexture(GlState.MAX_TEXTURE_UNITS));
	}

	@Test
	void aTextureBoundOnAnotherUnitIsRestoredOnItsOwnUnit() {
		// A framebuffer set-up (the old shadow maps of ege) after a forceActiveTexture(0): the scope binds a texture while another unit is
		// the active one, and must not leave it bound on the unit of the caller.
		final GlState state = new GlState();
		state.setTexture2D(11);
		final GlState saved = state.copy();
		state.setActiveTexture(5);
		state.setTexture2D(42);
		state.setActiveTexture(0);
		state.setTexture2D(7);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("texture=11@0", "unit=5", "texture=0@5", "unit=0"), recorder.calls);
		assertEquals(11, state.getTexture2D(0));
		assertEquals(0, state.getTexture2D(5));
		assertEquals(0, state.getActiveTexture());
	}

	@Test
	void theSavedActiveUnitIsSelectedAgain() {
		final GlState state = new GlState();
		state.setActiveTexture(2);
		state.setTexture2D(6);
		final GlState saved = state.copy();
		state.setActiveTexture(7);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("unit=2"), recorder.calls);
		// A binding on the unit 7 is undone on the unit 7, and the unit 2 is selected last.
		state.setActiveTexture(7);
		state.setTexture2D(1);
		state.setActiveTexture(2);
		recorder.calls.clear();
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("unit=7", "texture=0@7", "unit=2"), recorder.calls);
	}

	@Test
	void aDeletedTextureIsUnboundOnEveryUnit() {
		final GlState state = new GlState();
		state.setTexture2D(8);
		state.setActiveTexture(3);
		state.setTexture2D(8);
		state.textureDeleted(8);
		assertEquals(0, state.getTexture2D(0));
		assertEquals(0, state.getTexture2D(3));
	}

	@Test
	void aFramebufferDeletedInTheScopeIsNotBoundAgain() {
		final GlState state = new GlState();
		state.setDrawFramebuffer(5);
		state.setReadFramebuffer(5);
		final GlState saved = state.copy();
		// Another framebuffer is bound, then the saved one is deleted.
		state.setDrawFramebuffer(7);
		state.setReadFramebuffer(7);
		state.framebufferDeleted(5);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("draw=0", "read=0"), recorder.calls);
		assertEquals(0, state.getDrawFramebuffer());
		// Nothing to set where the window is already bound.
		recorder.calls.clear();
		saved.applyDifferences(state, recorder);
		assertEquals(List.of(), recorder.calls);
	}

	@Test
	void aTextureDeletedInTheScopeIsNotBoundAgain() {
		final GlState state = new GlState();
		state.setActiveTexture(2);
		state.setTexture2D(9);
		final GlState saved = state.copy();
		state.setTexture2D(10);
		state.textureDeleted(9);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("texture=0@2"), recorder.calls);
	}

	@Test
	void aNameGeneratedAgainCanBeBoundAgain() {
		final GlState state = new GlState();
		state.setDrawFramebuffer(5);
		state.setTexture2D(9);
		final GlState saved = state.copy();
		state.framebufferDeleted(5);
		state.textureDeleted(9);
		// OpenGL gave the names again: they name new objects, which the state may use.
		state.framebufferGenerated(5);
		state.textureGenerated(9);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("draw=5", "texture=9@0"), recorder.calls);
	}

	@Test
	void restoringTheProgramGivenUp() {
		// -1: given up since the last finish(); the facade only forgets the program, OpenGL is not told.
		final GlState state = new GlState();
		state.setProgram(-1);
		final GlState saved = state.copy();
		state.setProgram(4);
		final Recorder recorder = new Recorder(state);
		saved.applyDifferences(state, recorder);
		assertEquals(List.of("program=-1"), recorder.calls);
		assertEquals(-1, state.getProgram());
		// And from the other side: the program is used again.
		final GlState used = new GlState();
		used.setProgram(6);
		recorder.calls.clear();
		used.applyDifferences(state, recorder);
		assertEquals(List.of("program=6"), recorder.calls);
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
