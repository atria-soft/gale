package org.atriasoft.gale.render.gl;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

import org.atriasoft.gale.backend3d.BlendFactor;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.GlState;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.StateFlag;
import org.atriasoft.gale.backend3d.PolygonMode;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;

/**
 * What gale knows of the state of the OpenGL context, the one cache the facade ({@code backend3d.OpenGL}) and the
 * OpenGL backend of the render API ({@link GlDevice}) both write through (RENDER_API.md section 4). Nothing is read
 * back with a {@code glGet}.
 * <p>
 * It owns the {@link GlState} (viewport, scissor, blend, depth, polygon offset and mode, program, texture units, the
 * flags asked for), the flags <em>applied</em> (what OpenGL has, shared with the facade: a draw of the API changes
 * them, the next facade draw writes the difference with what it asks for), and what only the API touches: the cull
 * face and front face, the line width, the colour mask, the blend equations, {@code glClipControl}, the vertex array,
 * the sampler of each unit, the range bound on each uniform block point and the pixel storage alignments. A state
 * the cache has not seen set is <em>unknown</em> and is written by the next draw that needs it.
 * <p>
 * The diffing is pure: a {@link Writer} receives what must be written, and the cache records it as written. The
 * device makes the real OpenGL calls, the tests record them. Only the thread that owns the OpenGL context touches it.
 */
public final class GlStateCache {
	/** Texture units tracked (the 32 the facade can select). */
	public static final int UNITS = 32;
	/** Uniform block points tracked: 8 per set, three sets, the rest spare. */
	public static final int BLOCK_POINTS = 32;

	/** Before {@link #SHARED}: its constructor reads it. */
	private static final Flag[] FLAGS = Flag.values();
	private static final GlStateCache SHARED = new GlStateCache();

	/** Where the cache says a state must be written: the OpenGL calls of the device, or a recorder in a test. */
	public interface Writer {
		/**
		 * Enable or disable a capability.
		 * @param flag the flag
		 * @param enabled the new value
		 */
		void flag(Flag flag, boolean enabled);

		/**
		 * glBlendFuncSeparate.
		 * @param source colour source factor
		 * @param destination colour destination factor
		 * @param sourceAlpha alpha source factor
		 * @param destinationAlpha alpha destination factor
		 */
		void blendFunc(BlendFactor source, BlendFactor destination, BlendFactor sourceAlpha, BlendFactor destinationAlpha);

		/**
		 * glBlendEquationSeparate.
		 * @param color colour operation
		 * @param alpha alpha operation
		 */
		void blendEquation(BlendOp color, BlendOp alpha);

		/**
		 * glDepthFunc.
		 * @param func the function
		 */
		void depthFunc(CompareFunc func);

		/**
		 * glDepthMask.
		 * @param mask true to write the depth
		 */
		void depthMask(boolean mask);

		/**
		 * glPolygonOffset, or glPolygonOffsetClamp when the clamp is not 0.
		 * @param factor slope factor
		 * @param units constant units
		 * @param clamp largest offset, 0 for none
		 */
		void polygonOffset(float factor, float units, float clamp);

		/**
		 * glPolygonMode on both faces.
		 * @param mode the mode
		 */
		void polygonMode(PolygonMode mode);

		/**
		 * glCullFace (the culling itself is a flag).
		 * @param mode FRONT or BACK
		 */
		void cullFace(CullMode mode);

		/**
		 * glFrontFace.
		 * @param frontFace the winding of a front face
		 */
		void frontFace(FrontFace frontFace);

		/**
		 * glLineWidth.
		 * @param width width in pixels
		 */
		void lineWidth(float width);

		/**
		 * glColorMask.
		 * @param red write red
		 * @param green write green
		 * @param blue write blue
		 * @param alpha write alpha
		 */
		void colorMask(boolean red, boolean green, boolean blue, boolean alpha);

		/**
		 * glClipControl, lower left origin.
		 * @param zeroToOne true for a depth range of [0, 1] (the API), false for [-1, 1] (the facade)
		 */
		void clipControl(boolean zeroToOne);

		/**
		 * glUseProgram.
		 * @param program the program name
		 */
		void useProgram(int program);

		/**
		 * glBindVertexArray.
		 * @param vertexArray the vertex array name, 0 for none
		 */
		void bindVertexArray(int vertexArray);

		/**
		 * glBindSampler.
		 * @param unit the texture unit
		 * @param sampler the sampler name, 0 for none
		 */
		void bindSampler(int unit, int sampler);

		/**
		 * glBindBufferRange on GL_UNIFORM_BUFFER.
		 * @param point the block point
		 * @param buffer the buffer name
		 * @param offset byte offset
		 * @param size byte size
		 */
		void bindUniformRange(int point, int buffer, long offset, long size);

		/**
		 * glBindFramebuffer(GL_DRAW_FRAMEBUFFER).
		 * @param framebuffer the framebuffer, 0 for the window
		 */
		void bindDrawFramebuffer(int framebuffer);

		/**
		 * glBindFramebuffer(GL_READ_FRAMEBUFFER).
		 * @param framebuffer the framebuffer, 0 for the window
		 */
		void bindReadFramebuffer(int framebuffer);

		/**
		 * glViewport.
		 * @param x left
		 * @param y bottom
		 * @param width width
		 * @param height height
		 */
		void viewport(int x, int y, int width, int height);

		/**
		 * glScissor.
		 * @param x left
		 * @param y bottom
		 * @param width width
		 * @param height height
		 */
		void scissor(int x, int y, int width, int height);

		/**
		 * glBlendColor.
		 * @param r red
		 * @param g green
		 * @param b blue
		 * @param a alpha
		 */
		void blendColor(float r, float g, float b, float a);

		/**
		 * glClearColor (the facade's clear value, given back).
		 * @param r red
		 * @param g green
		 * @param b blue
		 * @param a alpha
		 */
		void clearColor(float r, float g, float b, float a);

		/**
		 * glClearDepth (the facade's clear value, given back).
		 * @param depth the value
		 */
		void clearDepth(float depth);

