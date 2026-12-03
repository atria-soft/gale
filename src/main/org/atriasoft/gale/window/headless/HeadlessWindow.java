package org.atriasoft.gale.window.headless;

import java.util.List;
import java.util.Objects;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;

/**
 * A window without a screen ({@code -Dgale.window=headless}, the default of the null backend; RENDER_API.md section 6): no
 * window, no input, its surface has no graphic API. Its loop runs on the thread that calls {@link #run} (the GUI thread and
 * the render thread of the application): the device is made first, then the events and a frame when the application asks
 * one, until it stops itself; then the application is closed and {@link #run} returns its exit code, without ending the
 * process. With the null backend an application runs in {@code mvn test}.
 */
public final class HeadlessWindow implements WindowBackend {
	/** The surface: nothing to draw into, nothing to make current. */
	private static final RenderSurface SURFACE = new RenderSurface() {
		@Override
		public RenderApi api() {
			return RenderApi.NONE;
		}

		@Override
		public boolean isValid() {
			return true;
		}

		@Override
		public void runWithContext(final Runnable work) {
			work.run();
		}
	};

	private WindowListener listener;
	private String title = "";
	private Vector2f size = Vector2f.ZERO;
	private boolean pointerGrabbed = false;
	private boolean fullScreen = false;

	@Override
	public String name() {
		return HeadlessWindowProvider.NAME;
	}

	/**
	 * Open the window: its size is reported at once (the application gets it with its first events).
	 * @throws IllegalArgumentException for a graphic API: a headless window shows none
	 */
	@Override
	public void open(final WindowConfig config, final RenderApi api, final WindowListener windowListener) {
		if (api != RenderApi.NONE) {
			throw new IllegalArgumentException("the headless window has no surface for the render API " + api);
		}
		if (this.listener != null) {
			throw new IllegalStateException("the headless window is open already");
		}
		this.listener = Objects.requireNonNull(windowListener, "listener");
		this.title = config.title();
		this.listener.placed(Vector2f.ZERO, -1);
		setSize(config.size());
	}

	@Override
	public RenderSurface surface() {
		return this.listener == null ? null : HeadlessWindow.SURFACE;
	}

	/**
	 * Run the application on the calling thread until it stops: the device first, then per loop the events, a frame (when
	 * the application needs a redraw), the events again; a loop that drew nothing waits for an event at most one frame time.
	 * A frame that fails, or a closing that fails, ends the application (exit code -1, the error goes to the default uncaught
	 * exception handler); the loop is left at once and the actions still queued are dropped.
	 * @return the exit code of the application
	 */
	@Override
	public int run(final FrameDriver driver) {
		if (this.listener == null) {
			throw new IllegalStateException("the headless window is not open");
		}
		try {
			driver.surfaceCreated();
			while (!driver.isStopRequested()) {
				driver.processEvents();
				final boolean drawn = driver.drawFrame();
				driver.processEvents();
				if (!drawn && !driver.isStopRequested()) {
					driver.waitForEvents(driver.frameTimeMs());
				}
			}
		} catch (final Throwable ex) {
			driver.frameFailed(ex);
		}
		try {
			driver.shutdown(HeadlessWindow.SURFACE);
		} catch (final Throwable ex) {
			// As the AWT window: the failure of the closing ends the application with -1, it does not escape from run.
			driver.frameFailed(ex);
		} finally {
			close();
		}
		return driver.finish();
	}

	/**
	 * The title last set.
	 * @return the title
	 */
	public String getTitle() {
		return this.title;
	}

	/**
	 * The size last set.
	 * @return the size, in pixels
	 */
	public Vector2f getSize() {
		return this.size;
	}

	/**
	 * Whether full screen was asked.
	 * @return true when asked
	 */
	public boolean isFullScreen() {
		return this.fullScreen;
	}

	@Override
	public void setTitle(final String newTitle) {
		this.title = newTitle;
	}

	/** Resize: reported to the application as a window system would. */
	@Override
	public void setSize(final Vector2f newSize) {
		if (newSize == null || newSize.x() <= 0 || newSize.y() <= 0 || newSize.equals(this.size)) {
			return;
		}
		this.size = newSize;
		this.listener.resized(newSize);
	}

	@Override
	public void setPosition(final Vector2f position) {
		if (position != null) {
			this.listener.moved(position);
		}
	}

	@Override
	public void setMonitor(final int index) {
	}

	@Override
	public void setFullScreen(final boolean status) {
		this.fullScreen = status;
	}

	@Override
	public void grabPointer(final boolean status) {
		this.pointerGrabbed = status;
	}

	@Override
	public boolean isPointerGrabbed() {
		return this.pointerGrabbed;
	}

	@Override
	public List<MonitorInfo> monitors() {
		return List.of();
	}

	@Override
	public void close() {
	}
}
