package org.atriasoft.gale.window.headless;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/**
 * The headless window ({@code -Dgale.window=headless}): the default window of the null backend; it also shows Vulkan, off screen
 * (RENDER_VULKAN.md section 7), but only on request: a Vulkan application without {@code -Dgale.window} wants a real window.
 */
public final class HeadlessWindowProvider implements WindowBackendProvider {
	/** Its name. */
	public static final String NAME = "headless";

	@Override
	public String name() {
		return HeadlessWindowProvider.NAME;
	}

	@Override
	public int priority() {
		return 0;
	}

	@Override
	public boolean supports(final RenderApi api) {
		return api == RenderApi.NONE || api == RenderApi.VULKAN;
	}

	@Override
	public boolean defaultFor(final RenderApi api) {
		return api == RenderApi.NONE;
	}

	@Override
	public WindowBackend create() {
		return new HeadlessWindow();
	}
}
