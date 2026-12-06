package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * An action posted to the GUI queue from another thread wakes the loop of a window that sleeps outside of the queue (lot S1.3,
 * {@code WindowBackend.wakeUp}); the posts of the loop's own thread do not, nor do the posts of a window that does not ask.
 */
@Timeout(30)
@ExtendWith(FacadeModeGuard.class)
class WindowWakeUpTest {

	/** The headless window, which counts the wake-ups. */
	private static final class WakeWindow implements WindowBackend {
		private final HeadlessWindow headless = new HeadlessWindow();
		private final AtomicInteger wakeUps = new AtomicInteger();

		@Override
		public String name() {
			return "wake-window";
		}

		@Override
		public void open(final WindowConfig config, final RenderApi api, final WindowListener listener) {
			this.headless.open(config, api, listener);
		}

		@Override
		public RenderSurface surface() {
			return this.headless.surface();
		}

		@Override
		public int run(final FrameDriver driver) {
			return this.headless.run(driver);
		}

		@Override
		public void wakeUp() {
			this.wakeUps.incrementAndGet();
		}

		@Override
		public void setTitle(final String title) {
			this.headless.setTitle(title);
		}

		@Override
		public void setSize(final Vector2f size) {
			this.headless.setSize(size);
		}

		@Override
		public void setPosition(final Vector2f position) {
			this.headless.setPosition(position);
		}

		@Override
		public void setMonitor(final int index) {
			this.headless.setMonitor(index);
		}

		@Override
		public void setFullScreen(final boolean status) {
			this.headless.setFullScreen(status);
		}

		@Override
		public void grabPointer(final boolean status) {
			this.headless.grabPointer(status);
		}

		@Override
		public boolean isPointerGrabbed() {
			return this.headless.isPointerGrabbed();
		}

		@Override
		public List<MonitorInfo> monitors() {
			return this.headless.monitors();
		}

		@Override
		public void close() {
			this.headless.close();
		}
	}

	/** At its first frame: posts from its own thread, then from another thread, then from its own thread; ends at its second. */
	private static final class PostingApplication extends GaleApplication {
		private int frame = 0;
		int afterOwn = -1;
		int afterOther = -1;
		int afterRedraw = -1;
		int afterOwnAgain = -1;
		private final WakeWindow window;

		PostingApplication(final WakeWindow window) {
			this.window = window;
			setSize(new Vector2f(16, 16));
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.frame++;
			if (this.frame == 1) {
				context.setTitle("own thread");
				this.afterOwn = this.window.wakeUps.get();
				final Thread other = new Thread(() -> context.setTitle("other thread"));
				other.start();
				try {
					other.join();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				this.afterOther = this.window.wakeUps.get();
				final Thread redrawer = new Thread(() -> context.requestUpdateSize());
				redrawer.start();
				try {
					redrawer.join();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				this.afterRedraw = this.window.wakeUps.get();
				context.setTitle("own thread again");
				this.afterOwnAgain = this.window.wakeUps.get();
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}
	}

	@Test
	void anActionPostedFromAnotherThreadWakesTheWindowTheLoopsOwnDoesNot() {
		final WakeWindow window = new WakeWindow();
		final PostingApplication application = new PostingApplication(window);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(0, application.afterOwn, "the loop's own post is served at its next turn");
		assertEquals(1, application.afterOther, "another thread: one wake-up");
		assertEquals(2, application.afterRedraw, "a unique action (a redraw) posted from another thread: one more");
		assertEquals(2, application.afterOwnAgain, "the loop's own post again: none");
	}

	@Test
	void theStopOfAnotherThreadWakesTheWindow() throws InterruptedException {
		final WakeWindow window = new WakeWindow();
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				final Thread other = new Thread(() -> context.stop(0));
				other.start();
				try {
					other.join();
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		};
		application.setSize(new Vector2f(16, 16));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(1, window.wakeUps.get());
	}

	/**
	 * The GUI thread only tries the lock of the events: an action posted while the periodic thread holds it (from {@code onPeriod}) woke
	 * the loop, which found the lock busy and slept again with the action queued. The periodic call wakes it once more when it let go.
	 */
	@Test
	void anActionLeftQueuedWhileThePeriodicCallHeldTheLockWakesTheLoopAgainWhenItLetsGo() throws InterruptedException {
		final WakeWindow window = new WakeWindow();
		final AtomicInteger posts = new AtomicInteger();
		final WindowContext[] holder = new WindowContext[1];
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				context.stop(0);
			}

			@Override
			public void onPeriod(final Clock clock, final long time) {
				if (posts.get() > 0) {
					holder[0].setTitle("posted by onPeriod " + posts.getAndDecrement());
				}
			}
		};
		application.setSize(new Vector2f(16, 16));
		final WindowContext context = new WindowContext(application, new String[0], new NullBackendProvider(), window);
		holder[0] = context;
		final Thread loop = new Thread(context::run, "test-loop");
		loop.start();
		loop.join();
		context.processEventsGui();
		final int base = window.wakeUps.get();

		context.processPeriodicAsync(Clock.systemUTC(), 0L);
		assertEquals(base, window.wakeUps.get(), "a periodic call that posts nothing wakes nothing");

		posts.set(1);
		context.processPeriodicAsync(Clock.systemUTC(), 0L);
		assertEquals(base + 2, window.wakeUps.get(), "one wake-up for the post, which the loop may find the lock busy for, one when the lock is free");
	}
}
