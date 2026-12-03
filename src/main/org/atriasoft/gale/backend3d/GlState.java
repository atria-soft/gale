package org.atriasoft.gale.backend3d;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.backend3d.OpenGL.Flag;

/**
 * The OpenGL state gale knows, because it set it: the framebuffers bound, the viewport and the scissor box, the
 * blend function and colour, the depth function and mask, the polygon offset and mode, the clear values, the
 * program in use, the active texture unit, the texture 2D bound on each unit and the flags asked for. Nothing here talks to OpenGL: the facade
 * ({@link OpenGL}) updates its own instance each time it sets a state, so that nothing has to be read back with a
 * {@code glGet}.
 * <p>
 * A copy taken by {@link OpenGL#captureState()} is a snapshot: {@link OpenGL#restoreState(GlState)} (or the end of
 * a {@link StateScope}) sets again what differs from the state of the moment. A state gale never saw set is
 * unknown ({@code null}: the viewport, the scissor box, the blend factors and depth function set through a raw
 * constant gale does not know), and is left as it is when restoring.
 * <p>
 * A framebuffer or a texture deleted through the facade after a state was taken is not bound again when that state is
 * restored (the window, or no texture, is): the live state remembers the names deleted and not generated again.
 * <p>
 * <p>
 * It is the tracker shared by the facade and the OpenGL backend of the render API ({@code render.gl.GlStateCache}
 * owns the live one): the setters are public for that backend, which writes through them exactly what it sent to
 * OpenGL, and for nothing else. The program in use is live too ({@code -1}: given up).
 * <p>
 * Only the thread that owns the OpenGL context touches it.
 */
public final class GlState {
	/** What {@link #applyDifferences} calls for each state that differs: the facade sets it (and tracks it). */
	public interface Sink {
		void bindDrawFramebuffer(int framebuffer);

		void bindReadFramebuffer(int framebuffer);

		void viewport(int x, int y, int width, int height);

		void scissor(int x, int y, int width, int height);

		void blendFunc(BlendFactor source, BlendFactor destination);

		/** The colour and alpha factors differ (set by a pipeline of the render API, never by the facade). */
		void blendFuncSeparate(BlendFactor source, BlendFactor destination, BlendFactor sourceAlpha, BlendFactor destinationAlpha);

		void blendColor(float r, float g, float b, float a);

		void depthFunc(CompareFunc func);

		void depthMask(boolean mask);

		void polygonOffset(float factor, float units);

		void polygonMode(PolygonMode mode);

		void clearColor(float r, float g, float b, float a);

		void clearDepth(float depth);

		void useProgram(int program);

		/** Select the texture unit the next {@link #bindTexture2D} binds on (no matter what the program is). */
		void activeTexture(int unit);

		/** Bind a texture 2D on the active unit. */
		void bindTexture2D(int texture);

		void flag(Flag flag, boolean enabled);

		/** Called once after the last {@link #flag}, if there was one. */
		void flagsDone();
	}

	private int drawFramebuffer = 0;
	private int readFramebuffer = 0;
	/** x, y, width, height; only meaningful once set (a state is updated in place, nothing is allocated per call). */
	private final int[] viewport = new int[4];
	private boolean viewportKnown = false;
	private final int[] scissor = new int[4];
	private boolean scissorKnown = false;
	private BlendFactor blendSource = BlendFactor.ONE;
	private BlendFactor blendDestination = BlendFactor.ZERO;
	private BlendFactor blendSourceAlpha = BlendFactor.ONE;
	private BlendFactor blendDestinationAlpha = BlendFactor.ZERO;
	private final float[] blendColor = { 0.0f, 0.0f, 0.0f, 0.0f };
	private CompareFunc depthFunc = CompareFunc.LESS;
	private boolean depthMask = true;
	private float polygonOffsetFactor = 0.0f;
	private float polygonOffsetUnits = 0.0f;
	private PolygonMode polygonMode = PolygonMode.FILL;
	private final float[] clearColor = { 0.0f, 0.0f, 0.0f, 0.0f };
	private float clearDepth = 1.0f;
	private int program = 0;
	private int activeTexture = 0;
	private final int[] texture2D = new int[GlState.MAX_TEXTURE_UNITS];
	private final Map<Flag, Boolean> flags = new EnumMap<>(Flag.class);
	/** The names deleted and not generated again: a state saved before cannot bind them (only the live state keeps them). */
	private final Set<Integer> deletedFramebuffers = new HashSet<>();
	private final Set<Integer> deletedTextures = new HashSet<>();

