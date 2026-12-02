package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * One mip level and one layer (a cube face, a cascade of an array).
 * @param texture the texture
 * @param mipLevel mip level
 * @param layer layer
 */
public record TextureView(GpuTexture texture, int mipLevel, int layer) {
	public TextureView {
		Objects.requireNonNull(texture, "texture");
	}

	/**
	 * The first level of the first layer.
	 * @param texture the texture
	 * @return the view
	 */
	public static TextureView of(final GpuTexture texture) {
		return new TextureView(texture, 0, 0);
	}

	/**
	 * Width of the viewed level.
	 * @return width in texels
	 */
	public int width() {
		return this.texture.desc().levelWidth(this.mipLevel);
	}

	/**
	 * Height of the viewed level.
	 * @return height in texels
	 */
	public int height() {
		return this.texture.desc().levelHeight(this.mipLevel);
	}
}
