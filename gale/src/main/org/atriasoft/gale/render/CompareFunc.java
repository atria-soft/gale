package org.atriasoft.gale.render;

/** A comparison function (depth test, shadow comparison). */
public enum CompareFunc {
	/** Never passes. */
	NEVER,
	/** Passes when less. */
	LESS,
	/** Passes when equal. */
	EQUAL,
	/** Passes when less or equal. */
	LEQUAL,
	/** Passes when greater. */
	GREATER,
	/** Passes when different. */
	NOTEQUAL,
	/** Passes when greater or equal. */
	GEQUAL,
	/** Always passes. */
	ALWAYS
}