		/**
		 * glActiveTexture (the facade's selected unit, given back).
		 * @param unit the unit, 0 to 31
		 */
		void activeTexture(int unit);

		/**
		 * glBindTexture(GL_TEXTURE_2D) on the active unit (the facade's texture, given back).
		 * @param texture the texture, 0 for none
		 */
		void bindTexture2D(int texture);

		/**
		 * glBindTextureUnit: a texture of the API on a unit, whatever its target, the active unit left alone.
		 * @param unit the unit
		 * @param texture the texture, not 0
		 */
		void bindTextureUnit(int unit, int texture);

		/**
		 * glBindTexture of a target on a unit, to put back what the facade had there (0 unbinds that target only).
		 * @param unit the unit
		 * @param target GL_TEXTURE_CUBE_MAP or GL_TEXTURE_2D_ARRAY
		 * @param texture the texture, 0 for none
		 * @param activeUnit the unit selected now, selected again after an unbind
		 */
		void bindTextureTarget(int unit, int target, int texture, int activeUnit);

		/**
		 * glPixelStorei(GL_UNPACK_ALIGNMENT).
		 * @param alignment 1, 2, 4 or 8
		 */
		void unpackAlignment(int alignment);

		/**
		 * glPixelStorei(GL_PACK_ALIGNMENT).
		 * @param alignment 1, 2, 4 or 8
		 */
		void packAlignment(int alignment);

		/**
		 * glStencilFunc (both faces).
		 * @param func the GL comparison function
		 * @param reference the reference value
		 * @param mask the mask ANDed with the reference and the stored value
		 */
		void stencilFunc(int func, int reference, int mask);

		/**
		 * glStencilOp (both faces).
		 * @param stencilFail GL action when the stencil test fails
		 * @param depthFail GL action when the stencil test passes and the depth test fails
		 * @param depthPass GL action when both pass
		 */
		void stencilOp(int stencilFail, int depthFail, int depthPass);

		/**
		 * glStencilMask (both faces).
		 * @param mask the bits that can be written
		 */
		void stencilMask(int mask);
	}

	/**
	 * Told when the facade changes what a framebuffer is made of: the views {@link GlInterop#currentTarget} keeps of the
	 * facade's framebuffers are read again from OpenGL after it. Render thread only.
	 */
	public interface FramebufferListener {
		/**
		 * A framebuffer got an attachment, or its name was generated or deleted: what it holds is to be read again.
		 * @param framebuffer the framebuffer name
		 */
		void framebufferChanged(int framebuffer);

		/**
		 * A texture or a renderbuffer got a new storage, or was deleted: the framebuffers that hold it are to be read again.
		 * @param name its name
		 * @param renderbuffer true for a renderbuffer, false for a texture
		 */
		void attachmentChanged(int name, boolean renderbuffer);
	}

	/** GL_ALWAYS, GL_KEEP and the full mask: the stencil state of the draws of the API (the OpenGL defaults too). */
	private static final int STENCIL_ALWAYS = 0x0207;
	private static final int STENCIL_KEEP = 0x1E00;
	private static final int STENCIL_FULL = 0xFFFFFFFF;
	private static final int STENCIL_VALUES = 7;
	/** The stencil values of a draw of the API: always passes, keeps, writes every bit. */
	private static final int[] API_STENCIL = { GlStateCache.STENCIL_ALWAYS, 0, GlStateCache.STENCIL_FULL, GlStateCache.STENCIL_KEEP,
			GlStateCache.STENCIL_KEEP, GlStateCache.STENCIL_KEEP, GlStateCache.STENCIL_FULL };
	/** The flags the pipelines do not model: every draw of the API has them off, the facade's values come back with the hand-back. */
	private static final Flag[] FORCED_OFF = { Flag.flag_stencilTest, Flag.flag_framebufferSRGB, Flag.flag_sampleAlphaToCoverage,
			Flag.flag_sampleCoverage, Flag.flag_depthClamp, Flag.flag_primitiveRestart, Flag.flag_primitiveRestartFixedIndex,
			Flag.flag_colorLogigOP, Flag.flag_clipDistanceI };

	/** GL_TEXTURE_2D, GL_TEXTURE_2D_ARRAY, GL_TEXTURE_CUBE_MAP: the targets {@link #bindTexture} tells apart. */
	public static final int TARGET_2D = 0x0DE1;
	public static final int TARGET_2D_ARRAY = 0x8C1A;
	public static final int TARGET_CUBE = 0x8513;

	private final GlState tracker = new GlState();
	private final Map<Flag, StateFlag> flagStates = new EnumMap<>(Flag.class);
	private boolean flagsDirty = false;
	private boolean apiTouched = false;
	private CullMode cullMode;
	private FrontFace frontFace;
	private float lineWidth = Float.NaN;
	/** The clamp of the polygon offset: only the API sets one (a glPolygonOffset of the facade sets it back to 0). */
	private float polygonOffsetClamp = 0f;
	private int colorMask = -1;
	private BlendOp blendColorOp;
	private BlendOp blendAlphaOp;
	private int clipControl = -1;
	private int vertexArray = -1;
	private int unpackAlignment = -1;
	private int packAlignment = -1;
	/** func, reference, value mask, stencil fail, depth fail, depth pass, write mask: what OpenGL has when {@link #stencilKnown}. */
	private final int[] stencil = new int[GlStateCache.STENCIL_VALUES];
	private boolean stencilKnown;
	private final int[] sampler = new int[GlStateCache.UNITS];
	private final int[] blockBuffer = new int[GlStateCache.BLOCK_POINTS];
	private final long[] blockOffset = new long[GlStateCache.BLOCK_POINTS];
	private final long[] blockSize = new long[GlStateCache.BLOCK_POINTS];
	/** The 2D array texture of each unit (only the API binds them), -1 unknown. */
	private final int[] textureArray = new int[GlStateCache.UNITS];
	/** The cube texture of each unit (the facade reports its own), -1 unknown. */
	private final int[] textureCube = new int[GlStateCache.UNITS];
	private boolean passOpen;
	/** Depth of the writes a pass makes of what it gives back itself ({@link #beginOwnWrites}). */
	private int ownWrites;
	/** The devices that keep objects keyed by a texture name (their framebuffers). */
	private final List<IntConsumer> textureListeners = new CopyOnWriteArrayList<>();
	/** The devices that keep views of the facade's framebuffers ({@link GlInterop#currentTarget}). */
	private final List<FramebufferListener> framebufferListeners = new CopyOnWriteArrayList<>();
	/** The renderbuffer the facade bound (its storage calls name no renderbuffer), 0 for none. */
	private int renderbuffer;
	/* What the facade had when the API first wrote after it: given back by restoreForFacade. */
	private final GlState facadeState = new GlState();
	private final boolean[] facadeFlags = new boolean[GlStateCache.FLAGS.length];
	private final int[] facadeCube = new int[GlStateCache.UNITS];
	private int facadeColorMask;
	private float facadeLineWidth;
	private int facadeUnpackAlignment;
	private int facadePackAlignment;
	private final int[] facadeStencil = new int[GlStateCache.STENCIL_VALUES];
	private final FacadeSink facadeSink = new FacadeSink();
	private Writer sinkWriter;
	/** Number of hand-backs: {@link #restoreForFacade} calls that had something to give back. */
	private long handBacks;

