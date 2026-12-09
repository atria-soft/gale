package org.atriasoft.gale.platform;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/**
 * A platform for the tests of gale and of the games (no provider declares it): it keeps the calls, and lets the test set the
 * user, the language, the device, and open or close the overlay, as a store would. Install it with {@link Platforms#install}.
 * <p>
 * The calls are kept as lines, in order: {@code unlock ID}, {@code pump}, {@code close}. The thread of the last pump is kept to check
 * that it is the loop's.
 */
public final class RecordingPlatform implements PlatformDriver {
	private final Object lock = new Object();
	private final List<String> calls = new ArrayList<>();
	private final Set<String> unlocked = new LinkedHashSet<>();
	private final List<Thread> unlockThreads = new ArrayList<>();
	private PlatformUser user = new PlatformUser("Recorded", Locale.ENGLISH);
	private FormFactor formFactor = FormFactor.DESKTOP;
	private volatile boolean overlay = false;
	private int pumps = 0;
	private boolean closed = false;
	private Thread pumpThread = null;
	private Thread closeThread = null;
	private RuntimeException failure = null;

	@Override
	public String name() {
		return "record";
	}

	/**
	 * Set what {@link #user()} says; call it before the platform is installed, it is read when it opens.
	 * @param value the user
	 */
	public void setUser(final PlatformUser value) {
		synchronized (this.lock) {
			this.user = value;
		}
	}

	/**
	 * Set what {@link #formFactor()} says; call it before the platform is installed.
	 * @param value the form factor
	 */
	public void setFormFactor(final FormFactor value) {
		synchronized (this.lock) {
			this.formFactor = value;
		}
	}

	/**
	 * Open or close the overlay: the platform tells it at its next pump.
	 * @param open true to open
	 */
	public void setOverlay(final boolean open) {
		this.overlay = open;
	}

	/**
	 * Make the next {@code unlockAchievement} and {@code pump} throw this, until {@code null}.
	 * @param error the exception to throw, null to stop
	 */
	public void failWith(final RuntimeException error) {
		synchronized (this.lock) {
			this.failure = error;
		}
	}

	@Override
	public PlatformUser user() {
		synchronized (this.lock) {
			return this.user;
		}
	}

	@Override
	public FormFactor formFactor() {
		synchronized (this.lock) {
			return this.formFactor;
		}
	}

	@Override
	public void unlockAchievement(final String id) {
		synchronized (this.lock) {
			this.calls.add("unlock " + id);
			this.unlockThreads.add(Thread.currentThread());
			if (this.failure != null) {
				throw this.failure;
			}
			this.unlocked.add(id);
		}
	}

	@Override
	public boolean isAchievementUnlocked(final String id) {
		synchronized (this.lock) {
			return this.unlocked.contains(id);
		}
	}

	@Override
	public boolean overlayActive() {
		return this.overlay;
	}

	@Override
	public Subscription onOverlay(final Consumer<Boolean> listener) {
		throw new UnsupportedOperationException("the guard holds the listeners");
	}

	@Override
	public void pump() {
		synchronized (this.lock) {
			this.calls.add("pump");
			this.pumps++;
			this.pumpThread = Thread.currentThread();
			if (this.failure != null) {
				throw this.failure;
			}
		}
	}

	@Override
	public void close() {
		synchronized (this.lock) {
			this.calls.add("close");
			this.closed = true;
			this.closeThread = Thread.currentThread();
		}
	}

	/** @return the calls so far, in order */
	public List<String> calls() {
		synchronized (this.lock) {
			return List.copyOf(this.calls);
		}
	}

	/** @return the identifiers unlocked so far, in order */
	public List<String> unlocked() {
		synchronized (this.lock) {
			return List.copyOf(this.unlocked);
		}
	}

	/** @return the number of pumps so far */
	public int pumps() {
		synchronized (this.lock) {
			return this.pumps;
		}
	}

	/** @return whether {@link #close()} was called */
	public boolean isClosed() {
		synchronized (this.lock) {
			return this.closed;
		}
	}

	/** @return the thread of the last pump, null before */
	public Thread pumpThread() {
		synchronized (this.lock) {
			return this.pumpThread;
		}
	}

	/** @return the thread that closed it, null before */
	public Thread closeThread() {
		synchronized (this.lock) {
			return this.closeThread;
		}
	}

	/** @return the threads that applied each unlock, in order */
	public List<Thread> unlockThreads() {
		synchronized (this.lock) {
			return List.copyOf(this.unlockThreads);
		}
	}
}
