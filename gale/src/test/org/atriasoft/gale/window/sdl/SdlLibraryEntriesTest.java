package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The reading of {@code -Dgale.sdl.library}: pure, SDL3 is never loaded here (decision V9). */
class SdlLibraryEntriesTest {

	@Test
	void withoutThePropertyTheLibraryOfTheSystemIsTried() {
		assertEquals(List.of("libSDL3.so.0"), Sdl.libraryEntries(null, "Linux"));
		assertEquals(List.of("libSDL3.so.0"), Sdl.libraryEntries("", "Linux"));
		assertEquals(List.of("libSDL3.so.0"), Sdl.libraryEntries("  ", "Linux"));
		assertEquals(List.of("SDL3.dll"), Sdl.libraryEntries(null, "Windows 11"));
		assertEquals(List.of("libSDL3.0.dylib"), Sdl.libraryEntries(null, "Mac OS X"));
	}

	@Test
	void theEntriesAreTriedInTheOrderGiven() {
		assertEquals(List.of("/opt/game/lib/native/libSDL3.so.0", "libSDL3.so.0"),
				Sdl.libraryEntries("/opt/game/lib/native/libSDL3.so.0:libSDL3.so.0", "Linux"));
		assertEquals(List.of("a", "b", "c"), Sdl.libraryEntries(" a : b::c ", "Linux"));
	}

	@Test
	void anOnlyEmptyValueFallsBackToTheSystemLibrary() {
		assertEquals(List.of("libSDL3.so.0"), Sdl.libraryEntries(":::", "Linux"));
	}

	@Test
	void windowsSeparatesTheEntriesWithASemicolonBecauseOfTheDrive() {
		assertEquals(List.of("C:\\game\\SDL3.dll", "SDL3.dll"), Sdl.libraryEntries("C:\\game\\SDL3.dll;SDL3.dll", "Windows 10"));
	}

	@Test
	void anEntryWithASlashIsAPathAndAnotherIsAName() {
		assertTrue(Sdl.isPath("/opt/game/libSDL3.so.0"));
		assertTrue(Sdl.isPath("lib/libSDL3.so.0"));
		assertTrue(Sdl.isPath("C:\\game\\SDL3.dll"));
		assertFalse(Sdl.isPath("libSDL3.so.0"));
		assertFalse(Sdl.isPath("SDL3.dll"));
	}

	@Test
	void theVersionIsTheOneSdlNumbers() {
		assertEquals("3.4.22", Sdl.versionText(3_004_022));
		assertEquals("3.2.0", Sdl.versionText(Sdl.MINIMUM_VERSION));
		assertEquals("3.10.1", Sdl.versionText(3_010_001));
	}
}
