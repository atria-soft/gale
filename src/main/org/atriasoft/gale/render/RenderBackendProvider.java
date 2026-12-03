package org.atriasoft.gale.render;

import org.atriasoft.gale.window.WindowBackend;

/**
 * A render backend (RENDER_API.md section 6), found by {@link java.util.ServiceLoader} (declared in
 * {@code META-INF/services/org.atriasoft.gale.render.RenderBackendProvider}) and chosen by {@code -Dgale.backend=NAME}: it
 * names the graphic API whose surface the window opens, then makes the device on that surface. Without the property the
 * backend of the highest priority that draws (not {@link RenderApi#NONE}) is chosen.
 */
public interface RenderBackendProvider {
	/**
	 * The name given to {@code -Dgale.backend}.
	 * @return the name, lower case ({@code gl}, {@code null})
	 */
	String name();

	/**
	 * The order of the default choice: the highest that draws wins.
	 * @return the priority
	 */
	int priority();

	/**
	 * The graphic API of the backend.
	 * @return the API whose surface the window must open
	 */
	RenderApi api();

	/**
	 * Make the device on the surface of the window: on the render thread, with the context of the surface current (OpenGL),
	 * each time the surface gets a new context (the old device is abandoned first).
	 * @param window the open window
	 * @return the device
	 * @throws RenderException when the surface cannot carry a device (an OpenGL context older than 4.5): the application stops
	 */
	RenderDevice create(final WindowBackend window);
}
