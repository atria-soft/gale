package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The flags the OpenGL window of SDL asks of its context (lot S5.9): a debug context under {@code -Dgale.debug=true}, none otherwise, so
 * that a release run asks for the same context as before. Nothing of SDL is loaded.
 */
class SdlWindowGlContextFlagsTest {
	@Test
	void aReleaseRunAsksNoFlag() {
		assertEquals(0, SdlWindow.glContextFlags(false));
	}

	@Test
	void aDebugRunAsksADebugContext() {
		assertEquals(Sdl.GL_CONTEXT_DEBUG_FLAG, SdlWindow.glContextFlags(true));
		assertEquals(1, Sdl.GL_CONTEXT_DEBUG_FLAG);
	}
}
