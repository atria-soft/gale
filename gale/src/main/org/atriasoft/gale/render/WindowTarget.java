package org.atriasoft.gale.render;

/** The window of the frame: colour and depth views, size, samples (4 by default, {@code -Dgale.gl.samples} of the SDL window). */
public interface WindowTarget {
	/**
	 * The colour of the window.
	 * @return a view (multisample when samples() is above 1)
	 */
	TextureView color();

	/**
	 * The depth of the window.
	 * @return a view
	 */
	TextureView depth();

	/**
	 * Width in pixels.
	 * @return the width
	 */
	int width();

	/**
	 * Height in pixels.
	 * @return the height
	 */
	int height();

	/**
	 * Samples of the window attachments.
	 * @return 1 or more
	 */
	int samples();
}
