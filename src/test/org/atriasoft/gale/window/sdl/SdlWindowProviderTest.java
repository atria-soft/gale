package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.awt.AwtWindowProvider;
import org.junit.jupiter.api.Test;

/**
 * The SDL3 window as a provider (lots R6.7 and S1.4), without loading SDL (decision V9): it shows Vulkan and OpenGL, is the default
 * of Vulkan only (the question does not load SDL for another API), and names the library of each system.
 */
class SdlWindowProviderTest {
	@Test
	void itShowsVulkanAndOpenGlAndIsTheDefaultOfVulkanOnly() {
		final SdlWindowProvider provider = new SdlWindowProvider();
		assertEquals("sdl", provider.name());
		assertTrue(provider.supports(RenderApi.VULKAN));
		assertTrue(provider.supports(RenderApi.OPENGL));
		assertFalse(provider.supports(RenderApi.NONE));
		// answered before SDL is looked for: the default window of OpenGL stays AWT (S1.7 changes it by a preference of the application)
		assertFalse(provider.defaultFor(RenderApi.OPENGL));
		assertFalse(provider.defaultFor(RenderApi.NONE));
		assertNull(provider.unavailable(RenderApi.NONE));
		assertTrue(provider.priority() > new AwtWindowProvider().priority());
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
