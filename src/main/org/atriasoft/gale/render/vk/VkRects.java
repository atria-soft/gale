package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.PixelRect;

/**
 * The rectangles of a pass in Vulkan's terms (RENDER_VULKAN.md section 6, "Y"; RENDER_API.md section 7). The API gives them as
 * OpenGL does, in pixels from the bottom-left corner. The window is drawn upside down so that its memory is top-down (a
 * swapchain's): its viewport has a negative height ({@code y = H - y}, {@code height = -h}), which keeps the image and the
 * winding of OpenGL; its scissor and its cleared rectangles are moved to the rows of memory ({@code y' = H - y - h}). An
 * off-screen target keeps the memory of OpenGL (row 0 at the bottom): nothing is converted. A scissor or a cleared rectangle
 * is also kept inside the area of the pass, which Vulkan requires (nothing may be drawn outside the render area). Pure.
 */
final class VkRects {
	/**
	 * A VkViewport, its depth range [0, 1].
	 * @param x left edge
	 * @param y the edge where the normalized y is -1 (the bottom of the image in the API)
	 * @param width width
	 * @param height height, negative in the window
	 */
	record Viewport(float x, float y, float width, float height) {
	}

	/**
	 * A VkRect2D: offset and extent in the rows of memory.
	 * @param x left edge, at least 0
	 * @param y first row in memory, at least 0
	 * @param width width, 0 when nothing is left
	 * @param height height, 0 when nothing is left
	 */
	record Rect(int x, int y, int width, int height) {
		/**
		 * Whether nothing is left.
		 * @return true for an empty rectangle
		 */
		boolean isEmpty() {
			return this.width == 0 || this.height == 0;
		}
	}

	private VkRects() {
	}

	/**
	 * The viewport of a rectangle of the API.
	 * @param rect the rectangle, bottom-left origin, not empty
	 * @param targetHeight the height of the attachments
	 * @param window whether the pass draws into the window (flipped)
	 * @return the viewport
	 */
	static Viewport viewport(final PixelRect rect, final int targetHeight, final boolean window) {
		if (window) {
			return new Viewport(rect.x(), targetHeight - rect.y(), rect.width(), -rect.height());
		}
		return new Viewport(rect.x(), rect.y(), rect.width(), rect.height());
	}

	/**
	 * A scissor or a cleared rectangle: the part of a rectangle of the API inside the area of the pass, in the rows of memory.
	 * @param rect the rectangle, bottom-left origin, its size not negative
	 * @param area the area of the pass, bottom-left origin
	 * @param targetHeight the height of the attachments
	 * @param window whether the pass draws into the window (top-down memory)
	 * @return the rectangle; empty (at the corner of the area) when nothing of it is in the area
	 */
	static Rect inArea(final PixelRect rect, final PixelRect area, final int targetHeight, final boolean window) {
		final int x0 = Math.max(rect.x(), area.x());
		final int y0 = Math.max(rect.y(), area.y());
		final int x1 = Math.min(rect.x() + rect.width(), area.x() + area.width());
		final int y1 = Math.min(rect.y() + rect.height(), area.y() + area.height());
		if (x1 <= x0 || y1 <= y0) {
			return new Rect(area.x(), VkReadbacks.memoryY(new PixelRect(area.x(), area.y(), 0, 0), targetHeight, window), 0, 0);
		}
		final PixelRect kept = new PixelRect(x0, y0, x1 - x0, y1 - y0);
		return new Rect(x0, VkReadbacks.memoryY(kept, targetHeight, window), kept.width(), kept.height());
	}
}
