package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureDesc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/** A texture of the OpenGL device: a texture object, or a renderbuffer when it is only an attachment (RENDER_API.md section 3). */
final class GlTexture extends GlObject implements GpuTexture {
	private final TextureDesc desc;
	private final int name;
	private final int target;
	private final boolean renderbuffer;

	GlTexture(final GlDevice owner, final TextureDesc desc, final int name, final int target, final boolean renderbuffer) {
		super(owner, desc.label());
		this.desc = desc;
		this.name = name;
		this.target = target;
		this.renderbuffer = renderbuffer;
	}

	/**
	 * The OpenGL texture or renderbuffer name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	/**
	 * The OpenGL texture target (GL_TEXTURE_2D...), 0 for a renderbuffer.
	 * @return the target
	 */
	int target() {
		return this.target;
	}

	/**
	 * Tell if the name is a renderbuffer.
	 * @return true for a renderbuffer, false for a texture object
	 */
	boolean isRenderbuffer() {
		return this.renderbuffer;
	}

	@Override
	public TextureDesc desc() {
		return this.desc;
	}

	@Override
	void release() {
		if (this.renderbuffer) {
			GL30C.glDeleteRenderbuffers(this.name);
		} else {
			owner().textureReleased(this);
			GL11C.glDeleteTextures(this.name);
		}
	}
}
