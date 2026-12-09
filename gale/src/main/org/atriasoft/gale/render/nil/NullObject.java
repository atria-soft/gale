package org.atriasoft.gale.render.nil;

import java.util.Objects;

import org.atriasoft.gale.render.GpuObject;

/** Base of the objects of a {@link NullDevice}: a label, an owner and the destroyed flag. */
abstract class NullObject implements GpuObject {
	private final NullDevice owner;
	private final String label;
	private volatile boolean destroyed;

	NullObject(final NullDevice owner, final String label) {
		this.owner = owner;
		this.label = Objects.requireNonNull(label, "label");
	}

	NullDevice owner() {
		return this.owner;
	}

	/**
	 * Mark the object destroyed.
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
