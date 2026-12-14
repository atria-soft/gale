package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;

/**
 * The OpenGL calls behind {@link GlStateCache.Writer}: what the cache says must be written is written here, nowhere else. One per device
 * (it holds the functions of the context of the device), no other state. Render thread only.
 */
final class GlWriter implements GlStateCache.Writer {
	private final GlFunctions gl;

	/**
	 * @param gl the functions of the context the cache writes to
	 */
	GlWriter(final GlFunctions gl) {
		this.gl = gl;
	}

	private static byte bool(final boolean value) {
		return (byte) (value ? Gl.GL_TRUE : Gl.GL_FALSE);
	}

	/**
	 * The capability a flag switches, for the flags a pipeline sets.
	 * @param flag a flag
	 * @return the GL capability
	 * @throws IllegalArgumentException for a flag the render API does not touch
	 */
	static int capability(final GlFlag flag) {
		return switch (flag) {
			case flag_blend -> Gl.GL_BLEND;
			case flag_cullFace -> Gl.GL_CULL_FACE;
			case flag_depthTest -> Gl.GL_DEPTH_TEST;
			case flag_polygonOffsetFill -> Gl.GL_POLYGON_OFFSET_FILL;
			case flag_polygonOffsetLine -> Gl.GL_POLYGON_OFFSET_LINE;
			case flag_polygonOffsetPoint -> Gl.GL_POLYGON_OFFSET_POINT;
			case flag_scissorTest -> Gl.GL_SCISSOR_TEST;
			case flag_stencilTest -> Gl.GL_STENCIL_TEST;
			case flag_framebufferSRGB -> Gl.GL_FRAMEBUFFER_SRGB;
			case flag_sampleAlphaToCoverage -> Gl.GL_SAMPLE_ALPHA_TO_COVERAGE;
			case flag_sampleCoverage -> Gl.GL_SAMPLE_COVERAGE;
			case flag_depthClamp -> Gl.GL_DEPTH_CLAMP;
			case flag_primitiveRestart -> Gl.GL_PRIMITIVE_RESTART;
			case flag_primitiveRestartFixedIndex -> Gl.GL_PRIMITIVE_RESTART_FIXED_INDEX;
			case flag_colorLogigOP -> Gl.GL_COLOR_LOGIC_OP;
			default -> throw new IllegalArgumentException("the render API does not set the flag " + flag);
		};
	}

	@Override
	public void flag(final GlFlag flag, final boolean enabled) {
		if (flag == GlFlag.flag_clipDistanceI) {
			// the one flag stands for the eight user clip distances
			for (int i = 0; i < 8; i++) {
				if (enabled) {
					this.gl.glEnable(Gl.GL_CLIP_DISTANCE0 + i);
				} else {
					this.gl.glDisable(Gl.GL_CLIP_DISTANCE0 + i);
				}
			}
			return;
		}
		if (enabled) {
			this.gl.glEnable(capability(flag));
		} else {
			this.gl.glDisable(capability(flag));
		}
	}

	@Override
	public void blendFunc(final GlBlendFactor source, final GlBlendFactor destination, final GlBlendFactor sourceAlpha,
			final GlBlendFactor destinationAlpha) {
		this.gl.glBlendFuncSeparate(source.glValue(), destination.glValue(), sourceAlpha.glValue(), destinationAlpha.glValue());
	}

	@Override
	public void blendEquation(final BlendOp color, final BlendOp alpha) {
		this.gl.glBlendEquationSeparate(GlFormats.blendOp(color), GlFormats.blendOp(alpha));
	}

	@Override
	public void depthFunc(final GlCompareFunc func) {
		this.gl.glDepthFunc(func.glValue());
	}

	@Override
	public void depthMask(final boolean mask) {
		this.gl.glDepthMask(GlWriter.bool(mask));
	}

	@Override
	public void polygonOffset(final float factor, final float units, final float clamp) {
		if (clamp == 0f) {
			this.gl.glPolygonOffset(factor, units);
		} else {
			this.gl.glPolygonOffsetClamp(factor, units, clamp);
		}
	}

	@Override
	public void polygonMode(final GlPolygonMode mode) {
		this.gl.glPolygonMode(Gl.GL_FRONT_AND_BACK, mode.glValue());
	}

	@Override
	public void cullFace(final CullMode mode) {
		this.gl.glCullFace(GlFormats.cullFace(mode));
	}

	@Override
	public void frontFace(final FrontFace frontFace) {
		this.gl.glFrontFace(GlFormats.frontFace(frontFace));
	}

	@Override
	public void lineWidth(final float width) {
		this.gl.glLineWidth(width);
	}

	@Override
	public void colorMask(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
		this.gl.glColorMask(GlWriter.bool(red), GlWriter.bool(green), GlWriter.bool(blue), GlWriter.bool(alpha));
	}

	@Override
	public void clipControl(final boolean zeroToOne) {
		this.gl.glClipControl(Gl.GL_LOWER_LEFT, zeroToOne ? Gl.GL_ZERO_TO_ONE : Gl.GL_NEGATIVE_ONE_TO_ONE);
	}

	@Override
	public void useProgram(final int program) {
		this.gl.glUseProgram(Math.max(program, 0));
	}

	@Override
	public void bindVertexArray(final int vertexArray) {
		this.gl.glBindVertexArray(vertexArray);
	}

	@Override
	public void bindSampler(final int unit, final int sampler) {
		this.gl.glBindSampler(unit, sampler);
	}

	@Override
	public void bindUniformRange(final int point, final int buffer, final long offset, final long size) {
		if (buffer == 0) {
			this.gl.glBindBufferBase(Gl.GL_UNIFORM_BUFFER, point, 0);
		} else {
			this.gl.glBindBufferRange(Gl.GL_UNIFORM_BUFFER, point, buffer, offset, size);
		}
	}

	@Override
	public void viewport(final int x, final int y, final int width, final int height) {
		this.gl.glViewport(x, y, width, height);
	}

	@Override
	public void scissor(final int x, final int y, final int width, final int height) {
		this.gl.glScissor(x, y, width, height);
	}

	@Override
	public void blendColor(final float r, final float g, final float b, final float a) {
		this.gl.glBlendColor(r, g, b, a);
	}

	@Override
	public void bindTextureUnit(final int unit, final int texture) {
		this.gl.glBindTextureUnit(unit, texture);
	}

	@Override
	public void bindDrawFramebuffer(final int framebuffer) {
		this.gl.glBindFramebuffer(Gl.GL_DRAW_FRAMEBUFFER, framebuffer);
	}

	@Override
	public void bindReadFramebuffer(final int framebuffer) {
		this.gl.glBindFramebuffer(Gl.GL_READ_FRAMEBUFFER, framebuffer);
	}

	@Override
	public void unpackAlignment(final int alignment) {
		this.gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, alignment);
	}

	@Override
	public void packAlignment(final int alignment) {
		this.gl.glPixelStorei(Gl.GL_PACK_ALIGNMENT, alignment);
	}

	@Override
	public void stencilFunc(final int func, final int reference, final int mask) {
		this.gl.glStencilFunc(func, reference, mask);
	}

	@Override
	public void stencilOp(final int stencilFail, final int depthFail, final int depthPass) {
		this.gl.glStencilOp(stencilFail, depthFail, depthPass);
	}

	@Override
	public void stencilMask(final int mask) {
		this.gl.glStencilMask(mask);
	}
}
