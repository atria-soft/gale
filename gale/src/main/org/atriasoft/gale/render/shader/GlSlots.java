package org.atriasoft.gale.render.shader;

/**
 * Where the GL backend binds what the Vulkan model puts in sets. The slot is a function of the set and the binding
 * only (not of the other bindings the program uses), so that a set bound for one program stays valid for the next:
 * a uniform block point is {@code 8 * set + binding}, a texture unit is {@code 16 * set + binding}, and an array of
 * {@code n} textures takes the units {@code binding} to {@code binding + n - 1} (the next binding of the set leaves
 * them free).
 */
public final class GlSlots {
	/** Uniform block points per set. */
	public static final int BLOCKS_PER_SET = 8;
	/** Texture units per set. */
	public static final int UNITS_PER_SET = 16;

	private GlSlots() {
	}

	/**
	 * The uniform buffer point of a block binding.
	 * @param set set index
	 * @param binding binding of the block
	 * @return the point
	 * @throws IllegalArgumentException when the binding is 8 or more
	 */
	public static int block(final int set, final int binding) {
		if (binding < 0 || binding >= BLOCKS_PER_SET) {
			throw new IllegalArgumentException("set " + set + ": a block binding must be in [0, " + (BLOCKS_PER_SET - 1) + "], not " + binding);
		}
		return BLOCKS_PER_SET * set + binding;
	}

	/**
	 * The first texture unit of a texture binding.
	 * @param set set index
	 * @param binding binding of the texture (or of the array)
	 * @param count number of textures of the binding
	 * @return the first unit
	 * @throws IllegalArgumentException when the units go past the 16 of the set
	 */
	public static int texture(final int set, final int binding, final int count) {
		if (binding < 0 || binding + count > UNITS_PER_SET) {
			throw new IllegalArgumentException("set " + set + ": textures at binding " + binding + " (x" + count + ") go past the "
					+ UNITS_PER_SET + " units of a set");
		}
		return UNITS_PER_SET * set + binding;
	}
}
