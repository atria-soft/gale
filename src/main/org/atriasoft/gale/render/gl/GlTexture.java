package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureDesc;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;

/**
 * A texture of the OpenGL device: a texture object, or a renderbuffer when it is only an attachment (RENDER_API.md
 * section 3). The colour and depth of a framebuffer the device does not own (the window: framebuffer 0) are textures
 * too, without a name of their own: {@link #framebuffer()} says which framebuffer they belong to.
 */
final class GlTexture extends GlObject implements GpuTexture {
	private final TextureDesc desc;
	private final int name;
	private final int target;
	private final boolean renderbuffer;
	private final int framebuffer;
	private final boolean borrowed;

	GlTexture(final GlDevice owner, final TextureDesc desc, final int name, final int target, final boolean renderbuffer) {
		this(owner, desc, name, target, renderbuffer, false);
	}

	/**
	 * @param owner the device
	 * @param desc what it was made with
	 * @param name the texture or renderbuffer name
	 * @param target the texture target, 0 for a renderbuffer
	 * @param renderbuffer true for a renderbuffer
	 * @param borrowed true for a texture of the facade ({@link GlInterop#wrap}): the facade deletes it, not the device
	 */
	GlTexture(final GlDevice owner, final TextureDesc desc, final int name, final int target, final boolean renderbuffer,
			final boolean borrowed) {
		super(owner, desc.label());
		this.desc = desc;
		this.name = name;
		this.target = target;
		this.renderbuffer = renderbuffer;
		this.framebuffer = -1;
		this.borrowed = borrowed;
	}

	/**
	 * An attachment of a framebuffer the device does not own.
	 * @param owner the device
	 * @param desc what the attachment is (size, format, samples)
	 * @param framebuffer the framebuffer, 0 for the window
	 */
	GlTexture(final GlDevice owner, final TextureDesc desc, final int framebuffer) {
		super(owner, desc.label());
		this.desc = desc;
		this.name = 0;
		this.target = 0;
		this.renderbuffer = false;
		this.framebuffer = framebuffer;
		this.borrowed = true;
	}

	/**
	 * The framebuffer the texture is an attachment of, when the device does not own it.
	 * @return the framebuffer (0 for the window), -1 for a texture of the device
	 */
	int framebuffer() {
		return this.framebuffer;
	}

	@Override
	public boolean isWindow() {
		return this.framebuffer >= 0;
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
	 * Tell if the texture is the facade's ({@link GlInterop#wrap}): the device never deletes its name.
	 * @return true for a wrapped texture
	 */
	boolean isBorrowed() {
		return this.borrowed;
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
		if (this.framebuffer >= 0) {
			return;
		}
		if (this.borrowed) {
			// the facade deletes it; its framebuffers went at destroyLater (a name the facade deleted may be another texture by now)
			return;
		}
		if (this.renderbuffer) {
			owner().attachmentReleased(this);
			GL30C.glDeleteRenderbuffers(this.name);
		} else {
			owner().textureReleased(this);
			GL11C.glDeleteTextures(this.name);
		}
	}
}
