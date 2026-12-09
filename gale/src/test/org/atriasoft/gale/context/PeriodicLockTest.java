package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.gale.GaleApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The periodic calls of the application run under the lock of the GUI thread: they change the widgets, the GUI
 * thread lays them out and draws them, the two must never overlap.
 */
class PeriodicLockTest {
	/** A context sets itself as the context of gale: the next test of the JVM must not find it (GaleApplicationBeforeRunTest),
	 * nor the thread named "galeThread": detachFromCaller clears the context and gives the thread its name back. */
	@AfterEach
	void forgetTheContext() {
		final GaleContext context = GaleContext.getContext();
		if (context != null) {
			context.detachFromCaller();
		}
	}

	/** Counts its periodic calls. */
	private static final class CountingApplication extends GaleApplication {
		private final AtomicInteger periods = new AtomicInteger();

		@Override
		public void onPeriod(final Clock clock, final long time) {
			this.periods.incrementAndGet();
		}
	}

	/** A context without window: its GUI actions run when {@link #handleEvents()} is called. */
	private static final class QueueContext extends GaleContext {
		QueueContext(final GaleApplication application) {
			super(application, new String[0]);
		}

		void handleEvents() {
			processEventsGui();
		}

		@Override
		public int run() {
			return 0;
		}
	}

	/** A GUI thread busy in one of its actions (a layout, a draw), until {@link #release()}. */
	private static final class BusyGui {
		private final CountDownLatch entered = new CountDownLatch(1);
		private final CountDownLatch released = new CountDownLatch(1);
		private final Thread thread;

		BusyGui(final QueueContext context) throws InterruptedException {
			context.postActionToGui(ignored -> {
				this.entered.countDown();
				try {
					this.released.await();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			});
			this.thread = new Thread(context::handleEvents, "test-gui");
			this.thread.start();
			assertTrue(this.entered.await(5, TimeUnit.SECONDS), "the GUI action runs");
		}

		void release() throws InterruptedException {
			this.released.countDown();
			this.thread.join(5000);
		}
	}

	@Test
	void thePeriodicCallWaitsForTheGuiThread() {
		assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
			final CountingApplication application = new CountingApplication();
			final QueueContext context = new QueueContext(application);
			final BusyGui gui = new BusyGui(context);
			final PeriodicThread periodic = new PeriodicThread(context);
			final Thread tick = new Thread(periodic::runPeriodic, "test-periodic");
			tick.start();
			// one tick sleeps 100 ms, then wants the lock the GUI thread holds
			tick.join(600);
			assertTrue(tick.isAlive(), "the tick waits for the GUI thread");
			assertEquals(0, application.periods.get(), "no periodic call while the GUI thread is busy");
			gui.release();
			tick.join(5000);
			assertFalse(tick.isAlive());
			assertEquals(1, application.periods.get(), "the periodic call runs once the GUI thread is done");
		});
	}

	@Test
	void stoppingThePeriodicThreadEndsItsWaitForTheGuiThread() {
		assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
			final CountingApplication application = new CountingApplication();
			final QueueContext context = new QueueContext(application);
			final BusyGui gui = new BusyGui(context);
			final PeriodicThread periodic = new PeriodicThread(context);
			periodic.threadStart();
			Thread.sleep(300);
			// the end of the application stops it while the GUI thread may hold the lock: no dead lock
			periodic.threadStop();
			assertEquals(0, application.periods.get());
			gui.release();
		});
	}
}
