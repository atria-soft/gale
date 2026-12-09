package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * What a piece of Vulkan memory is for, and so which memory types suit it (RENDER_VULKAN.md section 4.1): the flags a type
 * must have, the ones it should have, the ones it should not. Among the types an object accepts, those that have the
 * required flags are tried by score (preferred flags missing plus avoided flags present), then by index: Vulkan orders
 * its types so that the first of two equals has the fewer flags.
 */
public enum MemoryUse {
	/**
	 * Buffers and textures of the GPU: DEVICE_LOCAL (any type when none is offered), not HOST_VISIBLE when another fits (the
	 * BAR heap stays for the ring).
	 */
	GPU(0, Vk.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, Vk.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT),
	/** The ring of the frames: HOST_VISIBLE and HOST_COHERENT, DEVICE_LOCAL preferred (BAR, ReBAR) while its heap has room. */
	RING(MemoryUse.HOST, Vk.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0),
	/** Staging of the uploads: HOST_VISIBLE and HOST_COHERENT, without DEVICE_LOCAL when it can. */
	STAGING(MemoryUse.HOST, 0, Vk.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT),
	/** Readback: HOST_VISIBLE and HOST_COHERENT, HOST_CACHED preferred. */
	READBACK(MemoryUse.HOST, Vk.VK_MEMORY_PROPERTY_HOST_CACHED_BIT, 0);

	/** Only coherent memory is mapped: neither flush nor invalidate (RENDER_VULKAN.md section 4.1). */
	static final int HOST = Vk.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | Vk.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;

	private final int required;
	private final int preferred;
	private final int avoided;

	MemoryUse(final int required, final int preferred, final int avoided) {
		this.required = required;
		this.preferred = preferred;
		this.avoided = avoided;
	}

	/**
	 * The flags a memory type must have.
	 * @return VkMemoryPropertyFlags
	 */
	public int required() {
		return this.required;
	}

	/**
	 * The flags a memory type should have.
	 * @return VkMemoryPropertyFlags
	 */
	public int preferred() {
		return this.preferred;
	}

	/**
	 * The flags a memory type should not have.
	 * @return VkMemoryPropertyFlags
	 */
	public int avoided() {
		return this.avoided;
	}

	/**
	 * How far a memory type is from what the use wants: 0 is the best.
	 * @param flags the VkMemoryPropertyFlags of the type, which has the required ones
	 * @return the preferred flags it misses plus the avoided flags it has
	 */
	int score(final int flags) {
		return Integer.bitCount(this.preferred & ~flags) + Integer.bitCount(this.avoided & flags);
	}
}
