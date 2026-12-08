package org.atriasoft.gale.render.gl;

import org.lwjgl.opengl.GL11;

/** A comparison function (depth test, shadow comparison). */
enum GlCompareFunc {
	NEVER(GL11.GL_NEVER),
	LESS(GL11.GL_LESS),
	EQUAL(GL11.GL_EQUAL),
	LEQUAL(GL11.GL_LEQUAL),
	GREATER(GL11.GL_GREATER),
	NOTEQUAL(GL11.GL_NOTEQUAL),
	GEQUAL(GL11.GL_GEQUAL),
	ALWAYS(GL11.GL_ALWAYS);

	private final int glValue;

	GlCompareFunc(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}

	/**
	 * The function of an OpenGL constant.
	 * @param glValue an OpenGL comparison constant
	 * @return the function, {@code null} when the constant is not one of them
	 */
	static GlCompareFunc fromGl(final int glValue) {
		for (final GlCompareFunc func : values()) {
			if (func.glValue == glValue) {
				return func;
			}
		}
		return null;
	}
}