	/**
	 * Sets the facade's tracked states back through a {@link Writer}, and the tracker with them. The framebuffers, the
	 * viewport, the scissor box and the program are a pass's business (a facade draw inside a pass draws into it),
	 * the flags asked for are the facade's own: none of them is given back here.
	 */
	private final class FacadeSink implements GlState.Sink {
		@Override
		public void bindDrawFramebuffer(final int framebuffer) {
			// the pass's
		}

		@Override
		public void bindReadFramebuffer(final int framebuffer) {
			// the pass's
		}

		@Override
		public void viewport(final int x, final int y, final int width, final int height) {
			// the pass's
		}

		@Override
		public void scissor(final int x, final int y, final int width, final int height) {
			// the pass's
		}

		@Override
		public void blendFunc(final BlendFactor source, final BlendFactor destination) {
			blendFuncSeparate(source, destination, source, destination);
		}

		@Override
		public void blendFuncSeparate(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
				final BlendFactor destinationAlpha) {
			GlStateCache.this.sinkWriter.blendFunc(source, destination, sourceAlpha, destinationAlpha);
			GlStateCache.this.tracker.setBlendFuncSeparate(source, destination, sourceAlpha, destinationAlpha);
		}

		@Override
		public void blendColor(final float r, final float g, final float b, final float a) {
			GlStateCache.this.sinkWriter.blendColor(r, g, b, a);
			GlStateCache.this.tracker.setBlendColor(r, g, b, a);
		}

		@Override
		public void depthFunc(final CompareFunc func) {
			GlStateCache.this.sinkWriter.depthFunc(func);
			GlStateCache.this.tracker.setDepthFunc(func);
		}

		@Override
		public void depthMask(final boolean mask) {
			GlStateCache.this.sinkWriter.depthMask(mask);
			GlStateCache.this.tracker.setDepthMask(mask);
		}

		@Override
		public void polygonOffset(final float factor, final float units) {
			GlStateCache.this.sinkWriter.polygonOffset(factor, units, 0f);
			GlStateCache.this.tracker.setPolygonOffset(factor, units);
			GlStateCache.this.polygonOffsetClamp = 0f;
		}

		@Override
		public void polygonMode(final PolygonMode mode) {
			GlStateCache.this.sinkWriter.polygonMode(mode);
			GlStateCache.this.tracker.setPolygonMode(mode);
		}

		@Override
		public void clearColor(final float r, final float g, final float b, final float a) {
			GlStateCache.this.sinkWriter.clearColor(r, g, b, a);
			GlStateCache.this.tracker.setClearColor(r, g, b, a);
		}

		@Override
		public void clearDepth(final float depth) {
			GlStateCache.this.sinkWriter.clearDepth(depth);
			GlStateCache.this.tracker.setClearDepth(depth);
		}

		@Override
		public void useProgram(final int program) {
			// the facade sets its program before it draws (and a pass gives back the one it found)
		}

		@Override
		public void activeTexture(final int unit) {
			GlStateCache.this.sinkWriter.activeTexture(unit);
			GlStateCache.this.tracker.setActiveTexture(unit);
		}

		@Override
		public void bindTexture2D(final int texture) {
			GlStateCache.this.sinkWriter.bindTexture2D(texture);
			GlStateCache.this.tracker.setTexture2D(texture);
		}

		@Override
		public void flag(final Flag flag, final boolean enabled) {
			// the flags asked for are the facade's: the API changes the applied ones only
		}

		@Override
		public void flagsDone() {
			// nothing asked for changed
		}
	}

	/** A cache of a context just made: everything the API touches is unknown. */
	public GlStateCache() {
		for (final Flag flag : Flag.values()) {
			this.flagStates.put(flag, new StateFlag());
		}
		forgetApiState();
	}

	/**
	 * The cache of the context of the process: the one the facade writes through, and a {@link GlDevice} made without
	 * another one.
	 * @return the shared cache
	 */
	public static GlStateCache shared() {
		return GlStateCache.SHARED;
	}

	/**
	 * What the facade and the device both track.
	 * @return the live tracker
	 */
	public GlState tracker() {
		return this.tracker;
	}

	/**
	 * The flags asked for and applied, by the facade ({@code mustBeSet}) and by OpenGL ({@code current}).
	 * @return the live map, one entry per flag
	 */
	public Map<Flag, StateFlag> flagStates() {
		return this.flagStates;
	}

	/**
	 * Tell if a draw of the API changed an applied flag since the facade last looked.
	 * @return true when the facade must compare the flags again before its next draw
	 */
	public boolean takeFlagsDirty() {
		final boolean dirty = this.flagsDirty;
		this.flagsDirty = false;
		return dirty;
	}

