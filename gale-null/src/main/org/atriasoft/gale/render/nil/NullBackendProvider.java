package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.window.WindowBackend;

/**
 * The null backend ({@code -Dgale.backend=null}): a {@link NullDevice}, whose render thread is the thread of the window that
 * makes it. It draws nothing, so it is never chosen by default; its default window is the headless one.
 */
public final class NullBackendProvider implements RenderBackendProvider {
	/** Its name. */
	public static final String NAME = "null";

	@Override
	public String name() {
		return NullBackendProvider.NAME;
	}

	@Override
	public int priority() {
		return 0;
	}

	@Override
	public RenderApi api() {
		return RenderApi.NONE;
	}

	@Override
	public RenderDevice create(final WindowBackend window) {
		return new NullDevice();
	}
}
