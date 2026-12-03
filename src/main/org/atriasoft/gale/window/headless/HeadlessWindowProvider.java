package org.atriasoft.gale.window.headless;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;

/** The headless window ({@code -Dgale.window=headless}): it shows only the null backend, whose default window it is. */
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
		return api == RenderApi.NONE;
	}

	@Override
	public WindowBackend create() {
		return new HeadlessWindow();
	}
}
