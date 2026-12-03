package org.atriasoft.gale.test.apicheck;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Not a unit test: compares two raw RGBA pictures of the grid of the render API check ({@code api.rgba},
 * {@code api-mode.rgba}), cell by cell, and prints the pixels that differ in each. Arguments: the reference, the picture to
 * check, then the cells to leave out (numbers, e.g. {@code 7}: the draw of the facade). Exits with 0 when no pixel of a
 * checked cell differs, 1 otherwise (or when a file has not the size of the grid).
 */
public final class ApiCheckCompare {
	private ApiCheckCompare() {
	}

	public static void main(final String[] args) throws IOException {
		if (args.length < 2) {
			System.out.println("usage: ApiCheckCompare reference.rgba picture.rgba [cell to skip]...");
			System.exit(2);
		}
		final byte[] reference = Files.readAllBytes(Path.of(args[0]));
		final byte[] actual = Files.readAllBytes(Path.of(args[1]));
		final Set<Integer> skipped = new HashSet<>();
		for (int i = 2; i < args.length; i++) {
			skipped.add(Integer.parseInt(args[i]));
		}
		final int size = RenderApiCheck.WIDTH * RenderApiCheck.HEIGHT * 4;
		if (reference.length != size || actual.length != size) {
			System.out.println("FAIL the pictures are " + reference.length + " and " + actual.length + " bytes, " + size + " expected");
			System.exit(1);
		}
		final int rows = RenderApiCheck.HEIGHT / RenderApiCheck.CELL;
		final int[] differ = new int[RenderApiCheck.COLUMNS * rows];
		for (int y = 0; y < RenderApiCheck.HEIGHT; y++) {
			for (int x = 0; x < RenderApiCheck.WIDTH; x++) {
				final int at = (y * RenderApiCheck.WIDTH + x) * 4;
				if (reference[at] != actual[at] || reference[at + 1] != actual[at + 1] || reference[at + 2] != actual[at + 2]
						|| reference[at + 3] != actual[at + 3]) {
					// the cells are numbered from the bottom row, the rows of the picture from the top
					final int cellRow = rows - 1 - y / RenderApiCheck.CELL;
					differ[cellRow * RenderApiCheck.COLUMNS + x / RenderApiCheck.CELL]++;
				}
			}
		}
		int total = 0;
		for (int cell = 0; cell < differ.length; cell++) {
			final boolean skip = skipped.contains(cell);
			System.out.println("cell " + cell + ": " + differ[cell] + " px differ" + (skip ? " (left out)" : ""));
			if (!skip) {
				total += differ[cell];
			}
		}
		System.out.println((total == 0 ? "PASS " : "FAIL ") + total + " px differ outside the cells left out (" + args[1] + " against " + args[0] + ")");
		System.exit(total == 0 ? 0 : 1);
	}
}
