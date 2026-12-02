package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * One binding of a set; glSlot is the texture unit or uniform-buffer point the GL backend uses (§2.7).
 * @param binding binding number in the set
 * @param kind ring block, buffer block or textures
 * @param name block name (View, Draw, Material) or sampler name
 * @param count number of textures (an array of samplers), 1 for a block
 * @param block layout of the block, null for textures
 * @param dimension kind of texture sampled, null for a block
 * @param shadow true for a sampler2DShadow (the sampler must compare)
 * @param glSlot first texture unit or uniform buffer point of the binding on GL
 */
public record BindingLayout(int binding, BindingKind kind, String name, int count, BlockLayout block,
		TextureKind dimension, boolean shadow, int glSlot) {
	public BindingLayout {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(name, "name");
		if (binding < 0 || count < 1) {
			throw new IllegalArgumentException("binding " + name + ": binding must be >= 0 and count >= 1");
		}
		if (kind == BindingKind.TEXTURE) {
			if (dimension == null || block != null) {
				throw new IllegalArgumentException("texture binding " + name + " needs a dimension and no block");
			}
		} else if (block == null || dimension != null || count != 1 || shadow) {
			throw new IllegalArgumentException("block binding " + name + " needs a block, count 1, no dimension");
		}
	}

	/**
	 * A block binding.
	 * @param binding binding number
	 * @param kind RING_BLOCK or BUFFER_BLOCK
	 * @param block layout of the block, its name is the binding's
	 * @param glSlot uniform buffer point on GL
	 * @return the binding
	 */
	public static BindingLayout block(final int binding, final BindingKind kind, final BlockLayout block,
			final int glSlot) {
		return new BindingLayout(binding, kind, block.name(), 1, block, null, false, glSlot);
	}

	/**
	 * A texture binding.
	 * @param binding binding number
	 * @param name sampler name
	 * @param count number of textures
	 * @param dimension kind of texture
	 * @param shadow true for a shadow sampler
	 * @param glSlot first texture unit on GL
	 * @return the binding
	 */
	public static BindingLayout textures(final int binding, final String name, final int count,
			final TextureKind dimension, final boolean shadow, final int glSlot) {
		return new BindingLayout(binding, BindingKind.TEXTURE, name, count, null, dimension, shadow, glSlot);
	}
}
