package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkBufferImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkBufferMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkClearAttachment;
import org.atriasoft.gale.render.vk.ffi.VkClearColorValue;
import org.atriasoft.gale.render.vk.ffi.VkClearRect;
import org.atriasoft.gale.render.vk.ffi.VkClearValue;
import org.atriasoft.gale.render.vk.ffi.VkCommandBufferBeginInfo;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsLabelEXT;
import org.atriasoft.gale.render.vk.ffi.VkDependencyInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent2D;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkImageMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkImageViewCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkMemoryAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkMemoryHeap;
import org.atriasoft.gale.render.vk.ffi.VkMemoryRequirements;
import org.atriasoft.gale.render.vk.ffi.VkMemoryType;
import org.atriasoft.gale.render.vk.ffi.VkOffset2D;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceMemoryProperties2;
import org.atriasoft.gale.render.vk.ffi.VkRect2D;
import org.atriasoft.gale.render.vk.ffi.VkRenderingAttachmentInfo;
import org.atriasoft.gale.render.vk.ffi.VkRenderingInfo;

/**
 * The Vulkan device check (tools/vk-device-check.sh, RENDER_VULKAN.md section 9, lot R6.1): an instance, the choice of the
 * device, its capabilities printed, a raw VulkanDevice, then a 64x64 RGBA8 image cleared by vkCmdBeginRendering with CLEAR
 * (and a rectangle by vkCmdClearAttachments), copied to a host buffer, compared to the byte. Under {@code -Dgale.debug=true}
 * (the validation layer, with the synchronization validation the script sets) it requires 0 validation message, then
 * checks that the layer does see a missing barrier (two copies into one buffer, a control expected to be reported). Then
 * the checks of lot R6.2 ({@link VkRenderDeviceChecks}), R6.3 ({@link VkFrameChecks}) and R6.4 ({@link VkPipelineChecks}) on
 * {@link VkRenderDevice}s of their own. Prints PASS/FAIL per check; exit status 0 when all passed, 1 otherwise.
 */
public final class VkDeviceSmoke {
	private static final int SIZE = 64;
	/** The clear color of the pass: 0.2, 0.4, 0.6, 1.0 are exact in UNORM8 (51, 102, 153, 255). */
	private static final float[] CLEAR = { 0.2f, 0.4f, 0.6f, 1.0f };
	private static final byte[] CLEAR_BYTES = { 51, 102, (byte) 153, (byte) 255 };
	/** The color of the rectangle cleared by vkCmdClearAttachments. */
	private static final float[] RECT = { 1.0f, 0.0f, 0.2f, 0.4f };
	private static final byte[] RECT_BYTES = { (byte) 255, 0, 51, 102 };
	private static final int RECT_X = 16;
	private static final int RECT_Y = 8;
	private static final int RECT_WIDTH = 24;
	private static final int RECT_HEIGHT = 40;
	/** What the loader says of each implicit layer VK_LOADER_LAYERS_DISABLE turns off: the check's own doing, not counted. */
	private static final String OWN_LAYER_FILTER = "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'";
	private static int failures;

	/** One check. */
	@FunctionalInterface
	interface Check {
		void run() throws Exception;
	}

	/** Objects destroyed in the reverse order of their creation, even when a check fails. */
	private static final class Owned implements AutoCloseable {
		private final Deque<Runnable> destroyers = new ArrayDeque<>();

		void add(final Runnable destroyer) {
			this.destroyers.push(destroyer);
		}

		@Override
		public void close() {
			while (!this.destroyers.isEmpty()) {
				this.destroyers.pop().run();
			}
		}
	}

	/** The image, its view, the host buffer and its mapping. */
	private record Target(long image, long view, long buffer, MemorySegment mapped) {
	}

	private VkDeviceSmoke() {
	}

	static void check(final String name, final Check check) {
		try {
			check.run();
			System.out.println("PASS " + name);
		} catch (final Throwable t) {
			VkDeviceSmoke.failures++;
			System.out.println("FAIL " + name + ": " + t);
			t.printStackTrace(System.out);
		}
	}

	/** The number of errors and warnings received so far: only grows, unlike the (bounded) list of messages kept. */
	static int problemCount(final VkDebugMessenger messenger) {
		return messenger.errorCount() + messenger.warningCount();
	}

	/**
	 * The errors and warnings received since a count taken by {@link #problemCount}, but the loader's about the layers the check
	 * turns off. The last messages of the kept list are the new ones, however many the list dropped.
	 */
	static List<String> unexpected(final VkDebugMessenger messenger, final int fromCount) {
		final List<String> problems = messenger.problems();
		final int received = Math.max(0, VkDeviceSmoke.problemCount(messenger) - fromCount);
		return problems.subList(Math.max(0, problems.size() - received), problems.size()).stream()
				.filter(problem -> !problem.contains(VkDeviceSmoke.OWN_LAYER_FILTER)).toList();
	}

