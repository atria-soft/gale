package org.atriasoft.gale.window.awt;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/** The AWT window ({@code -Dgale.window=awt}), the default one: it shows every API a render backend gives a canvas for. */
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

	@Override
	public WindowBackend create() {
		return new AwtWindow();
	}
}
