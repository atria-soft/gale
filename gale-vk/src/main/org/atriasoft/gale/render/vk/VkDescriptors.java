package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorBufferInfo;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorImageInfo;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorPoolCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorPoolSize;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorSetAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkWriteDescriptorSet;

/**
 * The descriptor sets of the Vulkan device (RENDER_VULKAN.md section 6, "ResourceSet"): durable pools of
 * {@link #SETS_PER_POOL} sets that free their sets one by one ({@code FREE_DESCRIPTOR_SET}), a new pool when none has room;
 * no pool per frame. A set is written once: a {@code ResourceSet} without a ring block has one, a set whose binding 0 is a ring
 * block has one per buffer of the frame ring (its {@code UNIFORM_BUFFER_DYNAMIC} points at the buffer, the draws give the
 * offset of their slice), and the Draw block given by {@code setDrawUniforms} alone (set 2 without a {@code ResourceSet}) has a
 * set of the device per set layout, buffer of the ring and block size. Once a ring buffer is destroyed (the ring grew, two
 * frames went by), the sets made for it, the device's and those of the {@code ResourceSet}s that have some, are freed by the
 * beginFrame that destroys it (a {@code ResourceSet} also frees them when it goes). Render thread.
 */
final class VkDescriptors {
	/** Sets of a pool. */
	static final int SETS_PER_POOL = 256;
	/** Descriptors of a pool, per type: dynamic blocks (View, Draw), static blocks (materials), textures (12 shadow maps in a set 0). */
	private static final int[][] POOL_SIZES = { { Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC, VkDescriptors.SETS_PER_POOL },
			{ Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER, VkDescriptors.SETS_PER_POOL }, { Vk.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 8 * VkDescriptors.SETS_PER_POOL } };

	/**
	 * A set and the pool it came from (to free it).
	 * @param pool the VkDescriptorPool
	 * @param set the VkDescriptorSet
	 */
	record Allocated(long pool, long set) {
	}

	/** A set of the device for the Draw block alone: its layout, its ring buffer, the size of the block. */
	private record DrawKey(long setLayout, VulkanBuffer ring, long range) {
	}

	private final VulkanDevice device;
	private final List<Long> pools = new ArrayList<>();
	private final Map<DrawKey, Allocated> drawSets = new HashMap<>();
	/** The resource sets that hold sets per ring buffer (a View, a Draw): their variants of a destroyed buffer are freed by collect. */
	private final Set<VulkanResourceSet> ringSets = Collections.newSetFromMap(new IdentityHashMap<>());
	private int live;

	/**
	 * @param device the device the pools belong to
	 */
	VkDescriptors(final VulkanDevice device) {
		this.device = device;
	}

