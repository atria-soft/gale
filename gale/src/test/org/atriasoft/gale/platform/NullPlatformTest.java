package org.atriasoft.gale.platform;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import ch.qos.logback.classic.Level;

/** The null platform: nothing opens, nothing is kept, nothing throws (doc/PLATFORM_S2.md section 2.7). */
class NullPlatformTest {
	@AfterEach
	void clearProperty() {
		System.clearProperty(FormFactor.PROPERTY);
	}

	@Test
	void theUserHasNoNameAndTheLanguageOfTheSystem() {
		assertEquals("", NullPlatform.INSTANCE.user().displayName());
		assertEquals(Locale.getDefault(), NullPlatform.INSTANCE.user().language());
		assertEquals("null", NullPlatform.INSTANCE.name());
	}

	@Test
	void nothingIsUnlockedOrOpenAndNothingThrows() {
		assertDoesNotThrow(() -> {
			NullPlatform.INSTANCE.unlockAchievement("FIRST_BLOOD");
			NullPlatform.INSTANCE.unlockAchievement(null);
			NullPlatform.INSTANCE.pump();
			NullPlatform.INSTANCE.close();
			NullPlatform.INSTANCE.pump();
		});
		assertFalse(NullPlatform.INSTANCE.isAchievementUnlocked("FIRST_BLOOD"));
		assertFalse(NullPlatform.INSTANCE.overlayActive());
	}

	@Test
	void aListenerIsNeverCalledAndItsSubscriptionCloses() {
		final AtomicInteger calls = new AtomicInteger();
		final Platform.Subscription subscription = NullPlatform.INSTANCE.onOverlay(open -> calls.incrementAndGet());
		NullPlatform.INSTANCE.pump();
		subscription.close();
		assertEquals(0, calls.get());
	}

	@Test
	void anUnlockIsToldAtTheDebugLevelOnly() {
		try (LogWatch watch = new LogWatch(NullPlatform.class)) {
			NullPlatform.INSTANCE.unlockAchievement("FIRST_BLOOD");
			assertEquals(java.util.List.of("Achievement FIRST_BLOOD: no platform, not kept"), watch.lines(Level.DEBUG));
			assertTrue(watch.lines(Level.WARN).isEmpty());
		}
	}

	@Test
	void theFormFactorIsADesktopUnlessThePropertyForcesIt() {
		assertEquals(FormFactor.DESKTOP, NullPlatform.INSTANCE.formFactor());
		System.setProperty(FormFactor.PROPERTY, "handheld");
		assertEquals(FormFactor.HANDHELD, NullPlatform.INSTANCE.formFactor());
		System.setProperty(FormFactor.PROPERTY, "Desktop");
		assertEquals(FormFactor.DESKTOP, NullPlatform.INSTANCE.formFactor());
		System.setProperty(FormFactor.PROPERTY, "tablet");
		assertEquals(FormFactor.DESKTOP, NullPlatform.INSTANCE.formFactor(), "an invalid value is ignored");
	}

	@Test
	void steamSaysItIsADeckWithTheVariableAtOneOnly() {
		assertEquals(FormFactor.HANDHELD, FormFactor.ofSteamDeck("1"));
		assertEquals(FormFactor.DESKTOP, FormFactor.ofSteamDeck(null));
		assertEquals(FormFactor.DESKTOP, FormFactor.ofSteamDeck(""));
		assertEquals(FormFactor.DESKTOP, FormFactor.ofSteamDeck("0"));
		assertEquals(FormFactor.DESKTOP, FormFactor.ofSteamDeck("true"));
	}

	@Test
	void theNullPlatformAsksTheEnvironmentForTheDeckAndThePropertyStillWins() {
		// the real environment of the test run: the variable is Steam's, a test machine is not a Deck unless it says so
		assertEquals(FormFactor.ofSteamDeck(System.getenv(FormFactor.STEAM_DECK_VARIABLE)), NullPlatform.INSTANCE.formFactor());
		System.setProperty(FormFactor.PROPERTY, "desktop");
		assertEquals(FormFactor.DESKTOP, NullPlatform.INSTANCE.formFactor());
		System.setProperty(FormFactor.PROPERTY, "handheld");
		assertEquals(FormFactor.HANDHELD, NullPlatform.INSTANCE.formFactor());
	}

	@Test
	void theUserNeverPrintsItsName() {
		assertFalse(new PlatformUser("Secret Name", Locale.FRENCH).toString().contains("Secret"));
	}

	@Test
	void theProviderOfTheNullPlatformIsDeclaredAndOpensIt() {
		boolean found = false;
		for (final PlatformProvider provider : Platforms.providers()) {
			if (provider.name().equals("null")) {
				found = true;
				assertEquals(0, provider.priority());
				assertEquals(null, provider.unavailable());
				assertEquals(NullPlatform.INSTANCE, provider.open());
			}
		}
		assertTrue(found);
	}
}
