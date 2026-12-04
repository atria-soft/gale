package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.awt.AwtWindowProvider;
import org.junit.jupiter.api.Test;

/**
 * The SDL3 window as a provider (lot R6.7), without loading SDL (decision V9): it shows Vulkan only, is never a default for
 * another API (the question does not load SDL then), and names the library of each system.
 */
class SdlWindowProviderTest {
	@Test
	void itShowsVulkanOnlyAndIsNoDefaultForAnotherApi() {
		final SdlWindowProvider provider = new SdlWindowProvider();
		assertEquals("sdl", provider.name());
		assertTrue(provider.supports(RenderApi.VULKAN));
		assertFalse(provider.supports(RenderApi.OPENGL));
		assertFalse(provider.supports(RenderApi.NONE));
		// answered before SDL is looked for
		assertFalse(provider.defaultFor(RenderApi.OPENGL));
		assertFalse(provider.defaultFor(RenderApi.NONE));
		assertTrue(provider.priority() > new AwtWindowProvider().priority());
	}

	@Test
	void theLibraryOfEachSystem() {
		assertEquals("libSDL3.so.0", Sdl.libraryName("Linux"));
		assertEquals("SDL3.dll", Sdl.libraryName("Windows 11"));
		assertEquals("libSDL3.0.dylib", Sdl.libraryName("Mac OS X"));
		assertEquals("libSDL3.so.0", Sdl.libraryName(null));
	}
}
