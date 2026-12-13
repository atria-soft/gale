package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.platform.Platform;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The focus of the window reaches the application: one call per change, on the loop, before the frame, never for a change that
 * is none; a subscription that was closed hears nothing; a listener that throws does not stop the others
 * (doc/PLATFORM_S2.md section 1.4, the pause when the focus is lost).
 */
@Timeout(30)
class WindowFocusTest {

	/** The headless window, which keeps the listener the context gave it so that the test can play the window system. */
	private static final class FocusWindow implements WindowBackend {
		private final HeadlessWindow headless = new HeadlessWindow();
		WindowListener listener;

		@Override
		public String name() {
			return "focus-window";
		}

		@Override
		public void open(final WindowConfig config, final RenderApi api, final WindowListener windowListener) {
			this.listener = windowListener;
			this.headless.open(config, api, windowListener);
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

	/** What the application saw of the focus, frame by frame. */
	private static final class Watcher extends GaleApplication {
		final List<String> seen = new ArrayList<>();
		final List<Boolean> heard = new ArrayList<>();
		private final FocusWindow window;
		private int frame = 0;
		private Platform.Subscription closedLater;

		Watcher(final FocusWindow window) {
			this.window = window;
			setSize(new Vector2f(16, 16));
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.frame++;
			this.seen.add(this.frame + ":" + context.hasFocus() + ":" + this.heard);
			switch (this.frame) {
				case 1 -> {
					context.onFocusChange(this.heard::add);
					context.onFocusChange(focused -> {
						throw new IllegalStateException("a listener that fails");
					});
					this.closedLater = context.onFocusChange(focused -> this.heard.add(null));
					this.closedLater.close();
					// a focus that is already there is no change; then a loss, a loss again, a gain
					this.window.listener.focusChanged(true);
					this.window.listener.focusChanged(false);
					this.window.listener.focusChanged(false);
					markDrawingIsNeeded();
				}
				case 2 -> {
					this.window.listener.focusChanged(true);
					markDrawingIsNeeded();
				}
				default -> context.stop(0);
			}
		}
	}

	@Test
	void theApplicationHearsEachChangeOnceOnTheLoopBeforeTheNextFrame() {
		final FocusWindow window = new FocusWindow();
		final Watcher application = new Watcher(window);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("1:true:[]", "2:false:[false]", "3:true:[false, true]"), application.seen);
	}

	@Test
	void aSubscriptionNeverGivenAListenerIsHarmless() {
		final FocusWindow window = new FocusWindow();
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				final Platform.Subscription none = context.onFocusChange(null);
				none.close();
				assertTrue(context.hasFocus(), "a window that reported nothing has the focus");
				context.stop(0);
			}
		};
		application.setSize(new Vector2f(16, 16));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertFalse(window.listener == null);
	}
}
