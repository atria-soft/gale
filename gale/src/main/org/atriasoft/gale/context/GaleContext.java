package org.atriasoft.gale.context;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Dimension2f;
import org.atriasoft.etk.ThreadAbstract;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.util.AutoUnLock;
import org.atriasoft.gale.Fps;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.Orientation;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.diag.FramePerf;
import org.atriasoft.gale.gamepad.Gamepad;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.gamepad.GamepadListener;
import org.atriasoft.gale.gamepad.GamepadRegistry;
import org.atriasoft.gale.gamepad.GamepadState;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.platform.Platform;
import org.atriasoft.gale.platform.Platforms;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameCapture;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.resource.ResourceManager;
import org.atriasoft.gale.window.pick.OneShot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

interface ActionToDoInAsyncLoop {
	void run(GaleContext context);
}

enum ApplicationState {
	UNDEFINED, CREATE, RUNNING, DIED
}

public abstract class GaleContext {
	static final Logger LOGGER = LoggerFactory.getLogger(GaleContext.class);
	protected static final int MAX_MANAGE_INPUT = 15;
	private static final String STATIC_ID_RESIZE = "010__RESIZE";
	private static final String STATIC_ID_REDRAW_ALL = "0100__REDRAW_ALL";
	private static GaleContext globalContext = null;
	// return true if a flush is needed
	private static int countMemeCheck = 0;

	/**
	 * From everyware in the program, we can get the context inteface.
	 * @return current reference on the instance.
	 * @note For test create a ``` new GaleContextTest()``` ... this permit to run some test...
	 */
	public static GaleContext getContext() {
		return GaleContext.globalContext;
	}

	public static void setContext(final GaleContext context) {
		GaleContext.globalContext = context;
	}

	/** The thread that made this context, and the name it had: {@link #detachFromCaller()} gives it back. */
	private final Thread callerThread = Thread.currentThread();
	private final String callerThreadName = this.callerThread.getName();

	protected ThreadAbstract periodicThread;
	protected GaleApplication application; //!< Application handle
	protected ApplicationState applicationState = ApplicationState.UNDEFINED; // state of the application
	private final CommandLine commandLine = new CommandLine(); //!< Start command line information;
	private final ResourceManager resourceManager = new ResourceManager(); //!< global resources Manager
	// simulation area:
	private long previousDisplayTime; // this is to limit framerate ... in case...
	/** What the application asks of the periodic statistics ({@link #setStatsEnabled(boolean)}). */
	private volatile boolean statsAsked = false;
	/** The statistics were measured at the last turn of the loop. Render thread. */
	private boolean statsRunning = false;
	/** The frame limit and the state of the device it follows (the vertical sync, the display), as one value: the loop reads it every frame. */
	private final Object pacingLock = new Object();
	private volatile FramePacing framePacing = FramePacing.of(FrameLimit.display(), false, 0.0);
	/** Whether the frame monitor was told the pacing (guarded by {@link #pacingLock}): the first call tells it, even when the state is the initial one. */
	private boolean pacingTold = false;

	private final Lock msgSystemAsyncLock = new ReentrantLock();
	private final MessageSystem msgSystemAsync = new MessageSystem();
	private final MessageSystem msgSystemGui = new MessageSystem();
	private final Fps fpsSystemEvent = new Fps("SystemEvent", true);
	private final Fps fpsSystemContext = new Fps("SystemContext", true);
	private final Fps fpsSystem = new Fps("System", true);
	private final Fps fpsFlush = new Fps("Flush", true);
	protected Vector2f windowsSize = Vector2f.ZERO; //!< current size of the system
	protected volatile boolean fullscreen = false;
	/** Whether the window has the keyboard focus, as of the last turn of the loop (true until the window says otherwise). */
	private volatile boolean focused = true;
	private final List<Consumer<Boolean>> focusListeners = new CopyOnWriteArrayList<>();
	/** The gamepads of the window, changed on the thread of the application, read from any thread. */
	private final GamepadRegistry gamepads = new GamepadRegistry();
	/** Hands the gamepads to the application (none yet: the state moves all the same). */
	private final GamepadListener gamepadDispatch = new GamepadListener() {
		@Override
		public void gamepadAdded(final Gamepad pad) {
			final GaleApplication appl = getApplication();
			if (appl != null) {
				appl.onGamepadAdded(pad);
			}
		}

		@Override
		public void gamepadRemoved(final Gamepad pad) {
			final GaleApplication appl = getApplication();
			if (appl != null) {
				appl.onGamepadRemoved(pad);
			}
		}

		@Override
		public void gamepadButton(final Gamepad pad, final GamepadButton button, final boolean down) {
			final GaleApplication appl = getApplication();
			if (appl != null) {
				appl.onGamepadButton(pad, button, down);
			}
		}

		@Override
		public void gamepadAxis(final Gamepad pad, final GamepadAxis axis, final float value) {
			final GaleApplication appl = getApplication();
			if (appl != null) {
				appl.onGamepadAxis(pad, axis, value);
			}
		}
	};
	protected Vector2f windowsPos = Vector2f.ZERO; //!< current top-left position of the window (absolute screen coords)
	protected int monitorIndex = -1; //!< current monitor index where the window is located, -1 if unknown
	// note: in the current mode, the management is not able to synchronize it good..
	private final boolean requestSynchronousProcessing = true; //!< this permit to process the event in the global GUI thread instead of the local processing thread.
	/** The render device of the window, null without one (an OpenGL context older than 4.5, a test that gives none). */
	private volatile RenderDevice renderDevice = null;
	/**
	 * The devices a lost context abandoned, closed later on the render thread ({@link #closeAbandonedDevices()}): a close after
	 * an abandon does nothing on OpenGL and the null device, and destroys a Vulkan device abandoned from another thread, whose
	 * objects only its render thread may destroy (RENDER_API.md section 2.1). Guarded by itself.
	 */
	private final List<RenderDevice> abandonedDevices = new ArrayList<>();
	/** The frame of the device gale is drawing, null between two frames. Render thread. */
	private Frame currentFrame = null;
	/** The window size last given to the device, 0 before. Render thread. */
	private int deviceWidth = 0;
	private int deviceHeight = 0;
	/** Set by {@link #stop(int)}: the backend ends the application at its next loop. */
	private volatile boolean stopRequested = false;
	private volatile int exitCode = 0;

	/**
	 * End of a context whose loop ran on the thread that made it (the headless window): that thread gets its name back, and
	 * the static context is cleared when it is this one. Nothing happens on another thread, nor for a context that something
	 * else replaced.
	 */
	protected final void detachFromCaller() {
		if (Thread.currentThread() != this.callerThread) {
			return;
		}
		this.callerThread.setName(this.callerThreadName);
		if (GaleContext.globalContext == this) {
			GaleContext.globalContext = null;
		}
	}

