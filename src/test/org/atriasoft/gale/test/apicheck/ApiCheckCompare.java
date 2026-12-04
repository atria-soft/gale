package org.atriasoft.gale.test.apicheck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.atriasoft.gale.render.PixelRect;

/**
 * Not a unit test: compares two raw RGBA pictures of the grid of the render API check ({@code api.rgba},
 * {@code api-mode.rgba}), cell by cell, and prints, for each, the pixels that differ and the largest difference of a channel.
 * Arguments: the reference, the picture to check, then a rule per cell that is not to be equal to the pixel:
 * <ul>
 * <li>{@code 7}: the cell is left out (the draw of the facade);</li>
 * <li>{@code 5:300}: at most 300 pixels may differ, by any amount;</li>
 * <li>{@code 5:300:2}: at most 300 pixels may differ, each channel by at most 2;</li>
 * <li>{@code 4:rgb}: the alpha channel is left out, red, green and blue are equal to the pixel;</li>
 * <li>{@code 4:blend}: red, green and blue are equal to the pixel, and the alpha is the one the grid's definition gives for
 * cell 4 (a window whose alpha is kept, BGRA8): {@link RenderApiCheck#C4_BLENDED_ALPHA} inside the scissored, alpha blended
 * rectangle, 255 elsewhere in the cell. The reference's alpha (a GL window of Xvfb with no alpha bits reads 255) is not used.</li>
 * </ul>
 * Exits with 0 when every cell keeps to its rule (every pixel equal for a cell without one), 1 otherwise (or when a file has not
 * the size of the grid), 2 for wrong arguments.
 */
public final class ApiCheckCompare {
	/**
	 * What a cell may differ by: pixels, and channel difference of each (-1: any; pixels -1: left out), the channels compared
	 * (4, or 3 without the alpha).
	 */
	private record Tolerance(int pixels, int delta, int channels) {
		static final Tolerance EXACT = new Tolerance(0, 0, 4);
		static final Tolerance SKIPPED = new Tolerance(-1, -1, 4);
		static final Tolerance RGB = new Tolerance(0, 0, 3);
		static final Tolerance BLEND = new Tolerance(0, 0, 3);

		static Tolerance parse(final String rule) {
			final String[] parts = rule.split(":");
			if (parts.length == 1) {
				return Tolerance.SKIPPED;
			}
			if ("rgb".equals(parts[1])) {
				return Tolerance.RGB;
			}
			if ("blend".equals(parts[1])) {
				return Tolerance.BLEND;
			}
			return new Tolerance(Integer.parseInt(parts[1]), parts.length > 2 ? Integer.parseInt(parts[2]) : -1, 4);
		}

		String describe() {
			if (this == Tolerance.SKIPPED) {
				return "left out";
			}
			if (this == Tolerance.RGB) {
				return "alpha left out";
			}
			if (this == Tolerance.BLEND) {
				return "alpha " + RenderApiCheck.C4_BLENDED_ALPHA + " in the blended rectangle, 255 elsewhere";
			}
			return "at most " + this.pixels + " px" + (this.delta < 0 ? "" : " by at most " + this.delta);
		}
	}

	private ApiCheckCompare() {
	}

	/**
	 * The alpha cell 4 must hold at a pixel of the window: the window is cleared to an alpha of 1 and the blended rectangle is
	 * drawn inside the scissor of the cell.
	 * @param x column of the window
	 * @param yFromBottom row of the window counted from the bottom, as the grid's rectangles
	 * @return the alpha, 0 to 255
	 */
	private static int blendedAlpha(final int x, final int yFromBottom) {
		final PixelRect scissor = RenderApiCheck.Scene.C4_SCISSOR;
		final boolean inside = x >= scissor.x() && x < scissor.x() + scissor.width() && yFromBottom >= scissor.y()
				&& yFromBottom < scissor.y() + scissor.height();
		return inside ? RenderApiCheck.C4_BLENDED_ALPHA : 255;
	}

	public static void main(final String[] args) throws IOException {
		if (args.length < 2) {
			System.out.println("usage: ApiCheckCompare reference.rgba picture.rgba [cell | cell:pixels | cell:pixels:delta | cell:rgb | cell:blend]...");
			System.exit(2);
		}
		final byte[] reference = Files.readAllBytes(Path.of(args[0]));
		final byte[] actual = Files.readAllBytes(Path.of(args[1]));
		final Map<Integer, Tolerance> rules = new HashMap<>();
		for (int i = 2; i < args.length; i++) {
			rules.put(Integer.parseInt(args[i].split(":")[0]), Tolerance.parse(args[i]));
		}
		final int size = RenderApiCheck.WIDTH * RenderApiCheck.HEIGHT * 4;
		if (reference.length != size || actual.length != size) {
			System.out.println("FAIL the pictures are " + reference.length + " and " + actual.length + " bytes, " + size + " expected");
			System.exit(1);
		}
		final int rows = RenderApiCheck.HEIGHT / RenderApiCheck.CELL;
		final int[] differ = new int[RenderApiCheck.COLUMNS * rows];
		final int[] largest = new int[differ.length];
		final int[] alphaWrong = new int[differ.length];
		for (int y = 0; y < RenderApiCheck.HEIGHT; y++) {
			for (int x = 0; x < RenderApiCheck.WIDTH; x++) {
				// the cells are numbered from the bottom row, the rows of the picture from the top
				final int cell = (rows - 1 - y / RenderApiCheck.CELL) * RenderApiCheck.COLUMNS + x / RenderApiCheck.CELL;
				final int channels = rules.getOrDefault(cell, Tolerance.EXACT).channels();
				final int at = (y * RenderApiCheck.WIDTH + x) * 4;
				int delta = 0;
				for (int c = 0; c < channels; c++) {
					delta = Math.max(delta, Math.abs((reference[at + c] & 0xFF) - (actual[at + c] & 0xFF)));
				}
				if (delta > 0) {
					differ[cell]++;
					largest[cell] = Math.max(largest[cell], delta);
				}
				if (rules.get(cell) == Tolerance.BLEND && (actual[at + 3] & 0xFF) != ApiCheckCompare.blendedAlpha(x, RenderApiCheck.HEIGHT - 1 - y)) {
					alphaWrong[cell]++;
				}
			}
		}
		int failed = 0;
		int total = 0;
		for (int cell = 0; cell < differ.length; cell++) {
			final Tolerance rule = rules.getOrDefault(cell, Tolerance.EXACT);
			final boolean skip = rule == Tolerance.SKIPPED;
			final boolean kept = skip || differ[cell] <= rule.pixels() && (rule.delta() < 0 || largest[cell] <= rule.delta()) && alphaWrong[cell] == 0;
			System.out.println("cell " + cell + ": " + differ[cell] + " px differ" + (differ[cell] > 0 ? ", by at most " + largest[cell] : "")
					+ (rule == Tolerance.BLEND ? ", " + alphaWrong[cell] + " px with a wrong alpha" : "")
					+ (rule == Tolerance.EXACT ? "" : " (" + rule.describe() + ")") + (kept ? "" : " FAIL"));
			if (!skip) {
				total += differ[cell];
			}
			if (!kept) {
				failed++;
			}
		}
		System.out.println((failed == 0 ? "PASS " : "FAIL ") + total + " px differ outside the cells left out, " + failed + " cells past their tolerance ("
				+ args[1] + " against " + args[0] + ")");
		System.exit(failed == 0 ? 0 : 1);
	}
}