	/**
	 * Tell if the API wrote any state it alone knows (clip control, samplers, culling...) since the last
	 * {@link #restoreForFacade}: the facade has nothing to restore otherwise.
	 * @return true when a facade draw must call {@link #restoreForFacade}
	 */
	public boolean isApiTouched() {
		return this.apiTouched;
	}

	/** A pass of the API opens: the facade may draw inside it, not bind another framebuffer. */
	public void beginPass() {
		this.passOpen = true;
	}

	/** The pass of the API closed. */
	public void endPass() {
		this.passOpen = false;
	}

	/**
	 * From now on, the writes do not count as writes of the API: no snapshot of the facade's state is taken for them, so
	 * the facade is not handed anything back for them. For a pass, for what it gives back itself: its framebuffers, its
	 * viewport, its scissor box and its program (which a hand-back never touches), and the scissor test, the colour mask
	 * and the depth mask a clear forces and the pass sets back to their value right after it. Anything else written
	 * between {@link #beginOwnWrites} and {@link #endOwnWrites} would be lost to the facade: keep these brackets around
	 * code that gives everything back. Calls nest.
	 */
	public void beginOwnWrites() {
		this.ownWrites++;
	}

	/** The writes are the API's again ({@link #beginOwnWrites}). */
	public void endOwnWrites() {
		if (this.ownWrites > 0) {
			this.ownWrites--;
		}
	}

	/**
	 * Tell if a flag is applied, by the facade or by the API.
	 * @param flag the flag
	 * @return what OpenGL has
	 */
	public boolean isFlagApplied(final Flag flag) {
		return this.flagStates.get(flag).current;
	}

	/**
	 * The colour mask as far as the cache knows.
	 * @return bit 0 red, 1 green, 2 blue, 3 alpha; -1 when nothing set it (OpenGL has every channel then)
	 */
	public int colorMaskBits() {
		return this.colorMask;
	}

	/**
	 * Tell if a pass of the API is open (RENDER_API.md section 4: the facade refuses to bind another framebuffer then).
	 * @return true inside a pass
	 */
	public boolean isPassOpen() {
		return this.passOpen;
	}

	/**
	 * A new context: everything the API alone touches is unknown, the next draw of the API writes what it needs. It does
	 * not count as a write of the API: the facade has nothing to get back until the API draws.
	 */
	public void forgetApiState() {
		this.cullMode = null;
		this.frontFace = null;
		this.lineWidth = Float.NaN;
		this.colorMask = -1;
		this.blendColorOp = null;
		this.blendAlphaOp = null;
		this.clipControl = -1;
		this.vertexArray = -1;
		this.unpackAlignment = -1;
		this.packAlignment = -1;
		this.stencilKnown = false;
		Arrays.fill(this.sampler, -1);
		Arrays.fill(this.blockBuffer, -1);
		Arrays.fill(this.blockOffset, -1L);
		Arrays.fill(this.blockSize, -1L);
		Arrays.fill(this.textureArray, -1);
		Arrays.fill(this.textureCube, -1);
	}

	/**
	 * The API is about to write a state: the first write after the facade drew remembers what the facade had, which
	 * {@link #restoreForFacade} gives back.
	 */
	private void touch() {
		if (this.apiTouched || this.ownWrites > 0) {
			return;
		}
		this.tracker.copyTo(this.facadeState);
		for (int i = 0; i < GlStateCache.FLAGS.length; i++) {
			this.facadeFlags[i] = this.flagStates.get(GlStateCache.FLAGS[i]).current;
		}
		System.arraycopy(this.textureCube, 0, this.facadeCube, 0, GlStateCache.UNITS);
		this.facadeColorMask = this.colorMask;
		this.facadeLineWidth = this.lineWidth;
		this.facadeUnpackAlignment = this.unpackAlignment < 0 ? 4 : this.unpackAlignment;
		this.facadePackAlignment = this.packAlignment < 0 ? 4 : this.packAlignment;
		// a context nobody set a stencil state on has the OpenGL defaults, which are the values of the API
		System.arraycopy(this.stencilKnown ? this.stencil : GlStateCache.API_STENCIL, 0, this.facadeStencil, 0, GlStateCache.STENCIL_VALUES);
		this.apiTouched = true;
	}

