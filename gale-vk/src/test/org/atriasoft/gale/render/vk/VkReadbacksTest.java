package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.atriasoft.gale.render.PixelRect;
import org.junit.jupiter.api.Test;

/** Y of the readbacks (RENDER_VULKAN.md section 6): the window is top-down in memory, an off-screen image keeps GL's rows. */
class VkReadbacksTest {
	@Test
	void aRectangleOfTheWindowStartsAtTheRowOfItsTopEdge() {
		final PixelRect rect = new PixelRect(2, 1, 3, 2);
		assertEquals(5, VkReadbacks.memoryY(rect, 8, true), "8 - 1 - 2");
		assertEquals(1, VkReadbacks.memoryY(rect, 8, false));
	}

	@Test
	void theRowsOfAnOffScreenReadbackArePutTopDown() {
		final byte[] bottomUp = { 1, 2, 3, 4, 5, 6 };
		assertArrayEquals(new byte[] { 5, 6, 3, 4, 1, 2 }, VkReadbacks.flipRows(bottomUp, 2, 3));
		assertArrayEquals(new byte[] { 1, 2, 3, 4, 5, 6 }, bottomUp, "the copy is a new array");
		assertThrows(IllegalArgumentException.class, () -> VkReadbacks.flipRows(bottomUp, 4, 2));
	}

	@Test
	void bgraBecomesRgba() {
		final byte[] pixels = { 10, 20, 30, 40, 1, 2, 3, 4 };
		assertArrayEquals(new byte[] { 30, 20, 10, 40, 3, 2, 1, 4 }, VkReadbacks.bgraToRgba(pixels));
		assertThrows(IllegalArgumentException.class, () -> VkReadbacks.bgraToRgba(new byte[3]));
	}
}
