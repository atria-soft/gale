package org.atriasoft.gale.window.awt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The key sequence the AWT window sends: one press, presses flagged as repeat while held, then one release. */
class KeyRepeatsTest {
	private static final int Q = 81;
	private static final int D = 68;
	/** No press waits in the queue. */
	private static final KeyRepeats.PairQueued NOTHING_QUEUED = (key, when) -> false;

	private KeyRepeats<String> repeats;
	/** What the window sends, in order. */
	private List<String> sent;

	@BeforeEach
	void setUp() {
		this.repeats = new KeyRepeats<>();
		this.sent = new ArrayList<>();
	}

	private void press(final int key, final long when) {
		final KeyRepeats.Press<String> press = this.repeats.pressed(key, when);
		this.sent.addAll(press.releasesFirst());
		this.sent.add((press.repeat() ? "downRepeat " : "down ") + key);
	}

	private void release(final int key, final long when) {
		this.sent.addAll(this.repeats.released(key, when, "up " + key));
	}

	private void frame(final KeyRepeats.PairQueued queued) {
		this.sent.addAll(this.repeats.due(queued));
	}

	@Test
	void aTapIsADownThenAnUpAtTheNextFrame() {
		press(Q, 1000);
		frame(NOTHING_QUEUED);
		release(Q, 1080);
		assertEquals(List.of("down 81"), this.sent, "the release is held back until the frame");
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "up 81"), this.sent);
		assertFalse(this.repeats.holding());
	}

	@Test
	void theX11PairsOfAHeldKeyAreRepeatsWithoutRelease() {
		press(Q, 1000);
		frame(NOTHING_QUEUED);
		// X11: a release and a press of the same time, dispatched before the next frame
		release(Q, 1500);
		press(Q, 1500);
		frame(NOTHING_QUEUED);
		release(Q, 1530);
		press(Q, 1531);
		frame(NOTHING_QUEUED);
		release(Q, 1600);
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "downRepeat 81", "downRepeat 81", "up 81"), this.sent);
	}

	@Test
	void aPairSplitByAFrameStaysARepeatWhenItsPressWaitsInTheQueue() {
		press(Q, 1000);
		release(Q, 1500);
		frame((key, when) -> key == Q && when == 1500);
		assertEquals(List.of("down 81"), this.sent, "the press of the pair waits: the release stays held back");
		press(Q, 1500);
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "downRepeat 81"), this.sent);
	}

	@Test
	void heldPressesWithoutReleaseAreRepeats() {
		// Windows, macOS: the system repeats the press alone
		press(Q, 1000);
		press(Q, 1500);
		press(Q, 1533);
		release(Q, 1600);
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "downRepeat 81", "downRepeat 81", "up 81"), this.sent);
	}

	@Test
	void aQuickTapAgainIsANewPress() {
		press(Q, 1000);
		release(Q, 1050);
		press(Q, 1100);
		assertEquals(List.of("down 81", "up 81", "down 81"), this.sent, "a press of another time: the release was real");
	}

	@Test
	void aReleaseHeldBackIsSentBeforeAnyOtherKey() {
		press(Q, 1000);
		release(Q, 1050);
		press(D, 1050);
		release(D, 1100);
		assertEquals(List.of("down 81", "up 81", "down 68"), this.sent);
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "up 81", "down 68", "up 68"), this.sent);
	}

	@Test
	void twoKeysHeldRepeatTheLastOneOnly() {
		press(Q, 1000);
		press(D, 1100);
		release(D, 1600);
		press(D, 1600);
		frame(NOTHING_QUEUED);
		release(Q, 1700);
		release(D, 1700);
		frame(NOTHING_QUEUED);
		assertEquals(List.of("down 81", "down 68", "downRepeat 68", "up 81", "up 68"), this.sent);
	}

	@Test
	void theFocusLostSendsTheReleaseHeldBack() {
		press(Q, 1000);
		release(Q, 1050);
		assertTrue(this.repeats.holding());
		this.sent.addAll(this.repeats.takeAll());
		assertEquals(List.of("down 81", "up 81"), this.sent);
		press(Q, 1050);
		assertEquals(List.of("down 81", "up 81", "down 81"), this.sent, "once sent, a release is never undone");
	}

	@Test
	void aPressBeforeItsReleaseTimeIsNotItsPair() {
		assertTrue(KeyRepeats.pairs(1000, 1000));
		assertTrue(KeyRepeats.pairs(1000, 1002));
		assertFalse(KeyRepeats.pairs(1000, 1003));
		assertFalse(KeyRepeats.pairs(1000, 999));
	}
}
