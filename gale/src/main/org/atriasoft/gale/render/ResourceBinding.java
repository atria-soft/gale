package org.atriasoft.gale.render;

import java.util.List;
import java.util.Objects;

/** What fills one binding of a ResourceSet. */
public sealed interface ResourceBinding permits ResourceBinding.Textures, ResourceBinding.Block, ResourceBinding.Ring {
	/**
	 * The binding number it fills.
	 * @return binding number in the set
	 */
	int binding();

	/**
	 * Count textures (one for a plain sampler, 12 for in_shadowMap[12]) sampled through one sampler.
	 * @param binding binding number
	 * @param textures the textures
	 * @param sampler the sampler
	 */
	record Textures(int binding, List<GpuTexture> textures, Sampler sampler) implements ResourceBinding {
		public Textures {
			textures = List.copyOf(textures);
			Objects.requireNonNull(sampler, "sampler");
		}
	}

	/**
	 * A static uniform block held in a UNIFORM buffer (material).
	 * @param binding binding number
	 * @param buffer the buffer
	 * @param offset byte offset of the block in the buffer
	 */
	record Block(int binding, GpuBuffer buffer, long offset) implements ResourceBinding {
		public Block {
			Objects.requireNonNull(buffer, "buffer");
		}
	}

	/**
	 * A block taken from the frame ring at each bindSet (View, Draw).
	 * @param binding binding number
	 */
	record Ring(int binding) implements ResourceBinding {
	}
}
