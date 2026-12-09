package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.GaleStartException;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The platform in the loop of gale (lot S2.1, doc/PLATFORM_S2.md sections 2.3, 2.4 and 2.8), on the headless window and the null
 * render backend: the pump once per turn before the application regenerates its display, the images forced while the overlay
 * is open, the listeners on the loop's thread, the closing after {@code onDestroy}.
 */
@Timeout(60)
class PlatformLoopTest {
	/** Plays a script by turn (a turn is one call of onRegenerateDisplay) and notes what happens. */
	private static class ScriptedApplication extends GaleApplication {
		final RecordingPlatform recording;
		final List<String> events = new ArrayList<>();
		final List<Integer> pumpsAtRegenerate = new ArrayList<>();
		final List<Thread> threads = new ArrayList<>();
		/** Images drawn during each turn, index = turn. */
		final List<Integer> drawsOfTurn = new ArrayList<>();
		int turn = 0;
		int turnsToRun = 12;
		boolean destroyed = false;
		boolean closedAtDestroy = true;
		Consumer<Integer> script = turn -> {
		};

		ScriptedApplication(final RecordingPlatform recording) {
			this.recording = recording;
			setSize(new Vector2f(16, 16));
			this.drawsOfTurn.add(0);
		}

		@Override
		public void onRegenerateDisplay(final GaleContext context) {
			this.turn++;
			this.drawsOfTurn.add(0);
			this.events.add("regen " + this.turn);
			this.pumpsAtRegenerate.add(this.recording.pumps());
			this.threads.add(Thread.currentThread());
			this.script.accept(this.turn);
			if (this.turn >= this.turnsToRun) {
				context.stop(0);
			}
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.drawsOfTurn.set(this.turn, this.drawsOfTurn.get(this.turn) + 1);
			this.events.add("draw " + this.turn);
		}

		@Override
		public void onDestroy(final GaleContext context) {
			this.destroyed = true;
			this.closedAtDestroy = this.recording.isClosed();
			this.events.add("destroy");
			context.getPlatform().unlockAchievement("AT_DESTROY");
		}
	}

