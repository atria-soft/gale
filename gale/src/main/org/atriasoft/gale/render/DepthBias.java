package org.atriasoft.gale.render;

/**
 * Depth bias (polygon offset): constant units, slope factor, clamp.
 * @param constant constant factor
 * @param slope slope scaled factor
 * @param clamp maximum bias, 0 for none
 */
public record DepthBias(float constant, float slope, float clamp) {
	/** No bias. */
	public static final DepthBias NONE = new DepthBias(0f, 0f, 0f);

	/**
	 * Tell if the bias does something.
	 * @return false for NONE
	 */
	public boolean isEnabled() {
		return this.constant != 0f || this.slope != 0f;
	}
}
