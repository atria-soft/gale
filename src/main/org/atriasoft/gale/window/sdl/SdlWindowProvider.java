package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/**
 * The SDL3 window ({@code -Dgale.window=sdl}, lot R6.7): it shows Vulkan only, and is its default window when SDL3 can be
 * loaded and can initialise its video ({@link #unavailable}, which loads it and initialises then quits the video once: never
 * asked for OpenGL or the null backend, so a GL application does not load SDL). Without SDL3, or without a display (an SSH
 * session), a Vulkan application without {@code -Dgale.window} has no default window: the choice skips Vulkan and says why
 * (RUNTIME.md, "Choice and fallback"). Its priority is above the headless window, which shows Vulkan on request only.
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
		return api == RenderApi.VULKAN;
	}

	/** Vulkan only, when SDL3 loads and its video initialises (see {@link #unavailable}). */
	@Override
	public boolean defaultFor(final RenderApi api) {
		return api == RenderApi.VULKAN && this.unavailable(api) == null;
	}

	/**
	 * The probe: the library loaded, then {@code SDL_Init(SDL_INIT_VIDEO)} and {@code SDL_QuitSubSystem} once (the answer is kept
	 * for the process), which tells a machine without display from one with. Never for another API than Vulkan.
	 */
	@Override
	public String unavailable(final RenderApi api) {
		return api == RenderApi.VULKAN ? Sdl.videoUnavailable() : null;
	}

	@Override
	public WindowBackend create() {
		return new SdlWindow();
	}
}
