package org.atriasoft.gale.render;

/** Every object of a device: a label for the debug tools, destroyed through destroyLater only. */
public interface GpuObject {
	/**
	 * Name shown by the debug tools.
	 * @return the label given at creation
	 */
	String label();

	/**
	 * Tell if destroyLater was called: the object can no longer be used (the memory itself goes later).
	 * @return true once destruction is queued or done
	 */
	boolean isDestroyed();
}
