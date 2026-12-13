package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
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
 * What the context says of the full screen is what the window reported: a request the window refused leaves it off, a change
 * made by the window manager is followed (the state is no longer recorded at the request).
 */
@Timeout(30)
class WindowFullScreenTest {

	/** The headless window, which may refuse full screen, and keeps the listener so that the test can play the window manager. */
	private static final class FullScreenWindow implements WindowBackend {
		private final HeadlessWindow headless = new HeadlessWindow();
		WindowListener listener;

		@Override
		public String name() {
			return "full-screen-window";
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

		/** What the window system does with a request: true gives it (and reports it), false refuses without a word. */
		boolean accepts = true;

		@Override
		public void setFullScreen(final boolean status) {
			if (this.accepts) {
				this.headless.setFullScreen(status);
			}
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

	/** The state the application read after each of its requests, one frame later. */
	private static final class Asker extends GaleApplication {
		final List<String> seen = new ArrayList<>();
		private final FullScreenWindow window;
		private int frame = 0;

		Asker(final FullScreenWindow window) {
			this.window = window;
			setSize(new Vector2f(16, 16));
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.frame++;
			this.seen.add(this.frame + ":" + context.getFullScreen());
			switch (this.frame) {
				case 1 -> {
					// accepted: the window reports it
					context.setFullScreen(true);
					markDrawingIsNeeded();
				}
				case 2 -> {
					// the window manager takes it back by itself
					this.window.listener.fullScreenChanged(false);
					markDrawingIsNeeded();
				}
				case 3 -> {
					// refused: nothing is reported, the state stays what it was
					this.window.accepts = false;
					context.setFullScreen(true);
					markDrawingIsNeeded();
				}
				case 4 -> {
					this.window.accepts = true;
					context.setFullScreen(true);
					markDrawingIsNeeded();
				}
				case 5 -> {
					context.setFullScreen(false);
					markDrawingIsNeeded();
				}
				default -> context.stop(0);
			}
		}
	}

	@Test
	void theStateIsWhatTheWindowReported() {
		final FullScreenWindow window = new FullScreenWindow();
		final Asker application = new Asker(window);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("1:false", "2:true", "3:false", "4:false", "5:true", "6:false"), application.seen);
	}
}