	static void require(final boolean condition, final String message) {
		if (!condition) {
			throw new IllegalStateException(message);
		}
	}

	/**
	 * Run the check.
	 * @param args none
	 */
	public static void main(final String[] args) {
		final boolean debug = DebugSetting.enabled();
		try (VulkanInstance instance = VulkanInstance.create("gale vk-device-check", List.of(), debug)) {
			System.out.println("loader: Vulkan " + Vk.versionText(instance.loaderVersion()) + "; bindings from vk.xml " + Vk.REGISTRY_VERSION);
			System.out.println("instance extensions: " + instance.extensions() + "; layers: " + instance.layers());
			if (debug) {
				VkDeviceSmoke.check("the validation layer and the messenger are on (-Dgale.debug=true)", () -> {
					VkDeviceSmoke.require(instance.layers().contains(VulkanInstance.VALIDATION_LAYER), VulkanInstance.VALIDATION_LAYER + " is not enabled");
					VkDeviceSmoke.require(instance.messenger() != null, "no debug messenger");
				});
			}
			final List<GpuInfo> gpus = instance.describeDevices();
			System.out.println("devices:" + GpuChoice.report(gpus, false));
			final GpuInfo gpu;
			try {
				gpu = GpuChoice.choose(gpus, System.getProperty(GpuChoice.DEVICE_PROPERTY), false);
			} catch (final RenderException e) {
				System.out.println("FAIL the choice of the device: " + e.getMessage());
				System.exit(1);
				return;
			}
			final String refusal = GpuChoice.automatedCheckRefusal(gpu, System.getenv(GpuChoice.ALLOW_GPU_ENV));
			if (refusal != null) {
				System.out.println("FAIL " + refusal);
				System.exit(1);
				return;
			}
			System.out.println("chosen: " + gpu.summary());
			VkDeviceSmoke.printCapabilities(instance, gpu);
			final VkDebugMessenger messenger = instance.messenger();
			if (messenger != null) {
				VkDeviceSmoke.check("the validation layer checks the synchronization (VK_KHRONOS_VALIDATION_VALIDATE_SYNC=true)", () -> {
					final String enabled = messenger.notes().stream().filter(note -> note.contains("CURRENT-VALIDATION-ENABLED")).findFirst().orElse("");
					System.out.println("  " + enabled.replace('\n', ' ').replaceAll("\\s+", " "));
					VkDeviceSmoke.require(enabled.contains("Synchronization"), "the layer does not say it checks the synchronization");
				});
			}
			VkDeviceSmoke.checkCleanupOnFailure(instance, gpu, debug);
			final int[] mark = { 0 };
			try (VulkanDevice device = new VulkanDevice(instance, gpu, false); Owned owned = new Owned(); Arena arena = Arena.ofConfined()) {
				System.out.println("device: queue family " + device.queueFamily() + ", features " + device.features() + ", extensions " + device.extensions()
						+ ", vkCmd* linked as critical: " + (messenger == null));
				VkDeviceSmoke.check("VK_EXT_extended_dynamic_state is enabled when the device offers it with its feature (the workaround for Mesa issue 16948)",
						() -> VkDeviceSmoke.require(device.extensions().contains(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME) == (gpu.extensions()
								.contains(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME) && gpu.features().contains(GpuFeature.EXTENDED_DYNAMIC_STATE)),
								"enabled extensions " + device.extensions() + ", the device has the feature: " + gpu.features().contains(GpuFeature.EXTENDED_DYNAMIC_STATE)));
				final Target target = VkDeviceSmoke.makeTarget(device, arena, owned);
				// Destroyed first: nothing the GPU may still use is destroyed, even after a failed check.
				owned.add(() -> device.functions().vkDeviceWaitIdle(device.handle()));
				VkDeviceSmoke.check("a 64x64 RGBA8 image cleared by vkCmdBeginRendering (CLEAR) and a rectangle by vkCmdClearAttachments, copied to a host buffer: exact bytes",
						() -> VkDeviceSmoke.clearAndRead(device, target));
				VkDeviceSmoke.check("the timeline is at 1 after the submission", () -> VkDeviceSmoke.require(device.timelineValue() == 1,
						"timeline at " + device.timelineValue()));
				VkDeviceSmoke.check("closing the instance while the device is open is refused, naming the device", () -> {
					try {
						instance.close();
						throw new IllegalStateException("the instance closed with a device open");
					} catch (final RenderException e) {
						VkDeviceSmoke.require(e.getMessage().contains(device.gpu().name()), "the message does not name the device: " + e.getMessage());
					}
					VkDeviceSmoke.require(instance.openDevices().size() == 1, "open devices: " + instance.openDevices());
					VkDeviceSmoke.require(instance.physicalDevices().size() > 0, "the instance is not usable after the refusal");
				});
				if (messenger != null) {
					VkDeviceSmoke.check("0 validation message (warnings and errors, synchronization validation included)", () -> {
						final List<String> found = VkDeviceSmoke.unexpected(messenger, 0);
						VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
					});
					mark[0] = VkDeviceSmoke.problemCount(messenger);
					VkDeviceSmoke.check("control: the validation reports two copies into one buffer without a barrier", () -> {
						VkDeviceSmoke.copyTwiceWithoutBarrier(device, target);
						final List<String> found = VkDeviceSmoke.unexpected(messenger, mark[0]);
						VkDeviceSmoke.require(!found.isEmpty(), "the missing barrier was not reported");
						System.out.println("  reported (" + found.size() + "): " + found.get(0).substring(0, Math.min(200, found.get(0).length())));
					});
					mark[0] = VkDeviceSmoke.problemCount(messenger);
				}
			}
			VkDeviceSmoke.check("no device is open once the device is closed", () -> VkDeviceSmoke.require(instance.openDevices().isEmpty(),
					"open devices: " + instance.openDevices()));
			if (messenger != null) {
				VkDeviceSmoke.check("0 validation message at the destruction of the objects and of the device", () -> {
					final List<String> found = VkDeviceSmoke.unexpected(messenger, mark[0]);
					VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
				});
			}
			// lot R6.2: the RenderDevice on a device of its own, the validation counted from here
			VkRenderDeviceChecks.run(instance, gpu);
			// lot R6.3: the frames, each check on a device of its own
			VkFrameChecks.run(instance, gpu);
			// lot R6.4: the programs, the pipelines and their disk cache, each check on a device of its own
			VkPipelineChecks.run(instance, gpu);
			// lot R6.5: what draws in a pass, the sets, the barriers, the cost of a draw, each check on a device of its own
			VkPassChecks.run(instance, gpu);
			// lot R6.6: copies, blits, mips, then the names in a provoked message (it adds messages: last)
			VkTransferChecks.run(instance, gpu);
			if (messenger != null) {
				final long own = messenger.problems().stream().filter(problem -> problem.contains(VkDeviceSmoke.OWN_LAYER_FILTER)).count();
				System.out.println("validation: " + messenger.errorCount() + " errors and " + messenger.warningCount() + " warnings, of which the controls' (R6.1, R6.6) and " + own
						+ " loader warnings about the implicit layers this check turns off; " + messenger.infoCount() + " information messages");
			}
		} catch (final Throwable t) {
			VkDeviceSmoke.failures++;
			System.out.println("FAIL " + t);
			t.printStackTrace(System.out);
		}
		System.out.println(VkDeviceSmoke.failures == 0 ? "vk-device-check: all passed" : "vk-device-check: " + VkDeviceSmoke.failures + " failed");
		System.exit(VkDeviceSmoke.failures == 0 ? 0 : 1);
	}