	/**
	 * Apply what a pipeline fixes: the program, the culling, the polygon mode and offset, the line width, the depth
	 * test, the blending and the colour mask. Only what differs from the cache is written. The flags changed are the
	 * applied ones: what the facade asks for is not touched, it is written again at the next facade draw.
	 * @param state the translated pipeline
	 * @param writer where the differences go
	 */
	public void apply(final GlPipelineState state, final Writer writer) {
		Objects.requireNonNull(state, "state");
		touch();
		if (this.tracker.getProgram() != state.program()) {
			writer.useProgram(state.program());
			this.tracker.setProgram(state.program());
		}
		// what the pipelines do not model is off, whatever the facade left on
		for (final Flag flag : GlStateCache.FORCED_OFF) {
			setFlag(flag, false, writer);
		}
		stencil(GlStateCache.API_STENCIL, writer);
		// culling
		final boolean cull = state.cullMode() != CullMode.NONE;
		setFlag(Flag.flag_cullFace, cull, writer);
		if (cull && this.cullMode != state.cullMode()) {
			writer.cullFace(state.cullMode());
			this.cullMode = state.cullMode();
		}
		if (this.frontFace != state.frontFace()) {
			writer.frontFace(state.frontFace());
			this.frontFace = state.frontFace();
		}
		// polygons
		if (this.tracker.getPolygonMode() != state.polygonMode()) {
			writer.polygonMode(state.polygonMode());
			this.tracker.setPolygonMode(state.polygonMode());
		}
		final boolean bias = state.biasEnabled();
		setFlag(Flag.flag_polygonOffsetFill, bias && state.polygonMode() == PolygonMode.FILL, writer);
		setFlag(Flag.flag_polygonOffsetLine, bias && state.polygonMode() == PolygonMode.LINE, writer);
		setFlag(Flag.flag_polygonOffsetPoint, bias && state.polygonMode() == PolygonMode.POINT, writer);
		if (bias && (this.tracker.getPolygonOffsetFactor() != state.biasSlope() || this.tracker.getPolygonOffsetUnits() != state.biasConstant()
				|| this.polygonOffsetClamp != state.biasClamp())) {
			writer.polygonOffset(state.biasSlope(), state.biasConstant(), state.biasClamp());
			this.tracker.setPolygonOffset(state.biasSlope(), state.biasConstant());
			this.polygonOffsetClamp = state.biasClamp();
		}
		if (this.lineWidth != state.lineWidth()) {
			writer.lineWidth(state.lineWidth());
			this.lineWidth = state.lineWidth();
		}
		// depth
		setFlag(Flag.flag_depthTest, state.depthTest(), writer);
		if (this.tracker.getDepthFunc() != state.depthFunc()) {
			writer.depthFunc(state.depthFunc());
			this.tracker.setDepthFunc(state.depthFunc());
		}
		if (this.tracker.isDepthMask() != state.depthWrite()) {
			writer.depthMask(state.depthWrite());
			this.tracker.setDepthMask(state.depthWrite());
		}
		// blend
		setFlag(Flag.flag_blend, state.blend(), writer);
		if (state.blend()) {
			if (this.tracker.getBlendSource() != state.blendSource() || this.tracker.getBlendDestination() != state.blendDestination()
					|| this.tracker.getBlendSourceAlpha() != state.blendSourceAlpha()
					|| this.tracker.getBlendDestinationAlpha() != state.blendDestinationAlpha()) {
				writer.blendFunc(state.blendSource(), state.blendDestination(), state.blendSourceAlpha(), state.blendDestinationAlpha());
				this.tracker.setBlendFuncSeparate(state.blendSource(), state.blendDestination(), state.blendSourceAlpha(),
						state.blendDestinationAlpha());
			}
			if (this.blendColorOp != state.blendColorOp() || this.blendAlphaOp != state.blendAlphaOp()) {
				writer.blendEquation(state.blendColorOp(), state.blendAlphaOp());
				this.blendColorOp = state.blendColorOp();
				this.blendAlphaOp = state.blendAlphaOp();
			}
		}
		if (this.colorMask != state.colorMaskBits()) {
			writer.colorMask((state.colorMaskBits() & 1) != 0, (state.colorMaskBits() & 2) != 0, (state.colorMaskBits() & 4) != 0,
					(state.colorMaskBits() & 8) != 0);
			this.colorMask = state.colorMaskBits();
		}
	}

	/** Write the stencil values that differ from what OpenGL has (all of them when unknown). */
	private void stencil(final int[] wanted, final Writer writer) {
		final boolean unknown = !this.stencilKnown;
		final int[] have = this.stencil;
		if (unknown || have[0] != wanted[0] || have[1] != wanted[1] || have[2] != wanted[2]) {
			writer.stencilFunc(wanted[0], wanted[1], wanted[2]);
		}
		if (unknown || have[3] != wanted[3] || have[4] != wanted[4] || have[5] != wanted[5]) {
			writer.stencilOp(wanted[3], wanted[4], wanted[5]);
		}
		if (unknown || have[6] != wanted[6]) {
			writer.stencilMask(wanted[6]);
		}
		System.arraycopy(wanted, 0, have, 0, GlStateCache.STENCIL_VALUES);
		this.stencilKnown = true;
	}

	/** The stencil state the facade just set is the one OpenGL has: a context never written has the defaults for the rest. */
	private void stencilFacade() {
		if (!this.stencilKnown) {
			System.arraycopy(GlStateCache.API_STENCIL, 0, this.stencil, 0, GlStateCache.STENCIL_VALUES);
			this.stencilKnown = true;
		}
	}

	/**
	 * Record a stencil function the facade just set.
	 * @param func the GL comparison function
	 * @param reference the reference value
	 * @param mask the value mask
	 */
	public void stencilFuncSet(final int func, final int reference, final int mask) {
		stencilFacade();
		this.stencil[0] = func;
		this.stencil[1] = reference;
		this.stencil[2] = mask;
	}

	/**
	 * Record the stencil actions the facade just set.
	 * @param stencilFail GL action when the stencil test fails
	 * @param depthFail GL action when the depth test fails
	 * @param depthPass GL action when both pass
	 */
	public void stencilOpSet(final int stencilFail, final int depthFail, final int depthPass) {
		stencilFacade();
		this.stencil[3] = stencilFail;
		this.stencil[4] = depthFail;
		this.stencil[5] = depthPass;
	}

	/**
	 * Record the stencil write mask the facade just set.
	 * @param mask the bits that can be written
	 */
	public void stencilMaskSet(final int mask) {
		stencilFacade();
		this.stencil[6] = mask;
	}

	private void setFlag(final Flag flag, final boolean enabled, final Writer writer) {
		final StateFlag applied = this.flagStates.get(flag);
		if (applied.current != enabled) {
			applied.current = enabled;
			this.flagsDirty = true;
			writer.flag(flag, enabled);
		}
	}

	/**
	 * Select the depth range convention of the draws that follow.
	 * @param zeroToOne true for [0, 1] (a draw of the API), false for [-1, 1] (the facade)
	 * @param writer where the difference goes
	 */
	public void clipControl(final boolean zeroToOne, final Writer writer) {
		final int wanted = zeroToOne ? 1 : 0;
		if (this.clipControl != wanted) {
			touch();
			writer.clipControl(zeroToOne);
			this.clipControl = wanted;
		}
	}

	/**
	 * Bind a vertex array.
	 * @param name the vertex array, 0 for none
	 * @param writer where the difference goes
	 */
	public void bindVertexArray(final int name, final Writer writer) {
		if (this.vertexArray != name) {
			touch();
			writer.bindVertexArray(name);
			this.vertexArray = name;
		}
	}

	/**
	 * Bind a sampler on a texture unit.
	 * @param unit the unit, 0 to 31
	 * @param name the sampler, 0 for none
	 * @param writer where the difference goes
	 */
	public void bindSampler(final int unit, final int name, final Writer writer) {
		if (this.sampler[unit] != name) {
			touch();
			writer.bindSampler(unit, name);
			this.sampler[unit] = name;
		}
	}