	private static int run(final ScriptedApplication application) {
		return new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()).run();
	}

	@AfterEach
	void reset() {
		Platforms.reset();
		System.clearProperty(Platforms.PROPERTY);
		System.clearProperty("gale.window");
		System.clearProperty("gale.backend");
	}

	@Test
	void thePumpRunsOnceAtEachTurnBeforeTheApplicationRegeneratesItsDisplayOnTheLoopsThread() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		assertEquals(0, PlatformLoopTest.run(application));
		assertEquals(12, application.turn);
		for (int turn = 1; turn < application.pumpsAtRegenerate.size(); turn++) {
			assertEquals(application.pumpsAtRegenerate.get(turn - 1) + 1, application.pumpsAtRegenerate.get(turn), "one pump per turn, turn " + (turn + 1));
		}
		assertTrue(application.pumpsAtRegenerate.get(0) >= 1, "the first pump comes before the first regenerate");
		assertEquals(Thread.currentThread(), recording.pumpThread());
		for (final Thread thread : application.threads) {
			assertEquals(Thread.currentThread(), thread);
		}
	}

	@Test
	void anOverlayThatIsOpenDrawsAnImageAtEachTurnAndNothingElseIsRedrawn() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		application.turnsToRun = 14;
		application.script = turn -> {
			if (turn == 3) {
				recording.setOverlay(true);
			}
			if (turn == 8) {
				recording.setOverlay(false);
			}
		};
		assertEquals(0, PlatformLoopTest.run(application));
		for (int turn = 4; turn <= 8; turn++) {
			assertEquals(1, application.drawsOfTurn.get(turn), "an image at turn " + turn + " while the overlay is open: " + application.events);
		}
		for (int turn = 10; turn <= 14; turn++) {
			assertEquals(0, application.drawsOfTurn.get(turn), "no image at turn " + turn + " once it is closed: " + application.events);
		}
	}

	@Test
	void theListenerHearsTheChangesOnTheLoopsThreadBeforeTheTurnRegeneratesItsDisplay() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		final List<Thread> heardOn = new ArrayList<>();
		Platforms.current().onOverlay(open -> {
			heardOn.add(Thread.currentThread());
			application.events.add("overlay " + open);
		});
		application.script = turn -> {
			if (turn == 3) {
				recording.setOverlay(true);
			}
			if (turn == 6) {
				recording.setOverlay(false);
			}
		};
		assertEquals(0, PlatformLoopTest.run(application));
		final List<String> events = application.events;
		assertEquals(2, heardOn.size());
		assertEquals(Thread.currentThread(), heardOn.get(0));
		assertTrue(events.indexOf("overlay true") < events.indexOf("regen 4"), events.toString());
		assertTrue(events.indexOf("regen 3") < events.indexOf("overlay true"), events.toString());
		assertTrue(events.indexOf("overlay false") < events.indexOf("regen 7"), events.toString());
		assertTrue(events.indexOf("regen 6") < events.indexOf("overlay false"), events.toString());
	}

	@Test
	void aWriteFromAnotherThreadIsAppliedByTheNextPumpOnTheLoopsThread() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		final boolean[] seenBefore = new boolean[2];
		application.script = turn -> {
			if (turn == 2) {
				final Thread other = new Thread(() -> Gale.platform().unlockAchievement("FROM_OTHER"), "other");
				other.start();
				try {
					other.join();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				seenBefore[0] = recording.unlocked().contains("FROM_OTHER");
			}
			if (turn == 3) {
				seenBefore[1] = recording.unlocked().contains("FROM_OTHER");
			}
		};
		assertEquals(0, PlatformLoopTest.run(application));
		assertFalse(seenBefore[0], "nothing is applied from the other thread");
		assertTrue(seenBefore[1], "the pump of the next turn applied it");
		assertEquals(List.of(Thread.currentThread()), recording.unlockThreads().subList(0, 1));
	}

	@Test
	void thePlatformClosesAfterOnDestroyWithTheQueueEmptiedAndGivesTheNullOneAfterwards() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		assertEquals(0, PlatformLoopTest.run(application));
		assertTrue(application.destroyed);
		assertFalse(application.closedAtDestroy, "closed after onDestroy, not before");
		assertTrue(recording.isClosed());
		assertEquals(Thread.currentThread(), recording.closeThread());
		final List<String> calls = recording.calls();
		assertEquals("close", calls.get(calls.size() - 1));
		assertEquals("unlock AT_DESTROY", calls.get(calls.size() - 2), "what onDestroy unlocked leaves with the closing");
		assertEquals(1, calls.stream().filter("close"::equals).count(), "once");
		assertEquals("null", Gale.platform().name());
		assertFalse(Gale.platform().overlayActive());
	}

	@Test
	void anOverlayStillOpenAtTheEndTellsItsListenersItClosed() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final List<Boolean> heard = new ArrayList<>();
		Platforms.current().onOverlay(heard::add);
		final ScriptedApplication application = new ScriptedApplication(recording);
		application.script = turn -> {
			if (turn == 3) {
				recording.setOverlay(true);
			}
		};
		assertEquals(0, PlatformLoopTest.run(application));
		assertEquals(List.of(true, false), heard);
	}

	@Test
	void aFailureOfThePlatformInTheLoopDoesNotStopTheApplication() {
		final RecordingPlatform recording = new RecordingPlatform();
		Platforms.install(recording);
		final ScriptedApplication application = new ScriptedApplication(recording);
		application.script = turn -> {
			if (turn == 3) {
				recording.failWith(new IllegalStateException("the platform went away"));
			}
		};
		assertEquals(0, PlatformLoopTest.run(application));
		assertEquals(12, application.turn);
		assertEquals("null", Gale.platform().name());
		assertTrue(recording.isClosed());
	}

	@Test
	void galeRunOpensTheNullPlatformByDefaultAndClosesItWithTheApplication() {
		System.setProperty("gale.window", "headless");
		System.setProperty("gale.backend", "null");
		final RecordingPlatform recording = new RecordingPlatform();
		final ScriptedApplication application = new ScriptedApplication(recording);
		final String[] seen = new String[1];
		application.script = turn -> {
			if (turn == 1) {
				seen[0] = Gale.platform().name();
			}
		};
		assertEquals(0, Gale.run(application, new String[0]));
		assertEquals("null", seen[0]);
		assertEquals("null", Gale.platform().name());
	}

	@Test
	void galeRunFailsBeforeAnyWindowWhenTheNamedPlatformCannotOpen() {
		System.setProperty("gale.window", "headless");
		System.setProperty("gale.backend", "null");
		System.setProperty(Platforms.PROPERTY, "steam");
		final RecordingPlatform recording = new RecordingPlatform();
		final ScriptedApplication application = new ScriptedApplication(recording);
		final GaleStartException refused = assertThrows(GaleStartException.class, () -> Gale.run(application, new String[0]));
		assertTrue(refused.getMessage().contains("org.atriasoft:gale-steam"), refused.getMessage());
		assertEquals(0, application.turn, "no window, no turn");
		System.clearProperty(Platforms.PROPERTY);
		assertNotEquals("steam", Gale.platform().name());
	}
}
