package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The give-back of SDL's mouse focus while the pointer is grabbed, with a fake clock. Nothing of SDL is loaded. */
class MouseFocusTest {
	private static final long SECOND = MouseFocus.INTERVAL_NS;
	private long now = 5 * MouseFocusTest.SECOND;
	private final MouseFocus focus = new MouseFocus(() -> this.now);

	/** What the window does at the end of a turn: asks, and when it is due makes the toggle. */
	private boolean turn(final boolean grabbed) {
		if (this.focus.due(grabbed, true)) {
			this.focus.givenBack();
			return true;
		}
		return false;
	}

	@Test
	void nothingIsGivenBackWhileNothingWasLost() {
		assertFalse(turn(true));
	}

	@Test
	void aLostFocusIsGivenBackOnce() {
		assertTrue(this.focus.lost(), "the first loss is news");
		assertTrue(turn(true));
		assertFalse(turn(true), "given: the loss is cleared");
		this.now += 10 * MouseFocusTest.SECOND;
		assertFalse(turn(true), "and stays so");
	}

	@Test
	void theSameLossIsNewsOnlyOnce() {
		assertTrue(this.focus.lost());
		assertFalse(this.focus.lost());
	}

	@Test
	void lostTwiceWithinASecondTogglesOnceThenWhenDue() {
		this.focus.lost();
		assertTrue(turn(true));
		this.now += MouseFocusTest.SECOND / 2;
		this.focus.lost();
		assertFalse(turn(true), "too soon");
		this.now += MouseFocusTest.SECOND / 2 - 1;
		assertFalse(turn(true), "still 1 ns short");
		this.now += 1;
		assertTrue(turn(true), "the second is over: the loss that waited is served");
		assertFalse(turn(true), "once");
	}

	@Test
	void theWaitStartsAtTheGiftNotAtTheLoss() {
		this.focus.lost();
		assertTrue(turn(true));
		// the gift of the first toggle is the reference, whenever the loss comes back
		this.now += 900_000_000L;
		this.focus.lost();
		this.now += 100_000_000L;
		assertTrue(turn(true));
	}

	@Test
	void aFirstLossIsNeverHeldBackByTheClock() {
		// a clock that reads 0 (its origin is free) is no gift a second ago
		this.now = 0;
		this.focus.lost();
		assertTrue(turn(true));
	}

	@Test
	void aReleaseWhileLostGivesNothingAndClearsTheLoss() {
		this.focus.lost();
		assertFalse(turn(false), "the pointer is released");
		assertFalse(turn(true), "grabbed again: the old loss is forgotten");
	}

	@Test
	void aReleaseWhileWaitingForTheSecondClearsTheLossToo() {
		this.focus.lost();
		assertTrue(turn(true));
		this.focus.lost();
		assertFalse(turn(false));
		this.now += 2 * MouseFocusTest.SECOND;
		assertFalse(turn(true));
	}

	@Test
	void aClosedWindowGivesNothing() {
		this.focus.lost();
		assertFalse(this.focus.due(true, false));
		assertFalse(turn(true));
	}

	@Test
	void theMouseEnteringOrTheFocusReturningWhileLostGivesNothing() {
		this.focus.lost();
		this.focus.regained();
		assertFalse(turn(true), "SDL got its focus back on its own");
	}

	@Test
	void aLossAfterTheEnterIsGivenBackAgain() {
		this.focus.lost();
		this.focus.regained();
		this.focus.lost();
		assertTrue(turn(true));
	}

	@Test
	void aLossBroughtByTheEventsServedBeforeTheGiftIsCleared() {
		this.focus.lost();
		assertTrue(this.focus.due(true, true));
		// the events queued are served: one of them names no window again
		this.focus.lost();
		this.focus.givenBack();
		this.now += 10 * MouseFocusTest.SECOND;
		assertFalse(turn(true), "the focus was given after them");
	}
}
