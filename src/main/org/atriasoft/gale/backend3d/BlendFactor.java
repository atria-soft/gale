package org.atriasoft.gale.backend3d;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** A blend factor of {@link OpenGL#blendFunc(BlendFactor, BlendFactor)}. */
public enum BlendFactor {
	ZERO(GL11.GL_ZERO),
	ONE(GL11.GL_ONE),
	SRC_COLOR(GL11.GL_SRC_COLOR),
	ONE_MINUS_SRC_COLOR(GL11.GL_ONE_MINUS_SRC_COLOR),
	DST_COLOR(GL11.GL_DST_COLOR),
	ONE_MINUS_DST_COLOR(GL11.GL_ONE_MINUS_DST_COLOR),
	SRC_ALPHA(GL11.GL_SRC_ALPHA),
	ONE_MINUS_SRC_ALPHA(GL11.GL_ONE_MINUS_SRC_ALPHA),
	DST_ALPHA(GL11.GL_DST_ALPHA),
	ONE_MINUS_DST_ALPHA(GL11.GL_ONE_MINUS_DST_ALPHA),
	CONSTANT_COLOR(GL14.GL_CONSTANT_COLOR),
	ONE_MINUS_CONSTANT_COLOR(GL14.GL_ONE_MINUS_CONSTANT_COLOR),
	CONSTANT_ALPHA(GL14.GL_CONSTANT_ALPHA),
	ONE_MINUS_CONSTANT_ALPHA(GL14.GL_ONE_MINUS_CONSTANT_ALPHA),
	SRC_ALPHA_SATURATE(GL11.GL_SRC_ALPHA_SATURATE);

	private final int glValue;

	BlendFactor(final int glValue) {
		this.glValue = glValue;
	}

	public int glValue() {
		return this.glValue;
	}

	/**
	 * The factor of an OpenGL constant.
	 * @param glValue an OpenGL blend factor constant
	 * @return the factor, {@code null} when the constant is not one of them
	 */
	static BlendFactor fromGl(final int glValue) {
		for (final BlendFactor factor : values()) {
			if (factor.glValue == glValue) {
				return factor;
			}
		}
		return null;
	}
}