	public GaleContext(final GaleApplication application, final String[] args) {
		// set a basic
		this.application = application;
		this.applicationState = ApplicationState.CREATE;
		GaleContext.setContext(this);
		Thread.currentThread().setName("galeThread");
		if (this.application == null) {
			LOGGER.error("Can not start context with no Application ==> rtfm ...");
			throw new RuntimeException("Can not start context with no Application ==> rtfm ...");
		}
		this.commandLine.parse(args);
		final String stats = System.getProperty(Fps.PROPERTY);
		if (stats != null && !stats.isBlank() && Fps.enabled(stats, false) != Fps.enabled(stats, true)) {
			LOGGER.warn("-D{}={} is neither true nor false: ignored", Fps.PROPERTY, stats);
		}
		LOGGER.info(" == > Gale system init (BEGIN)");
		// create thread to manage real periodic event
		this.periodicThread = new PeriodicThread(this);

		// By default we set 2 themes (1 color and 1 shape ...) :
		//theme::setNameDefault("GUI", "shape/square/");
		//theme::setNameDefault("COLOR", "color/black/");

		// parse the debug level:
		//		for(int iii=0; iii<this.commandLine.size(); ++iii) {
		//			if (this.commandLine.get(iii) == "--gale-fps") {
		//				this.displayFps=true;
		//			} else if (    this.commandLine.get(iii) == "-h"
		//			            || this.commandLine.get(iii) == "--help"
		//			            || startwith(this.commandLine.get(iii), "--gale")) {
		//				LOGGER.print("gale - help : ");
		//				LOGGER.print("        --gale-fps");
		//				LOGGER.print("                Display the current fps of the display");
		//				LOGGER.print("        -h/--help");
		//				LOGGER.print("                Display this help");
		//				if (startwith(this.commandLine.get(iii), "--gale")) {
		//					LOGGER.error("gale unknow element in parameter: '" << this.commandLine.get(iii) << "'");
		//					// remove parameter ...
		//				} else {
		//					// this is a global help system does not remove it
		//					continue;
		//				}
		//			} else {
		//				continue;
		//			}
		//			this.commandLine.remove(iii);
		//			--iii;
		//		}
		//cout.setOutputFile(true);

		LOGGER.info("GALE v: {}", Gale.getVersion());
		forceOrientation(Orientation.screenAuto);
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				this.applicationState = ApplicationState.UNDEFINED;
				return;
			}
			appl.onCreate(context);
			appl.onStart(context);
			appl.onResume(context);
			this.applicationState = ApplicationState.RUNNING;
			// this is done at the end to perform a full ended rendering.
			context.requestUpdateSize();
		});

		// force a recalculation
		//requestUpdateSize();
		LOGGER.info(" == > Gale system init (END)");
	}

	/**
	 * Inform the Gui that we want to have a copy of the clipboard
	 * @param clipboardID ID of the clipboard (STD/SELECTION) only apear here
	 */
	public void clipBoardGet(final ClipboardList clipboardID) {
		// just transmit an event , we have the data in the system
		operatingSystemClipBoardArrive(clipboardID);
	}

	/**
	 * Inform the Gui that we are the new owner of the clipboard
	 * @param clipboardID ID of the clipboard (STD/SELECTION) only apear here
	 */
	public void clipBoardSet(final ClipboardList clipboardID) {
		// nothing to do, data is already copyed in the GALE clipborad center
	}

	/**
	 * force the screen orientation (availlable on portable elements ...
	 * @param orientation Selected orientation.
	 */
	public final void forceOrientation(final Orientation orientation) {
		postActionToGui(context -> {
			context.forceOrientationThreadGUI(orientation);
		});
	}

	protected void forceOrientationThreadGUI(final Orientation orientation) {
		LOGGER.info("TODO: forceOrientation: not implemented");
	}

	/**
	 * Redraw all the windows
	 */
	public void forceRedrawAll() {
		if (this.application == null) {
			return;
		}
		if (this.windowsSize.equals(Vector2f.ZERO)) {
			return;
		}
		this.application.onResize(this.windowsSize);
	}

	// Called by Consumer
	public ActionToDoInAsyncLoop getAction() {
		return this.msgSystemAsync.getElementWait();
	}

	/**
	 * The services of the platform the game runs on: the same as {@link org.atriasoft.gale.Gale#platform()}.
	 * @return the platform, never null
	 */
	public Platform getPlatform() {
		return Platforms.current();
	}

	public GaleApplication getApplication() {
		return this.application;
		/*
		 * pb on this lock ...
		this.msgSystemAsyncLock.lock();
		try {
			return this.application;
		} finally {
			this.msgSystemAsyncLock.unlock();
		}
		*/
	}

	public CommandLine getCmd() {
		return this.commandLine;
	}

	/**
	 * Whether the window has the keyboard focus, as of the last turn of the loop. True until the window system says otherwise: a
	 * window that never reports it (headless) always has it.
	 * @return true when the window has the focus
	 */
	public boolean hasFocus() {
		return this.focused;
	}

	/**
	 * Listen to the focus of the window: called with {@code false} when it loses the keyboard focus (another window, Alt+Tab, a
	 * minimised window) and {@code true} when it gets it back, on the thread of the loop, before the next frame, once per change.
	 * An application that pauses on a lost focus subscribes to this and closes the subscription with its game.
	 * @param listener what to call, ignored when null
	 * @return the subscription, whose {@code close} stops the calls; it never throws
	 */
	public Platform.Subscription onFocusChange(final Consumer<Boolean> listener) {
		if (listener == null) {
			return () -> {
			};
		}
		this.focusListeners.add(listener);
		return () -> this.focusListeners.remove(listener);
	}

	/**
	 * The window system tells that the window gained or lost the keyboard focus. Queued for the loop: the listeners are called there,
	 * and only when the state changed. A loss first releases what the gamepads held ({@link GamepadRegistry#releaseAll}), pads
	 * staying plugged.
	 * @param status true when the window has the focus
	 */
	public void operatingSystemFocus(final boolean status) {
		postActionAsync(context -> {
			if (!status) {
				// SDL sends no gamepad event to a window without the focus: a button held across the switch would never be released
				try {
					context.gamepads.releaseAll(context.gamepadDispatch);
				} catch (final RuntimeException ex) {
					LOGGER.warn("The application failed on the release of the gamepads at the loss of the focus", ex);
				}
			}
			if (context.focused == status) {
				return;
			}
			LOGGER.debug("Receive MSG : FOCUS : {} ==> {}", context.focused, status);
			context.focused = status;
			for (final Consumer<Boolean> listener : context.focusListeners) {
				try {
					listener.accept(status);
				} catch (final RuntimeException ex) {
					LOGGER.warn("A listener of the focus of the window failed", ex);
				}
			}
		});
	}

	/**
	 * Whether the window is full screen, as the window reported it: it follows the window system (a refusal leaves it as it was, a
	 * change the user made through the window manager is seen), and changes a moment after {@link #setFullScreen}, not at the call.
	 * @return true when the window is full screen
	 */
	public boolean getFullScreen() {
		return this.fullscreen;
	}

	/**
	 * The Application request the current position of the windows.
	 * @return Turrent position of the Windows.
	 */
	public Vector2f getPos() {
		return this.windowsPos;
	}

	public ResourceManager getResourcesManager() {
		return this.resourceManager;
	}

	/**
	 * Give gale the render device of its window, made on the render thread with the context current (the backend does it
	 * once its context exists). From then on each frame gale draws is a frame of the device, and the resources released
	 * are cleaned up through its deferred destruction. Gale closes it at the end of the application. Render thread,
	 * between two frames.
	 * @param device the device, null to go back to none (the caller closes the one it had)
	 */
	public void setRenderDevice(final RenderDevice device) {
		if (this.currentFrame != null) {
			throw new IllegalStateException("setRenderDevice: frame " + this.currentFrame.index() + " is open");
		}
		closeAbandonedDevices();
		this.renderDevice = device;
		this.deviceWidth = 0;
		this.deviceHeight = 0;
		this.resourceManager.setRenderDevice(device);
	}

	/**
	 * Take the render device away (no frame of it comes any more): the resources released stop waiting for its frames.
	 * @return the device it had, null for none
	 */
	private RenderDevice detachRenderDevice() {
		final RenderDevice device = this.renderDevice;
		this.renderDevice = null;
		this.deviceWidth = 0;
		this.deviceHeight = 0;
		this.resourceManager.setRenderDevice(null);
		return device;
	}

	/**
	 * Close, on the render thread, the devices a lost context abandoned: nothing for OpenGL and the null device (closed already),
	 * the destruction of a Vulkan device abandoned from another thread. A failure is logged.
	 */
	private void closeAbandonedDevices() {
		final List<RenderDevice> abandoned;
		synchronized (this.abandonedDevices) {
			if (this.abandonedDevices.isEmpty()) {
				return;
			}
			abandoned = new ArrayList<>(this.abandonedDevices);
			this.abandonedDevices.clear();
		}
		for (final RenderDevice device : abandoned) {
			try {
				device.close();
			} catch (final RuntimeException ex) {
				LOGGER.error("An abandoned render device failed to close", ex);
			}
		}
	}

	/**
	 * The render device of the window.
	 * @return the device, null when the backend has none
	 */
	public RenderDevice getRenderDevice() {
		return this.renderDevice;
	}

	/**
	 * The frame of the render device being drawn: what a caller migrated to the render API records into, from
	 * {@link GaleApplication#onDraw}. Render thread.
	 * @return the frame, null outside a frame or without a device
	 */
	public Frame getFrame() {
		return this.currentFrame;
	}

	/**
	 * get the current windows size
	 * @return the current size ...
	 */
	public Vector2f getSize() {
		return this.windowsSize;
	}

	/**
	 * get all Keyboard event from the X system (like many time use of META)
	 * @param status "true" if all the event will be get, false if we want only ours.
	 */
	public final void grabKeyboardEvents(final boolean status) {
		postActionToGui(context -> {
			context.grabKeyboardEventsThreadGUI(status);
		});
	}

	protected void grabKeyboardEventsThreadGUI(final boolean status) {
		LOGGER.info("grabKeyboardEvents: NOT implemented ...");
	}

	/**
	 * get all Mouse/Touch events from the X system
	 * @param status "true" if all the event will be get, false if we want only ours.
	 * @param forcedPosition the position where the mouse might be reset at  every events ...
	 */
	public final void grabPointerEvents(final boolean status, final Vector2f forcedPosition) {
		postActionToGui(context -> {
			context.grabPointerEventsThreadGUI(status, forcedPosition);
		});
	}

	protected void grabPointerEventsThreadGUI(final boolean status, final Vector2f forcedPosition) {
		LOGGER.info("grabPointerEvents: NOT implemented ...");

	}

	/**
	 * The Application request that the Windows will be Hidden.
	 */
	public final void hide() {
		postActionToGui(context -> {
			context.hideThreadGUI();
		});
	}

	protected void hideThreadGUI() {
		LOGGER.info("hide: NOT implemented ...");
	}

	public boolean isGrabPointerEvents() {
		return false;
	}

	/**
	 * Hide the virtual keyboard (for touch system only)
	 */
	public final void keyboardHide() {
		postActionToGui(context -> {
			context.keyboardHideThreadGUI();
		});
	}

	protected void keyboardHideThreadGUI() {
		LOGGER.info("keyboardHide: NOT implemented ...");
	}

	/**
	 * Tell the window whether the drag of another program would be taken where the pointer is now (an answer to
	 * {@link GaleApplication#onExternalDrag}): the window system shows the pointer accordingly. A window that takes no drop
	 * ignores it.
	 * @param accept true when a drop there would be taken
	 */
	public final void acceptExternalDrop(final boolean accept) {
		postActionToGui(context -> {
			context.acceptExternalDropThreadGUI(accept);
		});
	}

	protected void acceptExternalDropThreadGUI(final boolean accept) {
		// no window: nothing to show
	}

	/**
	 * Whether {@link #pickScreenColor} can work on this platform (an eyedropper button is hidden when it cannot). Cheap, any
	 * thread. A {@code true} is not a promise: the pick can still end with {@link ColorPickResult#unsupported()}.
	 * @return true when worth offering
	 */
	public final boolean isScreenPickSupported() {
		return isScreenPickSupportedImpl();
	}

	/**
	 * Pick a color anywhere on the screen, not only in the application: the platform shows its picker (the portal of the
	 * desktop under Wayland, a capture of the screens with a magnifier elsewhere) and the user clicks a point. Callable from
	 * any thread, never blocks. {@code onResult} is called once, on the application queue (like the input events), with the
	 * color, a cancel, or why there is none ({@link ColorPickResult#unsupported()}, {@link ColorPickResult#failed(String)}).
	 * @param onResult receives the one result
	 * @return the handle that gives the pick up ({@link ColorPickHandle#cancel()} ends it with a cancel)
	 */
	public final ColorPickHandle pickScreenColor(final Consumer<ColorPickResult> onResult) {
		Objects.requireNonNull(onResult, "onResult");
		final OneShot once = new OneShot(result -> postActionAsync(context -> onResult.accept(result)));
		try {
			final ColorPickHandle handle = pickScreenColorImpl(once);
			return () -> {
				handle.cancel();
				once.accept(ColorPickResult.cancelled());
			};
		} catch (final RuntimeException ex) {
			LOGGER.warn("the pick of a color failed to start", ex);
			once.accept(ColorPickResult.failed(String.valueOf(ex.getMessage())));
			return ColorPickHandle.NONE;
		}
	}

	/**
	 * The platform side of {@link #isScreenPickSupported()}: no way to pick by default.
	 * @return true when a pick can be started
	 */
	protected boolean isScreenPickSupportedImpl() {
		return false;
	}

	/**
	 * The platform side of {@link #pickScreenColor}: start the pick and give the result to {@code onResult}, once, on any
	 * thread. The default has no way to pick.
	 * @param onResult receives the result
	 * @return the handle that gives the pick up
	 */
	protected ColorPickHandle pickScreenColorImpl(final Consumer<ColorPickResult> onResult) {
		onResult.accept(ColorPickResult.unsupported());
		return ColorPickHandle.NONE;
	}

	/**
	 * A drag from another program over the window (called by the window, on its thread): queued for the application.
	 * @param status where the drag stands
	 * @param pos where the pointer is, origin at the bottom-left of the surface
	 * @param data what it carries
	 */
	public void operatingSystemDrag(final DragStatus status, final Vector2f pos, final DropData data) {
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onExternalDrag(status, pos, data);
		});
	}

	/**
	 * display the virtual keyboard (for touch system only)
	 */
	public final void keyboardShow() {
		postActionToGui(context -> {
			context.keyboardShowThreadGUI();
		});
	}

	protected void keyboardShowThreadGUI() {
		LOGGER.info("keyboardShow: NOT implemented ...");
	}

	/**
	 * Open an URL on an eternal brother.
	 * @param url URL to open.
	 */
	public final void openURL(final String url) {
		postActionToGui(context -> {
			context.openURLThreadGUI(url);
		});
	}

	protected void openURLThreadGUI(final String url) {
		LOGGER.info("openURL: NOT implemented ...");
	}

	/**
	 * The current context is set in background (framerate is slowing down (max fps)/5 # 4fps)
	 */
	public void operatingSystemBackground() {
		// set the current interface :
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			LOGGER.info("operatingSystemBackground...");
			//		if (this.windowsCurrent != null) {
			//			this.windowsCurrent.onStateBackground();
			//		}
			// release the current interface :
		}
	}

	/**
	 * Call by the OS when a clipboard arrive to US (previously requested by a widget)
	 * @param clipboardID of the clipboard
	 */
	public void operatingSystemClipBoardArrive(final ClipboardList clipboardID) {
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl != null) {
				appl.onClipboardEvent(clipboardID);
			}
		});
	}

	public boolean operatingSystemDraw(final boolean displayEveryTime) {
		if (GaleContext.countMemeCheck++ >= 10 * 16) {
			GaleContext.countMemeCheck = 0;
		}
		LOGGER.trace("Call draw");
		final long currentTime = System.nanoTime();
		//LOGGER.warn("Time = " << currentTime << "         " << currentTime2);
		// TODO Review this ...
		// this is to prevent the multiple display at the a high frequency ...
		if (currentTime - this.previousDisplayTime < 8) {
			try {
				Thread.sleep(1);
			} catch (final InterruptedException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
			return false;
		}
		this.previousDisplayTime = currentTime;
		this.resourceManager.enterRenderThread();
		try {
			return drawWithContext(displayEveryTime);
		} finally {
			this.resourceManager.leaveRenderThread();
		}
	}

	/**
	 * {@link #operatingSystemDraw(boolean)} once the thread is marked as owning the OpenGL context.
	 * @param displayEveryTime draw even when nothing asks for it
	 */
	private boolean drawWithContext(final boolean displayEveryTime) {
		// the time of each frame and where it goes: the Perf: and Hitch: lines (doc/RUNTIME.md, "Diagnostics")
		final FramePerf perf = Diagnostics.perf();
		perf.turnBegin(frameBudgetNanos());
		// the periodic statistics, off by default: read once, so that a turn is measured as a whole
		final boolean stats = isStatsEnabled();
		if (stats && !this.statsRunning) {
			this.fpsSystemEvent.reset();
			this.fpsSystemContext.reset();
			this.fpsSystem.reset();
			this.fpsFlush.reset();
		}
		this.statsRunning = stats;
		// process the events
		if (stats) {
			this.fpsSystemEvent.tic();
		}
		boolean needRedraw = false;
		//! Event management section ...
		{
			// set the current interface:
			try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
				/*
				Lock the event processing

				Wait end of current processing

				Display ...

				Release the event processing

				*/
				if (this.application != null) {
					if (this.applicationState == ApplicationState.RUNNING) {
						// The platform (doc/PLATFORM_S2.md section 2.3): its writes applied, its callbacks read and its listeners told, on
						// this thread and before the application regenerates its display, so a pause the overlay opens shows in this
						// image. While its overlay is open an image is presented at each turn (no widget laid out again): the overlay
						// draws at the swap of the frame.
						final boolean overlayShown = Platforms.pump();
						// Redraw all needed elements
						perf.updateBegin();
						this.application.onRegenerateDisplay(this);
						perf.updateEnd();
						needRedraw = this.application.isDrawingNeeded() || overlayShown;
					} else {
						needRedraw = true;
					}
				}
				if (stats) {
					this.fpsSystemEvent.incrementCounter();
					this.fpsSystemEvent.toc();
				}
			}
		}
		boolean hasDisplayDone = false;
		//! drawing section:
		{
			if (stats) {
				this.fpsSystemContext.tic();
			}
			final boolean draw = needRedraw || displayEveryTime;
			perf.drawBegin();
			// A frame of the render device for each frame gale draws, none for a frame it skips (nothing to redraw): the
			// deferred destructions wait for the next one drawn. It begins before the uploads (it deletes what the frames
			// in flight no longer use) and closes after every draw of the frame.
			final Frame frame;
			try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
				frame = draw ? beginDeviceFrame() : null;
			}
			this.currentFrame = frame;
			try (frame) {
				if (draw) {
					//LOGGER.debug("  ==> real Draw");
					try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
						this.resourceManager.updateContext();
					}
					if (stats) {
						this.fpsSystemContext.incrementCounter();
					}
				}
				if (stats) {
					this.fpsSystemContext.toc();
					this.fpsSystem.tic();
				}
				if (this.application != null) {
					if (draw) {
						this.fpsSystem.incrementCounter();
						// set the current interface :
						try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
							if (this.applicationState == ApplicationState.RUNNING) {
								this.application.onDraw(this);
							}
						}
						hasDisplayDone = true;
					}
				}
				if (stats) {
					this.fpsSystem.toc();
					this.fpsFlush.tic();
				}
				if (hasDisplayDone) {
					//LOGGER.info("lklklklklk " << displayEveryTime);
					if (stats) {
						this.fpsFlush.incrementCounter();
					}
					// A capture asked for the next frame (reference images): read before the buffers are swapped.
					captureWindow(frame);
				}
				if (stats) {
					this.fpsFlush.toc();
				}
			} finally {
				this.currentFrame = null;
			}
			// the frame is closed: submitted, and presented under Vulkan (OpenGL swaps after this turn)
			perf.drawEnd(hasDisplayDone);
		}
		if (stats) {
			this.fpsSystemEvent.draw();
			this.fpsSystemContext.draw();
			this.fpsSystem.draw();
			this.fpsFlush.draw();
		}
		{
			// set the current interface:
			try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
				// while The Gui is drawing in OpenGl, we do some not realTime things
				this.resourceManager.updateContext();
				// TODO this.objectManager.cleanInternalRemoved();
				this.resourceManager.cleanInternalRemoved();
			}
		}
		return hasDisplayDone;
	}

	/**
	 * Open the frame of the render device for a frame gale draws: the device learns the window size first when it
	 * changed (it knows no size of 0: a window not sized yet keeps the one it had).
	 * @return the frame, null without a device
	 */
	private Frame beginDeviceFrame() {
		final RenderDevice device = this.renderDevice;
		if (device == null) {
			return null;
		}
		final int width = (int) this.windowsSize.x();
		final int height = (int) this.windowsSize.y();
		if (width > 0 && height > 0 && (width != this.deviceWidth || height != this.deviceHeight)) {
			device.setWindowSize(width, height);
			this.deviceWidth = width;
			this.deviceHeight = height;
		}
		return device.beginFrame();
	}

	/**
	 * Serve the frame captures asked for, through the frame of the device (read when it closes). Nothing while the window has no
	 * size, nor without a device.
	 * @param frame the frame of the device, null without one
	 */
	private void captureWindow(final Frame frame) {
		final int width = (int) this.windowsSize.x();
		final int height = (int) this.windowsSize.y();
		if (width <= 0 || height <= 0) {
			return;
		}
		if (frame != null) {
			FrameCapture.processPending(frame);
		}
	}

	/**
	 * The current context is set in foreground (framerate is maximum speed)
	 */
	public void operatingSystemForeground() {
		// set the current interface :
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			LOGGER.info("operatingSystemForeground...");

			//		if (this.windowsCurrent != null) {
			//			this.windowsCurrent.onStateForeground();
			//		}
		}
	}

	/**
	 * The OS inform that the Windows is now Hidden.
	 */
	public void operatingSystemHide() {
		postActionAsync(context -> {
			/*
			Application> appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onKeyboard(special,
			                 type,
			                 char,
			                 state);
			*/
			LOGGER.info("TODO: HIDE ... ");
		});
	}

	/**
	 * The OS inform that the current windows has change his position.
	 * @param pos New position of the Windows.
	 */
	public void operatingSystemMove(final Vector2f pos) {
		if (this.windowsPos != null && this.windowsPos.isEqual(pos)) {
			return;
		}
		postActionAsync(context -> {
			LOGGER.debug("Receive MSG : THREADMOVE : {} ==> {}", context.windowsPos, pos);
			context.windowsPos = pos;
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onMovePosition(context.windowsPos);
		});
	}

	/**
	 * The OS inform that the current windows has changed monitor (because the user dragged it
	 * across screens, or because the monitor configuration changed).
	 * @param newMonitorIndex new monitor index (0-based) where the window is now located.
	 */
	public void operatingSystemMonitorChange(final int newMonitorIndex) {
		if (this.monitorIndex == newMonitorIndex) {
			return;
		}
		postActionAsync(context -> {
			LOGGER.debug("Receive MSG : MONITOR_CHANGE : {} ==> {}", context.monitorIndex, newMonitorIndex);
			context.monitorIndex = newMonitorIndex;
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onMonitorChange(newMonitorIndex);
		});
	}

	/**
	 * The OS inform that the openGL ext has been destroy  == > use to automaticly reload the texture and other thinks ...
	 */
	public void operatingSystemOpenGlContextDestroy() {
		// The device went with the context: detached and abandoned, not closed (no OpenGL call on a lost context, a new one may
		// be current already); its listeners are removed. The resources forget their OpenGL names, the released ones are
		// cleaned up now. A backend that makes a new context gives a new device.
		final RenderDevice device = detachRenderDevice();
		if (device != null) {
			device.abandon();
			// this may be another thread than the render thread: the close a Vulkan device still owes comes from there, later
			synchronized (this.abandonedDevices) {
				this.abandonedDevices.add(device);
			}
		}
		this.resourceManager.contextHasBeenDestroyed();
	}

	/**
	 * The OS inform that the current windows has change his size.
	 * @param size new size of the windows.
	 */
	public void operatingSystemResize(final Vector2f size) {
		LOGGER.debug("Resize request={} previous={}", size, this.windowsSize);
		if (this.windowsSize.equals(size)) {
			return;
		}
		postActionAsync(GaleContext.STATIC_ID_RESIZE, context -> {
			LOGGER.debug("Receive MSG : THREAD_RESIZE : {} ==> {}", context.windowsSize, size);
			context.windowsSize = size;
			Dimension2f.setPixelWindowsSize(context.windowsSize);
			final GaleApplication tmpAppl = context.getApplication();
			if (tmpAppl != null) {
				tmpAppl.onResize(context.windowsSize);
			}
			// call application inside ..
			context.forceRedrawAll();
		});
	}

	/**
	 * The current context is resumed
	 */
	public void operatingSystemResume() {
		// set the current interface :
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			LOGGER.info("operatingSystemResume...");
			this.previousDisplayTime = System.currentTimeMillis();
			// TODO this.objectManager.timeCallResume(this.previousDisplayTime);
			//		if (this.windowsCurrent != null) {
			//			this.windowsCurrent.onStateResume();
			//		}
		}
	}

	public void operatingSystemSetInput(
			final KeySpecial special,
			final KeyType type,
			final KeyStatus status,
			final int pointerID,
			final Vector2f pos) {
		LOGGER.trace("Position motion: {}", pos);
		// The keys held now: the backend keeps changing its own object, the event is handled later.
		final KeySpecial held = new KeySpecial(special);
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onPointer(held, type, pointerID, pos, status);
		});
	}

	public void operatingSystemsetKeyboard(
			final KeySpecial special,
			final KeyKeyboard type,
			final KeyStatus state,
			final boolean isARepeateKey) {
		operatingSystemsetKeyboard(special, type, state, isARepeateKey, (char) 0);
	}

	public void operatingSystemsetKeyboard(
			final KeySpecial special,
			final KeyKeyboard type,
			final KeyStatus state,
			final boolean isARepeateKey,
			final Character charValue) {
		// A held key: one down, then downRepeat for each repeat, then one up at the real release. A repeat is never a
		// release: an up flagged as repeat stays an up (upRepeat is no longer sent).
		final KeyStatus sent = isARepeateKey && state == KeyStatus.down ? KeyStatus.downRepeat : state;
		operatingSystemsetKeyboard2(special, type, sent, charValue);
	}

	public void operatingSystemsetKeyboard2(
			final KeySpecial special,
			final KeyKeyboard type,
			final KeyStatus state,
			final Character charValue) {
		// The keys held now: the backend keeps changing its own object, the event is handled later.
		final KeySpecial held = new KeySpecial(special);
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onKeyboard(held, type, charValue, state);
		});
	}

	/**
	 * The window says a gamepad was plugged. Handled on the thread of the application, like the keyboard: the list and the
	 * states ({@link #getGamepads()}, {@link #getGamepadState(int)}) move there, just before the application hears it.
	 * @param device the number the window gives the pad
	 * @param name the name the system gives it
	 */
	public void operatingSystemGamepadAdded(final long device, final String name) {
		postActionAsync(context -> context.gamepads.add(device, name, context.gamepadDispatch));
	}

	/**
	 * The window says a gamepad was unplugged: what it held is released first ({@link GamepadRegistry#remove}).
	 * @param device the number the window gave the pad
	 */
	public void operatingSystemGamepadRemoved(final long device) {
		postActionAsync(context -> context.gamepads.remove(device, context.gamepadDispatch));
	}

	/**
	 * The window says a button of a gamepad went down or up.
	 * @param device the number the window gave the pad
	 * @param button the button
	 * @param down true when pressed
	 */
	public void operatingSystemGamepadButton(final long device, final GamepadButton button, final boolean down) {
		postActionAsync(context -> context.gamepads.button(device, button, down, context.gamepadDispatch));
	}

	/**
	 * The window says an axis of a gamepad moved.
	 * @param device the number the window gave the pad
	 * @param axis the axis
	 * @param value its value, clamped to the range of the axis
	 */
	public void operatingSystemGamepadAxis(final long device, final GamepadAxis axis, final float value) {
		postActionAsync(context -> context.gamepads.axis(device, axis, value, context.gamepadDispatch));
	}

	/**
	 * The gamepads plugged now, as the application has heard of them (a pad whose plugging is still queued is not there yet).
	 * Any thread.
	 * @return a copy, by slot; empty without a pad or in a window that has none
	 */
	public List<Gamepad> getGamepads() {
		return this.gamepads.list();
	}

	/**
	 * What a gamepad holds now, as the application has heard of it. Any thread.
	 * @param id the {@link Gamepad#id()} of the pad
	 * @return a copy of its buttons and axes, null when no pad plugged has this id
	 */
	public GamepadState getGamepadState(final int id) {
		return this.gamepads.state(id);
	}

	/**
	 * The OS inform that the Windows is now visible.
	 */
	public void operatingSystemShow() {
		postActionAsync(context -> {
			/*
			Application> appl = context.getApplication();
			if (appl == null) {
				return;
			}
			appl.onKeyboard(special,
			                 type,
			                 char,
			                 state);
			*/
			LOGGER.info("TODO: SHOW ... ");
		});
	}

	/**
	 * The OS informs that the user asks to close the window: the application is
	 * asked ({@link GaleApplication#onKillDemand}) on the GUI thread; it ends
	 * itself with {@link GaleApplication#exit(int)}, the default behaviour.
	 */
	public void operatingSystemStop() {
		LOGGER.info("operatingSystemStop...");
		postActionAsync(context -> {
			final GaleApplication appl = context.getApplication();
			if (appl == null) {
				context.stop();
				return;
			}
			appl.onKillDemand(context);
		});
	}

	/**
	 * End of the application, called once by the backend on the GUI thread
	 * before the end of the process: the periodic thread stops, the window
	 * captures a device still owes are delivered ({@link RenderDevice#flushCaptures()}),
	 * the application is paused, stopped and destroyed ({@link GaleApplication#onPause},
	 * {@link GaleApplication#onStop}, {@link GaleApplication#onDestroy}), then the
	 * OpenGL objects of the resources it released are deleted (those that waited
	 * for the frames of the render device too: no frame comes any more), the
	 * render device is closed (and the devices a lost context abandoned) and the
	 * resource manager is closed.
	 * @param hasGlContext true when the OpenGL context is current on the caller
	 *            (the OpenGL objects can be deleted), false when it is lost (the
	 *            device is then abandoned: no call to the graphic API).
	 */
	protected void operatingSystemShutdown(final boolean hasGlContext) {
		if (this.applicationState == ApplicationState.DIED) {
			return;
		}
		LOGGER.info(" == > Gale system Un-Init (BEGIN)");
		// the last Perf: lines, the summary of the session
		Diagnostics.perf().sessionEnd();
		this.periodicThread.threadStop();
		if (hasGlContext) {
			this.resourceManager.enterRenderThread();
		}
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			final boolean wasRunning = this.applicationState == ApplicationState.RUNNING;
			this.applicationState = ApplicationState.DIED;
			final RenderDevice ending = this.renderDevice;
			final Frame open = this.currentFrame;
			if (hasGlContext && ending != null && open != null) {
				// A frame still open (the render loop did not finish it): closed here, so that the captures it holds are delivered before
				// onDestroy like the others (flushCaptures refuses to run inside a frame). The loop closing it later does nothing.
				LOGGER.warn("Frame {} is still open at the end of the application: closed before the window captures are delivered", open.index());
				try {
					open.close();
				} catch (final RuntimeException ex) {
					LOGGER.error("The render device failed to close the frame that was open at the end", ex);
				}
				this.currentFrame = null;
			}
			if (hasGlContext && ending != null) {
				// A backend that delivers the window captures late (Vulkan) delivers them now: before onDestroy (Frame.captureWindow).
				// The consumers run under the lock like the ones delivered by beginFrame (the render thread, as onDraw).
				try {
					ending.flushCaptures();
				} catch (final RuntimeException ex) {
					LOGGER.error("The render device failed to deliver the pending window captures", ex);
				}
			}
			final GaleApplication appl = this.application;
			if (appl != null && wasRunning) {
				runLifeCycle("onPause", () -> appl.onPause(this));
				runLifeCycle("onStop", () -> appl.onStop(this));
				runLifeCycle("onDestroy", () -> appl.onDestroy(this));
			}
			// The platform ends after onDestroy: what the last image unlocked leaves with it (never throws)
			Platforms.close();
			// No frame comes any more: what waits for the frames of the device is cleaned up by the updates below.
			final RenderDevice device = detachRenderDevice();
			if (hasGlContext) {
				// The resources released by onDestroy, and those their clean-up released.
				this.resourceManager.updateContext();
				this.resourceManager.updateContext();
				if (device != null) {
					// Its own objects and what it still had to delete, on the render thread with the context current.
					try {
						device.close();
					} catch (final RuntimeException ex) {
						LOGGER.error("The render device failed to close", ex);
					}
				}
			} else if (device != null) {
				// no context: nothing to delete, but its listeners go
				device.abandon();
			}
			// what a lost context abandoned: nothing for GL and the null device, the destruction a Vulkan device still owes
			closeAbandonedDevices();
			LOGGER.info("{} resources still alive at the end", this.resourceManager.getResourceCount());
			this.resourceManager.applicationExiting();
		} finally {
			this.resourceManager.leaveRenderThread();
		}
		LOGGER.info(" == > Gale system Un-Init (END)");
	}

	private static void runLifeCycle(final String name, final Runnable callback) {
		try {
			callback.run();
		} catch (final RuntimeException | Error ex) {
			LOGGER.error("The application failed in {} while closing", name, ex);
		}
	}

	/**
	 * The current context is suspended
	 */
	public void operatingSystemSuspend() {
		// set the current interface :
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			LOGGER.info("operatingSystemSuspend...");
			this.previousDisplayTime = 0;

			//		if (this.windowsCurrent != null) {
			//			this.windowsCurrent.onStateSuspend();
			//		}
		}
	}

	/**
	 * An action entered the GUI queue (any thread): a context whose loop sleeps outside of the queue wakes it up. Nothing by default.
	 */
	protected void guiActionQueued() {
	}

	protected void postActionAsync(final ActionToDoInAsyncLoop data) {
		if (this.requestSynchronousProcessing) {
			this.msgSystemGui.addElement(data);
			guiActionQueued();
		} else {
			this.msgSystemAsync.addElement(data);
		}
		//Later, when the necessary event happens, the thread that is running it calls notify() from a block synchronized on the same object.
	}

	protected void postActionAsync(final String uniqueID, final ActionToDoInAsyncLoop data) {
		if (this.requestSynchronousProcessing) {
			this.msgSystemGui.addElement(uniqueID, data);
			guiActionQueued();
		} else {
			this.msgSystemAsync.addElement(uniqueID, data);
		}
		//Later, when the necessary event happens, the thread that is running it calls notify() from a block synchronized on the same object.
	}

	protected void postActionToGui(final ActionToDoInAsyncLoop data) {
		this.msgSystemGui.addElement(data);
		guiActionQueued();
		//Later, when the necessary event happens, the thread that is running it calls notify() from a block synchronized on the same object.
	}

	/**
	 * Processing all the event arrived ... (commonly called in draw function)
	 */
	public void processEventsAsync(final Clock clock, final long time) {
		if (!this.msgSystemAsyncLock.tryLock()) {
			return;
		}
		try {
			int nbEvent = 0;
			while (this.msgSystemAsync.getSize() > 0) {
				LOGGER.trace("    [{}] event ...", nbEvent);
				nbEvent++;
				final ActionToDoInAsyncLoop func = this.msgSystemAsync.getElementWait();
				if (func == null) {
					continue;
				}
				func.run(this);
			}
		} catch (final Exception e) {
			LOGGER.error("Catch exception in main event Loop ...", e);
			throw e;
		} finally {
			this.msgSystemAsyncLock.unlock();
		}
	}

	/**
	 * Give the time to the application ({@link GaleApplication#onPeriod}) under the lock of the events and of the
	 * drawing: the GUI thread lays out and draws the widgets under this lock, a periodic call that changes them (a
	 * popup pushed, a text set) must not run at the same time. It waits for the lock, a busy GUI does not starve
	 * the timers; {@link PeriodicThread#threadStop()} interrupts the wait.
	 * @param clock Clock of the call.
	 * @param time Time of the call (ns).
	 * @throws InterruptedException when the periodic thread is stopped while it waits for the lock.
	 */
	public void processPeriodicAsync(final Clock clock, final long time) throws InterruptedException {
		this.msgSystemAsyncLock.lockInterruptibly();
		try {
			final GaleApplication appl = this.application;
			if (appl != null) {
				appl.onPeriod(clock, time);
			}
		} finally {
			this.msgSystemAsyncLock.unlock();
		}
		// The GUI thread only tries the lock (processEventsGui): an action posted by onPeriod (or while this call held the
		// lock) woke the loop, which found the lock busy and went back to sleep with the action still queued. Wake it again now that
		// the lock is free (nothing for a window whose loop does not sleep outside of the queue).
		if (this.msgSystemGui.getSize() > 0) {
			guiActionQueued();
		}
	}

	/**
	 * Process event in the GUI thread ==> prevent dead lock on the global GUI interface
	 */
	protected void processEventsGui() {
		if (!this.msgSystemAsyncLock.tryLock()) {
			return;
		}
		try {
			while (this.msgSystemGui.getSize() > 0) {
				final ActionToDoInAsyncLoop func = this.msgSystemGui.getElementWait();
				if (func == null) {
					continue;
				}
				func.run(this);
			}
		} catch (final Exception e) {
			LOGGER.error("Catch exception in main event Loop ...", e);
			throw e;
		} finally {
			this.msgSystemAsyncLock.unlock();
		}
	}

	/**
	 * Wait for GUI events with timeout. Returns immediately if events are pending,
	 * otherwise blocks until an event arrives or timeout expires.
	 * @param timeoutMs maximum time to wait in milliseconds
	 * @return true if there are events to process
	 */
	protected boolean waitForGuiEvent(final long timeoutMs) {
		return this.msgSystemGui.waitForEvent(timeoutMs);
	}

	//	gale::Context::~Context() {
	//		LOGGER.info(" == > Gale system Un-Init (BEGIN)");
	//		this.periodicThread.threadStart();
	//		getResourcesManager().applicationExiting();
	//		// TODO Clean the message list ...
	//		// set the current interface:
	//		lockContext();
	//		// clean all widget and sub widget with their resources:
	//		//this.objectManager.cleanInternalRemoved();
	//		// call application to uninit
	//		this.application.canDraw = false;
	//		this.application.onPause(*this);
	//		this.application.onStop(*this);
	//		this.application.onDestroy(*this);
	//		this.application.reset();
	//		// clean all messages
	//		this.msgSystem.clean();
	//		// internal clean elements
	//		//this.objectManager.cleanInternalRemoved();
	//		this.resourceManager.cleanInternalRemoved();
	//
	//		LOGGER.info("List of all widget of this context must be equal at 0 ==> otherwise some remove is missing");
	//		//this.objectManager.displayListObject();
	//		// Resource is an lower element as objects ...
	//		this.resourceManager.unInit();
	//		// now All must be removed !!!
	//		//this.objectManager.unInit();
	//		// release the current interface :
	//		unLockContext();
	//		LOGGER.info(" == > Gale system Un-Init (END)");
	//		if (this.simulationActive) {
	//			// in simulation case:
	//			this.simulationFile.close();
	//		}
	//	}
	/**
	 * The effective frame limit as it follows the device: the sleep of the loop and the budget the frames are judged against, for the
	 * limit, the vertical sync and the refresh rate of the display at the time they were taken.
	 * @param limit the limit asked
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 when unknown
	 * @param sleepNanos the frame time the loop sleeps to, 0 for no sleep limiter
	 * @param budgetNanos the frame time the loop is judged against, never 0
	 */
	private record FramePacing(FrameLimit limit, boolean vsync, double displayHertz, long sleepNanos, long budgetNanos) {
		static FramePacing of(final FrameLimit limit, final boolean vsync, final double displayHertz) {
			return new FramePacing(limit, vsync, displayHertz, limit.sleepNanos(vsync, displayHertz), limit.budgetNanos(vsync, displayHertz));
		}
	}

	/**
	 * The frame limit of the loop (default: {@link FrameLimit#display()}).
	 * @return the limit asked
	 */
	public FrameLimit getFrameLimit() {
		return this.framePacing.limit();
	}

	/**
	 * Set the frame limit of the loop: follow the display, none, or a fixed rate. Any thread; the effective rate follows the vertical sync
	 * and the display from then on ({@link FrameLimit}).
	 * @param limit the limit, not null
	 */
	public void setFrameLimit(final FrameLimit limit) {
		Objects.requireNonNull(limit, "limit");
		// the state is read and written under the one lock: the refresh of the display (render thread) must not undo this change
		synchronized (this.pacingLock) {
			final FramePacing current = this.framePacing;
			pace(limit, current.vsync(), current.displayHertz());
		}
	}

	/**
	 * The vertical sync and the refresh rate of the display changed: the effective frame limit and the frame monitor follow. The window
	 * says it when it opens, when the application changes the vertical sync and while it runs (the window may move to another display).
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when unknown
	 */
	void setDisplayPacing(final boolean vsync, final double displayHertz) {
		synchronized (this.pacingLock) {
			pace(this.framePacing.limit(), vsync, displayHertz > 1.0 ? displayHertz : 0.0);
		}
	}

	/** Under {@link #pacingLock}. The frame monitor is told at the first call, whether or not the state differs from the initial one. */
	private void pace(final FrameLimit limit, final boolean vsync, final double displayHertz) {
		final FramePacing current = this.framePacing;
		if (this.pacingTold && current.limit().equals(limit) && current.vsync() == vsync && current.displayHertz() == displayHertz) {
			return;
		}
		this.pacingTold = true;
		this.framePacing = FramePacing.of(limit, vsync, displayHertz);
		final String said = switch (limit.kind()) {
			case DISPLAY -> FramePerf.LIMIT_DISPLAY;
			case UNLIMITED -> FramePerf.LIMIT_UNLIMITED;
			case FIXED -> "";
		};
		tellFramePerf(vsync, displayHertz, said);
	}

	/**
	 * Tell the frame monitor what paces the frames now.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 when unknown
	 * @param limit how the monitor says the limit ({@link FramePerf#LIMIT_DISPLAY}, {@link FramePerf#LIMIT_UNLIMITED}, empty for a fixed one)
	 */
	void tellFramePerf(final boolean vsync, final double displayHertz, final String limit) {
		Diagnostics.perf().setPacing(vsync, displayHertz, limit);
	}

	/**
	 * The frame time the loop sleeps to, now.
	 * @return nanoseconds, 0 when the loop has no sleep limiter (the present paces it, or no limit)
	 */
	long framePaceNanos() {
		return this.framePacing.sleepNanos();
	}

	/**
	 * The time a frame should take, now: the sleep of the loop, else the refresh period of the display (60 images a second when it is
	 * unknown). Never 0.
	 * @return nanoseconds
	 */
	long frameBudgetNanos() {
		return this.framePacing.budgetNanos();
	}

	/**
	 * Print the periodic statistics of the loop (the times of its parts and its rate, about every ten seconds, on the standard
	 * output). Off by default. The system property {@code -Dgale.stats=true|false} wins over this call. Any thread.
	 * @param enabled true to print them
	 */
	public void setStatsEnabled(final boolean enabled) {
		this.statsAsked = enabled;
	}

	/**
	 * Whether the periodic statistics of the loop are printed: the property {@code gale.stats} when it is set, else what
	 * {@link #setStatsEnabled(boolean)} asked.
	 * @return true when they are
	 */
	public boolean isStatsEnabled() {
		return Fps.enabled(System.getProperty(Fps.PROPERTY), this.statsAsked);
	}

	/**
	 * Get the effective target frames per second: the fixed limit, or the rate of the display the frames follow (60 when it is unknown).
	 * With {@link FrameLimit#unlimited()} it is the rate the frames are judged against, not a limit.
	 * @return the target FPS
	 */
	public int getTargetFps() {
		return (int) Math.max(1L, Math.round(1e9 / frameBudgetNanos()));
	}

	/**
	 * Set a fixed frame limit (e.g. 60, 120): {@code setFrameLimit(FrameLimit.fixed(fps))}.
	 * @param fps the target FPS (clamped to 1-1000)
	 */
	public void setTargetFps(final int fps) {
		setFrameLimit(FrameLimit.fixed(fps));
	}

	/**
	 * Get the target frame time in milliseconds.
	 * @return the target frame time in ms (at least 1)
	 */
	public long getTargetFrameTimeMs() {
		return Math.max(1L, frameBudgetNanos() / 1_000_000L);
	}

	public void requestUpdateSize() {
		postActionAsync(this.STATIC_ID_REDRAW_ALL, context -> {
			//LOGGER.debug("Receive MSG : THREADRESIZE");
			context.forceRedrawAll();
		});
	}

	/**
	 * reset event management for the IO like Input ou Mouse or keyborad
	 */
	public void resetIOEvent() {
		// TODO this.input.newLayerSet();
	}

	/**
	 * Internal API to run the processing of the event loop ...
	 * @return The Exit value of the program
	 * @note INTERNAL API
	 */
	public abstract int run();

	/**
	 * set the cursor display type.
	 * @param newCursor selected new cursor.
	 */
	public final void setCursor(final Cursor newCursor) {
		postActionToGui(context -> {
			context.setCursorThreadGUI(newCursor);
		});
	}

	public void setCursorThreadGUI(final Cursor newCursor) {
		LOGGER.info("setCursor: NOT implemented ...");
	}

	/**
	 * The application asks for the fullscreen mode. The window may refuse: the state is not recorded here but when the window
	 * reports it ({@link #getFullScreen}).
	 * @param status status of the fullscreen mode.
	 */
	public final void setFullScreen(final boolean status) {
		postActionToGui(context -> context.setFullScreenThreadGUI(status));
	}

	/**
	 * The window is, or is no longer, full screen: what it asked for, or what the window manager did.
	 * @param status true when the window is full screen
	 */
	protected final void operatingSystemFullScreen(final boolean status) {
		if (this.fullscreen != status) {
			LOGGER.debug("The window is {} full screen", status ? "now" : "no longer");
			this.fullscreen = status;
		}
	}

	protected void setFullScreenThreadGUI(final boolean status) {
		LOGGER.info("setFullScreen: NOT implemented ...");
	}

	/**
	 * set the Icon of the program
	 * @param inputFile new filename icon of the current program.
	 */
	public final void setIcon(final Uri inputFile) {
		postActionToGui(context -> {
			context.setIconThreadGUI(inputFile);
		});
	}

	public void setIconThreadGUI(final Uri inputFile) {
		LOGGER.info("setIcon: NOT implemented ...");
	}

	/**
	 * The Application request that the current windows will change his position.
	 * @param pos New position of the Windows requested (top-left corner, absolute screen coordinates).
	 */
	public final void setPos(final Vector2f pos) {
		postActionToGui(context -> {
			context.setPosThreadGUI(pos);
		});
	}

	protected void setPosThreadGUI(final Vector2f pos) {
		LOGGER.info("setPos: NOT implemented ...");
	}

	/**
	 * Get the current monitor index where the window is located.
	 * @return monitor index, or -1 if unknown / not yet placed.
	 */
	public int getMonitorIndex() {
		return this.monitorIndex;
	}

	/**
	 * Get the list of available monitors (workspaces) on the system.
	 * Default implementation returns an empty list — backends override this.
	 * @return list of MonitorInfo entries, in order; index 0 is the primary monitor.
	 */
	public java.util.List<MonitorInfo> getMonitors() {
		return java.util.Collections.emptyList();
	}

	/**
	 * The family of the keyboard layout the operating system maps the keys to, as the window says it (what the physical keys Q, W, Y and
	 * Z type: lot S4W.1, the SDL window asks {@code SDL_GetKeyFromScancode}). Valid once the window is open, any thread; it follows a change of
	 * layout. A game uses it to preselect its movement keys, never to decide for the player.
	 * @return the family; {@link KeyboardLayout#UNKNOWN} when the window cannot tell (headless, another alphabet, no window yet)
	 */
	public KeyboardLayout getKeyboardLayout() {
		return KeyboardLayout.UNKNOWN;
	}

	/**
	 * The Application request that the current windows be moved to a specific monitor.
	 * The window keeps its current size and is centered on the target monitor.
	 * @param index Monitor index (0-based). Use -1 for system default / primary monitor.
	 */
	public final void setMonitor(final int index) {
		postActionToGui(context -> {
			context.setMonitorThreadGUI(index);
		});
	}

	protected void setMonitorThreadGUI(final int index) {
		LOGGER.info("setMonitor: NOT implemented ...");
	}

	/**
	 * The application request a change of his current size.
	 * @param size new Requested size of the windows.
	 */
	public final void setSize(final Vector2f size) {
		postActionToGui(context -> {
			context.setSizeThreadGUI(size);
		});
	}

	protected void setSizeThreadGUI(final Vector2f size) {
		LOGGER.info("setSize: NOT implemented ...");
	}

	/**
	 * set the new title of the windows
	 * @param title New desired title
	 */
	public final void setTitle(final String title) {
		postActionToGui(context -> {
			context.setTitleThreadGUI(title);
		});
	}

	/**
	 * set the new title of the windows
	 * @param title New desired title
	 */
	protected void setTitleThreadGUI(final String title) {
		LOGGER.info("setTitle: NOT implemented ...");
	}

	/**
	 * Wait for the vertical blank at each frame or not (RENDER_VULKAN.md decision V11), on the GUI thread; the property
	 * {@code gale.vsync} forces it ({@link org.atriasoft.gale.window.VsyncSetting}).
	 * @param status true to wait for the vertical blank
	 */
	public final void setVsync(final boolean status) {
		postActionToGui(context -> {
			context.setVsyncThreadGUI(status);
		});
	}

	protected void setVsyncThreadGUI(final boolean status) {
		LOGGER.info("setVsync: NOT implemented ...");
	}

	/**
	 * Enable or Disable the decoration on the Windows (availlable only on Desktop)
	 * @param status "true" to enable decoration / false otherwise
	 */
	public final void setWindowsDecoration(final boolean status) {
		postActionToGui(context -> {
			context.setWindowsDecorationThreadGUI(status);
		});
	}

	protected void setWindowsDecorationThreadGUI(final boolean status) {
		LOGGER.info("setWindowsDecoration: NOT implemented ...");
	}

	/**
	 * The Application request that the Windows will be visible.
	 */
	public void show() {
		postActionToGui(context -> {
			context.showThreadGUI();
		});
	}

	public void showThreadGUI() {
		LOGGER.info("show: NOT implemented ...");
	}

	/**
	 * StartProcessing (2nd thread).
	 * @note to call when all the Context is started
	 */
	public void start2ndThreadProcessing() {
		// set the current interface:
		try (AutoUnLock autoUnlock = AutoUnLock.lock(this.msgSystemAsyncLock)) {
			this.periodicThread.threadStart();
			try {
				Thread.sleep(1);
			} catch (final InterruptedException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		}
	}

	/**
	 * The application request that the Window will be killed (exit code 0).
	 */
	public void stop() {
		stop(0);
	}

	/**
	 * The application requests its end: at its next loop the backend closes it
	 * ({@link #operatingSystemShutdown(boolean)}) then ends the process with
	 * {@code code}.
	 * @param code Exit code of the process.
	 */
	public void stop(final int code) {
		LOGGER.info("Stop requested (exit code {})", code);
		this.exitCode = code;
		this.stopRequested = true;
		// a loop that sleeps outside of the queue (SDL) ends its wait now
		guiActionQueued();
	}

	/**
	 * Whether the application asked its end ({@link #stop(int)}).
	 * @return true once requested.
	 */
	public boolean isStopRequested() {
		return this.stopRequested;
	}

	/**
	 * Exit code given to {@link #stop(int)}.
	 * @return the exit code of the process.
	 */
	public int getExitCode() {
		return this.exitCode;
	}

}
