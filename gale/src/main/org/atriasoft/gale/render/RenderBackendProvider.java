package org.atriasoft.gale.render;

import org.atriasoft.gale.window.WindowBackend;

/**
 * A render backend (RENDER_API.md section 6), found by {@link java.util.ServiceLoader} (declared in
 * {@code META-INF/services/org.atriasoft.gale.render.RenderBackendProvider}) and chosen by {@code -Dgale.backend=NAME}: it
 * names the graphic API whose surface the window opens, then makes the device on that surface. Without the property the
 * backend of the highest priority that draws (not {@link RenderApi#NONE}) and that can run ({@link #unavailable()}) is
 * chosen; a backend asked for by name that cannot run is refused, never replaced.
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
	 * Why this backend cannot run on this machine, found before any window exists (RENDER_VULKAN.md section 2): no loader, no
	 * suitable device, a missing feature. A cheap probe (an instance made and destroyed), called by the choice of the
	 * backend ({@link org.atriasoft.gale.context.Backends}) on the main thread, once per start for the backends it looks at;
	 * it must not throw (an exception is taken as the reason) nor open a window.
	 * @return the reason, null when nothing is known against the backend (the default: a backend that needs no probe)
	 */
	default String unavailable() {
		return null;
	}

	/**
	 * Why this backend, that can run, should not be taken when the application did not ask for it by name (R6bis): the machine only
	 * has a software device for it (Vulkan on llvmpipe or lavapipe, the processor draws every frame) while another backend may do
	 * better (OpenGL). The default choice puts such a backend aside, announces it, and takes it only when no other backend can run;
	 * {@code -Dgale.backend=NAME} takes it whatever this says. Called only on the main thread, after {@link #unavailable()} said nothing,
	 * and it must not throw (an exception counts as nothing against the backend) nor open a window.
	 * @return the reason, null when nothing is known against taking it by default (the default)
	 */
	default String unsuitableByDefault() {
		return null;
	}

	/**
	 * Begin on other threads what the start of this backend needs and that depends on nothing (classes, links to the native
	 * functions), while the application does something else ({@link org.atriasoft.gale.Gale#prepare}). It opens no driver, does not
	 * wait and never throws; called again, it does nothing more. By default there is nothing.
	 */
	default void prepare() {
	}

	/**
	 * Make the device on the surface of the window: on the render thread, with the context of the surface current (OpenGL),
	 * each time the surface gets a new context (the old device is abandoned first).
	 * @param window the open window
	 * @return the device
	 * @throws RenderException when the surface cannot carry a device (an OpenGL context older than 4.5): the application stops
	 */
	RenderDevice create(final WindowBackend window);
}
