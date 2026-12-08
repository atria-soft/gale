package org.atriasoft.gale.render.gl;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;

/**
 * What gale knows of the state of the OpenGL context, the cache the OpenGL backend of the render API ({@link GlDevice})
 * writes through (RENDER_API.md section 4). Nothing is read back with a {@code glGet}.
 * <p>
 * It owns the {@link GlState} (viewport, scissor, blend, depth, polygon offset and mode, program, texture units), the flags
 * applied (what OpenGL has), and the rest of what the draws touch: the cull face and front face, the line width, the colour mask,
 * the blend equations, {@code glClipControl}, the vertex array, the sampler of each unit, the range bound on each uniform block
 * point and the pixel storage alignments. A state the cache has not seen set is <em>unknown</em> and is written by the next draw
 * that needs it.
 * <p>
 * The diffing is pure: a {@link Writer} receives what must be written, and the cache records it as written. The
 * device makes the real OpenGL calls, the tests record them. Only the thread that owns the OpenGL context touches it.
 */
final class GlStateCache {
	/** Texture units tracked (the 32 OpenGL guarantees). */
	public static final int UNITS = 32;
	/** Uniform block points tracked: 8 per set, three sets, the rest spare. */
	public static final int BLOCK_POINTS = 32;

	private static final GlFlag[] FLAGS = GlFlag.values();

	/** Where the cache says a state must be written: the OpenGL calls of the device, or a recorder in a test. */
	public interface Writer {
		/**
		 * Enable or disable a capability.
		 * @param flag the flag
		 * @param enabled the new value
		 */
		void flag(GlFlag flag, boolean enabled);

		/**
		 * glBlendFuncSeparate.
		 * @param source colour source factor
		 * @param destination colour destination factor
		 * @param sourceAlpha alpha source factor
		 * @param destinationAlpha alpha destination factor
		 */
		void blendFunc(GlBlendFactor source, GlBlendFactor destination, GlBlendFactor sourceAlpha, GlBlendFactor destinationAlpha);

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
		void depthFunc(GlCompareFunc func);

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
		void polygonMode(GlPolygonMode mode);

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
		 * @param zeroToOne true for a depth range of [0, 1], false for [-1, 1]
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
		 * glBindTextureUnit: a texture of the API on a unit, whatever its target, the active unit left alone.
		 * @param unit the unit
		 * @param texture the texture, not 0
		 */
		void bindTextureUnit(int unit, int texture);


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

	/** GL_ALWAYS, GL_KEEP and the full mask: the stencil state of the draws of the API (the OpenGL defaults too). */
	private static final int STENCIL_ALWAYS = 0x0207;
	private static final int STENCIL_KEEP = 0x1E00;
	private static final int STENCIL_FULL = 0xFFFFFFFF;
	private static final int STENCIL_VALUES = 7;
	/** The stencil values of a draw of the API: always passes, keeps, writes every bit. */
	private static final int[] API_STENCIL = { GlStateCache.STENCIL_ALWAYS, 0, GlStateCache.STENCIL_FULL, GlStateCache.STENCIL_KEEP,
			GlStateCache.STENCIL_KEEP, GlStateCache.STENCIL_KEEP, GlStateCache.STENCIL_FULL };
	/** The flags the pipelines do not model: every draw has them off. */
	private static final GlFlag[] FORCED_OFF = { GlFlag.flag_stencilTest, GlFlag.flag_framebufferSRGB, GlFlag.flag_sampleAlphaToCoverage,
			GlFlag.flag_sampleCoverage, GlFlag.flag_depthClamp, GlFlag.flag_primitiveRestart, GlFlag.flag_primitiveRestartFixedIndex,
			GlFlag.flag_colorLogigOP, GlFlag.flag_clipDistanceI };

	/** GL_TEXTURE_2D, GL_TEXTURE_2D_ARRAY, GL_TEXTURE_CUBE_MAP: the targets {@link #bindTexture} tells apart. */
	public static final int TARGET_2D = 0x0DE1;
	public static final int TARGET_2D_ARRAY = 0x8C1A;
	public static final int TARGET_CUBE = 0x8513;

	private final GlState tracker = new GlState();
	/** The flags OpenGL has on, by ordinal. */
	private final boolean[] applied = new boolean[GlStateCache.FLAGS.length];
	private CullMode cullMode;
	private FrontFace frontFace;
	private float lineWidth = Float.NaN;
	/** The clamp of the polygon offset. */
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
	/** The cube texture of each unit, -1 unknown. */
	private final int[] textureCube = new int[GlStateCache.UNITS];
	/** The devices that keep objects keyed by a texture name (their framebuffers). */
	private final List<IntConsumer> textureListeners = new CopyOnWriteArrayList<>();

	/** A cache of a context just made: everything the API touches is unknown. */
	public GlStateCache() {
		forgetApiState();
	}

	/**
	 * What the cache tracks of the context.
	 * @return the live tracker
	 */
	public GlState tracker() {
		return this.tracker;
	}

	/**
	 * Tell if a flag is applied.
	 * @param flag the flag
	 * @return what OpenGL has
	 */
	public boolean isFlagApplied(final GlFlag flag) {
		return this.applied[flag.ordinal()];
	}

	/**
	 * The colour mask as far as the cache knows.
	 * @return bit 0 red, 1 green, 2 blue, 3 alpha; -1 when nothing set it (OpenGL has every channel then)
	 */
	public int colorMaskBits() {
		return this.colorMask;
	}

