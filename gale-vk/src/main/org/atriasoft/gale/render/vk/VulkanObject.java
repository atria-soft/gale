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
	/** The frame last begun when destroyLater took it (its Vulkan objects live until frame + 2 begins); 0 before. */
	private volatile long retiredAt;

	VulkanObject(final VkRenderDevice owner, final String label) {
		this.owner = owner;
		this.label = Objects.requireNonNull(label, "label");
	}

	VkRenderDevice owner() {
		return this.owner;
	}

	/**
	 * Note the frame last begun when destroyLater took the object.
	 * @param frame the frame
	 */
	void retiredAt(final long frame) {
		this.retiredAt = frame;
	}

	/**
	 * Whether a frame that is submitted may still use the object: alive, or given to destroyLater while that frame was the last
	 * begun (its Vulkan objects live until that frame + 2 begins, once the GPU finished it). An object given before the frame
	 * began is destroyed when the frame after it begins, maybe while the GPU runs it.
	 * @param frame the frame submitted
	 * @return true when the frame may use it
	 */
	boolean usableBy(final long frame) {
		return !this.destroyed || this.retiredAt >= frame;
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
