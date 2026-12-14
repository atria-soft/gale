package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.gl.ffi.Gl;

/** A blend factor, with its OpenGL constant. */
enum GlBlendFactor {
	ZERO(Gl.GL_ZERO),
	ONE(Gl.GL_ONE),
	SRC_COLOR(Gl.GL_SRC_COLOR),
	ONE_MINUS_SRC_COLOR(Gl.GL_ONE_MINUS_SRC_COLOR),
	DST_COLOR(Gl.GL_DST_COLOR),
	ONE_MINUS_DST_COLOR(Gl.GL_ONE_MINUS_DST_COLOR),
	SRC_ALPHA(Gl.GL_SRC_ALPHA),
	ONE_MINUS_SRC_ALPHA(Gl.GL_ONE_MINUS_SRC_ALPHA),
	DST_ALPHA(Gl.GL_DST_ALPHA),
	ONE_MINUS_DST_ALPHA(Gl.GL_ONE_MINUS_DST_ALPHA),
	CONSTANT_COLOR(Gl.GL_CONSTANT_COLOR),
	ONE_MINUS_CONSTANT_COLOR(Gl.GL_ONE_MINUS_CONSTANT_COLOR),
	CONSTANT_ALPHA(Gl.GL_CONSTANT_ALPHA),
	ONE_MINUS_CONSTANT_ALPHA(Gl.GL_ONE_MINUS_CONSTANT_ALPHA),
	SRC_ALPHA_SATURATE(Gl.GL_SRC_ALPHA_SATURATE);

	private final int glValue;

	GlBlendFactor(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
