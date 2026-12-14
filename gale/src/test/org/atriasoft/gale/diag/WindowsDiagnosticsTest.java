package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The diagnostics of Windows (lot S4W.1): the DLLs of the drivers are known, the advice never names a Linux package. */
class WindowsDiagnosticsTest {
	private static final List<String> LINUX_WORDS = List.of("/sys", "/dev/dri", "mesa", "vulkan-radeon", "vulkan-intel", "nvidia-utils", "mesa-vulkan-drivers",
			"libvulkan", ".so");

	private static HsErrSummary crashIn(final String library) {
		return HsErrSummary.parse(List.of("#  EXCEPTION_ACCESS_VIOLATION (0xc0000005) at pc=0x00007ffa12345678, pid=1234, tid=5678", "#",
				"# Problematic frame:", "# C  [" + library + "+0x1234]  some_symbol+0x12", "#"));
	}

	@Test
	void theDllsOfTheWindowsDriversAreGraphicsDrivers() {
		for (final String library : List.of("nvoglv64.dll", "nvwgf2umx.dll", "nvapi64.dll", "atio6axx.dll", "atig6pxx.dll", "aticfx64.dll", "amdvlk64.dll", "amdxc64.dll",
				"ig9icd64.dll", "ig75icd64.dll", "igvk64.dll", "igd10iumd64.dll", "vulkan-1.dll", "opengl32.dll", "libgallium_wgl.dll")) {
			final HsErrSummary crash = WindowsDiagnosticsTest.crashIn(library);
			assertEquals(library, crash.library());
			assertTrue(crash.inGraphicsDriver(), library);
			final String advice = crash.advice("gl", "--backend=gl");
			assertTrue(advice.startsWith("a native crash in the graphics driver (" + library + ")"), advice);
			for (final String word : WindowsDiagnosticsTest.LINUX_WORDS) {
				assertFalse(advice.contains(word), library + ": " + advice);
			}
		}
	}

	@Test
	void aWindowsVulkanDriverAdvisesTheOpenGlBackend() {
		for (final String library : List.of("vulkan-1.dll", "amdvlk64.dll", "igvk64.dll")) {
			final HsErrSummary crash = WindowsDiagnosticsTest.crashIn(library);
			assertTrue(crash.inVulkanDriver(), library);
			assertEquals("a native crash in the graphics driver (" + library + ") under Vulkan: play with the OpenGL backend (--backend=gl), and update the driver",
					crash.advice("", "--backend=gl"));
		}
		assertFalse(WindowsDiagnosticsTest.crashIn("opengl32.dll").inVulkanDriver());
		// amdxc64.dll, the shader compiler of the AMD driver, is a graphics driver but not Vulkan's: it also serves OpenGL and Direct3D
		final HsErrSummary amdxc = WindowsDiagnosticsTest.crashIn("amdxc64.dll");
		assertTrue(amdxc.inGraphicsDriver());
		assertFalse(amdxc.inVulkanDriver());
		assertFalse(amdxc.advice("", "--backend=gl").contains("play with the OpenGL backend"), amdxc.advice("", "--backend=gl"));
		assertFalse(WindowsDiagnosticsTest.crashIn("nvoglv64.dll").advice("gl", "--backend=gl").contains("play with"));
	}

	@Test
	void sdlAndTheJvmAreNamedOnWindows() {
		final String sdl = WindowsDiagnosticsTest.crashIn("SDL3.dll").advice("", "x");
		assertTrue(sdl.startsWith("a native crash in SDL (SDL3.dll)"), sdl);
		assertFalse(WindowsDiagnosticsTest.crashIn("SDL3.dll").inGraphicsDriver());
		final HsErrSummary jvm = WindowsDiagnosticsTest.crashIn("jvm.dll");
		assertFalse(jvm.inGraphicsDriver());
		assertTrue(jvm.advice("vulkan", "x").contains("Java virtual machine itself (jvm.dll)"), jvm.advice("vulkan", "x"));
		assertEquals("a native crash in KERNEL32.DLL: report it with the fatal error file", WindowsDiagnosticsTest.crashIn("KERNEL32.DLL").advice("", "x"));
	}

	@Test
	void aSoftwareDeviceOnWindowsNeverNamesTheDirectoriesNorThePackagesOfLinux() {
		final RenderReport warp = new RenderReport("gl", "GDI Generic", "", "Microsoft Corporation", "", "1.1.0", "OpenGL 1.1", false, null, null);
		assertTrue(warp.software(), "the generic renderer of Microsoft draws on the processor");
		assertTrue(new RenderReport("vulkan", "Microsoft Basic Render Driver", "", "", "", "", "Vulkan 1.3", false, null, null).software());
		final List<String> advice = RenderAdvice.advice(warp, List.of(new RenderAdvice.Card("AMD", "amdgpu")), Map.of(), "--backend=gl", true);
		assertEquals(1, advice.size(), advice.toString());
		final String text = advice.get(0);
		assertTrue(text.contains("update the graphics driver from the vendor of the card"), text);
		for (final String word : WindowsDiagnosticsTest.LINUX_WORDS) {
			assertFalse(text.contains(word), word + " in: " + text);
		}
		final RenderReport vulkan = new RenderReport("vulkan", "llvmpipe", "CPU", "", "llvmpipe", "Mesa 26.3.1", "Vulkan 1.4", false, List.of(), Set.of());
		final String vulkanText = RenderAdvice.software(vulkan, List.of(), Map.of(), "--backend=gl", true);
		assertTrue(vulkanText.contains("vulkan-1.dll finds no device") && vulkanText.endsWith("or try the OpenGL backend (--backend=gl)"), vulkanText);
		assertFalse(vulkanText.contains("/sys/class/drm"), vulkanText);
		// Linux keeps its advice
		assertTrue(RenderAdvice.software(vulkan, List.of(), Map.of(), "x", false).contains("no graphics card is listed in /sys/class/drm"));
	}

	@Test
	void theNameOfTheSystemIsRecognised() {
		assertTrue(HostOs.isWindows("Windows 11"));
		assertTrue(HostOs.isWindows("Windows 10"));
		assertFalse(HostOs.isWindows("Linux"));
		assertFalse(HostOs.isWindows("Mac OS X"));
		assertFalse(HostOs.isWindows("Darwin"));
		assertFalse(HostOs.isWindows(null));
		assertTrue(HostOs.isMac("Mac OS X"));
		assertFalse(HostOs.isMac("Windows 11"));
	}
}
