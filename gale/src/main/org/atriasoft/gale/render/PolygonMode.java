package org.atriasoft.gale.render;

/** How polygons are rasterised. LINE needs the wireframe capability. */
public enum PolygonMode {
	/** Filled. */
	FILL,
	/** Edges only. */
	LINE,
	/** Vertices only. */
	POINT
}