	/**
	 * The partial-init cleanup (R6.1 review): a device that fails after each of its steps, then an instance that fails when
	 * its messenger is made, throw their failure, leave nothing registered and leave the validation layer silent, and a
	 * device is still made after them.
	 */
	private static void checkCleanupOnFailure(final VulkanInstance instance, final GpuInfo gpu, final boolean debug) {
		final VkDebugMessenger messenger = instance.messenger();
		final int before = messenger == null ? 0 : VkDeviceSmoke.problemCount(messenger);
		for (final String step : List.of("vkCreateDevice", "functions", "vkCreateCommandPool", "vkCreateSemaphore", "name")) {
			VkDeviceSmoke.check("a device that fails after " + step + " throws its failure and destroys what it made", () -> {
				try (VulkanDevice device = new VulkanDevice(instance, gpu, false, step)) {
					throw new IllegalStateException("the device was made: " + device);
				} catch (final RenderException e) {
					VkDeviceSmoke.require(e.getMessage().contains("failure on purpose after " + step), "another failure: " + e.getMessage());
				}
			});
		}
		VkDeviceSmoke.check("an instance that fails when its messenger is made throws its failure and destroys the instance", () -> {
			try (VulkanInstance failed = VulkanInstance.create("gale vk-device-check", List.of(), debug, true)) {
				throw new IllegalStateException("the instance was made: " + failed);
			} catch (final RenderException e) {
				VkDeviceSmoke.require(e.getMessage().contains("failure on purpose"), "another failure: " + e.getMessage());
			}
		});
		if (messenger != null) {
			VkDeviceSmoke.check("0 validation message of the instance from the failed device creations", () -> {
				final int found = VkDeviceSmoke.problemCount(messenger) - before;
				VkDeviceSmoke.require(found == 0, found + " messages after the failed creations: " + messenger.problems());
			});
		}
	}

