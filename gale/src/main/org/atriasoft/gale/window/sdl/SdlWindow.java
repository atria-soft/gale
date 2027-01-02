package org.atriasoft.gale.window.sdl;

import java.awt.image.BufferedImage;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.context.ClipBoard;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.KeyboardLayout;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.window.CursorImages;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.GlContextSurface;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.VulkanSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowIdentity;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.pick.ChainedScreenPicker;
import org.atriasoft.gale.window.pick.PortalScreenPicker;
import org.atriasoft.gale.window.pick.ScreenPicker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The window of SDL3 ({@code -Dgale.window=sdl}, RENDER_VULKAN.md section 7, lot R6.7): it shows the Vulkan backend, the device
 * presenting to its surface through a swapchain, and, since lot S1.4, the OpenGL backend (see below). The window
 * ({@code SDL_WINDOW_VULKAN | SDL_WINDOW_RESIZABLE}), its
 * title, size and position, its surface and the instance extensions it needs, and a loop on the calling thread (as the headless
 * window: the device first, then per loop the events, a frame, the events again) that reads the closing, the size in pixels,
 * the moves, the minimisation (no pixel then: nothing is presented) and what asks to draw again. The inputs are lot S1 (doc/SDL_S1.md):
 * the keyboard, the text, the pointer, the wheel, the focus go through {@link SdlInput}, which gives the listener the events AWT gave;
 * the layout character is {@code SDL_GetKeyFromScancode}, never the key code of the event; {@link #textInput} starts SDL's text
 * input and {@link #grabPointer} its relative mouse mode (raw deltas). Full screen is {@code SDL_SetWindowFullscreen} without a mode
 * (borderless, at the size of the desktop: {@link #setFullScreen}); lot S5.1 added the cursors ({@link #setCursor}), the drops of other programs
 * ({@link SdlDrop}), the eyedropper of the portal, the monitors ({@link SdlMonitors}: the window opens hidden, centred on the monitor asked
 * or the primary one, then shown) and the clipboard. Its loop ({@link SdlLoop}) is the main thread of SDL: it paces its frames as AWT's does, and
 * an action posted to the GUI queue from another thread wakes its event wait ({@link #wakeUp}, an event of our own type pushed with
 * {@code SDL_PushEvent}); the delay of the inputs inside gale is measured ({@link InputLatency}, lot S1.3).
 * <p>
 * <b>OpenGL</b> (lot S1.4, doc/SDL_S1.md section 2.9): for {@link RenderApi#OPENGL} the window is made with {@code SDL_WINDOW_OPENGL}, the
 * attributes of AWT's canvas (8 bits per channel, 24 of depth, double buffer, 4 samples) and a compatibility profile (the legacy shaders
 * have no {@code #version}). Where no visual has the samples (a window refused by SDL, not only a context) the window is made again
 * without them, one {@code INFO} line. {@code SDL_GL_CreateContext} makes the context current on the thread that opens the window, the
 * thread of the loop; the OpenGL backend loads its functions through {@link GlContextSurface#procAddress} ({@code SDL_GL_GetProcAddress}),
 * and {@link GlPresenter} sets the swap interval ({@code SDL_GL_SetSwapInterval}, a best effort) and swaps the buffers after a frame that
 * drew. The context is destroyed before the window.
 */
public final class SdlWindow implements WindowBackend {
	/** Its name for {@code -Dgale.window}. */
	public static final String NAME = "sdl";
	private static final Logger LOGGER = LoggerFactory.getLogger(SdlWindow.class);
	/** {@code -Dgale.gamepad=false}: no gamepad subsystem at all (true by default). */
	public static final String GAMEPAD_PROPERTY = "gale.gamepad";
	/** The missing gamepad subsystem is told once per process, not at each window. */
	private static final AtomicBoolean GAMEPADS_OFF_TOLD = new AtomicBoolean();

	private final VulkanSurface surface = new VulkanSurface() {
		@Override
		public RenderApi api() {
			return RenderApi.VULKAN;
		}

		@Override
		public boolean isValid() {
			return SdlWindow.this.window != null;
		}

		@Override
		public void runWithContext(final Runnable work) {
			work.run();
		}

		@Override
		public List<String> instanceExtensions() {
			final List<String> extensions = SdlWindow.this.sdl().vulkanInstanceExtensions();
			if (extensions == null) {
				throw new RenderException(SdlWindow.NAME, "SDL_Vulkan_GetInstanceExtensions failed: " + SdlWindow.this.sdl().error(), "");
			}
			return extensions;
		}

		@Override
		public long createSurface(final MemorySegment instance) {
			final long made = SdlWindow.this.sdl().vulkanCreateSurface(SdlWindow.this.requireWindow(), instance);
			if (made == 0L) {
				throw new RenderException(SdlWindow.NAME, "SDL_Vulkan_CreateSurface failed: " + SdlWindow.this.sdl().error(), "");
			}
			return made;
		}

		@Override
		public Vector2i pixelSize() {
			if (SdlWindow.this.minimized) {
				return Vector2i.ZERO;
			}
			return new Vector2i(SdlWindow.this.pixelWidth, SdlWindow.this.pixelHeight);
		}

		@Override
		public boolean vsync() {
			return SdlWindow.this.vsync;
		}
	};

	/** The surface of the OpenGL API: the context of the window, its loader of functions. */
	private final GlContextSurface glSurface = new GlContextSurface() {
		@Override
		public RenderApi api() {
			return RenderApi.OPENGL;
		}

		@Override
		public boolean isValid() {
			return SdlWindow.this.window != null && SdlWindow.this.glContext != null;
		}

		@Override
		public void runWithContext(final Runnable work) {
			SdlWindow.this.makeContextCurrent();
			work.run();
		}

		@Override
		public long procAddress(final String name) {
			return SdlWindow.this.sdl().glProcAddress(name);
		}

		@Override
		public void onClose(final Runnable action) {
			SdlWindow.this.closeActions.add(action);
		}
	};
	/** What runs when the window closes, before its context is destroyed ({@link GlContextSurface#onClose}). */
	private final List<Runnable> closeActions = new CopyOnWriteArrayList<>();

	/** The samples of the window GL asks by default (AWT's canvas asks the same): the window target of the device has them. */
	static final int GL_SAMPLES = 4;
	/** {@code -Dgale.gl.samples=N}: the samples the OpenGL window asks ({@value #GL_SAMPLES} by default; 0 or 1 asks none). */
	static final String GL_SAMPLES_PROPERTY = "gale.gl.samples";
	/** The most events served before SDL is given its mouse focus back (its relative mode set again flushes the motions still queued). */
	static final int MOUSE_FOCUS_DRAIN_MAX = 1024;
	private Sdl library;
	private RenderApi api = RenderApi.VULKAN;
	private MemorySegment glContext;
	private boolean swapFailureLogged;
	/** What wraps the frames under OpenGL (null under Vulkan, and before {@link #run}): it knows whether the swap really waits for the blank. */
	private volatile GlPresenter presenter;
	private MemorySegment window;
	/** What the last {@code setSize} decided about the window being centred, until an event of the window confirms it ({@link #wasCentred}); null when unknown. */
	private Boolean centredPending;
	private int windowId;
	private WindowListener listener;
	private Arena arena;
	private MemorySegment event;
	private SdlInput input;
	/** {@code SDL_GetModState}, replaced by the tests, which load no SDL ({@link #attach}). */
	private IntSupplier modState = () -> this.sdl().modState();
	/** {@code SDL_GetTicksNS}, replaced by the tests. */
	private LongSupplier ticks = () -> this.sdl().ticksNs();
	/** The drops of other programs (lot S5.1): its sequence of events is told to the listener as drags. */
	private SdlDrop drop;
	/** The gamepads, null when SDL's gamepad subsystem could not start (the window works without). Video thread. */
	private SdlGamepads gamepads;
	/** What the loop drives: the actions of the application run through it ({@link #giveMouseFocusBack}), null before {@link #run}. */
	private FrameDriver frames;
	/** SDL sent mouse events of the grab without a window (it lost its mouse focus): its focus is given back after the events of the turn. */
	private final MouseFocus mouseFocus = new MouseFocus(System::nanoTime);
	/** The input events of another window, or of none, dropped so far ({@link #foreignInput}). */
	private long foreignInputs;
	private final InputLatency latency = new InputLatency();
	/** The type of event {@link #wakeUp} pushes (registered at the opening), 0 when SDL had none left: the wait then ends by its own timeout. */
	private volatile int wakeType;
	/** True from the opening to the closing: only then may {@link #wakeUp} push, under {@link #wakeLock}. */
	private boolean wakeOpen;
	private final Object wakeLock = new Object();
	/** A wake-up event is in SDL's queue: the posts that follow add none (many posts, one event); the loop clears it when it reads it. */
	private final AtomicBoolean wakePending = new AtomicBoolean();
	private volatile int pixelWidth;
	private volatile int pixelHeight;
	private volatile boolean minimized;
	private volatile boolean vsync;
	private boolean closed;
	/** The clipboard of the window system, installed in {@link ClipBoard} while the window is open (lot S5.1). */
	private SdlClipboard clipboard;
	/** The displays of SDL as monitors (lot S5.1), read at the opening and at each event of the displays. */
	private volatile SdlMonitors monitors = new SdlMonitors(List.of(), 0);
	/** The family of the keyboard layout (lot S4W.1): the snapshot of the loop's thread, any thread reads it. */
	private volatile KeyboardLayout keyboardLayout = KeyboardLayout.UNKNOWN;
	/** The way to pick a color on the screen (lot S5.1): the portal of the desktop alone, which touches no SDL (any thread). */
	private final ScreenPicker screenPicker;
	/**
	 * The cursors made so far (lot S5.1), by {@link #cursorKey}: gale's shapes that stand for one cursor of SDL share it. A null pointer
	 * for a shape SDL could not make, which shows the default one. Loop thread only.
	 */
	private final Map<Integer, MemorySegment> cursors = new HashMap<>();
	/** The last shape the application asked, shown again when the pointer is released (a grabbed pointer is hidden by SDL). */
	private Cursor requestedCursor;

	/** The eyedropper is the portal of the desktop (doc/SDL_S5.md section 2.3, decision Q-S5-1): no capture of the screen by this process. */
	public SdlWindow() {
		this(new ChainedScreenPicker(List.of(new PortalScreenPicker())));
	}

	/**
	 * A window with another way to pick a color (the tests give a fake).
	 * @param screenPicker the way
	 */
	SdlWindow(final ScreenPicker screenPicker) {
		this.screenPicker = Objects.requireNonNull(screenPicker, "screenPicker");
	}

	/**
	 * What {@link #open} sets and {@link #handle} reads, without SDL: for the tests of the events.
	 * @param id the identifier the events of the window name
	 * @param windowListener receives the events of gale
	 * @param translator the translator of the inputs
	 * @param modifiers stands for {@code SDL_GetModState}
	 */
	void attach(final int id, final WindowListener windowListener, final SdlInput translator, final IntSupplier modifiers) {
		this.windowId = id;
		this.listener = windowListener;
		this.input = translator;
		this.modState = modifiers;
		this.ticks = System::nanoTime;
	}

	@Override
	public String name() {
		return SdlWindow.NAME;
	}

	/**
	 * Whether the desktop has a portal to pick with: a session bus is reachable at first sight (nothing is called, so the portal may
	 * still answer {@code unsupported} at the pick: its {@code Screenshot} interface and {@code PickColor} are known by the call only).
	 * Any thread, SDL untouched.
	 */
	@Override
	public boolean canPickScreenColor() {
		return this.screenPicker.isSupported();
	}

	/** The pick of the portal, on its own threads (D-Bus): SDL is not called, any thread. */
	@Override
	public ColorPickHandle pickScreenColor(final Consumer<ColorPickResult> onResult) {
		return this.screenPicker.pick(onResult);
	}

	/** SDL's version and video driver, the refresh rate and the pixel density of the display (the Session: line). */
	@Override
	public String describe() {
		if (this.library == null || this.window == null) {
			return SdlWindow.NAME;
		}
		final Sdl sdl = this.sdl();
		final float hertz = sdl.windowRefreshRate(this.window);
		return String.format(Locale.ROOT, "%s (SDL %s, video driver %s), display %s, pixel density %.2f", SdlWindow.NAME, Sdl.versionText(sdl.version()),
				sdl.currentVideoDriver(), hertz > 0.0f ? String.format(Locale.ROOT, "%.1f Hz", hertz) : "refresh rate unknown", sdl.windowPixelDensity(this.window));
	}

	@Override
	public double displayHertz() {
		if (this.library == null || this.window == null) {
			return 0.0;
		}
		return Math.max(0.0, this.sdl().windowRefreshRate(this.window));
	}

	/** Not on a screen under SDL's {@code offscreen} and {@code dummy} video drivers. */
	@Override
	public boolean onScreen() {
		if (this.library == null) {
			return true;
		}
		final String driver = this.library.currentVideoDriver();
		return !"offscreen".equals(driver) && !"dummy".equals(driver);
	}

	private Sdl sdl() {
		if (this.library == null) {
			throw new IllegalStateException("the SDL window is not open");
		}
		return this.library;
	}

	/**
	 * The identifier SDL gave the window (the events name it).
	 * @return the identifier, 0 before the window is open
	 */
	int windowId() {
		return this.windowId;
	}

	/**
	 * What SDL says of the screen saver.
	 * @return true when it may start
	 */
	boolean screenSaverEnabled() {
		return this.sdl().screenSaverEnabled();
	}

	/**
	 * Where SDL says the window is.
	 * @return x and y of its top-left corner, null when SDL does not say or the window is not open
	 */
	int[] windowPosition() {
		return this.window == null ? null : this.sdl().windowPosition(this.window);
	}

	private MemorySegment requireWindow() {
		if (this.window == null) {
			throw new IllegalStateException("the SDL window is not open");
		}
		return this.window;
	}

	/**
	 * Open the window: SDL's video initialised (its signal handlers left to the JVM), the window made at the size asked, placed
	 * at the position asked (else where the window system puts it), then the listener told where it is and its size in pixels.
	 * @throws IllegalArgumentException for another API than Vulkan or OpenGL
	 * @throws RenderException when SDL cannot initialise its video or make the window or its context (the error of SDL in the message), or on
	 *         macOS when the calling thread is not the main thread of the process (SDL's video aborts the process there)
	 */
	@Override
	public void open(final WindowConfig config, final RenderApi api, final WindowListener windowListener) {
		if (this.window != null || this.closed) {
			throw new IllegalStateException("the SDL window is open already");
		}
		if (api != RenderApi.VULKAN && api != RenderApi.OPENGL) {
			throw new IllegalArgumentException("the SDL window shows the render APIs VULKAN and OPENGL only, not " + api);
		}
		this.api = api;
		this.listener = Objects.requireNonNull(windowListener, "listener");
		final String thread = Sdl.mainThreadProblem();
		if (thread != null) {
			throw new RenderException(SdlWindow.NAME, thread, "");
		}
		final Sdl sdl = Sdl.get();
		sdl.setHint(Sdl.HINT_NO_SIGNAL_HANDLERS, "1");
		// the identity of the application (the class of an X11 window, the app id of Wayland) is a hint SDL may read while the video
		// starts, so it is given before SDL_Init, beside the other hints
		final String applicationName = WindowIdentity.applicationName();
		if (applicationName != null) {
			sdl.setHint(Sdl.HINT_APP_ID, applicationName);
		}
		if (!sdl.init(Sdl.INIT_VIDEO)) {
			throw new RenderException(SdlWindow.NAME, "SDL_Init(SDL_INIT_VIDEO) failed: " + sdl.error(), "");
		}
		this.library = sdl;
		this.clipboard = new SdlClipboard(Thread.currentThread(), new SdlClipboard.Natives() {
			@Override
			public String read(final boolean primary) {
				return sdl.clipboardText(primary);
			}

			@Override
			public boolean write(final boolean primary, final String text) {
				return sdl.setClipboardText(primary, text);
			}
		}, this::wakeUp);
		ClipBoard.install(this.clipboard);
		// SDL stops the screen saver as the video starts: what the application asked is applied (AWT never touched it)
		if (!sdl.allowScreenSaver(config.screenSaverAllowed())) {
			LOGGER.debug("SDL cannot set the screen saver: {}", sdl.error());
		}
		Sdl.windowOpened();
		try {
			this.create(config, sdl);
		} catch (final RuntimeException | Error e) {
			// the window made by SDL_CreateWindow, the video and SDL itself do not stay behind
			this.close();
			throw e;
		}
	}

	/** What follows SDL_Init: the window made, then what is read from it; whatever throws, {@link #open} closes. */
	private void create(final WindowConfig config, final Sdl sdl) {
		final int width = Math.max(1, (int) config.size().x());
		final int height = Math.max(1, (int) config.size().y());
		final MemorySegment made = this.api == RenderApi.OPENGL ? this.createGlWindow(config.title(), width, height, sdl)
				: this.createVulkanWindow(config.title(), width, height, sdl);
		this.window = made;
		this.setIcons(config.icons());
		this.windowId = sdl.windowId(made);
		this.arena = Arena.ofConfined();
		this.event = Sdl.allocateEvent(this.arena);
		this.vsync = config.vsync();
		this.refreshMonitors();
		// made hidden, placed, then shown: the window manager maps it where it is asked, as AWT's frame opens centred
		if (config.position() != null) {
			sdl.setWindowPosition(made, (int) config.position().x(), (int) config.position().y());
		} else {
			this.centreOn(config.monitorIndex());
		}
		if (!sdl.showWindow(made)) {
			LOGGER.warn("SDL_ShowWindow failed: {}", sdl.error());
		}
		this.readPixelSize();
		final long flags = sdl.windowFlags(made);
		this.minimized = (flags & Sdl.WINDOW_MINIMIZED) != 0;
		this.input = new SdlInput(this.listener, (scancode, mod) -> sdl.keyFromScancode(scancode, mod, false));
		this.refreshKeyboardLayout();
		this.drop = new SdlDrop(this.listener);
		this.surfaceChanged();
		this.input.focus((flags & Sdl.WINDOW_INPUT_FOCUS) != 0);
		// the locks, and what is held before the first key event of the window
		this.input.modifiers(sdl.modState());
		this.listener.focusChanged((flags & Sdl.WINDOW_INPUT_FOCUS) != 0);
		this.wakeType = sdl.registerEvents(1);
		if (this.wakeType == 0) {
			LOGGER.warn("SDL_RegisterEvents gave no type of event: the actions posted from other threads wait for the end of the idle wait ({} ms)",
					SdlLoop.IDLE_SLICE_MS);
		}
		synchronized (this.wakeLock) {
			this.wakeOpen = true;
		}
		LOGGER.info("SDL window {}x{} pixels on the video driver '{}'", this.pixelWidth, this.pixelHeight, sdl.currentVideoDriver());
		final int[] position = sdl.windowPosition(made);
		this.listener.placed(position == null ? Vector2f.ZERO : new Vector2f(position[0], position[1]), this.currentMonitorIndex());
		this.listener.resized(new Vector2f(this.pixelWidth, this.pixelHeight));
		this.gamepads = this.startGamepads(sdl);
	}

	/**
	 * SDL's gamepad subsystem started after the video: the pads already plugged come as {@code SDL_EVENT_GAMEPAD_ADDED} at the
	 * next turns of the loop. Without it (no joystick support in that SDL, no access to the devices) the window runs as
	 * before, said once. {@code -Dgale.gamepad=false} skips the subsystem entirely.
	 * @param sdl the library
	 * @return the gamepads, null when the subsystem is off or could not start
	 */
	private SdlGamepads startGamepads(final Sdl sdl) {
		if ("false".equalsIgnoreCase(System.getProperty(SdlWindow.GAMEPAD_PROPERTY))) {
			if (SdlWindow.GAMEPADS_OFF_TOLD.compareAndSet(false, true)) {
				LOGGER.info("Gamepads off (-D{}=false)", SdlWindow.GAMEPAD_PROPERTY);
			}
			return null;
		}
		if (!sdl.init(Sdl.INIT_GAMEPAD)) {
			if (SdlWindow.GAMEPADS_OFF_TOLD.compareAndSet(false, true)) {
				LOGGER.info("SDL cannot start its gamepad subsystem ({}): no gamepad in this run", sdl.error());
			}
			return null;
		}
		return new SdlGamepads(this.listener, new SdlGamepads.Natives() {
			@Override
			public MemorySegment open(final int instanceId) {
				return sdl.openGamepad(instanceId);
			}

			@Override
			public String name(final MemorySegment pad) {
				return sdl.gamepadName(pad);
			}

			@Override
			public void close(final MemorySegment pad) {
				sdl.closeGamepad(pad);
			}

			@Override
			public String error() {
				return sdl.error();
			}
		});
	}

	private MemorySegment createVulkanWindow(final String title, final int width, final int height, final Sdl sdl) {
		final MemorySegment made = sdl.createWindow(title, width, height, Sdl.WINDOW_VULKAN | Sdl.WINDOW_RESIZABLE | Sdl.WINDOW_HIDDEN);
		if (made.address() == 0) {
			throw new RenderException(SdlWindow.NAME, "SDL_CreateWindow failed: " + sdl.error(), "");
		}
		return made;
	}

	/**
	 * The window and the context of OpenGL: with the samples asked ({@link #glSamples}), else without them. A visual without multisampling
	 * makes SDL refuse the window, not the context, so the attempt without samples makes the window again.
	 * The context is current on this thread when it returns ({@code glContext} set).
	 */
	private MemorySegment createGlWindow(final String title, final int width, final int height, final Sdl sdl) {
		String failure = "";
		final int asked = SdlWindow.glSamples();
		for (final int samples : asked > 0 ? new int[] { asked, 0 } : new int[] { 0 }) {
			SdlWindow.glAttributes(sdl, samples);
			final MemorySegment made = sdl.createWindow(title, width, height, Sdl.WINDOW_OPENGL | Sdl.WINDOW_RESIZABLE | Sdl.WINDOW_HIDDEN);
			if (made.address() == 0) {
				failure = "SDL_CreateWindow failed: " + sdl.error();
			} else {
				final MemorySegment context = sdl.glCreateContext(made);
				if (context.address() != 0) {
					this.glContext = context;
					if (samples == 0 && asked > 0) {
						LOGGER.info("The OpenGL window has no multisample visual ({}): it is made again with 1 sample", failure);
					}
					LOGGER.info("SDL OpenGL context: {} samples, {} alpha bits, {} depth bits{}", Math.max(1, sdl.glAttribute(Sdl.GL_MULTISAMPLESAMPLES)),
							sdl.glAttribute(Sdl.GL_ALPHA_SIZE), sdl.glAttribute(Sdl.GL_DEPTH_SIZE),
							(sdl.glAttribute(Sdl.GL_CONTEXT_FLAGS) & Sdl.GL_CONTEXT_DEBUG_FLAG) != 0 ? ", debug context" : "");
					return made;
				}
				failure = "SDL_GL_CreateContext failed: " + sdl.error();
				sdl.destroyWindow(made);
			}
			LOGGER.debug("The OpenGL window with {} samples: {}", samples, failure);
		}
		throw new RenderException(SdlWindow.NAME, failure + " (a display with OpenGL 4.5 is needed: SDL_VIDEO_DRIVER, LIBGL_ALWAYS_SOFTWARE for Mesa)", "");
	}

	/**
	 * The samples the OpenGL window asks: {@value #GL_SAMPLES_PROPERTY}, {@value #GL_SAMPLES} when it is not a whole number; 1 or less
	 * (no multisampling) gives 0.
	 * @return the samples, 0 for none
	 */
	static int glSamples() {
		return SdlWindow.glSamples(System.getProperty(SdlWindow.GL_SAMPLES_PROPERTY));
	}

	/**
	 * The samples a value of {@value #GL_SAMPLES_PROPERTY} asks.
	 * @param value the property, null when it is not set
	 * @return the samples ({@value #GL_SAMPLES} when the value is not a whole number), 0 for none (1 or less)
	 */
	static int glSamples(final String value) {
		int samples = SdlWindow.GL_SAMPLES;
		if (value != null) {
			try {
				samples = Integer.decode(value.trim());
			} catch (final NumberFormatException ex) {
				// not a number: the default
			}
		}
		return samples > 1 ? samples : 0;
	}

	/**
	 * The flags of the OpenGL context: a debug context under {@code -Dgale.debug=true} (lot S5.9: the driver then reports the faulty calls to the
	 * callback of the OpenGL backend, which the window does not know), none otherwise. Set before the context is created.
	 * @param debug whether {@link DebugSetting#enabled()}
	 * @return the value of {@code SDL_GL_CONTEXT_FLAGS}
	 */
	static int glContextFlags(final boolean debug) {
		return debug ? Sdl.GL_CONTEXT_DEBUG_FLAG : 0;
	}

	/** The attributes of the next OpenGL window: those of AWT's canvas (its visual has no alpha), a compatibility profile, the samples asked (0: none), a debug context in debug. */
	private static void glAttributes(final Sdl sdl, final int samples) {
		sdl.glSetAttribute(Sdl.GL_RED_SIZE, 8);
		sdl.glSetAttribute(Sdl.GL_GREEN_SIZE, 8);
		sdl.glSetAttribute(Sdl.GL_BLUE_SIZE, 8);
		// no destination alpha: the visual of the window of AWT has none (its canvas takes the depth of the screen), a blend must not write one
		sdl.glSetAttribute(Sdl.GL_ALPHA_SIZE, 0);
		sdl.glSetAttribute(Sdl.GL_DOUBLEBUFFER, 1);
		sdl.glSetAttribute(Sdl.GL_DEPTH_SIZE, 24);
		sdl.glSetAttribute(Sdl.GL_STENCIL_SIZE, 0);
		sdl.glSetAttribute(Sdl.GL_CONTEXT_PROFILE_MASK, Sdl.GL_CONTEXT_PROFILE_COMPATIBILITY);
		sdl.glSetAttribute(Sdl.GL_CONTEXT_FLAGS, SdlWindow.glContextFlags(DebugSetting.enabled()));
		sdl.glSetAttribute(Sdl.GL_MULTISAMPLEBUFFERS, samples > 0 ? 1 : 0);
		sdl.glSetAttribute(Sdl.GL_MULTISAMPLESAMPLES, samples);
	}

	/** Make the context of the window current on the calling thread when it is not (the thread of the loop: it stays so). */
	private void makeContextCurrent() {
		if (this.window == null || this.glContext == null) {
			throw new IllegalStateException("the SDL window has no OpenGL context");
		}
		final Sdl sdl = this.sdl();
		if (sdl.glCurrentContext().address() != this.glContext.address() && !sdl.glMakeCurrent(this.window, this.glContext)) {
			throw new RenderException(SdlWindow.NAME, "SDL_GL_MakeCurrent failed: " + sdl.error(), "");
		}
	}

	/** Present the frame the application drew (OpenGL). */
	private void swapBuffers() {
		if (!this.sdl().glSwapWindow(this.requireWindow()) && !this.swapFailureLogged) {
			this.swapFailureLogged = true;
			LOGGER.warn("SDL_GL_SwapWindow failed: {}", this.sdl().error());
		}
	}

	/** The swap interval of the context, silently when the driver cannot (Xvfb has no swap control): the loop holds the frame rate. */
	private boolean setSwapInterval(final int interval) {
		return this.sdl().glSetSwapInterval(interval);
	}

	/**
	 * The pointer entered the window: SDL's event does not carry where. The position SDL keeps for the pointer is read, as AWT's
	 * {@code mouseEntered} reports the real one; when the window has not the mouse focus (nothing is known), the translator sends
	 * the last position it saw, or nothing before the first motion.
	 */
	private void enterPointer() {
		final float[] position = this.sdl().mousePosition(this.requireWindow());
		if (position == null) {
			this.input.enter();
		} else {
			this.input.enter(position[0], position[1]);
		}
	}

	/** The pixels of the surface for one coordinate of the window (1 when SDL does not say). */
	private float density() {
		final float density = this.sdl().windowPixelDensity(this.requireWindow());
		return density > 0.0f ? density : 1.0f;
	}

	/** The surface (its height in pixels, the pixels of one coordinate) changed: the pointer and the drops of other programs are placed on it. */
	private void surfaceChanged() {
		final float density = this.density();
		this.input.surface(this.pixelHeight, density);
		this.drop.surface(this.pixelHeight, density);
	}

	private void readPixelSize() {
		final int[] size = this.sdl().windowSizeInPixels(this.requireWindow());
		if (size != null) {
			this.pixelWidth = size[0];
			this.pixelHeight = size[1];
		}
	}

	@Override
	public RenderSurface surface() {
		if (this.window == null) {
			return null;
		}
		return this.api == RenderApi.OPENGL ? this.glSurface : this.surface;
	}

	/**
	 * Run the application on the calling thread until it stops: the device first, then {@link SdlLoop} (per turn the events of
	 * SDL and of the application, a frame when the application needs a redraw, the events again; a turn that drew waits for the
	 * rest of its frame budget, one that drew nothing for an event, at most {@value SdlLoop#IDLE_SLICE_MS} ms, and an action posted
	 * from another thread wakes both waits). A frame or a closing that fails ends the application (exit code -1); the window is
	 * closed at the end.
	 * @return the exit code of the application
	 */
	@Override
	public int run(final FrameDriver driver) {
		if (this.window == null) {
			throw new IllegalStateException("the SDL window is not open");
		}
		// OpenGL: the swap interval and the swap around each frame, the context current from the opening
		final GlPresenter presenter = this.api == RenderApi.OPENGL
				? new GlPresenter(driver, () -> this.vsync, this::setSwapInterval, () -> this.sdl().glSwapInterval(), this::swapBuffers)
				: null;
		this.presenter = presenter;
		final FrameDriver frames = presenter != null ? presenter : driver;
		this.frames = frames;
		try {
			if (this.api == RenderApi.OPENGL) {
				this.makeContextCurrent();
			}
			frames.surfaceCreated();
			final Sdl sdl = this.sdl();
			new SdlLoop(new SdlLoop.Source() {
				@Override
				public boolean poll() {
					if (sdl.pollEvent(SdlWindow.this.event)) {
						SdlWindow.this.handle(SdlWindow.this.event);
						return true;
					}
					return false;
				}

				@Override
				public boolean waitEvent(final int timeoutMs) {
					if (sdl.waitEventTimeout(SdlWindow.this.event, timeoutMs)) {
						SdlWindow.this.handle(SdlWindow.this.event);
						return true;
					}
					return false;
				}

				@Override
				public long nanoTime() {
					return System.nanoTime();
				}

				@Override
				public void sleep(final long nanos) {
					SdlLoop.parkFor(nanos);
				}

				@Override
				public long vsyncPeriodNanos() {
					return SdlWindow.this.vsyncPeriodNanos();
				}

				@Override
				public boolean presenting() {
					return !SdlWindow.this.minimized;
				}
			}, frames, this::afterEvents).run();
		} catch (final Throwable ex) {
			driver.frameFailed(ex);
		}
		try {
			driver.shutdown(this.surface());
		} catch (final Throwable ex) {
			driver.frameFailed(ex);
		} finally {
			close();
		}
		return driver.finish();
	}

	/**
	 * The period of the display when the presentation blocks on the vertical sync: the application asked for it (a FIFO swapchain,
	 * the only mode of {@code SwapchainRules.presentMode} then), the window is not minimised (nothing is presented then) and SDL
	 * knows the refresh rate of the display. Under OpenGL the swap blocks only when the driver took the interval of 1 (Xvfb does not: the
	 * loop then paces itself).
	 * @return nanoseconds, 0 when the presentation does not pace the loop
	 */
	private long vsyncPeriodNanos() {
		final GlPresenter gl = this.presenter;
		if (!this.vsync || this.minimized || (this.api == RenderApi.OPENGL && (gl == null || !gl.blocking()))) {
			return 0L;
		}
		return this.displayPeriodNanos();
	}

	/**
	 * The refresh period of the display the window is on.
	 * @return nanoseconds, 0 when SDL does not say (or the window is closed)
	 */
	long displayPeriodNanos() {
		if (this.window == null) {
			return 0L;
		}
		final float hertz = this.sdl().windowRefreshRate(this.window);
		return hertz > 1.0f ? Math.round(1e9 / hertz) : 0L;
	}

	/** The events of the turn were served and the actions of the application ran. */
	private void afterEvents() {
		final SdlClipboard system = this.clipboard;
		if (system != null) {
			// the texts copied from other threads reach SDL
			system.flush();
		}
		this.giveMouseFocusBack();
		this.inputsDelivered();
	}

	/** The actions of the application ran: the inputs read since the last time have reached it. */
	private void inputsDelivered() {
		if (!this.latency.hasPending()) {
			return;
		}
		final long now = this.sdl().ticksNs();
		this.latency.delivered(now);
		if (LOGGER.isDebugEnabled()) {
			final String line = this.latency.reportIfDue(now);
			if (line != null) {
				LOGGER.debug(line);
			}
		}
	}

	/**
	 * The delay of the inputs inside gale so far (the stamp of SDL to the end of the actions that gave them to the application).
	 * @return the figures
	 */
	InputLatency.Summary inputLatency() {
		return this.latency.summary();
	}

	/**
	 * An action was posted from another thread: SDL gets an event of our own type, which ends the wait of the loop at once (the idle
	 * wait of {@value SdlLoop#IDLE_SLICE_MS} ms, or the end of the frame budget). One event stands for all the posts until the loop
	 * reads it. Any thread; nothing after the window is closed.
	 */
	@Override
	public void wakeUp() {
		final int type = this.wakeType;
		if (type == 0 || !this.wakePending.compareAndSet(false, true)) {
			return;
		}
		boolean pushed = false;
		synchronized (this.wakeLock) {
			if (this.wakeOpen) {
				try (Arena pushArena = Arena.ofConfined()) {
					final MemorySegment wake = Sdl.allocateEvent(pushArena);
					wake.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, type);
					pushed = this.library.pushEvent(wake);
				}
			}
		}
		if (!pushed) {
			this.wakePending.set(false);
		}
	}

	/**
	 * The full screen a window event of SDL says.
	 * @param type the type of the event
	 * @return true for the enter, false for the leave
	 * @throws IllegalArgumentException for any other event
	 */
	static boolean fullScreenOf(final int type) {
		return switch (type) {
			case Sdl.EVENT_WINDOW_ENTER_FULLSCREEN -> true;
			case Sdl.EVENT_WINDOW_LEAVE_FULLSCREEN -> false;
			default -> throw new IllegalArgumentException("not a full screen event: 0x" + Integer.toHexString(type));
		};
	}

	/** One event of SDL: the quit, the inputs, the window's own. */
	void handle(final MemorySegment current) {
		final int type = current.get(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE);
		if (type == this.wakeType && type != 0) {
			// ours, pushed by wakeUp: the wait is over, the actions are run by the loop right after
			this.wakePending.set(false);
			return;
		}
		if (type == Sdl.EVENT_QUIT) {
			this.listener.closeRequested();
			return;
		}
		if (type == Sdl.EVENT_KEYMAP_CHANGED) {
			this.refreshKeyboardLayout();
			return;
		}
		if (type >= Sdl.EVENT_KEY_DOWN && type <= Sdl.EVENT_MOUSE_WHEEL) {
			this.handleInput(type, current);
			return;
		}
		if (type >= Sdl.EVENT_DISPLAY_FIRST && type <= Sdl.EVENT_DISPLAY_LAST) {
			// a display added, removed, moved or changed: the monitors are read again
			this.refreshMonitors();
			return;
		}
		if (type >= Sdl.EVENT_DROP_FILE && type <= Sdl.EVENT_DROP_POSITION) {
			this.handleDrop(type, current);
			return;
		}
		if (SdlGamepads.handles(type)) {
			// no window in these events: the pads are the process's
			final SdlGamepads pads = this.gamepads;
			if (pads != null) {
				pads.handle(current);
			}
			return;
		}
		if (type == Sdl.EVENT_CLIPBOARD_UPDATE) {
			// no window in this event: another program took the clipboard (it has no owner here), the text of the process is stale
			final SdlClipboard system = this.clipboard;
			if (system != null) {
				system.updated(current.get(ValueLayout.JAVA_BOOLEAN, Sdl.CLIPBOARD_OWNER));
			}
			return;
		}
		if (type < 0x200 || type >= 0x300 || current.get(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID) != this.windowId) {
			return;
		}
		final int data1 = current.get(ValueLayout.JAVA_INT, Sdl.EVENT_DATA1);
		final int data2 = current.get(ValueLayout.JAVA_INT, Sdl.EVENT_DATA2);
		switch (type) {
			case Sdl.EVENT_WINDOW_CLOSE_REQUESTED -> this.listener.closeRequested();
			case Sdl.EVENT_WINDOW_PIXEL_SIZE_CHANGED -> {
				this.centredPending = null;
				this.pixelWidth = data1;
				this.pixelHeight = data2;
				if (data1 > 0 && data2 > 0) {
					this.surfaceChanged();
					this.listener.resized(new Vector2f(data1, data2));
				}
			}
			case Sdl.EVENT_WINDOW_MOUSE_ENTER -> {
				if (this.input.isGrabbed()) {
					LOGGER.debug("SDL's mouse focus is on the window again while the pointer is grabbed");
				}
				// SDL got its mouse focus back on its own: no off and on of its relative mode is needed
				this.mouseFocus.regained();
				this.enterPointer();
			}
			case Sdl.EVENT_WINDOW_MOUSE_LEAVE -> {
				if (this.input.isGrabbed()) {
					LOGGER.debug("SDL's mouse focus left the window while the pointer is grabbed: its mouse events name no window until it comes back");
				}
				this.input.leave();
			}
			case Sdl.EVENT_WINDOW_FOCUS_GAINED -> {
				// the return of the keyboard focus gives SDL its mouse focus back too (doc/SDL_S1.md section 7, fact 4)
				this.mouseFocus.regained();
				this.input.focus(true);
				// what no key event tells: the locks changed elsewhere, a modifier held that the video driver sends no press for (under
				// x11 it sends one, read after this event)
				this.input.modifiers(this.modState.getAsInt());
				this.listener.focusChanged(true);
			}
			case Sdl.EVENT_WINDOW_FOCUS_LOST -> {
				this.input.focus(false);
				// the context releases what the pads held (GaleContext.operatingSystemFocus): the values sent are forgotten here
				final SdlGamepads pads = this.gamepads;
				if (pads != null) {
					pads.focusLost();
				}
				this.listener.focusChanged(false);
			}
			case Sdl.EVENT_WINDOW_ENTER_FULLSCREEN, Sdl.EVENT_WINDOW_LEAVE_FULLSCREEN ->
				this.listener.fullScreenChanged(SdlWindow.fullScreenOf(type));
			case Sdl.EVENT_WINDOW_MOVED -> {
				this.centredPending = null;
				this.listener.moved(new Vector2f(data1, data2));
			}
			case Sdl.EVENT_WINDOW_DISPLAY_CHANGED -> {
				this.refreshMonitors();
				final int index = this.monitors.indexOf(data1);
				if (index >= 0) {
					this.listener.monitorChanged(index);
				}
			}
			case Sdl.EVENT_WINDOW_MINIMIZED -> {
				LOGGER.debug("SDL window minimised: nothing is presented");
				this.minimized = true;
			}
			case Sdl.EVENT_WINDOW_RESTORED, Sdl.EVENT_WINDOW_MAXIMIZED -> {
				if (this.minimized) {
					LOGGER.debug("SDL window restored");
				}
				this.minimized = false;
				this.readPixelSize();
				this.surfaceChanged();
				this.listener.exposed();
			}
			case Sdl.EVENT_WINDOW_EXPOSED -> this.listener.exposed();
			// the pixels of one coordinate changed: the pointer and the drops are placed with the new density
			case Sdl.EVENT_WINDOW_DISPLAY_SCALE_CHANGED -> this.surfaceChanged();
			default -> {
				// shown and hidden: nothing to do
			}
		}
	}

	/**
	 * The events of a drop from another program (lot S5.1), those that name this window: the data of an event is SDL's own memory,
	 * valid until the next poll, so its text is copied here.
	 */
	private void handleDrop(final int type, final MemorySegment current) {
		if (current.get(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID) != this.windowId) {
			return;
		}
		switch (type) {
			case Sdl.EVENT_DROP_BEGIN -> this.drop.begin();
			case Sdl.EVENT_DROP_POSITION -> this.drop.position(current.get(ValueLayout.JAVA_FLOAT, Sdl.DROP_X), current.get(ValueLayout.JAVA_FLOAT, Sdl.DROP_Y));
			case Sdl.EVENT_DROP_FILE -> this.drop.file(Sdl.utf8(current.get(ValueLayout.ADDRESS, Sdl.DROP_DATA)));
			case Sdl.EVENT_DROP_TEXT -> this.drop.text(Sdl.utf8(current.get(ValueLayout.ADDRESS, Sdl.DROP_DATA)));
			case Sdl.EVENT_DROP_COMPLETE -> this.drop.complete(current.get(ValueLayout.JAVA_FLOAT, Sdl.DROP_X), current.get(ValueLayout.JAVA_FLOAT, Sdl.DROP_Y));
			default -> {
			}
		}
	}

	/**
	 * The keyboard, text, pointer and wheel events of this window, read at the offsets of SDL's structures (doc/SDL_S1.md section
	 * 2.1) and given to {@link SdlInput}. The key code of a key event is never read: the layout is asked for the character.
	 */
	private void handleInput(final int type, final MemorySegment current) {
		final int target = current.get(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID);
		if (target != this.windowId) {
			if (!SdlWindow.isWindowlessMouseOfGrab(type, target, this.input.isGrabbed())) {
				if (type == Sdl.EVENT_KEY_DOWN || type == Sdl.EVENT_KEY_UP) {
					// the key is not ours, the state of the keyboard it tells is everyone's: a release dropped would leave it held
					this.input.keyState(current.get(ValueLayout.JAVA_INT, Sdl.KEY_SCANCODE), current.get(ValueLayout.JAVA_SHORT, Sdl.KEY_MOD) & 0xFFFF,
							type == Sdl.EVENT_KEY_DOWN);
				}
				this.foreignInput(type, target);
				return;
			}
			if (this.mouseFocus.lost()) {
				LOGGER.debug("SDL sends the mouse events of the grab without a window (it lost its mouse focus): they are taken, and its focus is given back");
			}
		}
		// the stamp of SDL, unless it is off SDL's clock (the raw motions of x11): then the reading (doc/SDL_S1.md, S1.6 fact 8)
		this.latency.stamped(current.get(ValueLayout.JAVA_LONG, Sdl.EVENT_TIMESTAMP), this.ticks.getAsLong());
		switch (type) {
			case Sdl.EVENT_KEY_DOWN, Sdl.EVENT_KEY_UP -> this.input.key(current.get(ValueLayout.JAVA_INT, Sdl.KEY_SCANCODE),
					current.get(ValueLayout.JAVA_SHORT, Sdl.KEY_MOD) & 0xFFFF, type == Sdl.EVENT_KEY_DOWN,
					current.get(ValueLayout.JAVA_BYTE, Sdl.KEY_REPEAT) != 0);
			case Sdl.EVENT_TEXT_INPUT -> this.input.text(Sdl.utf8(current.get(ValueLayout.ADDRESS, Sdl.TEXT_TEXT)));
			case Sdl.EVENT_MOUSE_MOTION -> {
				this.input.motion(current.get(ValueLayout.JAVA_FLOAT, Sdl.MOTION_X), current.get(ValueLayout.JAVA_FLOAT, Sdl.MOTION_Y),
						current.get(ValueLayout.JAVA_FLOAT, Sdl.MOTION_XREL), current.get(ValueLayout.JAVA_FLOAT, Sdl.MOTION_YREL));
			}
			case Sdl.EVENT_MOUSE_BUTTON_DOWN, Sdl.EVENT_MOUSE_BUTTON_UP -> {
				this.input.button(current.get(ValueLayout.JAVA_BYTE, Sdl.BUTTON_BUTTON) & 0xFF, type == Sdl.EVENT_MOUSE_BUTTON_DOWN,
						current.get(ValueLayout.JAVA_FLOAT, Sdl.BUTTON_X), current.get(ValueLayout.JAVA_FLOAT, Sdl.BUTTON_Y));
			}
			case Sdl.EVENT_MOUSE_WHEEL -> {
				this.input.wheel(current.get(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_Y), current.get(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_MOUSE_X),
						current.get(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_MOUSE_Y));
			}
			default -> {
				// the text being composed (no preview in gale), the change of keymap (the layout is asked at each key)
			}
		}
	}

	@Override
	public boolean usesIcons() {
		return true;
	}

	@Override
	public void setIcons(final List<BufferedImage> icons) {
		if (this.window == null || icons == null || icons.isEmpty()) {
			return;
		}
		if (!this.sdl().setWindowIcon(this.window, icons)) {
			LOGGER.warn("SDL_SetWindowIcon failed: {}", this.sdl().error());
		}
	}

	@Override
	public void setTitle(final String title) {
		if (this.window != null) {
			this.sdl().setWindowTitle(this.window, title);
		}
	}

	@Override
	public void setSize(final Vector2f size) {
		if (size == null || size.x() <= 0 || size.y() <= 0) {
			LOGGER.error("Invalid size requested: {}", size);
			return;
		}
		if (this.window == null) {
			return;
		}
		final Sdl sdl = this.sdl();
		// a full screen, maximized or minimized window is where the window system put it: nothing is looked at, nothing is moved
		final DisplayArea area = SdlPlacement.mayPlace(sdl.windowFlags(this.window)) ? this.displayArea() : null;
		final boolean centred = area != null && this.wasCentred(area);
		if (sdl.setWindowSize(this.window, (int) size.x(), (int) size.y())) {
			if (area != null) {
				this.fitOnDisplay(area, (int) size.x(), (int) size.y(), centred);
			}
		} else {
			LOGGER.warn("SDL_SetWindowSize({}x{}) failed: {}", (int) size.x(), (int) size.y(), sdl.error());
		}
	}

	/** The display a window is on, the bounds of it and their usable part (without the taskbar), read once for a resize. */
	private record DisplayArea(int[] bounds, int[] usable) {
	}

	/** The display of the window, null when SDL does not say. */
	private DisplayArea displayArea() {
		final Sdl sdl = this.sdl();
		final int display = sdl.displayForWindow(this.window);
		final int[] bounds = display == 0 ? null : sdl.displayBounds(display);
		final int[] usable = display == 0 ? null : sdl.displayUsableBounds(display);
		return bounds == null || usable == null ? null : new DisplayArea(bounds, usable);
	}

	/**
	 * Whether the window sits at the centre of its display for its current size (before a resize): then it stays centred. Under x11 the
	 * size and the position SDL reports follow the events of the window system, which a second {@code setSize} may come before:
	 * {@link #centredPending}, what the last {@code setSize} decided, is used until an event of the window comes.
	 */
	private boolean wasCentred(final DisplayArea area) {
		if (this.centredPending != null) {
			return this.centredPending;
		}
		final Sdl sdl = this.sdl();
		final int[] size = sdl.windowSize(this.window);
		final int[] position = sdl.windowPosition(this.window);
		if (size == null || position == null) {
			return false;
		}
		return SdlPlacement.isCentred(position[0], position[1], size[0], size[1], sdl.windowBordersSize(this.window), area.bounds(), area.usable());
	}

	/**
	 * After a new size: a window that was centred is centred again in the usable bounds of its display (it was centred at its first size,
	 * the application sets the size of the player's settings right after); any other window is only kept inside those bounds (without the
	 * taskbar), decorations included. Where the window system lets no client place a window SDL refuses and nothing moves.
	 */
	private void fitOnDisplay(final DisplayArea area, final int width, final int height, final boolean wasCentred) {
		final Sdl sdl = this.sdl();
		final int[] borders = sdl.windowBordersSize(this.window);
		final int[] position;
		if (wasCentred) {
			position = SdlPlacement.centred(width, height, borders, area.usable());
		} else {
			final int[] current = sdl.windowPosition(this.window);
			if (current == null) {
				return;
			}
			position = SdlPlacement.clamped(current[0], current[1], width, height, borders, area.usable());
		}
		this.centredPending = wasCentred;
		if (!sdl.setWindowPosition(this.window, position[0], position[1])) {
			LOGGER.debug("SDL cannot place the window at {},{} after its new size ({}): it stays where the window system put it", position[0], position[1], sdl.error());
		}
	}

	@Override
	public void setPosition(final Vector2f position) {
		if (position != null && this.window != null) {
			this.sdl().setWindowPosition(this.window, (int) position.x(), (int) position.y());
		}
	}

	/**
	 * Centre the window on a monitor (lot S5.1): {@code SDL_SetWindowPosition} with the centred position of the display. A monitor that
	 * does not exist gives a warning and nothing moves; -1 is the primary one. Where the window system lets no client place a window
	 * (Wayland, with no position at all) SDL refuses and the window stays where the compositor put it, with one {@code DEBUG} line.
	 */
	@Override
	public void setMonitor(final int index) {
		if (this.window == null) {
			return;
		}
		if (index < -1 || (index >= 0 && this.monitors.displayOf(index) == 0)) {
			LOGGER.warn("The monitor {} does not exist ({} monitors): the window stays where it is", index, this.monitors.infos().size());
			return;
		}
		this.centreOn(index);
	}

	private void centreOn(final int index) {
		final int display = this.monitors.displayOf(index);
		final int position = Sdl.WINDOWPOS_CENTERED_MASK | display;
		if (!this.sdl().setWindowPosition(this.window, position, position)) {
			LOGGER.debug("SDL cannot place the window on the monitor {} ({}): it stays where the window system put it", index, this.sdl().error());
		}
	}

	/** The monitors as SDL says now (the displays added, removed or changed): read on the loop's thread, read by any. */
	private void refreshMonitors() {
		final Sdl sdl = this.sdl();
		final int[] ids = sdl.displays();
		final List<SdlMonitors.Display> displays = new ArrayList<>();
		if (ids != null) {
			for (final int id : ids) {
				final int[] bounds = sdl.displayBounds(id);
				if (bounds != null) {
					displays.add(new SdlMonitors.Display(id, sdl.displayName(id), bounds[0], bounds[1], bounds[2], bounds[3]));
				}
			}
		}
		this.monitors = new SdlMonitors(displays, sdl.primaryDisplay());
	}

	/** The index of the monitor the window is on, -1 when SDL does not say. */
	private int currentMonitorIndex() {
		return this.monitors.indexOf(this.sdl().displayForWindow(this.requireWindow()));
	}

	/**
	 * Show a shape of the cursor over the window (lot S5.1, doc/SDL_S5.md section 2.1): a cursor of SDL's theme, made at the first
	 * request and kept, the hidden cursor ({@link Cursor#none}), or one of the shapes drawn by {@link CursorImages}. A grabbed
	 * pointer stays hidden (SDL's relative mode): the shape asked is shown at the release. A shape SDL cannot make shows the
	 * default cursor, with one {@code DEBUG} line. The loop thread (the GUI thread of this window).
	 */
	@Override
	public void setCursor(final Cursor cursor) {
		if (cursor == null) {
			return;
		}
		this.requestedCursor = cursor;
		if (this.window == null || this.input == null || this.input.isGrabbed()) {
			return;
		}
		this.showCursor(cursor);
	}

	private void showCursor(final Cursor cursor) {
		final Sdl sdl = this.sdl();
		if (SdlCursors.system(cursor) == SdlCursors.HIDDEN) {
			if (!sdl.setCursorVisible(false)) {
				LOGGER.warn("SDL_HideCursor failed: {}", sdl.error());
			}
			return;
		}
		final int key = SdlWindow.cursorKey(cursor);
		if (!this.cursors.containsKey(key)) {
			final MemorySegment made = this.makeCursor(sdl, cursor);
			if (made.address() == 0) {
				LOGGER.debug("SDL cannot make the cursor {} ({}): the default cursor is shown", cursor, sdl.error());
			}
			this.cursors.put(key, made);
		}
		final MemorySegment shown = this.cursors.get(key);
		if (!sdl.setCursorVisible(true) || !sdl.setCursor(shown.address() != 0 ? shown : sdl.defaultCursor())) {
			LOGGER.warn("SDL_SetCursor({}) failed: {}", cursor, sdl.error());
		}
	}

	/** What the cursors made are kept by: the cursor of SDL, or for a drawn shape a number past them. */
	static int cursorKey(final Cursor cursor) {
		final int system = SdlCursors.system(cursor);
		return system >= 0 ? system : Sdl.SYSTEM_CURSOR_COUNT + (SdlCursors.glyph(cursor) == null ? 0 : SdlCursors.glyph(cursor).ordinal());
	}

	private MemorySegment makeCursor(final Sdl sdl, final Cursor cursor) {
		final int system = SdlCursors.system(cursor);
		if (system >= 0) {
			return sdl.createSystemCursor(system);
		}
		// the drawn shapes: SDL has none; the hands point from their middle, the arrows from their tip
		final CursorImages.Glyph glyph = SdlCursors.glyph(cursor);
		return sdl.createColorCursor(CursorImages.draw(glyph, SdlCursors.DRAWN_SIZE), CursorImages.hotspotX(glyph, SdlCursors.DRAWN_SIZE),
				CursorImages.hotspotY(glyph, SdlCursors.DRAWN_SIZE));
	}

	/** The present mode of the swapchain, made again at the next frame close (decision V11). */
	@Override
	public void setVsync(final boolean status) {
		this.vsync = status;
	}

	/**
	 * Whether an input event that does not name this window is ours all the same: a mouse event (motion, button, wheel) that names no
	 * window while the pointer is grabbed. In its relative mode SDL gives the raw motions to the window that has the keyboard focus, but
	 * names in every mouse event its mouse focus, which its x11 driver clears on a {@code LeaveNotify} even then (SDL 3.4.20,
	 * {@code SDL_x11events.c}): the events then name no window, and the aim would be dead until the grab is taken again
	 * (doc/SDL_S1.md section 7, the trial of 2026-12-12). This window is the only one of SDL.
	 * @param type the type of the event
	 * @param eventWindowId the window it names
	 * @param grabbed whether the pointer is grabbed
	 * @return true to take it
	 */
	static boolean isWindowlessMouseOfGrab(final int type, final int eventWindowId, final boolean grabbed) {
		return grabbed && eventWindowId == 0 && type >= Sdl.EVENT_MOUSE_MOTION && type <= Sdl.EVENT_MOUSE_WHEEL;
	}

	/**
	 * An input event of another window, or of none, is dropped: a DEBUG line at the first one and at each power of ten, so that a trial
	 * says whether SDL still sent the inputs that did not come (the keys, the text and the mouse; the other events of the range name no
	 * window).
	 */
	private void foreignInput(final int type, final int target) {
		final boolean mouse = type >= Sdl.EVENT_MOUSE_MOTION && type <= Sdl.EVENT_MOUSE_WHEEL;
		if (!mouse && type != Sdl.EVENT_KEY_DOWN && type != Sdl.EVENT_KEY_UP && type != Sdl.EVENT_TEXT_INPUT) {
			return;
		}
		this.foreignInputs++;
		if (LOGGER.isDebugEnabled() && SdlWindow.isPowerOfTen(this.foreignInputs)) {
			LOGGER.debug("SDL input event 0x{} for the window {}, not this one ({}): dropped ({} so far; the pointer is {})", Integer.toHexString(type),
					target, this.windowId, this.foreignInputs, this.input.isGrabbed() ? "grabbed" : "free");
		}
	}

	/** 1, 10, 100... */
	static boolean isPowerOfTen(final long value) {
		long rest = value;
		while (rest >= 10 && rest % 10 == 0) {
			rest /= 10;
		}
		return rest == 1;
	}

	/**
	 * Give SDL its mouse focus back once it lost it while the pointer is grabbed ({@link #isWindowlessMouseOfGrab}): without it SDL also
	 * drops the buttons (its XInput2 path ignores the button of a device for a window that is not its mouse focus) and shows its default
	 * cursor. SDL offers one way: its relative mode set again, which takes the window of the keyboard focus as its mouse focus when it
	 * turns on. Turning it off and on flushes the motions waiting in SDL's queue: the events still queued are served first. When it is
	 * due is {@link MouseFocus}'s (at most once a second; the events without a window are taken meanwhile all the same).
	 */
	private void giveMouseFocusBack() {
		if (!this.mouseFocus.due(this.input.isGrabbed(), this.window != null)) {
			return;
		}
		final Sdl sdl = this.sdl();
		// what is queued is served before the flush (a bound: a mouse that never stops does not hold the loop here)
		int served = 0;
		while (served < SdlWindow.MOUSE_FOCUS_DRAIN_MAX && sdl.pollEvent(this.event)) {
			this.handle(this.event);
			served++;
		}
		if (served > 0 && this.frames != null) {
			// Served as the loop serves its own events, so that the drain leaves nothing the loop would not: the actions the drained
			// inputs posted run now (not at the next event or deadline), and run before inputsDelivered counts those inputs delivered;
			// a wake-up event the drain caught has reset wakePending, and the actions another thread posted before it are run by this
			// call, as the loop does after any event. Not re-posting the wake: the actions it stood for are done.
			this.frames.processEvents();
		}
		this.mouseFocus.givenBack();
		if (!sdl.setWindowRelativeMouseMode(this.window, false)) {
			LOGGER.warn("SDL_SetWindowRelativeMouseMode(false) failed: {} (SDL's mouse focus stays lost, the buttons may not come)", sdl.error());
			return;
		}
		if (!sdl.setWindowRelativeMouseMode(this.window, true)) {
			LOGGER.warn("SDL_SetWindowRelativeMouseMode(true) failed: {} (the pointer is free)", sdl.error());
			this.input.grab(false);
			return;
		}
		LOGGER.debug("SDL's mouse focus given back: its relative mode set again");
	}

	@Override
	public void setFullScreen(final boolean status) {
		if (this.window == null) {
			LOGGER.warn("Full screen {} asked of an SDL window that is not open: nothing changes", status ? "on" : "off");
			return;
		}
		if (this.sdl().setWindowFullscreen(this.window, status)) {
			LOGGER.info(status ? "SDL window full screen on (borderless, the size of the desktop)" : "SDL window full screen off");
			// accepted: the window manager answers with an enter or leave event, which says what it did (it may differ)
			this.listener.fullScreenChanged(status);
		} else {
			LOGGER.warn("SDL_SetWindowFullscreen({}) failed: {} (the window keeps its state)", status, this.sdl().error());
		}
	}

	/**
	 * The pointer grab of the game: SDL's relative mouse mode (the cursor hidden and confined, raw deltas, doc/SDL_S1.md Q-S1-2). SDL
	 * may refuse (a compositor without the protocols): a warning, and the pointer stays free.
	 */
	@Override
	public void grabPointer(final boolean status) {
		if (this.window == null || this.input.isGrabbed() == status) {
			return;
		}
		if (!this.sdl().setWindowRelativeMouseMode(this.window, status)) {
			LOGGER.warn("SDL_SetWindowRelativeMouseMode({}) failed: {} (the pointer stays {}; try SDL_VIDEO_DRIVER=x11 on a compositor without the relative pointer)",
					status, this.sdl().error(), status ? "free" : "grabbed");
			// the mode did not change: neither does what the translator believes
			return;
		}
		this.input.grab(status);
		if (!status && this.requestedCursor != null) {
			// the pointer is back: the shape the application asked meanwhile shows again
			this.showCursor(this.requestedCursor);
		}
	}

	/** The grab asked, and granted by SDL. */
	@Override
	public boolean isPointerGrabbed() {
		return this.input != null && this.input.isGrabbed();
	}

	/**
	 * The text input of SDL ({@code SDL_StartTextInput}): the characters of the focused window then come from SDL as text (dead keys,
	 * composition, input methods), as ewol's text fields ask with {@code keyboardShow()}.
	 */
	@Override
	public void textInput(final boolean status) {
		if (this.window == null) {
			return;
		}
		if (status) {
			if (this.sdl().startTextInput(this.window)) {
				this.input.textMode(true);
			} else {
				LOGGER.warn("SDL_StartTextInput failed: {} (the characters come from the keys)", this.sdl().error());
			}
			return;
		}
		if (!this.sdl().stopTextInput(this.window)) {
			LOGGER.warn("SDL_StopTextInput failed: {}", this.sdl().error());
		}
		this.input.textMode(false);
	}

	/** The family of the keyboard layout as SDL maps the keys now: read on the loop's thread, read by any. */
	private void refreshKeyboardLayout() {
		final Sdl sdl = this.sdl();
		try {
			this.keyboardLayout = KeyboardLayouts.detect((scancode, mod) -> sdl.keyFromScancode(scancode, mod, false));
		} catch (final RuntimeException e) {
			LOGGER.debug("The keyboard layout could not be read: {}", e.toString());
			this.keyboardLayout = KeyboardLayout.UNKNOWN;
		}
		LOGGER.debug("Keyboard layout: {}", this.keyboardLayout);
	}

	/** The family of the keyboard layout: the snapshot of the loop's thread, any thread (unknown before the window is open). */
	@Override
	public KeyboardLayout keyboardLayout() {
		return this.keyboardLayout;
	}

	/** The monitors, the primary one first: the snapshot of the loop's thread, any thread (empty before the window is open). */
	@Override
	public List<MonitorInfo> monitors() {
		return this.monitors.infos();
	}

	/** Destroy the window, leave SDL's video and, for the last window, quit SDL; once. The surface was destroyed with the device before. */
	@Override
	public void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		if (this.clipboard != null) {
			ClipBoard.remove(this.clipboard);
			this.clipboard = null;
		}
		synchronized (this.wakeLock) {
			this.wakeOpen = false;
		}
		// what the OpenGL backend gives back while the context is still there
		for (final Runnable action : this.closeActions) {
			try {
				action.run();
			} catch (final RuntimeException | Error ex) {
				LOGGER.warn("An action at the closing of the OpenGL window failed", ex);
			}
		}
		this.closeActions.clear();
		if (this.glContext != null) {
			// before the window: the context is made on it
			this.library.glDestroyContext(this.glContext);
			this.glContext = null;
		}
		if (this.library != null) {
			// the cursors go with the window: SDL puts its default one back for the one that was shown
			for (final MemorySegment cursor : this.cursors.values()) {
				if (cursor.address() != 0) {
					this.library.destroyCursor(cursor);
				}
			}
		}
		this.cursors.clear();
		if (this.window != null) {
			this.library.destroyWindow(this.window);
			this.window = null;
		}
		if (this.gamepads != null) {
			// the pads opened by this window, then its share of the subsystem
			this.gamepads.closeAll();
			this.gamepads = null;
			this.library.quitSubSystem(Sdl.INIT_GAMEPAD);
		}
		if (this.library != null) {
			this.library.quitSubSystem(Sdl.INIT_VIDEO);
			// the last window out shuts SDL down
			Sdl.windowClosed(this.library);
		}
		if (this.arena != null) {
			this.arena.close();
			this.arena = null;
		}
	}
}
