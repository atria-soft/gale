package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.gl.ffi.Gl;
import org.junit.jupiter.api.Test;

/** The reading of the version, the profile and the extensions of a context (doc/SDL_S5.md section 3.3), over a recorded context. */
class GlCapsTest {
	/** A context that answers from tables. */
	private record Recorded(Map<Integer, Integer> integers, Map<Integer, String> strings, List<String> extensions) implements GlCaps.Source {
		@Override
		public int integer(final int pname) {
			if (pname == Gl.GL_NUM_EXTENSIONS) {
				return this.extensions.size();
			}
			return this.integers.getOrDefault(pname, 0);
		}

		@Override
		public String string(final int name) {
			return this.strings.get(name);
		}

		@Override
		public String string(final int name, final int index) {
			return name == Gl.GL_EXTENSIONS && index < this.extensions.size() ? this.extensions.get(index) : null;
		}
	}

	@Test
	void aCoreContextOfMesaIsRead() {
		final GlCaps caps = GlCaps.read(new Recorded(
				Map.of(Gl.GL_MAJOR_VERSION, 4, Gl.GL_MINOR_VERSION, 6, Gl.GL_CONTEXT_PROFILE_MASK, Gl.GL_CONTEXT_CORE_PROFILE_BIT),
				Map.of(Gl.GL_VERSION, "4.6 (Core Profile) Mesa 26.3.1", Gl.GL_RENDERER, "llvmpipe (LLVM 23.1.5, 256 bits)"),
				List.of("GL_KHR_debug", "GL_ARB_polygon_offset_clamp")));
		assertEquals(46, caps.versionNumber());
		assertTrue(caps.core());
		assertTrue(caps.atLeast(45));
		assertFalse(caps.atLeast(47));
		assertTrue(caps.has("GL_KHR_debug"));
		assertFalse(caps.has("GL_EXT_texture_filter_anisotropic"));
		assertEquals("OpenGL version '4.6 (Core Profile) Mesa 26.3.1' on 'llvmpipe (LLVM 23.1.5, 256 bits)'", caps.describe());
	}

	@Test
	void aCompatibilityProfileIsNotCore() {
		final GlCaps caps = GlCaps.read(new Recorded(
				Map.of(Gl.GL_MAJOR_VERSION, 4, Gl.GL_MINOR_VERSION, 5, Gl.GL_CONTEXT_PROFILE_MASK, Gl.GL_CONTEXT_COMPATIBILITY_PROFILE_BIT),
				Map.of(Gl.GL_VERSION, "4.5 (Compatibility Profile) Mesa 26.3.1"), List.of()));
		assertEquals(45, caps.versionNumber());
		assertFalse(caps.core());
		assertEquals(List.of(), List.copyOf(caps.extensions()));
	}

	@Test
	void aContextBeforeThreeReadsItsVersionFromTheString() {
		// the two integer parameters are errors before 3.0 (they read 0), and glGetStringi does not exist
		final GlCaps caps = GlCaps.read(new Recorded(Map.of(), Map.of(Gl.GL_VERSION, "2.1 Mesa 26.3.1", Gl.GL_RENDERER, "old"), List.of("not read")));
		assertEquals(21, caps.versionNumber());
		assertFalse(caps.core());
		assertTrue(caps.extensions().isEmpty());
	}

	@Test
	void theVersionStringIsParsedFromItsStart() {
		assertEquals(46, GlCaps.parseVersion("4.6.0 NVIDIA 550.54.14"));
		assertEquals(45, GlCaps.parseVersion("4.5 (Core Profile) Mesa 26.3.1"));
		assertEquals(33, GlCaps.parseVersion("  3.3 Mesa"));
		assertEquals(0, GlCaps.parseVersion("OpenGL ES 3.2"));
		assertEquals(0, GlCaps.parseVersion(""));
		assertEquals(0, GlCaps.parseVersion(null));
		assertEquals(0, GlCaps.parseVersion("4"));
	}

	@Test
	void aContextWithoutStringsStillReads() {
		final GlCaps caps = GlCaps.read(new Recorded(Map.of(Gl.GL_MAJOR_VERSION, 4, Gl.GL_MINOR_VERSION, 5), Map.of(), List.of()));
		assertEquals("", caps.version());
		assertEquals("", caps.renderer());
		assertEquals(45, caps.versionNumber());
	}
}
