package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What the refusal of a missing window says per system (lot S4W.1): never a Linux package on Windows. */
class BackendsSdlHintTest {
	@Test
	void windowsNamesTheDllOfTheGameFolder() {
		final String hint = Backends.sdlHint("Windows 11");
		assertTrue(hint.contains("SDL3.dll") && hint.contains("game folder") && hint.contains("-Dgale.sdl.library"), hint);
		assertFalse(hint.contains("libSDL3") || hint.contains("graphical session"), hint);
	}

	@Test
	void linuxAndMacNameTheirLibrary() {
		assertTrue(Backends.sdlHint("Linux").contains("install SDL3 (libSDL3.so.0)"));
		assertTrue(Backends.sdlHint("Mac OS X").contains("libSDL3.0.dylib"));
		assertTrue(Backends.sdlHint(null).contains("libSDL3.so.0"));
	}
}
