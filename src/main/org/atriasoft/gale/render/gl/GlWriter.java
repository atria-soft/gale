package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.backend3d.BlendFactor;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.PolygonMode;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.FrontFace;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL46C;

/** The OpenGL calls behind {@link GlStateCache.Writer}: what the cache says must be written is written here, nowhere else. Render thread only. */
final class GlWriter implements GlStateCache.Writer {
	/** The one instance: it has no state. */
	static final GlWriter INSTANCE = new GlWriter();

	private GlWriter() {
	}

	/**
	 * The capability a flag switches, for the flags a pipeline sets.
	 * @param flag a flag
	 * @return the GL capability
	 * @throws IllegalArgumentException for a flag the render API does not touch
	 */
	static int capability(final Flag flag) {
		return switch (flag) {
			case flag_blend -> GL11C.GL_BLEND;
			case flag_cullFace -> GL11C.GL_CULL_FACE;
			case flag_depthTest -> GL11C.GL_DEPTH_TEST;
			case flag_polygonOffsetFill -> GL11C.GL_POLYGON_OFFSET_FILL;
			case flag_polygonOffsetLine -> GL11C.GL_POLYGON_OFFSET_LINE;
			case flag_polygonOffsetPoint -> GL11C.GL_POLYGON_OFFSET_POINT;
			case flag_scissorTest -> GL11C.GL_SCISSOR_TEST;
			case flag_stencilTest -> GL11C.GL_STENCIL_TEST;
			case flag_framebufferSRGB -> GL30C.GL_FRAMEBUFFER_SRGB;
			case flag_sampleAlphaToCoverage -> GL13C.GL_SAMPLE_ALPHA_TO_COVERAGE;
			case flag_sampleCoverage -> GL13C.GL_SAMPLE_COVERAGE;
			case flag_depthClamp -> GL32C.GL_DEPTH_CLAMP;
			case flag_primitiveRestart -> GL31C.GL_PRIMITIVE_RESTART;
			case flag_primitiveRestartFixedIndex -> GL43C.GL_PRIMITIVE_RESTART_FIXED_INDEX;
			case flag_colorLogigOP -> GL11C.GL_COLOR_LOGIC_OP;
			default -> throw new IllegalArgumentException("the render API does not set the flag " + flag);
		};
	}

	@Override
	public void flag(final Flag flag, final boolean enabled) {
		if (flag == Flag.flag_clipDistanceI) {
			// the one flag stands for the eight user clip distances
			for (int i = 0; i < 8; i++) {
				if (enabled) {
					GL11C.glEnable(GL30C.GL_CLIP_DISTANCE0 + i);
				} else {
					GL11C.glDisable(GL30C.GL_CLIP_DISTANCE0 + i);
				}
			}
			return;
		}
		if (enabled) {
			GL11C.glEnable(capability(flag));
		} else {
			GL11C.glDisable(capability(flag));
		}
	}

	@Override
	public void blendFunc(final BlendFactor source, final BlendFactor destination, final BlendFactor sourceAlpha,
			final BlendFactor destinationAlpha) {
		GL14C.glBlendFuncSeparate(source.glValue(), destination.glValue(), sourceAlpha.glValue(), destinationAlpha.glValue());
	}

	@Override
	public void blendEquation(final BlendOp color, final BlendOp alpha) {
		GL20C.glBlendEquationSeparate(GlFormats.blendOp(color), GlFormats.blendOp(alpha));
	}

	@Override
	public void depthFunc(final CompareFunc func) {
		GL11C.glDepthFunc(func.glValue());
	}

	@Override
	public void depthMask(final boolean mask) {
		GL11C.glDepthMask(mask);
	}

	@Override
	public void polygonOffset(final float factor, final float units, final float clamp) {
		if (clamp == 0f) {
			GL11C.glPolygonOffset(factor, units);
		} else {
			GL46C.glPolygonOffsetClamp(factor, units, clamp);
		}
	}

