package org.atriasoft.gale.backend3d;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** The colour buffer of the framebuffer drawn to or read from ({@link OpenGL#drawBuffer}, {@link OpenGL#readBuffer}). */
public enum ColorBuffer {
	/** None: the depth-only framebuffers. */
	NONE(GL11.GL_NONE),
	/** The first colour attachment of a framebuffer object. */
	COLOR0(GL30.GL_COLOR_ATTACHMENT0),
	/** The back buffer of the window. */
	BACK(GL11.GL_BACK);

	private final int glValue;

	ColorBuffer(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
