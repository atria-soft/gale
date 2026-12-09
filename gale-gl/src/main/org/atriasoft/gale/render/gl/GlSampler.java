package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;

/** A sampler of the OpenGL device: a sampler object, shared and cached by its description. */
final class GlSampler implements Sampler {
	private final SamplerDesc desc;
	private final int name;

	GlSampler(final SamplerDesc desc, final int name) {
		this.desc = desc;
		this.name = name;
	}

	/**
	 * The OpenGL sampler name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	@Override
	public SamplerDesc desc() {
		return this.desc;
	}
}
