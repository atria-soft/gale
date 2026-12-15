package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkImageCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkSemaphoreTypeCreateInfo;
import org.junit.jupiter.api.Test;

/**
 * What the Vulkan backend does without Vulkan: the scratch allocator, the generated structures and chains, the name of the
 * loader library, the errors of the calls.
 */
class VkSupportTest {
	@Test
	void allocationsAreAlignedAndAMarkGivesThemBack() {
		try (Arena arena = Arena.ofConfined()) {
			final VkScratch scratch = new VkScratch(arena, 1024);
			scratch.allocate(3, 1);
			final MemorySegment aligned = scratch.allocate(16, 8);
			assertEquals(0, aligned.address() % 8);
			assertEquals(24, scratch.used());
			try (VkScratch.Mark mark = scratch.mark()) {
				scratch.allocate(100, 16);
				assertTrue(scratch.used() > 100);
			}
			assertEquals(24, scratch.used());
		}
	}

	@Test
	void anExhaustedScratchSaysSo() {
		try (Arena arena = Arena.ofConfined()) {
			final VkScratch scratch = new VkScratch(arena, 64);
			scratch.allocate(60, 4);
			final RenderException error = assertThrows(RenderException.class, () -> scratch.allocate(8, 8));
			assertTrue(error.getMessage().contains("exhausted"), error.getMessage());
			assertThrows(IllegalArgumentException.class, () -> scratch.allocate(8, 3));
		}
	}

	@Test
	void aGeneratedStructureIsZeroedWithItsSTypeEvenOnReusedMemory() {
		try (Arena arena = Arena.ofConfined()) {
			final VkScratch scratch = new VkScratch(arena, 4096);
			try (VkScratch.Mark mark = scratch.mark()) {
				scratch.allocate(512, 8).fill((byte) 0x7F);
			}
			final MemorySegment info = VkImageCreateInfo.allocate(scratch);
			assertEquals(VkImageCreateInfo.SIZE, info.byteSize());
			assertEquals(Vk.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO, VkImageCreateInfo.sType(info));
			assertEquals(0, VkImageCreateInfo.format(info));
			assertEquals(0L, VkImageCreateInfo.pNext(info).address());
			VkImageCreateInfo.format(info, Vk.VK_FORMAT_R8G8B8A8_UNORM);
			assertEquals(Vk.VK_FORMAT_R8G8B8A8_UNORM, info.get(ValueLayout.JAVA_INT, 24));
		}
	}

	@Test
	void chainLinksThePNextOfEachStructure() {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment semaphore = VkSemaphoreCreateInfo.allocate(arena);
			final MemorySegment type = VkSemaphoreTypeCreateInfo.allocate(arena);
			Vk.chain(semaphore, type);
			assertEquals(type.address(), VkSemaphoreCreateInfo.pNext(semaphore).address());
			assertEquals(0L, VkSemaphoreTypeCreateInfo.pNext(type).address());
			assertEquals(Vk.VK_STRUCTURE_TYPE_SEMAPHORE_TYPE_CREATE_INFO, VkSemaphoreTypeCreateInfo.sType(type));
		}
	}

	@Test
	void theLoaderLibraryIsNamedByTheSystem() {
		assertEquals(List.of("libvulkan.so.1"), VulkanLoader.libraryNames("Linux"));
		assertEquals(List.of("vulkan-1.dll"), VulkanLoader.libraryNames("Windows 11"));
		assertEquals(List.of("libvulkan.1.dylib", "libMoltenVK.dylib"), VulkanLoader.libraryNames("Mac OS X"));
	}

	@Test
	void aMissingLoaderIsARenderExceptionThatNamesTheLibrariesTried() {
		// a Windows without a Vulkan driver has no vulkan-1.dll: the probe says why, and the default choice takes OpenGL (BackendsTest)
		try (Arena arena = Arena.ofConfined()) {
			final RenderException error = assertThrows(RenderException.class,
					() -> VulkanLoader.open(arena, List.of("vulkan-1-gale-test-missing.dll", "libvulkan-gale-test-missing.so.1")));
			assertTrue(error.getMessage().contains("no Vulkan loader: vulkan-1-gale-test-missing.dll (") && error.getMessage().contains("libvulkan-gale-test-missing.so.1"),
					error.getMessage());
		}
	}

	@Test
	void aFailedCallNamesItsResultAndALostDeviceIsADeviceLostException() {
		final RenderException error = VkErrors.error(Vk.VK_ERROR_FORMAT_NOT_SUPPORTED, "shadow map", "vkCreateImage");
		assertEquals("shadow map: vkCreateImage: VK_ERROR_FORMAT_NOT_SUPPORTED", error.getMessage());
		assertTrue(VkErrors.error(Vk.VK_ERROR_DEVICE_LOST, "x", "vkQueueSubmit2") instanceof DeviceLostException);
		assertEquals("VkResult 12345", Vk.resultName(12345));
		VkErrors.check(Vk.VK_SUCCESS, "x", "vkCreateImage");
	}
}
