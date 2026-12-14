package org.atriasoft.gale.window;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.ColorPickHandle;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.KeyboardLayout;
import org.atriasoft.gale.context.MonitorInfo;
import org.atriasoft.gale.render.RenderApi;

/**
 * A window system (RENDER_API.md section 6): SDL3 for the application, headless for the tests and the off-screen runs. Made by its
 * {@link WindowBackendProvider} (found by {@link java.util.ServiceLoader}, chosen by {@code -Dgale.window=NAME}), it opens the
 * window with the surface of one graphic API, sends the input events to a {@link WindowListener} and runs the loop that asks
 * a {@link FrameDriver} for the frames. It knows nothing of the render backend: the backend makes its device on
 * {@link #surface()}. The setters are called on the GUI thread of the window.
 */
public interface WindowBackend extends AutoCloseable {
	/**
	 * The name given to {@code -Dgale.window}.
	 * @return the name, lower case ({@code sdl}, {@code headless})
	 */
	String name();

	/**
	 * Open the window, once, on the thread that starts the application.
	 * @param config title, size and place asked by the application
	 * @param api the graphic API of the render backend: the window opens a surface for it
	 * @param listener receives the events of the window (input, size, place, close request)
	 * @throws IllegalArgumentException when the window has no surface for this API
	 */
	void open(final WindowConfig config, final RenderApi api, final WindowListener listener);

	/**
	 * What the render backend draws into.
	 * @return the surface, null before {@link #open}
	 */
	RenderSurface surface();

	/**
	 * Run the loop of the window: the events, a frame when one is due, until the application asks its end; then the
	 * application is closed ({@link FrameDriver#shutdown}) and the window with it.
	 * @param driver what draws the frames and ends the application
	 * @return the exit code, for a window that runs its loop on the calling thread; a window whose loop would run on another
	 *         thread returns 0 at once and ends the process itself (none does since the AWT window was removed)
	 */
	int run(final FrameDriver driver);

	/**
	 * Set the title.
	 * @param title the new title
	 */
	void setTitle(final String title);

	/**
	 * Whether the window shows an icon. Only then does gale render the icon file (an SVG costs the loading of batik): a window
	 * that answers false (headless) never gets images in its {@link WindowConfig} nor in {@link #setIcons}.
	 * @return true for a window that takes {@link #setIcons}, false by default
	 */
	default boolean usesIcons() {
		return false;
	}

	/**
	 * Change the icon of the window. The icon asked before the window opened is in {@link WindowConfig#icons()}. A window
	 * without an icon (headless) keeps the default, which does nothing.
	 * @param icons the images of the icon, smallest first ({@link WindowIcons}); empty gives back the default icon
	 */
	default void setIcons(final List<BufferedImage> icons) {
	}

	/**
	 * An action was posted to the GUI queue from a thread other than the one of the loop: a loop that sleeps in the event wait of
	 * its window system (SDL) must wake up and serve it. Called on any thread, the loop's own excluded; it must not block. A loop that
	 * waits on the queue itself (headless) has nothing to do: the default does nothing.
	 */
	default void wakeUp() {
	}

	/**
	 * Resize the window.
	 * @param size the new size, in pixels
	 */
	void setSize(final Vector2f size);

	/**
	 * Move the window.
	 * @param position its top-left corner, absolute screen coordinates; null is ignored
	 */
	void setPosition(final Vector2f position);

	/**
	 * Move the window to a monitor, centered on it.
	 * @param index the monitor, -1 for the default one
	 */
	void setMonitor(final int index);

	/**
	 * Wait for the vertical blank or not (RENDER_VULKAN.md decision V11): the swap interval of an OpenGL surface, the present
	 * mode of the Vulkan swapchain (made again at the next frame close). The caller applied {@link VsyncSetting} already. A
	 * window that presents nothing keeps it and nothing changes.
	 * @param status true to wait for the vertical blank
	 */
	default void setVsync(final boolean status) {
	}

	/**
	 * Show the window full screen or not. Never throws: a window that cannot do it logs why and keeps its state. The state is
	 * given to {@link WindowListener#fullScreenChanged} when it is reached (at once, or when the window system says so), never
	 * for a refusal.
	 * @param status true for full screen
	 */
	void setFullScreen(final boolean status);

