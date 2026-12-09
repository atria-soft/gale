package org.atriasoft.gale.render;

import java.util.Objects;
import java.util.Set;

/**
 * Description of a texture. mipLevels 0 = the whole chain, made by CommandEncoder.generateMipmaps.
 * samples above 1 = multisample target. layers is 1 for TEXTURE_2D, 6 for CUBE, the count for an array.
 * @param label name shown by the debug tools
 * @param kind 2D, array or cube
 * @param format pixel format
 * @param width width of level 0
 * @param height height of level 0
 * @param layers number of layers (6 for a cube)
 * @param mipLevels number of levels, 0 for the whole chain
 * @param samples 1, or 2 to 16 for a multisample target
 * @param usage what the texture is used for, not empty
 */
public record TextureDesc(String label, TextureKind kind, TextureFormat format, int width, int height, int layers,
		int mipLevels, int samples, Set<TextureUsage> usage) {
	public TextureDesc {
		Objects.requireNonNull(label, "label");
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(format, "format");
		if (width <= 0 || height <= 0 || layers <= 0 || mipLevels < 0 || samples <= 0) {
			throw new IllegalArgumentException("texture " + label + ": size, layers, mips or samples out of range");
		}
		if (usage.isEmpty()) {
			throw new IllegalArgumentException("texture " + label + ": usage is empty");
		}
		usage = Set.copyOf(usage);
	}

	/**
	 * Number of levels of the texture (the whole chain when mipLevels is 0).
	 * @return at least 1
	 */
	public int levelCount() {
		return this.mipLevels == 0 ? fullChain(this.width, this.height) : this.mipLevels;
	}

	/**
	 * Number of levels of a whole mip chain.
	 * @param width width of level 0
	 * @param height height of level 0
	 * @return 1 + floor(log2(max(width, height)))
	 */
	public static int fullChain(final int width, final int height) {
		return 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
	}

	/**
	 * Width of a level.
	 * @param level mip level
	 * @return at least 1
	 */
	public int levelWidth(final int level) {
		return Math.max(1, this.width >> level);
	}

	/**
	 * Height of a level.
	 * @param level mip level
	 * @return at least 1
	 */
	public int levelHeight(final int level) {
		return Math.max(1, this.height >> level);
	}
}
