package org.atriasoft.gale.render.gl;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.backend3d.OpenGL;

/**
 * The defaults the facade is given when a context starts (the clear colour and the alpha blending): what the AWT canvas has
 * always done at its first render, and what a window that makes its context itself ({@link GlContextLoader}) does the same way.
 * Context current, capabilities loaded.
 */
final class GlFacadeDefaults {
	private GlFacadeDefaults() {
	}

	/** Set the defaults on the current context. */
	static void apply() {
		OpenGL.clearColor(new Color(0.3f, 0.4f, 0.5f, 1.0f));
		OpenGL.blendFuncAuto();
	}
}
