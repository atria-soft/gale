package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.DeferredDeletions;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.RenderThreadGuard;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.UploadTracker;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.VkUploads.Batch;
import org.atriasoft.gale.render.vk.VkUploads.BufferCopy;
import org.atriasoft.gale.render.vk.VkUploads.ImageCopy;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkCommandBufferAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkCommandBufferBeginInfo;
import org.atriasoft.gale.render.vk.ffi.VkCommandPoolCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkFormatProperties;
import org.atriasoft.gale.render.vk.ffi.VkFormatProperties2;
import org.atriasoft.gale.render.vk.ffi.VkImageCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkImageViewCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSamplerCreateInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Vulkan {@link RenderDevice} (RENDER_VULKAN.md sections 4 and 6), as far as lot R6.2: buffers, textures and their
 * views, samplers, uploads, deferred destruction and the capabilities. The frames and the window come with R6.3, the
 * programs and pipelines with R6.4, the resource sets with R6.5: until then those calls throw a {@link RenderException}
 * that names the lot.
 * <p>
 * Memory: {@link VkMemory} and its {@link BlockAllocator}. An upload (the content of a STATIC buffer included) takes a
 * staging buffer in host memory, filled at once, and its copy waits ({@link VkUploads}), as does the move of a new texture
 * to its resting layout. R6.3 records what waits at the next beginFrame; until then {@link #flushUploads()} submits it and
 * waits for the queue, and so does any upload that brings more than {@link VkUploads#IMMEDIATE_BYTES} waiting (a big
 * load). destroyLater queues the object; it goes {@code framesInFlight} frames later (R6.3), or at {@link #collectIdle()},
 * or when the device closes.
 * <p>
 * Render thread: the thread that makes the device; {@link #capabilities()}, {@link #destroyLater} and
 * {@link #deferDestruction} from any thread. {@link #close()} and {@link #abandon()} refuse every later call at once, from
 * any thread, but the Vulkan objects (the device, its memory, the pool of the uploads, the instance when asked) are
 * destroyed on the render thread only: at once when the call runs there, else by the next {@link #close()} on that thread,
 * or by the next call of the device on it (RENDER_API.md section 2.1, "Fermer et abandonner"). Nothing owned by the render
 * thread (the waiting uploads, the memory) is touched from another one.
 */
public final class VkRenderDevice implements RenderDevice {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkRenderDevice.class);
	private static final String LABEL = "vulkan";

	private record Retired(VulkanObject object, long frame) {
	}

	private final VulkanDevice device;
	private final boolean closesInstance;
	private final VkCapabilities.Result formats;
	private final DeviceCapabilities caps;
	private final RenderThreadGuard guard = new RenderThreadGuard();
	private final UploadTracker uploads = new UploadTracker();
	private final VkMemory memory;
	private final VkUploads pending = new VkUploads();
	private final Set<VulkanObject> live = ConcurrentHashMap.newKeySet();
	private final ConcurrentLinkedQueue<Retired> retired = new ConcurrentLinkedQueue<>();
	/** What the device deletes for others (deferDestruction). */
	private final DeferredDeletions deletions = new DeferredDeletions();
	private final Map<SamplerDesc, VulkanSampler> samplers = new ConcurrentHashMap<>();
	private final Object lifecycleLock = new Object();
	private volatile long lastBegun;
	/** Set once, by the first close() or abandon(), from any thread: every later call is refused. */
	private volatile boolean closed;
	/** Whether the first of them was abandon(): what waits for the frames is forgotten, not run (guarded by lifecycleLock). */
	private boolean abandoned;
	/** Whether the Vulkan objects are destroyed (guarded by lifecycleLock; the work is done on the render thread). */
	private boolean tornDown;
	private long uploadPool;
	private MemorySegment uploadCommands;
	private int submissions;

	/**
	 * A render device on a Vulkan device, which it owns from now on: {@link #close()} closes it (and its instance when asked).
	 * The calling thread becomes the render thread. Nothing is created in Vulkan here (the formats and the memory types are
	 * read): a failure leaves the device to the caller.
	 * @param device the device
	 * @param closesInstance whether {@link #close()} closes the instance after the device
	 */
	public VkRenderDevice(final VulkanDevice device, final boolean closesInstance) {
		this.device = Objects.requireNonNull(device, "device");
		this.closesInstance = closesInstance;
		this.formats = VkCapabilities.of(device.gpu(), this::optimalFeatures);
		this.caps = this.formats.capabilities();
		for (final String substitution : this.formats.substitutions()) {
			LOGGER.info(substitution);
		}
		this.memory = new VkMemory(device);
	}

	private int optimalFeatures(final int vkFormat) {
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment properties2 = VkFormatProperties2.allocate(this.device.scratch());
			this.device.instance().functions().vkGetPhysicalDeviceFormatProperties2(this.device.physicalDevice(), vkFormat, properties2);
			return VkFormatProperties.optimalTilingFeatures(VkFormatProperties2.formatProperties(properties2));
		}
	}

	/**
	 * The Vulkan device.
	 * @return it
	 */
	VulkanDevice raw() {
		return this.device;
	}

	/**
	 * The memory of the device.
	 * @return it
	 */
	VkMemory memory() {
		return this.memory;
	}

	/**
	 * The VkFormat of a format of the API on this device (DEPTH24 may be D32_SFLOAT, decision V8).
	 * @param format the format
	 * @return the VkFormat
	 */
	int vkFormat(final TextureFormat format) {
		return this.formats.vkFormats().get(format);
	}

	@Override
	public DeviceCapabilities capabilities() {
		return this.caps;
	}

	private void requireUsable(final String operation) {
		this.guard.require(operation);
		if (this.closed) {
			// closed or abandoned from another thread: the render thread finishes it here, at its first call
			this.teardown();
			throw new IllegalStateException(operation + ": the device is closed");
		}
	}

	/** The call of a later lot. */
	private RenderException notYet(final String operation, final String lot) {
		this.requireUsable(operation);
		return new RenderException(VkRenderDevice.LABEL, operation + ": not before lot " + lot + " of the Vulkan backend (RENDER_VULKAN.md section 9)", "");
	}

	/**
	 * Refuse an object that is not one of this device (or null).
	 * @param object the object
	 * @param what what it is used for, for the message
	 */
	void owned(final GpuObject object, final String what) {
		if (!(object instanceof final VulkanObject own) || own.owner() != this) {
			throw new IllegalArgumentException(what + ": " + object + " does not belong to this device");
		}
	}

	private <T extends VulkanObject> T track(final T object) {
		// an object made while another thread closes the device is released with the others by the teardown
		this.live.add(object);
		return object;
	}

	/** Refuse data whose arena was closed: it would be read after it is freed. */
	private static void requireReadable(final MemorySegment data) {
		if (data != null && !data.scope().isAlive()) {
			throw new IllegalStateException("the memory segment of the data is closed (its arena was closed before the upload)");
		}
	}

	@Override
	public GpuBuffer createBuffer(final BufferDesc desc, final MemorySegment initialData) {
		this.requireUsable("createBuffer");
		RenderRules.checkBuffer(this.caps, desc, initialData);
		VkRenderDevice.requireReadable(initialData);
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		final long handle;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkBufferCreateInfo.allocate(this.device.scratch());
			VkBufferCreateInfo.size(info, desc.size());
			VkBufferCreateInfo.usage(info, VkFormats.bufferUsage(desc.usage()));
			VkBufferCreateInfo.sharingMode(info, Vk.VK_SHARING_MODE_EXCLUSIVE);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateBuffer(dev, info, MemorySegment.NULL, out), desc.label(), "vkCreateBuffer");
			handle = out.get(ValueLayout.JAVA_LONG, 0);
		}
		final CleanupStack cleanup = new CleanupStack();
		try {
			cleanup.push("the buffer", () -> vk.vkDestroyBuffer(dev, handle, MemorySegment.NULL));
			this.device.instance().raiseIfFatal("vkCreateBuffer");
			final Allocation allocation = this.memory.bindBuffer(handle, MemoryUse.GPU, desc.label());
			cleanup.push("its memory", () -> this.memory.free(allocation));
			this.device.name(Vk.VK_OBJECT_TYPE_BUFFER, handle, desc.label());
			final VulkanBuffer buffer = new VulkanBuffer(this, desc, handle, allocation);
			if (initialData != null && initialData.byteSize() > 0) {
				this.stage(buffer, 0, initialData);
			}
			return this.track(buffer);
		} catch (final RuntimeException | Error e) {
			cleanup.unwind(e);
			throw e;
		}
	}

	@Override
	public GpuTexture createTexture(final TextureDesc desc) {
		this.requireUsable("createTexture");
		RenderRules.checkTexture(this.caps, desc);
		final int vkFormat = this.formats.vkFormats().get(desc.format());
		final int needed = VkFormats.features(desc.usage());
		final int has = this.formats.features().get(desc.format());
		if ((has & needed) != needed) {
			throw new RenderException(desc.label(), desc.format() + " (" + VkFormats.name(vkFormat) + ") cannot be " + desc.usage()
					+ " on this device: optimal tiling features 0x" + Integer.toHexString(has) + ", 0x" + Integer.toHexString(needed & ~has) + " missing", "");
		}
		final int sampleCounts = VkCapabilities.sampleCounts(this.device.gpu().limits(), desc.format().isDepth());
		if ((sampleCounts & desc.samples()) == 0) {
			throw new RenderException(desc.label(), desc.samples() + " samples: this device has the counts 0x" + Integer.toHexString(sampleCounts)
					+ " for a " + (desc.format().isDepth() ? "depth" : "colour") + " target", "");
		}
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		final int levels = desc.levelCount();
		final long image;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkImageCreateInfo.allocate(this.device.scratch());
			VkImageCreateInfo.flags(info, desc.kind() == TextureKind.CUBE ? Vk.VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0);
			VkImageCreateInfo.imageType(info, Vk.VK_IMAGE_TYPE_2D);
			VkImageCreateInfo.format(info, vkFormat);
			VkExtent3D.width(VkImageCreateInfo.extent(info), desc.width());
			VkExtent3D.height(VkImageCreateInfo.extent(info), desc.height());
			VkExtent3D.depth(VkImageCreateInfo.extent(info), 1);
			VkImageCreateInfo.mipLevels(info, levels);
			VkImageCreateInfo.arrayLayers(info, desc.layers());
			// the bit of a sample count is the count
			VkImageCreateInfo.samples(info, desc.samples());
			VkImageCreateInfo.tiling(info, Vk.VK_IMAGE_TILING_OPTIMAL);
			VkImageCreateInfo.usage(info, VkFormats.imageUsage(desc.usage()));
			VkImageCreateInfo.sharingMode(info, Vk.VK_SHARING_MODE_EXCLUSIVE);
			VkImageCreateInfo.initialLayout(info, Vk.VK_IMAGE_LAYOUT_UNDEFINED);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateImage(dev, info, MemorySegment.NULL, out), desc.label(), "vkCreateImage");
			image = out.get(ValueLayout.JAVA_LONG, 0);
		}
		final CleanupStack cleanup = new CleanupStack();
		try {
			cleanup.push("the image", () -> vk.vkDestroyImage(dev, image, MemorySegment.NULL));
			this.device.instance().raiseIfFatal("vkCreateImage");
			final boolean target = desc.usage().contains(TextureUsage.COLOR_TARGET) || desc.usage().contains(TextureUsage.DEPTH_TARGET);
			final Allocation allocation = this.memory.bindImage(image, MemoryUse.GPU, target, desc.label());
			cleanup.push("its memory", () -> this.memory.free(allocation));
			this.device.name(Vk.VK_OBJECT_TYPE_IMAGE, image, desc.label());
			long sampledView = 0;
			if (desc.usage().contains(TextureUsage.SAMPLED)) {
				final long view = this.createView(image, VkFormats.viewType(desc.kind()), vkFormat, VkFormats.readAspect(vkFormat), 0, levels, 0, desc.layers(),
						desc.label() + " sampled");
				cleanup.push("its view", () -> vk.vkDestroyImageView(dev, view, MemorySegment.NULL));
				sampledView = view;
			}
			final VulkanTexture texture = new VulkanTexture(this, desc, vkFormat, image, allocation, sampledView);
			this.pending.fresh(texture);
			return this.track(texture);
		} catch (final RuntimeException | Error e) {
			cleanup.unwind(e);
			throw e;
		}
	}

	/**
	 * Make a view of an image.
	 * @param image the VkImage
	 * @param viewType its VkImageViewType
	 * @param vkFormat the format of the image
	 * @param aspects the aspects seen
	 * @param baseLevel first level
	 * @param levels number of levels
	 * @param baseLayer first layer
	 * @param layers number of layers
	 * @param label its name for the debug tools
	 * @return the VkImageView
	 */
	long createView(final long image, final int viewType, final int vkFormat, final int aspects, final int baseLevel, final int levels, final int baseLayer,
			final int layers, final String label) {
		this.guard.require("view");
		final long view;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkImageViewCreateInfo.allocate(this.device.scratch());
			VkImageViewCreateInfo.image(info, image);
			VkImageViewCreateInfo.viewType(info, viewType);
			VkImageViewCreateInfo.format(info, vkFormat);
			final MemorySegment range = VkImageViewCreateInfo.subresourceRange(info);
			VkImageSubresourceRange.aspectMask(range, aspects);
			VkImageSubresourceRange.baseMipLevel(range, baseLevel);
			VkImageSubresourceRange.levelCount(range, levels);
			VkImageSubresourceRange.baseArrayLayer(range, baseLayer);
			VkImageSubresourceRange.layerCount(range, layers);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.device.functions().vkCreateImageView(this.device.handle(), info, MemorySegment.NULL, out), label, "vkCreateImageView");
			view = out.get(ValueLayout.JAVA_LONG, 0);
		}
		this.device.instance().raiseIfFatal("vkCreateImageView");
		this.device.name(Vk.VK_OBJECT_TYPE_IMAGE_VIEW, view, label);
		return view;
	}

	@Override
	public Sampler sampler(final SamplerDesc desc) {
		this.requireUsable("sampler");
		RenderRules.checkSampler(this.caps, desc);
		return this.samplers.computeIfAbsent(desc, this::createSampler);
	}

	private VulkanSampler createSampler(final SamplerDesc desc) {
		final long handle;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkSamplerCreateInfo.allocate(this.device.scratch());
			VkSamplerCreateInfo.magFilter(info, VkFormats.filter(desc.magFilter()));
			VkSamplerCreateInfo.minFilter(info, VkFormats.filter(desc.minFilter()));
			VkSamplerCreateInfo.mipmapMode(info, VkFormats.mipmapMode(desc.mipFilter()));
			VkSamplerCreateInfo.addressModeU(info, VkFormats.addressMode(desc.wrapU()));
			VkSamplerCreateInfo.addressModeV(info, VkFormats.addressMode(desc.wrapV()));
			VkSamplerCreateInfo.addressModeW(info, VkFormats.addressMode(desc.wrapW()));
			// checkSampler kept the anisotropy within the capabilities: above 1 only with samplerAnisotropy enabled
			VkSamplerCreateInfo.anisotropyEnable(info, desc.maxAnisotropy() > 1f ? Vk.VK_TRUE : Vk.VK_FALSE);
			VkSamplerCreateInfo.maxAnisotropy(info, desc.maxAnisotropy());
			if (desc.compare() != null) {
				VkSamplerCreateInfo.compareEnable(info, Vk.VK_TRUE);
				VkSamplerCreateInfo.compareOp(info, VkFormats.compareOp(desc.compare()));
			}
			VkSamplerCreateInfo.minLod(info, 0f);
			VkSamplerCreateInfo.maxLod(info, VkFormats.maxLod(desc.mipFilter()));
			VkSamplerCreateInfo.borderColor(info, VkFormats.borderColor(desc.border()));
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.device.functions().vkCreateSampler(this.device.handle(), info, MemorySegment.NULL, out), "sampler", "vkCreateSampler");
			handle = out.get(ValueLayout.JAVA_LONG, 0);
		}
		this.device.instance().raiseIfFatal("vkCreateSampler");
		this.device.name(Vk.VK_OBJECT_TYPE_SAMPLER, handle, "sampler " + desc);
		return new VulkanSampler(desc, handle);
	}

	@Override
	public ShaderProgram loadProgram(final Uri vertex, final Uri fragment) {
		throw this.notYet("loadProgram", "R6.4");
	}

	@Override
	public Pipeline pipeline(final PipelineState state, final String label) {
		throw this.notYet("pipeline", "R6.4");
	}

	@Override
	public ResourceSet createResourceSet(final SetLayout layout, final List<ResourceBinding> bindings) {
		throw this.notYet("createResourceSet", "R6.5");
	}

	@Override
	public void upload(final GpuBuffer target, final long offset, final MemorySegment data) {
		this.requireUsable("upload");
		this.owned(target, "upload");
		VkRenderDevice.requireReadable(data);
		RenderRules.checkBufferUpload(this.uploads, target, offset, data);
		if (data.byteSize() > 0) {
			this.stage((VulkanBuffer) target, offset, data);
		}
	}

	@Override
	public void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels) {
		this.requireUsable("upload");
		this.owned(target, "upload");
		VkRenderDevice.requireReadable(pixels);
		RenderRules.checkTextureUpload(this.uploads, target, region, pixels);
		final HostBuffer staging = this.staging(pixels, target.label());
		this.waiting(new ImageCopy((VulkanTexture) target, region, staging));
	}

	/** A staging buffer holding a copy of the data. */
	private HostBuffer staging(final MemorySegment data, final String label) {
		final HostBuffer staging = this.memory.createHostBuffer(data.byteSize(), Vk.VK_BUFFER_USAGE_TRANSFER_SRC_BIT, MemoryUse.STAGING, label + " staging");
		MemorySegment.copy(data, 0, staging.memory(), 0, data.byteSize());
		return staging;
	}

	private void stage(final VulkanBuffer target, final long offset, final MemorySegment data) {
		final HostBuffer staging = this.staging(data, target.label());
		this.waiting(new BufferCopy(target, offset, data.byteSize(), staging));
	}

	/** Queue a copy; above IMMEDIATE_BYTES waiting, everything is submitted now (a big load, outside a frame). */
	private void waiting(final VkUploads.Copy copy) {
		this.pending.add(copy);
		if (this.pending.bytes() > VkUploads.IMMEDIATE_BYTES) {
			this.flushUploads();
		}
	}

	/**
	 * Submit what waits (copies, new textures to their resting layout) and wait for the queue: the uploads outside a frame
	 * until R6.3 records them at beginFrame, and a big load at any time (RENDER_VULKAN.md section 4.4). Render thread, outside a
	 * frame.
	 */
	void flushUploads() {
		this.guard.require("flushUploads");
		if (this.pending.isEmpty()) {
			return;
		}
		final Batch batch = this.pending.take();
		boolean idle = false;
		try {
			final VkUploads.Plan plan = VkUploads.plan(batch);
			final MemorySegment commandBuffer = this.uploadCommandBuffer();
			try (VkScratch.Mark mark = this.device.scratch().mark()) {
				final MemorySegment begin = VkCommandBufferBeginInfo.allocate(this.device.scratch());
				VkCommandBufferBeginInfo.flags(begin, Vk.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
				VkErrors.check(this.device.functions().vkBeginCommandBuffer(commandBuffer, begin), VkRenderDevice.LABEL, "vkBeginCommandBuffer");
			}
			VkUploads.record(plan, this.device.functions(), commandBuffer, this.device.scratch());
			VkErrors.check(this.device.functions().vkEndCommandBuffer(commandBuffer), VkRenderDevice.LABEL, "vkEndCommandBuffer");
			this.device.submitAndWaitIdle(new MemorySegment[] { commandBuffer });
			idle = true;
			this.submissions++;
			// only now: a recording or a submission that failed leaves the layouts as they were
			for (final VulkanTexture texture : plan.touched()) {
				texture.layoutReached();
			}
		} finally {
			if (!idle) {
				// a failure after the submission: the GPU may still read the staging
				this.device.functions().vkDeviceWaitIdle(this.device.handle());
			}
			for (final HostBuffer staging : batch.staging()) {
				this.memory.destroyHostBuffer(staging);
			}
		}
	}

	/** The command buffer of the uploads outside a frame: its pool is made on first use, reset before each later use. */
	private MemorySegment uploadCommandBuffer() {
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		if (this.uploadPool != 0) {
			VkErrors.check(vk.vkResetCommandPool(dev, this.uploadPool, 0), VkRenderDevice.LABEL, "vkResetCommandPool");
			return this.uploadCommands;
		}
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(this.device.scratch());
			VkCommandPoolCreateInfo.flags(poolInfo, Vk.VK_COMMAND_POOL_CREATE_TRANSIENT_BIT);
			VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, this.device.queueFamily());
			final MemorySegment handle = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateCommandPool(dev, poolInfo, MemorySegment.NULL, handle), VkRenderDevice.LABEL, "vkCreateCommandPool");
			this.uploadPool = handle.get(ValueLayout.JAVA_LONG, 0);
			this.device.instance().raiseIfFatal("vkCreateCommandPool");
			this.device.name(Vk.VK_OBJECT_TYPE_COMMAND_POOL, this.uploadPool, "gale upload pool");
			final MemorySegment info = VkCommandBufferAllocateInfo.allocate(this.device.scratch());
			VkCommandBufferAllocateInfo.commandPool(info, this.uploadPool);
			VkCommandBufferAllocateInfo.level(info, Vk.VK_COMMAND_BUFFER_LEVEL_PRIMARY);
			VkCommandBufferAllocateInfo.commandBufferCount(info, 1);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.ADDRESS);
			VkErrors.check(vk.vkAllocateCommandBuffers(dev, info, out), VkRenderDevice.LABEL, "vkAllocateCommandBuffers");
			this.uploadCommands = out.get(ValueLayout.ADDRESS, 0);
		}
		return this.uploadCommands;
	}

	/**
	 * Destroy what destroyLater queued and run the deletions given by others, the GPU idle: R6.2's stand-in for the collection
	 * of beginFrame (R6.3), for the checks.
	 * What waits is submitted first (a copy may target an object queued since) and the upload rule starts again as at the end
	 * of a frame, then the empty blocks but one per pool are given back. Render thread, outside a frame.
	 */
	void collectIdle() {
		this.requireUsable("collectIdle");
		this.flushUploads();
		this.uploads.frameEnded();
		VkErrors.check(this.device.functions().vkDeviceWaitIdle(this.device.handle()), VkRenderDevice.LABEL, "vkDeviceWaitIdle");
		Retired entry = this.retired.poll();
		while (entry != null) {
			this.live.remove(entry.object());
			entry.object().release();
			entry = this.retired.poll();
		}
		this.deletions.runAll();
		this.memory.trim();
	}

	@Override
	public void setWindowSize(final int width, final int height) {
		throw this.notYet("setWindowSize", "R6.3");
	}

	@Override
	public Frame beginFrame() {
		throw this.notYet("beginFrame", "R6.3");
	}

	@Override
	public void destroyLater(final GpuObject object) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return; // release() at shutdown from another thread: everything is gone already
			}
			this.owned(object, "destroyLater");
			final VulkanObject own = (VulkanObject) object;
			if (!own.markDestroyed()) {
				throw new IllegalStateException("destroyLater: " + object + " is already destroyed");
			}
			this.retired.add(new Retired(own, this.lastBegun));
		}
	}

	@Override
	public boolean deferDestruction(final Runnable deletion) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return false; // a release at shutdown from another thread: the caller does it
			}
			this.deletions.add(deletion, this.lastBegun);
			return true;
		}
	}

	/**
	 * Number of objects made and not yet destroyed for good (those waiting in the destruction queue included).
	 * @return the count
	 */
	int liveObjectCount() {
		return this.live.size();
	}

	/**
	 * Number of objects whose destroyLater was called and whose destruction waits.
	 * @return the count
	 */
	int pendingDestroyCount() {
		return this.retired.size();
	}

	/**
	 * Number of uploads and new textures waiting for a submission.
	 * @return the count
	 */
	int pendingUploadCount() {
		return this.pending.size();
	}

	/**
	 * Number of submissions of the waiting uploads so far.
	 * @return the count
	 */
	int uploadSubmissions() {
		return this.submissions;
	}

	/**
	 * Number of samplers made (the cache).
	 * @return the count
	 */
	int samplerCount() {
		return this.samplers.size();
	}

	/**
	 * Refuse every later call, from any thread; then, on the render thread, wait for the GPU, destroy every object, the samplers,
	 * the pool of the uploads and the memory, run the deletions given by others, close the Vulkan device (and the instance when
	 * asked). From another thread nothing is destroyed here: the next {@code close()} on the render thread (or the next call of
	 * the device on it) does it, and the caller owes it that call.
	 */
	@Override
	public void close() {
		this.refuse(false);
		this.finish("closed");
	}

	/**
	 * The device is given up (RENDER_API.md section 2.1, "Fermer et abandonner"). Every later call is refused, from any thread, and
	 * what waits for the frames is forgotten. Unlike OpenGL, Vulkan has no context that may be gone or replaced: the handles stay
	 * valid whoever is current, so on the render thread the device is destroyed at once. From another thread nothing of the
	 * device is touched (its queue, its uploads and its memory belong to the render thread): the Vulkan objects wait for a
	 * {@link #close()} on the render thread, or for the next call of the device on it.
	 */
	@Override
	public void abandon() {
		this.refuse(true);
		this.finish("abandoned");
	}

	/** From any thread: the first close or abandon refuses the later calls and marks the objects destroyed (a flag, no Vulkan call). */
	private void refuse(final boolean abandon) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return;
			}
			this.closed = true;
			this.abandoned = abandon;
			for (final VulkanObject object : this.live) {
				object.markDestroyed();
			}
			this.retired.clear();
		}
		if (abandon) {
			// the deletions are forgotten (thread safe): the device holds nothing the caller still needs
			this.deletions.clear();
		}
	}

	/** On the render thread the teardown now, elsewhere a line that says who owes it. */
	private void finish(final String what) {
		if (this.guard.isRenderThread()) {
			this.teardown();
			return;
		}
		synchronized (this.lifecycleLock) {
			if (!this.tornDown) {
				LOGGER.info("The Vulkan device is {} off its render thread ({}): its calls are refused, the Vulkan objects are destroyed by the next close() on the render thread",
						what, Thread.currentThread().getName());
			}
		}
	}

	/** Render thread only, once: everything the device made. */
	private void teardown() {
		final List<VulkanObject> objects;
		final boolean runDeletions;
		synchronized (this.lifecycleLock) {
			if (this.tornDown) {
				return;
			}
			this.tornDown = true;
			objects = new ArrayList<>(this.live);
			for (final VulkanObject object : objects) {
				object.markDestroyed();
			}
			this.live.clear();
			this.retired.clear();
			runDeletions = !this.abandoned;
		}
		final Batch waiting = this.pending.take();
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		try {
			// the GPU first: nothing it may still use is destroyed under it
			vk.vkDeviceWaitIdle(dev);
			for (final HostBuffer staging : waiting.staging()) {
				this.memory.destroyHostBuffer(staging);
			}
			for (final VulkanObject object : objects) {
				try {
					object.release();
				} catch (final RuntimeException e) {
					LOGGER.error("The destruction of {} failed", object, e);
				}
			}
			for (final VulkanSampler sampler : this.samplers.values()) {
				vk.vkDestroySampler(dev, sampler.handle(), MemorySegment.NULL);
			}
			this.samplers.clear();
			if (this.uploadPool != 0) {
				vk.vkDestroyCommandPool(dev, this.uploadPool, MemorySegment.NULL);
				this.uploadPool = 0;
			}
			final int leaked = this.memory.close();
			if (leaked > 0) {
				LOGGER.warn("{} allocations of Vulkan memory were still held when the device closed", leaked);
			}
			// the deletions given by others: now, on the render thread (out of the lock: one may release more, refused now)
			if (runDeletions) {
				this.deletions.runAll();
			}
			this.deletions.clear();
		} finally {
			this.device.close();
			if (this.closesInstance) {
				this.device.instance().close();
			}
		}
	}
}
