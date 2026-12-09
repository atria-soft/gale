package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;

/** A pipeline of the null device: only its state. */
final class NullPipeline extends NullObject implements Pipeline {
	private final PipelineState state;
	private final int id;

	NullPipeline(final NullDevice owner, final PipelineState state, final String label, final int id) {
		super(owner, label);
		this.state = state;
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
}
