package org.atriasoft.gale.render.gl;

import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.gl.ffi.GlProcAddress;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.GlContextSurface;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.sdl.SdlWindow;

/**
 * Not a unit test: the SDL3 window with its OpenGL context for the checks that make a {@link GlDevice} themselves (lot S5.2,
 * doc/SDL_S5.md), in place of the frame and canvas they used before. The window opens (the video driver is the one of SDL, the script
 * gives {@code x11} on its own Xvfb), the functions of its context are loaded as the backend loads them, the work runs on the
 * thread of the loop with the context current, then the window closes. The device the work makes must be closed by the work.
 */
public final class SdlGlHarness {
	/** The loader of the functions of the context of the window that runs, for the work to make its devices with. */
	private static volatile GlProcAddress loader;

	private SdlGlHarness() {
	}

	/**
	 * The loader of the functions of the window's context, valid inside the work given to {@link #run}.
	 * @return the loader
	 */
	public static GlProcAddress loader() {
		final GlProcAddress current = SdlGlHarness.loader;
		if (current == null) {
			throw new IllegalStateException("no window runs: the loader is valid inside the work given to SdlGlHarness.run");
		}
		return current;
	}

	/** The loop of the window drives nothing: the work runs at the creation of the surface, then the loop ends. */
	private static final class OneShot implements FrameDriver {
		private final Runnable work;
		private volatile boolean stop;
		private final AtomicReference<Throwable> failure = new AtomicReference<>();

		OneShot(final Runnable work) {
			this.work = work;
		}

		@Override
		public void surfaceCreated() {
			try {
				this.work.run();
			} catch (final Throwable t) {
				this.failure.compareAndSet(null, t);
			}
			this.stop = true;
		}

		@Override
		public boolean canDraw() {
			return false;
		}

		@Override
		public boolean drawFrame() {
			return false;
		}

		@Override
		public void processEvents() {
		}

		@Override
		public void waitForEvents(final long timeoutMs) {
		}

		@Override
		public long frameTimeMs() {
			return 16;
		}

		@Override
		public boolean isStopRequested() {
			return this.stop;
		}

		@Override
		public void frameFailed(final Throwable error) {
			this.failure.compareAndSet(null, error);
			this.stop = true;
		}

		@Override
		public void shutdown(final RenderSurface surface) {
		}

		@Override
		public int finish() {
			final Throwable error = this.failure.get();
			if (error != null) {
				error.printStackTrace(System.out);
				return -1;
			}
			return 0;
		}
	}

	/** The events of the window mean nothing to a check. */
	private static final class Deaf implements WindowListener {
		@Override
		public void placed(final Vector2f position, final int monitorIndex) {
		}

		@Override
		public void resized(final Vector2f size) {
		}

		@Override
		public void moved(final Vector2f position) {
		}

		@Override
		public void monitorChanged(final int monitorIndex) {
		}

		@Override
		public void closeRequested() {
		}

		@Override
		public void pointer(final KeySpecial special, final KeyType type, final KeyStatus status, final int pointerId, final Vector2f position) {
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character) {
		}

		@Override
		public void drag(final DragStatus status, final Vector2f position, final DropData data) {
		}
	}

	/**
	 * Open an SDL window of an OpenGL context, run the work on it, close it. Gives up after a watchdog delay (the process is halted with
	 * 1 then: a check that blocks must not hold the script).
	 * @param title the title of the window
	 * @param width the width of the window, in pixels
	 * @param height the height of the window, in pixels
	 * @param watchdogMs after this delay the process is halted with exit status 1 and a FAIL line
	 * @param work what to run, context current; a failure it throws is printed and makes the exit code -1
	 * @return 0 when the work went through, -1 when it threw
	 */
	public static int run(final String title, final int width, final int height, final long watchdogMs, final Runnable work) {
		final Thread watchdog = new Thread(() -> {
			try {
				Thread.sleep(watchdogMs);
			} catch (final InterruptedException ex) {
				return;
			}
			System.out.println("FAIL timeout");
			System.out.flush();
			Runtime.getRuntime().halt(1);
		}, "sdl-gl-harness-watchdog");
		watchdog.setDaemon(true);
		watchdog.start();
		final SdlWindow window = new SdlWindow();
		window.open(new WindowConfig(title, new Vector2f(width, height), null, -1), RenderApi.OPENGL, new Deaf());
		final OneShot driver = new OneShot(() -> {
			GlContextLoader.load((GlContextSurface) window.surface());
			SdlGlHarness.loader = GlDevice.loaderOf((GlContextSurface) window.surface());
			try {
				work.run();
			} finally {
				SdlGlHarness.loader = null;
			}
		});
		final int code = window.run(driver);
		watchdog.interrupt();
		return code;
	}
}
