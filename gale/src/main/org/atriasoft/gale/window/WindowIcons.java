package org.atriasoft.gale.window;

import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.ServiceConfigurationError;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.atriasoft.etk.Uri;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The images of a window icon: one file (SVG or raster) rendered at the sizes a window manager asks for, from the small icon
 * of a title bar to the large one of an application switcher. An SVG is drawn at each size (sharp); a raster is scaled down
 * from its own size, never up (a 64 px picture gives 16, 32, 48 and 64). The icon should be square: a picture that is not is
 * centered in a transparent square.
 */
public final class WindowIcons {
	private static final Logger LOGGER = LoggerFactory.getLogger(WindowIcons.class);
	/** The sizes of the images given to the window, in pixels, smallest first. */
	public static final List<Integer> SIZES = List.of(16, 32, 48, 64, 128, 256);

	/**
	 * Render the icon file at every size.
	 * @param source the SVG or raster file
	 * @return the images, smallest first; empty (and one log line) when the file can not be read
	 */
	public static List<BufferedImage> load(final Uri source) {
		if (source == null) {
			return List.of();
		}
		return WindowIcons.guarded(source, () -> WindowIcons.read(source));
	}

	/** What renders the images of an icon. */
	interface Renderer {
		List<BufferedImage> render() throws IOException;
	}

	/**
	 * Run a renderer so that no failure of it escapes.
	 * @param source the icon, for the log line
	 * @param renderer what makes the images
	 * @return its images, empty (and one log line) when it fails
	 */
	static List<BufferedImage> guarded(final Uri source, final Renderer renderer) {
		try {
			return renderer.render();
		} catch (final IOException | RuntimeException | LinkageError | ServiceConfigurationError | StackOverflowError ex) {
			// an icon is never worth a failed start: batik can fail to link (a class missing or in conflict), or overflow the
			// stack on a deep drawing; the other errors (out of memory) are not caught
			LOGGER.warn("Window icon {} can not be loaded: {}", source, ex.toString());
			return List.of();
		}
	}

	private static List<BufferedImage> read(final Uri source) throws IOException {
		if (WindowIcons.isSvg(source.get())) {
			return WindowIcons.renderSvg(source);
		}
		try (InputStream in = Uri.getStream(source)) {
			final BufferedImage image = ImageIO.read(in);
			if (image == null) {
				LOGGER.warn("Window icon {} is not an image ImageIO reads: no icon", source);
				return List.of();
			}
			return WindowIcons.scaled(image);
		}
	}

	/**
	 * Whether a file name is an SVG.
	 * @param name the file name or path
	 * @return true for an {@code .svg} suffix, whatever the case
	 */
	public static boolean isSvg(final String name) {
		return name != null && name.toLowerCase().endsWith(".svg");
	}

	/**
	 * The sizes made from a raster of a given size: those the raster reaches, or its own size when it is smaller than the
	 * smallest.
	 * @param width width of the raster
	 * @param height height of the raster
	 * @return the sizes, smallest first, never empty for a positive size
	 */
	public static List<Integer> sizesFor(final int width, final int height) {
		final int largest = Math.max(width, height);
		final List<Integer> sizes = new ArrayList<>();
		for (final int size : WindowIcons.SIZES) {
			if (size <= largest) {
				sizes.add(size);
			}
		}
		if (sizes.isEmpty() && largest > 0) {
			sizes.add(largest);
		}
		return sizes;
	}

	/**
	 * A raster scaled to each size it reaches.
	 * @param image the raster
	 * @return one square image per size, smallest first
	 */
	public static List<BufferedImage> scaled(final BufferedImage image) {
		final List<BufferedImage> result = new ArrayList<>();
		for (final int size : WindowIcons.sizesFor(image.getWidth(), image.getHeight())) {
			result.add(WindowIcons.fit(image, size));
		}
		return result;
	}

	private static BufferedImage fit(final BufferedImage image, final int size) {
		// halving first keeps the detail of a large picture reduced a lot
		BufferedImage current = image;
		while (Math.max(current.getWidth(), current.getHeight()) >= 2 * size) {
			current = WindowIcons.halve(current);
		}
		final double ratio = (double) size / Math.max(current.getWidth(), current.getHeight());
		final int width = Math.max(1, (int) Math.round(current.getWidth() * ratio));
		final int height = Math.max(1, (int) Math.round(current.getHeight() * ratio));
		return WindowIcons.drawCentered(current, width, height, size);
	}

	private static BufferedImage halve(final BufferedImage image) {
		final int width = Math.max(1, image.getWidth() / 2);
		final int height = Math.max(1, image.getHeight() / 2);
		final BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		final Graphics2D graphics = result.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.drawImage(image, 0, 0, width, height, null);
		} finally {
			graphics.dispose();
		}
		return result;
	}

	private static BufferedImage drawCentered(final BufferedImage image, final int width, final int height, final int size) {
		final BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		final Graphics2D graphics = result.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			graphics.drawImage(image, (size - width) / 2, (size - height) / 2, width, height, null);
		} finally {
			graphics.dispose();
		}
		return result;
	}

	private static List<BufferedImage> renderSvg(final Uri source) throws IOException {
		final Iterator<ImageReader> readers = ImageIO.getImageReadersBySuffix("svg");
		if (!readers.hasNext()) {
			LOGGER.warn("Window icon {}: no ImageReader for SVG (imageio-batik is not on the class path): no icon", source);
			return List.of();
		}
		final ImageReader reader = readers.next();
		final List<BufferedImage> result = new ArrayList<>();
		try {
			for (final int size : WindowIcons.SIZES) {
				// the reader consumes its input: one stream per size
				try (InputStream in = Uri.getStream(source); ImageInputStream stream = ImageIO.createImageInputStream(in)) {
					reader.setInput(stream);
					final ImageReadParam param = reader.getDefaultReadParam();
					param.setSourceRenderSize(new Dimension(size, size));
					result.add(reader.read(0, param));
				}
			}
		} finally {
			reader.dispose();
		}
		return result;
	}

	private WindowIcons() {}
}
