package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.PixelRect;

/**
 * The OpenGL state gale knows, because the backend set it: the framebuffers bound, the viewport and the scissor box, the
 * blend function and colour, the depth function and mask, the polygon offset and mode, the program in use and the
 * texture 2D bound on each unit (the flags are tracked by {@link GlStateCache}). Nothing here talks to
 * OpenGL: {@link GlStateCache} updates its instance each time it writes a state, so that nothing has to be read back with a
 * {@code glGet}. A state gale never saw set is unknown ({@code null}: the viewport, the scissor box).
 * <p>
 * Only the thread that owns the OpenGL context touches it.
 */
final class GlState {
	private int drawFramebuffer = 0;
	private int readFramebuffer = 0;
	/** x, y, width, height; only meaningful once set (a state is updated in place, nothing is allocated per call). */
	private final int[] viewport = new int[4];
	private boolean viewportKnown = false;
	private final int[] scissor = new int[4];
	private boolean scissorKnown = false;
	private GlBlendFactor blendSource = GlBlendFactor.ONE;
	private GlBlendFactor blendDestination = GlBlendFactor.ZERO;
	private GlBlendFactor blendSourceAlpha = GlBlendFactor.ONE;
	private GlBlendFactor blendDestinationAlpha = GlBlendFactor.ZERO;
	private final float[] blendColor = { 0.0f, 0.0f, 0.0f, 0.0f };
	private GlCompareFunc depthFunc = GlCompareFunc.LESS;
	private boolean depthMask = true;
	private float polygonOffsetFactor = 0.0f;
	private float polygonOffsetUnits = 0.0f;
	private GlPolygonMode polygonMode = GlPolygonMode.FILL;
	private int program = 0;
	private final int[] texture2D = new int[GlState.MAX_TEXTURE_UNITS];
	/** Number of texture units gale tracks (the 32 OpenGL guarantees). */
	static final int MAX_TEXTURE_UNITS = 32;

	/** The state OpenGL starts in, as far as gale can say. */
	GlState() {
	}

	/** @return the framebuffer drawn to (0: the window) */
	int getDrawFramebuffer() {
		return this.drawFramebuffer;
	}

	/** @return the framebuffer read from (0: the window) */
	int getReadFramebuffer() {
		return this.readFramebuffer;
	}

	/** @return the viewport, {@code null} if gale never set it */
	PixelRect getViewport() {
		return this.viewportKnown ? new PixelRect(this.viewport[0], this.viewport[1], this.viewport[2], this.viewport[3]) : null;
	}

