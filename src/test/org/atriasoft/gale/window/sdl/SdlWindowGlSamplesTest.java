package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The samples the OpenGL window of SDL asks ({@code -Dgale.gl.samples}, lot S1.4): the default of AWT's canvas, none for 1 or less,
 * the default again for what is not a number. Nothing of SDL is loaded.
 */
class SdlWindowGlSamplesTest {
	@Test
	void unsetGivesTheDefaultOfAwtsCanvas() {
		assertEquals(4, SdlWindow.glSamples(null));
	}

	@Test
	void oneAskForNoMultisampling() {
		assertEquals(0, SdlWindow.glSamples("1"));
		assertEquals(0, SdlWindow.glSamples("0"));
		assertEquals(0, SdlWindow.glSamples("-3"));
	}

	@Test
	void aWholeNumberAboveOneIsTheSamplesAsked() {
		assertEquals(2, SdlWindow.glSamples("2"));
		assertEquals(16, SdlWindow.glSamples("16"));
		assertEquals(8, SdlWindow.glSamples(" 8 "));
	}

	@Test
	void whatIsNotANumberGivesTheDefault() {
		assertEquals(4, SdlWindow.glSamples("abc"));
		assertEquals(4, SdlWindow.glSamples(""));
		assertEquals(4, SdlWindow.glSamples("4.5"));
	}

	@Test
	void thePropertyIsRead() {
		final String before = System.getProperty(SdlWindow.GL_SAMPLES_PROPERTY);
		try {
			System.setProperty(SdlWindow.GL_SAMPLES_PROPERTY, "16");
			assertEquals(16, SdlWindow.glSamples());
			System.setProperty(SdlWindow.GL_SAMPLES_PROPERTY, "1");
			assertEquals(0, SdlWindow.glSamples());
		} finally {
			if (before == null) {
				System.clearProperty(SdlWindow.GL_SAMPLES_PROPERTY);
			} else {
				System.setProperty(SdlWindow.GL_SAMPLES_PROPERTY, before);
			}
		}
	}
}
