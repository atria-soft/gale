package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The reference the GL and Vulkan checks of the mip chains compare with. */
class MipReferenceTest {
	private static final int[] RED = { 255, 64, 0, 255 };
	private static final int[] BLUE = { 0, 192, 255, 0 };

	@Test
	void aCheckerboardOfCellsKeepsItsColoursUntilTheCellIsOneTexelThenIsTheMean() {
		final byte[] level0 = MipReference.checker(64, 64, 8, MipReferenceTest.RED, MipReferenceTest.BLUE);
		final List<float[]> levels = MipReference.levels(level0, 64, 64);
		assertEquals(7, levels.size(), "64 -> 1 is 7 levels");
		assertEquals(32 * 32 * 4, levels.get(1).length);
		for (int level = 0; level <= 3; level++) {
			assertTrue(MipReference.exact(levels.get(level)), "level " + level + ": cells of " + (8 >> level) + " texels, the means are the colours");
		}
		// level 3 is 8x8, one texel a cell: the first texel is RED, the second BLUE
		assertEquals(255f, levels.get(3)[0]);
		assertEquals(0f, levels.get(3)[4]);
		for (int level = 4; level < 7; level++) {
			final float[] mean = levels.get(level);
			assertFalse(MipReference.exact(mean), "level " + level + " averages two colours");
			assertEquals(127.5f, mean[0]);
			assertEquals(128f, mean[1]);
			assertEquals(127.5f, mean[2]);
			assertEquals(127.5f, mean[3]);
		}
		assertEquals(0.0, MipReference.allowed(levels.get(2)));
		assertEquals(MipReference.ROUNDING, MipReference.allowed(levels.get(5)));
	}

	@Test
	void aNonSquareChainEndsAtOneTexel() {
		final List<float[]> levels = MipReference.levels(MipReference.checker(32, 8, 4, MipReferenceTest.RED, MipReferenceTest.BLUE), 32, 8);
		assertEquals(6, levels.size());
		assertEquals(4, levels.get(5).length, "1x1");
	}

	@Test
	void anOddSizeIsRefusedAndTheReadbackIsComparedRowsFlipped() {
		assertThrows(IllegalArgumentException.class, () -> MipReference.levels(new byte[5 * 4 * 4], 5, 4));
		final byte[] level0 = MipReference.checker(2, 2, 1, MipReferenceTest.RED, MipReferenceTest.BLUE);
		final float[] expected = MipReference.levels(level0, 2, 2).get(0);
		final byte[] flipped = new byte[16];
		System.arraycopy(level0, 8, flipped, 0, 8);
		System.arraycopy(level0, 0, flipped, 8, 8);
		assertEquals(0.0, MipReference.maxDifference(flipped, 2, 2, expected));
		assertEquals(255.0, MipReference.maxDifference(level0, 2, 2, expected), "the same bytes top-down are not the texture");
	}
}
