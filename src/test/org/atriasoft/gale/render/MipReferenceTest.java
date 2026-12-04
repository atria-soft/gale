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
		assertEquals(0.0, MipReference.tolerance(levels.get(2)[0]));
		assertEquals(MipReference.ROUNDING, MipReference.tolerance(levels.get(5)[0]));
	}

	@Test
	void theToleranceIsThatOfEachValueNotOfTheWholeLevel() {
		// 2 x 2 texels: the red channel is 255, 255, 255, 255 (mean 255, exact) and the green 0, 255, 0, 0 (mean 63.75)
		final byte[] level0 = new byte[2 * 2 * 4];
		for (int i = 0; i < 4; i++) {
			level0[i * 4] = (byte) 255;
			level0[i * 4 + 3] = (byte) 255;
		}
		level0[1 * 4 + 1] = (byte) 255;
		final float[] mean = MipReference.levels(level0, 2, 2).get(1);
		assertFalse(MipReference.exact(mean), "one channel has a fraction");
		assertEquals(255f, mean[0]);
		assertEquals(63.75f, mean[1]);
		assertEquals(0.0, MipReference.tolerance(mean[0]));
		assertEquals(MipReference.ROUNDING, MipReference.tolerance(mean[1]));
		assertTrue(MipReference.maxExcess(new byte[] { (byte) 255, 64, 0, (byte) 255 }, 1, 1, mean) <= 0, "green 64 is a unit from 63.75: allowed");
		assertTrue(MipReference.maxExcess(new byte[] { (byte) 255, 63, 0, (byte) 255 }, 1, 1, mean) <= 0, "green 63 is 0.75 away: allowed");
		assertTrue(MipReference.maxExcess(new byte[] { (byte) 254, 64, 0, (byte) 255 }, 1, 1, mean) > 0, "red is exact: 254 is one unit away, not allowed, "
				+ "whatever the tolerance of the green");
		assertTrue(MipReference.maxExcess(new byte[] { (byte) 255, 66, 0, (byte) 255 }, 1, 1, mean) > 0, "green 66 is 2.25 away: not allowed");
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

	@Test
	void theSrgbFunctionsAreEachOthersInverseAndTheBytesDecodeToTheKnownValues() {
		assertEquals(0.0, MipReference.srgbToLinear(0));
		assertEquals(1.0, MipReference.srgbToLinear(255), 1e-12);
		assertEquals(0.21586, MipReference.srgbToLinear(128), 1e-5, "128 of 255 is 21.6 % of the light");
		assertEquals(187.5, MipReference.linearToSrgb(0.5), 0.1, "half the light is 188 of 255");
		for (int value = 0; value < 256; value++) {
			assertEquals(value, MipReference.linearToSrgb(MipReference.srgbToLinear(value)), 1e-9, "the round trip of " + value);
		}
	}

	@Test
	void anSrgbLevelIsTheMeanInLinearLightAndTheAlphaTheMeanOfTheBytes() {
		final byte[] level0 = MipReference.checker(2, 2, 1, MipReferenceTest.RED, MipReferenceTest.BLUE);
		final float[] mean = MipReference.levelsSrgb(level0, 2, 2).get(1);
		assertEquals(187.5f, mean[0], 0.1f, "255 and 0 in linear light");
		assertEquals(127.5f, mean[3], 0f, "the alpha is not encoded: 255 and 0");
		assertEquals(MipReference.linearToSrgb((MipReference.srgbToLinear(64) + MipReference.srgbToLinear(192)) / 2), mean[1], 1e-4);
		final float[] decoded = MipReference.decoded(level0);
		assertEquals(1.0f, decoded[0] / 255f, 1e-6f);
		assertEquals(0f, decoded[4]);
		assertEquals(255f, decoded[3], "the alpha stays");
		assertEquals(0f, decoded[7]);
		final float[] encoded = MipReference.encoded(new byte[] { 17, 0, (byte) 255, 99 });
		assertEquals(73.02f, encoded[0], 0.01f);
		assertEquals(99f, encoded[3]);
	}
}
