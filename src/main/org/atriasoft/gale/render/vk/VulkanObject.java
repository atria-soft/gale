package org.atriasoft.gale.render.vk;

import java.util.Objects;

import org.atriasoft.gale.render.GpuObject;

/**
 * Base of the objects of a {@link VkRenderDevice}: a label, an owner and the destroyed flag; {@link #release()} destroys the
 * Vulkan objects and gives the memory back.
 */
abstract class VulkanObject implements GpuObject {
	private final VkRenderDevice owner;
	private final String label;
	private volatile boolean destroyed;

	VulkanObject(final VkRenderDevice owner, final String label) {
		this.owner = owner;
		this.label = Objects.requireNonNull(label, "label");
	}

	VkRenderDevice owner() {
		return this.owner;
	}

	/**
	 * Mark the object destroyed (it can no longer be used; the Vulkan objects go later).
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

	/** Destroy the Vulkan objects and give the memory back. Render thread only, once, when the GPU no longer uses them. */
	abstract void release();

	/**
	 * Whether the device made the object for itself (a buffer of a ring, an image of the window): never given to destroyLater by
	 * a caller.
	 * @return true for the device's own
	 */
	boolean internal() {
		return false;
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
