package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.List;

/**
 * The expected levels of a mip chain, computed here and compared with what a backend reads back (lot R6.6): the checks of GL
 * ({@code GlDeviceSmoke}) and of Vulkan ({@code VkTransferChecks}) compare against the same numbers, so GL and Vulkan are compared
 * to one another through them. A level is the mean of 2 x 2 texels of the one before (a box filter, what {@code glGenerateMipmap} and
 * a LINEAR {@code vkCmdBlitImage} of a 2:1 reduction both are), for sizes that halve exactly; an odd size is not covered (the
 * backends sample it differently and the filter is theirs).
 * <p>
 * Tolerance, per value: where the four texels of a 2 x 2 are equal in a channel (every level of a checkerboard whose cells are wider
 * than 1 texel, up to the level where a cell is 1 texel) the mean of that channel is exact, and so is the result of every backend: no
 * difference allowed. Where they differ the mean falls between two integers (255 and 0 give 127.5): a backend rounds it to either, or
 * converts through a float with an error below a unit; one unit of 8 bits is allowed, no more. The rule is the value's own: a texel
 * whose red mean is an integer and whose green mean is not must have the exact red and may have a green a unit away.
 */
public final class MipReference {
	/** The difference allowed where the mean is not an integer, in units of 8 bits. */
	public static final double ROUNDING = 1.0;

	private MipReference() {
	}

	/**
	 * A checkerboard of RGBA8 texels, the first row (y = 0) first.
	 * @param width width
	 * @param height height
	 * @param cell side of a square, in texels
	 * @param a the colour of the squares where (x / cell + y / cell) is even
	 * @param b the colour of the others
	 * @return the texels, 4 bytes each
	 */
	public static byte[] checker(final int width, final int height, final int cell, final int[] a, final int[] b) {
		final byte[] texels = new byte[width * height * 4];
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				final int[] colour = (x / cell + y / cell) % 2 == 0 ? a : b;
				for (int c = 0; c < 4; c++) {
					texels[(y * width + x) * 4 + c] = (byte) colour[c];
				}
			}
		}
		return texels;
	}

	/**
	 * Every level of the chain by the box filter.
	 * @param level0 RGBA8 texels of level 0
	 * @param width width of level 0
	 * @param height height of level 0
	 * @return the levels, level 0 first, 4 floats a texel (0 to 255)
	 */
	public static List<float[]> levels(final byte[] level0, final int width, final int height) {
		final List<float[]> levels = new ArrayList<>();
		float[] source = new float[level0.length];
		for (int i = 0; i < level0.length; i++) {
			source[i] = level0[i] & 0xFF;
		}
		levels.add(source);
		int sw = width;
		int sh = height;
		while (sw > 1 || sh > 1) {
			if (sw > 1 && sw % 2 != 0 || sh > 1 && sh % 2 != 0) {
				throw new IllegalArgumentException("a size that does not halve exactly: " + sw + "x" + sh);
			}
			final int dw = Math.max(1, sw / 2);
			final int dh = Math.max(1, sh / 2);
			final float[] next = new float[dw * dh * 4];
			for (int y = 0; y < dh; y++) {
				for (int x = 0; x < dw; x++) {
					for (int c = 0; c < 4; c++) {
						float sum = 0;
						for (int j = 0; j < 2; j++) {
							for (int i = 0; i < 2; i++) {
								sum += source[(Math.min(2 * y + j, sh - 1) * sw + Math.min(2 * x + i, sw - 1)) * 4 + c];
							}
						}
						next[(y * dw + x) * 4 + c] = sum / 4f;
					}
				}
			}
			levels.add(next);
			source = next;
			sw = dw;
			sh = dh;
		}
		return levels;
	}

	/**
	 * Whether every value of a level is an integer: the mean is then exact and no rounding is allowed.
	 * @param level the expected values
	 * @return true when exact
	 */
	public static boolean exact(final float[] level) {
		for (final float value : level) {
			if (value != Math.rint(value)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The largest difference between a readback and a level.
	 * @param readback the rows top-down (what a ticket gives), RGBA8
	 * @param width width of the level
	 * @param height height of the level
	 * @param expected the level, the first row (y = 0) first
	 * @return the largest absolute difference of a channel, in units of 8 bits
	 */
	public static double maxDifference(final byte[] readback, final int width, final int height, final float[] expected) {
		if (readback.length != width * height * 4 || expected.length != readback.length) {
			throw new IllegalArgumentException(readback.length + " bytes and " + expected.length + " values for " + width + "x" + height);
		}
		double worst = 0;
		for (int y = 0; y < height; y++) {
			final int memoryRow = height - 1 - y;
			for (int i = 0; i < width * 4; i++) {
				worst = Math.max(worst, Math.abs((readback[memoryRow * width * 4 + i] & 0xFF) - expected[y * width * 4 + i]));
			}
		}
		return worst;
	}

	/**
	 * What one value may differ by.
	 * @param expected the expected value of one channel
	 * @return 0 when it is an integer (the mean is exact, so is every backend), {@link #ROUNDING} otherwise
	 */
	public static double tolerance(final float expected) {
		return expected == Math.rint(expected) ? 0 : MipReference.ROUNDING;
	}

	/**
	 * How far a readback is outside the tolerance of each of its values: a channel whose mean is exact must be exact, a channel whose
	 * mean falls between two integers may be a unit away, whatever the other channels of the texel do (the colour of a level may be
	 * exact in red and half in green).
	 * @param readback the rows top-down (what a ticket gives), RGBA8
	 * @param width width of the level
	 * @param height height of the level
	 * @param expected the level, the first row (y = 0) first
	 * @return the largest of (difference - tolerance of the value), 0 or less when every value is within its tolerance
	 */
	public static double maxExcess(final byte[] readback, final int width, final int height, final float[] expected) {
		if (readback.length != width * height * 4 || expected.length != readback.length) {
			throw new IllegalArgumentException(readback.length + " bytes and " + expected.length + " values for " + width + "x" + height);
		}
		double worst = Double.NEGATIVE_INFINITY;
		for (int y = 0; y < height; y++) {
			final int memoryRow = height - 1 - y;
			for (int i = 0; i < width * 4; i++) {
				final float value = expected[y * width * 4 + i];
				worst = Math.max(worst, Math.abs((readback[memoryRow * width * 4 + i] & 0xFF) - value) - MipReference.tolerance(value));
			}
		}
		return worst;
	}
}
