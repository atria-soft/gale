package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The choice of the Vulkan device, on made-up descriptions (RENDER_VULKAN.md section 3.3). */
class GpuChoiceTest {
	private static final GpuLimits LIMITS = new GpuLimits(16384, 128, 8, 16, 16, 8, 65536, 64, 128, 16.0f, 0x5, 0x5, 0xF);
	private static final int GRAPHICS = Vk.VK_QUEUE_GRAPHICS_BIT | Vk.VK_QUEUE_TRANSFER_BIT;
	private static final GpuInfo LLVMPIPE = GpuChoiceTest.gpu(0, "llvmpipe (LLVM 21.1.6, 256 bits)", GpuType.CPU, 0);
	private static final GpuInfo NVIDIA = GpuChoiceTest.gpu(1, "NVIDIA GeForce RTX 4070", GpuType.DISCRETE, 12L << 30);
	private static final GpuInfo INTEL = GpuChoiceTest.gpu(2, "Intel(R) UHD Graphics 770", GpuType.INTEGRATED, 2L << 30);

	private static GpuInfo gpu(final int index, final String name, final GpuType type, final long deviceLocal) {
		return new GpuInfo(index, name, type, Vk.makeApiVersion(0, 1, 4, 300), 1, "driver", "", Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME),
				EnumSet.allOf(GpuFeature.class), List.of(new QueueFamily(GpuChoiceTest.GRAPHICS, 1, true)), EnumSet.allOf(GpuFormat.class), GpuChoiceTest.LIMITS,
				deviceLocal);
	}

	private static GpuInfo withFeatures(final GpuInfo gpu, final Set<GpuFeature> features) {
		return new GpuInfo(gpu.index(), gpu.name(), gpu.type(), gpu.apiVersion(), gpu.driverVersion(), gpu.driverName(), gpu.driverInfo(), gpu.extensions(),
				features, gpu.queueFamilies(), gpu.formats(), gpu.limits(), gpu.deviceLocalBytes());
	}

	private static GpuInfo withVersion(final GpuInfo gpu, final int apiVersion) {
		return new GpuInfo(gpu.index(), gpu.name(), gpu.type(), apiVersion, gpu.driverVersion(), gpu.driverName(), gpu.driverInfo(), gpu.extensions(),
				gpu.features(), gpu.queueFamilies(), gpu.formats(), gpu.limits(), gpu.deviceLocalBytes());
	}

	@Test
	void theDefaultOrderPrefersADiscreteThenAnIntegratedThenACpuDevice() {
		assertEquals(GpuChoiceTest.NVIDIA, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE, GpuChoiceTest.NVIDIA, GpuChoiceTest.INTEL), null, false));
		assertEquals(GpuChoiceTest.INTEL, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE, GpuChoiceTest.INTEL), "", false));
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE), null, false));
	}

	@Test
	void betweenTwoDevicesOfOneTypeTheLargestDeviceLocalHeapWins() {
		final GpuInfo small = GpuChoiceTest.gpu(0, "small", GpuType.DISCRETE, 4L << 30);
		final GpuInfo large = GpuChoiceTest.gpu(1, "large", GpuType.DISCRETE, 8L << 30);
		assertEquals(large, GpuChoice.choose(List.of(small, large), null, false));
	}

	@Test
	void aDeviceThatMissesARequirementIsSkippedByTheDefaultOrder() {
		final GpuInfo old = GpuChoiceTest.withVersion(GpuChoiceTest.NVIDIA, Vk.makeApiVersion(0, 1, 2, 0));
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(List.of(old, GpuChoiceTest.LLVMPIPE), null, false));
	}

	@Test
	void theRequestTakesAnIndexATypeOrAPieceOfTheNameCaseIgnored() {
		final List<GpuInfo> all = List.of(GpuChoiceTest.LLVMPIPE, GpuChoiceTest.NVIDIA, GpuChoiceTest.INTEL);
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(all, "cpu", false));
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(all, "LLVMpipe", false));
		assertEquals(GpuChoiceTest.INTEL, GpuChoice.choose(all, "2", false));
		assertEquals(GpuChoiceTest.INTEL, GpuChoice.choose(all, "integrated", false));
		assertEquals(GpuChoiceTest.NVIDIA, GpuChoice.choose(all, " nvidia ", false));
	}

	@Test
	void aRequestedDeviceThatMissesARequirementIsRefusedNeverReplaced() {
		final GpuInfo noTimeline = GpuChoiceTest.withFeatures(GpuChoiceTest.LLVMPIPE,
				EnumSet.complementOf(EnumSet.of(GpuFeature.TIMELINE_SEMAPHORE)));
		final RenderException error = assertThrows(RenderException.class, () -> GpuChoice.choose(List.of(noTimeline, GpuChoiceTest.NVIDIA), "cpu", false));
		assertTrue(error.getMessage().contains("gale.vk.device=cpu asks for does not fit"), error.getMessage());
		assertTrue(error.getMessage().contains("#0 llvmpipe (LLVM 21.1.6, 256 bits) (cpu, Vulkan 1.4.300): no timelineSemaphore"), error.getMessage());
		assertTrue(error.getMessage().contains("#1 NVIDIA GeForce RTX 4070 (discrete, Vulkan 1.4.300): fits"), error.getMessage());
	}

	@Test
	void aRequestNoDeviceMatchesIsRefused() {
		final RenderException error = assertThrows(RenderException.class, () -> GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE), "radeon", false));
		assertTrue(error.getMessage().contains("no Vulkan device matches gale.vk.device=radeon"), error.getMessage());
		final RenderException none = assertThrows(RenderException.class, () -> GpuChoice.choose(List.of(), null, false));
		assertTrue(none.getMessage().contains("no Vulkan device"), none.getMessage());
	}

	@Test
	void anIndexTooLargeForAnIntIsARefusalNotANumberFormatException() {
		final List<GpuInfo> all = List.of(GpuChoiceTest.LLVMPIPE, GpuChoiceTest.NVIDIA);
		for (final String request : List.of("99999999999", "2147483648", "99999999999999999999999999")) {
			final RenderException error = assertThrows(RenderException.class, () -> GpuChoice.choose(all, request, false));
			assertTrue(error.getMessage().contains("no Vulkan device matches gale.vk.device=" + request), error.getMessage());
		}
		assertEquals(false, GpuChoice.matches(GpuChoiceTest.LLVMPIPE, "99999999999"));
		assertEquals(GpuChoiceTest.NVIDIA, GpuChoice.choose(all, "1", false));
	}

	@Test
	void aDeviceThatPresentsToTheWindowIsChosenForIt() {
		// lot R6.7: a surface exists, the device needs a graphics queue family that presents to it
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE), null, true));
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE), null, false));
		final GpuInfo blind = new GpuInfo(1, "blind", GpuType.DISCRETE, Vk.API_VERSION_1_3, 1, "", "", Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME),
				EnumSet.allOf(GpuFeature.class), List.of(new QueueFamily(GpuChoiceTest.GRAPHICS, 1, false)), EnumSet.allOf(GpuFormat.class), GpuChoiceTest.LIMITS,
				8L << 30);
		// the discrete device first off screen, the one that presents with a window
		assertEquals(blind, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE, blind), null, false));
		assertEquals(GpuChoiceTest.LLVMPIPE, GpuChoice.choose(List.of(GpuChoiceTest.LLVMPIPE, blind), null, true));
		final RenderException error = assertThrows(RenderException.class, () -> GpuChoice.choose(List.of(blind), null, true));
		assertTrue(error.getMessage().contains("no graphics queue that presents to the window"), error.getMessage());
	}

	@Test
	void eachRequirementHasItsReason() {
		assertEquals(List.of(), GpuChoice.unmet(GpuChoiceTest.LLVMPIPE, true));
		assertEquals(List.of("Vulkan 1.2.0 < 1.3"), GpuChoice.unmet(GpuChoiceTest.withVersion(GpuChoiceTest.LLVMPIPE, Vk.makeApiVersion(0, 1, 2, 0)), false));
		assertEquals(List.of("no dynamicRendering", "no synchronization2", "no timelineSemaphore", "no shaderSampledImageArrayDynamicIndexing"),
				GpuChoice.unmet(GpuChoiceTest.withFeatures(GpuChoiceTest.LLVMPIPE, EnumSet.noneOf(GpuFeature.class)), false));
		// optional features are not requirements
		assertEquals(List.of(), GpuChoice.unmet(GpuChoiceTest.withFeatures(GpuChoiceTest.LLVMPIPE, EnumSet.of(GpuFeature.DYNAMIC_RENDERING,
				GpuFeature.SYNCHRONIZATION2, GpuFeature.TIMELINE_SEMAPHORE, GpuFeature.SAMPLED_IMAGE_ARRAY_DYNAMIC_INDEXING)), false));
		final GpuInfo bare = new GpuInfo(0, "bare", GpuType.CPU, Vk.API_VERSION_1_3, 1, "", "", Set.of(), EnumSet.allOf(GpuFeature.class),
				List.of(new QueueFamily(Vk.VK_QUEUE_TRANSFER_BIT, 1, false)), EnumSet.of(GpuFormat.RGBA8),
				new GpuLimits(4096, 64, 4, 16, 8, 8, 16384, 256, 64, 1.0f, 1, 1, 0), 0);
		assertEquals(List.of("no graphics queue", "BGRA8 is not sampled, attachable and blittable", "no depth format (D24 or D32F, sampled and attachable)",
				"maxPushConstantsSize 64 < 128", "maxPerStageDescriptorSampledImages 8 < 16"), GpuChoice.unmet(bare, false));
		assertTrue(GpuChoice.unmet(bare, true).containsAll(List.of("no graphics queue that presents to the window", "no VK_KHR_swapchain")));
	}

	@Test
	void eitherDepthFormatIsEnough() {
		final GpuInfo d32Only = new GpuInfo(0, "amd", GpuType.DISCRETE, Vk.API_VERSION_1_3, 1, "", "", Set.of(), EnumSet.allOf(GpuFeature.class),
				List.of(new QueueFamily(GpuChoiceTest.GRAPHICS, 1, false)), EnumSet.of(GpuFormat.RGBA8, GpuFormat.BGRA8, GpuFormat.D32F), GpuChoiceTest.LIMITS, 0);
		assertEquals(List.of(), GpuChoice.unmet(d32Only, false));
	}

	@Test
	void theQueueFamilyIsTheFirstGraphicsOneThatPresentsWhenThereIsASurface() {
		final GpuInfo gpu = new GpuInfo(0, "split", GpuType.DISCRETE, Vk.API_VERSION_1_3, 1, "", "", Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME),
				EnumSet.allOf(GpuFeature.class), List.of(new QueueFamily(Vk.VK_QUEUE_COMPUTE_BIT, 4, true), new QueueFamily(GpuChoiceTest.GRAPHICS, 1, false),
						new QueueFamily(GpuChoiceTest.GRAPHICS, 0, true), new QueueFamily(GpuChoiceTest.GRAPHICS, 2, true)),
				EnumSet.allOf(GpuFormat.class), GpuChoiceTest.LIMITS, 0);
		assertEquals(1, GpuChoice.queueFamily(gpu, false));
		assertEquals(3, GpuChoice.queueFamily(gpu, true));
	}

	@Test
	void theAutomatedChecksRefuseADeviceThatIsNotACpuUnlessAllowed() {
		assertNull(GpuChoice.automatedCheckRefusal(GpuChoiceTest.LLVMPIPE, null));
		assertTrue(GpuChoice.automatedCheckRefusal(GpuChoiceTest.NVIDIA, null).contains("GALE_VK_ALLOW_GPU=1"));
		assertTrue(GpuChoice.automatedCheckRefusal(GpuChoiceTest.NVIDIA, "0") != null);
		assertNull(GpuChoice.automatedCheckRefusal(GpuChoiceTest.NVIDIA, "1"));
	}

	@Test
	void theTypeOfAnUnknownValueIsOther() {
		assertEquals(GpuType.CPU, GpuType.of(Vk.VK_PHYSICAL_DEVICE_TYPE_CPU));
		assertEquals(GpuType.OTHER, GpuType.of(42));
	}
}