	/** Number of texture units gale tracks (the 32 it can select, see {@link OpenGL#activeTexture(int)}). */
	static final int MAX_TEXTURE_UNITS = 32;

	/** The state OpenGL starts in, as far as gale can say. */
	public GlState() {
	}

	/** @return an independent copy */
	GlState copy() {
		final GlState copy = new GlState();
		copyTo(copy);
		return copy;
	}

	/**
	 * Make {@code copy} an independent copy of this state, without allocating (the render API keeps one to give the
	 * facade back its state). The names deleted are not copied: only the live state keeps them.
	 * @param copy the state overwritten
	 */
	public void copyTo(final GlState copy) {
		copy.drawFramebuffer = this.drawFramebuffer;
		copy.readFramebuffer = this.readFramebuffer;
		System.arraycopy(this.viewport, 0, copy.viewport, 0, 4);
		copy.viewportKnown = this.viewportKnown;
		System.arraycopy(this.scissor, 0, copy.scissor, 0, 4);
		copy.scissorKnown = this.scissorKnown;
		copy.blendSource = this.blendSource;
		copy.blendDestination = this.blendDestination;
		copy.blendSourceAlpha = this.blendSourceAlpha;
		copy.blendDestinationAlpha = this.blendDestinationAlpha;
		System.arraycopy(this.blendColor, 0, copy.blendColor, 0, 4);
		copy.depthFunc = this.depthFunc;
		copy.depthMask = this.depthMask;
		copy.polygonOffsetFactor = this.polygonOffsetFactor;
		copy.polygonOffsetUnits = this.polygonOffsetUnits;
		copy.polygonMode = this.polygonMode;
		System.arraycopy(this.clearColor, 0, copy.clearColor, 0, 4);
		copy.clearDepth = this.clearDepth;
		copy.program = this.program;
		copy.activeTexture = this.activeTexture;
		System.arraycopy(this.texture2D, 0, copy.texture2D, 0, this.texture2D.length);
		copy.flags.clear();
		copy.flags.putAll(this.flags);
	}

