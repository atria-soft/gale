package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The first motion of a grabbed pointer is dropped, once per grab and once per focus return while grabbed (as SdlInput). */
class GrabbedMotionTest {
	@Test
	void theFirstMotionAfterTheGrabIsDroppedAndTheNextOnesAreMoves() {
		final GrabbedMotion aim = new GrabbedMotion();
		aim.grab(true);
		assertTrue(aim.dropsMotion());
		assertFalse(aim.dropsMotion());
		assertFalse(aim.dropsMotion());
	}

	@Test
	void nothingIsDroppedWithoutTheGrab() {
		final GrabbedMotion aim = new GrabbedMotion();
		assertFalse(aim.dropsMotion());
		aim.focusGained();
		assertFalse(aim.dropsMotion());
	}

	@Test
	void aGrabAlreadyTakenDoesNotArmTheDropAgain() {
		final GrabbedMotion aim = new GrabbedMotion();
		aim.grab(true);
		assertTrue(aim.dropsMotion());
		aim.grab(true);
		assertFalse(aim.dropsMotion());
	}

	@Test
	void eachGrabDropsItsOwnFirstMotion() {
		final GrabbedMotion aim = new GrabbedMotion();
		aim.grab(true);
		assertTrue(aim.dropsMotion());
		aim.grab(false);
		assertFalse(aim.isGrabbed());
		assertFalse(aim.dropsMotion());
		aim.grab(true);
		assertTrue(aim.dropsMotion());
	}

	@Test
	void theReleaseDisarmsADropNotSpentYet() {
		final GrabbedMotion aim = new GrabbedMotion();
		aim.grab(true);
		aim.grab(false);
		assertFalse(aim.dropsMotion());
	}

	@Test
	void theFocusReturningWhileGrabbedDropsOneMotion() {
		final GrabbedMotion aim = new GrabbedMotion();
		aim.grab(true);
		assertTrue(aim.dropsMotion());
		aim.focusGained();
		assertTrue(aim.dropsMotion());
		assertFalse(aim.dropsMotion());
		aim.focusGained();
		aim.focusGained();
		assertTrue(aim.dropsMotion());
		assertFalse(aim.dropsMotion());
	}
}