	@Override
	public void polygonMode(final PolygonMode mode) {
		GL11C.glPolygonMode(GL11C.GL_FRONT_AND_BACK, mode.glValue());
	}

	@Override
	public void cullFace(final CullMode mode) {
		GL11C.glCullFace(GlFormats.cullFace(mode));
	}

	@Override
	public void frontFace(final FrontFace frontFace) {
		GL11C.glFrontFace(GlFormats.frontFace(frontFace));
	}

	@Override
	public void lineWidth(final float width) {
		GL11C.glLineWidth(width);
	}

	@Override
	public void colorMask(final boolean red, final boolean green, final boolean blue, final boolean alpha) {
		GL11C.glColorMask(red, green, blue, alpha);
	}

	@Override
	public void clipControl(final boolean zeroToOne) {
		GL45C.glClipControl(GL45C.GL_LOWER_LEFT, zeroToOne ? GL45C.GL_ZERO_TO_ONE : GL45C.GL_NEGATIVE_ONE_TO_ONE);
	}

	@Override
	public void useProgram(final int program) {
		GL20C.glUseProgram(Math.max(program, 0));
	}

	@Override
	public void bindVertexArray(final int vertexArray) {
		GL30C.glBindVertexArray(vertexArray);
	}

	@Override
	public void bindSampler(final int unit, final int sampler) {
		GL33C.glBindSampler(unit, sampler);
	}

	@Override
	public void bindUniformRange(final int point, final int buffer, final long offset, final long size) {
		if (buffer == 0) {
			GL30C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, point, 0);
		} else {
			GL30C.glBindBufferRange(GL31C.GL_UNIFORM_BUFFER, point, buffer, offset, size);
		}
	}

	@Override
	public void viewport(final int x, final int y, final int width, final int height) {
		GL11C.glViewport(x, y, width, height);
	}

	@Override
	public void scissor(final int x, final int y, final int width, final int height) {
		GL11C.glScissor(x, y, width, height);
	}

	@Override
	public void blendColor(final float r, final float g, final float b, final float a) {
		GL14C.glBlendColor(r, g, b, a);
	}

	@Override
	public void clearColor(final float r, final float g, final float b, final float a) {
		GL11C.glClearColor(r, g, b, a);
	}

	@Override
	public void clearDepth(final float depth) {
		GL11C.glClearDepth(depth);
	}

	@Override
	public void activeTexture(final int unit) {
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
	}

	@Override
	public void bindTexture2D(final int texture) {
		GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
	}

	@Override
	public void bindTextureUnit(final int unit, final int texture) {
		GL45C.glBindTextureUnit(unit, texture);
	}

	@Override
	public void bindTextureTarget(final int unit, final int target, final int texture, final int activeUnit) {
		if (texture != 0) {
			GL45C.glBindTextureUnit(unit, texture);
			return;
		}
		// glBindTextureUnit(unit, 0) would unbind every target of the unit: unbind this one through the active unit
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
		GL11C.glBindTexture(target, 0);
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + activeUnit);
	}

	@Override
	public void bindDrawFramebuffer(final int framebuffer) {
		GL30C.glBindFramebuffer(GL30C.GL_DRAW_FRAMEBUFFER, framebuffer);
	}

	@Override
	public void bindReadFramebuffer(final int framebuffer) {
		GL30C.glBindFramebuffer(GL30C.GL_READ_FRAMEBUFFER, framebuffer);
	}

	@Override
	public void unpackAlignment(final int alignment) {
		GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, alignment);
	}

	@Override
	public void packAlignment(final int alignment) {
		GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, alignment);
	}

	@Override
	public void stencilFunc(final int func, final int reference, final int mask) {
		GL11C.glStencilFunc(func, reference, mask);
	}

	@Override
	public void stencilOp(final int stencilFail, final int depthFail, final int depthPass) {
		GL11C.glStencilOp(stencilFail, depthFail, depthPass);
	}

	@Override
	public void stencilMask(final int mask) {
		GL11C.glStencilMask(mask);
	}
}
