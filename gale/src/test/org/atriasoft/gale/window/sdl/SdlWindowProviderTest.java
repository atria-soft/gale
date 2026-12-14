package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.headless.HeadlessWindowProvider;
import org.junit.jupiter.api.Test;

/**
 * The SDL3 window as a provider (lots R6.7, S1.4 and S5.4), without loading SDL (decision V9): it shows Vulkan and OpenGL, is the default
 * of both when SDL3 loads (the question does not load SDL for another API), and names the library of each system.
 */
class SdlWindowProviderTest {
	@Test
	void itShowsVulkanAndOpenGlAndIsTheDefaultOfNeitherForTheNullBackend() {
		final SdlWindowProvider provider = new SdlWindowProvider();
		assertEquals("sdl", provider.name());
		assertTrue(provider.supports(RenderApi.VULKAN));
		assertTrue(provider.supports(RenderApi.OPENGL));
		assertFalse(provider.supports(RenderApi.NONE));
		// the default of Vulkan and of OpenGL (lot S5.4) when SDL3 loads and starts its video: that probe loads SDL, never made here; the
		// question about an API it does not show is answered before SDL is looked for
		assertFalse(provider.defaultFor(RenderApi.NONE));
		assertNull(provider.unavailable(RenderApi.NONE));
		assertTrue(provider.priority() > new HeadlessWindowProvider().priority());
	}

	@Test
	void theProbeNamesWhatIsMissing() {
		// the library first, then the video, else nothing is wrong
		assertEquals("SDL3 cannot be loaded (libSDL3.so.0): not found", Sdl.reason("SDL3 cannot be loaded (libSDL3.so.0): not found", null, null));
		assertEquals("SDL3 cannot be loaded", Sdl.reason("SDL3 cannot be loaded", "a thread", "ignored"));
		assertEquals("a thread", Sdl.reason(null, "a thread", "ignored"));
		assertNull(Sdl.reason(null, null, null));
		final String video = Sdl.reason(null, null, "No available video device");
		assertTrue(video.contains("No available video device") && video.contains("display") && video.contains("offscreen") && video.contains("headless"), video);
		assertTrue(Sdl.reason(null, null, "").contains("no reason given"));
	}

	@Test
	void onMacOsSdlNeedsTheMainThread() {
		assertNull(Sdl.mainThreadProblem("Linux", false));
		assertNull(Sdl.mainThreadProblem("Windows 11", false));
		assertNull(Sdl.mainThreadProblem("Mac OS X", true));
		final String problem = Sdl.mainThreadProblem("Mac OS X", false);
		assertTrue(problem.contains("main thread") && problem.contains("-XstartOnFirstThread"), problem);
		assertTrue(Sdl.mainThreadProblem("Darwin", false) != null);
		// this machine: the rule applies on macOS only
		if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("mac")) {
			assertNull(Sdl.mainThreadProblem());
		}
	}

	@Test
	void theLibraryOfEachSystem() {
		assertEquals("libSDL3.so.0", Sdl.libraryName("Linux"));
		assertEquals("SDL3.dll", Sdl.libraryName("Windows 11"));
		assertEquals("libSDL3.0.dylib", Sdl.libraryName("Mac OS X"));
		assertEquals("libSDL3.so.0", Sdl.libraryName(null));
	}
}
