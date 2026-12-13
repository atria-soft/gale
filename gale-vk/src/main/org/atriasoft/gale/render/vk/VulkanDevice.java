package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;

import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.FrameFences;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkCommandBufferAllocateInfo;
import org.atriasoft.gale.render.vk.ffi.VkCommandBufferSubmitInfo;
import org.atriasoft.gale.render.vk.ffi.VkCommandPoolCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsObjectNameInfoEXT;
import org.atriasoft.gale.render.vk.ffi.VkDeviceCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkDeviceQueueCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceQueueInfo2;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceExtendedDynamicStateFeaturesEXT;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceFeatures;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceFeatures2;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceVulkan12Features;
import org.atriasoft.gale.render.vk.ffi.VkPhysicalDeviceVulkan13Features;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreSubmitInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreTypeCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreWaitInfo;
import org.atriasoft.gale.render.vk.ffi.VkSubmitInfo2;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A raw Vulkan device (RENDER_VULKAN.md sections 3 and 5): one graphics queue, a command pool, the timeline semaphore of
 * the frames. {@link VkRenderDevice} is built on it. Render thread only.
 * <p>
 * Enabled: dynamic rendering, synchronization2, the timeline semaphore and the dynamic indexing of sampled image arrays
 * (required), the optional features of {@link GpuFeature} the device has; {@code VK_KHR_swapchain} when something is
 * presented, {@code VK_EXT_memory_budget} when offered. The vkCmd* functions are linked as critical only without a debug
 * messenger (RENDER_VULKAN.md section 1.4).
 * <p>
 * Workaround for Mesa RADV 26.3.0 and 26.3.1 (Mesa issue 16948, fixed upstream in 26.3.2 by 108edde0): RADV compiles a fragment
 * shader that writes {@code gl_FragDepth} with a separate pixel shader epilog when the depth test is dynamic (every pipeline of
 * {@link VkStates} declares {@code VK_DYNAMIC_STATE_DEPTH_TEST_ENABLE}), and only creates the cache of the epilogs of the device
 * when {@code extendedDynamicState} is enabled, which Mesa's runtime reads from the EXT feature structure alone, never from the
 * 1.3 one. Without it the first draw of a depth-writing shader (dementia's fog) crashes in {@code radv_shader_part_cache_get}.
 * So, when the physical device offers {@code VK_EXT_extended_dynamic_state} and reports the feature, the extension is enabled and
 * {@code VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.extendedDynamicState} is set ({@link #needsExtendedDynamicState}); a
 * device without it is not refused. It can be removed once Mesa 26.3.1 is no longer seen in the wild (SteamOS ships its own Mesa).
 */
public final class VulkanDevice implements AutoCloseable {
	private static final String LABEL = "vulkan";
	private static final Logger LOGGER = LoggerFactory.getLogger(VulkanDevice.class);

	private final VulkanInstance instance;
	private final GpuInfo gpu;
	private final MemorySegment physicalDevice;
	private final MemorySegment device;
	private final VkDeviceFunctions functions;
	private final int queueFamily;
	private final MemorySegment queue;
	private final long commandPool;
	private final long timeline;
	/** The frame submissions the queue accepted (render thread). */
	private long accepted;
	private final Set<GpuFeature> features;
	private final Set<String> extensions;
	private final VkScratch scratch;
	private final Arena arena = Arena.ofConfined();
	private boolean closed;

	/**
	 * Create the device of a physical device. A failure after vkCreateDevice destroys what was created, in the reverse order.
	 * @param instance the instance
	 * @param gpu the description of the chosen physical device ({@link GpuChoice#choose})
	 * @param surface whether something is presented (enables VK_KHR_swapchain)
	 * @throws RenderException when the device misses a requirement (with {@code surface}: a queue family that presents to it,
	 *         {@link GpuChoice#queueFamily}) or vkCreateDevice fails
	 */
	public VulkanDevice(final VulkanInstance instance, final GpuInfo gpu, final boolean surface) {
		this(instance, gpu, surface, null);
	}

	/**
	 * Same, failing on purpose after a step, for the check of the cleanup (VkDeviceSmoke).
	 * @param failAfter {@code vkCreateDevice} (the device made, its table not loaded yet), {@code functions},
	 *        {@code vkCreateCommandPool}, {@code vkCreateSemaphore} or {@code name}: the step after which a
	 *        {@link RenderException} is thrown; null for none
	 */
	VulkanDevice(final VulkanInstance instance, final GpuInfo gpu, final boolean surface, final String failAfter) {
		this(instance, gpu, surface, failAfter, instance.messenger() == null);
	}

	/**
	 * Same, the linking of the vkCmd* functions chosen (the measure of the cost of a draw, VkPassChecks): critical is only
	 * allowed without a debug messenger (the layer calls back into Java from inside a command).
	 * @param criticalCommands whether the vkCmd* functions are linked as critical
	 */
	VulkanDevice(final VulkanInstance instance, final GpuInfo gpu, final boolean surface, final String failAfter, final boolean criticalCommands) {
		if (criticalCommands && instance.messenger() != null) {
			throw new IllegalArgumentException("the vkCmd* functions cannot be critical with a debug messenger");
		}
		this.instance = instance;
		this.gpu = gpu;
		this.physicalDevice = instance.physicalDevices().get(gpu.index());
		final int family = GpuChoice.queueFamily(gpu, surface);
		if (family < 0 || !GpuChoice.unmet(gpu, surface).isEmpty()) {
			throw new RenderException(VulkanDevice.LABEL, gpu.summary() + " cannot be used: " + String.join(", ", GpuChoice.unmet(gpu, surface)), "");
		}
		this.queueFamily = family;
		this.features = EnumSet.noneOf(GpuFeature.class);
		this.features.addAll(gpu.features());
		final Set<String> wanted = new LinkedHashSet<>();
		if (surface) {
			wanted.add(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME);
		}
		if (gpu.extensions().contains(Vk.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME)) {
			wanted.add(Vk.VK_EXT_MEMORY_BUDGET_EXTENSION_NAME);
		}
		final boolean extendedDynamicState = VulkanDevice.needsExtendedDynamicState(gpu);
		if (extendedDynamicState) {
			wanted.add(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME);
		}
		this.extensions = Set.copyOf(wanted);
		VulkanDevice.LOGGER.debug("Vulkan device {}: extensions {}; {} (workaround for Mesa issue 16948, RADV 26.3.0 and 26.3.1)", gpu.summary(), wanted,
				extendedDynamicState ? "extendedDynamicState enabled" : "extendedDynamicState left off");
		final CleanupStack cleanup = new CleanupStack();
		try {
			this.scratch = new VkScratch(this.arena, VkScratch.DEFAULT_BYTES);
			cleanup.push("the arena", this.arena::close);
			final MethodHandle destroyDevice = VulkanDevice.linkDestroyDevice(instance);
			final MemorySegment vkDevice;
			try (VkScratch.Mark mark = this.scratch.mark()) {
				final MemorySegment priority = this.scratch.allocateFrom(ValueLayout.JAVA_FLOAT, 1.0f);
				final MemorySegment queueInfo = VkDeviceQueueCreateInfo.allocate(this.scratch);
				VkDeviceQueueCreateInfo.queueFamilyIndex(queueInfo, family);
				VkDeviceQueueCreateInfo.queueCount(queueInfo, 1);
				VkDeviceQueueCreateInfo.pQueuePriorities(queueInfo, priority);

				final MemorySegment features2 = VkPhysicalDeviceFeatures2.allocate(this.scratch);
				final MemorySegment core = VkPhysicalDeviceFeatures2.features(features2);
				VkPhysicalDeviceFeatures.shaderSampledImageArrayDynamicIndexing(core, Vk.VK_TRUE);
				VkPhysicalDeviceFeatures.fillModeNonSolid(core, this.flag(GpuFeature.FILL_MODE_NON_SOLID));
				VkPhysicalDeviceFeatures.wideLines(core, this.flag(GpuFeature.WIDE_LINES));
				VkPhysicalDeviceFeatures.depthBiasClamp(core, this.flag(GpuFeature.DEPTH_BIAS_CLAMP));
				VkPhysicalDeviceFeatures.samplerAnisotropy(core, this.flag(GpuFeature.SAMPLER_ANISOTROPY));
				final MemorySegment features12 = VkPhysicalDeviceVulkan12Features.allocate(this.scratch);
				VkPhysicalDeviceVulkan12Features.timelineSemaphore(features12, Vk.VK_TRUE);
				final MemorySegment features13 = VkPhysicalDeviceVulkan13Features.allocate(this.scratch);
				VkPhysicalDeviceVulkan13Features.dynamicRendering(features13, Vk.VK_TRUE);
				VkPhysicalDeviceVulkan13Features.synchronization2(features13, Vk.VK_TRUE);
				if (extendedDynamicState) {
					final MemorySegment featuresEds = VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.allocate(this.scratch);
					VkPhysicalDeviceExtendedDynamicStateFeaturesEXT.extendedDynamicState(featuresEds, Vk.VK_TRUE);
					Vk.chain(features2, features12, features13, featuresEds);
				} else {
					Vk.chain(features2, features12, features13);
				}

				final MemorySegment names = this.scratch.allocate(ValueLayout.ADDRESS, Math.max(1, wanted.size()));
				int i = 0;
				for (final String name : wanted) {
					names.setAtIndex(ValueLayout.ADDRESS, i++, this.scratch.allocateFrom(name));
				}
				final MemorySegment info = VkDeviceCreateInfo.allocate(this.scratch);
				VkDeviceCreateInfo.queueCreateInfoCount(info, 1);
				VkDeviceCreateInfo.pQueueCreateInfos(info, queueInfo);
				VkDeviceCreateInfo.enabledExtensionCount(info, wanted.size());
				VkDeviceCreateInfo.ppEnabledExtensionNames(info, names);
				Vk.chain(info, features2);
				final MemorySegment out = this.scratch.allocate(ValueLayout.ADDRESS);
				VkErrors.check(instance.functions().vkCreateDevice(this.physicalDevice, info, MemorySegment.NULL, out), VulkanDevice.LABEL, "vkCreateDevice");
				vkDevice = out.get(ValueLayout.ADDRESS, 0);
			}
			// Destroyed by the handle linked before the creation: the table below may fail (a driver that lacks a required
			// function), and the device made must go all the same.
			cleanup.push("the device", () -> VulkanDevice.destroyDevice(destroyDevice, vkDevice));
			instance.raiseIfFatal("vkCreateDevice");
			VulkanDevice.step(failAfter, "vkCreateDevice");
			final VkDeviceFunctions vkFunctions = new VkDeviceFunctions(instance.global(), instance.handle(), instance.functions(), vkDevice,
					criticalCommands);
			VulkanDevice.step(failAfter, "functions");
			this.device = vkDevice;
			this.functions = vkFunctions;
			try (VkScratch.Mark mark = this.scratch.mark()) {
				final MemorySegment queueInfo = VkDeviceQueueInfo2.allocate(this.scratch);
				VkDeviceQueueInfo2.queueFamilyIndex(queueInfo, family);
				final MemorySegment queueOut = this.scratch.allocate(ValueLayout.ADDRESS);
				vkFunctions.vkGetDeviceQueue2(vkDevice, queueInfo, queueOut);
				this.queue = queueOut.get(ValueLayout.ADDRESS, 0);

				final MemorySegment poolInfo = VkCommandPoolCreateInfo.allocate(this.scratch);
				VkCommandPoolCreateInfo.flags(poolInfo, Vk.VK_COMMAND_POOL_CREATE_TRANSIENT_BIT);
				VkCommandPoolCreateInfo.queueFamilyIndex(poolInfo, family);
				final MemorySegment handleOut = this.scratch.allocate(ValueLayout.JAVA_LONG);
				VkErrors.check(vkFunctions.vkCreateCommandPool(vkDevice, poolInfo, MemorySegment.NULL, handleOut), VulkanDevice.LABEL, "vkCreateCommandPool");
				final long pool = handleOut.get(ValueLayout.JAVA_LONG, 0);
				cleanup.push("the command pool", () -> vkFunctions.vkDestroyCommandPool(vkDevice, pool, MemorySegment.NULL));
				this.commandPool = pool;
				VulkanDevice.step(failAfter, "vkCreateCommandPool");

				final MemorySegment typeInfo = VkSemaphoreTypeCreateInfo.allocate(this.scratch);
				VkSemaphoreTypeCreateInfo.semaphoreType(typeInfo, Vk.VK_SEMAPHORE_TYPE_TIMELINE);
				VkSemaphoreTypeCreateInfo.initialValue(typeInfo, 0);
				final MemorySegment semaphoreInfo = Vk.chain(VkSemaphoreCreateInfo.allocate(this.scratch), typeInfo);
				VkErrors.check(vkFunctions.vkCreateSemaphore(vkDevice, semaphoreInfo, MemorySegment.NULL, handleOut), VulkanDevice.LABEL, "vkCreateSemaphore");
				final long semaphore = handleOut.get(ValueLayout.JAVA_LONG, 0);
				cleanup.push("the timeline semaphore", () -> vkFunctions.vkDestroySemaphore(vkDevice, semaphore, MemorySegment.NULL));
				this.timeline = semaphore;
				instance.raiseIfFatal("vkCreateSemaphore");
				VulkanDevice.step(failAfter, "vkCreateSemaphore");
			}
			this.name(Vk.VK_OBJECT_TYPE_COMMAND_POOL, this.commandPool, "gale command pool");
			this.name(Vk.VK_OBJECT_TYPE_SEMAPHORE, this.timeline, "gale frame timeline");
			VulkanDevice.step(failAfter, "name");
			instance.register(this);
		} catch (final RuntimeException | Error e) {
			cleanup.unwind(e);
			throw e;
		}
	}

	/**
	 * Link vkDestroyDevice before the device exists, through vkGetInstanceProcAddr(instance) (the loader's trampoline, valid for
	 * every device of the instance): the cleanup of a failed construction does not depend on the table of the device.
	 * @param instance the instance
	 * @return the handle of vkDestroyDevice
	 * @throws RenderException when the implementation does not have it (nothing is created then)
	 */
	private static MethodHandle linkDestroyDevice(final VulkanInstance instance) {
		final MemorySegment address = instance.global().procAddr(instance.handle(), "vkDestroyDevice");
		if (address.address() == 0) {
			throw new RenderException(VulkanDevice.LABEL, "vkDestroyDevice is missing from the Vulkan implementation", "");
		}
		return Linker.nativeLinker().downcallHandle(address, FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
	}

	/** Call vkDestroyDevice through the handle of {@link #linkDestroyDevice}. */
	private static void destroyDevice(final MethodHandle destroyDevice, final MemorySegment device) {
		try {
			destroyDevice.invokeExact(device, MemorySegment.NULL);
		} catch (final RuntimeException | Error e) {
			throw e;
		} catch (final Throwable e) {
			throw new IllegalStateException("vkDestroyDevice failed", e);
		}
	}

	/** The failure on purpose of the check of the cleanup. */
	private static void step(final String failAfter, final String step) {
		if (step.equals(failAfter)) {
			throw new RenderException(VulkanDevice.LABEL, "failure on purpose after " + step + " (check of the cleanup)", "");
		}
	}

	/**
	 * Whether the device is created with {@code VK_EXT_extended_dynamic_state} and its feature enabled: the workaround for Mesa issue
	 * 16948 (RADV 26.3.0 and 26.3.1, fixed in 26.3.2), see the class comment. True when the device offers the extension and reports
	 * the feature; a device without it is not refused. Pure.
	 * @param gpu the description of the physical device
	 * @return true when the extension is enabled with its feature
	 */
	static boolean needsExtendedDynamicState(final GpuInfo gpu) {
		return gpu.extensions().contains(Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME) && gpu.features().contains(GpuFeature.EXTENDED_DYNAMIC_STATE);
	}

	private int flag(final GpuFeature feature) {
		return this.features.contains(feature) ? Vk.VK_TRUE : Vk.VK_FALSE;
	}

	/**
	 * Name an object for the validation messages and the debuggers (RenderDoc); nothing outside the debug mode.
	 * @param objectType its VkObjectType
	 * @param handle its handle (the address of a dispatchable one)
	 * @param name the name
	 */
	public void name(final int objectType, final long handle, final String name) {
		if (this.instance.messenger() == null || !this.functions.hasVkSetDebugUtilsObjectNameEXT()) {
			return;
		}
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment info = VkDebugUtilsObjectNameInfoEXT.allocate(this.scratch);
			VkDebugUtilsObjectNameInfoEXT.objectType(info, objectType);
			VkDebugUtilsObjectNameInfoEXT.objectHandle(info, handle);
			VkDebugUtilsObjectNameInfoEXT.pObjectName(info, this.scratch.allocateFrom(name));
			VkErrors.check(this.functions.vkSetDebugUtilsObjectNameEXT(this.device, info), VulkanDevice.LABEL, "vkSetDebugUtilsObjectNameEXT");
		}
	}

	/**
	 * Allocate a primary command buffer from the pool.
	 * @return the VkCommandBuffer
	 */
	public MemorySegment allocateCommandBuffer() {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment info = VkCommandBufferAllocateInfo.allocate(this.scratch);
			VkCommandBufferAllocateInfo.commandPool(info, this.commandPool);
			VkCommandBufferAllocateInfo.level(info, Vk.VK_COMMAND_BUFFER_LEVEL_PRIMARY);
			VkCommandBufferAllocateInfo.commandBufferCount(info, 1);
			final MemorySegment out = this.scratch.allocate(ValueLayout.ADDRESS);
			VkErrors.check(this.functions.vkAllocateCommandBuffers(this.device, info, out), VulkanDevice.LABEL, "vkAllocateCommandBuffers");
			return out.get(ValueLayout.ADDRESS, 0);
		}
	}

	/**
	 * Submit command buffers that bring the timeline to a value once they are done.
	 * @param commandBuffers the command buffers, in order
	 * @param signalValue the value of the timeline once they are done, above its current one
	 */
	public void submit(final MemorySegment[] commandBuffers, final long signalValue) {
		this.submit(commandBuffers, signalValue, 0, 0);
	}

	/**
	 * Submit command buffers that bring the timeline to a value once they are done, presenting an image of the swapchain
	 * (RENDER_VULKAN.md section 5): they wait for its acquisition before they write the colour, and signal that it is rendered
	 * for the presentation.
	 * @param commandBuffers the command buffers, in order
	 * @param signalValue the value of the timeline once they are done, above its current one
	 * @param acquired the binary semaphore the acquisition signals, waited at the colour output; 0 for none
	 * @param rendered the binary semaphore the presentation waits, signalled once they are done; 0 for none
	 */
	public void submit(final MemorySegment[] commandBuffers, final long signalValue, final long acquired, final long rendered) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment buffers = VkCommandBufferSubmitInfo.allocateArray(this.scratch, commandBuffers.length);
			for (int i = 0; i < commandBuffers.length; i++) {
				VkCommandBufferSubmitInfo.commandBuffer(VkCommandBufferSubmitInfo.at(buffers, i), commandBuffers[i]);
			}
			final MemorySegment signals = VkSemaphoreSubmitInfo.allocateArray(this.scratch, rendered != 0 ? 2 : 1);
			final MemorySegment signal = VkSemaphoreSubmitInfo.at(signals, 0);
			VkSemaphoreSubmitInfo.semaphore(signal, this.timeline);
			VkSemaphoreSubmitInfo.value(signal, signalValue);
			VkSemaphoreSubmitInfo.stageMask(signal, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
			if (rendered != 0) {
				final MemorySegment present = VkSemaphoreSubmitInfo.at(signals, 1);
				VkSemaphoreSubmitInfo.semaphore(present, rendered);
				VkSemaphoreSubmitInfo.stageMask(present, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
			}
			final MemorySegment submit = VkSubmitInfo2.allocate(this.scratch);
			if (acquired != 0) {
				final MemorySegment wait = VkSemaphoreSubmitInfo.allocate(this.scratch);
				VkSemaphoreSubmitInfo.semaphore(wait, acquired);
				VkSemaphoreSubmitInfo.stageMask(wait, Vk.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT);
				VkSubmitInfo2.waitSemaphoreInfoCount(submit, 1);
				VkSubmitInfo2.pWaitSemaphoreInfos(submit, wait);
			}
			VkSubmitInfo2.commandBufferInfoCount(submit, commandBuffers.length);
			VkSubmitInfo2.pCommandBufferInfos(submit, buffers);
			VkSubmitInfo2.signalSemaphoreInfoCount(submit, rendered != 0 ? 2 : 1);
			VkSubmitInfo2.pSignalSemaphoreInfos(submit, signals);
			final int result = this.functions.vkQueueSubmit2(this.queue, 1, submit, 0);
			if (result == Vk.VK_SUCCESS) {
				// before raiseIfFatal can throw: the queue took the submission, so it will wait the semaphore of the acquisition
				this.accepted++;
			}
			VkErrors.check(result, VulkanDevice.LABEL, "vkQueueSubmit2");
			this.instance.raiseIfFatal("vkQueueSubmit2");
		}
	}

	/**
	 * How many frame submissions the queue accepted ({@link #submit(MemorySegment[], long, long, long)} got VK_SUCCESS from
	 * vkQueueSubmit2), counted before a fatal validation message makes the call throw: a caller that sees an exception compares it
	 * to the count it read before, to know whether the semaphores of the submission are consumed. Render thread.
	 * @return the count
	 */
	public long acceptedSubmissions() {
		return this.accepted;
	}

	/**
	 * Submit command buffers without a semaphore, then wait until the queue is idle: the uploads outside a frame
	 * (RENDER_VULKAN.md section 4.4) and the checks. Never inside a frame: the timeline does not move.
	 * @param commandBuffers the command buffers, in order
	 */
	public void submitAndWaitIdle(final MemorySegment[] commandBuffers) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment buffers = VkCommandBufferSubmitInfo.allocateArray(this.scratch, commandBuffers.length);
			for (int i = 0; i < commandBuffers.length; i++) {
				VkCommandBufferSubmitInfo.commandBuffer(VkCommandBufferSubmitInfo.at(buffers, i), commandBuffers[i]);
			}
			final MemorySegment submit = VkSubmitInfo2.allocate(this.scratch);
			VkSubmitInfo2.commandBufferInfoCount(submit, commandBuffers.length);
			VkSubmitInfo2.pCommandBufferInfos(submit, buffers);
			VkErrors.check(this.functions.vkQueueSubmit2(this.queue, 1, submit, 0), VulkanDevice.LABEL, "vkQueueSubmit2");
			this.instance.raiseIfFatal("vkQueueSubmit2");
		}
		VkErrors.check(this.functions.vkQueueWaitIdle(this.queue), VulkanDevice.LABEL, "vkQueueWaitIdle");
	}

	/**
	 * Wait for the signal of a binary semaphore on the queue (an empty submission), then until the queue is idle: the semaphore
	 * may be signalled again (the acquisition of an image whose frame was not submitted).
	 * @param semaphore the binary semaphore, signalled or with a signal pending
	 */
	public void consume(final long semaphore) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment wait = VkSemaphoreSubmitInfo.allocate(this.scratch);
			VkSemaphoreSubmitInfo.semaphore(wait, semaphore);
			VkSemaphoreSubmitInfo.stageMask(wait, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
			final MemorySegment submit = VkSubmitInfo2.allocate(this.scratch);
			VkSubmitInfo2.waitSemaphoreInfoCount(submit, 1);
			VkSubmitInfo2.pWaitSemaphoreInfos(submit, wait);
			VkErrors.check(this.functions.vkQueueSubmit2(this.queue, 1, submit, 0), VulkanDevice.LABEL, "vkQueueSubmit2");
			this.instance.raiseIfFatal("vkQueueSubmit2");
		}
		VkErrors.check(this.functions.vkQueueWaitIdle(this.queue), VulkanDevice.LABEL, "vkQueueWaitIdle");
	}

	/**
	 * Wait until the timeline reaches a value: by steps of {@link FrameFences#WAIT_STEP_NANOS}, a lost device after
	 * {@link FrameFences#LOST_AFTER_NANOS} (the rules of the GL frames).
	 * @param value the value
	 * @throws DeviceLostException when the wait lasts too long or the device is lost
	 */
	public void waitTimeline(final long value) {
		long waited = 0;
		while (!this.awaitTimeline(value, FrameFences.WAIT_STEP_NANOS)) {
			waited += FrameFences.WAIT_STEP_NANOS;
			if (waited >= FrameFences.LOST_AFTER_NANOS) {
				throw new DeviceLostException("the timeline did not reach " + value + " in " + waited / 1_000_000_000L + " s (it is at " + this.timelineValue() + ")",
						"");
			}
		}
	}

	/**
	 * Wait once for a value of the timeline (one step of {@link #waitTimeline}, the wait of {@link FrameFences} for the frames).
	 * @param value the value
	 * @param timeoutNanos the longest wait
	 * @return true once the timeline reached it, false when the time ran out
	 * @throws DeviceLostException when the device is lost
	 */
	public boolean awaitTimeline(final long value, final long timeoutNanos) {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment semaphores = this.scratch.allocateFrom(ValueLayout.JAVA_LONG, this.timeline);
			final MemorySegment values = this.scratch.allocateFrom(ValueLayout.JAVA_LONG, value);
			final MemorySegment info = VkSemaphoreWaitInfo.allocate(this.scratch);
			VkSemaphoreWaitInfo.semaphoreCount(info, 1);
			VkSemaphoreWaitInfo.pSemaphores(info, semaphores);
			VkSemaphoreWaitInfo.pValues(info, values);
			final long start = System.nanoTime();
			final int result = this.functions.vkWaitSemaphores(this.device, info, timeoutNanos);
			// the wait of a frame's fence: the time the frame blocks on the GPU (the Perf: lines)
			Diagnostics.perf().gpuWait(System.nanoTime() - start);
			if (result == Vk.VK_SUCCESS) {
				return true;
			}
			if (result != Vk.VK_TIMEOUT) {
				throw VkErrors.error(result, VulkanDevice.LABEL, "vkWaitSemaphores");
			}
			return false;
		}
	}

	/**
	 * The current value of the timeline.
	 * @return the value of the last frame the GPU finished
	 */
	public long timelineValue() {
		try (VkScratch.Mark mark = this.scratch.mark()) {
			final MemorySegment out = this.scratch.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.functions.vkGetSemaphoreCounterValue(this.device, this.timeline, out), VulkanDevice.LABEL, "vkGetSemaphoreCounterValue");
			return out.get(ValueLayout.JAVA_LONG, 0);
		}
	}

	/**
	 * The scratch memory of the render thread.
	 * @return the allocator
	 */
	public VkScratch scratch() {
		return this.scratch;
	}

	/**
	 * The instance.
	 * @return it
	 */
	public VulkanInstance instance() {
		return this.instance;
	}

	/**
	 * The description of the physical device.
	 * @return it
	 */
	public GpuInfo gpu() {
		return this.gpu;
	}

	/**
	 * The VkPhysicalDevice.
	 * @return the handle
	 */
	public MemorySegment physicalDevice() {
		return this.physicalDevice;
	}

	/**
	 * The VkDevice.
	 * @return the handle
	 */
	public MemorySegment handle() {
		return this.device;
	}

	/**
	 * The functions of the device.
	 * @return the table
	 */
	public VkDeviceFunctions functions() {
		return this.functions;
	}

	/**
	 * The index of the queue family.
	 * @return the index
	 */
	public int queueFamily() {
		return this.queueFamily;
	}

	/**
	 * The VkQueue.
	 * @return the handle
	 */
	public MemorySegment queue() {
		return this.queue;
	}

	/**
	 * The VkCommandPool.
	 * @return the handle
	 */
	public long commandPool() {
		return this.commandPool;
	}

	/**
	 * The timeline VkSemaphore.
	 * @return the handle
	 */
	public long timeline() {
		return this.timeline;
	}

	/**
	 * The enabled features.
	 * @return the required ones and the optional ones the device has
	 */
	public Set<GpuFeature> features() {
		return Collections.unmodifiableSet(this.features);
	}

	/**
	 * The enabled device extensions.
	 * @return their names
	 */
	public Set<String> extensions() {
		return this.extensions;
	}

	/** Wait for the device, then destroy the semaphore, the pool and the device; the instance can be closed after that, not before. */
	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		this.functions.vkDeviceWaitIdle(this.device);
		this.functions.vkDestroySemaphore(this.device, this.timeline, MemorySegment.NULL);
		this.functions.vkDestroyCommandPool(this.device, this.commandPool, MemorySegment.NULL);
		this.functions.vkDestroyDevice(this.device, MemorySegment.NULL);
		this.arena.close();
		this.instance.unregister(this);
	}
}
