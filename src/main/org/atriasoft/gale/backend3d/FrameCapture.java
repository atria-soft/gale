package org.atriasoft.gale.backend3d;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.imageio.ImageIO;

import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.TextureFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Capture of a rendered frame, for the reference images of the renderer.
 * <p>
 * An application asks from any thread ({@link #request(Path)} or {@link #request(Consumer)}); the render loop of
 * gale serves it on the GL thread at the end of a frame, once what the application draws is flushed and before the
 * buffers are swapped: through the frame of the render device ({@link #processPending(Frame)}, read when the frame
 * closes), or through the facade without a device ({@link #processPending(int, int)}). The next frame drawn is the
 * one captured. The request is served once (several requests of the same frame all get that frame); a frame that is
 * not drawn (nothing asked a redraw) serves nothing, the request waits for the next one.
 * <p>
 * The pure part, {@link #toImage(byte[], int, int)} and {@link #toImage(PixelData)}, is tested without any OpenGL
 * context.
 */
public final class FrameCapture {

	private static final Logger LOGGER = LoggerFactory.getLogger(FrameCapture.class);
	private static final ConcurrentLinkedQueue<Consumer<BufferedImage>> PENDING = new ConcurrentLinkedQueue<>();

	private FrameCapture() {}

	/**
	 * Capture the next frame drawn into a PNG file (the folder is created). A failure to write is logged.
	 * @param file the PNG file to write
	 */
	public static void request(final Path file) {
		request(image -> {
			try {
				final Path parent = file.toAbsolutePath().getParent();
				if (parent != null) {
					Files.createDirectories(parent);
				}
				ImageIO.write(image, "png", file.toFile());
				LOGGER.info("Frame captured: {} ({}x{})", file, image.getWidth(), image.getHeight());
			} catch (final IOException ex) {
				throw new UncheckedIOException("Cannot write the capture " + file, ex);
			}
		});
	}

	/**
	 * Hand the next frame drawn to a consumer, called on the GL thread (keep it short).
	 * @param consumer receives the frame, top-down ARGB
	 */
	public static void request(final Consumer<BufferedImage> consumer) {
		PENDING.add(consumer);
	}

	/**
	 * Whether a capture waits for the next frame.
	 * @return true when a request is pending
	 */
	public static boolean isPending() {
		return !PENDING.isEmpty();
	}

	/**
	 * Serve the pending requests with the frame being displayed. Called by the render loop of gale on the GL
	 * thread, with the context current, at the end of a frame; does nothing (and reads nothing) when no request
	 * waits.
	 * @param width width of the window in pixels
	 * @param height height of the window in pixels
	 */
	public static void processPending(final int width, final int height) {
		if (width <= 0 || height <= 0) {
			return;
		}
		processPending(() -> OpenGL.readPixels(0, 0, width, height));
	}

	/**
	 * Serve the pending requests with the window of {@code frame}, read when it closes: after every draw of the frame
	 * (the facade's included), before the buffers are swapped. Called by the render loop of gale on the render thread,
	 * the frame open; asks nothing (and reads nothing) when no request waits.
	 * @param frame the frame being drawn
	 */
	public static void processPending(final Frame frame) {
		if (PENDING.isEmpty()) {
			return;
		}
		frame.captureWindow(pixels -> processPending(() -> toImage(pixels)));
	}

	/**
	 * Serve the pending requests with the image {@code reader} gives: one reading for all of them, none (the reader
	 * is not called) when nothing waits. A consumer that fails is logged and does not stop the others.
	 * @param reader reads the frame being displayed
	 */
	static void processPending(final Supplier<BufferedImage> reader) {
		if (PENDING.isEmpty()) {
			return;
		}
		final BufferedImage image = reader.get();
		Consumer<BufferedImage> consumer = PENDING.poll();
		while (consumer != null) {
			try {
				consumer.accept(image);
			} catch (final RuntimeException ex) {
				LOGGER.error("A frame capture failed", ex);
			}
			consumer = PENDING.poll();
		}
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
		return toImage(rgba, width, height, true);
	}

	/**
	 * Convert what {@link Frame#captureWindow} gives (rows from the top of the window to the bottom, RGBA8) into an
	 * image, packed as ARGB.
	 * @param pixels the window, RGBA8
	 * @return the image, {@link BufferedImage#TYPE_INT_ARGB}
	 */
	public static BufferedImage toImage(final PixelData pixels) {
		if (pixels.format() != TextureFormat.RGBA8) {
			throw new IllegalArgumentException("Expected RGBA8 pixels, got " + pixels.format());
		}
		return toImage(pixels.data(), pixels.width(), pixels.height(), false);
	}

	private static BufferedImage toImage(final byte[] rgba, final int width, final int height, final boolean bottomUp) {
		if (rgba.length != width * height * 4) {
			throw new IllegalArgumentException("Expected " + width * height * 4 + " bytes for " + width + "x" + height
					+ ", got " + rgba.length);
		}
		final BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		final int[] argb = new int[width];
		for (int row = 0; row < height; row++) {
			final int source = (bottomUp ? height - 1 - row : row) * width * 4;
			for (int column = 0; column < width; column++) {
				final int at = source + column * 4;
				argb[column] = (rgba[at + 3] & 0xFF) << 24 | (rgba[at] & 0xFF) << 16 | (rgba[at + 1] & 0xFF) << 8
						| rgba[at + 2] & 0xFF;
			}
			image.setRGB(0, row, width, 1, argb, 0, width);
		}
		return image;
	}
}
