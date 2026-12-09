package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * Everything fixed at pipeline creation. A record: equals/hashCode are the cache key (the program by identity, the
 * rest by value; the label is not part of it, it is given to RenderDevice.pipeline).
 * @param program the linked program
 * @param vertexLayout vertex input
 * @param topology primitive assembly
 * @param raster rasterisation
 * @param depth depth test and write
 * @param blend blending of the colour attachments
 */
public record PipelineState(ShaderProgram program, VertexLayout vertexLayout, Topology topology, RasterState raster,
		DepthState depth, BlendState blend) {
	public PipelineState {
		Objects.requireNonNull(program, "program");
		Objects.requireNonNull(vertexLayout, "vertexLayout");
		Objects.requireNonNull(topology, "topology");
		Objects.requireNonNull(raster, "raster");
		Objects.requireNonNull(depth, "depth");
		Objects.requireNonNull(blend, "blend");
	}
}