	/**
	 * A set of a layout, from a pool with room (the last made first), or from a new one.
	 * @param setLayout the VkDescriptorSetLayout
	 * @param label its name for the debug tools
	 * @return the set and its pool
	 */
	Allocated allocate(final long setLayout, final String label) {
		final VkDeviceFunctions vk = this.device.functions();
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment layouts = this.device.scratch().allocateFrom(ValueLayout.JAVA_LONG, setLayout);
			final MemorySegment info = VkDescriptorSetAllocateInfo.allocate(this.device.scratch());
			VkDescriptorSetAllocateInfo.descriptorSetCount(info, 1);
			VkDescriptorSetAllocateInfo.pSetLayouts(info, layouts);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			long pool = 0;
			int result = Vk.VK_ERROR_OUT_OF_POOL_MEMORY;
			// the last pool first, then the older ones (sets freed since), then a new one
			for (int i = this.pools.size() - 1; i >= 0 && VkDescriptors.full(result); i--) {
				pool = this.pools.get(i);
				VkDescriptorSetAllocateInfo.descriptorPool(info, pool);
				result = vk.vkAllocateDescriptorSets(this.device.handle(), info, out);
			}
			if (VkDescriptors.full(result)) {
				pool = this.createPool();
				this.pools.add(pool);
				VkDescriptorSetAllocateInfo.descriptorPool(info, pool);
				result = vk.vkAllocateDescriptorSets(this.device.handle(), info, out);
			}
			VkErrors.check(result, label, "vkAllocateDescriptorSets");
			final long set = out.get(ValueLayout.JAVA_LONG, 0);
			this.live++;
			this.device.instance().raiseIfFatal("vkAllocateDescriptorSets");
			this.device.name(Vk.VK_OBJECT_TYPE_DESCRIPTOR_SET, set, label);
			return new Allocated(pool, set);
		}
	}

	/** Whether a pool had no room (or its free space is in pieces). */
	private static boolean full(final int result) {
		return result == Vk.VK_ERROR_OUT_OF_POOL_MEMORY || result == Vk.VK_ERROR_FRAGMENTED_POOL;
	}

	private long createPool() {
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment sizes = VkDescriptorPoolSize.allocateArray(this.device.scratch(), VkDescriptors.POOL_SIZES.length);
			for (int i = 0; i < VkDescriptors.POOL_SIZES.length; i++) {
				VkDescriptorPoolSize.type(VkDescriptorPoolSize.at(sizes, i), VkDescriptors.POOL_SIZES[i][0]);
				VkDescriptorPoolSize.descriptorCount(VkDescriptorPoolSize.at(sizes, i), VkDescriptors.POOL_SIZES[i][1]);
			}
			final MemorySegment info = VkDescriptorPoolCreateInfo.allocate(this.device.scratch());
			VkDescriptorPoolCreateInfo.flags(info, Vk.VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT);
			VkDescriptorPoolCreateInfo.maxSets(info, VkDescriptors.SETS_PER_POOL);
			VkDescriptorPoolCreateInfo.poolSizeCount(info, VkDescriptors.POOL_SIZES.length);
			VkDescriptorPoolCreateInfo.pPoolSizes(info, sizes);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.device.functions().vkCreateDescriptorPool(this.device.handle(), info, MemorySegment.NULL, out), "gale descriptor pool",
					"vkCreateDescriptorPool");
			final long pool = out.get(ValueLayout.JAVA_LONG, 0);
			this.device.instance().raiseIfFatal("vkCreateDescriptorPool");
			this.device.name(Vk.VK_OBJECT_TYPE_DESCRIPTOR_POOL, pool, "gale descriptor pool " + (this.pools.size() + 1));
			return pool;
		}
	}

	/**
	 * Give a set back to its pool. Render thread, once no frame in flight uses it.
	 * @param allocated the set
	 */
	void free(final Allocated allocated) {
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment sets = this.device.scratch().allocateFrom(ValueLayout.JAVA_LONG, allocated.set());
			VkErrors.check(this.device.functions().vkFreeDescriptorSets(this.device.handle(), allocated.pool(), 1, sets), "descriptor set", "vkFreeDescriptorSets");
		}
		this.live--;
	}

	/**
	 * Write every binding of a set: the textures (the sampled view of each, at its resting layout READ_ONLY_OPTIMAL, with the
	 * sampler), the static blocks (their buffer, offset and size), the ring block (the ring buffer from 0, the size of the block:
	 * the draw gives the offset).
	 * @param set the VkDescriptorSet, not in use
	 * @param layout the layout of the set
	 * @param bindings what fills it (checked by the common rules)
	 * @param ring the buffer of the frame ring for the ring block, null when the set has none
	 */
	void write(final long set, final SetLayout layout, final List<ResourceBinding> bindings, final VulkanBuffer ring) {
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final List<BindingLayout> slots = layout.bindings();
			final MemorySegment writes = VkWriteDescriptorSet.allocateArray(this.device.scratch(), Math.max(1, slots.size()));
			for (int i = 0; i < slots.size(); i++) {
				final BindingLayout slot = slots.get(i);
				final MemorySegment write = VkWriteDescriptorSet.at(writes, i);
				VkWriteDescriptorSet.dstSet(write, set);
				VkWriteDescriptorSet.dstBinding(write, slot.binding());
				VkWriteDescriptorSet.descriptorType(write, VkStates.descriptorType(slot.kind()));
				final ResourceBinding given = VkDescriptors.find(bindings, slot.binding());
				switch (slot.kind()) {
					case TEXTURE -> {
						final ResourceBinding.Textures textures = (ResourceBinding.Textures) given;
						final long sampler = ((VulkanSampler) textures.sampler()).handle();
						final MemorySegment images = VkDescriptorImageInfo.allocateArray(this.device.scratch(), textures.textures().size());
						for (int t = 0; t < textures.textures().size(); t++) {
							final GpuTexture texture = textures.textures().get(t);
							final MemorySegment image = VkDescriptorImageInfo.at(images, t);
							VkDescriptorImageInfo.sampler(image, sampler);
							VkDescriptorImageInfo.imageView(image, ((VulkanTexture) texture).sampledView());
							VkDescriptorImageInfo.imageLayout(image, Vk.VK_IMAGE_LAYOUT_READ_ONLY_OPTIMAL);
						}
						VkWriteDescriptorSet.descriptorCount(write, textures.textures().size());
						VkWriteDescriptorSet.pImageInfo(write, images);
					}
					case BUFFER_BLOCK -> {
						final ResourceBinding.Block block = (ResourceBinding.Block) given;
						final MemorySegment buffer = VkDescriptorBufferInfo.allocate(this.device.scratch());
						VkDescriptorBufferInfo.buffer(buffer, ((VulkanBuffer) block.buffer()).handle());
						VkDescriptorBufferInfo.offset(buffer, block.offset());
						VkDescriptorBufferInfo.range(buffer, slot.block().size());
						VkWriteDescriptorSet.descriptorCount(write, 1);
						VkWriteDescriptorSet.pBufferInfo(write, buffer);
					}
					case RING_BLOCK -> {
						final MemorySegment buffer = VkDescriptorBufferInfo.allocate(this.device.scratch());
						VkDescriptorBufferInfo.buffer(buffer, ring.handle());
						VkDescriptorBufferInfo.offset(buffer, 0L);
						VkDescriptorBufferInfo.range(buffer, slot.block().size());
						VkWriteDescriptorSet.descriptorCount(write, 1);
						VkWriteDescriptorSet.pBufferInfo(write, buffer);
					}
				}
			}
			this.device.functions().vkUpdateDescriptorSets(this.device.handle(), slots.size(), writes, 0, MemorySegment.NULL);
		}
	}

	private static ResourceBinding find(final List<ResourceBinding> bindings, final int binding) {
		for (final ResourceBinding candidate : bindings) {
			if (candidate.binding() == binding) {
				return candidate;
			}
		}
		throw new IllegalStateException("no resource for binding " + binding);
	}

	/**
	 * The set of the device for a Draw block given alone (setDrawUniforms): its ring block points at a buffer of the frame ring.
	 * Made on first use; the sets of the ring buffers destroyed since are freed then.
	 * @param setLayout the VkDescriptorSetLayout of set 2 of the program (its ring block alone)
	 * @param layout the layout of set 2 of the program
	 * @param ring the buffer of the frame ring the block was copied to
	 * @return the VkDescriptorSet
	 */
	long drawSet(final long setLayout, final SetLayout layout, final VulkanBuffer ring) {
		if (layout.bindings().size() != 1 || !layout.hasRingBlock()) {
			// a backstop: PassRules refuses it first, on every backend
			throw new IllegalStateException("setDrawUniforms: set 2 of the program holds more than its Draw block (" + layout.bindings().size()
					+ " bindings): bind a ResourceSet made for it with bindSet(2, set, data)");
		}
		final DrawKey key = new DrawKey(setLayout, ring, layout.binding(0).block().size());
		final Allocated known = this.drawSets.get(key);
		if (known != null) {
			return known.set();
		}
		this.freeStale();
		final Allocated made = this.allocate(setLayout, "Draw block in " + ring.label());
		this.write(made.set(), layout, List.of(new ResourceBinding.Ring(0)), ring);
		this.drawSets.put(key, made);
		return made.set();
	}

	/**
	 * Free the sets, of the device and of the resource sets, whose ring buffer was destroyed by the frame that begins (the frames
	 * that used it are over). Render thread, from beginFrame.
	 */
	void collect() {
		if (!this.drawSets.isEmpty()) {
			this.freeStale();
		}
		for (final VulkanResourceSet set : this.ringSets) {
			set.freeStale();
		}
	}

	/**
	 * A resource set made its first set for a ring buffer: collect frees the sets of the buffers destroyed.
	 * @param set the resource set
	 */
	void holdsRingSets(final VulkanResourceSet set) {
		this.ringSets.add(set);
	}

	/**
	 * A resource set goes (it freed its own sets).
	 * @param set the resource set
	 */
	void forgetsRingSets(final VulkanResourceSet set) {
		this.ringSets.remove(set);
	}

	/**
	 * Number of resource sets that hold sets for ring buffers.
	 * @return the count
	 */
	int ringSetCount() {
		return this.ringSets.size();
	}

	/** Free the sets of the device whose ring buffer is destroyed (the frames that used it are over). */
	private void freeStale() {
		final Iterator<Map.Entry<DrawKey, Allocated>> entries = this.drawSets.entrySet().iterator();
		while (entries.hasNext()) {
			final Map.Entry<DrawKey, Allocated> entry = entries.next();
			if (entry.getKey().ring().isDestroyed()) {
				this.free(entry.getValue());
				entries.remove();
			}
		}
	}

	/**
	 * Number of sets allocated and not freed.
	 * @return the count
	 */
	int liveSets() {
		return this.live;
	}

	/**
	 * Number of sets of the device for the Draw block alone.
	 * @return the count
	 */
	int drawSetCount() {
		return this.drawSets.size();
	}

	/**
	 * Number of pools made.
	 * @return the count
	 */
	int poolCount() {
		return this.pools.size();
	}

	/** Destroy the pools (and every set still in them). Render thread, once the GPU no longer uses them. */
	void close() {
		this.drawSets.clear();
		this.ringSets.clear();
		for (final long pool : this.pools) {
			this.device.functions().vkDestroyDescriptorPool(this.device.handle(), pool, MemorySegment.NULL);
		}
		this.pools.clear();
		this.live = 0;
	}
}
