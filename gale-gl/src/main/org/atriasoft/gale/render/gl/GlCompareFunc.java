package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.gl.ffi.Gl;

/** A comparison function (depth test, shadow comparison). */
enum GlCompareFunc {
	NEVER(Gl.GL_NEVER),
	LESS(Gl.GL_LESS),
	EQUAL(Gl.GL_EQUAL),
	LEQUAL(Gl.GL_LEQUAL),
	GREATER(Gl.GL_GREATER),
	NOTEQUAL(Gl.GL_NOTEQUAL),
	GEQUAL(Gl.GL_GEQUAL),
	ALWAYS(Gl.GL_ALWAYS);

	private final int glValue;

	GlCompareFunc(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
