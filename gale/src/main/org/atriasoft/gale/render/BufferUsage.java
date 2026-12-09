package org.atriasoft.gale.render;

/** What a buffer is used for; checked at every use. */
public enum BufferUsage {
	/** Vertex data (setVertexBuffer). */
	VERTEX,
	/** Index data (setIndexBuffer). */
	INDEX,
	/** Uniform block (BUFFER_BLOCK binding). */
	UNIFORM,
	/** Source of a copy. */
	TRANSFER_SRC,
	/** Target of a copy. */
	TRANSFER_DST
}
