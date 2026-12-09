package org.atriasoft.gale.render.gl;

import java.util.Objects;

import org.atriasoft.gale.render.GpuObject;

/** Base of the objects of a {@link GlDevice}: a label, an owner and the destroyed flag; {@link #release()} deletes the OpenGL name. */
abstract class GlObject implements GpuObject {
	private final GlDevice owner;
	private final String label;
	private volatile boolean destroyed;

	GlObject(final GlDevice owner, final String label) {
		this.owner = owner;
		this.label = Objects.requireNonNull(label, "label");
	}

	GlDevice owner() {
		return this.owner;
	}

	/**
	 * Mark the object destroyed (it can no longer be used; the OpenGL name goes later).
	 * @return false when it already was
	 */
	boolean markDestroyed() {
		synchronized (this) {
			if (this.destroyed) {
				return false;
			}
			this.destroyed = true;
			return true;
		}
	}

	/** Delete the OpenGL name(s). Render thread only, once. */
	abstract void release();

	@Override
	public String label() {
		return this.label;
	}

	@Override
	public boolean isDestroyed() {
		return this.destroyed;
	}

	@Override
	public String toString() {
		return getClass().getSimpleName() + "(" + this.label + ")";
	}
}
