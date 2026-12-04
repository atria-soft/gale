package org.atriasoft.gale.window.sdl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/**
 * The SDL3 window ({@code -Dgale.window=sdl}, lot R6.7): it shows Vulkan only, and is its default window when SDL3 can be
 * loaded ({@link #defaultFor}, which loads it: never asked for OpenGL or the null backend, so a GL application does not load
 * SDL). Without SDL3 a Vulkan application without {@code -Dgale.window} has no default window: the choice skips Vulkan and
 * says why (RUNTIME.md, "Choice and fallback"). Its priority is above the headless window, which shows Vulkan on request only.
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

	/** Vulkan only, when the library of SDL3 can be loaded (it is loaded by this call). */
	@Override
	public boolean defaultFor(final RenderApi api) {
		return api == RenderApi.VULKAN && Sdl.unavailable() == null;
	}

	@Override
	public WindowBackend create() {
		return new SdlWindow();
	}
}
