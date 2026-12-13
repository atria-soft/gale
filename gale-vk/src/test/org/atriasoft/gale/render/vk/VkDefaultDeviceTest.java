package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** R6bis: the default never lands on a software Vulkan device (made-up descriptions, nothing loaded). */
class VkDefaultDeviceTest {
	private static final GpuInfo LLVMPIPE = GpuChoiceTest.gpu(0, "llvmpipe (LLVM 21.1.6, 256 bits)", GpuType.CPU, 0);
	private static final GpuInfo RADV = GpuChoiceTest.gpu(1, "AMD Radeon 780M (RADV PHOENIX)", GpuType.INTEGRATED, 2L << 30);
	private static final GpuInfo NVIDIA = GpuChoiceTest.gpu(2, "NVIDIA GeForce RTX 4070", GpuType.DISCRETE, 12L << 30);

	@Test
	void theVulkanProviderIsAboveOpenGlSinceR6bis() {
		assertEquals(200, VkBackendProvider.PRIORITY);
		assertEquals(200, new VkBackendProvider().priority());
	}

	@Test
	void aCpuDeviceIsSoftware() {
		assertTrue(VkBackendProvider.isSoftware(VkDefaultDeviceTest.LLVMPIPE));
		assertTrue(VkBackendProvider.isSoftware(GpuChoiceTest.gpu(0, "something", GpuType.CPU, 0)));
	}

	@Test
	void aNameOfMesasSoftwareRasterizersIsSoftwareWhateverItsType() {
		assertTrue(VkBackendProvider.isSoftware(GpuChoiceTest.gpu(0, "Lavapipe", GpuType.OTHER, 0)));
		assertTrue(VkBackendProvider.isSoftware(GpuChoiceTest.gpu(0, "llvmpipe (LLVM 19)", GpuType.VIRTUAL, 0)));
	}

	@Test
	void aRealGpuIsNotSoftware() {
		assertFalse(VkBackendProvider.isSoftware(VkDefaultDeviceTest.RADV));
		assertFalse(VkBackendProvider.isSoftware(VkDefaultDeviceTest.NVIDIA));
	}

	@Test
	void theDefaultRefusesASoftwareDeviceAndSaysWhy() {
		final String reason = VkBackendProvider.softwareReason(VkDefaultDeviceTest.LLVMPIPE, null);
		assertTrue(reason != null && reason.contains("software") && reason.contains("llvmpipe") && reason.contains("-Dgale.backend=vulkan")
				&& reason.contains("-Dgale.vk.device=cpu"), reason);
		assertEquals(reason, VkBackendProvider.softwareReason(VkDefaultDeviceTest.LLVMPIPE, "  "));
	}

	@Test
	void aDeviceAskedForIsAcceptedEvenWhenSoftware() {
		assertNull(VkBackendProvider.softwareReason(VkDefaultDeviceTest.LLVMPIPE, "cpu"));
		assertNull(VkBackendProvider.softwareReason(VkDefaultDeviceTest.LLVMPIPE, "llvmpipe"));
	}

	@Test
	void aRealGpuIsAcceptedByTheDefault() {
		assertNull(VkBackendProvider.softwareReason(VkDefaultDeviceTest.RADV, null));
		assertNull(VkBackendProvider.softwareReason(VkDefaultDeviceTest.NVIDIA, ""));
	}

	@Test
	void aRealGpuThatCannotPresentLeavesTheSoftwareDeviceToTheDefaultOnlyWithAWayOut() {
		final String reason = VkBackendProvider.presentationReason(VkDefaultDeviceTest.NVIDIA, VkDefaultDeviceTest.LLVMPIPE, null, null, "sdl");
		assertTrue(reason != null && reason.contains("NVIDIA GeForce RTX 4070") && reason.contains("cannot present to the window 'sdl'")
				&& reason.contains("llvmpipe") && reason.contains("-Dgale.backend=gl") && reason.contains("-Dgale.backend=vulkan"), reason);
	}

	@Test
	void aSoftwareDeviceIsKeptWhenTheBackendOrTheDeviceWasNamedOrTheProbeSawItToo() {
		assertNull(VkBackendProvider.presentationReason(VkDefaultDeviceTest.NVIDIA, VkDefaultDeviceTest.LLVMPIPE, null, "vulkan", "sdl"));
		assertNull(VkBackendProvider.presentationReason(VkDefaultDeviceTest.NVIDIA, VkDefaultDeviceTest.LLVMPIPE, "cpu", null, "sdl"));
		assertNull(VkBackendProvider.presentationReason(VkDefaultDeviceTest.LLVMPIPE, VkDefaultDeviceTest.LLVMPIPE, null, null, "sdl"));
		assertNull(VkBackendProvider.presentationReason(null, VkDefaultDeviceTest.LLVMPIPE, null, null, "sdl"));
	}

	@Test
	void aRealGpuThatPresentsIsNeverStopped() {
		assertNull(VkBackendProvider.presentationReason(VkDefaultDeviceTest.NVIDIA, VkDefaultDeviceTest.NVIDIA, null, null, "sdl"));
		assertNull(VkBackendProvider.presentationReason(VkDefaultDeviceTest.NVIDIA, VkDefaultDeviceTest.RADV, null, null, "sdl"));
	}

	@Test
	void withoutAProbeNothingIsKnownAgainstTheBackend() {
		assertNull(new VkBackendProvider().unsuitableByDefault());
	}
}
