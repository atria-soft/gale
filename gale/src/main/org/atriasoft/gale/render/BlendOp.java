package org.atriasoft.gale.render;

/** How the weighted source and destination are combined. */
public enum BlendOp {
	/** Source + destination. */
	ADD,
	/** Source - destination. */
	SUBTRACT,
	/** Destination - source. */
	REVERSE_SUBTRACT,
	/** Minimum, factors ignored. */
	MIN,
	/** Maximum, factors ignored. */
	MAX
}
