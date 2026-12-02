package org.atriasoft.gale.render;

/**
 * Which channels a draw writes.
 * @param red write red
 * @param green write green
 * @param blue write blue
 * @param alpha write alpha
 */
public record ColorMask(boolean red, boolean green, boolean blue, boolean alpha) {
	/** All four channels. */
	public static final ColorMask ALL = new ColorMask(true, true, true, true);
	/** No channel (depth only draws). */
	public static final ColorMask NONE = new ColorMask(false, false, false, false);
}
