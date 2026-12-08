package org.atriasoft.gale.backend3d;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.function.Consumer;

import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;

/**
 * The capture of a frame moved to {@link org.atriasoft.gale.render.FrameCapture} (lot R4.6h): this class forwards to it until
 * the callers have changed their import, and goes with the facade.
 * @deprecated use {@link org.atriasoft.gale.render.FrameCapture}
 */
@Deprecated
public final class FrameCapture {

	private FrameCapture() {}

	/**
	 * Capture the next frame drawn into a PNG file.
	 * @param file the PNG file to write
	 */
	public static void request(final Path file) {
		org.atriasoft.gale.render.FrameCapture.request(file);
	}

	/**
	 * Hand the next frame drawn to a consumer.
	 * @param consumer receives the frame, top-down ARGB
	 */
	public static void request(final Consumer<BufferedImage> consumer) {
		org.atriasoft.gale.render.FrameCapture.request(consumer);
	}

	/**
	 * Whether a capture waits for the next frame.
	 * @return true when a request is pending
	 */
	public static boolean isPending() {
		return org.atriasoft.gale.render.FrameCapture.isPending();
	}

	/**
	 * Serve the pending requests with the frame being displayed, read through the facade (no device).
	 * @param width width of the window in pixels
	 * @param height height of the window in pixels
	 */
	public static void processPending(final int width, final int height) {
		if (width <= 0 || height <= 0) {
			return;
		}
		org.atriasoft.gale.render.FrameCapture.processPending(() -> OpenGL.readPixels(0, 0, width, height));
	}

	/**
	 * Serve the pending requests with the window of {@code frame}.
	 * @param frame the frame being drawn
	 */
	public static void processPending(final Frame frame) {
		org.atriasoft.gale.render.FrameCapture.processPending(frame);
	}

	/**
	 * Convert what {@code glReadPixels(GL_RGBA, GL_UNSIGNED_BYTE)} returns (rows from the bottom of the window to
	 * the top, bytes R, G, B, A) into an image: rows flipped to top-down, packed as ARGB.
	 * @param rgba the pixels, {@code width * height * 4} bytes
	 * @param width width in pixels
	 * @param height height in pixels
	 * @return the image, {@link BufferedImage#TYPE_INT_ARGB}
	 */
	public static BufferedImage toImage(final byte[] rgba, final int width, final int height) {
		if (rgba.length != width * height * 4) {
			throw new IllegalArgumentException("Expected " + width * height * 4 + " bytes for " + width + "x" + height + ", got " + rgba.length);
		}
		final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		final int[] argb = new int[width];
		for (int row = 0; row < height; row++) {
			final int source = (height - 1 - row) * width * 4;
			for (int column = 0; column < width; column++) {
				final int at = source + column * 4;
				argb[column] = (rgba[at + 3] & 0xFF) << 24 | (rgba[at] & 0xFF) << 16 | (rgba[at + 1] & 0xFF) << 8 | rgba[at + 2] & 0xFF;
			}
			image.setRGB(0, row, width, 1, argb, 0, width);
		}
		return image;
	}

	/**
	 * Convert what {@link Frame#captureWindow} gives into an image.
	 * @param pixels the window, RGBA8
	 * @return the image, {@link BufferedImage#TYPE_INT_ARGB}
	 */
	public static BufferedImage toImage(final PixelData pixels) {
		return org.atriasoft.gale.render.FrameCapture.toImage(pixels);
	}
}
