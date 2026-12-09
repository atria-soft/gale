package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;
import org.atriasoft.gale.render.vk.BlockAllocator.Dedication;
import org.atriasoft.gale.render.vk.BlockAllocator.Heap;
import org.atriasoft.gale.render.vk.BlockAllocator.MemoryType;
import org.atriasoft.gale.render.vk.BlockAllocator.Request;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkBufferMemoryRequirementsInfo2;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkImageMemoryRequirementsInfo2;
import org.atriasoft.gale.render.vk.ffi.VkMemoryAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkMemoryDedicatedAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkMemoryDedicatedRequirements;
import org.atriasoft.gale.render.vk.ffi.VkMemoryHeap;
import org.atriasoft.gale.render.vk.ffi.VkMemoryRequirements;
import org.atriasoft.gale.render.vk.ffi.VkMemoryRequirements2;
import org.atriasoft.gale.render.vk.ffi.VkMemoryType;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryBudgetPropertiesEXT;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties2;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Vulkan side of the memory (RENDER_VULKAN.md section 4): the {@link BlockAllocator} on the memory types and heaps of
 * the device and its source (vkAllocateMemory, vkMapMemory once for a mapped block, vkUnmapMemory and vkFreeMemory, the
 * heap budget of VK_EXT_memory_budget when the device has it), the binding of buffers and images, and the buffers of host
 * memory of the staging and the readback. A mapped memory is seen through a segment of an arena of its own, closed when it
 * is freed: a stale slice throws instead of writing into freed memory. Render thread only.
 */
