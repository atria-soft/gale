package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.PixelRect;

/**
 * The CPU side of the readbacks of the Vulkan device (RENDER_VULKAN.md section 6, "Y"): where a rectangle of the API
 * (bottom-left origin, the convention of GL) is in the memory of an image, and the rows put top-down. The window is drawn
 * upside down by a negative viewport, so its memory is already top-down; an off-screen image keeps the memory of GL, its rows
 * from the bottom. Pure.
 */
final class VkReadbacks {
	private VkReadbacks() {
	}

	/**
	 * The first row of a rectangle in the memory of an image.
	 * @param rect the rectangle, bottom-left origin
	 * @param imageHeight height of the image (of the level read)
	 * @param window whether the image is one of the window (top-down memory)
	 * @return the row of its top edge for the window, of its bottom edge otherwise
	 */
	static int memoryY(final PixelRect rect, final int imageHeight, final boolean window) {
		return window ? imageHeight - rect.y() - rect.height() : rect.y();
	}

	/**
	 * Put the rows of a readback of an off-screen image top-down (the window's are already).
	 * @param bytes the rows as copied, the bottom one first
	 * @param rowBytes bytes of one row
	 * @param rows number of rows
	 * @return a new array, the top row first
	 */
	static byte[] flipRows(final byte[] bytes, final int rowBytes, final int rows) {
		if ((long) rowBytes * rows != bytes.length) {
			throw new IllegalArgumentException(rows + " rows of " + rowBytes + " bytes in " + bytes.length + " bytes");
		}
		final byte[] flipped = new byte[bytes.length];
		for (int row = 0; row < rows; row++) {
			System.arraycopy(bytes, row * rowBytes, flipped, (rows - 1 - row) * rowBytes, rowBytes);
		}
		return flipped;
	}

	/**
	 * Swap the blue and red bytes of BGRA8 pixels in place: the window is BGRA8 (the format of a swapchain), a capture is RGBA8.
	 * @param bytes the pixels, 4 bytes each
	 * @return the same array
	 */
	static byte[] bgraToRgba(final byte[] bytes) {
		if (bytes.length % 4 != 0) {
			throw new IllegalArgumentException(bytes.length + " bytes are not 4-byte pixels");
		}
		for (int i = 0; i < bytes.length; i += 4) {
			final byte blue = bytes[i];
			bytes[i] = bytes[i + 2];
			bytes[i + 2] = blue;
		}
		return bytes;
	}
}
