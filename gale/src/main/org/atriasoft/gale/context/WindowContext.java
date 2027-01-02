package org.atriasoft.gale.context;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;

import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.VsyncSetting;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowBackendProvider;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowIcons;
import org.atriasoft.gale.window.WindowIdentity;
import org.atriasoft.gale.window.WindowListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The context of an application shown in a window (RENDER_API.md section 6), made by {@link org.atriasoft.gale.Gale#run}:
 * it owns a {@link WindowBackend} (SDL3, headless), which brings the events and runs the loop, and a
 * {@link RenderBackendProvider} (OpenGL, null), which makes the render device on the surface of the window; the life cycle of
 * the application, the event queues and the frames stay in {@link GaleContext}.
 * <p>
 * The device is required (RENDER_API.md R2.6): it is made each time the surface gets a context, before the first update of
 * the resources; a device left by an older context is abandoned first ({@link #operatingSystemOpenGlContextDestroy()}); when
 * none can be made (an OpenGL context older than 4.5) the application stops, and nothing is drawn until then.
 */
public final class WindowContext extends GaleContext {
	private static final Logger LOGGER = LoggerFactory.getLogger(WindowContext.class);
	/** Size of the window of an application that asks none. */
	private static final Vector2f DEFAULT_SIZE = new Vector2f(800, 600);
	/** Title of the window until the application sets its own. */
	private static final String DEFAULT_TITLE = "Gale base";

	private final RenderBackendProvider backend;
	private final WindowBackend window;
	private final FrameDriver driver = new Driver();
	/** True once the render device could not be made on the surface: nothing is drawn, the application is stopping. */
	private volatile boolean noRenderDevice = false;
	/** The vertical sync the journal said last (its {@code Render:} lines), {@code null} before the first render device. */
	private volatile Boolean vsyncSaid = null;
	/** How often the refresh rate of the display is read again while the loop runs. */
	private static final long PACING_READ_NANOS = 1_000_000_000L;
	private volatile long lastPacingRead = 0L;
	/** First error that ended the loop, handed to the default uncaught exception handler at the end. */
	private Throwable fatalError = null;
	/** The thread that runs the loop of the window ({@link #run}), null before: an action posted from it needs no wake-up. */
	private volatile Thread loopThread = null;
	/** The thread that ran {@link FrameDriver#finish()}, null before. */
	private volatile Thread finishedOn = null;
	/** Renders the icon files off the GUI thread, made at the first change of the icon of a window that has one, GUI thread. */
	private ExecutorService iconWorker = null;

	/**
	 * The context of the backend and the window the system properties and the preference of the application choose
	 * ({@link Backends#select(String)}, {@link GaleApplication#getPreferredWindow()}).
	 * @param application the application
	 * @param args the command line
	 * @return the context, its window open
	 * @throws IllegalArgumentException for an unknown backend or window, or a window that cannot show the backend
	 */
	public static WindowContext create(final GaleApplication application, final String[] args) {
		return WindowContext.create(application, args, Backends::select);
	}

	/**
	 * The same, the choice given by {@code selector} (the tests make it with fake providers).
	 * @param application the application
	 * @param args the command line
	 * @param selector makes the choice from the window the application prefers, null for none
	 * @return the context, its window open
	 */
	static WindowContext create(final GaleApplication application, final String[] args, final Function<String, Backends.Selection> selector) {
		final Backends.Selection selection = selector.apply(WindowContext.preferredWindow(application));
		// from here a preference given to gale comes too late
		WindowIdentity.windowChosen();
		return WindowContext.open(application, args, selection);
	}

	/** The window the application prefers: its own preference first, else the one a main set before the application existed ({@code Gale.setPreferredWindow}). */
	static String preferredWindow(final GaleApplication application) {
		final String asked = application.getPreferredWindow();
		return asked != null ? asked : WindowIdentity.preferredWindow();
	}

	/**
	 * Open the window of the choice. When the choice carries a fallback ({@link Backends.Selection#fallback()}), a window that was only preferred
	 * or taken by default (nothing pinned it, and the backend was not named) and that fails to open, after its probe said nothing, is closed and
	 * replaced by a new SDL3 window for the next render backend that can run, in practice OpenGL in place of Vulkan ({@link Backends.Selection#fallbackBackend()}),
	 * with one {@code WARN} that gives the reason: the window opens before any render device or resource exists, so nothing but the window itself
	 * is to give back ({@code SdlWindow.open} quits SDL's video and, for the last window, SDL itself when it fails). There is no replacement when
	 * no other backend can run, nor for a window that was asked for ({@code -Dgale.window}) or a backend named ({@code -Dgale.backend}): their failure
	 * goes up, with the window that would open instead named in the log.
	 */
	private static WindowContext open(final GaleApplication application, final String[] args, final Backends.Selection selection) {
		try {
			return new WindowContext(application, args, selection.backend(), selection.window().create());
		} catch (final RuntimeException | LinkageError first) {
			final WindowBackendProvider fallback = selection.fallback();
			if (fallback == null) {
				LOGGER.error("The window '{}' cannot open: {}{}", selection.window().name(), WindowContext.reason(first),
						WindowContext.otherWindows(selection.window().name(), selection.backend().api()));
				throw first;
			}
			// Vulkan in the preferred SDL window, which fails to open: no other window shows Vulkan, the next backend takes its own (OpenGL, in a new SDL3 window)
			final RenderBackendProvider backend = selection.fallbackBackend() != null ? selection.fallbackBackend() : selection.backend();
			LOGGER.warn("The window '{}' failed to open ({}): the window '{}' ({}) is used instead{} (ask for one with -D{}=NAME to refuse any replacement)",
					selection.window().name(), WindowContext.reason(first), fallback.name(), backend.api(),
					backend == selection.backend() ? "" : ", with the render backend '" + backend.name() + "' in place of '" + selection.backend().name() + "'",
					Backends.WINDOW_PROPERTY);
			try {
				return new WindowContext(application, args, backend, fallback.create());
			} catch (final RuntimeException | LinkageError second) {
				second.addSuppressed(first);
				throw second;
			}
		}
	}

	/** Why a window failed, for a log line: the message of the failure (the error of SDL), else its class. */
	private static String reason(final Throwable failure) {
		final String message = failure.getMessage();
		return message == null || message.isBlank() ? failure.getClass().getName() : message;
	}

	/**
	 * What to tell next to a window that could not open: the other windows that are a default for the API, to ask for with
	 * {@code -Dgale.window}.
	 * @param failed the name of the window that failed
	 * @param api the API of the render backend
	 * @return {@code "; -Dgale.window=headless opens another window"}-like text, empty when no other window shows the API by default
	 */
	static String otherWindows(final String failed, final RenderApi api) {
		final List<String> names = new ArrayList<>();
		for (final WindowBackendProvider window : Backends.windowBackends()) {
			if (!window.name().equals(failed) && window.supports(api) && window.defaultFor(api)) {
				names.add(window.name());
			}
		}
		return names.isEmpty() ? "" : "; -D" + Backends.WINDOW_PROPERTY + "=" + String.join(" or -D" + Backends.WINDOW_PROPERTY + "=", names)
				+ " opens another window";
	}

	/**
	 * Open the window of an application for a render backend.
	 * @param application the application
	 * @param args the command line
	 * @param backend the render backend
	 * @param window the window, not open yet
	 */
	public WindowContext(final GaleApplication application, final String[] args, final RenderBackendProvider backend,
			final WindowBackend window) {
		super(application, args);
		this.backend = Objects.requireNonNull(backend, "backend");
		this.window = Objects.requireNonNull(window, "window");
		LOGGER.info("Render backend '{}' ({}) in the window '{}'", backend.name(), backend.api(), window.name());
		try {
			this.window.open(WindowContext.configOf(getApplication(), this.window), backend.api(), new Events());
			// a shape asked before the window existed (GaleApplication.setCursor) shows from the start
			if (getApplication().getCursor() != Cursor.arrow) {
				this.window.setCursor(getApplication().getCursor());
			}
			start2ndThreadProcessing();
		} catch (final RuntimeException | Error ex) {
			// a window that cannot open leaves no context behind: the thread has its name again, and the static context is not this one
			detachFromCaller();
			try {
				this.window.close();
			} catch (final RuntimeException | Error closing) {
				ex.addSuppressed(closing);
			}
			throw ex;
		}
	}

	/** Size, position, monitor, name and icon asked by the application before the window opens. */
	private static WindowConfig configOf(final GaleApplication application, final WindowBackend window) {
		Vector2f size = WindowContext.DEFAULT_SIZE;
		final Vector2f asked = application.getSize();
		if (asked != null && asked.x() > 0 && asked.y() > 0) {
			size = asked;
		}
		// the icon file is read only for a window that shows it: an SVG costs the loading of batik
		final List<BufferedImage> icons = window.usesIcons() ? WindowIcons.load(WindowIdentity.icon()) : List.of();
		return new WindowConfig(WindowContext.DEFAULT_TITLE, size, application.getPosition(), application.getMonitorIndex(),
				WindowContext.vsync(application.isVsync()), WindowIdentity.applicationName(), icons,
				application.isScreenSaverAllowed() && WindowIdentity.screenSaverAllowed());
	}

	/** The vertical sync a window applies: the property {@code gale.vsync} forces what the application asks. */
	private static boolean vsync(final boolean asked) {
		final String property = System.getProperty(VsyncSetting.PROPERTY);
		if (VsyncSetting.isInvalid(property)) {
			LOGGER.warn("-D{}={} is neither true nor false: ignored", VsyncSetting.PROPERTY, property);
		}
		final boolean effective = VsyncSetting.effective(asked, property);
		if (effective != asked) {
			LOGGER.info("Vertical sync {} (forced by -D{}), the application asked it {}", effective ? "on" : "off", VsyncSetting.PROPERTY, asked ? "on" : "off");
		}
		return effective;
	}

	/**
	 * The render backend.
	 * @return the backend
	 */
	public RenderBackendProvider getRenderBackend() {
		return this.backend;
	}

	/**
	 * The window.
	 * @return the window
	 */
	public WindowBackend getWindow() {
		return this.window;
	}

	@Override
	public int run() {
		final int code;
		this.loopThread = Thread.currentThread();
		try {
			code = this.window.run(this.driver);
		} catch (final RuntimeException | Error ex) {
			endOfRun();
			throw ex;
		}
		if (this.finishedOn == Thread.currentThread()) {
			// The loop ran here (every window of gale runs it on the calling thread) and is over: the thread and the static context are
			// given back. A window whose loop would run on its own thread finishes there, and ends the process.
			detachFromCaller();
			endOfRun();
		}
		return code;
	}

	/** The name, the icon and the preferred window asked for this run are forgotten, so that a later run in the JVM does not inherit them. */
	private void endOfRun() {
		WindowIdentity.clear();
		if (this.iconWorker != null) {
			this.iconWorker.shutdown();
		}
	}

	/**
	 * An action posted to the GUI queue from another thread wakes the loop of a window that sleeps in its own event wait (SDL): the
	 * loop's own posts (the inputs it reads, the actions it runs) are served at its next turn, nothing to wake.
	 */
	@Override
	protected void guiActionQueued() {
		final Thread loop = this.loopThread;
		if (loop != null && loop != Thread.currentThread()) {
			this.window.wakeUp();
		}
	}

	@Override
	protected void grabPointerEventsThreadGUI(final boolean status, final Vector2f forcedPosition) {
		this.window.grabPointer(status);
	}

	@Override
	public void setCursorThreadGUI(final Cursor newCursor) {
		this.window.setCursor(newCursor);
	}

	@Override
	protected void acceptExternalDropThreadGUI(final boolean accept) {
		this.window.acceptDrop(accept);
	}

	@Override
	protected boolean isScreenPickSupportedImpl() {
		return this.window.canPickScreenColor();
	}

	@Override
	protected ColorPickHandle pickScreenColorImpl(final Consumer<ColorPickResult> onResult) {
		return this.window.pickScreenColor(onResult);
	}

	@Override
	public boolean isGrabPointerEvents() {
		return this.window.isPointerGrabbed();
	}

	@Override
	protected void setFullScreenThreadGUI(final boolean status) {
		this.window.setFullScreen(status);
	}

	/** The virtual keyboard is the text input of the window (a text field took the focus). */
	@Override
	protected void keyboardShowThreadGUI() {
		this.window.textInput(true);
	}

	/** The text input of the window ends (the text field lost the focus). */
	@Override
	protected void keyboardHideThreadGUI() {
		this.window.textInput(false);
	}

	/**
	 * The window changes its icon when it has one (SDL3); one that has none (headless) is not asked and no file is read.
	 * An SVG costs the loading of batik and a drawing at six sizes: that is done by a worker, never on the GUI thread, and the
	 * images are given to the window on the GUI thread (an empty list gives back the default icon). The worker is a single
	 * thread, so two changes in a row reach the window in the order they were asked.
	 */
	@Override
	public void setIconThreadGUI(final Uri inputFile) {
		if (!this.window.usesIcons()) {
			return;
		}
		if (this.iconWorker == null) {
			this.iconWorker = Executors.newSingleThreadExecutor(task -> {
				final Thread thread = new Thread(task, "galeIcons");
				thread.setDaemon(true);
				return thread;
			});
		}
		this.iconWorker.execute(() -> {
			try {
				final List<BufferedImage> icons = WindowIcons.load(inputFile);
				postActionToGui(context -> this.window.setIcons(icons));
			} catch (final RuntimeException ex) {
				LOGGER.warn("Window icon {} not given to the window: {}", inputFile, ex.toString());
			}
		});
	}

	@Override
	protected void setTitleThreadGUI(final String title) {
		this.window.setTitle(title);
	}

	@Override
	protected void setSizeThreadGUI(final Vector2f size) {
		this.window.setSize(size);
	}

	@Override
	protected void setVsyncThreadGUI(final boolean status) {
		final boolean effective = WindowContext.vsync(status);
		this.window.setVsync(effective);
		this.reportPacing(effective);
		final Boolean said = this.vsyncSaid;
		if (said != null && said.booleanValue() != effective) {
			this.vsyncSaid = effective;
			LOGGER.info("Render: vsync {} (the application changed it)", effective ? "on" : "off");
		}
	}

	/**
	 * Tell the frame monitor whether the present waits for the blank of the display, and how fast the display goes: a wait of the
	 * present is no GPU wait then ({@code FramePerf#setPacing}).
	 * @param vsync whether the vertical sync is on
	 */
	private void reportPacing(final boolean vsync) {
		double hertz = 0.0;
		try {
			hertz = this.window.displayHertz();
		} catch (final RuntimeException ex) {
			LOGGER.debug("The refresh rate of the display is unknown: {}", ex.toString());
		}
		setDisplayPacing(vsync, hertz);
	}

	/**
	 * Read the refresh rate of the display again, now and then: the window may have moved to another display, or the display changed its
	 * mode, and the frame limit that follows the display follows it. Once a second, render thread.
	 */
	private void refreshPacing() {
		final long now = System.nanoTime();
		if (now - this.lastPacingRead < WindowContext.PACING_READ_NANOS) {
			return;
		}
		this.lastPacingRead = now;
		final Boolean said = this.vsyncSaid;
		if (said != null) {
			reportPacing(said.booleanValue());
		}
	}

	@Override
	protected void setPosThreadGUI(final Vector2f pos) {
		this.window.setPosition(pos);
	}

	@Override
	protected void setMonitorThreadGUI(final int index) {
		this.window.setMonitor(index);
	}

	@Override
	public List<MonitorInfo> getMonitors() {
		return this.window.monitors();
	}

	@Override
	public KeyboardLayout getKeyboardLayout() {
		return this.window.keyboardLayout();
	}

	/** The events of the window, queued for the application. */
	private final class Events implements WindowListener {
		@Override
		public void placed(final Vector2f position, final int monitor) {
			WindowContext.this.windowsPos = position;
			WindowContext.this.monitorIndex = monitor;
		}

		@Override
		public void resized(final Vector2f size) {
			operatingSystemResize(size);
		}

		@Override
		public void moved(final Vector2f position) {
			operatingSystemMove(position);
		}

		@Override
		public void monitorChanged(final int monitor) {
			operatingSystemMonitorChange(monitor);
			// the display it is on may refresh at another rate (the loop reads the rate again by itself, once a second)
			WindowContext.this.lastPacingRead = 0L;
		}

		@Override
		public void closeRequested() {
			operatingSystemStop();
		}

		@Override
		public void exposed() {
			requestUpdateSize();
		}

		@Override
		public void focusChanged(final boolean focused) {
			operatingSystemFocus(focused);
		}

		@Override
		public void fullScreenChanged(final boolean fullScreen) {
			operatingSystemFullScreen(fullScreen);
		}

		@Override
		public void pointer(final KeySpecial special, final KeyType type, final KeyStatus status, final int pointerId,
				final Vector2f position) {
			operatingSystemSetInput(special, type, status, pointerId, position);
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat,
				final char character) {
			operatingSystemsetKeyboard(special, key, status, repeat, character);
		}

		@Override
		public void drag(final DragStatus status, final Vector2f position, final DropData data) {
			operatingSystemDrag(status, position, data);
		}

		@Override
		public void gamepadAdded(final long device, final String name) {
			operatingSystemGamepadAdded(device, name);
		}

		@Override
		public void gamepadRemoved(final long device) {
			operatingSystemGamepadRemoved(device);
		}

		@Override
		public void gamepadButton(final long device, final GamepadButton button, final boolean down) {
			operatingSystemGamepadButton(device, button, down);
		}

		@Override
		public void gamepadAxis(final long device, final GamepadAxis axis, final float value) {
			operatingSystemGamepadAxis(device, axis, value);
		}
	}

	/** The loop of the window drives the frames and the end of the application through this. */
	private final class Driver implements FrameDriver {
		@Override
		public void surfaceCreated() {
			// A new context (the surface of a window made anew): the device of the dead one is abandoned, as a lost context,
			// so that its listeners go and the resources forget the objects of the dead context rather than delete them here.
			if (getRenderDevice() != null) {
				operatingSystemOpenGlContextDestroy();
			}
			try {
				setRenderDevice(WindowContext.this.backend.create(WindowContext.this.window));
				WindowContext.this.noRenderDevice = false;
				reportDevice();
			} catch (final RenderException ex) {
				// the resources of gale are objects of the device (RENDER_API.md, R2.6): without one nothing they hold is drawn,
				// and stop() only acts at the next loop: nothing is drawn until then
				WindowContext.this.noRenderDevice = true;
				LOGGER.error("No render device for the backend '{}' in the window '{}', the application stops: {}{}", WindowContext.this.backend.name(),
						WindowContext.this.window.name(), ex.getMessage(),
						WindowContext.otherWindows(WindowContext.this.window.name(), WindowContext.this.backend.api()));
				stop(1);
			}
		}

		/** The Session: and Render: lines of the journal and the advice of the device (doc/RUNTIME.md, "Diagnostics"): never a failure of the start. */
		private void reportDevice() {
			try {
				final WindowBackend shown = WindowContext.this.window;
				final Boolean said = WindowContext.this.vsyncSaid;
				final boolean vsync = said != null ? said.booleanValue()
						: VsyncSetting.effective(getApplication().isVsync(), System.getProperty(VsyncSetting.PROPERTY));
				WindowContext.this.vsyncSaid = vsync;
				WindowContext.this.reportPacing(vsync);
				Diagnostics.renderReady(shown.describe(), shown.onScreen(), getRenderDevice().report(), vsync);
			} catch (final RuntimeException ex) {
				LOGGER.debug("The render device could not be described: {}", ex.toString());
			}
		}

		@Override
		public boolean canDraw() {
			return !WindowContext.this.noRenderDevice;
		}

		@Override
		public boolean drawFrame() {
			if (WindowContext.this.noRenderDevice) {
				// no device: the application stops at the next loop, and its draw needs one (VertexArray, the resources)
				return false;
			}
			refreshPacing();
			return operatingSystemDraw(false);
		}

		@Override
		public void processEvents() {
			processEventsGui();
		}

		@Override
		public void waitForEvents(final long timeoutMs) {
			waitForGuiEvent(timeoutMs);
		}

		@Override
		public long frameTimeMs() {
			return getTargetFrameTimeMs();
		}

		@Override
		public long frameTimeNanos() {
			return frameBudgetNanos();
		}

		@Override
		public long paceNanos() {
			return framePaceNanos();
		}

		@Override
		public boolean followsDisplay() {
			return getFrameLimit().kind() == FrameLimit.Kind.DISPLAY;
		}

		@Override
		public boolean isStopRequested() {
			return WindowContext.this.isStopRequested();
		}

		@Override
		public void frameFailed(final Throwable error) {
			// Stop first: logging may fail too (out of memory) and must not skip the stop.
			if (WindowContext.this.fatalError == null) {
				WindowContext.this.fatalError = error;
			}
			stop(-1);
			LOGGER.error("The GUI loop failed: the application ends", error);
		}

		@Override
		public void shutdown(final RenderSurface surface) {
			// Its join must not wait under the lock of the drawing surface (a lock of the windowing system).
			WindowContext.this.periodicThread.threadStop();
			if (surface != null && surface.isValid()) {
				try {
					surface.runWithContext(() -> operatingSystemShutdown(true));
				} catch (final RuntimeException ex) {
					LOGGER.error("Cannot close the application with the context of its surface", ex);
					operatingSystemShutdown(false);
				}
			} else {
				// The surface is gone with its context: the application is closed all the same.
				operatingSystemShutdown(false);
			}
		}

		@Override
		public int finish() {
			final Throwable fatal = WindowContext.this.fatalError;
			final Thread.UncaughtExceptionHandler handler = Thread.getDefaultUncaughtExceptionHandler();
			if (fatal != null && handler != null) {
				// The application is closed: the crash handler of the application (crash report) gets the error.
				try {
					handler.uncaughtException(Thread.currentThread(), fatal);
				} catch (final Throwable ex) {
					LOGGER.error("The uncaught exception handler failed", ex);
				}
			}
			LOGGER.info("Gale exits (code {})", getExitCode());
			WindowContext.this.finishedOn = Thread.currentThread();
			return getExitCode();
		}
	}
}
