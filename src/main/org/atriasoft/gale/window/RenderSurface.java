package org.atriasoft.gale.window;

import org.atriasoft.gale.render.RenderApi;

/**
 * What a render backend draws into, opened by the window for one graphic API: an OpenGL canvas (its context), later a Vulkan
 * surface, nothing for the null backend.
 */
public interface RenderSurface {
	/**
	 * The graphic API of the surface.
	 * @return the API
	 */
	RenderApi api();

	/**
	 * Whether the surface can still draw (an AWT canvas removed from its window cannot).
	 * @return true while valid
	 */
	boolean isValid();

	/**
	 * Run work with the context of the surface current on the calling thread (OpenGL), or simply run it (no context).
	 * @param work the work
	 */
	void runWithContext(final Runnable work);
}
