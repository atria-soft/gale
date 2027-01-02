package org.atriasoft.gale.gamepad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** A stick read as four buttons with a threshold and a hysteresis. */
class StickButtonsTest {
	private static final float PRESS = 0.5f;
	private static final float RELEASE = 0.3f;

	private static StickButtons read(final float x, final float y, final StickButtons previous) {
		return StickButtons.read(x, y, StickButtonsTest.PRESS, StickButtonsTest.RELEASE, previous);
	}

	@Test
	void aStickAtRestPushesNothing() {
		assertEquals(StickButtons.NONE, read(0.0f, 0.0f, null));
		assertEquals(StickButtons.NONE, read(0.1f, -0.2f, StickButtons.NONE));
	}

	@Test
	void eachDirectionTurnsOnPastTheThreshold() {
		assertEquals(new StickButtons(true, false, false, false), read(0.0f, -0.6f, StickButtons.NONE));
		assertEquals(new StickButtons(false, true, false, false), read(0.0f, 0.5f, StickButtons.NONE));
		assertEquals(new StickButtons(false, false, true, false), read(-1.0f, 0.0f, StickButtons.NONE));
		assertEquals(new StickButtons(false, false, false, true), read(0.9f, 0.0f, StickButtons.NONE));
		// a diagonal turns on two directions
		assertEquals(new StickButtons(true, false, false, true), read(0.7f, -0.7f, StickButtons.NONE));
	}

	@Test
	void aDirectionStaysOnUntilItComesBackUnderTheRelease() {
		StickButtons state = read(0.6f, 0.0f, StickButtons.NONE);
		assertEquals(true, state.right());
		// between the two thresholds: it stays on
		state = read(0.4f, 0.0f, state);
		assertEquals(true, state.right());
		state = read(0.31f, 0.0f, state);
		assertEquals(true, state.right());
		// under the release: off
		state = read(0.3f, 0.0f, state);
		assertEquals(false, state.right());
		// between the two thresholds again: it stays off
		state = read(0.45f, 0.0f, state);
		assertEquals(false, state.right());
		state = read(0.5f, 0.0f, state);
		assertEquals(true, state.right());
	}

	@Test
	void aStickFlickeringAroundTheThresholdDoesNotFlicker() {
		StickButtons state = StickButtons.NONE;
		int changes = 0;
		boolean last = false;
		final float[] values = { 0.49f, 0.51f, 0.48f, 0.52f, 0.47f, 0.5f, 0.49f };
		for (final float value : values) {
			state = read(0.0f, -value, state);
			if (state.up() != last) {
				changes++;
				last = state.up();
			}
		}
		assertEquals(1, changes);
		assertEquals(true, state.up());
	}

	@Test
	void wrongThresholdsAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 0.3f, 0.5f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 0.0f, 0.0f, null));
		// equal thresholds leave no hysteresis
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 0.5f, 0.5f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 1.0f, 1.0f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 0.5f, Float.NaN, null));
		// the widest gap is accepted
		assertEquals(StickButtons.NONE, StickButtons.read(0, 0, 1.0f, 0.0f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 1.5f, 0.5f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, 0.5f, -0.1f, null));
		assertThrows(IllegalArgumentException.class, () -> StickButtons.read(0, 0, Float.NaN, 0.1f, null));
	}

	@Test
	void notANumberReadsAsRest() {
		assertEquals(StickButtons.NONE, read(Float.NaN, Float.NaN, new StickButtons(true, false, true, false)));
	}
}
