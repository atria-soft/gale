package org.atriasoft.gale.platform;

import java.util.Locale;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * No platform: opens nothing, keeps nothing, never throws (the model of the silent sound output). The user has no name and the
 * language of the system, the device is a desktop (a handheld when the environment says {@code SteamDeck=1}: Steam sets it on the
 * Deck for any game it starts), nothing is ever unlocked or open. An achievement asked for is only told to the log at the debug
 * level, to see the tracking of the game work during the development.
 */
public final class NullPlatform implements PlatformDriver {
	/** The one null platform: it holds no state. */
	public static final NullPlatform INSTANCE = new NullPlatform();
	private static final Logger LOGGER = LoggerFactory.getLogger(NullPlatform.class);
	private static final Subscription NO_SUBSCRIPTION = () -> {
	};

	private NullPlatform() {
	}

	@Override
	public String name() {
		return NullPlatformProvider.NAME;
	}

	@Override
	public PlatformUser user() {
		return new PlatformUser("", Locale.getDefault());
	}

	@Override
	public FormFactor formFactor() {
		return FormFactor.effective(FormFactor.ofSteamDeck(System.getenv(FormFactor.STEAM_DECK_VARIABLE)));
	}

	@Override
	public void unlockAchievement(final String id) {
		NullPlatform.LOGGER.debug("Achievement {}: no platform, not kept", id);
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
	public Subscription onOverlay(final Consumer<Boolean> listener) {
		return NullPlatform.NO_SUBSCRIPTION;
	}

	@Override
	public void pump() {
		// nothing to read
	}

	@Override
	public void close() {
		// nothing to release
	}
}
