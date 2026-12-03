package org.atriasoft.gale.render.gl;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.GpuBuffer;
import org.lwjgl.opengl.GL15C;

/** A buffer of the OpenGL device: one immutable-storage buffer object (DSA). */
final class GlBuffer extends GlObject implements GpuBuffer {
	private final BufferDesc desc;
	private final int name;

	GlBuffer(final GlDevice owner, final BufferDesc desc, final int name) {
		super(owner, desc.label());
		this.desc = desc;
		this.name = name;
	}

	/**
	 * The OpenGL buffer name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	@Override
	public BufferDesc desc() {
		return this.desc;
	}

	@Override
	void release() {
		owner().bufferReleased(this);
		GL15C.glDeleteBuffers(this.name);
	}
}
