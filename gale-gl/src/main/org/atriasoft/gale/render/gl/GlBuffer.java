package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.GpuBuffer;
import org.lwjgl.opengl.GL15C;

/** A buffer of the OpenGL device: one immutable-storage buffer object (DSA), or the persistently mapped buffer of the ring. */
final class GlBuffer extends GlObject implements GpuBuffer {
	private final BufferDesc desc;
	private final int name;
	private final Arena mapping;

	GlBuffer(final GlDevice owner, final BufferDesc desc, final int name) {
		this(owner, desc, name, null);
	}

	/**
	 * @param owner the device
	 * @param desc what it was made with
	 * @param name the OpenGL buffer name
	 * @param mapping for the ring of the device (mapped for its whole life, never given to destroyLater): the arena of its
	 *            mapped memory, closed when the buffer is deleted; null for the other buffers
	 */
	GlBuffer(final GlDevice owner, final BufferDesc desc, final int name, final Arena mapping) {
		super(owner, desc.label());
		this.desc = desc;
		this.name = name;
		this.mapping = mapping;
	}

	/**
	 * The OpenGL buffer name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	/**
	 * Tell if this is the ring of the device.
	 * @return true for the ring buffer
	 */
	boolean isRing() {
		return this.mapping != null;
	}

	@Override
	public BufferDesc desc() {
		return this.desc;
	}

	@Override
	void release() {
		owner().bufferReleased(this);
		if (this.mapping != null) {
			this.mapping.close();
		}
		// a mapped buffer is unmapped by its deletion
		GL15C.glDeleteBuffers(this.name);
	}
}
