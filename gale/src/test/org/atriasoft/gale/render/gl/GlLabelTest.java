package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** The labels given to OpenGL stay under GL_MAX_LABEL_LENGTH: a longer one is an OpenGL error a later creation would see. */
class GlLabelTest {
	@Test
	void aShortLabelIsKept() {
		final String label = "DATA:///textures/grass.png";
		assertSame(label, GlDevice.fitLabel(label, 256));
	}

	@Test
	void aLongLabelIsCutUnderTheLimit() {
		final String label = "cubemap[RGBA]:" + "DATA:///skybox/a-very-long-face-name.png,".repeat(12);
		final String fitted = GlDevice.fitLabel(label, 256);
		assertEquals(255, fitted.getBytes(StandardCharsets.UTF_8).length);
		assertTrue(label.startsWith(fitted));
	}

	@Test
	void aCutNeverSplitsACharacter() {
		final String label = "é".repeat(200) + "😀".repeat(50);
		final String fitted = GlDevice.fitLabel(label, 256);
		assertTrue(fitted.getBytes(StandardCharsets.UTF_8).length < 256);
		assertTrue(label.startsWith(fitted));
		assertEquals(fitted, new String(fitted.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
	}
}
