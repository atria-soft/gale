package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;

/**
 * A pipeline of the OpenGL device: its state, translated once to what OpenGL needs ({@link GlPipelineState}) and applied
 * at each draw by difference with the cache ({@link GlStateCache#apply}). No OpenGL name of its own: the program
 * belongs to its program (the pipeline goes with it).
 */
final class GlPipeline extends GlObject implements Pipeline {
	private final PipelineState state;
	private final GlPipelineState glState;
	private final int id;

	GlPipeline(final GlDevice owner, final PipelineState state, final GlPipelineState glState, final String label, final int id) {
		super(owner, label);
		this.state = state;
		this.glState = glState;
		this.id = id;
	}

	@Override
	public PipelineState state() {
		return this.state;
	}

	@Override
	public int id() {
		return this.id;
	}

	/**
	 * What OpenGL is set to for the draws of this pipeline.
	 * @return the translated state
	 */
	GlPipelineState glState() {
		return this.glState;
	}

	@Override
	void release() {
		// nothing to delete: the state is plain data
	}
}
