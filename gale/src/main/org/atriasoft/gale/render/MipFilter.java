package org.atriasoft.gale.render;

/** How a sampler picks between mip levels. */
public enum MipFilter {
	/** Only the base level. */
	NONE,
	/** The nearest level. */
	NEAREST,
	/** Blend of two levels. */
	LINEAR
}
