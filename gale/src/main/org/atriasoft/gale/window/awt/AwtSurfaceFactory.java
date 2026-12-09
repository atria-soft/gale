package org.atriasoft.gale.window.awt;

import java.util.ServiceLoader;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.SurfaceListener;

/**
 * Makes the surface of a render backend for the AWT window (RENDER_API.md section 6): the canvas depends on the graphic API
 * (an {@code AWTGLCanvas} for OpenGL, an {@code AWTVKCanvas} for Vulkan later), so the render backend provides it as a service
 * ({@code META-INF/services/org.atriasoft.gale.window.awt.AwtSurfaceFactory}) and the window asks for the one of its API,
 * without depending on the backend.
 */
public interface AwtSurfaceFactory {
	/**
	 * The graphic API of the surfaces it makes.
	 * @return the API
	 */
	RenderApi api();

	/**
	 * A new surface, not shown yet. Called on the thread that opens the window.
	 * @param listener called back on the GUI thread when the surface gets a context and when it draws a frame
	 * @return the surface
	 */
	AwtSurface create(final SurfaceListener listener);

	/**
	 * The factory of an API among those declared.
	 * @param api the graphic API
	 * @return the factory, null when no render backend gives an AWT surface for it
	 */
	static AwtSurfaceFactory find(final RenderApi api) {
		for (final AwtSurfaceFactory factory : ServiceLoader.load(AwtSurfaceFactory.class, AwtSurfaceFactory.class.getClassLoader())) {
			if (factory.api() == api) {
				return factory;
			}
		}
		return null;
	}
}
