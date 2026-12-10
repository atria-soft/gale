package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.MemorySegment.Scope;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * A candidate library that is rejected is unloaded before the next one is tried (the system's SDL3 fallback): checked with a library
 * that loads but is not SDL3, so no SDL3 is loaded here (decision V9).
 */
class SdlLoadTest {

	/** An arena that tells whether it was closed. */
	private static final class RecordingArena implements Arena {
		private final Arena inner = Arena.ofShared();
		boolean closed;

		@Override
		public MemorySegment allocate(final long byteSize, final long byteAlignment) {
			return this.inner.allocate(byteSize, byteAlignment);
		}

		@Override
		public Scope scope() {
			return this.inner.scope();
		}

		@Override
		public void close() {
			this.closed = true;
			this.inner.close();
		}
	}

	private static void assumeLinux() {
		assumeTrue(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("linux"), "the C library is named for Linux");
	}

	@Test
	void aLibraryThatLoadsButIsNotSdlIsRejectedAndUnloaded() {
		assumeLinux();
		final RecordingArena arena = new RecordingArena();
		final List<String> reasons = new ArrayList<>();
		assertNull(Sdl.load("libc.so.6", () -> arena, reasons));
		assertTrue(arena.closed, "the arena is closed: the library is dlclosed before the next candidate");
		assertEquals(1, reasons.size());
		assertTrue(reasons.get(0).startsWith("libc.so.6: SDL_"), reasons.get(0));
	}

	@Test
	void aLibraryThatDoesNotLoadIsRejectedAndItsArenaClosed() {
		final RecordingArena arena = new RecordingArena();
		final List<String> reasons = new ArrayList<>();
		assertNull(Sdl.load("/nonexistent/libSDL3.so.0", () -> arena, reasons));
		assertTrue(arena.closed);
		assertEquals(1, reasons.size());
		assertTrue(reasons.get(0).startsWith("/nonexistent/libSDL3.so.0: "), reasons.get(0));
	}

	@Test
	void everyCandidateGetsItsOwnArena() {
		assumeLinux();
		final List<RecordingArena> arenas = new ArrayList<>();
		final List<String> reasons = new ArrayList<>();
		for (final String entry : List.of("/nonexistent/a.so", "libc.so.6")) {
			assertNull(Sdl.load(entry, () -> {
				final RecordingArena arena = new RecordingArena();
				arenas.add(arena);
				return arena;
			}, reasons));
		}
		assertEquals(2, arenas.size());
		assertTrue(arenas.get(0).closed && arenas.get(1).closed);
		assertEquals(2, reasons.size());
	}
}
