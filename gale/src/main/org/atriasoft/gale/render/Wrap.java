package org.atriasoft.gale.render;

/** Behaviour of a sampler outside [0, 1]. */
public enum Wrap {
	/** Tile. */
	REPEAT,
	/** Tile, mirrored at each border. */
	MIRRORED_REPEAT,
	/** Last texel. */
	CLAMP_TO_EDGE,
	/** The border colour of the sampler. */
	CLAMP_TO_BORDER
}
