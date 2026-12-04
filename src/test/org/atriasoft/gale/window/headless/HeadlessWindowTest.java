package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.VsyncSetting;
import org.atriasoft.gale.window.VulkanSurface;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The loop of the headless window, on the null backend, with a context made by hand: the device exists from the first event
 * on, the size asked reaches the application, a failing frame ends the application with -1 and still closes it.
 */
@Timeout(30)
@ExtendWith(FacadeModeGuard.class)
class HeadlessWindowTest {

	/** Draws {@code frames} frames, the last one throwing when {@code failLast}. */
	private static final class CountingApplication extends GaleApplication {
		private final int frames;
		private final boolean failLast;
		private final List<String> events = new ArrayList<>();
		private int drawn = 0;
		/** Whether the facade was told of the render thread while the application was closed. */
		private boolean facadeHadContext = false;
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
			this.facadeHadContext = OpenGL.hasContext();
		}
	}

	private static int run(final CountingApplication application) {
		return HeadlessWindowTest.run(application, new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow()));
	}

	private static int run(final CountingApplication application, final WindowContext context) {
		// on the calling thread: the thread name and the static context are given back to it
		return context.run();
	}

	@Test
	void theApplicationRunsUntilItStopsAndGetsItsSize() {
		final CountingApplication application = new CountingApplication(2, false);
		final String callerName = "headless-test-caller";
		Thread.currentThread().setName(callerName);
		final WindowContext context = new WindowContext(application, new String[0], new NullBackendProvider(), new HeadlessWindow());
		assertEquals("galeThread", Thread.currentThread().getName(), "named while the context lives");
		assertEquals(7, HeadlessWindowTest.run(application, context), "the exit code given to stop");
		assertTrue(application.facadeHadContext, "under the null backend gale tells the facade of the render thread as under OpenGL (R2.8)");
		assertEquals(callerName, Thread.currentThread().getName(), "the caller thread gets its name back");
		assertNull(GaleContext.getContext(), "the static context is cleared when the headless loop is over");
		assertEquals(List.of("onCreate device=true", "onDraw 1", "onDraw 2", "onDestroy"), application.events);
		assertEquals(new Vector2f(64, 32), application.resized, "the size asked reaches the application");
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
	void aFailingClosingIsReportedToTheDriverInsteadOfEscaping() {
		final List<String> calls = new ArrayList<>();
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final FrameDriver driver = (FrameDriver) Proxy.newProxyInstance(FrameDriver.class.getClassLoader(), new Class<?>[] { FrameDriver.class },
				(proxy, method, args) -> {
					calls.add(method.getName());
					switch (method.getName()) {
					case "isStopRequested":
						return Boolean.TRUE;
					case "shutdown":
						throw new IllegalStateException("closing fails");
					case "frameFailed":
						failure.set((Throwable) args[0]);
						return null;
					case "finish":
						return -1;
					case "drawFrame", "canDraw":
						return Boolean.FALSE;
					case "frameTimeMs":
						return 1L;
					default:
						return null;
					}
				});
		final HeadlessWindow window = new HeadlessWindow();
		window.open(new WindowConfig("t", new Vector2f(10, 10), null, -1), RenderApi.NONE, (WindowListener) Proxy.newProxyInstance(
				WindowListener.class.getClassLoader(), new Class<?>[] { WindowListener.class }, (proxy, method, args) -> null));
		assertEquals(-1, window.run(driver));
		assertEquals("closing fails", failure.get().getMessage());
		assertEquals(List.of("surfaceCreated", "isStopRequested", "shutdown", "frameFailed", "finish"), calls);
	}

	/** Asks the vertical sync before it runs, then the other way at its first frame; reads the window at each frame. */
	private static final class VsyncApplication extends GaleApplication {
		private final HeadlessWindow window;
		private final List<Boolean> seen = new ArrayList<>();

		VsyncApplication(final HeadlessWindow window) {
			this.window = window;
			setSize(new Vector2f(16, 16));
			setVsync(true);
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.seen.add(this.window.isVsync());
			if (this.seen.size() == 1) {
				setVsync(false);
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}
	}

	@Test
	void theVsyncAskedReachesTheWindowAtItsOpeningThenWhileItRuns() {
		final HeadlessWindow window = new HeadlessWindow();
		final VsyncApplication application = new VsyncApplication(window);
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of(true, false), application.seen);
		assertFalse(application.isVsync());
	}

	@Test
	void thePropertyForcesTheVsyncWhateverTheApplicationAsks() {
		final String before = System.getProperty(VsyncSetting.PROPERTY);
		System.setProperty(VsyncSetting.PROPERTY, "false");
		try {
			final HeadlessWindow window = new HeadlessWindow();
			final VsyncApplication application = new VsyncApplication(window);
			assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
			assertEquals(List.of(false, false), application.seen);
		} finally {
			if (before == null) {
				System.clearProperty(VsyncSetting.PROPERTY);
			} else {
				System.setProperty(VsyncSetting.PROPERTY, before);
			}
		}
	}

	@Test
	void openGlIsRefused() {
		final HeadlessWindow window = new HeadlessWindow();
		assertThrows(IllegalArgumentException.class,
				() -> window.open(new WindowConfig("t", new Vector2f(10, 10), null, -1), RenderApi.OPENGL, null));
	}

	@Test
	void vulkanIsShownOffScreenThroughASurfaceThatPresentsNothing() {
		final HeadlessWindow window = new HeadlessWindow();
		window.open(new WindowConfig("t", new Vector2f(30, 20), null, -1), RenderApi.VULKAN, (WindowListener) Proxy.newProxyInstance(
				WindowListener.class.getClassLoader(), new Class<?>[] { WindowListener.class }, (proxy, method, args) -> null));
		final RenderSurface surface = window.surface();
		assertTrue(surface instanceof VulkanSurface, "a Vulkan surface: " + surface);
		final VulkanSurface vulkan = (VulkanSurface) surface;
		assertEquals(RenderApi.VULKAN, vulkan.api());
		assertTrue(vulkan.instanceExtensions().isEmpty(), "no instance extension: nothing is presented");
		assertEquals(0L, vulkan.createSurface(MemorySegment.NULL), "no VkSurfaceKHR: the device draws off screen");
		assertEquals(new Vector2i(30, 20), vulkan.pixelSize());
		window.setSize(new Vector2f(64, 48));
		assertEquals(new Vector2i(64, 48), vulkan.pixelSize(), "the size follows the window");
		final HeadlessWindow none = new HeadlessWindow();
		none.open(new WindowConfig("t", new Vector2f(10, 10), null, -1), RenderApi.NONE, (WindowListener) Proxy.newProxyInstance(
				WindowListener.class.getClassLoader(), new Class<?>[] { WindowListener.class }, (proxy, method, args) -> null));
		assertEquals(RenderApi.NONE, none.surface().api());
		assertTrue(new HeadlessWindowProvider().supports(RenderApi.VULKAN) && !new HeadlessWindowProvider().defaultFor(RenderApi.VULKAN),
				"Vulkan on request only");
		assertTrue(new HeadlessWindowProvider().defaultFor(RenderApi.NONE));
	}
}
