package org.atriasoft.gale.window.pick;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.junit.jupiter.api.Test;

/** The chain of ways to pick, and the guard that gives one result. */
class ChainedScreenPickerTest {
	/** A way that answers at once with a fixed result, or waits for the test. */
	private static final class Fake implements ScreenPicker {
		private final boolean supported;
		private final ColorPickResult answer;
		int started = 0;
		int cancelled = 0;
		Consumer<ColorPickResult> waiting;

		Fake(final boolean supported, final ColorPickResult answer) {
			this.supported = supported;
			this.answer = answer;
		}

		@Override
		public boolean isSupported() {
			return this.supported;
		}

		@Override
		public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
			this.started++;
			if (this.answer == null) {
				this.waiting = onResult;
			} else {
				onResult.accept(this.answer);
			}
			return () -> this.cancelled++;
		}
	}

	@Test
	void theFirstWayThatPicksIsTheResult() {
		final Fake first = new Fake(true, ColorPickResult.picked(Color.WHITE));
		final Fake second = new Fake(true, ColorPickResult.picked(Color.BLACK));
		final List<ColorPickResult> results = new ArrayList<>();
		new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(1, results.size());
		assertEquals(Color.WHITE, results.get(0).color());
		assertEquals(0, second.started);
	}

	@Test
	void anUnsupportedWayLeavesItToTheNextOne() {
		final Fake first = new Fake(true, ColorPickResult.unsupported());
		final Fake skipped = new Fake(false, ColorPickResult.picked(Color.BLACK));
		final Fake third = new Fake(true, ColorPickResult.picked(Color.WHITE));
		final List<ColorPickResult> results = new ArrayList<>();
		final ChainedScreenPicker chain = new ChainedScreenPicker(List.of(first, skipped, third));
		assertTrue(chain.isSupported());
		chain.pick(results::add);
		assertEquals(1, first.started);
		assertEquals(0, skipped.started);
		assertEquals(List.of(ColorPickResult.picked(Color.WHITE)), results);
	}

	@Test
	void aWayThatRanAndFailedIsNotRetried() {
		final Fake first = new Fake(true, ColorPickResult.failed("no"));
		final Fake second = new Fake(true, ColorPickResult.picked(Color.WHITE));
		final List<ColorPickResult> results = new ArrayList<>();
		new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(ColorPickResult.Status.FAILED, results.get(0).status());
		assertEquals(0, second.started);
	}

	@Test
	void aCancelledWayIsNotRetried() {
		final Fake first = new Fake(true, ColorPickResult.cancelled());
		final Fake second = new Fake(true, ColorPickResult.picked(Color.WHITE));
		final List<ColorPickResult> results = new ArrayList<>();
		new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(List.of(ColorPickResult.cancelled()), results);
		assertEquals(0, second.started);
	}

	@Test
	void noWayAtAllIsUnsupported() {
		final ChainedScreenPicker chain = new ChainedScreenPicker(List.of(new Fake(false, null), new Fake(false, null)));
		assertFalse(chain.isSupported());
		final List<ColorPickResult> results = new ArrayList<>();
		chain.pick(results::add);
		assertEquals(List.of(ColorPickResult.unsupported()), results);
	}

	@Test
	void aWayThatSaysUnsupportedLaterHandsOverLater() {
		final Fake first = new Fake(true, null);
		final Fake second = new Fake(true, null);
		final List<ColorPickResult> results = new ArrayList<>();
		new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(0, second.started);
		first.waiting.accept(ColorPickResult.unsupported());
		assertEquals(1, second.started);
		second.waiting.accept(ColorPickResult.picked(Color.WHITE));
		assertEquals(1, results.size());
		assertTrue(results.get(0).isPicked());
	}

	@Test
	void aCancelStopsTheWayThatRunsAndSaysCancelledOnce() {
		final Fake first = new Fake(true, null);
		final List<ColorPickResult> results = new ArrayList<>();
		final ColorPickHandle handle = new ChainedScreenPicker(List.of(first)).pick(results::add);
		handle.cancel();
		handle.cancel();
		assertEquals(2, first.cancelled);
		first.waiting.accept(ColorPickResult.picked(Color.WHITE));
		assertEquals(List.of(ColorPickResult.cancelled()), results);
	}

	/** A way that hands over to the next one before its {@code pick} returns, at once or from another thread. */
	private static final class HandOver implements ScreenPicker {
		private final boolean otherThread;
		int cancelled = 0;

		HandOver(final boolean otherThread) {
			this.otherThread = otherThread;
		}

		@Override
		public boolean isSupported() {
			return true;
		}

		@Override
		public ColorPickHandle pick(final Consumer<ColorPickResult> onResult) {
			if (this.otherThread) {
				final Thread thread = new Thread(() -> onResult.accept(ColorPickResult.unsupported()));
				thread.start();
				try {
					// the next way has started and kept its handle when this returns
					thread.join();
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			} else {
				onResult.accept(ColorPickResult.unsupported());
			}
			return () -> this.cancelled++;
		}
	}

	@Test
	void aCancelReachesTheFallbackThatStartedInsideTheFirstWay() {
		final HandOver first = new HandOver(false);
		final Fake second = new Fake(true, null);
		final List<ColorPickResult> results = new ArrayList<>();
		final ColorPickHandle handle = new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(1, second.started);
		handle.cancel();
		assertEquals(1, second.cancelled, "the overlays of the fallback stay when the cancel reaches a finished way");
		assertEquals(List.of(ColorPickResult.cancelled()), results);
	}

	@Test
	void aCancelReachesTheFallbackThatStartedOnAnotherThread() {
		final HandOver first = new HandOver(true);
		final Fake second = new Fake(true, null);
		final List<ColorPickResult> results = new ArrayList<>();
		final ColorPickHandle handle = new ChainedScreenPicker(List.of(first, second)).pick(results::add);
		assertEquals(1, second.started);
		handle.cancel();
		assertEquals(1, second.cancelled);
		assertEquals(0, first.cancelled);
	}

	@Test
	void theGuardGivesTheFirstResultOnly() {
		final List<ColorPickResult> results = new ArrayList<>();
		final OneShot once = new OneShot(results::add);
		assertFalse(once.isDone());
		once.accept(ColorPickResult.picked(Color.WHITE));
		once.accept(ColorPickResult.cancelled());
		assertTrue(once.isDone());
		assertEquals(1, results.size());
	}
}
