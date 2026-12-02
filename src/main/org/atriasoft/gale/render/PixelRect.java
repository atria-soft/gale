package org.atriasoft.gale.render;

/**
 * A rectangle in pixels, origin at the bottom left (as OpenGL and ewol count); the Vulkan backend converts.
 * Same shape as backend3d.PixelRect, which the facade keeps until it is removed.
 * @param x left edge
 * @param y bottom edge
 * @param width width in pixels
 * @param height height in pixels
 */
public record PixelRect(int x, int y, int width, int height) {
	/**
	 * Tell if this rectangle lies inside [0, width] x [0, height].
	 * @param outerWidth width of the container
	 * @param outerHeight height of the container
	 * @return true when it fits
	 */
	public boolean fitsIn(final int outerWidth, final int outerHeight) {
		return this.x >= 0 && this.y >= 0 && this.width >= 0 && this.height >= 0
				&& (long) this.x + this.width <= outerWidth && (long) this.y + this.height <= outerHeight;
	}
}
