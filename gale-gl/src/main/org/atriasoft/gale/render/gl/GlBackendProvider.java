package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.window.GlContextSurface;
import org.atriasoft.gale.window.WindowBackend;

/**
 * The OpenGL backend ({@code -Dgale.backend=gl}), the automatic fallback of Vulkan (R6bis; priority 100): a {@link GlDevice} on the context of the surface, which
 * must be current on the calling thread. The window makes its context and loads nothing of
 * OpenGL (the SDL3 window, a {@link GlContextSurface}): the functions are loaded here, through the loader it gives
 * ({@code SDL_GL_GetProcAddress}), one table per device ({@link GlApi}).
 */
public final class GlBackendProvider implements RenderBackendProvider {
	/** Its name. */
	public static final String NAME = "gl";

	@Override
	public String name() {
		return GlBackendProvider.NAME;
	}

	@Override
	public int priority() {
		return 100;
	}

	@Override
	public RenderApi api() {
		return RenderApi.OPENGL;
	}

	/**
	 * The device of the current context.
	 * @throws RenderException with the version and the renderer of the context when it cannot carry one (older than 4.5,
	 *         fewer than 32 texture units: the resources of gale are objects of the device, RENDER_API.md R2.6)
	 */
	@Override
	public RenderDevice create(final WindowBackend window) {
		if (!(window.surface() instanceof final GlContextSurface context)) {
			throw new RenderException("OpenGL device", "the window '" + window.name() + "' makes no OpenGL context of its own: the OpenGL backend takes the SDL3 window's", "");
		}
		// LWJGL still makes the calls of the classes not migrated yet: it takes the context too (removed with the last of them)
		GlContextLoader.load(context);
		try {
			return new GlDevice(GlDevice.loaderOf(context));
		} catch (final RenderException ex) {
			final RenderException detailed = new RenderException("OpenGL device", ex.getMessage()
					+ " (gale needs OpenGL 4.5 and 32 texture units; a compatibility profile below 4.5 is refused)", ex.driverLog());
			detailed.initCause(ex);
			throw detailed;
		}
	}
}
