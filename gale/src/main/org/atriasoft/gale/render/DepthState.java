package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * Depth test and write.
 * @param test true to compare against the depth buffer
 * @param write true to write the depth
 * @param func comparison function
 */
public record DepthState(boolean test, boolean write, CompareFunc func) {
	/** No test, no write. */
	public static final DepthState OFF = new DepthState(false, false, CompareFunc.LESS);
	/** Test LESS and write (opaque geometry). */
	public static final DepthState LESS_WRITE = new DepthState(true, true, CompareFunc.LESS);
	/** Test LEQUAL, no write (sky, decals). */
	public static final DepthState LEQUAL_READ = new DepthState(true, false, CompareFunc.LEQUAL);

	public DepthState {
		Objects.requireNonNull(func, "func");
	}
}
