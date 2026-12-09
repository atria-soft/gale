package org.atriasoft.gale.render.gl;

import org.lwjgl.opengl.GL11;

/** How the polygons are rasterized (front and back faces alike). */
enum GlPolygonMode {
	/** Filled (the default). */
	FILL(GL11.GL_FILL),
	/** Wireframe. */
	LINE(GL11.GL_LINE),
	/** Only the vertices. */
	POINT(GL11.GL_POINT);

	private final int glValue;

	GlPolygonMode(final int glValue) {
		this.glValue = glValue;
	}

	int glValue() {
		return this.glValue;
	}
}
