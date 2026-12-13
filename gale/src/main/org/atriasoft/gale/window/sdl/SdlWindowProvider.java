package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/**
 * The SDL3 window ({@code -Dgale.window=sdl}, lot R6.7): it shows Vulkan, and OpenGL since lot S1.4 (a context made by SDL, doc/SDL_S1.md
 * section 2.9). It is the default window of both APIs when SDL3 can be loaded and can initialise its video ({@link #unavailable}, which
 * loads it and initialises then quits the video once: never asked for the null backend) since lot S5.4 (doc/SDL_S5.md: OpenGL was in AWT
 * before). Without SDL3, or without a display (an SSH session), an application without {@code -Dgale.window} has no default window: the
 * choice skips Vulkan and says why, OpenGL has none either and is refused with the same reasons (RUNTIME.md, "Choice and fallback"). Its
 * priority is above the headless window, which shows Vulkan on request only.
 */
public final class SdlWindowProvider implements WindowBackendProvider {
	/** Its priority: the highest of the windows that show Vulkan. */
	public static final int PRIORITY = 200;

	@Override
	public String name() {
		return SdlWindow.NAME;
	}

	@Override
	public int priority() {
		return SdlWindowProvider.PRIORITY;
	}

	@Override
	public boolean supports(final RenderApi api) {
		return api == RenderApi.VULKAN || api == RenderApi.OPENGL;
	}

	/** Vulkan and OpenGL (the latter since lot S5.4), when SDL3 loads and its video initialises (see {@link #unavailable}). */
	@Override
	public boolean defaultFor(final RenderApi api) {
		return this.supports(api) && this.unavailable(api) == null;
	}

	/**
	 * The probe: the library loaded, then {@code SDL_Init(SDL_INIT_VIDEO)} and {@code SDL_QuitSubSystem} once (the answer is kept
	 * for the process), which tells a machine without display from one with. Never for another API than Vulkan and OpenGL.
	 */
	@Override
	public String unavailable(final RenderApi api) {
		return api == RenderApi.VULKAN || api == RenderApi.OPENGL ? Sdl.videoUnavailable() : null;
	}

	@Override
	public WindowBackend create() {
		return new SdlWindow();
	}
}
