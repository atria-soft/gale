package org.atriasoft.gale.render;

/** A sampler, cached by its description: shared, never destroyed by the caller. */
public interface Sampler {
	/**
	 * What the sampler was made from.
	 * @return the description
	 */
	SamplerDesc desc();
}
