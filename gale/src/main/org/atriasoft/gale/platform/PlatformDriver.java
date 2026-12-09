package org.atriasoft.gale.platform;

/**
 * What an implementation of a platform gives to gale ({@link PlatformProvider#open()}): the services of {@link Platform}, plus the
 * pump and the closing that only gale calls. {@link GuardedPlatform} wraps it, so an implementation need not queue the writes,
 * keep the listeners or catch its own failures.
 * <p>
 * <b>Threads.</b> {@link #unlockAchievement}, {@link #pump()} and {@link #close()} are called on the thread of the loop of gale, the
 * only thread that may call the native library of a platform. {@link #user()}, {@link #formFactor()},
 * {@link #isAchievementUnlocked} and {@link #overlayActive()} may be called from any thread: they read snapshots that
 * {@link #pump()} refreshes. {@link #onOverlay} is not used on a driver, {@link GuardedPlatform} holds the listeners (it may throw
 * {@link UnsupportedOperationException} or return a no-op subscription).
 * <p>
 * An implementation may throw: the guard logs one line and replaces it with the null platform.
 */
public interface PlatformDriver extends Platform {
	/**
	 * One turn of the loop: read what the platform has to say (callbacks), refresh the snapshots.
	 */
	void pump();

	/**
	 * Apply what is pending and release the platform. Called once, on the thread of the loop.
	 */
	void close();
}
