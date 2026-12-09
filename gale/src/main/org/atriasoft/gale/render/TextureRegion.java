package org.atriasoft.gale.render;

/**
 * A rectangle of one level and one layer of a texture, in texels (origin: row 0 = first row uploaded).
 * @param x left edge
 * @param y first row
 * @param width width
 * @param height height
 * @param mipLevel mip level
 * @param layer layer (a cube face, an array layer), 0 for a plain 2D texture
 */
public record TextureRegion(int x, int y, int width, int height, int mipLevel, int layer) {
}
