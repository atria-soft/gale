package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureDesc;

/** A texture of the null device: nothing behind it. */
final class NullTexture extends NullObject implements GpuTexture {
	private final TextureDesc desc;
	private final boolean window;

	NullTexture(final NullDevice owner, final TextureDesc desc, final boolean window) {
		super(owner, desc.label());
		this.desc = desc;
		this.window = window;
	}

	@Override
	public TextureDesc desc() {
		return this.desc;
	}

	@Override
	public boolean isWindow() {
		return this.window;
	}
}
