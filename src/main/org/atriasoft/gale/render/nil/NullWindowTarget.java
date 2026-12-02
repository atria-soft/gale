package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.WindowTarget;

/** The window of the null device: a colour and a depth texture of the window size. */
final class NullWindowTarget implements WindowTarget {
	private final TextureView color;
	private final TextureView depth;
	private final int width;
	private final int height;

	NullWindowTarget(final NullTexture color, final NullTexture depth, final int width, final int height) {
		this.color = TextureView.of(color);
		this.depth = TextureView.of(depth);
		this.width = width;
		this.height = height;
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
		return 1;
	}
}
