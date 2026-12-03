package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.WindowTarget;

/** The window of the OpenGL device: framebuffer 0, its colour and depth as textures without a name of their own. */
final class GlWindowTarget implements WindowTarget {
	private final TextureView color;
	private final TextureView depth;
	private final int width;
	private final int height;
	private final int samples;

	GlWindowTarget(final GlTexture color, final GlTexture depth, final int width, final int height, final int samples) {
		this.color = TextureView.of(color);
		this.depth = depth == null ? null : TextureView.of(depth);
		this.width = width;
		this.height = height;
		this.samples = samples;
	}

	@Override
	public TextureView color() {
		return this.color;
	}

	@Override
	public TextureView depth() {
		return this.depth;
	}

	@Override
	public int width() {
		return this.width;
	}

	@Override
	public int height() {
		return this.height;
	}

	@Override
	public int samples() {
		return this.samples;
	}
}
