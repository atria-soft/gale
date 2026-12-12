package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The input events that name no window and are taken all the same (doc/SDL_S1.md section 7, the trial of 2026-12-12): the mouse events
 * SDL sends while the pointer is grabbed after its x11 driver cleared its mouse focus. Nothing of SDL is loaded.
 */
class SdlWindowWindowlessMouseTest {
	private static final int[] MOUSE = { Sdl.EVENT_MOUSE_MOTION, Sdl.EVENT_MOUSE_BUTTON_DOWN, Sdl.EVENT_MOUSE_BUTTON_UP, Sdl.EVENT_MOUSE_WHEEL };

	@Test
	void theMouseEventsWithoutAWindowAreTakenWhileGrabbed() {
		for (final int type : SdlWindowWindowlessMouseTest.MOUSE) {
			assertTrue(SdlWindow.isWindowlessMouseOfGrab(type, 0, true), "type 0x" + Integer.toHexString(type));
		}
	}

	@Test
	void notWithoutTheGrab() {
		// the pointer is free: a mouse event without a window is the pointer out of it, not ours
		for (final int type : SdlWindowWindowlessMouseTest.MOUSE) {
			assertFalse(SdlWindow.isWindowlessMouseOfGrab(type, 0, false), "type 0x" + Integer.toHexString(type));
		}
	}

	@Test
	void neverTheEventsOfAnotherWindow() {
		for (final int type : SdlWindowWindowlessMouseTest.MOUSE) {
			assertFalse(SdlWindow.isWindowlessMouseOfGrab(type, 7, true), "type 0x" + Integer.toHexString(type));
		}
	}

	@Test
	void neverTheKeysNorTheText() {
		// the keys name the window of the keyboard focus, which the loss of the mouse focus leaves alone
		assertFalse(SdlWindow.isWindowlessMouseOfGrab(Sdl.EVENT_KEY_DOWN, 0, true));
		assertFalse(SdlWindow.isWindowlessMouseOfGrab(Sdl.EVENT_KEY_UP, 0, true));
		assertFalse(SdlWindow.isWindowlessMouseOfGrab(Sdl.EVENT_TEXT_INPUT, 0, true));
	}
}
