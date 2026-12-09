package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.GpuBuffer;

/** A buffer of the null device: nothing behind it. */
final class NullBuffer extends NullObject implements GpuBuffer {
	private final BufferDesc desc;

	NullBuffer(final NullDevice owner, final BufferDesc desc) {
		super(owner, desc.label());
		this.desc = desc;
	}

	@Override
	public BufferDesc desc() {
		return this.desc;
	}
}
