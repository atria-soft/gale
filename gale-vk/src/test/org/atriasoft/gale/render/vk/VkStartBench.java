package org.atriasoft.gale.render.vk;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.List;
import java.util.function.Supplier;

import org.atriasoft.gale.Gale;

/**
 * What the thread of the window waits for while the Vulkan backend starts, step by step (tools/vk-start-bench.sh, one new Java each
 * time): the processor time of that thread, which hardly depends on the other programs of the machine, and the clock.
 * Argument {@code cold}: everything on that thread; {@code ahead}: the functions linked and the pipelines compiled by other threads.
 */
public final class VkStartBench {
	private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

	private VkStartBench() {
	}

	private static <T> T step(final String name, final Supplier<T> what) {
		final long processor = VkStartBench.THREADS.getCurrentThreadCpuTime();
		final long clock = System.nanoTime();
		final T out = what.get();
		System.out.printf("BENCH %-46s processor %7.1f ms clock %7.1f ms%n", name, (VkStartBench.THREADS.getCurrentThreadCpuTime() - processor) / 1e6,
				(System.nanoTime() - clock) / 1e6);
		return out;
	}

	/**
	 * Run the steps.
	 * @param args cold or ahead
	 */
	public static void main(final String[] args) {
		final boolean ahead = args.length > 0 && "ahead".equals(args[0]);
		Gale.init();
		final long processor = VkStartBench.THREADS.getCurrentThreadCpuTime();
		final long clock = System.nanoTime();
		if (ahead) {
			VkStartBench.step("ask for the links", () -> {
				VkLinking.start(true);
				return null;
			});
		}
		VkStartBench.step("the probe: an instance, its devices", () -> {
			try (VulkanInstance probe = VulkanInstance.create("gale", List.of(), false)) {
				return GpuChoice.choose(probe.describeDevices(), System.getProperty(GpuChoice.DEVICE_PROPERTY), false);
			}
		});
		final VulkanInstance instance = VkStartBench.step("the instance", () -> VulkanInstance.create("gale", List.of(), false));
		final GpuInfo gpu = VkStartBench.step("the choice of the device",
				() -> GpuChoice.choose(instance.describeDevices(), System.getProperty(GpuChoice.DEVICE_PROPERTY), false));
		if (GpuChoice.automatedCheckRefusal(gpu, System.getenv(GpuChoice.ALLOW_GPU_ENV)) != null) {
			throw new IllegalStateException("not on " + gpu.name());
		}
		final VulkanDevice device = VkStartBench.step("the device", () -> new VulkanDevice(instance, gpu, false));
		final VkRenderDevice render = VkStartBench.step("the render device", () -> new VkRenderDevice(device, false, null));
		render.setWindowSize(64, 48);
		final VkPipelineChecks.Programs programs = VkStartBench.step("five programs", () -> VkPipelineChecks.load(render));
		if (ahead) {
			VkStartBench.step("ask for ten pipelines", () -> {
				VkPipelineChecks.prepareAll(render, programs);
				return null;
			});
		}
		VkStartBench.step("the first use of the ten pipelines", () -> VkPipelineChecks.specialiseAll(render, programs));
		System.out.printf("BENCH %-46s processor %7.1f ms clock %7.1f ms%n", "all of it", (VkStartBench.THREADS.getCurrentThreadCpuTime() - processor) / 1e6,
				(System.nanoTime() - clock) / 1e6);
		render.close();
		instance.close();
	}
}
