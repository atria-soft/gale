package org.atriasoft.gale.render;

/** ANY: one value between the min and the max of the samples (all a GL blit promises); the others are exact. */
public enum DepthResolve {
	/** One value between the min and the max of the samples. */
	ANY,
	/** The first sample. */
	SAMPLE_ZERO,
	/** The minimum of the samples. */
	MIN,
	/** The maximum of the samples. */
	MAX
}
