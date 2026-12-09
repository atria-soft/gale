package org.atriasoft.gale.render.vk;

import java.util.Objects;

import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;

/**
 * What a VkPipeline of a program is made of (RENDER_VULKAN.md section 6): the part of a {@link PipelineState} fixed at creation
 * (vertex input, topology, polygon mode, blending with its colour mask) and the disposition of the pass. The rest of the state
 * (culling, front face, depth test, write and function, depth bias, line width) is dynamic, set at the draw: two states that
 * differ there share a VkPipeline (the "depth or not" variants of ewol). Each program keeps its own VkPipelines, so the program
 * is not part of the key. A pass without colour attachment (depth only) has no blending to speak of: its key holds
 * {@link BlendState#OPAQUE} whatever the state says. Pure.
 * @param vertexLayout the vertex input
 * @param topology the primitive assembly
 * @param polygonMode fill, line or point
 * @param blend the blending of every colour attachment, its colour mask included ({@link BlendState#OPAQUE} for a pass without
 *        colour attachment)
 * @param pass the disposition of the pass
 */
record VkPipelineKey(VertexLayout vertexLayout, Topology topology, PolygonMode polygonMode, BlendState blend, PassLayout pass) {
	VkPipelineKey {
		Objects.requireNonNull(vertexLayout, "vertexLayout");
		Objects.requireNonNull(topology, "topology");
		Objects.requireNonNull(polygonMode, "polygonMode");
		Objects.requireNonNull(blend, "blend");
		Objects.requireNonNull(pass, "pass");
		if (pass.colors().isEmpty()) {
			// nothing to blend into: the blending (and its colour mask) does not make another VkPipeline
			blend = BlendState.OPAQUE;
		}
	}

	/**
	 * The key of a state in a pass: the dynamic states left out.
	 * @param state the pipeline state
	 * @param pass the disposition of the pass
	 * @return the key
	 */
	static VkPipelineKey of(final PipelineState state, final PassLayout pass) {
		return new VkPipelineKey(state.vertexLayout(), state.topology(), state.raster().polygonMode(), state.blend(), pass);
	}
}
