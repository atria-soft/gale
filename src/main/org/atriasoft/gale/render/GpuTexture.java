package org.atriasoft.gale.render;

/** Opaque texture. */
public interface GpuTexture extends GpuObject {
	/**
	 * What the texture was created with.
	 * @return the description
	 */
	TextureDesc desc();
}
