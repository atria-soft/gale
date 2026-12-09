package org.atriasoft.gale.render;

/** How the vertices are assembled. QUAD, QUAD_STRIP and LINE_LOOP do not exist (Vulkan has none). */
public enum Topology {
	/** One point per vertex. */
	POINTS,
	/** One segment per two vertices. */
	LINES,
	/** A connected line. */
	LINE_STRIP,
	/** One triangle per three vertices. */
	TRIANGLES,
	/** A strip of triangles. */
	TRIANGLE_STRIP,
	/** A fan of triangles. */
	TRIANGLE_FAN
}
