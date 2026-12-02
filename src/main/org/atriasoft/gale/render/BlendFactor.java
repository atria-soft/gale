package org.atriasoft.gale.render;

/** A blend factor (no LWJGL constant here, unlike backend3d.BlendFactor). */
public enum BlendFactor {
	/** 0. */
	ZERO,
	/** 1. */
	ONE,
	/** Source colour. */
	SRC_COLOR,
	/** 1 - source colour. */
	ONE_MINUS_SRC_COLOR,
	/** Destination colour. */
	DST_COLOR,
	/** 1 - destination colour. */
	ONE_MINUS_DST_COLOR,
	/** Source alpha. */
	SRC_ALPHA,
	/** 1 - source alpha. */
	ONE_MINUS_SRC_ALPHA,
	/** Destination alpha. */
	DST_ALPHA,
	/** 1 - destination alpha. */
	ONE_MINUS_DST_ALPHA,
	/** Constant colour (setBlendConstant). */
	CONSTANT_COLOR,
	/** 1 - constant colour. */
	ONE_MINUS_CONSTANT_COLOR,
	/** Constant alpha. */
	CONSTANT_ALPHA,
	/** 1 - constant alpha. */
	ONE_MINUS_CONSTANT_ALPHA,
	/** min(source alpha, 1 - destination alpha). */
	SRC_ALPHA_SATURATE
}
