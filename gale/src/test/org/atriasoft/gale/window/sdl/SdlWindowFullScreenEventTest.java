package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The events of SDL that follow the full screen of the window, as the window manager changes it (nothing of SDL is loaded). */
class SdlWindowFullScreenEventTest {
	@Test
	void theEnterAndTheLeaveAreTheStates() {
		assertTrue(SdlWindow.fullScreenOf(Sdl.EVENT_WINDOW_ENTER_FULLSCREEN));
		assertFalse(SdlWindow.fullScreenOf(Sdl.EVENT_WINDOW_LEAVE_FULLSCREEN));
	}

	@Test
	void theValuesAreSdlsOwn() {
		// SDL_EVENT_WINDOW_ENTER_FULLSCREEN and LEAVE (checked against the headers by SdlConstantsCheck)
		assertEquals(0x217, Sdl.EVENT_WINDOW_ENTER_FULLSCREEN);
		assertEquals(0x218, Sdl.EVENT_WINDOW_LEAVE_FULLSCREEN);
	}

	@Test
	void anotherEventIsNotOne() {
		assertThrows(IllegalArgumentException.class, () -> SdlWindow.fullScreenOf(Sdl.EVENT_WINDOW_FOCUS_GAINED));
	}
}
