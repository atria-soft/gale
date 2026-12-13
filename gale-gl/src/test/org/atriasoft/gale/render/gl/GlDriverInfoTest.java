package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The driver's part of GL_VERSION, for the Render: line and the table of known driver bugs. */
class GlDriverInfoTest {
	@Test
	void theDriverFollowsTheVersionAndTheProfile() {
		assertEquals("Mesa 26.3.1", GlDevice.driverInfo("4.6 (Core Profile) Mesa 26.3.1"));
		assertEquals("Mesa 26.3.1-arch1.1", GlDevice.driverInfo("4.5 (Compatibility Profile) Mesa 26.3.1-arch1.1"));
		assertEquals("NVIDIA 550.54.14", GlDevice.driverInfo("4.6.0 NVIDIA 550.54.14"));
		assertEquals("", GlDevice.driverInfo("4.6"));
		assertEquals("", GlDevice.driverInfo(""));
	}
}