	/**
	 * A new context: everything the cache tracks beyond the tracker is unknown, the next draw writes what it needs.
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
	 * Apply what a pipeline fixes: the program, the culling, the polygon mode and offset, the line width, the depth
	 * test, the blending and the colour mask. Only what differs from the cache is written. The flags changed are the
	 * applied ones.
	 * @param state the translated pipeline
	 * @param writer where the differences go
	 */
	public void apply(final GlPipelineState state, final Writer writer) {
		Objects.requireNonNull(state, "state");
		if (this.tracker.getProgram() != state.program()) {
			writer.useProgram(state.program());
			this.tracker.setProgram(state.program());
		}
		// what the pipelines do not model is off, whatever was left on
		for (final GlFlag flag : GlStateCache.FORCED_OFF) {
			setFlag(flag, false, writer);
		}
		stencil(GlStateCache.API_STENCIL, writer);
		// culling
		final boolean cull = state.cullMode() != CullMode.NONE;
		setFlag(GlFlag.flag_cullFace, cull, writer);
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
		setFlag(GlFlag.flag_polygonOffsetFill, bias && state.polygonMode() == GlPolygonMode.FILL, writer);
		setFlag(GlFlag.flag_polygonOffsetLine, bias && state.polygonMode() == GlPolygonMode.LINE, writer);
		setFlag(GlFlag.flag_polygonOffsetPoint, bias && state.polygonMode() == GlPolygonMode.POINT, writer);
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
		setFlag(GlFlag.flag_depthTest, state.depthTest(), writer);
		if (this.tracker.getDepthFunc() != state.depthFunc()) {
			writer.depthFunc(state.depthFunc());
			this.tracker.setDepthFunc(state.depthFunc());
		}
		if (this.tracker.isDepthMask() != state.depthWrite()) {
			writer.depthMask(state.depthWrite());
			this.tracker.setDepthMask(state.depthWrite());
		}
		// blend
		setFlag(GlFlag.flag_blend, state.blend(), writer);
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

	private void setFlag(final GlFlag flag, final boolean enabled, final Writer writer) {
		if (this.applied[flag.ordinal()] != enabled) {
			this.applied[flag.ordinal()] = enabled;
			writer.flag(flag, enabled);
		}
	}

	/**
	 * Select the depth range convention of the draws that follow.
	 * @param zeroToOne true for [0, 1] 
	 * @param writer where the difference goes
	 */
	public void clipControl(final boolean zeroToOne, final Writer writer) {
		final int wanted = zeroToOne ? 1 : 0;
		if (this.clipControl != wanted) {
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
			writer.bindUniformRange(point, buffer, offset, size);
			this.blockBuffer[point] = buffer;
			this.blockOffset[point] = offset;
			this.blockSize[point] = size;
		}
	}

	/**
	 * Bind the framebuffer the draws and clears go to.
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindDrawFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getDrawFramebuffer() != framebuffer) {
			writer.bindDrawFramebuffer(framebuffer);
			this.tracker.setDrawFramebuffer(framebuffer);
		}
	}

	/**
	 * Bind the framebuffer the pixels are read from.
	 * @param framebuffer the framebuffer, 0 for the window
	 * @param writer where the difference goes
	 */
	public void bindReadFramebuffer(final int framebuffer, final Writer writer) {
		if (this.tracker.getReadFramebuffer() != framebuffer) {
			writer.bindReadFramebuffer(framebuffer);
			this.tracker.setReadFramebuffer(framebuffer);
		}
	}

	/**
	 * Use a program.
	 * @param program the program name
	 * @param writer where the difference goes
	 */
	public void useProgram(final int program, final Writer writer) {
		if (this.tracker.getProgram() != program) {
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
	public void flag(final GlFlag flag, final boolean enabled, final Writer writer) {
		setFlag(flag, enabled, writer);
	}

	/**
	 * Set the viewport.
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @param writer where the difference goes
	 */
	public void viewport(final int x, final int y, final int width, final int height, final Writer writer) {
		if (!this.tracker.isViewport(x, y, width, height)) {
			writer.viewport(x, y, width, height);
			this.tracker.setViewport(x, y, width, height);
		}
	}

	/**
	 * Set the scissor box.
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @param writer where the difference goes
	 */
	public void scissor(final int x, final int y, final int width, final int height, final Writer writer) {
		if (!this.tracker.isScissor(x, y, width, height)) {
			writer.scissor(x, y, width, height);
			this.tracker.setScissor(x, y, width, height);
		}
	}

	/**
	 * Set the blend constant.
	 * @param r red
	 * @param g green
	 * @param b blue
	 * @param a alpha
	 * @param writer where the difference goes
	 */
	public void blendColor(final float r, final float g, final float b, final float a, final Writer writer) {
		if (!this.tracker.isBlendColor(r, g, b, a)) {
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
			writer.depthMask(mask);
			this.tracker.setDepthMask(mask);
		}
	}

	/**
	 * Bind a texture of the API on a unit (glBindTextureUnit).
	 * @param unit the unit, 0 to 31
	 * @param target {@link #TARGET_2D}, {@link #TARGET_2D_ARRAY} or {@link #TARGET_CUBE}
	 * @param texture the texture, not 0
	 * @param writer where the difference goes
	 */
	public void bindTexture(final int unit, final int target, final int texture, final Writer writer) {
		if (target == GlStateCache.TARGET_2D) {
			if (this.tracker.getTexture2D(unit) != texture) {
				writer.bindTextureUnit(unit, texture);
				this.tracker.setTexture2D(unit, texture);
			}
		} else {
			final int[] bound = target == GlStateCache.TARGET_CUBE ? this.textureCube : this.textureArray;
			if (bound[unit] != texture) {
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
	 * Be told of every texture name deleted through {@link #textureDeleted}.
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
	 * A framebuffer is deleted : OpenGL binds the window where it was bound.
	 * @param framebuffer the name
	 */
	public void framebufferDeleted(final int framebuffer) {
		this.tracker.framebufferDeleted(framebuffer);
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
