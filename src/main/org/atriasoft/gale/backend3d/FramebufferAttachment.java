package org.atriasoft.gale.backend3d;

import org.lwjgl.opengl.GL30;

/** Where a texture or a renderbuffer is attached to a framebuffer object. */
public enum FramebufferAttachment {
	COLOR0(GL30.GL_COLOR_ATTACHMENT0),
	DEPTH(GL30.GL_DEPTH_ATTACHMENT),
	STENCIL(GL30.GL_STENCIL_ATTACHMENT),
	DEPTH_STENCIL(GL30.GL_DEPTH_STENCIL_ATTACHMENT);

	private final int glValue;

	FramebufferAttachment(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
