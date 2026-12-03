package org.atriasoft.gale.render.gl;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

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
		 * glPixelStorei(GL_UNPACK_ALIGNMENT).
		 * @param alignment 1, 2, 4 or 8
		 */
		void unpackAlignment(int alignment);

		/**
		 * glPixelStorei(GL_PACK_ALIGNMENT).
		 * @param alignment 1, 2, 4 or 8
		 */
		void packAlignment(int alignment);
	}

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
	private final int[] sampler = new int[GlStateCache.UNITS];
	private final int[] blockBuffer = new int[GlStateCache.BLOCK_POINTS];
	private final long[] blockOffset = new long[GlStateCache.BLOCK_POINTS];
	private final long[] blockSize = new long[GlStateCache.BLOCK_POINTS];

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

	/** A new context: everything the API alone touches is unknown, the next draw of the API writes what it needs. */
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
		Arrays.fill(this.sampler, -1);
		Arrays.fill(this.blockBuffer, -1);
		Arrays.fill(this.blockOffset, -1L);
		Arrays.fill(this.blockSize, -1L);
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
		this.apiTouched = true;
		if (this.tracker.getProgram() != state.program()) {
			writer.useProgram(state.program());
			this.tracker.setProgram(state.program());
		}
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
			writer.clipControl(zeroToOne);
			this.clipControl = wanted;
			this.apiTouched = true;
		}
	}

	/**
	 * Bind a vertex array.
	 * @param name the vertex array, 0 for none
	 * @param writer where the difference goes
	 */
	public void bindVertexArray(final int name, final Writer writer) {
		if (this.vertexArray != name) {
			writer.bindVertexArray(name);
			this.vertexArray = name;
			this.apiTouched = true;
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
			writer.bindSampler(unit, name);
			this.sampler[unit] = name;
			this.apiTouched = true;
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
			writer.bindUniformRange(point, buffer, offset, size);
			this.blockBuffer[point] = buffer;
			this.blockOffset[point] = offset;
			this.blockSize[point] = size;
			this.apiTouched = true;
		}
	}

	/**
	 * Bind the framebuffer the draws and clears go to (tracked by the facade's tracker).
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindDrawFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getDrawFramebuffer() != framebuffer) {
			writer.bindDrawFramebuffer(framebuffer);
			this.tracker.setDrawFramebuffer(framebuffer);
			this.apiTouched = true;
		}
	}

	/**
	 * Bind the framebuffer the pixels are read from (tracked by the facade's tracker).
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindReadFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getReadFramebuffer() != framebuffer) {
			writer.bindReadFramebuffer(framebuffer);
			this.tracker.setReadFramebuffer(framebuffer);
			this.apiTouched = true;
		}
	}

	/**
	 * Set the row alignment of the pixels sent to a texture (global GL state: set before each upload).
	 * @param alignment 1, 2, 4 or 8
	 * @param writer where the difference goes
	 */
	public void unpackAlignment(final int alignment, final Writer writer) {
		if (this.unpackAlignment != alignment) {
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
			writer.packAlignment(alignment);
			this.packAlignment = alignment;
		}
	}

	/**
	 * Put back what the facade assumes and cannot know the API changed: the depth range [-1, 1], the OpenGL default
	 * culling (back faces, counter-clockwise front), blend equations ADD and a full colour mask, and no sampler on the
	 * units where the API set one (a sampler hides the parameters of the texture the facade sets). Called by the
	 * facade's draws once the API has drawn. The facade's own blend function, depth and line width are tracked and
	 * left alone.
	 * @param writer where the differences go
	 */
	public void restoreForFacade(final Writer writer) {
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
		if (this.colorMask != 15) {
			writer.colorMask(true, true, true, true);
			this.colorMask = 15;
		}
		for (int unit = 0; unit < this.sampler.length; unit++) {
			if (this.sampler[unit] != 0) {
				writer.bindSampler(unit, 0);
				this.sampler[unit] = 0;
			}
		}
		this.apiTouched = false;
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
