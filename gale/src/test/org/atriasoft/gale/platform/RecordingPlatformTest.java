package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/** The platform of the tests: it keeps the calls and lets the test play the store. */
class RecordingPlatformTest {
	@Test
	void itKeepsTheCallsInOrderAndTheThreads() {
		final RecordingPlatform recording = new RecordingPlatform();
		recording.unlockAchievement("A");
		recording.pump();
		recording.unlockAchievement("B");
		recording.close();
		assertEquals(List.of("unlock A", "pump", "unlock B", "close"), recording.calls());
		assertEquals(List.of("A", "B"), recording.unlocked());
		assertTrue(recording.isAchievementUnlocked("A"));
		assertFalse(recording.isAchievementUnlocked("C"));
		assertEquals(1, recording.pumps());
		assertTrue(recording.isClosed());
		assertEquals(Thread.currentThread(), recording.pumpThread());
		assertEquals(Thread.currentThread(), recording.closeThread());
		assertEquals(List.of(Thread.currentThread(), Thread.currentThread()), recording.unlockThreads());
	}

	@Test
	void theTestSetsTheUserTheLanguageTheDeviceAndTheOverlay() {
		final RecordingPlatform recording = new RecordingPlatform();
		assertEquals("record", recording.name());
		recording.setUser(new PlatformUser("Alice", Locale.FRENCH));
		recording.setFormFactor(FormFactor.HANDHELD);
		assertEquals("Alice", recording.user().displayName());
		assertEquals(Locale.FRENCH, recording.user().language());
		assertEquals(FormFactor.HANDHELD, recording.formFactor());
		assertFalse(recording.overlayActive());
		recording.setOverlay(true);
		assertTrue(recording.overlayActive());
		assertNull(recording.pumpThread());
	}

	@Test
	void itFailsOnDemand() {
		final RecordingPlatform recording = new RecordingPlatform();
		recording.failWith(new IllegalStateException("boom"));
		assertThrows(IllegalStateException.class, recording::pump);
		assertThrows(IllegalStateException.class, () -> recording.unlockAchievement("A"));
		assertFalse(recording.isAchievementUnlocked("A"));
		recording.failWith(null);
		recording.pump();
	}

	@Test
	void theGuardHoldsTheListenersNotTheDriver() {
		assertThrows(UnsupportedOperationException.class, () -> new RecordingPlatform().onOverlay(open -> {
		}));
	}
}
