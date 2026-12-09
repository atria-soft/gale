package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import ch.qos.logback.classic.Level;

/** The guard (doc/PLATFORM_S2.md sections 2.3 and 2.5): the queue of the writes, the listeners, the fall back to the null platform. */
class GuardedPlatformTest {
	@AfterEach
	void clearProperty() {
		System.clearProperty(FormFactor.PROPERTY);
	}

	@Test
	void anUnlockIsQueuedAndAppliedByThePumpInTheOrderOfTheCalls() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		guarded.unlockAchievement("B");
		guarded.unlockAchievement("A");
		guarded.unlockAchievement("B");
		assertEquals(List.of(), recording.calls(), "nothing reaches the platform before the pump");
		guarded.pump();
		assertEquals(List.of("unlock B", "unlock A", "pump"), recording.calls(), "in order, once each, then the pump");
		guarded.unlockAchievement("A");
		guarded.pump();
		assertEquals(List.of("unlock B", "unlock A", "pump", "pump"), recording.calls(), "an unlock is idempotent");
		assertTrue(guarded.isAchievementUnlocked("A"));
		assertFalse(guarded.isAchievementUnlocked("C"));
	}

	@Test
	void aWriteFromAnotherThreadIsAppliedOnTheThreadThatPumps() throws InterruptedException {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		final Thread other = new Thread(() -> guarded.unlockAchievement("FROM_OTHER"), "other");
		other.start();
		other.join();
		assertEquals(List.of(), recording.calls());
		guarded.pump();
		assertEquals(List.of("unlock FROM_OTHER", "pump"), recording.calls());
		assertEquals(List.of(Thread.currentThread()), recording.unlockThreads());
		assertEquals(Thread.currentThread(), recording.pumpThread());
		assertNotEquals(other, recording.pumpThread());
	}

	@Test
	void aBlankIdentifierIsIgnored() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		guarded.unlockAchievement(null);
		guarded.unlockAchievement("  ");
		guarded.pump();
		assertEquals(List.of("pump"), recording.calls());
	}

	@Test
	void theClosingEmptiesTheQueueThenClosesThePlatform() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		guarded.unlockAchievement("LAST");
		guarded.close();
		assertEquals(List.of("unlock LAST", "close"), recording.calls());
		assertSame(NullPlatform.INSTANCE, guarded.current());
		guarded.close();
		guarded.unlockAchievement("AFTER");
		guarded.pump();
		assertEquals(List.of("unlock LAST", "close"), recording.calls(), "nothing reaches a closed platform");
	}

	@Test
	void theListenersHearEachChangeOnThePumpingThread() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		final List<String> heard = new ArrayList<>();
		final Platform.Subscription subscription = guarded.onOverlay(open -> heard.add(open + "@" + Thread.currentThread().getName()));
		guarded.pump();
		assertEquals(List.of(), heard);
		recording.setOverlay(true);
		assertFalse(guarded.overlayActive(), "a snapshot refreshed by the pump");
		assertTrue(guarded.pump());
		assertTrue(guarded.overlayActive());
		guarded.pump();
		assertEquals(List.of("true@" + Thread.currentThread().getName()), heard, "once for a change");
		recording.setOverlay(false);
		assertFalse(guarded.pump());
		assertEquals(2, heard.size());
		subscription.close();
		recording.setOverlay(true);
		guarded.pump();
		assertEquals(2, heard.size(), "a closed subscription hears nothing");
	}

	@Test
	void aListenerThatThrowsDoesNotStopTheOthers() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		final AtomicInteger calls = new AtomicInteger();
		guarded.onOverlay(open -> {
			throw new IllegalStateException("bad listener");
		});
		guarded.onOverlay(open -> calls.incrementAndGet());
		recording.setOverlay(true);
		guarded.pump();
		assertEquals(1, calls.get());
	}

	@Test
	void aListenerThatThrowsACheckedExceptionOrANonFatalErrorDoesNotStopTheOthers() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		final AtomicInteger calls = new AtomicInteger();
		guarded.onOverlay(open -> GuardedPlatformTest.<RuntimeException>sneaky(new java.io.IOException("checked, thrown by a lambda")));
		guarded.onOverlay(open -> {
			throw new NoClassDefFoundError("a class of the listener does not link");
		});
		guarded.onOverlay(open -> {
			throw new AssertionError("a bug of the listener");
		});
		guarded.onOverlay(open -> calls.incrementAndGet());
		try (LogWatch watch = new LogWatch(GuardedPlatform.class)) {
			recording.setOverlay(true);
			assertTrue(guarded.pump(), "the pump goes on");
			assertEquals(1, calls.get(), "the last listener is still told");
			assertEquals(3, watch.lines(Level.ERROR).size(), "each failure is logged");
		}
	}

	@Test
	void aListenerThatRunsOutOfMemoryOrOverflowsTheStackIsLoggedAndRethrown() {
		for (final Error fatal : new Error[] { new OutOfMemoryError("listener"), new StackOverflowError(), new InternalError("jvm") }) {
			final RecordingPlatform recording = new RecordingPlatform();
			final GuardedPlatform guarded = new GuardedPlatform(recording);
			final AtomicInteger calls = new AtomicInteger();
			guarded.onOverlay(open -> {
				throw fatal;
			});
			guarded.onOverlay(open -> calls.incrementAndGet());
			try (LogWatch watch = new LogWatch(GuardedPlatform.class)) {
				recording.setOverlay(true);
				assertSame(fatal, org.junit.jupiter.api.Assertions.assertThrows(Error.class, guarded::pump));
				assertEquals(1, watch.lines(Level.ERROR).size(), "logged before it goes out");
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static <T extends Throwable> void sneaky(final Throwable failure) throws T {
		throw (T) failure;
	}

	@Test
	void aFailureInThePumpWarnsOnceThenTheNullPlatformTakesOverAndTheListenersHearClosed() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		final List<Boolean> heard = new ArrayList<>();
		guarded.onOverlay(heard::add);
		recording.setOverlay(true);
		guarded.pump();
		assertEquals(List.of(true), heard);
		try (LogWatch watch = new LogWatch(GuardedPlatform.class)) {
			recording.failWith(new IllegalStateException("steam went away"));
			guarded.pump();
			assertEquals(List.of(true, false), heard);
			assertSame(NullPlatform.INSTANCE, guarded.current());
			assertEquals("null", guarded.name());
			final List<String> warnings = watch.lines(Level.WARN);
			assertEquals(1, warnings.size());
			assertTrue(warnings.get(0).contains("record failed while pumping (IllegalStateException: steam went away)"), warnings.get(0));
			assertTrue(warnings.get(0).contains("the game goes on without it"), warnings.get(0));
			final int callsBefore = recording.calls().size();
			guarded.unlockAchievement("AFTER");
			guarded.pump();
			guarded.pump();
			assertEquals(callsBefore, recording.calls().size(), "nothing reaches it afterwards");
			assertEquals("close", recording.calls().get(recording.calls().size() - 1), "it was closed by the pump that saw the failure");
			assertEquals(1, watch.lines(Level.WARN).size(), "still one line");
			assertFalse(guarded.isAchievementUnlocked("AFTER"));
			assertFalse(guarded.overlayActive());
		}
	}

	@Test
	void aFailureWhileApplyingAnUnlockIsTheSame() {
		final RecordingPlatform recording = new RecordingPlatform();
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		recording.failWith(new IllegalStateException("no such achievement table"));
		guarded.unlockAchievement("A");
		guarded.unlockAchievement("B");
		try (LogWatch watch = new LogWatch(GuardedPlatform.class)) {
			guarded.pump();
			assertEquals(1, watch.lines(Level.WARN).size());
		}
		assertEquals(List.of("unlock A", "close"), recording.calls(), "the rest of the queue is dropped, the platform closed");
		assertSame(NullPlatform.INSTANCE, guarded.current());
	}

	@Test
	void aFailureOnAnotherThreadClosesThePlatformAtTheNextPump() throws InterruptedException {
		final RecordingPlatform recording = new RecordingPlatform();
		final PlatformDriver reading = new PlatformDriver() {
			@Override
			public String name() {
				return "reading";
			}

			@Override
			public PlatformUser user() {
				return recording.user();
			}

			@Override
			public FormFactor formFactor() {
				return FormFactor.DESKTOP;
			}

			@Override
			public void unlockAchievement(final String id) {
				recording.unlockAchievement(id);
			}

			@Override
			public boolean isAchievementUnlocked(final String id) {
				throw new IllegalStateException("read failed");
			}

			@Override
			public boolean overlayActive() {
				return false;
			}

			@Override
			public Subscription onOverlay(final java.util.function.Consumer<Boolean> listener) {
				return () -> {
				};
			}

			@Override
			public void pump() {
				recording.pump();
			}

			@Override
			public void close() {
				recording.close();
			}
		};
		final GuardedPlatform guarded = new GuardedPlatform(reading);
		final Thread other = new Thread(() -> assertFalse(guarded.isAchievementUnlocked("A")), "other");
		other.start();
		other.join();
		assertSame(NullPlatform.INSTANCE, guarded.current());
		assertFalse(recording.isClosed(), "the native close stays on the loop's thread");
		guarded.pump();
		assertTrue(recording.isClosed());
		assertEquals(Thread.currentThread(), recording.closeThread());
	}

	@Test
	void aFailureWhenReadingTheUserAtTheOpeningFallsBack() {
		final PlatformDriver bad = new RecordingPlatform();
		final PlatformDriver failing = new PlatformDriver() {
			@Override
			public String name() {
				return "bad";
			}

			@Override
			public PlatformUser user() {
				throw new IllegalStateException("no user");
			}

			@Override
			public FormFactor formFactor() {
				return FormFactor.HANDHELD;
			}

			@Override
			public void unlockAchievement(final String id) {
				bad.unlockAchievement(id);
			}

			@Override
			public boolean isAchievementUnlocked(final String id) {
				return false;
			}

			@Override
			public boolean overlayActive() {
				return false;
			}

			@Override
			public Subscription onOverlay(final java.util.function.Consumer<Boolean> listener) {
				return () -> {
				};
			}

			@Override
			public void pump() {
			}

			@Override
			public void close() {
			}
		};
		final GuardedPlatform guarded = new GuardedPlatform(failing);
		assertSame(NullPlatform.INSTANCE, guarded.current());
		assertEquals("", guarded.user().displayName());
		assertEquals(FormFactor.DESKTOP, guarded.formFactor());
	}

	@Test
	void theFormFactorPropertyForcesWhateverThePlatformSays() {
		final RecordingPlatform recording = new RecordingPlatform();
		recording.setFormFactor(FormFactor.HANDHELD);
		assertEquals(FormFactor.HANDHELD, new GuardedPlatform(recording).formFactor());
		System.setProperty(FormFactor.PROPERTY, "desktop");
		assertEquals(FormFactor.DESKTOP, new GuardedPlatform(recording).formFactor());
		recording.setFormFactor(FormFactor.DESKTOP);
		System.setProperty(FormFactor.PROPERTY, "handheld");
		assertEquals(FormFactor.HANDHELD, new GuardedPlatform(recording).formFactor());
	}

	@Test
	void theUserIsTheSnapshotOfTheOpening() {
		final RecordingPlatform recording = new RecordingPlatform();
		recording.setUser(new PlatformUser("Alice", Locale.FRENCH));
		final GuardedPlatform guarded = new GuardedPlatform(recording);
		recording.setUser(new PlatformUser("Bob", Locale.GERMAN));
		assertEquals("Alice", guarded.user().displayName());
		assertEquals(Locale.FRENCH, guarded.user().language());
	}

	@Test
	void theNullPlatformInsideTheGuardKeepsNothingAndTellsTheLog() {
		final GuardedPlatform guarded = new GuardedPlatform(NullPlatform.INSTANCE);
		try (LogWatch watch = new LogWatch(NullPlatform.class)) {
			guarded.unlockAchievement("A");
			assertEquals(List.of("Achievement A: no platform, not kept"), watch.lines(Level.DEBUG));
		}
		assertFalse(guarded.pump());
		guarded.close();
	}
}
