package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.PixelRect;
import org.junit.jupiter.api.Test;

/** Y of the passes (RENDER_VULKAN.md section 6, RENDER_API.md section 7): the window is flipped, an off-screen target is not. */
class VkRectsTest {
	private static final PixelRect WHOLE = new PixelRect(0, 0, 320, 128);

	@Test
	void theViewportOfTheWindowHasANegativeHeightFromTheBottomEdge() {
		final VkRects.Viewport viewport = VkRects.viewport(new PixelRect(64, 0, 64, 64), 128, true);
		assertEquals(new VkRects.Viewport(64, 128, 64, -64), viewport, "normalized y = -1 at row 128 - 0 of the top-down memory");
		assertEquals(new VkRects.Viewport(10, 98, 20, -30), VkRects.viewport(new PixelRect(10, 30, 20, 30), 128, true));
	}

	@Test
	void anOffScreenViewportIsTheOneOfOpenGl() {
		assertEquals(new VkRects.Viewport(10, 30, 20, 30), VkRects.viewport(new PixelRect(10, 30, 20, 30), 128, false));
	}

	@Test
	void aScissorOfTheWindowIsMovedToTheRowsOfMemory() {
		// cell 4 of apicheck: x 272, y 0, 32 x 64 in a window of 128 rows: the bottom half is rows 64..127 in memory
		assertEquals(new VkRects.Rect(272, 64, 32, 64), VkRects.inArea(new PixelRect(272, 0, 32, 64), VkRectsTest.WHOLE, 128, true));
		assertEquals(new VkRects.Rect(272, 0, 32, 64), VkRects.inArea(new PixelRect(272, 0, 32, 64), VkRectsTest.WHOLE, 128, false));
	}

	@Test
	void aRectangleIsKeptInsideTheAreaOfThePass() {
		final PixelRect area = new PixelRect(16, 16, 32, 32);
		assertEquals(new VkRects.Rect(16, 16, 16, 24), VkRects.inArea(new PixelRect(0, 8, 32, 32), area, 64, false));
		// the same in the window: kept rows 16..40 from the bottom are rows 24..48 in memory
		assertEquals(new VkRects.Rect(16, 24, 16, 24), VkRects.inArea(new PixelRect(0, 8, 32, 32), area, 64, true));
	}

	@Test
	void aRectangleOutsideTheAreaIsEmpty() {
		final VkRects.Rect outside = VkRects.inArea(new PixelRect(100, 100, 8, 8), new PixelRect(0, 0, 64, 64), 64, true);
		assertTrue(outside.isEmpty());
		assertEquals(0, outside.x());
		assertEquals(64, outside.y(), "at the bottom-left corner of the area, in the rows of memory");
		assertTrue(VkRects.inArea(new PixelRect(4, 4, 0, 8), new PixelRect(0, 0, 64, 64), 64, false).isEmpty(), "an empty scissor stays empty");
	}
}
