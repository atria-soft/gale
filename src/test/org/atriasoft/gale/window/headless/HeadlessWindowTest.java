package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.window.WindowConfig;
import org.junit.jupiter.api.Test;

/**
 * The loop of the headless window, on the null backend, with a context made by hand: the device exists from the first event
 * on, the size asked reaches the application, a failing frame ends the application with -1 and still closes it.
 */
class HeadlessWindowTest {

	/** Draws {@code frames} frames, the last one throwing when {@code failLast}. */
	private static final class CountingApplication extends GaleApplication {
		private final int frames;
		private final boolean failLast;
		private final List<String> events = new ArrayList<>();
		private int drawn = 0;
		/** The last size given to onResize (gale gives it more than once at the start). */
		private Vector2f resized = Vector2f.ZERO;

		CountingApplication(final int frames, final boolean failLast) {
			this.frames = frames;
			this.failLast = failLast;
			setSize(new Vector2f(64, 32));
		}

		@Override
		public void onCreate(final GaleContext context) {
			this.events.add("onCreate device=" + (context.getRenderDevice() instanceof NullDevice));
		}

		@Override
		public void onResize(final Vector2f size) {
			this.resized = size;
			super.onResize(size);
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.drawn++;
			this.events.add("onDraw " + this.drawn);
			if (this.drawn == this.frames) {
				if (this.failLast) {
					throw new IllegalStateException("the last frame fails");
				}
				context.stop(7);
				return;
			}
			markDrawingIsNeeded();
		}

		@Override
		public void onDestroy(final GaleContext context) {
			this.events.add("onDestroy");
		}
	}

	private static int run(final CountingApplication application) {
		return assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()).run());
	}

	@Test
	void theApplicationRunsUntilItStopsAndGetsItsSize() {
		final CountingApplication application = new CountingApplication(2, false);
		assertEquals(7, HeadlessWindowTest.run(application), "the exit code given to stop");
		assertEquals(List.of("onCreate device=true", "onDraw 1", "onDraw 2", "onDestroy"), application.events);
		assertEquals(new Vector2f(64, 32), application.resized, "the size asked reaches the application");
		final WindowContext context = assertInstanceOf(WindowContext.class, GaleContext.getContext());
		assertNull(context.getRenderDevice(), "the device is detached at the end");
		assertEquals(new Vector2f(64, 32), context.getSize());
	}

	@Test
	void aFailingFrameEndsTheApplicationAndClosesIt() {
		final CountingApplication application = new CountingApplication(1, true);
		assertEquals(-1, HeadlessWindowTest.run(application));
		assertEquals(List.of("onCreate device=true", "onDraw 1", "onDestroy"), application.events);
	}

	@Test
	void aGraphicApiIsRefused() {
		final HeadlessWindow window = new HeadlessWindow();
		assertThrows(IllegalArgumentException.class,
				() -> window.open(new WindowConfig("t", new Vector2f(10, 10), null, -1), RenderApi.OPENGL, null));
	}
}
