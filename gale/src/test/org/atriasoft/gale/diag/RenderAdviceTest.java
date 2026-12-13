package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The advice of a render device: a software device, the table of known driver bugs, the debug layers. */
class RenderAdviceTest {
	private static final List<RenderAdvice.Card> AMD = List.of(new RenderAdvice.Card("AMD", "amdgpu"));

	@TempDir
	Path root;

	private static RenderReport vulkan(final String name, final String type, final String driver, final String info, final boolean validation,
			final Set<String> workarounds) {
		return new RenderReport("vulkan", name, type, "", driver, info, "Vulkan 1.4.318", validation, List.of(), workarounds);
	}

	@Test
	void aSoftwareDeviceIsKnownByItsTypeOrItsName() {
		assertTrue(RenderAdviceTest.vulkan("llvmpipe (LLVM 20.1.8, 256 bits)", "CPU", "llvmpipe", "Mesa 26.3.1", false, Set.of()).software());
		assertTrue(new RenderReport("gl", "llvmpipe (LLVM 20.1.8, 256 bits)", "", "Mesa", "", "Mesa 26.3.1", "OpenGL 4.5", false, null, null).software());
		assertTrue(new RenderReport("gl", "softpipe", "", "Mesa", "", "", "OpenGL 3.3", false, null, null).software());
		assertFalse(RenderAdviceTest.vulkan("AMD Radeon 780M Graphics (RADV PHOENIX)", "integrated GPU", "radv", "Mesa 26.3.2", false, Set.of()).software());
	}

	@Test
	void aSoftwareVulkanDeviceNamesThePackageOfTheCardAndTheOpenGlBackend() {
		final RenderReport lavapipe = RenderAdviceTest.vulkan("llvmpipe (LLVM 20.1.8, 256 bits)", "CPU", "llvmpipe", "Mesa 26.3.1", false, Set.of());
		final List<String> advice = RenderAdvice.advice(lavapipe, RenderAdviceTest.AMD, Map.of(), "--backend=gl");
		assertEquals(1, advice.size(), advice.toString());
		final String text = advice.get(0);
		assertTrue(text.startsWith("rendering on a software device (llvmpipe (LLVM 20.1.8, 256 bits) (CPU)): the processor draws every frame, it will be slow"), text);
		assertTrue(text.contains("the AMD card (kernel driver amdgpu) seems to miss its Vulkan driver: install vulkan-radeon (Arch) or mesa-vulkan-drivers"), text);
		assertTrue(text.endsWith("or try the OpenGL backend (--backend=gl)"), text);
		assertFalse(text.contains("Exception") || text.contains("Error:"), "the checks grep these words: " + text);
	}

	@Test
	void theVariablesThatForceASoftwareDriverAreNamed() {
		final RenderReport lavapipe = RenderAdviceTest.vulkan("llvmpipe", "CPU", "llvmpipe", "Mesa 26.3.1", false, Set.of());
		assertTrue(RenderAdvice.software(lavapipe, List.of(), Map.of("VK_DRIVER_FILES", "/usr/share/vulkan/icd.d/lvp_icd.x86_64.json"), "x")
				.contains("VK_DRIVER_FILES is set and may force it"));
		final RenderReport gl = new RenderReport("gl", "llvmpipe", "", "Mesa", "", "Mesa 26.3.1", "OpenGL 4.5", false, null, null);
		final String text = RenderAdvice.software(gl, List.of(), Map.of("LIBGL_ALWAYS_SOFTWARE", "1"), "x");
		assertTrue(text.contains("LIBGL_ALWAYS_SOFTWARE is set") && text.contains("no graphics card is listed"), text);
		assertFalse(text.contains("OpenGL backend"), "under OpenGL there is no OpenGL backend to try: " + text);
	}

	@Test
	void eachVendorHasItsPackage() {
		assertTrue(RenderAdvice.missingDriver(new RenderAdvice.Card("Intel", "i915"), true).contains("vulkan-intel"));
		assertTrue(RenderAdvice.missingDriver(new RenderAdvice.Card("NVIDIA", "nvidia"), true).contains("nvidia-utils"));
		assertTrue(RenderAdvice.missingDriver(new RenderAdvice.Card("NVIDIA", "nouveau"), true).contains("vulkan-nouveau"));
		assertTrue(RenderAdvice.missingDriver(new RenderAdvice.Card("AMD", "amdgpu"), false).contains("check that mesa is installed"));
		assertTrue(RenderAdvice.missingDriver(new RenderAdvice.Card("AMD", ""), true).contains("has no kernel driver bound"));
	}

