package org.atriasoft.gale.window.awt;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/**
 * The AWT window ({@code -Dgale.window=awt}): it shows every API a render backend gives a canvas for. It is never a default window
 * since lot S5.4 (doc/SDL_S5.md: the SDL3 window is the one of every API): it opens when it is asked for by name, until lot S5.6
 * removes it.
 */
public final class AwtWindowProvider implements WindowBackendProvider {
	/** Its name. */
	public static final String NAME = "awt";

	@Override
	public String name() {
		return AwtWindowProvider.NAME;
	}

	@Override
	public int priority() {
		return 100;
	}

	@Override
	public boolean supports(final RenderApi api) {
		return AwtSurfaceFactory.find(api) != null;
	}

	/** Never: only {@code -Dgale.window=awt} (or a preference of the application) opens it. */
	@Override
	public boolean defaultFor(final RenderApi api) {
		return false;
	}

	@Override
	public WindowBackend create() {
		return new AwtWindow();
	}
}