	/** @return the scissor box, {@code null} if gale never set it */
	PixelRect getScissor() {
		return this.scissorKnown ? new PixelRect(this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]) : null;
	}

	/** @return the source blend factor, {@code null} if unknown */
	GlBlendFactor getBlendSource() {
		return this.blendSource;
	}

	/** @return the destination blend factor, {@code null} if unknown */
	GlBlendFactor getBlendDestination() {
		return this.blendDestination;
	}

	/** @return the source blend factor of the alpha channel (the same as {@link #getBlendSource()} unless a render API pipeline set it apart) */
	GlBlendFactor getBlendSourceAlpha() {
		return this.blendSourceAlpha;
	}

	/** @return the destination blend factor of the alpha channel */
	GlBlendFactor getBlendDestinationAlpha() {
		return this.blendDestinationAlpha;
	}

	/**
	 * Compare the viewport without making a {@link PixelRect}.
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @return true when it is known and is this rectangle
	 */
	boolean isViewport(final int x, final int y, final int width, final int height) {
		return this.viewportKnown && this.viewport[0] == x && this.viewport[1] == y && this.viewport[2] == width && this.viewport[3] == height;
	}

	/**
	 * Compare the scissor box without making a {@link PixelRect}.
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @return true when it is known and is this rectangle
	 */
	boolean isScissor(final int x, final int y, final int width, final int height) {
		return this.scissorKnown && this.scissor[0] == x && this.scissor[1] == y && this.scissor[2] == width && this.scissor[3] == height;
	}

	/**
	 * Compare the blend colour.
	 * @param r red
	 * @param g green
	 * @param b blue
	 * @param a alpha
	 * @return true when it is the blend colour now
	 */
	boolean isBlendColor(final float r, final float g, final float b, final float a) {
		return this.blendColor[0] == r && this.blendColor[1] == g && this.blendColor[2] == b && this.blendColor[3] == a;
	}

	/** @return the depth function, {@code null} if unknown */
	GlCompareFunc getDepthFunc() {
		return this.depthFunc;
	}

	/** @return whether the depth buffer is written */
	boolean isDepthMask() {
		return this.depthMask;
	}

	/** @return the polygon offset factor */
	float getPolygonOffsetFactor() {
		return this.polygonOffsetFactor;
	}

	/** @return the polygon offset units */
	float getPolygonOffsetUnits() {
		return this.polygonOffsetUnits;
	}

	/** @return how the polygons are rasterized */
	GlPolygonMode getPolygonMode() {
		return this.polygonMode;
	}

	/** @return the program in use (0: none, -1: given up) */
	int getProgram() {
		return this.program;
	}

	/**
	 * @param unit a texture unit, 0 to 31
	 * @return the texture 2D bound on that unit (0: none)
	 */
	int getTexture2D(final int unit) {
		return this.texture2D[unit];
	}

	void setDrawFramebuffer(final int framebuffer) {
		this.drawFramebuffer = framebuffer;
	}

	void setReadFramebuffer(final int framebuffer) {
		this.readFramebuffer = framebuffer;
	}

	/** A framebuffer is deleted: OpenGL binds the window again where it was bound. */
	void framebufferDeleted(final int framebuffer) {
		if (this.drawFramebuffer == framebuffer) {
			this.drawFramebuffer = 0;
		}
		if (this.readFramebuffer == framebuffer) {
			this.readFramebuffer = 0;
		}
	}

	void setViewport(final int x, final int y, final int width, final int height) {
		this.viewport[0] = x;
		this.viewport[1] = y;
		this.viewport[2] = width;
		this.viewport[3] = height;
		this.viewportKnown = true;
	}

	void setScissor(final int x, final int y, final int width, final int height) {
		this.scissor[0] = x;
		this.scissor[1] = y;
		this.scissor[2] = width;
		this.scissor[3] = height;
		this.scissorKnown = true;
	}

	/** Blend factors of the colour and the alpha channel (glBlendFunc); {@code null}: a constant gale does not know. */
	void setBlendFunc(final GlBlendFactor source, final GlBlendFactor destination) {
		this.blendSource = source;
		this.blendDestination = destination;
		this.blendSourceAlpha = source;
		this.blendDestinationAlpha = destination;
	}

	/** Blend factors, the alpha channel apart (glBlendFuncSeparate). */
	void setBlendFuncSeparate(final GlBlendFactor source, final GlBlendFactor destination, final GlBlendFactor sourceAlpha,
			final GlBlendFactor destinationAlpha) {
		this.blendSource = source;
		this.blendDestination = destination;
		this.blendSourceAlpha = sourceAlpha;
		this.blendDestinationAlpha = destinationAlpha;
	}

	void setBlendColor(final float r, final float g, final float b, final float a) {
		this.blendColor[0] = r;
		this.blendColor[1] = g;
		this.blendColor[2] = b;
		this.blendColor[3] = a;
	}

	/** Depth function; {@code null}: a constant gale does not know. */
	void setDepthFunc(final GlCompareFunc func) {
		this.depthFunc = func;
	}

	void setDepthMask(final boolean mask) {
		this.depthMask = mask;
	}

	void setPolygonOffset(final float factor, final float units) {
		this.polygonOffsetFactor = factor;
		this.polygonOffsetUnits = units;
	}

	void setPolygonMode(final GlPolygonMode mode) {
		this.polygonMode = mode;
	}

	void setProgram(final int program) {
		this.program = program;
	}

	/**
	 * The texture 2D bound on a unit without selecting it (glBindTextureUnit of the render API).
	 * @param unit the unit, 0 to 31
	 * @param texture the texture, 0 for none
	 */
	void setTexture2D(final int unit, final int texture) {
		this.texture2D[unit] = texture;
	}

	/** A texture is deleted: OpenGL binds nothing where it was bound, on every unit. */
	void textureDeleted(final int texture) {
		for (int unit = 0; unit < this.texture2D.length; unit++) {
			if (this.texture2D[unit] == texture) {
				this.texture2D[unit] = 0;
			}
		}
	}
}