	/**
	 * Bind a range of a buffer on a uniform block point.
	 * @param point the block point, 0 to 31
	 * @param buffer the buffer name
	 * @param offset byte offset
	 * @param size byte size
	 * @param writer where the difference goes
	 */
	public void bindUniformRange(final int point, final int buffer, final long offset, final long size, final Writer writer) {
		if (this.blockBuffer[point] != buffer || this.blockOffset[point] != offset || this.blockSize[point] != size) {
			touch();
			writer.bindUniformRange(point, buffer, offset, size);
			this.blockBuffer[point] = buffer;
			this.blockOffset[point] = offset;
			this.blockSize[point] = size;
		}
	}

	/**
	 * Bind the framebuffer the draws and clears go to (tracked by the facade's tracker).
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindDrawFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getDrawFramebuffer() != framebuffer) {
			touch();
			writer.bindDrawFramebuffer(framebuffer);
			this.tracker.setDrawFramebuffer(framebuffer);
		}
	}

	/**
	 * Bind the framebuffer the pixels are read from (tracked by the facade's tracker).
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindReadFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getReadFramebuffer() != framebuffer) {
			touch();
			writer.bindReadFramebuffer(framebuffer);
			this.tracker.setReadFramebuffer(framebuffer);
		}
	}

	/**
	 * Use a program (tracked by the facade's tracker).
	 * @param program the program name
	 * @param writer where the difference goes
	 */
	public void useProgram(final int program, final Writer writer) {
		if (this.tracker.getProgram() != program) {
			touch();
			writer.useProgram(program);
			this.tracker.setProgram(program);
		}
	}

	/**
	 * Enable or disable a flag for the API (the scissor test of its draws and clears, the ones a pass must turn off).
	 * @param flag the flag
	 * @param enabled the value
	 * @param writer where the difference goes
	 */
	public void flag(final Flag flag, final boolean enabled, final Writer writer) {
		if (this.flagStates.get(flag).current != enabled) {
			touch();
			setFlag(flag, enabled, writer);
		}
	}

	/**
	 * Set the viewport (tracked by the facade's tracker).
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @param writer where the difference goes
	 */
	public void viewport(final int x, final int y, final int width, final int height, final Writer writer) {
		if (!this.tracker.isViewport(x, y, width, height)) {
			touch();
			writer.viewport(x, y, width, height);
			this.tracker.setViewport(x, y, width, height);
		}
	}

	/**
	 * Set the scissor box (tracked by the facade's tracker).
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @param writer where the difference goes
	 */
	public void scissor(final int x, final int y, final int width, final int height, final Writer writer) {
		if (!this.tracker.isScissor(x, y, width, height)) {
			touch();
			writer.scissor(x, y, width, height);
			this.tracker.setScissor(x, y, width, height);
		}
	}

	/**
	 * Set the blend constant (tracked by the facade's tracker).
	 * @param r red
	 * @param g green
	 * @param b blue
	 * @param a alpha
	 * @param writer where the difference goes
	 */
	public void blendColor(final float r, final float g, final float b, final float a, final Writer writer) {
		if (!this.tracker.isBlendColor(r, g, b, a)) {
			touch();
			writer.blendColor(r, g, b, a);
			this.tracker.setBlendColor(r, g, b, a);
		}
	}