	@Test
	void radvOfMesa2631HasItsKnownBugWithTheWorkaroundOnOrOff() {
		final String on = RenderAdvice.knownIssue(
				RenderAdviceTest.vulkan("AMD Radeon 780M", "integrated GPU", "radv", "Mesa 26.3.1", false, Set.of(RenderAdvice.WORKAROUND_MESA_16948)), "--backend=gl");
		assertTrue(on.startsWith("radv Mesa 26.3.1 has a known bug (Mesa issue 16948: "), on);
		assertTrue(on.contains("gale's workaround is on (mesa-16948)") && on.contains("Mesa 26.3.2 or later"), on);
		final String off = RenderAdvice.knownIssue(RenderAdviceTest.vulkan("AMD Radeon 780M", "integrated GPU", "radv", "Mesa 26.3.0-arch1.1", false, Set.of()),
				"--backend=gl");
		assertTrue(off.contains("could not be enabled") && off.contains("--backend=gl"), off);
	}

	@Test
	void otherVersionsAndDriversHaveNoKnownBug() {
		assertNull(RenderAdvice.knownIssue(RenderAdviceTest.vulkan("AMD", "integrated GPU", "radv", "Mesa 26.3.2", false, Set.of()), "x"));
		assertNull(RenderAdvice.knownIssue(RenderAdviceTest.vulkan("AMD", "integrated GPU", "radv", "Mesa 26.2.9", false, Set.of()), "x"));
		assertNull(RenderAdvice.knownIssue(RenderAdviceTest.vulkan("Intel", "integrated GPU", "Intel open-source Mesa driver", "Mesa 26.3.1", false, Set.of()), "x"));
		assertNull(RenderAdvice.knownIssue(new RenderReport("gl", "AMD Radeon 780M (radeonsi)", "", "AMD", "", "Mesa 26.3.1", "OpenGL 4.6", false, null, null), "x"),
				"the bug is RADV's, not radeonsi's");
		assertNull(RenderAdvice.knownIssue(RenderAdviceTest.vulkan("NVIDIA", "discrete GPU", "NVIDIA", "580.105.08", false, Set.of()), "x"));
	}

	@Test
	void theVersionOfMesaIsReadInADriverText() {
		assertArrayEquals(new int[] { 26, 3, 1 }, RenderAdvice.mesaVersion("4.6 (Core Profile) Mesa 26.3.1-arch1.1"));
		assertArrayEquals(new int[] { 25, 0, 0 }, RenderAdvice.mesaVersion("Mesa 25.0"));
		assertNull(RenderAdvice.mesaVersion("NVIDIA 550.54.14"));
	}

	@Test
	void aDebugLayerIsWarned() {
		final List<String> advice = RenderAdvice.advice(RenderAdviceTest.vulkan("AMD", "integrated GPU", "radv", "Mesa 26.3.2", true, Set.of()), List.of(), Map.of(),
				"x");
		assertEquals(1, advice.size(), advice.toString());
		assertTrue(advice.get(0).startsWith("the Vulkan validation layer is on"), advice.get(0));
	}

	@Test
	void theCardsAreReadFromDrm() throws IOException {
		final Path drm = this.root.resolve("sys/class/drm");
		Files.createDirectories(drm.resolve("card1/device"));
		Files.createDirectories(drm.resolve("card1-eDP-1"));
		Files.writeString(drm.resolve("card1/device/vendor"), "0x1002\n");
		Files.createDirectories(this.root.resolve("drivers/amdgpu"));
		Files.createSymbolicLink(drm.resolve("card1/device/driver"), this.root.resolve("drivers/amdgpu"));
		Files.createDirectories(drm.resolve("card0/device"));
		Files.writeString(drm.resolve("card0/device/vendor"), "0x10de\n");
		assertEquals(List.of(new RenderAdvice.Card("NVIDIA", ""), new RenderAdvice.Card("AMD", "amdgpu")), RenderAdvice.graphicsCards(this.root));
		assertEquals(List.of(), RenderAdvice.graphicsCards(this.root.resolve("none")));
	}
}
