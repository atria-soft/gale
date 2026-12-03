package org.atriasoft.gale.backend3d;

import org.lwjgl.opengl.GL11;

/** How the polygons are rasterized ({@link OpenGL#polygonMode(PolygonMode)}, front and back faces alike). */
public enum PolygonMode {
	/** Filled (the default). */
	FILL(GL11.GL_FILL),
	/** Wireframe. */
	LINE(GL11.GL_LINE),
	/** Only the vertices. */
	POINT(GL11.GL_POINT);

	private final int glValue;

	PolygonMode(final int glValue) {
		this.glValue = glValue;
	}

	public int glValue() {
		return this.glValue;
	}
}
