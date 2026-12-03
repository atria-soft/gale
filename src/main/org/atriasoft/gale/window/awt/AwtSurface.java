package org.atriasoft.gale.window.awt;

import java.awt.Component;

import org.atriasoft.gale.window.RenderSurface;

/**
 * The surface of a render backend in the AWT window: a component (an OpenGL canvas) the window lays out and listens to.
 */
public interface AwtSurface extends RenderSurface {
	/**
	 * The component that shows the frames, the one that gets the input events.
	 * @return the component
	 */
	Component component();

	/**
	 * Draw one frame now, on the GUI thread: its context is made current (made the first time, which calls
	 * {@link org.atriasoft.gale.window.SurfaceListener#surfaceCreated()}), the listener draws, the frame is presented when it
	 * drew.
	 */
	void render();
}
