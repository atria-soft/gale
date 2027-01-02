package org.atriasoft.gale.window.headless;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.FrameDriver;
import org.atriasoft.gale.window.RenderSurface;
import org.atriasoft.gale.window.VulkanSurface;
import org.atriasoft.gale.window.WindowBackend;
import org.atriasoft.gale.window.WindowConfig;
import org.atriasoft.gale.window.WindowListener;
import org.atriasoft.gale.window.pick.OneShot;

/**
 * A window without a screen ({@code -Dgale.window=headless}, the default of the null backend; RENDER_API.md section 6): no
 * window, no input (a test plays the drags of other programs with {@link #simulateDrag}). Its surface has no graphic API for the null backend; for Vulkan it is a {@link VulkanSurface} that needs
 * no instance extension and makes no surface, so the device draws its window off screen (RENDER_VULKAN.md section 7:
 * {@code -Dgale.backend=vulkan -Dgale.window=headless} runs an application without an X server). Its loop runs on the thread
 * that calls {@link #run} (the GUI thread and the render thread of the application): the device is made first, then the events
 * and a frame when the application asks one, until it stops itself; then the application is closed and {@link #run} returns
 * its exit code, without ending the process. With the null backend an application runs in {@code mvn test}.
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

	/** The surface for Vulkan: no extension, no VkSurfaceKHR, the size of the window. */
	private final VulkanSurface vulkanSurface = new VulkanSurface() {
		@Override
		public RenderApi api() {
			return RenderApi.VULKAN;
		}

		@Override
		public boolean isValid() {
			return true;
		}

		@Override
		public void runWithContext(final Runnable work) {
			work.run();
		}

		@Override
		public List<String> instanceExtensions() {
			return List.of();
		}

		@Override
		public long createSurface(final MemorySegment instance) {
			return 0L;
		}

		@Override
		public Vector2i pixelSize() {
			final Vector2f current = HeadlessWindow.this.size;
			return new Vector2i((int) current.x(), (int) current.y());
		}

		@Override
		public boolean vsync() {
			return HeadlessWindow.this.vsync;
		}
	};

	private WindowListener listener;
	private RenderSurface surface;
	private String title = "";
	private Vector2f size = Vector2f.ZERO;
	private boolean pointerGrabbed = false;
	/** The cursor shape asked last: nothing is shown, a test reads it with {@link #cursor()}. */
	private volatile Cursor cursor = Cursor.arrow;
	private boolean fullScreen = false;
	/** The vertical sync asked: kept, nothing is presented. */
	private volatile boolean vsync = false;
	/** The answer of the application to a drag of another program ({@link #acceptDrop}). */
	private volatile boolean dropAccepted = true;
	/** Whether the window takes the pick of a color ({@link #simulatePickSupport}). */
	private volatile boolean pickSupported = false;
	/** The pick that waits for a test to answer it. */
	private final AtomicReference<OneShot> pendingPick = new AtomicReference<>();
	/** The last number given to a virtual gamepad ({@link #plugGamepad}). */
	private final AtomicLong lastGamepad = new AtomicLong();
	/** The virtual gamepads plugged now. */
	private final Set<Long> gamepads = ConcurrentHashMap.newKeySet();

	@Override
	public String name() {
		return HeadlessWindowProvider.NAME;
	}

	@Override
	public String describe() {
		return HeadlessWindowProvider.NAME + " (off screen)";
	}

	/** Off screen: nothing is shown. */
	@Override
	public boolean onScreen() {
		return false;
	}

	/**
	 * Open the window: its size is reported at once (the application gets it with its first events).
	 * @throws IllegalArgumentException for OpenGL: a headless window has no context to give
	 */
	@Override
	public void open(final WindowConfig config, final RenderApi api, final WindowListener windowListener) {
		if (api != RenderApi.NONE && api != RenderApi.VULKAN) {
			throw new IllegalArgumentException("the headless window has no surface for the render API " + api);
		}
		if (this.listener != null) {
			throw new IllegalStateException("the headless window is open already");
		}
		this.listener = Objects.requireNonNull(windowListener, "listener");
		this.surface = api == RenderApi.VULKAN ? this.vulkanSurface : HeadlessWindow.SURFACE;
		this.title = config.title();
		this.vsync = config.vsync();
		this.listener.placed(Vector2f.ZERO, -1);
		setSize(config.size());
	}

	@Override
	public RenderSurface surface() {
		return this.listener == null ? null : this.surface;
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
			driver.shutdown(this.surface);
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
	 * The vertical sync last set (kept only: nothing is presented).
	 * @return true when asked
	 */
	public boolean isVsync() {
		return this.vsync;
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
		if (this.listener != null) {
			this.listener.fullScreenChanged(status);
		}
	}

	/** Kept, and given to a Vulkan device by its surface; nothing is presented, so nothing changes. */
	@Override
	public void setVsync(final boolean status) {
		this.vsync = status;
	}

	@Override
	public void grabPointer(final boolean status) {
		this.pointerGrabbed = status;
	}

	/** Kept, nothing is shown: a test asks which shape the application wants ({@link #cursor()}). */
	@Override
	public void setCursor(final Cursor newCursor) {
		this.cursor = Objects.requireNonNull(newCursor, "cursor");
	}

	/**
	 * The cursor shape the application asked for last.
	 * @return the shape ({@link Cursor#arrow} until one is asked)
	 */
	public Cursor cursor() {
		return this.cursor;
	}

	/** Kept: a test reads the last answer with {@link #isDropAccepted()}. */
	@Override
	public void acceptDrop(final boolean accept) {
		this.dropAccepted = accept;
	}

	/**
	 * The answer of the application to the drag of another program, for where the pointer is.
	 * @return true when a drop there would be taken (true until the application answers)
	 */
	public boolean isDropAccepted() {
		return this.dropAccepted;
	}

	/**
	 * Act as a window system to which another program drags something (files from the file manager, a text): the
	 * application gets it as from a real window, through the queue of its GUI thread. A test calls, for a drop of files,
	 * {@code simulateDrag(ENTER, p, DropData.SOME_FILES)}, {@code OVER} as the pointer moves, then
	 * {@code simulateDrag(DROP, p, DropData.ofFiles(paths))} (or {@code LEAVE}).
	 * @param status where the drag stands
	 * @param position where the pointer is, origin at the bottom-left of the window
	 * @param data what it carries
	 * @throws IllegalStateException before the window is open
	 */
	public void simulateDrag(final DragStatus status, final Vector2f position, final DropData data) {
		if (this.listener == null) {
			throw new IllegalStateException("the headless window is not open");
		}
		if (status == DragStatus.ENTER) {
			this.dropAccepted = true;
		}
		this.listener.drag(Objects.requireNonNull(status, "status"), Objects.requireNonNull(position, "position"),
				Objects.requireNonNull(data, "data"));
	}

	/**
	 * Act as a system in which a gamepad is plugged: the application gets it as from the SDL window, through the queue of
	 * its GUI thread ({@code GaleApplication.onGamepadAdded}).
	 * @param name the name the system would give the pad
	 * @return the number of the pad in this window, for the other {@code simulateGamepad} calls and {@link #unplugGamepad}
	 * @throws IllegalStateException before the window is open
	 */
	public long plugGamepad(final String name) {
		final WindowListener open = openListener();
		final long device = this.lastGamepad.incrementAndGet();
		this.gamepads.add(device);
		open.gamepadAdded(device, name == null ? "" : name);
		return device;
	}

	/**
	 * Act as a system from which a gamepad is unplugged (the context releases what it held, as for SDL).
	 * @param device the number {@link #plugGamepad} gave
	 * @throws IllegalStateException before the window is open
	 * @throws IllegalArgumentException for a pad that is not plugged
	 */
	public void unplugGamepad(final long device) {
		final WindowListener open = openListener();
		if (!this.gamepads.remove(device)) {
			throw new IllegalArgumentException("no gamepad " + device + " is plugged in the headless window");
		}
		open.gamepadRemoved(device);
	}

	/**
	 * Press or release a button of a plugged gamepad.
	 * @param device the number {@link #plugGamepad} gave
	 * @param button the button
	 * @param down true to press, false to release
	 * @throws IllegalStateException before the window is open
	 * @throws IllegalArgumentException for a pad that is not plugged
	 */
	public void simulateGamepadButton(final long device, final GamepadButton button, final boolean down) {
		final WindowListener open = openListener();
		requirePlugged(device);
		open.gamepadButton(device, Objects.requireNonNull(button, "button"), down);
	}

	/**
	 * Move an axis of a plugged gamepad.
	 * @param device the number {@link #plugGamepad} gave
	 * @param axis the axis
	 * @param value its value, -1 to 1 for a stick axis, 0 to 1 for a trigger (the context clamps it, as for SDL)
	 * @throws IllegalStateException before the window is open
	 * @throws IllegalArgumentException for a pad that is not plugged
	 */
	public void simulateGamepadAxis(final long device, final GamepadAxis axis, final float value) {
		final WindowListener open = openListener();
		requirePlugged(device);
		open.gamepadAxis(device, Objects.requireNonNull(axis, "axis"), value);
	}

	/**
	 * Act as a system that gives the keyboard focus to the window or takes it away (a loss releases what the gamepads held,
	 * as under SDL).
	 * @param focused true when the window gets the focus
	 * @throws IllegalStateException before the window is open
	 */
	public void simulateFocus(final boolean focused) {
		openListener().focusChanged(focused);
	}

	private WindowListener openListener() {
		final WindowListener open = this.listener;
		if (open == null) {
			throw new IllegalStateException("the headless window is not open");
		}
		return open;
	}

	private void requirePlugged(final long device) {
		if (!this.gamepads.contains(device)) {
			throw new IllegalArgumentException("no gamepad " + device + " is plugged in the headless window");
		}
	}

	/** Whether a test made the window able to pick a color ({@link #simulatePickSupport}). */
	@Override
	public boolean canPickScreenColor() {
		return this.pickSupported;
	}

	/**
	 * Start a pick that a test answers: {@link #simulatePick}, {@link #simulatePickCancel} or {@link #simulatePickFailure}.
	 * Unsupported (answered at once) unless {@link #simulatePickSupport} turned the support on.
	 */
	@Override
	public ColorPickHandle pickScreenColor(final Consumer<ColorPickResult> onResult) {
		final OneShot once = new OneShot(onResult);
		if (!this.pickSupported) {
			once.accept(ColorPickResult.unsupported());
			return ColorPickHandle.NONE;
		}
		final OneShot previous = this.pendingPick.getAndSet(once);
		if (previous != null) {
			previous.accept(ColorPickResult.cancelled());
		}
		return () -> {
			this.pendingPick.compareAndSet(once, null);
			once.accept(ColorPickResult.cancelled());
		};
	}

	/**
	 * Make the window able, or not, to pick a color (not by default, so an application that offers a picker is not shown one
	 * in the tests that do not look at it).
	 * @param supported true to accept picks
	 */
	public void simulatePickSupport(final boolean supported) {
		this.pickSupported = supported;
	}

	/**
	 * Whether a pick waits for an answer.
	 * @return true between {@link #pickScreenColor} and its result
	 */
	public boolean isPickPending() {
		final OneShot current = this.pendingPick.get();
		return current != null && !current.isDone();
	}

	/**
	 * The user clicks a point: the pick under way gets this color.
	 * @param color the color of the point
	 * @throws IllegalStateException when no pick waits
	 */
	public void simulatePick(final Color color) {
		takePending().accept(ColorPickResult.picked(Objects.requireNonNull(color, "color")));
	}

	/**
	 * The user gives up (Escape, the picker of the system closed): the pick under way is cancelled.
	 * @throws IllegalStateException when no pick waits
	 */
	public void simulatePickCancel() {
		takePending().accept(ColorPickResult.cancelled());
	}

	/**
	 * The platform fails: the pick under way ends with a failure.
	 * @param message what went wrong
	 * @throws IllegalStateException when no pick waits
	 */
	public void simulatePickFailure(final String message) {
		takePending().accept(ColorPickResult.failed(message));
	}

	private OneShot takePending() {
		final OneShot current = this.pendingPick.getAndSet(null);
		if (current == null || current.isDone()) {
			throw new IllegalStateException("no color pick is waiting");
		}
		return current;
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
