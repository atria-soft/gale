package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The Render: lines and the summary of the crash reports. */
class DiagnosticsTest {
	@Test
	void theRenderLinesOfAVulkanDevice() {
		final RenderReport report = new RenderReport("vulkan", "llvmpipe (LLVM 20.1.8, 256 bits)", "CPU", "", "llvmpipe", "Mesa 26.3.1", "Vulkan 1.4.318", true,
				List.of("optional features wideLines", "extensions VK_KHR_swapchain"), Set.of(RenderAdvice.WORKAROUND_MESA_16948));
		assertEquals(List.of("Render: vulkan on llvmpipe (LLVM 20.1.8, 256 bits) (CPU), driver llvmpipe Mesa 26.3.1, Vulkan 1.4.318, validation on, vsync off,"
				+ " software device", "Render: vulkan optional features wideLines; extensions VK_KHR_swapchain; workarounds mesa-16948"),
				Diagnostics.renderLines(report, false));
	}

	@Test
	void theRenderLineOfAnOpenGlDevice() {
		final RenderReport report = new RenderReport("gl", "AMD Radeon 780M (radeonsi, phoenix, ACO, DRM 3.64)", "", "AMD", "", "Mesa 26.3.1",
				"OpenGL 4.6 (Core Profile) Mesa 26.3.1", false, null, null);
		assertEquals(List.of("Render: gl on AMD Radeon 780M (radeonsi, phoenix, ACO, DRM 3.64), vendor AMD, driver Mesa 26.3.1, OpenGL 4.6 (Core Profile) Mesa 26.3.1,"
				+ " debug output off, vsync on"), Diagnostics.renderLines(report, true));
	}

	@Test
	void theSummaryHasTheSystemTheSessionAndTheRender() {
		final List<String> summary = Diagnostics.summary();
		assertTrue(summary.get(0).startsWith("System: "), summary.toString());
		assertTrue(summary.stream().anyMatch(line -> line.startsWith("Power: ")), summary.toString());
		assertTrue(summary.stream().anyMatch(line -> line.startsWith("Session: ")), summary.toString());
		assertTrue(summary.stream().anyMatch(line -> line.startsWith("Render: ")), summary.toString());
	}
}
