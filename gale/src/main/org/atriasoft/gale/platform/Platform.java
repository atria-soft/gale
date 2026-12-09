package org.atriasoft.gale.platform;

import java.util.function.Consumer;

/**
 * The services of the platform the game runs on (a store, a console): achievements, overlay, user and language, device.
 * Without a platform the game runs on the null one ({@link NullPlatform}), which does nothing and never fails.
 * <p>
 * Rules of the API (doc/PLATFORM_S2.md section 2.2): nothing here throws and nothing blocks; a write ({@link #unlockAchievement})
 * may come from any thread and is queued, applied on the thread of the loop of gale at its next turn; a read is a snapshot
 * that the loop refreshes; the listeners are called on the thread of the loop. No type of any store appears here.
 * <p>
 * The pump and the closing belong to gale ({@link PlatformDriver}, {@link Platforms}), not to the applications.
 */
public interface Platform {
	/** A subscription to a change; closing it gives the listener back. */
	interface Subscription extends AutoCloseable {
		@Override
		void close();
	}

	/**
	 * The name for the log: {@code null} (no platform), {@code steam}, {@code record}...
	 * @return the name
	 */
	String name();

	/**
	 * The user, taken when the platform opened.
	 * @return the user, never null
	 */
	PlatformUser user();

	/**
	 * The kind of device, taken when the platform opened; {@code -Dgale.platform.formFactor=desktop|handheld} forces it.
	 * @return the form factor, never null
	 */
	FormFactor formFactor();

	/**
	 * Unlock an achievement: idempotent, queued and applied by the next turn of the loop. A platform that does not know the
	 * identifier warns once for it.
	 * @param id the identifier of the achievement (the API name on the platform)
	 */
	void unlockAchievement(String id);

	/**
	 * Whether an achievement is unlocked, as of the last turn of the loop.
	 * @param id the identifier
	 * @return false while the platform does not know
	 */
	boolean isAchievementUnlocked(String id);

	/**
	 * Whether the overlay of the platform shows over the game, as of the last turn of the loop.
	 * @return true while it is open
	 */
	boolean overlayActive();

	/**
	 * Be told when the overlay opens (true) or closes (false). The listener is called on the thread of the loop, before the
	 * application draws, once for each change; a listener that throws is logged and the others are called.
	 * @param listener the listener
	 * @return the subscription, to close when the listener is no longer wanted
	 */
	Subscription onOverlay(Consumer<Boolean> listener);
}
