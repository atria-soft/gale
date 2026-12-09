package org.atriasoft.gale.window;

/**
 * What a surface made by a render backend calls back into its window, on the render thread with its context current.
 */
public interface SurfaceListener {
	/** The surface has a new context: the device is made on it ({@link FrameDriver#surfaceCreated()}). */
	void surfaceCreated();

	/**
	 * Draw one frame.
	 * @return true when something was drawn: the surface presents it (swaps)
	 */
	boolean drawFrame();
}
