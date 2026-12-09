package org.atriasoft.gale.render;

/** What a texture is used for; checked at every use. */
public enum TextureUsage {
	/** Sampled by a shader. */
	SAMPLED,
	/** Colour attachment of a pass. */
	COLOR_TARGET,
	/** Depth attachment of a pass. */
	DEPTH_TARGET,
	/** Source of a copy, a blit or a readback. */
	TRANSFER_SRC,
	/** Target of a copy, a blit or an upload. */
	TRANSFER_DST
}
