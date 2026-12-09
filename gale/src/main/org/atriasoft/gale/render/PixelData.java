package org.atriasoft.gale.render;

/**
 * Pixels read back: rows top-down, whatever the backend.
 * @param width width in pixels
 * @param height height in pixels
 * @param format pixel format of the data
 * @param data the pixels, tightly packed
 */
public record PixelData(int width, int height, TextureFormat format, byte[] data) {
}