	/**
	 * Start or stop the text input of the window system (lot S1): dead keys, composition and input methods, the virtual
	 * keyboard of a touch system. ewol asks for it when a text field takes the focus ({@code keyboardShow}) and gives it up
	 * when the field loses it ({@code keyboardHide}). A window that has nothing of the kind keeps its keys as they are.
	 * @param status true to start the text input
	 */
	default void textInput(final boolean status) {
	}

	/**
	 * Grab the pointer (hidden, its moves given relative to the center) or release it.
	 * @param status true to grab it
	 */
	void grabPointer(final boolean status);

	/**
	 * Show a shape of the mouse cursor over the window (on the GUI thread). A window with no cursor of its own (headless)
	 * keeps the default, which does nothing. A grabbed pointer stays hidden whatever the shape, which shows again at the
	 * release.
	 * @param cursor the shape
	 */
	default void setCursor(final Cursor cursor) {
	}

	/**
	 * Whether the application takes the drag of another program where the pointer is now (on the GUI thread): the window
	 * system shows the pointer accordingly (a copy, or a refusal) until the next answer. A window that takes no drop (headless) or
	 * cannot answer the source (SDL has no function for it: the pointer shows its own copy) keeps the default, which does nothing.
	 * @param accept true when a drop there would be taken
	 */
	default void acceptDrop(final boolean accept) {
	}

	/**
	 * Whether {@link #pickScreenColor} can work here: the platform has a way to pick a color anywhere on the screen. Cheap,
	 * callable from any thread. A window that has none keeps the default, false.
	 * @return true when a pick can be started
	 */
	default boolean canPickScreenColor() {
		return false;
	}

	/**
	 * Start the pick of a color anywhere on the screen (any thread, does not block): the user points at a pixel, and
	 * {@code onResult} gets the color, a cancel or a failure, once, on any thread (the context queues it for the
	 * application). A window with no way to pick answers {@link ColorPickResult#unsupported()} at once.
	 * @param onResult receives the one result
	 * @return the handle that gives the pick up
	 */
	default ColorPickHandle pickScreenColor(final Consumer<ColorPickResult> onResult) {
		onResult.accept(ColorPickResult.unsupported());
		return ColorPickHandle.NONE;
	}

	/**
	 * Whether the pointer is grabbed.
	 * @return true when grabbed
	 */
	boolean isPointerGrabbed();

	/**
	 * The window and its display in words for the {@code Session:} line of the journal (doc/RUNTIME.md, "Diagnostics"): the
	 * toolkit, its version and video driver, the refresh rate and the scale of the display. Render thread, once the window is
	 * open.
	 * @return for example {@code sdl (SDL 3.2.24, video driver x11), display 60.0 Hz, pixel density 1.00}
	 */
	default String describe() {
		return name();
	}

	/**
	 * The refresh rate of the display the window is on, for the verdict of the {@code Perf:} lines (with the vertical sync on, the frame
	 * rate follows it: {@code FramePerf}). Render thread.
	 * @return hertz, 0 when the window system does not say or there is no display
	 */
	default double displayHertz() {
		return 0.0;
	}

	/**
	 * Whether the window shows on a screen: false for a window that draws off screen (headless, SDL's {@code offscreen} video
	 * driver), where a software device is no surprise.
	 * @return true on a screen
	 */
	default boolean onScreen() {
		return true;
	}

	/**
	 * The family of the layout of the keyboard as the window system maps it (lot S4W.1): what the physical keys Q, W, Y and Z type.
	 * Any thread; a snapshot of the GUI thread, taken when the window opens and when the layout changes.
	 * @return the family; {@link KeyboardLayout#UNKNOWN} by default (a window without a keyboard)
	 */
	default KeyboardLayout keyboardLayout() {
		return KeyboardLayout.UNKNOWN;
	}

	/**
	 * The monitors of the system.
	 * @return the monitors, index 0 is the primary one; empty when the window system has none
	 */
	List<MonitorInfo> monitors();

	/** Close the window and release its surface. */
	@Override
	void close();
}
