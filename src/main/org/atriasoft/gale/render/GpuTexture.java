package org.atriasoft.gale.render;

/** Opaque texture. */
public interface GpuTexture extends GpuObject {
	/**
	 * What the texture was created with.
	 * @return the description
	 */
	TextureDesc desc();

	/**
	 * Tell if the texture is a view of a framebuffer the device does not own: the window (WindowTarget), or on GL the target
	 * the facade bound (GlInterop.currentTarget). Such a texture is drawn into by a pass of its own: a pass does not mix it
	 * with textures of the device.
	 * @return true for the window's colour and depth
	 */
	default boolean isWindow() {
		return false;
	}
}
