package org.atriasoft.gale;

import java.time.Clock;

import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.ClipboardList;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.gamepad.Gamepad;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.gamepad.StickButtons;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowIdentity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GaleApplication {
	static final Logger LOGGER = LoggerFactory.getLogger(GaleApplication.class);
	private boolean needRedraw = true;
	private String title = "gale";
	private Uri iconName = null;
	private Cursor cursor = Cursor.arrow;
	private Orientation orientation = Orientation.screenAuto;
	private Vector2f windowsSize = new Vector2f(800, 600);
	private Vector2f windowsPosition = null; //!< null means "let the system center the window"
	private int monitorIndex = -1; //!< -1 means "use the system default / primary monitor"
	/** Whether the frames wait for the vertical blank (RENDER_VULKAN.md decision V11): off by default. */
	private boolean vsync = false;
	/** Whether the screen saver may start while the window is open (lot S5.1): yes by default. */
	private boolean screenSaverAllowed = true;
	/** The window the application prefers (lot S1.7), null for none: the default window of the API. */
	private String preferredWindow = null;

	public GaleApplication() {
		LOGGER.trace("Constructor Gale Application");
	}

	/**
	 * Exit the application (not availlable on IOs, ==> the user will not understand the comportement. He will think the application has crashed (Apple philosophie))
	 * @param value value to return on the program
	 */
	public void exit(final int value) {
		LOGGER.trace("Exit Requested {}", value);
		final GaleContext context = Gale.getContext();
		if (context == null) {
			LOGGER.warn("Exit {} requested with no running context: ignored", value);
			return;
		}
		context.stop(value);
	}

	public float getAspectRatio() {
		return this.windowsSize.x() / this.windowsSize.y();
	}

	/**
	 * Get the cursor type.
	 * @return the current cursor.
	 */
	public Cursor getCursor() {
		return this.cursor;
	}

	/**
	 * Get the current filename of the application.
	 * @return Filename of the icon.
	 */
	public Uri getIcon() {
		return this.iconName;
	}

	/**
	 * get the screen orientation (if possible : only on iOs/Android)
	 * @return Current orientation.
	 */
	public Orientation getOrientation() {
		return this.orientation;
	}

	/**
	 * Get the position of the window.
	 * @return Current position of the window (top-left corner, in absolute screen coordinates),
	 *         or null if no position has been set yet.
	 */
	public Vector2f getPosition() {
		return this.windowsPosition;
	}

	/**
	 * Get the monitor index where the window is currently placed (or where it should be placed at startup).
	 * @return monitor index, or -1 for system default / primary monitor.
	 */
	public int getMonitorIndex() {
		return this.monitorIndex;
	}

	/**
	 * Get the size of the window.
	 * @return Current size of the window.
	 */
	public Vector2f getSize() {
		return this.windowsSize;
	}

	/**
	 * Get the current title of the application
	 * @return Current title
	 */
	public String getTitle() {
		return this.title;
	}

	/**
	 * Whether the application asks its frames to wait for the vertical blank ({@link #setVsync}).
	 * @return what it asked last, false by default
	 */
	public boolean isVsync() {
		return this.vsync;
	}

	/**
	 * Whether the application lets the screen saver start ({@link #setScreenSaverAllowed}).
	 * @return what it asked last, true by default
	 */
	public boolean isScreenSaverAllowed() {
		return this.screenSaverAllowed;
	}

	/**
	 * The window the application prefers ({@link #setPreferredWindow}).
	 * @return its name, null when the application asks none
	 */
	public String getPreferredWindow() {
		return this.preferredWindow;
	}

	public boolean isDrawingNeeded() {
		final boolean tmp = this.needRedraw;
		this.needRedraw = false;
		return tmp;
	}

	/**
	 * Hide the virtal keyboard (if possible : only on iOs/Android)
	 */
	public void keyboardHide() {
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return;
		}
		context.keyboardHide();
	}

	/**
	 * Show the virtal keyboard (if possible : only on iOs/Android)
	 */
	public void keyboardShow() {
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return;
		}
		context.keyboardShow();
	}

	public void markDrawingIsNeeded() {
		this.needRedraw = true;
	}

	/**
	 * A clipboard data is back (apear after a request of a new clipboard).
	 * @param clipboardId Id of the clipboard.
	 */
	public void onClipboardEvent(final ClipboardList clipboardId) {

	}

	/**
	 * The application is created.
	 * @param context Current gale context.
	 */
	public void onCreate(final GaleContext context) {
		LOGGER.trace("Create Gale Application");
	}

	/**
	 * The application is removed (call destructor just adter it.).
	 * @param context Current gale context.
	 */
	public void onDestroy(final GaleContext context) {
		LOGGER.trace("Destroy Gale Application");
	}

	/**
	 * Real draw of the application
	 * @param context Current gale context.
	 */
	public void onDraw(final GaleContext context) {
		LOGGER.trace("draw Gale Application");
	}

	/**
	 * Get keyborad value input.
	 * @param special Current special key status (ctrl/alt/shift ...).
	 * @param type Type of the event.
	 * @param value Unicode value of the char pushed (viable only if type==gale::key::keyboard::character).
	 * @param state State of the key: a held key gives one {@code down}, {@code downRepeat} for each auto-repeat, then one
	 *        {@code up} at its real release ({@code upRepeat} is never sent)
	 */
	public void onKeyboard(
			final KeySpecial special,
			final KeyKeyboard type,
			final Character value,
			final KeyStatus state) {

	}

	/**
	 * A gamepad was plugged, or was there when the window opened. Called on the GUI thread, in order with the keyboard and
	 * the pointer. The pads plugged now: {@link GaleContext#getGamepads()}.
	 * @param pad the new pad: its {@link Gamepad#id()} names it in the later events, its {@link Gamepad#slot()} is the
	 *        smallest place free (the one of a pad unplugged before)
	 */
	public void onGamepadAdded(final Gamepad pad) {}

	/**
	 * A gamepad was unplugged. The buttons it held were released and its axes brought back to 0 just before, by ordinary
	 * {@link #onGamepadButton} and {@link #onGamepadAxis} events, heard when the pad had already left the list (its
	 * {@link GaleContext#getGamepadState(int)} is null during them).
	 * @param pad the pad, no longer in {@link GaleContext#getGamepads()}
	 */
	public void onGamepadRemoved(final Gamepad pad) {}

	/**
	 * A button of a gamepad went down or up (never twice the same way in a row). GUI thread.
	 * @param pad the pad
	 * @param button the button
	 * @param down true when pressed, false when released
	 */
	public void onGamepadButton(final Gamepad pad, final GamepadButton button, final boolean down) {}

	/**
	 * An axis of a gamepad moved. No dead zone is applied: a stick at rest may send small values
	 * ({@link StickButtons} turns a stick into four buttons with a threshold). GUI thread.
	 * @param pad the pad
	 * @param axis the axis
	 * @param value -1 to 1 for a stick axis (negative left and up), 0 to 1 for a trigger
	 */
	public void onGamepadAxis(final Gamepad pad, final GamepadAxis axis, final float value) {}

	/**
	 * The user asks to close the application (the window is closed). By default
	 * the application ends ({@link #exit(int)}): onPause, onStop and onDestroy are
	 * called, then the process ends. Override it to ask a confirmation first.
	 * @param context Current gale context.
	 */
	public void onKillDemand(final GaleContext context) {
		LOGGER.info("Gale request auto destroy ==> no applification specification");
		exit(0);
	}

	/**
	 * Event generated when user change the position of the window.
	 * @param pos New position of the window (top-left corner, absolute screen coordinates).
	 */
	public void onMovePosition(final Vector2f pos) {
		this.windowsPosition = pos;
	}

	/**
	 * Event generated when the window changes monitor (because the user dragged it across screens
	 * or because the monitor configuration changed).
	 * @param monitorIndex New monitor index (0-based).
	 */
	public void onMonitorChange(final int monitorIndex) {
		this.monitorIndex = monitorIndex;
	}

	/**
	 * The application is Hide / not visible.
	 * @param context Current gale context.
	 */
	public void onPause(final GaleContext context) {
		LOGGER.trace("Pause Gale Application");
	}

	/**
	 * Call when contrext finish process event in the buffer and add a latency of 10ms between calls
	 * @param clock Current time of the call;
	 * @param time time of the program in nanoseconds (monotonic) ==> need restart application approximately every 292 years
	 */
	public void onPeriod(final Clock clock, final long time) {}

	/**
	 * Get touch/mouse/... event.
	 * @param type Type of pointer event
	 * @param pointerID Pointer id of the touch event.
	 * @param pos Position of the event (can be <0 if out of window).
	 * @param state Key state (up/down/move)
	 */
	public void onPointer(
			final KeySpecial special,
			final KeyType type,
			final int pointerID,
			final Vector2f pos,
			final KeyStatus state) {

	}

	/**
	 * A drag from another program over the window: files from the file manager, a text. Called on the GUI thread, in the
	 * order of the window system: {@link DragStatus#ENTER}, {@link DragStatus#OVER} while it moves (only the kind of
	 * {@code data} is known), then {@link DragStatus#DROP} with the files or the text, or {@link DragStatus#LEAVE} when the
	 * user went away or cancelled. The application answers with {@link GaleContext#acceptExternalDrop(boolean)} so that the
	 * pointer shows whether a drop there is taken; the answer reaches the window through the GUI queue, so the window system
	 * applies it from the next move on. Nothing by default.
	 * @param status where the drag stands
	 * @param pos where the pointer is, origin at the bottom-left of the window
	 * @param data what it carries
	 */
	public void onExternalDrag(final DragStatus status, final Vector2f pos, final DropData data) {

	}

	/**
	 * call application to precalculate drawing.
	 * @param context Current gale context.
	 */
	public void onRegenerateDisplay(final GaleContext context) {
		//LOGGER.trace("Regenerate Gale Application");
		markDrawingIsNeeded();
	}

	/**
	 * Event generated when user change the size of the window.
	 * @param size New size of the window.
	 */
	public void onResize(final Vector2f size) {
		if (size == null) {
			LOGGER.error("Try to set a null size ...");
			return;
		}
		this.windowsSize = size;
		markDrawingIsNeeded();
	}

	/**
	 * The application is resumed (now visible).
	 * @param context Current gale context.
	 */
	public void onResume(final GaleContext context) {
		LOGGER.trace("Start Gale Application");
	}

	/**
	 * The application is started.
	 * @param context Current gale context.
	 */
	public void onStart(final GaleContext context) {
		LOGGER.trace("Start Gale Application");
	}

	/**
	 * The application is stopped.
	 * @param context Current gale context.
	 */
	public void onStop(final GaleContext context) {
		LOGGER.trace("Stop Gale Application");
	}

	/**
	 * Set the cursor type.
	 * @param newCursor Selected cursor.
	 */
	public void setCursor(final Cursor newCursor) {
		if (newCursor == null) {
			LOGGER.error("Try to set a null cursor ...");
			return;
		}
		this.cursor = newCursor;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			// Pre-init: just remember the value (getCursor); the window applies it when it opens.
			return;
		}
		context.setCursor(newCursor);
	}

	void setForceRedraw() {
		this.needRedraw = true;
	}

	/**
	 * Set the icon of the application: an SVG or a raster ({@link Gale#setIcon}). Called BEFORE {@link Gale#run} it is the
	 * icon the window opens with; called AFTER, the window changes its icon live.
	 * @param iconFile File name icon (.svg/.png).
	 */
	public void setIcon(final Uri iconFile) {
		this.iconName = iconFile;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			Gale.setIcon(iconFile);
			return;
		}
		context.setIcon(this.iconName);
	}

	/**
	 * set the screen orientation (if possible : only on iOs/Android)
	 * @param orientation New orientation.
	 */
	public void setOrientation(final Orientation orientation) {
		this.orientation = orientation;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			// Pre-init: just remember the value (getOrientation).
			return;
		}
		context.forceOrientation(this.orientation);
	}

	/**
	 * Set the position of the window (if possible: Android and Ios does not support it).
	 * If called BEFORE the GaleContext is created (i.e. before {@link Gale#run}), the value is
	 * stored as a startup preference and applied when the window is shown.
	 * If called AFTER, the window is moved live.
	 * @param pos New position of the window (top-left corner, absolute screen coordinates).
	 */
	public void setPosition(final Vector2f pos) {
		this.windowsPosition = pos;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			// Pre-init: just remember the value; the window reads it when it opens (WindowContext).
			return;
		}
		context.setPos(pos);
	}

	/**
	 * Set the monitor where the window should be placed.
	 * If called BEFORE the GaleContext is created, the value is stored as a startup preference.
	 * If called AFTER, the window is moved to that monitor (centered on it, keeping current size).
	 * @param index Monitor index (0-based). Use -1 for system default / primary monitor.
	 */
	public void setMonitorIndex(final int index) {
		this.monitorIndex = index;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return;
		}
		context.setMonitor(index);
	}

	/**
	 * Set the size of the window (if possible: Android and Ios does not support it).
	 * If called BEFORE the GaleContext is created (i.e. before {@link Gale#run}), the value is
	 * stored as a startup preference and the window is created at this size.
	 * If called AFTER, the window is resized live.
	 * @param size New size of the window.
	 */
	public void setSize(final Vector2f size) {
		if (size.x() <= 0 || size.y() <= 0) {
			LOGGER.error("Wrong windows size: {}", size);
			return;
		}
		this.windowsSize = size;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			// Pre-init: just remember the value; the window reads it when it opens (WindowContext).
			return;
		}
		context.setSize(size);
	}

	/**
	 * Set the title of the application
	 * @param title New title to set at the application (if possible: Android and Ios does not support it)
	 */
	public void setTitle(final String title) {
		this.title = title;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			return;
		}
		context.setTitle(this.title);
	}

	/**
	 * Wait for the vertical blank at each frame or not (RENDER_VULKAN.md decision V11): a setting of the application, neutral
	 * (the swap interval under OpenGL, the present mode under Vulkan), off by default (editors, checks; a game turns it on in its
	 * options). Called BEFORE {@link Gale#run}, the window opens with it; called AFTER, the window changes it live (Vulkan makes
	 * its swapchain again at the next frame close). The system property {@code -Dgale.vsync=true|false} forces it, whatever is
	 * asked here.
	 * @param status true to wait for the vertical blank
	 */
	public void setVsync(final boolean status) {
		this.vsync = status;
		final GaleContext context = Gale.getContext();
		if (context == null) {
			// Pre-init: the window reads it when it opens (WindowContext).
			return;
		}
		context.setVsync(status);
	}

	/**
	 * Whether the screen saver, the lock and the power saving of the display may start while the window is open (lot S5.1). True by
	 * default; an editor leaves it, a game says false (a player who only moves a gamepad must
	 * not see the screen go off). Called BEFORE {@link Gale#run}: the window reads it when it opens, and only the SDL window acts on it
	 * (SDL stops the screen saver by default, so it is told what the application wants).
	 * @param allowed true to let the screen saver start
	 */
	public void setScreenSaverAllowed(final boolean allowed) {
		this.screenSaverAllowed = allowed;
	}

	/**
	 * The window the application would like (lot S1.7, SDL_S1.md section 2.10): {@code sdl} for a game, whose window is SDL3's.
	 * Called BEFORE {@link Gale#run}, it is read once when the window is chosen. {@code -Dgale.window=NAME} comes first and nothing
	 * changes for who gives it. Without it, the preferred window is taken when it shows the API of the render backend and says it
	 * can open here (SDL3 installed, a display); else the default window of the API is taken and one {@code WARN} line says why.
	 * The same replacement happens when the preferred window passes that check and then fails to open (no OpenGL 4.5 context through
	 * it, for one): the application is not stopped, the default window opens after one {@code WARN} with the reason. Set after
	 * {@link Gale#run} chose the window it is ignored, with a {@code WARN}.
	 * An application that asks nothing (the editors) keeps the default window, SDL3's, for every API.
	 * @param window the name of the window ({@code sdl}, {@code headless}), null or blank for none
	 */
	public void setPreferredWindow(final String window) {
		WindowIdentity.warnIfLate(window);
		this.preferredWindow = window == null || window.isBlank() ? null : window.trim();
	}
}
