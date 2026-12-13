package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.window.GlContextSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.lwjgl.opengl.GL11C;

/**
 * The OpenGL backend ({@code -Dgale.backend=gl}), the automatic fallback of Vulkan (R6bis; priority 100): a {@link GlDevice} on the context of the surface, which
 * must be current on the calling thread. The AWT canvas loads the capabilities itself; a window that makes its context without
 * loading anything of OpenGL (the SDL3 window, a {@link GlContextSurface}) has them loaded here, through the functions it gives
 * ({@link GlContextLoader}).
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
		if (window.surface() instanceof final GlContextSurface context) {
			GlContextLoader.load(context);
		}
		try {
			return new GlDevice();
		} catch (final RenderException ex) {
			final RenderException detailed = new RenderException("OpenGL device", ex.getMessage()
					+ " (gale needs OpenGL 4.5 and 32 texture units; a compatibility profile below 4.5 is refused). OpenGL version '"
					+ GL11C.glGetString(GL11C.GL_VERSION) + "' on '" + GL11C.glGetString(GL11C.GL_RENDERER) + "'", ex.driverLog());
			detailed.initCause(ex);
			throw detailed;
		}
	}
}
