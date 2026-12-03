package org.atriasoft.gale.test.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.headless.HeadlessWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * An application built on the facade runs without a screen (RENDER_API.md R2.8): under {@code -Dgale.backend=null} the facade
 * calls nothing, its resources (program, vertex array object, textures, vertex array) live on the null device or hold nothing,
 * and the draws do nothing. Under a backend whose API is Vulkan (a test backend over the null device: none exists yet) gale runs
 * without calling the facade, and an application that calls it gets a clear exception.
 */
@ExtendWith(FacadeModeGuard.class)
class HeadlessFacadeTest {
	private static final int FRAMES = 4;

	@Test
	void anApplicationOnTheFacadeRunsOnTheNullBackendInAHeadlessWindow() {
		final FacadeApplication application = new FacadeApplication(HeadlessFacadeTest.FRAMES);
		final AtomicReference<GaleContext> context = new AtomicReference<>();
		final String backend = System.getProperty(Backends.BACKEND_PROPERTY);
		final String window = System.getProperty(Backends.WINDOW_PROPERTY);
		final int code;
		try {
			System.setProperty(Backends.BACKEND_PROPERTY, "null");
			System.clearProperty(Backends.WINDOW_PROPERTY);
			code = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
				// as Gale.run, keeping the context: it is cleared from GaleContext once the loop is over
				Gale.init();
				final WindowContext made = WindowContext.create(application, new String[0]);
				context.set(made);
				return made.run();
			});
		} finally {
			HeadlessFacadeTest.restore(Backends.BACKEND_PROPERTY, backend);
			HeadlessFacadeTest.restore(Backends.WINDOW_PROPERTY, window);
		}
		assertNull(application.failure(), () -> "the application failed: " + application.failure());
		assertEquals(0, code, "exit code of the run");
		assertEquals("headless", ((WindowContext) context.get()).getWindow().name());
		assertEquals(List.of("onCreate", "onDestroy"), application.lifecycle());
		assertEquals(HeadlessFacadeTest.FRAMES, application.framesDrawn());
		assertEquals(RenderApi.NONE, application.apiSeen(), "the facade follows the null backend while it runs");
		assertEquals(RenderApi.OPENGL, FacadeMode.api(), "and the API it followed before once the loop is over");
		assertTrue(application.contextSeen(), "gale marks the render thread as under OpenGL");
		assertEquals(FacadeApplication.SIZE, application.viewportSeen(), "the facade tracks what it is told");
		assertTrue(application.programSeen() >= 0, "the program in use is tracked");
		assertTrue(application.framebufferComplete(), "a framebuffer of the facade is complete");
		// the textures (2D, cube map) and the buffers of the vertex array object are objects of the null device
		assertTrue(application.liveObjectsSeen() >= 5, "objects of the device during the frames: " + application.liveObjectsSeen());
		assertNull(context.get().getRenderDevice(), "the device is detached at the end");
	}

	@Test
	void underVulkanGaleRunsWithoutTheFacadeAndTheApplicationThatCallsItGetsAClearError() {
		final AtomicReference<IllegalStateException> drawRefused = new AtomicReference<>();
		final AtomicReference<IllegalStateException> resourceRefused = new AtomicReference<>();
		final AtomicReference<RenderApi> apiSeen = new AtomicReference<>();
		final int[] drawn = { 0 };
		final GaleApplication application = new GaleApplication() {
			@Override
			public void onDraw(final GaleContext context) {
				drawn[0]++;
				apiSeen.set(FacadeMode.api());
				if (drawn[0] == 1) {
					try {
						OpenGL.clearColor(Color.BLACK);
					} catch (final IllegalStateException ex) {
						drawRefused.set(ex);
					}
					try {
						ResourceProgram.create(new Uri("DATA", "apicheck/color.vert", "gale"), new Uri("DATA", "apicheck/color.frag", "gale"));
					} catch (final IllegalStateException ex) {
						resourceRefused.set(ex);
					}
				}
				if (drawn[0] == HeadlessFacadeTest.FRAMES) {
					context.stop(0);
					return;
				}
				markDrawingIsNeeded();
			}
		};
		application.setSize(new Vector2f(32, 32));
		Gale.init();
		final int code = assertTimeoutPreemptively(Duration.ofSeconds(60),
				() -> new WindowContext(application, new String[0], new VulkanOverNull(), new SurfaceLessWindow()).run());
		assertEquals(0, code, "gale itself makes no facade call under Vulkan");
		assertEquals(HeadlessFacadeTest.FRAMES, drawn[0]);
		assertEquals(RenderApi.VULKAN, apiSeen.get());
		assertEquals(RenderApi.OPENGL, FacadeMode.api(), "given back once the loop is over");
		assertTrue(drawRefused.get() != null && drawRefused.get().getMessage().startsWith("OpenGL facade used under backend vulkan (OpenGL.clearColor)"),
				() -> "the facade throws under Vulkan: " + drawRefused.get());
		assertTrue(resourceRefused.get() != null && resourceRefused.get().getMessage().startsWith("OpenGL facade used under backend vulkan"),
				() -> "a resource of the facade throws under Vulkan: " + resourceRefused.get());
	}

	@Test
	void theFacadeFollowsItsPreviousApiAgainWhenTheWindowFailsToOpenOrToRun() {
		final String name = Thread.currentThread().getName();
		final GaleContext before = GaleContext.getContext();
		try {
			Gale.init();
			final IllegalStateException openFailure = new IllegalStateException("no window");
			assertThrows(IllegalStateException.class,
					() -> new WindowContext(new GaleApplication() {
					}, new String[0], new VulkanOverNull(), new SurfaceLessWindow(openFailure, null)));
			assertEquals(RenderApi.OPENGL, FacadeMode.api(), "a window that fails to open");
			final IllegalStateException runFailure = new IllegalStateException("loop failed");
			final WindowContext context = new WindowContext(new GaleApplication() {
			}, new String[0], new VulkanOverNull(), new SurfaceLessWindow(null, runFailure));
			assertEquals(RenderApi.VULKAN, FacadeMode.api(), "the window is open");
			assertThrows(IllegalStateException.class, context::run);
			assertEquals(RenderApi.OPENGL, FacadeMode.api(), "a loop that fails");
		} finally {
			Thread.currentThread().setName(name);
			GaleContext.setContext(before);
		}
	}

	/** A backend that says Vulkan, over the null device: the rule depends on the API of the backend, not on its device. */
	private static final class VulkanOverNull implements RenderBackendProvider {
		@Override
		public String name() {
			return "vulkan-over-null";
		}

		@Override
		public int priority() {
			return 0;
		}

		@Override
		public RenderApi api() {
			return RenderApi.VULKAN;
		}

		@Override
		public RenderDevice create(final WindowBackend window) {
			return new NullDevice();
		}
	}

	/** The headless window for any API: it opens no surface, so it can stand for a Vulkan window in a test. */
	private static final class SurfaceLessWindow implements WindowBackend {
		private final HeadlessWindow headless = new HeadlessWindow();
		private final RuntimeException openFailure;
		private final RuntimeException runFailure;

		SurfaceLessWindow() {
			this(null, null);
		}

		/**
		 * @param openFailure thrown by {@code open}, null for none
		 * @param runFailure thrown by {@code run}, null for none
		 */
		SurfaceLessWindow(final RuntimeException openFailure, final RuntimeException runFailure) {
			this.openFailure = openFailure;
			this.runFailure = runFailure;
		}

		@Override
		public String name() {
			return "surface-less";
		}

		@Override
		public void open(final WindowConfig config, final RenderApi api, final WindowListener listener) {
			if (this.openFailure != null) {
				throw this.openFailure;
			}
			this.headless.open(config, RenderApi.NONE, listener);
		}

		@Override
		public RenderSurface surface() {
			return this.headless.surface();
		}

		@Override
		public int run(final FrameDriver driver) {
			if (this.runFailure != null) {
				throw this.runFailure;
			}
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

	private static void restore(final String key, final String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}
}
