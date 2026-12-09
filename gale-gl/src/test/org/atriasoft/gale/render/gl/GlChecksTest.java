package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL43C;

/** The creations of the device read the OpenGL errors and label their objects only in debug: a glGetError is a driver sync point. */
class GlChecksTest {
	@Test
	void aReleaseContextChecksNothing() {
		assertFalse(GlDevice.wantsChecks(false, 0));
		assertFalse(GlDevice.wantsChecks(false, 0));
		assertFalse(GlDevice.wantsChecks(false, 0));
	}

	@Test
	void thePropertyTurnsTheChecksOn() {
		assertTrue(GlDevice.wantsChecks(true, 0));
		assertTrue(GlDevice.wantsChecks(true, 1));
	}

	@Test
	void aDebugContextTurnsTheChecksOn() {
		assertTrue(GlDevice.wantsChecks(false, GL43C.GL_CONTEXT_FLAG_DEBUG_BIT));
		assertTrue(GlDevice.wantsChecks(false, GL43C.GL_CONTEXT_FLAG_DEBUG_BIT | 1));
		assertFalse(GlDevice.wantsChecks(false, 1));
	}
}
