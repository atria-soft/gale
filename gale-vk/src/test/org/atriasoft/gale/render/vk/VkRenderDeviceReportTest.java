package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.diag.RenderAdvice;
import org.atriasoft.gale.diag.RenderReport;
import org.atriasoft.gale.render.vk.GpuInfo.GpuFormat;
import org.atriasoft.gale.render.vk.GpuInfo.GpuLimits;
import org.atriasoft.gale.render.vk.GpuInfo.QueueFamily;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.junit.jupiter.api.Test;

/** The Render: lines of a Vulkan device: its type, its driver and version, the optional features, the extensions, the workarounds. */
class VkRenderDeviceReportTest {
	private static final GpuLimits LIMITS = new GpuLimits(16384, 128, 8, 16, 16, 8, 65536, 64, 128, 16.0f, 0x5, 0x5, 0xF);

	private static GpuInfo gpu(final String name, final GpuType type, final String driver, final String info) {
		return new GpuInfo(0, name, type, Vk.API_VERSION_1_3, 1, driver, info, Set.of(), EnumSet.allOf(GpuFeature.class),
				List.of(new QueueFamily(Vk.VK_QUEUE_GRAPHICS_BIT, 1, true)), EnumSet.allOf(GpuFormat.class), VkRenderDeviceReportTest.LIMITS, 0);
	}

	@Test
	void radvWithItsWorkaround() {
		final RenderReport report = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("AMD Radeon 780M Graphics (RADV PHOENIX)", GpuType.INTEGRATED, "radv",
				"Mesa 26.3.1"), EnumSet.of(GpuFeature.DYNAMIC_RENDERING, GpuFeature.WIDE_LINES, GpuFeature.EXTENDED_DYNAMIC_STATE),
				Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME, Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME), false);
		assertEquals("vulkan", report.backend());
		assertEquals("AMD Radeon 780M Graphics (RADV PHOENIX) (integrated GPU)", report.deviceText());
		assertEquals("radv Mesa 26.3.1", report.driverText());
		assertEquals("Vulkan 1.3.0", report.api());
		assertEquals(List.of("optional features wideLines extendedDynamicState", "extensions VK_EXT_extended_dynamic_state VK_KHR_swapchain"), report.details(),
				"the required features are not listed");
		assertEquals(Set.of(RenderAdvice.WORKAROUND_MESA_16948), report.workarounds());
		assertFalse(report.software());
	}

	@Test
	void theMesaWorkaroundIsNamedOnRadvOnlyAndTheExtensionIsJustListedElsewhere() {
		final Set<String> extensions = Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME, Vk.VK_EXT_EXTENDED_DYNAMIC_STATE_EXTENSION_NAME);
		final RenderReport nvidia = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("NVIDIA GeForce RTX 4070", GpuType.DISCRETE, "NVIDIA", "580.95.05"),
				EnumSet.of(GpuFeature.DYNAMIC_RENDERING, GpuFeature.EXTENDED_DYNAMIC_STATE), extensions, false);
		assertTrue(nvidia.workarounds().isEmpty(), "enabled on this device too, but no workaround of Mesa here: " + nvidia.workarounds());
		assertEquals(List.of("optional features extendedDynamicState", "extensions VK_EXT_extended_dynamic_state VK_KHR_swapchain"), nvidia.details(),
				"the extension is still said, as what it is");
		final RenderReport anv = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("Intel(R) Arc(tm) A770", GpuType.DISCRETE, "intel-open-source-Mesa", "Mesa 26.3.1"),
				EnumSet.of(GpuFeature.EXTENDED_DYNAMIC_STATE), extensions, false);
		assertTrue(anv.workarounds().isEmpty(), "Mesa, but not RADV");
		final RenderReport radv = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("AMD Radeon RX 7800 XT (RADV NAVI32)", GpuType.DISCRETE, "radv", "Mesa 26.3.0"),
				EnumSet.of(GpuFeature.EXTENDED_DYNAMIC_STATE), extensions, false);
		assertEquals(Set.of(RenderAdvice.WORKAROUND_MESA_16948), radv.workarounds());
		final RenderReport radvWithout = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("AMD Radeon RX 7800 XT (RADV NAVI32)", GpuType.DISCRETE, "radv", "Mesa 26.3.0"),
				EnumSet.noneOf(GpuFeature.class), Set.of(Vk.VK_KHR_SWAPCHAIN_EXTENSION_NAME), false);
		assertTrue(radvWithout.workarounds().isEmpty(), "RADV without the extension: the workaround could not be enabled");
	}

	@Test
	void lavapipeIsASoftwareDeviceWithItsValidation() {
		final RenderReport report = VkRenderDevice.report(VkRenderDeviceReportTest.gpu("llvmpipe (LLVM 20.1.8, 256 bits)", GpuType.CPU, "llvmpipe", "Mesa 26.3.1"),
				EnumSet.noneOf(GpuFeature.class), Set.of(), true);
		assertTrue(report.software());
		assertTrue(report.validation());
		assertEquals(List.of("optional features none", "extensions none"), report.details());
		assertTrue(report.workarounds().isEmpty());
	}
}
