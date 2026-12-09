package org.atriasoft.gale.render.vk;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;

/**
 * A resource set of the Vulkan device (RENDER_VULKAN.md section 6): a VkDescriptorSet of a durable pool, written once. A set
 * whose binding 0 is a ring block (View, Draw) has one per buffer of the frame ring, made at the first draw that copies its block
 * into that buffer: the ring grows by a new buffer, and a block copied before the growth stays in the old one for the rest of
 * its frame. The sets of a ring buffer destroyed since (two frames after the growth) are freed by the beginFrame that destroys it
 * ({@link VkDescriptors#collect()}); every set goes with the resource set, two frames after its destroyLater. The textures and buffers it holds are not its own.
 */
final class VulkanResourceSet extends VulkanObject implements ResourceSet {
	private final SetLayout layout;
	private final List<ResourceBinding> bindings;
	private final long setLayout;
	private final VkDescriptors descriptors;
	/** The set, null when the set has a ring block. */
	private final VkDescriptors.Allocated durable;
	/** The sets per buffer of the frame ring (render thread). */
	private final Map<VulkanBuffer, VkDescriptors.Allocated> variants = new IdentityHashMap<>();

	/**
	 * @param owner the device
	 * @param label its name
	 * @param layout the layout of the set
	 * @param bindings what fills it, checked
	 * @param setLayout the VkDescriptorSetLayout of the layout (interned)
	 * @param descriptors the pools of the device
	 */
	VulkanResourceSet(final VkRenderDevice owner, final String label, final SetLayout layout, final List<ResourceBinding> bindings, final long setLayout,
			final VkDescriptors descriptors) {
		super(owner, label);
		this.layout = layout;
		this.bindings = List.copyOf(bindings);
		this.setLayout = setLayout;
		this.descriptors = descriptors;
		if (layout.hasRingBlock()) {
			this.durable = null;
		} else {
			final VkDescriptors.Allocated made = descriptors.allocate(setLayout, label);
			try {
				descriptors.write(made.set(), layout, this.bindings, null);
			} catch (final RuntimeException | Error e) {
				descriptors.free(made);
				throw e;
			}
			this.durable = made;
		}
	}

	@Override
	public SetLayout layout() {
		return this.layout;
	}

	@Override
	public List<ResourceBinding> bindings() {
		return this.bindings;
	}

	/**
	 * Whether binding 0 is a ring block: the draws give a dynamic offset, and the set depends on the ring buffer.
	 * @return true for a View or Draw set
	 */
	boolean hasRingBlock() {
		return this.durable == null;
	}

	/**
	 * The VkDescriptorSet to bind.
	 * @param ring the buffer of the frame ring the block of the draw is in; ignored by a set without a ring block
	 * @return the set (made for that buffer on first use)
	 */
	long handle(final VulkanBuffer ring) {
		if (this.durable != null) {
			return this.durable.set();
		}
		final VkDescriptors.Allocated known = this.variants.get(ring);
		if (known != null) {
			return known.set();
		}
		final VkDescriptors.Allocated made = this.descriptors.allocate(this.setLayout, this.label() + " in " + ring.label());
		try {
			this.descriptors.write(made.set(), this.layout, this.bindings, ring);
		} catch (final RuntimeException | Error e) {
			this.descriptors.free(made);
			throw e;
		}
		this.variants.put(ring, made);
		this.descriptors.holdsRingSets(this);
		return made.set();
	}

	/** Free the sets of the ring buffers destroyed since: no frame in flight uses them. Render thread, from {@link VkDescriptors#collect()}. */
	void freeStale() {
		final Iterator<Map.Entry<VulkanBuffer, VkDescriptors.Allocated>> entries = this.variants.entrySet().iterator();
		while (entries.hasNext()) {
			final Map.Entry<VulkanBuffer, VkDescriptors.Allocated> entry = entries.next();
			if (entry.getKey().isDestroyed()) {
				this.descriptors.free(entry.getValue());
				entries.remove();
			}
		}
	}

	/**
	 * Number of sets made for the ring buffers.
	 * @return the count (0 for a set without a ring block)
	 */
	int variantCount() {
		return this.variants.size();
	}

	@Override
	void release() {
		if (this.durable != null) {
			this.descriptors.free(this.durable);
		}
		for (final VkDescriptors.Allocated variant : this.variants.values()) {
			this.descriptors.free(variant);
		}
		this.variants.clear();
		this.descriptors.forgetsRingSets(this);
	}
}
