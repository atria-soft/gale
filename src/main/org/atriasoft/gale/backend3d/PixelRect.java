package org.atriasoft.gale.backend3d;

/**
 * A rectangle in framebuffer pixels (origin at the bottom left, as OpenGL counts): the viewport and the scissor box.
 * @param x left edge
 * @param y bottom edge
 * @param width width in pixels
 * @param height height in pixels
 */
public record PixelRect(int x, int y, int width, int height) {
}
