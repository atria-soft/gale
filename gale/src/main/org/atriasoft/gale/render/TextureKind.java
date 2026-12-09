package org.atriasoft.gale.render;

/** The shape of a texture (and of a sampler binding). */
public enum TextureKind {
	/** One 2D image. */
	TEXTURE_2D,
	/** An array of 2D images (the cascades of a shadow map). */
	TEXTURE_2D_ARRAY,
	/** Six square faces. */
	CUBE
}