final class VkMemory implements BlockAllocator.Source {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkMemory.class);
	/** Share of maxMemoryAllocationCount above which a warning is logged, once. */
	private static final double COUNT_WARNING = 0.9;

	/**
	 * A buffer in mapped, coherent host memory: staging (TRANSFER_SRC) or readback (TRANSFER_DST).
	 * @param buffer the VkBuffer
	 * @param allocation its memory
	 * @param memory its bytes, mapped
	 */
	record HostBuffer(long buffer, Allocation allocation, MemorySegment memory) {
	}

	/** A mapped VkDeviceMemory: the arena of its segment, closed before it is unmapped. */
	private record Mapping(Arena arena, MemorySegment memory) {
	}

	private final VulkanDevice device;
	private final VkDeviceFunctions vk;
	private final BlockAllocator allocator;
	private final Map<Long, Mapping> mappings = new HashMap<>();
	private final boolean budgetExtension;
	private final long maxAllocations;
	private int memoryObjects;
	private long allocateCalls;
	private boolean countWarned;
	private String exhaustion;
	private boolean forceDedicated;

	/**
	 * Read the memory types and heaps of a device.
	 * @param device the device
	 */
	VkMemory(final VulkanDevice device) {
		this.device = device;
		this.vk = device.functions();
		this.budgetExtension = device.extensions().contains(Vk.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME);
		this.maxAllocations = device.gpu().limits().maxMemoryAllocationCount();
		final List<MemoryType> types = new ArrayList<>();
		final List<Heap> heaps = new ArrayList<>();
		try (VkScratch.Mark mark = device.scratch().mark()) {
			final MemorySegment properties2 = VkPhysicalDeviceMemoryProperties2.allocate(device.scratch());
			device.instance().functions().vkGetPhysicalDeviceMemoryProperties2(device.physicalDevice(), properties2);
			final MemorySegment properties = VkPhysicalDeviceMemoryProperties2.memoryProperties(properties2);
			for (int i = 0; i < VkPhysicalDeviceMemoryProperties.memoryTypeCount(properties); i++) {
				final MemorySegment type = VkPhysicalDeviceMemoryProperties.memoryTypes(properties, i);
				types.add(new MemoryType(VkMemoryType.propertyFlags(type), VkMemoryType.heapIndex(type)));
			}
			for (int i = 0; i < VkPhysicalDeviceMemoryProperties.memoryHeapCount(properties); i++) {
				final MemorySegment heap = VkPhysicalDeviceMemoryProperties.memoryHeaps(properties, i);
				heaps.add(new Heap(VkMemoryHeap.size(heap), VkMemoryHeap.flags(heap)));
			}
		}
		this.allocator = new BlockAllocator(types, heaps, this);
	}

	@Override
	public long allocate(final int type, final long size, final boolean mapped, final String label) {
		return this.allocateMemory(type, size, mapped, label, false, 0);
	}

	@Override
	public long allocateDedicated(final int type, final long size, final boolean mapped, final String label, final boolean linear, final long object) {
		return this.allocateMemory(type, size, mapped, label, linear, object);
	}

	@Override
	public String exhaustion() {
		return this.exhaustion;
	}

	/**
	 * vkAllocateMemory, with the dedicated allocation info when {@code object} is not 0. Returns 0 when the memory of the heap or the
	 * count of VkDeviceMemory the device allows (maxMemoryAllocationCount, or VK_ERROR_TOO_MANY_OBJECTS) is exhausted: the allocator
	 * gives the empty blocks back and asks once more before it gives up with a RenderException.
	 */
	private long allocateMemory(final int type, final long size, final boolean mapped, final String label, final boolean linear, final long object) {
		final MemorySegment dev = this.device.handle();
		this.exhaustion = null;
		if (this.memoryObjects >= this.maxAllocations) {
			this.exhaustion = "the device allows " + this.maxAllocations + " VkDeviceMemory (maxMemoryAllocationCount) and gale holds " + this.memoryObjects;
			return 0;
		}
		if (!this.countWarned && this.memoryObjects + 1 > this.maxAllocations * VkMemory.COUNT_WARNING) {
			this.countWarned = true;
			LOGGER.warn("gale holds {} VkDeviceMemory, above {} % of the {} the device allows (maxMemoryAllocationCount): many dedicated allocations?", this.memoryObjects + 1,
					Math.round(VkMemory.COUNT_WARNING * 100), this.maxAllocations);
		}
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkMemoryAllocateInfo.allocate(this.device.scratch());
			VkMemoryAllocateInfo.allocationSize(info, size);
			VkMemoryAllocateInfo.memoryTypeIndex(info, type);
			if (object != 0) {
				final MemorySegment dedicated = VkMemoryDedicatedAllocateInfo.allocate(this.device.scratch());
				if (linear) {
					VkMemoryDedicatedAllocateInfo.buffer(dedicated, object);
				} else {
					VkMemoryDedicatedAllocateInfo.image(dedicated, object);
				}
				Vk.chain(info, dedicated);
			}
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			this.allocateCalls++;
			final int result = this.vk.vkAllocateMemory(dev, info, MemorySegment.NULL, out);
			if (result == Vk.VK_ERROR_TOO_MANY_OBJECTS) {
				this.exhaustion = "VK_ERROR_TOO_MANY_OBJECTS: the device allows " + this.maxAllocations + " VkDeviceMemory (maxMemoryAllocationCount), gale holds "
						+ this.memoryObjects;
				return 0;
			}
			if (VkMemory.outOfMemory(result)) {
				return 0;
			}
			VkErrors.check(result, label, "vkAllocateMemory");
			final long memory = out.get(ValueLayout.JAVA_LONG, 0);
			boolean held = true;
			try {
				// a validation error made fatal, or a failed mapping: the memory made above must not stay behind
				this.device.instance().raiseIfFatal("vkAllocateMemory");
				if (mapped) {
					final MemorySegment pointer = this.device.scratch().allocate(ValueLayout.ADDRESS);
					final int mapResult = this.vk.vkMapMemory(dev, memory, 0, Vk.VK_WHOLE_SIZE, 0, pointer);
					if (mapResult != Vk.VK_SUCCESS) {
						this.vk.vkFreeMemory(dev, memory, MemorySegment.NULL);
						held = false;
						if (VkMemory.outOfMemory(mapResult)) {
							return 0;
						}
						throw VkErrors.error(mapResult, label, "vkMapMemory");
					}
					final Arena arena = Arena.ofShared();
					this.mappings.put(memory, new Mapping(arena, pointer.get(ValueLayout.ADDRESS, 0).reinterpret(size, arena, null)));
				}
				this.device.name(Vk.VK_OBJECT_TYPE_DEVICE_MEMORY, memory, label);
			} catch (final RuntimeException | Error e) {
				if (held) {
					final Mapping mapping = this.mappings.remove(memory);
					if (mapping != null) {
						mapping.arena().close();
						this.vk.vkUnmapMemory(dev, memory);
					}
					this.vk.vkFreeMemory(dev, memory, MemorySegment.NULL);
				}
				throw e;
			}
			this.memoryObjects++;
			return memory;
		}
	}

	private static boolean outOfMemory(final int result) {
		return result == Vk.VK_ERROR_OUT_OF_DEVICE_MEMORY || result == Vk.VK_ERROR_OUT_OF_HOST_MEMORY;
	}

	@Override
	public void free(final long memory) {
		final Mapping mapping = this.mappings.remove(memory);
		if (mapping != null) {
			mapping.arena().close();
			this.vk.vkUnmapMemory(this.device.handle(), memory);
		}
		this.vk.vkFreeMemory(this.device.handle(), memory, MemorySegment.NULL);
		this.memoryObjects--;
	}

	@Override
	public long budget(final int heap) {
		if (!this.budgetExtension) {
			return -1;
		}
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment properties2 = VkPhysicalDeviceMemoryProperties2.allocate(this.device.scratch());
			final MemorySegment budget = VkPhysicalDeviceMemoryBudgetPropertiesEXT.allocate(this.device.scratch());
			Vk.chain(properties2, budget);
			this.device.instance().functions().vkGetPhysicalDeviceMemoryProperties2(this.device.physicalDevice(), properties2);
			return VkPhysicalDeviceMemoryBudgetPropertiesEXT.heapBudget(budget, heap);
		}
	}

	/**
	 * Give memory to a buffer and bind it. The memory is the buffer's alone when the driver requires it
	 * (VkMemoryDedicatedRequirements).
	 * @param buffer the VkBuffer
	 * @param use what the memory is for
	 * @param label the object, for the messages
	 * @return the allocation, to {@link #free(Allocation)} after the buffer is destroyed
	 */
	Allocation bindBuffer(final long buffer, final MemoryUse use, final String label) {
		return this.bind(true, buffer, use, false, label);
	}

	/**
	 * Give memory to an optimal image and bind it. The memory is the image's alone when the driver requires it, or prefers it and the
	 * image is a render target (VkMemoryDedicatedRequirements).
	 * @param image the VkImage
	 * @param use what the memory is for
	 * @param renderTarget whether the image is an attachment: a driver that prefers a dedicated allocation is followed
	 * @param label the object, for the messages
	 * @return the allocation, to {@link #free(Allocation)} after the image is destroyed
	 */
	Allocation bindImage(final long image, final MemoryUse use, final boolean renderTarget, final String label) {
		return this.bind(false, image, use, renderTarget, label);
	}

	/** Checks only: every object is taken as one whose driver requires a dedicated allocation, to run VkMemoryDedicatedAllocateInfo under the validation layer. */
	void forceDedicated(final boolean force) {
		this.forceDedicated = force;
	}

	private Allocation bind(final boolean buffer, final long object, final MemoryUse use, final boolean renderTarget, final String label) {
		final Allocation allocation;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = buffer ? VkBufferMemoryRequirementsInfo2.allocate(this.device.scratch())
					: VkImageMemoryRequirementsInfo2.allocate(this.device.scratch());
			final MemorySegment requirements2 = VkMemoryRequirements2.allocate(this.device.scratch());
			final MemorySegment dedicated = VkMemoryDedicatedRequirements.allocate(this.device.scratch());
			Vk.chain(requirements2, dedicated);
			if (buffer) {
				VkBufferMemoryRequirementsInfo2.buffer(info, object);
				this.vk.vkGetBufferMemoryRequirements2(this.device.handle(), info, requirements2);
			} else {
				VkImageMemoryRequirementsInfo2.image(info, object);
				this.vk.vkGetImageMemoryRequirements2(this.device.handle(), info, requirements2);
			}
			final MemorySegment requirements = VkMemoryRequirements2.memoryRequirements(requirements2);
			final boolean requires = this.forceDedicated || VkMemoryDedicatedRequirements.requiresDedicatedAllocation(dedicated) != Vk.VK_FALSE;
			final boolean prefers = VkMemoryDedicatedRequirements.prefersDedicatedAllocation(dedicated) != Vk.VK_FALSE;
			final Dedication dedication = requires ? Dedication.REQUIRED : prefers && renderTarget ? Dedication.PREFERRED : Dedication.NONE;
			allocation = this.allocator.allocate(new Request(label, VkMemoryRequirements.size(requirements), VkMemoryRequirements.alignment(requirements),
					VkMemoryRequirements.memoryTypeBits(requirements), use, buffer, dedication, object));
		}
		try {
			final int result = buffer ? this.vk.vkBindBufferMemory(this.device.handle(), object, allocation.memory(), allocation.offset())
					: this.vk.vkBindImageMemory(this.device.handle(), object, allocation.memory(), allocation.offset());
			VkErrors.check(result, label, buffer ? "vkBindBufferMemory" : "vkBindImageMemory");
		} catch (final RuntimeException e) {
			this.allocator.free(allocation);
			throw e;
		}
		return allocation;
	}

	/**
	 * The bytes of a mapped allocation.
	 * @param allocation a linear allocation in coherent host-visible memory
	 * @return its bytes, valid until its memory is freed
	 */
	MemorySegment mapped(final Allocation allocation) {
		final Mapping mapping = this.mappings.get(allocation.memory());
		if (mapping == null) {
			throw new IllegalStateException(allocation + " is not in mapped memory");
		}
		return mapping.memory().asSlice(allocation.offset(), allocation.size());
	}

	/**
	 * Give an allocation back (after the object it backs is destroyed).
	 * @param allocation the allocation
	 */
	void free(final Allocation allocation) {
		this.allocator.free(allocation);
	}

	/**
	 * A buffer in mapped, coherent host memory.
	 * @param size its size
	 * @param usage its VkBufferUsageFlags
	 * @param use STAGING or READBACK
	 * @param label what it is for
	 * @return the buffer, to {@link #destroyHostBuffer} once the GPU is done with it
	 */
	HostBuffer createHostBuffer(final long size, final int usage, final MemoryUse use, final String label) {
		final MemorySegment dev = this.device.handle();
		final long buffer;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkBufferCreateInfo.allocate(this.device.scratch());
			VkBufferCreateInfo.size(info, size);
			VkBufferCreateInfo.usage(info, usage);
			VkBufferCreateInfo.sharingMode(info, Vk.VK_SHARING_MODE_EXCLUSIVE);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.vk.vkCreateBuffer(dev, info, MemorySegment.NULL, out), label, "vkCreateBuffer");
			buffer = out.get(ValueLayout.JAVA_LONG, 0);
		}
		final CleanupStack cleanup = new CleanupStack();
		try {
			cleanup.push("the buffer", () -> this.vk.vkDestroyBuffer(dev, buffer, MemorySegment.NULL));
			this.device.instance().raiseIfFatal("vkCreateBuffer");
			final Allocation allocation = this.bindBuffer(buffer, use, label);
			cleanup.push("its memory", () -> this.allocator.free(allocation));
			if (!allocation.mapped()) {
				throw new RenderException(label, "the memory of a " + use + " buffer is not mapped (memory type " + allocation.memoryType() + ")", "");
			}
			this.device.name(Vk.VK_OBJECT_TYPE_BUFFER, buffer, label);
			return new HostBuffer(buffer, allocation, this.mapped(allocation));
		} catch (final RuntimeException | Error e) {
			cleanup.unwind(e);
			throw e;
		}
	}

	/**
	 * Destroy a host buffer and give its memory back. The GPU must be done with it.
	 * @param buffer the buffer
	 */
	void destroyHostBuffer(final HostBuffer buffer) {
		this.vk.vkDestroyBuffer(this.device.handle(), buffer.buffer(), MemorySegment.NULL);
		this.allocator.free(buffer.allocation());
	}

	/**
	 * The allocator.
	 * @return it
	 */
	BlockAllocator allocator() {
		return this.allocator;
	}

	/**
	 * Number of VkDeviceMemory alive.
	 * @return the count
	 */
	int memoryObjects() {
		return this.memoryObjects;
	}

	/**
	 * Number of calls to vkAllocateMemory so far (a sub-allocation makes none).
	 * @return the count
	 */
	long allocateCalls() {
		return this.allocateCalls;
	}

	/**
	 * Give back the empty blocks but one per pool.
	 * @return the number given back
	 */
	int trim() {
		return this.allocator.trim();
	}

	/**
	 * Free every VkDeviceMemory (the objects are destroyed already).
	 * @return the number of allocations that were still held
	 */
	int close() {
		return this.allocator.close();
	}
}
