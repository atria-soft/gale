package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Where a window goes once its size is known, without SDL (the window resized to the size of the settings must not overflow a small screen). */
class SdlPlacementTest {
	/** A 1366x768 screen whose taskbar takes the bottom 40 rows. */
	private static final int[] SMALL = { 0, 0, 1366, 728 };
	/** The title bar of Windows 10: 31 rows, a border of 8 on the other sides. */
	private static final int[] BORDERS = { 31, 8, 8, 8 };

	@Test
	void aWindowIsCentredInTheUsableBoundsDecorationsIncluded() {
		assertArrayEquals(new int[] { 43, 175 }, SdlPlacement.centred(1280, 400, BORDERS, SMALL));
		// no decorations known: the client area is centred
		assertArrayEquals(new int[] { 43, 4 }, SdlPlacement.centred(1280, 720, null, SMALL));
	}

	@Test
	void aWindowTallerThanTheUsableBoundsKeepsItsTitleBarOnTheScreen() {
		// 1280x720 plus its title bar and borders is 759 rows for 728: the title bar is the top of the bounds, never above it
		assertArrayEquals(new int[] { 43, 31 }, SdlPlacement.centred(1280, 720, BORDERS, SMALL));
	}

	@Test
	void aWindowLargerThanTheBoundsIsPutOnTheirTopLeftCorner() {
		assertArrayEquals(new int[] { 8, 31 }, SdlPlacement.centred(3000, 2000, BORDERS, SMALL));
		assertArrayEquals(new int[] { 0, 0 }, SdlPlacement.clamped(500, 500, 3000, 2000, null, SMALL));
	}

	@Test
	void aWindowThatOverflowsMovesBackWithoutMovingMoreThanNeeded() {
		assertArrayEquals(new int[] { 86, 16 }, SdlPlacement.clamped(400, 300, 1280, 712, null, SMALL));
		assertArrayEquals(new int[] { 400, 300 }, SdlPlacement.clamped(400, 300, 800, 400, null, SMALL), "a window that fits stays");
		assertArrayEquals(new int[] { 8, 31 }, SdlPlacement.clamped(-200, -50, 800, 400, BORDERS, SMALL), "above and left of the screen");
	}

	@Test
	void theBoundsOfASecondScreenAreRespected() {
		final int[] right = { 1920, 0, 1920, 1040 };
		assertArrayEquals(new int[] { 1920 + 320, 160 }, SdlPlacement.centred(1280, 720, null, right));
		assertArrayEquals(new int[] { 1920 + 640, 320 }, SdlPlacement.clamped(1920 + 640, 320, 1280, 720, null, right));
	}

	@Test
	void aWindowThatSitsAtTheCentreOfItsDisplayOrOfItsUsableBoundsCountsAsCentred() {
		final int[] display = { 0, 0, 1366, 768 };
		// what SDL_WINDOWPOS_CENTERED gives an 800x600 window: the centre of the display, the client area
		assertTrue(SdlPlacement.isCentred(283, 84, 800, 600, null, display, SMALL));
		// what gale gives it: the centre of the usable bounds, decorations included
		final int[] gale = SdlPlacement.centred(800, 600, BORDERS, SMALL);
		assertTrue(SdlPlacement.isCentred(gale[0], gale[1], 800, 600, BORDERS, display, SMALL));
		// within the rounding of the window system, but not 20 pixels away
		assertTrue(SdlPlacement.isCentred(285, 82, 800, 600, null, display, SMALL));
		assertFalse(SdlPlacement.isCentred(303, 84, 800, 600, null, display, SMALL), "a window the player dragged");
		assertFalse(SdlPlacement.isCentred(5, 7, 800, 600, null, display, SMALL));
	}

	@Test
	void aFullScreenMaximizedOrMinimizedWindowIsNeverPlaced() {
		assertTrue(SdlPlacement.mayPlace(0L));
		assertTrue(SdlPlacement.mayPlace(Sdl.WINDOW_RESIZABLE | Sdl.WINDOW_INPUT_FOCUS | Sdl.WINDOW_OPENGL), "a plain window, with the flags it usually has");
		assertFalse(SdlPlacement.mayPlace(Sdl.WINDOW_FULLSCREEN));
		assertFalse(SdlPlacement.mayPlace(Sdl.WINDOW_RESIZABLE | Sdl.WINDOW_MAXIMIZED));
		assertFalse(SdlPlacement.mayPlace(Sdl.WINDOW_MINIMIZED | Sdl.WINDOW_INPUT_FOCUS));
	}

	/** The values are SDL's ({@code SDL_video.h}); {@code SdlConstantsCheck} compares them with the header. */
	@Test
	void theFlagsAreTheOnesOfSdl3() {
		assertEquals(0x1L, Sdl.WINDOW_FULLSCREEN);
		assertEquals(0x40L, Sdl.WINDOW_MINIMIZED);
		assertEquals(0x80L, Sdl.WINDOW_MAXIMIZED);
	}
}
