package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.SurfaceListener;
import org.atriasoft.gale.window.awt.AwtSurface;
import org.atriasoft.gale.window.awt.AwtSurfaceFactory;

/** The OpenGL canvas the AWT window asks for (service of {@code META-INF/services/org.atriasoft.gale.window.awt.AwtSurfaceFactory}). */
public final class GlAwtSurfaceFactory implements AwtSurfaceFactory {
	@Override
	public RenderApi api() {
		return RenderApi.OPENGL;
	}

	@Override
	public AwtSurface create(final SurfaceListener listener) {
		return new GlAwtSurface(listener);
	}
}