	/** What RENDER_VULKAN.md section 12 assumed of lavapipe, and what the capabilities of R6.2 will read. */
	private static void printCapabilities(final VulkanInstance instance, final GpuInfo gpu) {
		final GpuLimits limits = gpu.limits();
		System.out.println("CAP device: " + gpu.name() + ", " + gpu.type().propertyName() + ", Vulkan " + Vk.versionText(gpu.apiVersion()) + ", driver "
				+ gpu.driverName() + " (" + gpu.driverInfo() + ")");
		System.out.println("CAP instance VK_EXT_headless_surface offered: " + instance.offeredExtensions().contains(Vk.VK_EXT_HEADLESS_SURFACE_EXTENSION_NAME));
		System.out.println("CAP VK_KHR_depth_stencil_resolve: " + gpu.extensions().contains("VK_KHR_depth_stencil_resolve") + ", supportedDepthResolveModes 0x"
				+ Integer.toHexString(limits.supportedDepthResolveModes()));
		System.out.println("CAP VK_KHR_swapchain: " + gpu.extensions().contains(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME) + ", VK_EXT_memory_budget: "
				+ gpu.extensions().contains(Vk.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME));
		for (final GpuFeature feature : GpuFeature.values()) {
			System.out.println("CAP " + feature.vkName() + ": " + gpu.features().contains(feature) + (feature.required() ? " (required)" : ""));
		}
		for (final GpuFormat format : GpuFormat.values()) {
			System.out.println("CAP format " + format + ": " + gpu.formats().contains(format));
		}
		System.out.println("CAP maxVertexOutputComponents " + limits.maxVertexOutputComponents() + ", maxImageDimension2D " + limits.maxImageDimension2D()
				+ ", maxPushConstantsSize " + limits.maxPushConstantsSize() + ", maxBoundDescriptorSets " + limits.maxBoundDescriptorSets());
		System.out.println("CAP maxPerStageDescriptorSamplers " + limits.maxPerStageDescriptorSamplers() + ", maxPerStageDescriptorSampledImages "
				+ limits.maxPerStageDescriptorSampledImages() + ", maxDescriptorSetUniformBuffersDynamic " + limits.maxDescriptorSetUniformBuffersDynamic());
		System.out.println("CAP maxUniformBufferRange " + limits.maxUniformBufferRange() + ", minUniformBufferOffsetAlignment " + limits.minUniformBufferOffsetAlignment()
				+ ", maxSamplerAnisotropy " + limits.maxSamplerAnisotropy());
		System.out.println("CAP framebufferColorSampleCounts 0x" + Integer.toHexString(limits.framebufferColorSampleCounts()) + ", framebufferDepthSampleCounts 0x"
				+ Integer.toHexString(limits.framebufferDepthSampleCounts()));
		System.out.println("CAP queue families " + gpu.queueFamilies() + ", largest DEVICE_LOCAL heap " + (gpu.deviceLocalBytes() >> 20) + " MiB");
	}

