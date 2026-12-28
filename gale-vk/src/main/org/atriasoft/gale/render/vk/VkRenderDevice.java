package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.diag.RenderAdvice;
import org.atriasoft.gale.diag.RenderReport;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DeferredDeletions;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameFences;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PassFormats;
import org.atriasoft.gale.render.PixelData;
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
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UploadTracker;
import org.atriasoft.gale.render.vk.BlockAllocator.Allocation;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.VkUploads.Batch;
import org.atriasoft.gale.render.vk.VkUploads.BufferCopy;
import org.atriasoft.gale.render.vk.VkUploads.ImageCopy;
import org.atriasoft.gale.render.vk.VkUploads.Staging;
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
import org.atriasoft.gale.window.VulkanSurface;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Vulkan {@link RenderDevice} (RENDER_VULKAN.md sections 4, 5 and 6), as far as lot R6.3: buffers, textures and their
 * views, samplers, uploads, deferred destruction, the capabilities, and the frames ({@link VkFrame}): the window (images of
 * the device, {@link VkWindow}), its captures, the readbacks, the transient slices, the passes that load, clear, store and
 * resolve; the programs and pipelines (R6.4, {@link VkPipelines}: native programs only, VkPipelines made per disposition of
 * pass, the disk cache). What draws in a pass and the resource sets (R6.5), the copies, blits and mip chains (R6.6,
 * {@link VkTransfers}).
 * <p>
 * Frames: two in flight, numbered from 1. Each slot has a command pool and two command buffers, the uploads then the passes,
 * submitted together by the close of the frame, which brings the timeline to the index of the frame. beginFrame(n) waits for
 * the timeline to reach n - 2 ({@link FrameFences} on a {@link TimelineSource}), delivers the captures of the frames before
 * (waiting for the last one), then destroys what destroyLater gave while frame n - 2 or before was the last begun, gives back
 * the staging of frame n - 2, reads the readbacks left of it, runs the deletions due and trims the memory.
 * <p>
 * Memory: {@link VkMemory} and its {@link BlockAllocator}. An upload (the content of a STATIC buffer included) copies its data
 * at once into staging, and its copy waits ({@link VkUploads}), as does the move of a new texture to its resting layout:
 * inside a frame a slice of the staging ring (a buffer of its own when the region of the frame has no room), outside a frame a
 * buffer of its own. The close of the next frame records what waits in its upload command buffer; outside a frame, more than
 * {@link VkUploads#IMMEDIATE_BYTES} waiting (a big load) is submitted at once, waiting for the queue. The transient slices are
 * taken from the frame ring ({@link VkRing}), which grows.
 * <p>
 * Render thread: the thread that makes the device; {@link #capabilities()}, {@link #destroyLater} and
 * {@link #deferDestruction} from any thread. {@link #close()} and {@link #abandon()} refuse every later call at once, from
 * any thread, but the Vulkan objects (the device, its memory, the pool of the uploads, the instance when asked) are
 * destroyed on the render thread only: at once when the call runs there, else by the next {@link #close()} on that thread,
 * or by the next call of the device on it (RENDER_API.md section 2.1, "Fermer et abandonner"). While a frame is open the
 * teardown waits for its close, which does not submit it. Nothing owned by the render thread (the waiting uploads, the
 * memory) is touched from another one.
 */
public final class VkRenderDevice implements RenderDevice {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkRenderDevice.class);
	private static final String LABEL = "vulkan";
	/** Alignment of the transient vertices and indices, and of the staging slices (any texel, any copy). */
	static final long TRANSIENT_ALIGNMENT = 16;
	/** First region of one frame in the frame ring (RENDER_VULKAN.md section 4.3). */
	static final long FRAME_RING_REGION = 4L << 20;
	/** Region of one frame in the staging ring (section 4.4); it does not grow. */
	static final long STAGING_RING_REGION = 8L << 20;
	/** The property that sets the samples of the window: a test knob of the checks (render-api-check.sh runs with 1), never set by an application. */
	static final String WINDOW_SAMPLES_PROPERTY = "gale.vk.windowSamples";
	/** The samples of the window, as the framebuffer 0 of GL (4); the closest count the device has. {@value #WINDOW_SAMPLES_PROPERTY} changes it for a check. */
	static final int WINDOW_SAMPLES = Math.max(1, Integer.getInteger(VkRenderDevice.WINDOW_SAMPLES_PROPERTY, 4));
	/** The format of the window: the one of a swapchain, so that the pipelines are the same with a screen or without. */
	static final TextureFormat WINDOW_FORMAT = TextureFormat.BGRA8;

	/** The command pool of a slot of frames and its two command buffers. */
	private record Slot(long pool, MemorySegment uploads, MemorySegment passes) {
	}

	private final VulkanDevice device;
	private final boolean closesInstance;
	private final VkCapabilities.Result formats;
	private final DeviceCapabilities caps;
	private final RenderThreadGuard guard = new RenderThreadGuard();
	private final UploadTracker uploads = new UploadTracker();
	private int windowSamples = VkRenderDevice.WINDOW_SAMPLES;
	private final VkMemory memory;
	private final VkUploads pending = new VkUploads();
	private final Set<VulkanObject> live = ConcurrentHashMap.newKeySet();
	/** What destroyLater gave (any thread), and the objects of the device made again (ring, window), with the frame of then. */
	private final FrameQueue<VulkanObject> retired;
	/** The staging buffers of their own of the frames submitted. */
	private final FrameQueue<HostBuffer> stagingDone;
	private final PendingCaptures captures = new PendingCaptures();
	/** The readbacks not read yet. */
	private final List<VkTicket> tickets = new ArrayList<>();
	private final TimelineSource timeline;
	private final FrameFences fences;
	private final Slot[] slots;
	/** What the device deletes for others (deferDestruction). */
	private final DeferredDeletions deletions = new DeferredDeletions();
	private final Map<SamplerDesc, VulkanSampler> samplers = new ConcurrentHashMap<>();
	private final Object lifecycleLock = new Object();
	/** The programs, the pipelines, their layouts and the disk cache. */
	private final VkPipelines pipelines;
	/** The descriptor pools and the sets of the Draw block alone. */
	private final VkDescriptors descriptors;
	/** The native memory the draws write their small arrays to (render thread). */
	private final VkPass.Scratch drawScratch = new VkPass.Scratch();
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
	private int framesSubmitted;
	private VkFrame current;
	/** Whether a capture consumer is running (render thread): it may not begin a frame, the index of the next is not taken yet. */
	private boolean deliveringCaptures;
	/** A failure the next endFrame throws after recording the captures (the checks of the failure path), then forgets. */
	private RuntimeException endFrameFailure;
	private VkWindow window;
	/** The swapchain of the window it presents to ({@link #presentTo}), null off screen. */
	private VkSwapchain swapchain;
	private int windowWidth;
	private int windowHeight;
	private VkRing frameRing;
	private VkRing stagingRing;

	/**
	 * A render device on a Vulkan device, which it owns from now on: {@link #close()} closes it (and its instance when asked).
	 * The calling thread becomes the render thread. Nothing is created in Vulkan here (the formats and the memory types are
	 * read): a failure leaves the device to the caller.
	 * The pipeline cache is in the folder of {@link PipelineCacheFiles#configured()} ({@code -Dgale.vk.pipelineCache}, the folder
	 * the application gave, the platform's).
	 * @param device the device
	 * @param closesInstance whether {@link #close()} closes the instance after the device
	 */
	public VkRenderDevice(final VulkanDevice device, final boolean closesInstance) {
		this(device, closesInstance, PipelineCacheFiles.configured());
	}

	/**
	 * A render device whose pipeline cache is in a given folder (the checks).
	 * @param device the device
	 * @param closesInstance whether {@link #close()} closes the instance after the device
	 * @param pipelineCache the folder of the pipeline cache, null for none (off)
	 */
	VkRenderDevice(final VulkanDevice device, final boolean closesInstance, final Path pipelineCache) {
		this.device = Objects.requireNonNull(device, "device");
		this.closesInstance = closesInstance;
		this.formats = VkCapabilities.of(device.gpu(), this::optimalFeatures);
		this.caps = this.formats.capabilities();
		for (final String substitution : this.formats.substitutions()) {
			LOGGER.info(substitution);
		}
		this.memory = new VkMemory(device);
		this.retired = new FrameQueue<>(this.caps.framesInFlight());
		this.stagingDone = new FrameQueue<>(this.caps.framesInFlight());
		this.timeline = new TimelineSource(device::awaitTimeline);
		this.fences = new FrameFences(this.timeline, this.caps.framesInFlight());
		this.slots = new Slot[this.caps.framesInFlight()];
		this.pipelines = new VkPipelines(this, this.live::add, pipelineCache);
		this.descriptors = new VkDescriptors(device);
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

	/**
	 * The device for the journal: its type, its driver (driverName, driverInfo of {@code VkPhysicalDeviceVulkan12Properties}), the
	 * Vulkan version, the validation layer, the optional features and the extensions enabled, the driver workarounds ({@code mesa-16948}
	 * on RADV only).
	 * @return the report
	 */
	@Override
	public RenderReport report() {
		return VkRenderDevice.report(this.device.gpu(), this.device.features(), this.device.extensions(),
				this.device.instance().layers().contains(VulkanInstance.VALIDATION_LAYER));
	}

	/**
	 * The report of a Vulkan device. Pure.
	 * @param gpu the physical device
	 * @param features the features enabled
	 * @param extensions the device extensions enabled
	 * @param validation whether the validation layer is on
	 * @return the report
	 */
	static RenderReport report(final GpuInfo gpu, final Set<GpuFeature> features, final Set<String> extensions, final boolean validation) {
		final List<String> optional = new ArrayList<>();
		for (final GpuFeature feature : GpuFeature.values()) {
			if (!feature.required() && features.contains(feature)) {
				optional.add(feature.vkName());
			}
		}
		final List<String> details = List.of("optional features " + (optional.isEmpty() ? "none" : String.join(" ", optional)),
				"extensions " + (extensions.isEmpty() ? "none" : String.join(" ", extensions.stream().sorted().toList())));
		// the extension is enabled on any device that offers it (VulkanDevice), but it is a workaround of Mesa issue 16948 only on RADV:
		// elsewhere it is just an optional feature, which the line above already lists
		final boolean radv = gpu.driverName().toLowerCase(Locale.ROOT).contains("radv");
		final Set<String> workarounds = radv && extensions.contains(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME) ? Set.of(RenderAdvice.WORKAROUND_MESA_16948)
				: Set.of();
		final String type = switch (gpu.type()) {
			case DISCRETE -> "discrete GPU";
			case INTEGRATED -> "integrated GPU";
			case VIRTUAL -> "virtual GPU";
			case CPU -> "CPU";
			case OTHER -> "other";
		};
		return new RenderReport("vulkan", gpu.name(), type, "", gpu.driverName(), gpu.driverInfo(), "Vulkan " + Vk.versionText(gpu.apiVersion()), validation, details,
				workarounds);
	}

	/**
	 * The render thread.
	 * @return its guard
	 */
	RenderThreadGuard guard() {
		return this.guard;
	}

	/**
	 * The rule of one upload per frame, shared by the frames.
	 * @return the tracker
	 */
	UploadTracker uploads() {
		return this.uploads;
	}

	private void requireUsable(final String operation) {
		this.guard.require(operation);
		if (this.closed) {
			// closed or abandoned from another thread: the render thread finishes it here, at its first call; an open frame
			// still records on the handles, so the teardown waits for its end (endFrame)
			if (this.current == null) {
				this.teardown();
			}
			throw new IllegalStateException(operation + ": the device is closed");
		}
	}

	/**
	 * What a frame checks before it touches a Vulkan handle (a command, an image): the device must be neither closed nor
	 * abandoned. Nothing is torn down here: the frame in progress finishes first (its end does the teardown).
	 * @param operation the call, for the message
	 */
	void requireFrameLive(final String operation) {
		this.guard.require(operation);
		if (this.closed) {
			throw new IllegalStateException(operation + ": the device is closed");
		}
	}

	/**
	 * Whether the device accepts commands: neither closed nor abandoned.
	 * @return true while it is usable
	 */
	boolean isLive() {
		return !this.closed;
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

	/**
	 * Make the next frame end fail with this exception, once, after its captures are recorded (the checks of the failure path).
	 * @param failure what endFrame throws
	 */
	void failNextEndFrame(final RuntimeException failure) {
		this.endFrameFailure = failure;
	}

	/** Refuse what a frame forbids: a big load is submitted at once outside a frame only. */
	private void requireNoFrame(final String operation) {
		if (this.current != null) {
			throw new IllegalStateException(operation + ": frame " + this.current.index() + " is open");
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
				this.stage(buffer, 0, initialData, false);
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
		return this.makeTexture(desc, false);
	}

	/**
	 * Make a texture: an image, its memory, its sampled view; it leaves UNDEFINED with the next uploads submitted.
	 * @param desc what to make
	 * @param window whether it is an image of the window (the device's own)
	 * @return the texture
	 */
	private VulkanTexture makeTexture(final TextureDesc desc, final boolean window) {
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
			final VulkanTexture texture = new VulkanTexture(this, desc, vkFormat, image, allocation, sampledView, window);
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
		this.requireUsable("loadProgram");
		return this.track(this.pipelines.load(vertex, fragment));
	}

	@Override
	public Pipeline pipeline(final PipelineState state, final String label) {
		this.requireUsable("pipeline");
		Objects.requireNonNull(label, "label");
		this.owned(state.program(), "pipeline program");
		RenderRules.checkPipeline(this.caps, state);
		synchronized (this.lifecycleLock) {
			// the program may have been sent to destroyLater from another thread since checkPipeline: look again under the lock
			RenderRules.requireAlive(state.program(), "pipeline program");
			return this.pipelines.pipeline(state, label);
		}
	}

	/**
	 * The VkPipeline of the pair is compiled by another thread ({@link VkPipelines#prepare}).
	 */
	@Override
	public void prepare(final Pipeline pipeline, final PassFormats formats) {
		this.requireUsable("pipeline");
		this.owned(pipeline, "pipeline");
		this.pipelines.prepare((VulkanPipeline) pipeline, PassLayout.of(formats));
	}

	/**
	 * The programs and pipelines: the VkPipeline of a pipeline in a pass ({@link VkPipelines#specialise}), the layouts, the cache.
	 * @return them
	 */
	VkPipelines pipelines() {
		return this.pipelines;
	}

	/**
	 * The descriptor pools, the sets of the Draw block alone.
	 * @return them
	 */
	VkDescriptors descriptors() {
		return this.descriptors;
	}

	/**
	 * The native memory of the small arrays a draw passes (render thread).
	 * @return it
	 */
	VkPass.Scratch drawScratch() {
		return this.drawScratch;
	}

	/**
	 * A resource set: a VkDescriptorSet of a durable pool written now, or, when binding 0 is a ring block, one per buffer of the
	 * frame ring made at the first draw that needs it (RENDER_VULKAN.md section 6).
	 */
	@Override
	public ResourceSet createResourceSet(final SetLayout layout, final List<ResourceBinding> bindings) {
		this.requireUsable("createResourceSet");
		Objects.requireNonNull(layout, "layout");
		Objects.requireNonNull(bindings, "bindings");
		RenderRules.checkResourceSet(this.caps, layout, bindings);
		for (final ResourceBinding binding : bindings) {
			switch (binding) {
				case final ResourceBinding.Textures textures -> {
					if (!(textures.sampler() instanceof final VulkanSampler sampler) || this.samplers.get(sampler.desc()) != sampler) {
						throw new IllegalArgumentException("resource set: the sampler " + textures.sampler() + " does not belong to this device");
					}
					for (final GpuTexture texture : textures.textures()) {
						this.owned(texture, "resource set");
					}
				}
				case final ResourceBinding.Block block -> this.owned(block.buffer(), "resource set");
				case final ResourceBinding.Ring ring -> {
				}
			}
		}
		final String label = "set" + layout.set();
		final long setLayout = this.pipelines.layouts().setLayout(layout, label);
		return this.track(new VulkanResourceSet(this, label, layout, bindings, setLayout, this.descriptors));
	}

	@Override
	public void upload(final GpuBuffer target, final long offset, final MemorySegment data) {
		this.requireUsable("upload");
		this.owned(target, "upload");
		VkRenderDevice.requireReadable(data);
		final boolean afterCopy = RenderRules.checkBufferUpload(this.uploads, target, offset, data);
		if (data.byteSize() > 0) {
			this.stage((VulkanBuffer) target, offset, data, afterCopy);
		}
	}

	@Override
	public void upload(final GpuTexture target, final TextureRegion region, final MemorySegment pixels) {
		this.requireUsable("upload");
		this.owned(target, "upload");
		VkRenderDevice.requireReadable(pixels);
		final boolean afterCopy = RenderRules.checkTextureUpload(this.uploads, target, region, pixels);
		final Staging staging = this.staging(pixels, target.label());
		this.waiting(new ImageCopy((VulkanTexture) target, region, staging), afterCopy);
	}

	/**
	 * A copy of the data in staging: a slice of the staging ring inside a frame when the region of the frame has room, else a
	 * buffer of its own.
	 */
	private Staging staging(final MemorySegment data, final String label) {
		final long size = data.byteSize();
		if (this.current != null) {
			if (this.stagingRing == null) {
				this.stagingRing = new VkRing(this, "gale staging ring", EnumSet.of(BufferUsage.TRANSFER_SRC), Vk.VK_BUFFER_USAGE_TRANSFER_SRC_BIT, MemoryUse.STAGING,
						VkRenderDevice.STAGING_RING_REGION, this.caps.framesInFlight(), false, this.current.index());
			}
			final TransientSlice slice = this.stagingRing.allocate(this.current.index(), size, VkRenderDevice.TRANSIENT_ALIGNMENT);
			if (slice != null) {
				MemorySegment.copy(data, 0, slice.memory(), 0, size);
				return new Staging(this.stagingRing.buffer().handle(), slice.offset(), size, null);
			}
		}
		final HostBuffer staging = this.memory.createHostBuffer(size, Vk.VK_BUFFER_USAGE_TRANSFER_SRC_BIT, MemoryUse.STAGING, label + " staging");
		MemorySegment.copy(data, 0, staging.memory(), 0, size);
		return Staging.of(staging, size);
	}

	private void stage(final VulkanBuffer target, final long offset, final MemorySegment data, final boolean afterCopy) {
		final Staging staging = this.staging(data, target.label());
		this.waiting(new BufferCopy(target, offset, data.byteSize(), staging), afterCopy);
	}

	/**
	 * Queue a copy; outside a frame, above IMMEDIATE_BYTES of staging waiting, everything is submitted now (a big load). Inside
	 * a frame the close records it, whatever the size, before the passes. An upload that follows a copy, a blit or a mip chain of the
	 * frame over the same bytes or texels ({@code afterCopy}, the common rule) is recorded now instead, among the commands of the
	 * frame: the order of the calls is the order of the work, as in GL.
	 */
	private void waiting(final VkUploads.Copy copy, final boolean afterCopy) {
		if (afterCopy && this.current != null) {
			this.current.recordUpload(copy);
			return;
		}
		this.pending.add(copy);
		if (this.current == null && this.pending.bytes() > VkUploads.IMMEDIATE_BYTES) {
			this.flushUploads();
		}
	}

	/**
	 * Submit what waits (copies, new textures to their resting layout) and wait for the queue: a big load outside a frame
	 * (RENDER_VULKAN.md section 4.4), and the checks. Render thread, never inside a frame (the close of the frame records what
	 * waits).
	 */
	void flushUploads() {
		this.guard.require("flushUploads");
		this.requireNoFrame("flushUploads");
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
	 * The size of the window for the next frames; its images are made again (the old ones destroyed once the frames in flight
	 * are over). Render thread, between two frames.
	 */
	@Override
	public void setWindowSize(final int width, final int height) {
		this.requireUsable("setWindowSize");
		if (width <= 0 || height <= 0) {
			throw new IllegalArgumentException("window size " + width + "x" + height);
		}
		this.requireNoFrame("setWindowSize");
		if (width == this.windowWidth && height == this.windowHeight) {
			return;
		}
		this.windowWidth = width;
		this.windowHeight = height;
		if (this.swapchain != null) {
			this.swapchain.markStale();
		}
		if (this.window != null) {
			this.retireInternal(this.window.colorTexture(), true);
			this.retireInternal(this.window.depthTexture(), true);
			if (this.window.capture() != null) {
				this.retireInternal(this.window.capture(), true);
			}
			this.window = null;
		}
	}

	/**
	 * Present the window to a surface from now on (lot R6.7): at each frame close an image of its swapchain is acquired, the
	 * colour of the window resolved into it and presented. The device owns the surface from this call: destroyed with it
	 * (vkDestroySurfaceKHR), even when this call fails. Render thread, before the first frame.
	 * @param window the window the surface is of (its pixel size, its vertical sync)
	 * @param surface the VkSurfaceKHR made by the window on the instance of the device, a queue family of the device presenting to it
	 */
	void presentTo(final VulkanSurface window, final long surface) {
		final VkSwapchain made = new VkSwapchain(this.device, window, surface, this.slots.length);
		try {
			this.requireUsable("presentTo");
			this.requireNoFrame("presentTo");
			if (this.swapchain != null) {
				throw new IllegalStateException("presentTo: the device presents to a surface already");
			}
			if (!this.device.extensions().contains(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
				throw new IllegalStateException("presentTo: the Vulkan device was made without a surface (VK_KHR_swapchain)");
			}
		} catch (final RuntimeException | Error e) {
			made.close();
			throw e;
		}
		this.swapchain = made;
	}

	/**
	 * The swapchain, for the checks.
	 * @return it, null off screen
	 */
	VkSwapchain swapchain() {
		return this.swapchain;
	}

	/**
	 * Ask for another sample count than {@value #WINDOW_SAMPLES_PROPERTY} gives, before the window is made (a check that blits into a window
	 * without multisampling, in a process that draws into one with).
	 * @param samples the count wanted, the closest the device has is taken
	 */
	void windowSamples(final int samples) {
		if (this.window != null) {
			throw new IllegalStateException("the window is made already");
		}
		this.windowSamples = Math.max(1, samples);
	}

	/**
	 * The window as it is now, its images made on first use (a new image leaves UNDEFINED with the uploads of the frame).
	 * @return the window
	 */
	VkWindow window() {
		if (this.window == null) {
			if (this.windowWidth <= 0) {
				throw new IllegalStateException("the window of the Vulkan device has no size: setWindowSize first");
			}
			final int samples = this.caps.closestSupportedSamples(this.windowSamples);
			// a single-sample colour is copied as it is by a capture, and is the target of a blit of the API
			final Set<TextureUsage> colorUsage = samples > 1 ? EnumSet.of(TextureUsage.COLOR_TARGET)
					: EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
			final VulkanTexture color = this.makeTexture(new TextureDesc("window.color", TextureKind.TEXTURE_2D, VkRenderDevice.WINDOW_FORMAT, this.windowWidth,
					this.windowHeight, 1, 1, samples, colorUsage), true);
			final VulkanTexture depth;
			try {
				depth = this.makeTexture(new TextureDesc("window.depth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, this.windowWidth, this.windowHeight, 1, 1,
						samples, EnumSet.of(TextureUsage.DEPTH_TARGET)), true);
			} catch (final RuntimeException | Error e) {
				this.retireInternal(color, true);
				throw e;
			}
			this.window = new VkWindow(color, depth, this.windowWidth, this.windowHeight, samples);
		}
		return this.window;
	}

	/**
	 * A slice of the frame ring (made on first use, grown when a frame needs more).
	 * @param frame the frame
	 * @param bytes size
	 * @param alignment alignment of the offset
	 * @return the slice
	 */
	TransientSlice transientSlice(final long frame, final long bytes, final long alignment) {
		if (this.frameRing == null) {
			this.frameRing = new VkRing(this, "gale frame ring", EnumSet.of(BufferUsage.VERTEX, BufferUsage.INDEX, BufferUsage.UNIFORM),
					Vk.VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | Vk.VK_BUFFER_USAGE_INDEX_BUFFER_BIT | Vk.VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT, MemoryUse.RING,
					VkRenderDevice.FRAME_RING_REGION, this.caps.framesInFlight(), true, frame);
		}
		return this.frameRing.allocate(frame, bytes, alignment);
	}

	/**
	 * A buffer of a ring: host memory mapped for good, seen through an arena of its own closed with the buffer. Render thread.
	 * @param label its name
	 * @param size its size
	 * @param usage the usages it declares
	 * @param vkUsage its VkBufferUsageFlags
	 * @param use the memory it takes
	 * @return the buffer, tracked with the objects of the device
	 */
	VulkanBuffer createRingBuffer(final String label, final long size, final Set<BufferUsage> usage, final int vkUsage, final MemoryUse use) {
		final HostBuffer host = this.memory.createHostBuffer(size, vkUsage, use, label);
		final CleanupStack cleanup = new CleanupStack();
		try {
			cleanup.push("the host buffer", () -> this.memory.destroyHostBuffer(host));
			final Arena arena = Arena.ofShared();
			cleanup.push("its arena", arena::close);
			final MemorySegment mapped = host.memory().reinterpret(arena, null);
			return this.track(new VulkanBuffer(this, new BufferDesc(label, size, usage, BufferUpdate.DYNAMIC), host.buffer(), host.allocation(), arena, mapped));
		} catch (final RuntimeException | Error e) {
			cleanup.unwind(e);
			throw e;
		}
	}

	/**
	 * A buffer in host memory for a readback of the current frame.
	 * @param size bytes
	 * @param label what it is for
	 * @return the buffer
	 */
	HostBuffer readbackBuffer(final long size, final String label) {
		return this.memory.createHostBuffer(size, Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT, MemoryUse.READBACK, label);
	}

	/**
	 * Whether the timeline reached a frame.
	 * @param frame the frame
	 * @return true when the GPU finished it
	 */
	boolean timelineReached(final long frame) {
		return this.device.timelineValue() >= frame;
	}

	/**
	 * Wait until the GPU finished a frame (by steps, a lost device after 10 s).
	 * @param frame the frame, submitted
	 */
	void waitFrame(final long frame) {
		this.device.waitTimeline(frame);
	}

	@Override
	public Frame beginFrame() {
		this.requireUsable("beginFrame");
		if (this.deliveringCaptures) {
			throw new IllegalStateException("beginFrame: called by a window capture consumer, which runs while the previous frame is delivered");
		}
		if (this.current != null) {
			throw new IllegalStateException("beginFrame: frame " + this.current.index() + " is still open");
		}
		final long index = this.lastBegun + 1;
		// the captures of the frames before: by the return of this call at the latest (RENDER_API.md section 2.10)
		this.deliverCaptures();
		// the slot of frame index - framesInFlight: the timeline reaches it
		this.fences.awaitSlot(index);
		synchronized (this.lifecycleLock) {
			this.lastBegun = index;
		}
		this.collect(index);
		final Slot slot = this.slot(index);
		final VkDeviceFunctions vk = this.device.functions();
		VkErrors.check(vk.vkResetCommandPool(this.device.handle(), slot.pool(), 0), VkRenderDevice.LABEL, "vkResetCommandPool");
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment begin = VkCommandBufferBeginInfo.allocate(this.device.scratch());
			VkCommandBufferBeginInfo.flags(begin, Vk.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
			VkErrors.check(vk.vkBeginCommandBuffer(slot.passes(), begin), VkRenderDevice.LABEL, "vkBeginCommandBuffer");
		}
		if (this.frameRing != null) {
			this.frameRing.beginFrame(index);
		}
		if (this.stagingRing != null) {
			this.stagingRing.beginFrame(index);
		}
		this.current = new VkFrame(this, index, slot.passes());
		return this.current;
	}

	/**
	 * What the frames in flight held when frame {@code index} begins (the timeline reached {@code index - framesInFlight}): the
	 * objects given to destroyLater by then, the staging and the readbacks of that frame, the deletions due; then the empty blocks
	 * of memory but one per pool are given back.
	 */
	private void collect(final long index) {
		for (final VulkanObject object : this.retired.takeDue(index)) {
			this.live.remove(object);
			// the old buffer of a ring was kept usable until now
			object.markDestroyed();
			try {
				object.release();
			} catch (final RuntimeException e) {
				LOGGER.error("The destruction of {} failed", object, e);
			}
		}
		// the sets of the Draw block in a ring buffer destroyed above
		this.descriptors.collect();
		for (final HostBuffer staging : this.stagingDone.takeDue(index)) {
			this.memory.destroyHostBuffer(staging);
		}
		final long done = index - this.caps.framesInFlight();
		this.tickets.removeIf(ticket -> {
			if (ticket.settled()) {
				return true;
			}
			if (ticket.frame() <= done) {
				ticket.read();
				return true;
			}
			return false;
		});
		this.deletions.runDue(index, this.caps.framesInFlight());
		this.memory.trim();
	}

	/** The slot of a frame: its pool and command buffers, made on first use. */
	private Slot slot(final long index) {
		final int at = (int) Math.floorMod(index, (long) this.slots.length);
		if (this.slots[at] != null) {
			return this.slots[at];
		}
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(this.device.scratch());
			VkCommandPoolCreateInfo.flags(poolInfo, Vk.VK_COMMAND_POOL_CREATE_TRANSIENT_BIT);
			VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, this.device.queueFamily());
			final MemorySegment handle = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateCommandPool(dev, poolInfo, MemorySegment.NULL, handle), VkRenderDevice.LABEL, "vkCreateCommandPool");
			final long pool = handle.get(ValueLayout.JAVA_LONG, 0);
			try {
				this.device.instance().raiseIfFatal("vkCreateCommandPool");
				this.device.name(Vk.VK_OBJECT_TYPE_COMMAND_POOL, pool, "gale frame pool " + at);
				final MemorySegment info = VkCommandBufferAllocateInfo.allocate(this.device.scratch());
				VkCommandBufferAllocateInfo.commandPool(info, pool);
				VkCommandBufferAllocateInfo.level(info, Vk.VK_COMMAND_BUFFER_LEVEL_PRIMARY);
				VkCommandBufferAllocateInfo.commandBufferCount(info, 2);
				final MemorySegment out = this.device.scratch().allocate(ValueLayout.ADDRESS, 2);
				VkErrors.check(vk.vkAllocateCommandBuffers(dev, info, out), VkRenderDevice.LABEL, "vkAllocateCommandBuffers");
				final Slot made = new Slot(pool, out.getAtIndex(ValueLayout.ADDRESS, 0), out.getAtIndex(ValueLayout.ADDRESS, 1));
				// the validation messages name the command buffer they come from; the slot is kept once both names are set (a name()
				// that throws leaves no slot behind: the pool is destroyed below, and a later call would reuse a dead one)
				this.device.name(Vk.VK_OBJECT_TYPE_COMMAND_BUFFER, made.uploads().address(), "gale frame slot " + at + " uploads");
				this.device.name(Vk.VK_OBJECT_TYPE_COMMAND_BUFFER, made.passes().address(), "gale frame slot " + at + " passes");
				this.slots[at] = made;
			} catch (final RuntimeException | Error e) {
				vk.vkDestroyCommandPool(dev, pool, MemorySegment.NULL);
				throw e;
			}
		}
		return this.slots[at];
	}

	/**
	 * The end of a frame (its close, the rules checked): the pass left open ended, the captures recorded; when the device presents
	 * (lot R6.7), the image of the swapchain acquired now (late acquisition, the swapchain made again first when it must be) and
	 * the window resolved into it; then the uploads waiting (those of the frame and those made since the previous one, the new
	 * textures included) recorded in the upload command buffer and submitted before the passes; the submission brings the
	 * timeline to the index of the frame (and waits for the acquisition, signals the presentation), then the image is presented.
	 * A frame closed by an exception is submitted all the same. When the submission fails, the GPU is waited for and what the
	 * frame held is given back: its staging, its captures and readbacks (dropped), the image acquired (its semaphore waited).
	 */
	void endFrame(final VkFrame frame) {
		this.guard.require("Frame.close");
		if (this.closed) {
			// closed or abandoned while the frame was open: it is not submitted, and the teardown that waited for its end runs now
			// (it drops what the frame held)
			frame.discard();
			this.teardown();
			return;
		}
		this.current = null;
		final long index = frame.index();
		final Slot slot = this.slot(index);
		final VkDeviceFunctions vk = this.device.functions();
		HostBuffer capture = null;
		Batch batch = null;
		VkSwapchain.Acquisition shown = null;
		boolean submitted = false;
		final long acceptedBefore = this.device.acceptedSubmissions();
		try {
			frame.endOpenPass();
			final VkWindow captured = frame.captures().isEmpty() ? null : this.window();
			if (captured != null) {
				capture = this.readbackBuffer((long) captured.width() * captured.height() * 4, "window capture " + index);
				this.recordCapture(frame, captured, capture);
			}
			if (this.endFrameFailure != null) {
				final RuntimeException forced = this.endFrameFailure;
				this.endFrameFailure = null;
				throw forced;
			}
			// a window never drawn has nothing to show
			if (this.swapchain != null && this.window != null) {
				shown = this.swapchain.acquire(index, (int) Math.floorMod(index, (long) this.slots.length), this.windowWidth, this.windowHeight,
						this.window.samples());
				if (shown != null) {
					this.swapchain.record(slot.passes(), this.window, shown);
				}
			}
			VkErrors.check(vk.vkEndCommandBuffer(slot.passes()), VkRenderDevice.LABEL, "vkEndCommandBuffer");
			batch = this.pending.take();
			final VkUploads.Plan plan = VkUploads.plan(batch, index);
			final MemorySegment[] commandBuffers;
			if (batch.isEmpty()) {
				commandBuffers = new MemorySegment[] { slot.passes() };
			} else {
				try (VkScratch.Mark mark = this.device.scratch().mark()) {
					final MemorySegment begin = VkCommandBufferBeginInfo.allocate(this.device.scratch());
					VkCommandBufferBeginInfo.flags(begin, Vk.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
					VkErrors.check(vk.vkBeginCommandBuffer(slot.uploads(), begin), VkRenderDevice.LABEL, "vkBeginCommandBuffer");
				}
				VkUploads.record(plan, vk, slot.uploads(), this.device.scratch());
				VkErrors.check(vk.vkEndCommandBuffer(slot.uploads()), VkRenderDevice.LABEL, "vkEndCommandBuffer");
				commandBuffers = new MemorySegment[] { slot.uploads(), slot.passes() };
			}
			this.device.submit(commandBuffers, index, shown != null ? shown.acquired() : 0, shown != null ? shown.rendered() : 0);
			submitted = true;
			this.framesSubmitted++;
			// what the frame holds first (no Vulkan call, nothing that throws), so that nothing of it leaks; the fence last
			for (final HostBuffer staging : batch.staging()) {
				this.stagingDone.add(staging, index);
			}
			for (final HostBuffer staging : frame.inlineStaging()) {
				this.stagingDone.add(staging, index);
			}
			for (final VkTicket ticket : frame.tickets()) {
				ticket.markSubmitted();
				this.tickets.add(ticket);
			}
			if (capture != null) {
				final HostBuffer read = capture;
				final int width = captured.width();
				final int height = captured.height();
				this.captures.add(index, frame.captures(), () -> VkRenderDevice.readCapture(read, width, height), () -> this.memory.destroyHostBuffer(read));
			}
			// only now: a recording or a submission that failed leaves the layouts as they were
			for (final VulkanTexture texture : plan.touched()) {
				texture.layoutReached();
			}
			this.timeline.submitted(index);
			this.fences.frameEnded(index);
			// off the passes: the pipeline cache, when enough pipelines were made, is copied here and written by its own thread
			this.pipelines.cache().endOfFrame();
			if (shown != null) {
				this.swapchain.present(index, shown);
			}
		} finally {
			if (!submitted) {
				// the GPU may still read what an earlier submission gave it: idle first, then everything of the frame goes
				vk.vkDeviceWaitIdle(this.device.handle());
				// the failure may come before the batch was taken: what waits is lost with the frame all the same, else the copies from a
				// slice of this frame's staging region would still wait when frame n + 2 reuses the region
				final Batch lost = batch != null ? batch : this.pending.take();
				for (final HostBuffer staging : lost.staging()) {
					this.memory.destroyHostBuffer(staging);
				}
				for (final HostBuffer staging : frame.inlineStaging()) {
					this.memory.destroyHostBuffer(staging);
				}
				// the copies are lost, but a new texture must still leave UNDEFINED before a pass takes it
				for (final VulkanTexture texture : lost.fresh()) {
					this.pending.fresh(texture);
				}
				if (capture != null) {
					this.memory.destroyHostBuffer(capture);
				}
				for (final VkTicket ticket : frame.tickets()) {
					ticket.drop("its frame " + index + " was not submitted");
				}
				// not when the queue took the submission all the same (a fatal validation message made the call throw after VK_SUCCESS): it
				// waits the semaphore of the acquisition, a second wait on a binary semaphore would never end
				if (shown != null && this.device.acceptedSubmissions() == acceptedBefore) {
					this.swapchain.abandon(shown);
				}
			}
		}
	}

	/**
	 * Record the capture of the window at the end of the frame: its colour resolved into the single-sample image of the captures
	 * (made on the first capture), or taken as it is with a single sample, then copied whole into a host buffer.
	 */
	private void recordCapture(final VkFrame frame, final VkWindow captured, final HostBuffer buffer) {
		VulkanTexture source = captured.colorTexture();
		if (captured.samples() > 1) {
			if (captured.capture() == null) {
				captured.capture(this.makeTexture(new TextureDesc("window.capture", TextureKind.TEXTURE_2D, VkRenderDevice.WINDOW_FORMAT, captured.width(),
						captured.height(), 1, 1, 1, EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC)), true));
			}
			source = captured.capture();
			frame.recordResolve(captured, source);
		}
		frame.recordCopyOut(source, 0, 0, 0, 0, captured.width(), captured.height(), buffer);
	}

	/** The pixels of a capture: the window's rows are top-down already, BGRA8 becomes RGBA8. */
	private static PixelData readCapture(final HostBuffer buffer, final int width, final int height) {
		final byte[] bytes = buffer.memory().asSlice(0, (long) width * height * 4).toArray(ValueLayout.JAVA_BYTE);
		if (VkRenderDevice.WINDOW_FORMAT == TextureFormat.BGRA8) {
			VkReadbacks.bgraToRgba(bytes);
		}
		return new PixelData(width, height, TextureFormat.RGBA8, bytes);
	}

	/** Deliver the captures of the frames submitted, after waiting for the last of them. Render thread, outside a frame. */
	private void deliverCaptures() {
		if (this.captures.isEmpty()) {
			return;
		}
		this.device.waitTimeline(this.captures.lastFrame());
		this.deliveringCaptures = true;
		try {
			this.captures.deliverAll();
		} finally {
			this.deliveringCaptures = false;
		}
	}

	/**
	 * Deliver the captures still waiting for the GPU (RENDER_API.md section 2.10): gale calls it before onDestroy. Render thread,
	 * outside a frame; nothing on a closed device (its close delivered them, its abandon dropped them).
	 */
	@Override
	public void flushCaptures() {
		this.guard.require("flushCaptures");
		if (this.closed) {
			if (this.current == null) {
				this.teardown();
			}
			return;
		}
		this.requireNoFrame("flushCaptures");
		this.deliverCaptures();
	}

	/**
	 * Whether window captures wait for the GPU (frames submitted, not delivered yet).
	 * @return true when some do
	 */
	boolean capturesWaiting() {
		return !this.captures.isEmpty();
	}

	@Override
	public void destroyLater(final GpuObject object) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return; // release() at shutdown from another thread: everything is gone already
			}
			this.owned(object, "destroyLater");
			final VulkanObject own = (VulkanObject) object;
			if (own.internal()) {
				throw new IllegalArgumentException("destroyLater: " + object + " belongs to the device (the window, a ring)");
			}
			if (!own.markDestroyed()) {
				throw new IllegalStateException("destroyLater: " + object + " is already destroyed");
			}
			own.retiredAt(this.lastBegun);
			this.retired.add(own, this.lastBegun);
			// the pipelines of a program go with it (their VkPipelines are the program's)
			for (final VulkanPipeline pipeline : this.pipelines.forget(own)) {
				this.retired.add(pipeline, this.lastBegun);
			}
		}
	}

	/**
	 * Destroy an object of the device once the frames in flight are over (a ring that grew, the window made again). Render thread.
	 * @param object the object
	 * @param unusable whether it is marked destroyed now (the old images of the window); a ring that grew keeps its old buffer
	 *        usable until then, as GL does: the slices taken in the frame before the growth stay valid in it
	 */
	void retireInternal(final VulkanObject object, final boolean unusable) {
		synchronized (this.lifecycleLock) {
			if (this.closed) {
				return; // the teardown releases it with the live objects
			}
			if (unusable && !object.markDestroyed()) {
				return;
			}
			this.retired.add(object, this.lastBegun);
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
	 * Number of submissions of the waiting uploads outside a frame so far (big loads, flushUploads).
	 * @return the count
	 */
	int uploadSubmissions() {
		return this.submissions;
	}

	/**
	 * Number of frames submitted so far.
	 * @return the count
	 */
	int framesSubmitted() {
		return this.framesSubmitted;
	}

	/**
	 * Number of staging buffers of their own waiting for the end of their frame.
	 * @return the count
	 */
	int stagingInFlight() {
		return this.stagingDone.size();
	}

	/**
	 * Number of readbacks of the frames submitted not read yet.
	 * @return the count
	 */
	int ticketCount() {
		return (int) this.tickets.stream().filter(ticket -> !ticket.settled()).count();
	}

	/**
	 * The frame ring.
	 * @return it, null before the first transient slice
	 */
	VkRing frameRing() {
		return this.frameRing;
	}

	/**
	 * The staging ring.
	 * @return it, null before the first upload inside a frame
	 */
	VkRing stagingRing() {
		return this.stagingRing;
	}

	/**
	 * The value of the timeline now.
	 * @return the last frame the GPU finished
	 */
	long timelineValue() {
		return this.device.timelineValue();
	}

	/**
	 * Number of samplers made (the cache).
	 * @return the count
	 */
	int samplerCount() {
		return this.samplers.size();
	}

	/**
	 * Refuse every later call, from any thread; then, on the render thread, wait for the GPU, deliver the window captures waiting
	 * and read the readbacks of the frames submitted, destroy every object (the window and the rings included), the samplers,
	 * the command pools and the memory, run the deletions given by others, close the Vulkan device (and the instance when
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
			if (this.current != null) {
				// the frame still records on the handles: it ends first, and the end of the frame does the teardown
				LOGGER.info("The Vulkan device is {} while frame {} is open: the Vulkan objects are destroyed when the frame closes", what, this.current.index());
				return;
			}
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
		final VkFrame open = this.current;
		this.current = null;
		try {
			// the GPU first: nothing it may still use is destroyed under it
			vk.vkDeviceWaitIdle(dev);
			// the captures and the readbacks of the frames submitted before the memory: delivered by a close, dropped by an abandon
			if (runDeletions) {
				this.captures.deliverAll();
			} else {
				this.captures.dropAll();
			}
			if (open != null) {
				if (!open.captures().isEmpty()) {
					LOGGER.warn("The Vulkan device is {} with frame {} open: its {} window capture(s) are dropped, the frame was not submitted", runDeletions ? "closed" : "abandoned",
							open.index(), open.captures().size());
				}
				this.tickets.addAll(open.tickets());
			}
			for (final VkTicket ticket : this.tickets) {
				if (runDeletions && ticket.submitted()) {
					ticket.read();
				} else {
					ticket.drop("the device was " + (runDeletions ? "closed before its frame was submitted" : "abandoned"));
				}
			}
			this.tickets.clear();
			for (final HostBuffer staging : waiting.staging()) {
				this.memory.destroyHostBuffer(staging);
			}
			if (open != null) {
				for (final HostBuffer staging : open.inlineStaging()) {
					this.memory.destroyHostBuffer(staging);
				}
			}
			for (final HostBuffer staging : this.stagingDone.takeAll()) {
				this.memory.destroyHostBuffer(staging);
			}
			for (final VulkanObject object : objects) {
				try {
					object.release();
				} catch (final RuntimeException e) {
					LOGGER.error("The destruction of {} failed", object, e);
				}
			}
			// the sets were freed with their objects: the pools now, before the layouts
			try {
				this.descriptors.close();
			} catch (final RuntimeException e) {
				LOGGER.error("The destruction of the descriptor pools failed", e);
			}
			// the programs destroyed their VkPipelines: the cache (written by a close) and the layouts now
			try {
				this.pipelines.close(runDeletions);
			} catch (final RuntimeException e) {
				LOGGER.error("The destruction of the pipeline cache and layouts failed", e);
			}
			for (final VulkanSampler sampler : this.samplers.values()) {
				vk.vkDestroySampler(dev, sampler.handle(), MemorySegment.NULL);
			}
			this.samplers.clear();
			this.window = null;
			this.frameRing = null;
			this.stagingRing = null;
			for (int i = 0; i < this.slots.length; i++) {
				if (this.slots[i] != null) {
					vk.vkDestroyCommandPool(dev, this.slots[i].pool(), MemorySegment.NULL);
					this.slots[i] = null;
				}
			}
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
			// the swapchain before the device, the surface before the instance
			if (this.swapchain != null) {
				try {
					this.swapchain.close();
				} catch (final RuntimeException e) {
					LOGGER.error("The destruction of the swapchain and its surface failed", e);
				}
				this.swapchain = null;
			}
			this.device.close();
			if (this.closesInstance) {
				this.device.instance().close();
			}
		}
	}
}
