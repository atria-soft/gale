package org.atriasoft.gale.platform;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wraps the platform that is open (doc/PLATFORM_S2.md sections 2.3 and 2.5): it queues the writes of any thread and applies them
 * on the thread of the loop, keeps the listeners, and keeps every failure away from the game. The first time the wrapped
 * platform throws anything, one {@code WARN} line is logged and the null platform takes over for the rest of the process (the
 * model of the guarded sound output); the listeners are told the overlay is closed. Nothing ever leaves these methods but an error of the
 * machine ({@link VirtualMachineError}: out of memory, a stack overflow) thrown by a listener, which is logged and rethrown.
 * <p>
 * The native calls stay on the thread of the loop: a platform that failed on another thread (a read) is closed by the next pump.
 */
public final class GuardedPlatform implements Platform {
	private static final Logger LOGGER = LoggerFactory.getLogger(GuardedPlatform.class);

	private volatile PlatformDriver driver;
	/** The driver that failed, closed by the next pump or by {@link #close()}, on the loop's thread. */
	private volatile PlatformDriver broken = null;
	private volatile PlatformUser user;
	private volatile FormFactor formFactor;
	/** What the listeners were last told. */
	private volatile boolean overlay = false;
	private volatile boolean closed = false;
	private final ConcurrentLinkedQueue<String> unlocks = new ConcurrentLinkedQueue<>();
	/** The identifiers already asked: asking again is idempotent and costs nothing, which also bounds the queue. */
	private final Set<String> asked = ConcurrentHashMap.newKeySet();
	private final CopyOnWriteArrayList<Consumer<Boolean>> listeners = new CopyOnWriteArrayList<>();

	/**
	 * Guard a platform that opened.
	 * @param driver the platform
	 */
	public GuardedPlatform(final PlatformDriver driver) {
		this.driver = driver;
		this.user = NullPlatform.INSTANCE.user();
		this.formFactor = FormFactor.effective(FormFactor.DESKTOP);
		try {
			this.user = driver.user();
			this.formFactor = FormFactor.effective(driver.formFactor());
		} catch (final Throwable e) {
			fail("reading the user", e);
		}
	}

	/** The platform in use: the wrapped one, or the null one after a failure or the closing. */
	public PlatformDriver current() {
		return this.driver;
	}

	/** The wrapped platform failed while doing {@code action}: warn once, go on with the null one. */
	private void fail(final String action, final Throwable failure) {
		final PlatformDriver failed;
		synchronized (this) {
			failed = this.driver;
			if (failed == NullPlatform.INSTANCE) {
				return;
			}
			this.driver = NullPlatform.INSTANCE;
			this.broken = failed;
			this.unlocks.clear();
			this.user = NullPlatform.INSTANCE.user();
			this.formFactor = FormFactor.effective(FormFactor.DESKTOP);
		}
		final String reason = GuardedPlatform.reason(failure);
		GuardedPlatform.LOGGER.warn("Platform: {} failed while {} ({}), the game goes on without it", failed.name(), action, reason);
	}

	private static String reason(final Throwable failure) {
		final String message = failure.getMessage();
		return message == null || message.isBlank() ? failure.getClass().getSimpleName() : failure.getClass().getSimpleName() + ": " + message;
	}

	/** Close the driver that failed, on the thread that is allowed to. */
	private void closeBroken() {
		final PlatformDriver failed = this.broken;
		if (failed == null) {
			return;
		}
		this.broken = null;
		try {
			failed.close();
		} catch (final Throwable ignored) {
			// it is already broken: nothing more to tell
		}
	}

	@Override
	public String name() {
		return this.driver.name();
	}

	@Override
	public PlatformUser user() {
		return this.user;
	}

	@Override
	public FormFactor formFactor() {
		return this.formFactor;
	}

	@Override
	public void unlockAchievement(final String id) {
		if (id == null || id.isBlank()) {
			GuardedPlatform.LOGGER.debug("Achievement without an identifier ignored");
			return;
		}
		final PlatformDriver now = this.driver;
		if (now == NullPlatform.INSTANCE) {
			now.unlockAchievement(id);
			return;
		}
		if (this.asked.add(id)) {
			this.unlocks.add(id);
		}
	}

	@Override
	public boolean isAchievementUnlocked(final String id) {
		try {
			return this.driver.isAchievementUnlocked(id);
		} catch (final Throwable e) {
			fail("reading an achievement", e);
			return false;
		}
	}

	@Override
	public boolean overlayActive() {
		return this.overlay;
	}

	@Override
	public Subscription onOverlay(final Consumer<Boolean> listener) {
		if (listener == null) {
			return () -> {
			};
		}
		this.listeners.add(listener);
		return () -> this.listeners.remove(listener);
	}

	/**
	 * One turn of the loop, on the thread of the loop: the writes are applied in the order they were made, the platform reads what it
	 * has to say, the listeners hear of a change of the overlay.
	 * @return whether the overlay is open after this turn
	 */
	public boolean pump() {
		closeBroken();
		final PlatformDriver now = this.driver;
		if (now != NullPlatform.INSTANCE && !this.closed) {
			try {
				String id = this.unlocks.poll();
				while (id != null) {
					now.unlockAchievement(id);
					id = this.unlocks.poll();
				}
				now.pump();
			} catch (final Throwable e) {
				fail("pumping", e);
			}
		}
		boolean open = false;
		try {
			open = this.driver.overlayActive();
		} catch (final Throwable e) {
			fail("reading the overlay", e);
		}
		if (open != this.overlay) {
			this.overlay = open;
			fire(open);
		}
		closeBroken();
		return this.overlay;
	}

	private void fire(final boolean open) {
		for (final Consumer<Boolean> listener : this.listeners) {
			try {
				listener.accept(open);
			} catch (final Exception e) {
				// any exception, a checked one thrown by a lambda included
				GuardedPlatform.LOGGER.error("A listener of the platform overlay failed", e);
			} catch (final Error e) {
				// An error of the machine (out of memory, a stack overflow, an internal error) says the process is no longer sound:
				// it is logged and rethrown, the loop is not the one to hide it. Any other error (an assertion, a class that does not
				// link) is a bug of that listener alone: contained, the others are still told and the game goes on.
				GuardedPlatform.LOGGER.error("A listener of the platform overlay failed with an error", e);
				if (e instanceof VirtualMachineError) {
					throw e;
				}
			}
		}
	}

	/**
	 * The end, on the thread of the loop: the writes still queued are applied, the platform is closed, the null one takes over
	 * and the listeners are told the overlay closed, then dropped.
	 */
	public void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		final PlatformDriver now = this.driver;
		if (now != NullPlatform.INSTANCE) {
			try {
				String id = this.unlocks.poll();
				while (id != null) {
					now.unlockAchievement(id);
					id = this.unlocks.poll();
				}
			} catch (final Throwable e) {
				fail("applying the last achievements", e);
			}
			final PlatformDriver last = this.driver;
			if (last != NullPlatform.INSTANCE) {
				synchronized (this) {
					this.driver = NullPlatform.INSTANCE;
				}
				try {
					last.close();
				} catch (final Throwable e) {
					GuardedPlatform.LOGGER.warn("Platform: {} failed while closing ({}), ignored", last.name(), GuardedPlatform.reason(e));
				}
			}
		}
		closeBroken();
		this.unlocks.clear();
		if (this.overlay) {
			this.overlay = false;
			fire(false);
		}
		this.listeners.clear();
	}
}
