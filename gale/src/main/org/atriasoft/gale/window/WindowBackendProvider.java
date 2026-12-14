package org.atriasoft.gale.window;

import org.atriasoft.gale.render.RenderApi;

/**
 * A window system (RENDER_API.md section 6), found by {@link java.util.ServiceLoader} (declared in
 * {@code META-INF/services/org.atriasoft.gale.window.WindowBackendProvider}) and chosen by {@code -Dgale.window=NAME}.
 * Without the property the window of the highest priority that is a default for the API of the render backend is chosen
 * ({@link #defaultFor}): SDL3 for Vulkan and OpenGL (since lot S5.4; the AWT window was removed by lot S5.6), headless for the null backend. A window may
 * show an API without being its default: the headless window shows Vulkan off screen, on request only.
 */
public interface WindowBackendProvider {
	/**
	 * The name given to {@code -Dgale.window}.
	 * @return the name, lower case ({@code sdl}, {@code headless})
	 */
	String name();

	/**
	 * The order of the default choice: the highest that shows the API wins.
	 * @return the priority
	 */
	int priority();

	/**
	 * Whether the window can open a surface for a graphic API.
	 * @param api the API of the render backend
	 * @return true when it can
	 */
	boolean supports(final RenderApi api);

	/**
	 * Whether the window may be chosen for an API without {@code -Dgale.window} (RENDER_VULKAN.md section 2): by default, when it
	 * shows the API at all.
	 * @param api the API of the render backend
	 * @return true when it is a default window for it
	 */
	default boolean defaultFor(final RenderApi api) {
		return supports(api);
	}

	/**
	 * Why the window cannot open on this machine for an API (a cheap probe, made before the window opens, so that a machine
	 * without display falls back to another backend instead of failing at the opening). The choice shows the reason when it skips
	 * the backend because no window is a default for it. By default nothing is known to be missing.
	 * @param api the API of the render backend
	 * @return the reason, null when the window can open (or does not concern this API)
	 */
	default String unavailable(final RenderApi api) {
		return null;
	}

	/**
	 * A new window, not open yet.
	 * @return the window
	 */
	WindowBackend create();
}
