package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.gl.ffi.Gl;

/** How the polygons are rasterized (front and back faces alike). */
enum GlPolygonMode {
	/** Filled (the default). */
	FILL(Gl.GL_FILL),
	/** Wireframe. */
	LINE(Gl.GL_LINE),
	/** Only the vertices. */
	POINT(Gl.GL_POINT);

	private final int glValue;

	GlPolygonMode(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
