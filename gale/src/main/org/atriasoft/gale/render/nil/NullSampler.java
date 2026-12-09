package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;

/** A sampler of the null device: shared, cached by its description. */
final class NullSampler implements Sampler {
	private final SamplerDesc desc;

	NullSampler(final SamplerDesc desc) {
		this.desc = desc;
	}

	@Override
	public SamplerDesc desc() {
		return this.desc;
	}
}