	/**
	 * Call {@code sink} for each state of this one that differs from {@code current}, the framebuffers first.
	 * The states this one does not know are left alone.
	 * @param current the state now
	 * @param sink where to set the states
	 */
	public void applyDifferences(final GlState current, final Sink sink) {
		// An object deleted since this state was taken is not bound again: the window is (name 0).
		final int draw = current.deletedFramebuffers.contains(this.drawFramebuffer) ? 0 : this.drawFramebuffer;
		if (draw != current.drawFramebuffer) {
			sink.bindDrawFramebuffer(draw);
		}
		final int read = current.deletedFramebuffers.contains(this.readFramebuffer) ? 0 : this.readFramebuffer;
		if (read != current.readFramebuffer) {
			sink.bindReadFramebuffer(read);
		}
		if (this.viewportKnown && !(current.viewportKnown && Arrays.equals(this.viewport, current.viewport))) {
			sink.viewport(this.viewport[0], this.viewport[1], this.viewport[2], this.viewport[3]);
		}
		if (this.scissorKnown && !(current.scissorKnown && Arrays.equals(this.scissor, current.scissor))) {
			sink.scissor(this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]);
		}
		if (this.blendSource != null && this.blendDestination != null && (this.blendSource != current.blendSource
				|| this.blendDestination != current.blendDestination || this.blendSourceAlpha != current.blendSourceAlpha
				|| this.blendDestinationAlpha != current.blendDestinationAlpha)) {
			if (this.blendSource == this.blendSourceAlpha && this.blendDestination == this.blendDestinationAlpha) {
				sink.blendFunc(this.blendSource, this.blendDestination);
			} else {
				sink.blendFuncSeparate(this.blendSource, this.blendDestination, this.blendSourceAlpha, this.blendDestinationAlpha);
			}
		}
		if (!Arrays.equals(this.blendColor, current.blendColor)) {
			sink.blendColor(this.blendColor[0], this.blendColor[1], this.blendColor[2], this.blendColor[3]);
		}
		if (this.depthFunc != null && this.depthFunc != current.depthFunc) {
			sink.depthFunc(this.depthFunc);
		}
		if (this.depthMask != current.depthMask) {
			sink.depthMask(this.depthMask);
		}
		if (this.polygonOffsetFactor != current.polygonOffsetFactor
				|| this.polygonOffsetUnits != current.polygonOffsetUnits) {
			sink.polygonOffset(this.polygonOffsetFactor, this.polygonOffsetUnits);
		}
		if (this.polygonMode != current.polygonMode) {
			sink.polygonMode(this.polygonMode);
		}
		if (!Arrays.equals(this.clearColor, current.clearColor)) {
			sink.clearColor(this.clearColor[0], this.clearColor[1], this.clearColor[2], this.clearColor[3]);
		}
		if (this.clearDepth != current.clearDepth) {
			sink.clearDepth(this.clearDepth);
		}
		if (this.program != current.program) {
			sink.useProgram(this.program);
		}
		// One binding per unit: select each unit that differs, bind on it, and end on the unit of this state.
		int active = current.activeTexture;
		for (int unit = 0; unit < this.texture2D.length; unit++) {
			final int texture = current.deletedTextures.contains(this.texture2D[unit]) ? 0 : this.texture2D[unit];
			if (texture != current.texture2D[unit]) {
				if (active != unit) {
					sink.activeTexture(unit);
					active = unit;
				}
				sink.bindTexture2D(texture);
			}
		}
		if (active != this.activeTexture) {
			sink.activeTexture(this.activeTexture);
		}
		boolean flagChanged = false;
		for (final Flag flag : Flag.values()) {
			final boolean wanted = this.isEnabled(flag);
			if (wanted != current.isEnabled(flag)) {
				sink.flag(flag, wanted);
				flagChanged = true;
			}
		}
		if (flagChanged) {
			sink.flagsDone();
		}
	}

	/** @return the framebuffer drawn to (0: the window) */
	public int getDrawFramebuffer() {
		return this.drawFramebuffer;
	}

	/** @return the framebuffer read from (0: the window) */
	public int getReadFramebuffer() {
		return this.readFramebuffer;
	}

	/** @return the viewport, {@code null} if gale never set it */
	public PixelRect getViewport() {
		return this.viewportKnown ? new PixelRect(this.viewport[0], this.viewport[1], this.viewport[2], this.viewport[3]) : null;
	}

	/** @return the width of the viewport, 0 if gale never set it */
	int getViewportWidth() {
		return this.viewportKnown ? this.viewport[2] : 0;
	}

	/** @return the height of the viewport, 0 if gale never set it */
	int getViewportHeight() {
		return this.viewportKnown ? this.viewport[3] : 0;
	}

	/** @return the scissor box, {@code null} if gale never set it */
	public PixelRect getScissor() {
		return this.scissorKnown ? new PixelRect(this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]) : null;
	}

	/** @return the source blend factor, {@code null} if unknown */
	public BlendFactor getBlendSource() {
		return this.blendSource;
	}

	/** @return the destination blend factor, {@code null} if unknown */
	public BlendFactor getBlendDestination() {
		return this.blendDestination;
	}

	/** @return the source blend factor of the alpha channel (the same as {@link #getBlendSource()} unless a render API pipeline set it apart) */
	public BlendFactor getBlendSourceAlpha() {
		return this.blendSourceAlpha;
	}

	/** @return the destination blend factor of the alpha channel */
	public BlendFactor getBlendDestinationAlpha() {
		return this.blendDestinationAlpha;
	}

	/** @return the constant blend colour */
	public Color getBlendColor() {
		return new Color(this.blendColor[0], this.blendColor[1], this.blendColor[2], this.blendColor[3]);
	}

	/**
	 * Compare the viewport without making a {@link PixelRect}.
	 * @param x left
	 * @param y bottom
	 * @param width width
	 * @param height height
	 * @return true when it is known and is this rectangle
	 */
	public boolean isViewport(final int x, final int y, final int width, final int height) {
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
	public boolean isScissor(final int x, final int y, final int width, final int height) {
		return this.scissorKnown && this.scissor[0] == x && this.scissor[1] == y && this.scissor[2] == width && this.scissor[3] == height;
	}

	/**
	 * Compare the blend colour without making a {@link Color}.
	 * @param r red
	 * @param g green
	 * @param b blue
	 * @param a alpha
	 * @return true when it is the blend colour now
	 */
	public boolean isBlendColor(final float r, final float g, final float b, final float a) {
		return this.blendColor[0] == r && this.blendColor[1] == g && this.blendColor[2] == b && this.blendColor[3] == a;
	}

	/** @return the depth function, {@code null} if unknown */
	public CompareFunc getDepthFunc() {
		return this.depthFunc;
	}

	/** @return whether the depth buffer is written */
	public boolean isDepthMask() {
		return this.depthMask;
	}

	/** @return the polygon offset factor */
	public float getPolygonOffsetFactor() {
		return this.polygonOffsetFactor;
	}

	/** @return the polygon offset units */
	public float getPolygonOffsetUnits() {
		return this.polygonOffsetUnits;
	}

	/** @return how the polygons are rasterized */
	public PolygonMode getPolygonMode() {
		return this.polygonMode;
	}

	/** @return the colour the colour buffer is cleared with */
	public Color getClearColor() {
		return new Color(this.clearColor[0], this.clearColor[1], this.clearColor[2], this.clearColor[3]);
	}

	/** @return the value the depth buffer is cleared with */
	public float getClearDepth() {
		return this.clearDepth;
	}

	/** @return the program in use (0: none, -1: given up since the last {@link OpenGL#finish()}) */
	public int getProgram() {
		return this.program;
	}

	/** @return the texture unit that binds and texture parameters apply to (0 is the first one) */
	public int getActiveTexture() {
		return this.activeTexture;
	}

	/** @return the texture 2D bound on the active unit (0: none) */
	public int getTexture2D() {
		return this.texture2D[this.activeTexture];
	}

	/**
	 * @param unit a texture unit, 0 to 31
	 * @return the texture 2D bound on that unit (0: none)
	 */
	public int getTexture2D(final int unit) {
		return this.texture2D[unit];
	}

	/**
	 * @param flag a flag
	 * @return whether the flag is asked for (gale applies it at the next {@link OpenGL#updateAllFlags()})
	 *         This is what is asked for, not what OpenGL has: {@link OpenGL#lock()} forgets the requests of the
	 *         previous frame and keeps what was applied, so the next draw disables what the frame does not ask for
	 */
	public boolean isEnabled(final Flag flag) {
		return this.flags.getOrDefault(flag, Boolean.FALSE);
	}

	public void setDrawFramebuffer(final int framebuffer) {
		this.drawFramebuffer = framebuffer;
	}

	public void setReadFramebuffer(final int framebuffer) {
		this.readFramebuffer = framebuffer;
	}

	/** A framebuffer name is generated: it is not a deleted one any more. */
	public void framebufferGenerated(final int framebuffer) {
		this.deletedFramebuffers.remove(framebuffer);
	}

	/** A framebuffer is deleted: OpenGL binds the window again where it was bound. */
	public void framebufferDeleted(final int framebuffer) {
		this.deletedFramebuffers.add(framebuffer);
		if (this.drawFramebuffer == framebuffer) {
			this.drawFramebuffer = 0;
		}
		if (this.readFramebuffer == framebuffer) {
			this.readFramebuffer = 0;
		}
	}

	public void setViewport(final int x, final int y, final int width, final int height) {
		this.viewport[0] = x;
		this.viewport[1] = y;
		this.viewport[2] = width;
		this.viewport[3] = height;
		this.viewportKnown = true;
	}

	public void setScissor(final int x, final int y, final int width, final int height) {
		this.scissor[0] = x;
		this.scissor[1] = y;
		this.scissor[2] = width;
		this.scissor[3] = height;
		this.scissorKnown = true;
	}

	/** Blend factors of the colour and the alpha channel (glBlendFunc); {@code null}: a constant gale does not know. */
	public void setBlendFunc(final BlendFactor source, final BlendFactor destination) {
		this.blendSource = source;
		this.blendDestination = destination;
		this.blendSourceAlpha = source;
		this.blendDestinationAlpha = destination;
	}

	/** Blend factors, the alpha channel apart (glBlendFuncSeparate). */
	public void setBlendFuncSeparate(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
			final BlendFactor destinationAlpha) {
		this.blendSource = source;
		this.blendDestination = destination;
		this.blendSourceAlpha = sourceAlpha;
		this.blendDestinationAlpha = destinationAlpha;
	}

	public void setBlendColor(final float r, final float g, final float b, final float a) {
		this.blendColor[0] = r;
		this.blendColor[1] = g;
		this.blendColor[2] = b;
		this.blendColor[3] = a;
	}

	/** Depth function; {@code null}: a constant gale does not know. */
	public void setDepthFunc(final CompareFunc func) {
		this.depthFunc = func;
	}

	public void setDepthMask(final boolean mask) {
		this.depthMask = mask;
	}

	public void setPolygonOffset(final float factor, final float units) {
		this.polygonOffsetFactor = factor;
		this.polygonOffsetUnits = units;
	}

	public void setPolygonMode(final PolygonMode mode) {
		this.polygonMode = mode;
	}

	public void setClearColor(final float r, final float g, final float b, final float a) {
		this.clearColor[0] = r;
		this.clearColor[1] = g;
		this.clearColor[2] = b;
		this.clearColor[3] = a;
	}

	public void setClearDepth(final float depth) {
		this.clearDepth = depth;
	}

	public void setProgram(final int program) {
		this.program = program;
	}

	public void setActiveTexture(final int unit) {
		if (unit < 0 || unit >= this.texture2D.length) {
			throw new IllegalArgumentException("texture unit out of 0.." + (this.texture2D.length - 1) + ": " + unit);
		}
		this.activeTexture = unit;
	}

	/** The texture 2D bound on the active unit. */
	public void setTexture2D(final int texture) {
		this.texture2D[this.activeTexture] = texture;
	}

	/**
	 * The texture 2D bound on a unit without selecting it (glBindTextureUnit of the render API).
	 * @param unit the unit, 0 to 31
	 * @param texture the texture, 0 for none
	 */
	public void setTexture2D(final int unit, final int texture) {
		this.texture2D[unit] = texture;
	}

	/** A texture name is generated: it is not a deleted one any more. */
	public void textureGenerated(final int texture) {
		this.deletedTextures.remove(texture);
	}

	/** A texture is deleted: OpenGL binds nothing where it was bound, on every unit. */
	public void textureDeleted(final int texture) {
		this.deletedTextures.add(texture);
		for (int unit = 0; unit < this.texture2D.length; unit++) {
			if (this.texture2D[unit] == texture) {
				this.texture2D[unit] = 0;
			}
		}
	}

	public void setFlag(final Flag flag, final boolean enabled) {
		this.flags.put(flag, enabled);
	}

	public void clearFlags() {
		this.flags.clear();
	}
}
