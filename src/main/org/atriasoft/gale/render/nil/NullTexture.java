package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureDesc;

/** A texture of the null device: nothing behind it. */
final class NullTexture extends NullObject implements GpuTexture {
	private final TextureDesc desc;

	NullTexture(final NullDevice owner, final TextureDesc desc) {
		super(owner, desc.label());
		this.desc = desc;
	}

	@Override
	public TextureDesc desc() {
		return this.desc;
	}
}
