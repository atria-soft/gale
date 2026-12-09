package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.math.Vector2f;
import org.junit.jupiter.api.Test;

/**
 * The rules of a grabbed pointer in the AWT window, as SdlInput holds them: the first motion dropped, the integer centre,
 * the motions ignored without the focus, and no absolute position at an enter or a leave.
 */
class GrabbedMotionTest {
	private static final int CENTRE_X = 400;
	private static final int CENTRE_Y = 300;

	/** A motion to this point, as the window sees it: the delta it sends, null when nothing is sent. */
	private static Vector2f aim(final GrabbedMotion motion, final int screenX, final int screenY) {
		return motion.motion(screenX, screenY, CENTRE_X, CENTRE_Y).delta();
	}

	/** A grab whose first motion (the jump to the centre) is already spent. */
	private static GrabbedMotion primed() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.grab(true);
		assertNull(aim(motion, 123, 45));
		return motion;
	}

	@Test
	void theFirstMotionAfterTheGrabIsDroppedAndTheNextOnesAreMoves() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.grab(true);
		final GrabbedMotion.Result jump = motion.motion(10, 10, CENTRE_X, CENTRE_Y);
		assertTrue(jump.recentre(), "the pointer is recentred all the same");
		assertNull(jump.delta());
		assertEquals(new Vector2f(-1.0f, 2.0f), aim(motion, CENTRE_X + 1, CENTRE_Y + 2));
		assertEquals(new Vector2f(3.0f, -4.0f), aim(motion, CENTRE_X - 3, CENTRE_Y - 4));
	}

	@Test
	void nothingIsDroppedWithoutTheGrab() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.focusGained();
		assertNotNull(aim(motion, 10, 10));
	}

	@Test
	void aGrabAlreadyTakenDoesNotArmTheDropAgain() {
		final GrabbedMotion motion = primed();
		motion.grab(true);
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
	}

	@Test
	void eachGrabDropsItsOwnFirstMotion() {
		final GrabbedMotion motion = primed();
		motion.grab(false);
		assertFalse(motion.isGrabbed());
		motion.grab(true);
		assertNull(aim(motion, 5, 5));
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
	}

	@Test
	void theReleaseDisarmsADropNotSpentYet() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.grab(true);
		motion.grab(false);
		motion.grab(true);
		assertNull(aim(motion, 5, 5), "dropped by the second grab, once");
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
	}

	@Test
	void theFocusReturningWhileGrabbedDropsOneMotion() {
		final GrabbedMotion motion = primed();
		motion.focusLost();
		motion.focusGained();
		assertNull(aim(motion, 5, 5));
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
		motion.focusGained();
		motion.focusGained();
		assertNull(aim(motion, 5, 5));
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
	}

	@Test
	void theEchoOfTheRecentringIsNeitherSentNorDropped() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.grab(true);
		final GrabbedMotion.Result echo = motion.motion(CENTRE_X, CENTRE_Y, CENTRE_X, CENTRE_Y);
		assertFalse(echo.recentre());
		assertNull(echo.delta());
		assertNull(aim(motion, 5, 5), "the drop is still to come");
	}

	@Test
	void anUnfocusedGrabbedWindowIgnoresTheMotionsAndLeavesThePointerAlone() {
		final GrabbedMotion motion = primed();
		motion.focusLost();
		final GrabbedMotion.Result result = motion.motion(CENTRE_X + 50, CENTRE_Y, CENTRE_X, CENTRE_Y);
		assertSame(GrabbedMotion.Result.IGNORED, result);
		assertFalse(result.recentre(), "the pointer of the desktop is not taken back to the centre");
		assertNull(result.delta());
	}

	@Test
	void anUnfocusedWindowWithoutGrabIsNotAffectedAndHasNothingToDrop() {
		final GrabbedMotion motion = new GrabbedMotion();
		motion.focusLost();
		motion.focusGained();
		motion.grab(true);
		assertNull(aim(motion, 5, 5), "dropped once by the grab, not twice");
		assertNotNull(aim(motion, CENTRE_X + 1, CENTRE_Y));
	}

	@Test
	void theCentreIsTheIntegerPointTheRobotGoesTo() {
		assertEquals(450, GrabbedMotion.centre(50, 800));
		assertEquals(450, GrabbedMotion.centre(50, 801), "an odd size: the half pixel is dropped, not carried");
		assertEquals(0, GrabbedMotion.centre(-5, 10));
	}

	@Test
	void onAnOddSizeTheMovesToTheFourSidesAreExactlySymmetric() {
		final int centreX = GrabbedMotion.centre(50, 801);
		final int centreY = GrabbedMotion.centre(30, 601);
		final GrabbedMotion motion = new GrabbedMotion();
		motion.grab(true);
		motion.motion(0, 0, centreX, centreY);
		for (final int step : new int[] { 1, 4 }) {
			final Vector2f left = motion.motion(centreX - step, centreY, centreX, centreY).delta();
			final Vector2f right = motion.motion(centreX + step, centreY, centreX, centreY).delta();
			final Vector2f up = motion.motion(centreX, centreY - step, centreX, centreY).delta();
			final Vector2f down = motion.motion(centreX, centreY + step, centreX, centreY).delta();
			assertEquals(new Vector2f(step, 0.0f), left);
			assertEquals(new Vector2f(-step, 0.0f), right);
			assertEquals(new Vector2f(0.0f, -step), up);
			assertEquals(new Vector2f(0.0f, step), down);
			assertEquals(left.x(), -right.x());
			assertEquals(down.y(), -up.y());
		}
	}

	@Test
	void aNullMoveOnAnAxisIsPositiveZero() {
		final GrabbedMotion motion = primed();
		final Vector2f delta = aim(motion, CENTRE_X, CENTRE_Y + 3);
		assertEquals(Float.floatToIntBits(0.0f), Float.floatToIntBits(delta.x()));
	}

	@Test
	void anExitOutsideTheCanvasWhileGrabbedSendsNoPositionSoTheAimDoesNotJump() {
		final GrabbedMotion motion = primed();
		assertNull(motion.crossing(new Vector2f(1300.0f, 400.0f)), "a fast flick that leaves before the Robot recentres");
		assertNull(motion.crossing(new Vector2f(-20.0f, 400.0f)));
	}

	@Test
	void anEnterOrAnExitWithoutTheGrabKeepsItsPosition() {
		final GrabbedMotion motion = new GrabbedMotion();
		final Vector2f position = new Vector2f(1300.0f, 400.0f);
		assertSame(position, motion.crossing(position));
		motion.grab(true);
		motion.grab(false);
		assertSame(position, motion.crossing(position));
	}
}