	/**
	 * Force the colour mask (a clear of the API writes every channel); the next draw sets its pipeline's again.
	 * @param bits bit 0 red, 1 green, 2 blue, 3 alpha
	 * @param writer where the difference goes
	 */
	public void colorMask(final int bits, final Writer writer) {
		if (this.colorMask != bits) {
			touch();
			writer.colorMask((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0);
			this.colorMask = bits;
		}
	}

	/**
	 * Force the depth mask (a depth clear of the API writes); the next draw sets its pipeline's again.
	 * @param mask true to write
	 * @param writer where the difference goes
	 */
	public void depthMask(final boolean mask, final Writer writer) {
		if (this.tracker.isDepthMask() != mask) {
			touch();
			writer.depthMask(mask);
			this.tracker.setDepthMask(mask);
		}
	}

	/**
	 * Bind a texture of the API on a unit (glBindTextureUnit): a 2D one is tracked by the facade's tracker.
	 * @param unit the unit, 0 to 31
	 * @param target {@link #TARGET_2D}, {@link #TARGET_2D_ARRAY} or {@link #TARGET_CUBE}
	 * @param texture the texture, not 0
	 * @param writer where the difference goes
	 */
	public void bindTexture(final int unit, final int target, final int texture, final Writer writer) {
		if (target == GlStateCache.TARGET_2D) {
			if (this.tracker.getTexture2D(unit) != texture) {
				touch();
				writer.bindTextureUnit(unit, texture);
				this.tracker.setTexture2D(unit, texture);
			}
		} else {
			final int[] bound = target == GlStateCache.TARGET_CUBE ? this.textureCube : this.textureArray;
			if (bound[unit] != texture) {
				touch();
				writer.bindTextureUnit(unit, texture);
				bound[unit] = texture;
			}
		}
	}

	/**
	 * Forget a texture being deleted: OpenGL binds nothing where it was bound, on every unit and target.
	 * @param texture the OpenGL texture name
	 */
	public void textureDeleted(final int texture) {
		this.tracker.textureDeleted(texture);
		for (final IntConsumer listener : this.textureListeners) {
			listener.accept(texture);
		}
		attachmentChanged(texture, false);
		for (int unit = 0; unit < GlStateCache.UNITS; unit++) {
			if (this.textureArray[unit] == texture) {
				this.textureArray[unit] = 0;
			}
			if (this.textureCube[unit] == texture) {
				this.textureCube[unit] = 0;
			}
		}
	}

	/**
	 * Be told of every texture name deleted through {@link #textureDeleted}, the facade's deletions included.
	 * @param listener called with the name, on the thread that owns the context
	 */
	public void addTextureDeletedListener(final IntConsumer listener) {
		this.textureListeners.add(Objects.requireNonNull(listener, "listener"));
	}

	/**
	 * Stop telling a listener.
	 * @param listener the one added
	 */
	public void removeTextureDeletedListener(final IntConsumer listener) {
		this.textureListeners.remove(listener);
	}

	/**
	 * Be told when the facade changes what a framebuffer is made of ({@link FramebufferListener}).
	 * @param listener called on the thread that owns the context
	 */
	public void addFramebufferListener(final FramebufferListener listener) {
		this.framebufferListeners.add(Objects.requireNonNull(listener, "listener"));
	}

	/**
	 * Stop telling a listener.
	 * @param listener the one added
	 */
	public void removeFramebufferListener(final FramebufferListener listener) {
		this.framebufferListeners.remove(listener);
	}

	private void framebufferChanged(final int framebuffer) {
		for (final FramebufferListener listener : this.framebufferListeners) {
			listener.framebufferChanged(framebuffer);
		}
	}

	private void attachmentChanged(final int name, final boolean renderbuffer) {
		for (final FramebufferListener listener : this.framebufferListeners) {
			listener.attachmentChanged(name, renderbuffer);
		}
	}

	/**
	 * A framebuffer name was generated (by the facade or a device): it is not a deleted one any more, and holds nothing yet.
	 * @param framebuffer the name
	 */
	public void framebufferGenerated(final int framebuffer) {
		this.tracker.framebufferGenerated(framebuffer);
		framebufferChanged(framebuffer);
	}

	/**
	 * A framebuffer is deleted (by the facade or a device): OpenGL binds the window where it was bound.
	 * @param framebuffer the name
	 */
	public void framebufferDeleted(final int framebuffer) {
		this.tracker.framebufferDeleted(framebuffer);
		framebufferChanged(framebuffer);
	}

	/** The facade attached a texture or a renderbuffer to the framebuffer it binds to draw (glFramebufferTexture2D...). */
	public void framebufferAttached() {
		framebufferChanged(this.tracker.getDrawFramebuffer());
	}

	/**
	 * Record the renderbuffer the facade binds (glBindRenderbuffer).
	 * @param name the renderbuffer, 0 for none
	 */
	public void renderbufferBound(final int name) {
		this.renderbuffer = name;
	}

	/** The facade gave the renderbuffer it bound a storage (glRenderbufferStorage, glRenderbufferStorageMultisample). */
	public void renderbufferStorageSet() {
		attachmentChanged(this.renderbuffer, true);
	}

	/**
	 * The facade deletes a renderbuffer: OpenGL binds none where it was bound.
	 * @param name the renderbuffer
	 */
	public void renderbufferDeleted(final int name) {
		if (this.renderbuffer == name) {
			this.renderbuffer = 0;
		}
		attachmentChanged(name, true);
	}

	/** The facade gave an image to a level of the texture 2D bound on its active unit (glTexImage2D). */
	public void textureImageSet() {
		attachmentChanged(this.tracker.getTexture2D(this.tracker.getActiveTexture()), false);
	}

	/**
	 * Record a cube texture the facade just bound on its active unit.
	 * @param texture the texture, 0 for none
	 */
	public void cubeTextureSet(final int texture) {
		this.textureCube[this.tracker.getActiveTexture()] = texture;
	}

	/**
	 * Set the row alignment of the pixels sent to a texture (global GL state: set before each upload).
	 * @param alignment 1, 2, 4 or 8
	 * @param writer where the difference goes
	 */
	public void unpackAlignment(final int alignment, final Writer writer) {
		if (this.unpackAlignment != alignment) {
			touch();
			writer.unpackAlignment(alignment);
			this.unpackAlignment = alignment;
		}
	}

	/**
	 * Set the row alignment of the pixels read back.
	 * @param alignment 1, 2, 4 or 8
	 * @param writer where the difference goes
	 */
	public void packAlignment(final int alignment, final Writer writer) {
		if (this.packAlignment != alignment) {
			touch();
			writer.packAlignment(alignment);
			this.packAlignment = alignment;
		}
	}

	/**
	 * Give the facade back the state it had when the API first wrote after it (RENDER_API.md section 4): what only the
	 * API sets goes back to the OpenGL defaults the facade assumes (depth range [-1, 1], back faces culled,
	 * counter-clockwise front, blend equations ADD, no sampler, vertex array 0, no depth bias clamp), what the facade set
	 * goes back to its value (colour mask, line width, blend factors and colour, depth function and mask, polygon mode and
	 * offset, clear values, the textures of each unit and the unit selected, the flags applied). The framebuffers, the
	 * viewport, the scissor box and the program are left as they are: a facade draw inside a pass draws into the pass,
	 * and the pass gives them back when it closes. Nothing is written when the API wrote nothing since the last call.
	 * @param writer where the differences go
	 */
	public void restoreForFacade(final Writer writer) {
		if (!this.apiTouched) {
			return;
		}
		this.handBacks++;
		clipControl(false, writer);
		if (this.cullMode != CullMode.BACK) {
			writer.cullFace(CullMode.BACK);
			this.cullMode = CullMode.BACK;
		}
		if (this.frontFace != FrontFace.CCW) {
			writer.frontFace(FrontFace.CCW);
			this.frontFace = FrontFace.CCW;
		}
		if (this.blendColorOp != BlendOp.ADD || this.blendAlphaOp != BlendOp.ADD) {
			writer.blendEquation(BlendOp.ADD, BlendOp.ADD);
			this.blendColorOp = BlendOp.ADD;
			this.blendAlphaOp = BlendOp.ADD;
		}
		for (int unit = 0; unit < this.sampler.length; unit++) {
			if (this.sampler[unit] != 0) {
				writer.bindSampler(unit, 0);
				this.sampler[unit] = 0;
			}
		}
		// every vertex array of the facade is bound before its draw, and the legacy attribute calls need 0
		bindVertexArray(0, writer);
		if (this.polygonOffsetClamp != 0f) {
			writer.polygonOffset(this.facadeState.getPolygonOffsetFactor(), this.facadeState.getPolygonOffsetUnits(), 0f);
			this.tracker.setPolygonOffset(this.facadeState.getPolygonOffsetFactor(), this.facadeState.getPolygonOffsetUnits());
			this.polygonOffsetClamp = 0f;
		}
		colorMask(this.facadeColorMask < 0 ? 15 : this.facadeColorMask, writer);
		final float width = Float.isNaN(this.facadeLineWidth) ? 1f : this.facadeLineWidth;
		if (this.lineWidth != width) {
			writer.lineWidth(width);
			this.lineWidth = width;
		}
		unpackAlignment(this.facadeUnpackAlignment, writer);
		packAlignment(this.facadePackAlignment, writer);
		if (this.stencilKnown) {
			stencil(this.facadeStencil, writer);
		}
		for (int unit = 0; unit < GlStateCache.UNITS; unit++) {
			if (this.facadeCube[unit] >= 0 && this.textureCube[unit] != this.facadeCube[unit]) {
				writer.bindTextureTarget(unit, GlStateCache.TARGET_CUBE, this.facadeCube[unit], this.tracker.getActiveTexture());
				this.textureCube[unit] = this.facadeCube[unit];
			}
		}
		this.sinkWriter = writer;
		this.facadeState.applyDifferences(this.tracker, this.facadeSink);
		this.sinkWriter = null;
		for (int i = 0; i < GlStateCache.FLAGS.length; i++) {
			setFlag(GlStateCache.FLAGS[i], this.facadeFlags[i], writer);
		}
		this.apiTouched = false;
	}

	/** {@link #restoreForFacade(Writer)} with the OpenGL calls: what a facade entry point calls once the API wrote. */
	public void restoreForFacade() {
		restoreForFacade(GlWriter.INSTANCE);
	}

	/**
	 * Record a colour mask the facade just set.
	 * @param red write red
	 * @param green write green
	 * @param blue write blue
	 * @param alpha write alpha
	 */
	public void colorMaskSet(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
		this.colorMask = GlPipelineState.maskBits(red, green, blue, alpha);
	}

	/**
	 * Record the clamp of the polygon offset the facade just set (its glPolygonOffset sets it to 0).
	 * @param clamp the clamp
	 */
	public void polygonOffsetClampSet(final float clamp) {
		this.polygonOffsetClamp = clamp;
	}

	/**
	 * Record a line width the facade just set.
	 * @param width width in pixels
	 */
	public void lineWidthSet(final float width) {
		this.lineWidth = width;
	}

	/**
	 * Record a vertex array a facade resource just bound.
	 * @param name the vertex array, 0 for none
	 */
	public void vertexArraySet(final int name) {
		this.vertexArray = name;
	}

	/**
	 * Record an unpack alignment a facade call just set.
	 * @param alignment 1, 2, 4 or 8
	 */
	public void unpackAlignmentSet(final int alignment) {
		this.unpackAlignment = alignment;
	}

	/**
	 * Record a pack alignment a facade call just set.
	 * @param alignment 1, 2, 4 or 8
	 */
	public void packAlignmentSet(final int alignment) {
		this.packAlignment = alignment;
	}

	/**
	 * Number of hand-backs since the cache was made: the times {@link #restoreForFacade} gave the facade its state back
	 * because the API had written (each follows one snapshot of the facade's state). For the tests and the measures of
	 * what a pass of the API costs a frame drawn mostly by the facade.
	 * @return the count
	 */
	public long handBackCount() {
		return this.handBacks;
	}

	/**
	 * The vertex array bound, as far as the cache knows.
	 * @return the name, -1 when unknown
	 */
	public int vertexArray() {
		return this.vertexArray;
	}

	/**
	 * The sampler bound on a unit, as far as the cache knows.
	 * @param unit the unit
	 * @return the name, 0 for none, -1 when unknown
	 */
	public int sampler(final int unit) {
		return this.sampler[unit];
	}

	/**
	 * The clip control convention in force.
	 * @return 1 for [0, 1], 0 for [-1, 1], -1 when unknown
	 */
	public int clipControl() {
		return this.clipControl;
	}

	/**
	 * The unpack alignment in force.
	 * @return 1, 2, 4 or 8, -1 when unknown
	 */
	public int unpackAlignment() {
		return this.unpackAlignment;
	}

	/**
	 * The culled face in force.
	 * @return the mode, null when unknown
	 */
	public CullMode cullMode() {
		return this.cullMode;
	}

	/**
	 * The colour mask in force: bit 0 red, 1 green, 2 blue, 3 alpha.
	 * @return the mask, -1 when unknown
	 */
	public int colorMask() {
		return this.colorMask;
	}

	/**
	 * Forget a buffer a device is deleting: no block point holds it any more.
	 * @param buffer the OpenGL buffer name
	 */
	public void bufferDeleted(final int buffer) {
		for (int point = 0; point < this.blockBuffer.length; point++) {
			if (this.blockBuffer[point] == buffer) {
				this.blockBuffer[point] = 0;
				this.blockOffset[point] = 0;
				this.blockSize[point] = 0;
			}
		}
	}

	/**
	 * Forget a sampler a device is deleting: OpenGL binds none where it was bound.
	 * @param name the OpenGL sampler name
	 */
	public void samplerDeleted(final int name) {
		for (int unit = 0; unit < this.sampler.length; unit++) {
			if (this.sampler[unit] == name) {
				this.sampler[unit] = 0;
			}
		}
	}

	/**
	 * Forget a vertex array a device is deleting.
	 * @param name the OpenGL vertex array name
	 */
	public void vertexArrayDeleted(final int name) {
		if (this.vertexArray == name) {
			this.vertexArray = 0;
		}
	}

	/**
	 * Forget a program a device is deleting: OpenGL uses none any more.
	 * @param program the OpenGL program name
	 */
	public void programDeleted(final int program) {
		if (this.tracker.getProgram() == program) {
			this.tracker.setProgram(-1);
		}
	}
}