	/** Index of a memory type the requirements accept, with the properties wanted, -1 when none. */
	private static int memoryType(final VulkanDevice device, final int typeBits, final int properties) {
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment memory2 = VkPhysicalDeviceMemoryProperties2.allocate(call);
			device.instance().functions().vkGetPhysicalDeviceMemoryProperties2(device.physicalDevice(), memory2);
			final MemorySegment memory = VkPhysicalDeviceMemoryProperties2.memoryProperties(memory2);
			for (int i = 0; i < VkPhysicalDeviceMemoryProperties.memoryTypeCount(memory); i++) {
				final int flags = VkMemoryType.propertyFlags(VkPhysicalDeviceMemoryProperties.memoryTypes(memory, i));
				if ((typeBits & 1 << i) != 0 && (flags & properties) == properties) {
					return i;
				}
			}
			return -1;
		}
	}

	private static long allocateMemory(final VulkanDevice device, final Arena arena, final MemorySegment requirements, final int preferred, final int required,
			final Owned owned) {
		final int typeBits = VkMemoryRequirements.memoryTypeBits(requirements);
		int type = VkDeviceSmoke.memoryType(device, typeBits, preferred);
		if (type < 0) {
			type = VkDeviceSmoke.memoryType(device, typeBits, required);
		}
		VkDeviceSmoke.require(type >= 0, "no memory type for bits 0x" + Integer.toHexString(typeBits));
		final MemorySegment info = VkMemoryAllocateInfo.allocate(arena);
		VkMemoryAllocateInfo.allocationSize(info, VkMemoryRequirements.size(requirements));
		VkMemoryAllocateInfo.memoryTypeIndex(info, type);
		final MemorySegment out = arena.allocate(ValueLayout.JAVA_LONG);
		VkErrors.check(device.functions().vkAllocateMemory(device.handle(), info, MemorySegment.NULL, out), "smoke", "vkAllocateMemory");
		final long memory = out.get(ValueLayout.JAVA_LONG, 0);
		owned.add(() -> device.functions().vkFreeMemory(device.handle(), memory, MemorySegment.NULL));
		return memory;
	}

	private static Target makeTarget(final VulkanDevice device, final Arena arena, final Owned owned) {
		final VkDeviceFunctions vk = device.functions();
		final MemorySegment dev = device.handle();
		final MemorySegment handleOut = arena.allocate(ValueLayout.JAVA_LONG);

		final MemorySegment imageInfo = VkImageCreateInfo.allocate(arena);
		VkImageCreateInfo.imageType(imageInfo, Vk.VK_IMAGE_TYPE_2D);
		VkImageCreateInfo.format(imageInfo, Vk.VK_FORMAT_R8G8B8A8_UNORM);
		VkExtent3D.width(VkImageCreateInfo.extent(imageInfo), VkDeviceSmoke.SIZE);
		VkExtent3D.height(VkImageCreateInfo.extent(imageInfo), VkDeviceSmoke.SIZE);
		VkExtent3D.depth(VkImageCreateInfo.extent(imageInfo), 1);
		VkImageCreateInfo.mipLevels(imageInfo, 1);
		VkImageCreateInfo.arrayLayers(imageInfo, 1);
		VkImageCreateInfo.samples(imageInfo, Vk.VK_SAMPLE_COUNT_1_BIT);
		VkImageCreateInfo.tiling(imageInfo, Vk.VK_IMAGE_TILING_OPTIMAL);
		VkImageCreateInfo.usage(imageInfo, Vk.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | Vk.VK_IMAGE_USAGE_TRANSFER_SRC_BIT);
		VkImageCreateInfo.sharingMode(imageInfo, Vk.VK_SHARING_MODE_EXCLUSIVE);
		VkImageCreateInfo.initialLayout(imageInfo, Vk.VK_IMAGE_LAYOUT_UNDEFINED);
		VkErrors.check(vk.vkCreateImage(dev, imageInfo, MemorySegment.NULL, handleOut), "smoke", "vkCreateImage");
		final long image = handleOut.get(ValueLayout.JAVA_LONG, 0);
		final MemorySegment imageRequirements = VkMemoryRequirements.allocate(arena);
		vk.vkGetImageMemoryRequirements(dev, image, imageRequirements);
		// The memory is freed after the object that uses it is destroyed: registered first.
		final long imageMemory = VkDeviceSmoke.allocateMemory(device, arena, imageRequirements, Vk.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, 0, owned);
		owned.add(() -> vk.vkDestroyImage(dev, image, MemorySegment.NULL));
		device.name(Vk.VK_OBJECT_TYPE_IMAGE, image, "vk-device-check image");
		VkErrors.check(vk.vkBindImageMemory(dev, image, imageMemory, 0), "smoke", "vkBindImageMemory");

		final MemorySegment viewInfo = VkImageViewCreateInfo.allocate(arena);
		VkImageViewCreateInfo.image(viewInfo, image);
		VkImageViewCreateInfo.viewType(viewInfo, Vk.VK_IMAGE_VIEW_TYPE_2D);
		VkImageViewCreateInfo.format(viewInfo, Vk.VK_FORMAT_R8G8B8A8_UNORM);
		VkDeviceSmoke.colorRange(VkImageViewCreateInfo.subresourceRange(viewInfo));
		VkErrors.check(vk.vkCreateImageView(dev, viewInfo, MemorySegment.NULL, handleOut), "smoke", "vkCreateImageView");
		final long view = handleOut.get(ValueLayout.JAVA_LONG, 0);
		owned.add(() -> vk.vkDestroyImageView(dev, view, MemorySegment.NULL));

		final long bytes = 4L * VkDeviceSmoke.SIZE * VkDeviceSmoke.SIZE;
		final MemorySegment bufferInfo = VkBufferCreateInfo.allocate(arena);
		VkBufferCreateInfo.size(bufferInfo, bytes);
		VkBufferCreateInfo.usage(bufferInfo, Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT);
		VkBufferCreateInfo.sharingMode(bufferInfo, Vk.VK_SHARING_MODE_EXCLUSIVE);
		VkErrors.check(vk.vkCreateBuffer(dev, bufferInfo, MemorySegment.NULL, handleOut), "smoke", "vkCreateBuffer");
		final long buffer = handleOut.get(ValueLayout.JAVA_LONG, 0);
		final MemorySegment bufferRequirements = VkMemoryRequirements.allocate(arena);
		vk.vkGetBufferMemoryRequirements(dev, buffer, bufferRequirements);
		final int host = Vk.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | Vk.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
		final long bufferMemory = VkDeviceSmoke.allocateMemory(device, arena, bufferRequirements, host | Vk.VK_MEMORY_PROPERTY_HOST_CACHED_BIT, host, owned);
		owned.add(() -> vk.vkDestroyBuffer(dev, buffer, MemorySegment.NULL));
		device.name(Vk.VK_OBJECT_TYPE_BUFFER, buffer, "vk-device-check readback");
		VkErrors.check(vk.vkBindBufferMemory(dev, buffer, bufferMemory, 0), "smoke", "vkBindBufferMemory");
		final MemorySegment mapOut = arena.allocate(ValueLayout.ADDRESS);
		VkErrors.check(vk.vkMapMemory(dev, bufferMemory, 0, Vk.VK_WHOLE_SIZE, 0, mapOut), "smoke", "vkMapMemory");
		owned.add(() -> vk.vkUnmapMemory(dev, bufferMemory));
		final MemorySegment mapped = mapOut.get(ValueLayout.ADDRESS, 0).reinterpret(bytes);
		return new Target(image, view, buffer, mapped);
	}

	private static void colorRange(final MemorySegment range) {
		VkImageSubresourceRange.aspectMask(range, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
		VkImageSubresourceRange.levelCount(range, 1);
		VkImageSubresourceRange.layerCount(range, 1);
	}

	private static void imageBarrier(final VulkanDevice device, final Arena arena, final MemorySegment commandBuffer, final long image, final long srcStage,
			final long srcAccess, final int oldLayout, final long dstStage, final long dstAccess, final int newLayout) {
		final MemorySegment barrier = VkImageMemoryBarrier2.allocate(arena);
		VkImageMemoryBarrier2.srcStageMask(barrier, srcStage);
		VkImageMemoryBarrier2.srcAccessMask(barrier, srcAccess);
		VkImageMemoryBarrier2.dstStageMask(barrier, dstStage);
		VkImageMemoryBarrier2.dstAccessMask(barrier, dstAccess);
		VkImageMemoryBarrier2.oldLayout(barrier, oldLayout);
		VkImageMemoryBarrier2.newLayout(barrier, newLayout);
		VkImageMemoryBarrier2.srcQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.dstQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
		VkImageMemoryBarrier2.image(barrier, image);
		VkDeviceSmoke.colorRange(VkImageMemoryBarrier2.subresourceRange(barrier));
		final MemorySegment dependency = VkDependencyInfo.allocate(arena);
		VkDependencyInfo.imageMemoryBarrierCount(dependency, 1);
		VkDependencyInfo.pImageMemoryBarriers(dependency, barrier);
		device.functions().vkCmdPipelineBarrier2(commandBuffer, dependency);
	}

	private static void copyToBuffer(final VulkanDevice device, final Arena arena, final MemorySegment commandBuffer, final Target target) {
		final MemorySegment region = VkBufferImageCopy.allocate(arena);
		final MemorySegment layers = VkBufferImageCopy.imageSubresource(region);
		VkImageSubresourceLayers.aspectMask(layers, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
		VkImageSubresourceLayers.layerCount(layers, 1);
		VkExtent3D.width(VkBufferImageCopy.imageExtent(region), VkDeviceSmoke.SIZE);
		VkExtent3D.height(VkBufferImageCopy.imageExtent(region), VkDeviceSmoke.SIZE);
		VkExtent3D.depth(VkBufferImageCopy.imageExtent(region), 1);
		device.functions().vkCmdCopyImageToBuffer(commandBuffer, target.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, target.buffer(), 1, region);
	}

	static MemorySegment begin(final VulkanDevice device, final Arena arena) {
		final MemorySegment commandBuffer = device.allocateCommandBuffer();
		final MemorySegment beginInfo = VkCommandBufferBeginInfo.allocate(arena);
		VkCommandBufferBeginInfo.flags(beginInfo, Vk.VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT);
		VkErrors.check(device.functions().vkBeginCommandBuffer(commandBuffer, beginInfo), "smoke", "vkBeginCommandBuffer");
		return commandBuffer;
	}

	private static void clearAndRead(final VulkanDevice device, final Target made) {
		final VkDeviceFunctions vk = device.functions();
		try (Arena arena = Arena.ofConfined()) {
			made.mapped().fill((byte) 0xCD);
			final MemorySegment commandBuffer = VkDeviceSmoke.begin(device, arena);
			final boolean labels = vk.hasVkCmdBeginDebugUtilsLabelEXT() && device.instance().messenger() != null;
			if (labels) {
				final MemorySegment label = VkDebugUtilsLabelEXT.allocate(arena);
				VkDebugUtilsLabelEXT.pLabelName(label, arena.allocateFrom("vk-device-check clear"));
				vk.vkCmdBeginDebugUtilsLabelEXT(commandBuffer, label);
			}
			VkDeviceSmoke.imageBarrier(device, arena, commandBuffer, made.image(), Vk.VK_PIPELINE_STAGE_2_NONE, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_UNDEFINED,
					Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
			final MemorySegment attachment = VkRenderingAttachmentInfo.allocate(arena);
			VkRenderingAttachmentInfo.imageView(attachment, made.view());
			VkRenderingAttachmentInfo.imageLayout(attachment, Vk.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
			VkRenderingAttachmentInfo.resolveMode(attachment, Vk.VK_RESOLVE_MODE_NONE);
			VkRenderingAttachmentInfo.loadOp(attachment, Vk.VK_ATTACHMENT_LOAD_OP_CLEAR);
			VkRenderingAttachmentInfo.storeOp(attachment, Vk.VK_ATTACHMENT_STORE_OP_STORE);
			final MemorySegment clearColor = VkClearValue.color(VkRenderingAttachmentInfo.clearValue(attachment));
			for (int i = 0; i < 4; i++) {
				VkClearColorValue.float32(clearColor, i, VkDeviceSmoke.CLEAR[i]);
			}
			final MemorySegment rendering = VkRenderingInfo.allocate(arena);
			VkExtent2D.width(VkRect2D.extent(VkRenderingInfo.renderArea(rendering)), VkDeviceSmoke.SIZE);
			VkExtent2D.height(VkRect2D.extent(VkRenderingInfo.renderArea(rendering)), VkDeviceSmoke.SIZE);
			VkRenderingInfo.layerCount(rendering, 1);
			VkRenderingInfo.colorAttachmentCount(rendering, 1);
			VkRenderingInfo.pColorAttachments(rendering, attachment);
			vk.vkCmdBeginRendering(commandBuffer, rendering);
			final MemorySegment clearAttachment = VkClearAttachment.allocate(arena);
			VkClearAttachment.aspectMask(clearAttachment, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
			VkClearAttachment.colorAttachment(clearAttachment, 0);
			final MemorySegment rectColor = VkClearValue.color(VkClearAttachment.clearValue(clearAttachment));
			for (int i = 0; i < 4; i++) {
				VkClearColorValue.float32(rectColor, i, VkDeviceSmoke.RECT[i]);
			}
			final MemorySegment clearRect = VkClearRect.allocate(arena);
			VkOffset2D.x(VkRect2D.offset(VkClearRect.rect(clearRect)), VkDeviceSmoke.RECT_X);
			VkOffset2D.y(VkRect2D.offset(VkClearRect.rect(clearRect)), VkDeviceSmoke.RECT_Y);
			VkExtent2D.width(VkRect2D.extent(VkClearRect.rect(clearRect)), VkDeviceSmoke.RECT_WIDTH);
			VkExtent2D.height(VkRect2D.extent(VkClearRect.rect(clearRect)), VkDeviceSmoke.RECT_HEIGHT);
			VkClearRect.layerCount(clearRect, 1);
			vk.vkCmdClearAttachments(commandBuffer, 1, clearAttachment, 1, clearRect);
			vk.vkCmdEndRendering(commandBuffer);
			VkDeviceSmoke.imageBarrier(device, arena, commandBuffer, made.image(), Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
					Vk.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_COPY_BIT,
					Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
			VkDeviceSmoke.copyToBuffer(device, arena, commandBuffer, made);
			final MemorySegment bufferBarrier = VkBufferMemoryBarrier2.allocate(arena);
			VkBufferMemoryBarrier2.srcStageMask(bufferBarrier, Vk.VK_PIPELINE_STAGE_2_COPY_BIT);
			VkBufferMemoryBarrier2.srcAccessMask(bufferBarrier, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT);
			VkBufferMemoryBarrier2.dstStageMask(bufferBarrier, Vk.VK_PIPELINE_STAGE_2_HOST_BIT);
			VkBufferMemoryBarrier2.dstAccessMask(bufferBarrier, Vk.VK_ACCESS_2_HOST_READ_BIT);
			VkBufferMemoryBarrier2.srcQueueFamilyIndex(bufferBarrier, Vk.VK_QUEUE_FAMILY_IGNORED);
			VkBufferMemoryBarrier2.dstQueueFamilyIndex(bufferBarrier, Vk.VK_QUEUE_FAMILY_IGNORED);
			VkBufferMemoryBarrier2.buffer(bufferBarrier, made.buffer());
			VkBufferMemoryBarrier2.size(bufferBarrier, Vk.VK_WHOLE_SIZE);
			final MemorySegment dependency = VkDependencyInfo.allocate(arena);
			VkDependencyInfo.bufferMemoryBarrierCount(dependency, 1);
			VkDependencyInfo.pBufferMemoryBarriers(dependency, bufferBarrier);
			vk.vkCmdPipelineBarrier2(commandBuffer, dependency);
			if (labels) {
				vk.vkCmdEndDebugUtilsLabelEXT(commandBuffer);
			}
			VkErrors.check(vk.vkEndCommandBuffer(commandBuffer), "smoke", "vkEndCommandBuffer");
			device.submit(new MemorySegment[] { commandBuffer }, 1);
			device.waitTimeline(1);
			final MemorySegment pixels = made.mapped();
			int wrong = 0;
			String first = null;
			for (int y = 0; y < VkDeviceSmoke.SIZE; y++) {
				for (int x = 0; x < VkDeviceSmoke.SIZE; x++) {
					final boolean inRect = x >= VkDeviceSmoke.RECT_X && x < VkDeviceSmoke.RECT_X + VkDeviceSmoke.RECT_WIDTH && y >= VkDeviceSmoke.RECT_Y
							&& y < VkDeviceSmoke.RECT_Y + VkDeviceSmoke.RECT_HEIGHT;
					final byte[] expected = inRect ? VkDeviceSmoke.RECT_BYTES : VkDeviceSmoke.CLEAR_BYTES;
					for (int c = 0; c < 4; c++) {
						final byte actual = pixels.get(ValueLayout.JAVA_BYTE, 4L * (y * VkDeviceSmoke.SIZE + x) + c);
						if (actual != expected[c]) {
							wrong++;
							if (first == null) {
								first = "(" + x + ", " + y + ") channel " + c + ": " + (actual & 0xFF) + " instead of " + (expected[c] & 0xFF);
							}
						}
					}
				}
			}
			System.out.println("  pixel (0, 0) = " + VkDeviceSmoke.pixel(pixels, 0, 0) + ", pixel (" + VkDeviceSmoke.RECT_X + ", " + VkDeviceSmoke.RECT_Y + ") = "
					+ VkDeviceSmoke.pixel(pixels, VkDeviceSmoke.RECT_X, VkDeviceSmoke.RECT_Y) + ", pixel (" + (VkDeviceSmoke.RECT_X + VkDeviceSmoke.RECT_WIDTH) + ", "
					+ (VkDeviceSmoke.RECT_Y + VkDeviceSmoke.RECT_HEIGHT - 1) + ") = "
					+ VkDeviceSmoke.pixel(pixels, VkDeviceSmoke.RECT_X + VkDeviceSmoke.RECT_WIDTH, VkDeviceSmoke.RECT_Y + VkDeviceSmoke.RECT_HEIGHT - 1));
			VkDeviceSmoke.require(wrong == 0, wrong + " wrong bytes of " + 4 * VkDeviceSmoke.SIZE * VkDeviceSmoke.SIZE + ", first " + first);
		}
	}

	private static String pixel(final MemorySegment pixels, final int x, final int y) {
		final long offset = 4L * (y * VkDeviceSmoke.SIZE + x);
		return (pixels.get(ValueLayout.JAVA_BYTE, offset) & 0xFF) + "," + (pixels.get(ValueLayout.JAVA_BYTE, offset + 1) & 0xFF) + ","
				+ (pixels.get(ValueLayout.JAVA_BYTE, offset + 2) & 0xFF) + "," + (pixels.get(ValueLayout.JAVA_BYTE, offset + 3) & 0xFF);
	}

	/** The control: two copies into one buffer without a barrier between them, which the synchronization validation reports. */
	private static void copyTwiceWithoutBarrier(final VulkanDevice device, final Target target) {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment commandBuffer = VkDeviceSmoke.begin(device, arena);
			VkDeviceSmoke.copyToBuffer(device, arena, commandBuffer, target);
			VkDeviceSmoke.copyToBuffer(device, arena, commandBuffer, target);
			VkErrors.check(device.functions().vkEndCommandBuffer(commandBuffer), "smoke", "vkEndCommandBuffer");
			device.submit(new MemorySegment[] { commandBuffer }, 2);
			device.waitTimeline(2);
		}
	}
}
