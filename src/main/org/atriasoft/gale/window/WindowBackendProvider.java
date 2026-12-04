package org.atriasoft.gale.window;

import org.atriasoft.gale.render.RenderApi;

/**
 * A window system (RENDER_API.md section 6), found by {@link java.util.ServiceLoader} (declared in
 * {@code META-INF/services/org.atriasoft.gale.window.WindowBackendProvider}) and chosen by {@code -Dgale.window=NAME}.
 * Without the property the window of the highest priority that is a default for the API of the render backend is chosen
 * ({@link #defaultFor}): AWT for OpenGL, headless for the null backend (AWT has no surface without a graphic API). A window may
 * show an API without being its default: the headless window shows Vulkan off screen, on request only.
 */
public interface WindowBackendProvider {
	/**
	 * The name given to {@code -Dgale.window}.
	 * @return the name, lower case ({@code awt}, {@code headless})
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
	 * A new window, not open yet.
	 * @return the window
	 */
	WindowBackend create();
}
