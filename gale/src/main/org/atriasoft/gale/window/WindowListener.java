package org.atriasoft.gale.window;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;

/**
 * The events of a window, sent to the context of gale (which queues them for the application). Called on the thread of the
 * window system; the {@link KeySpecial} given may be changed by the window afterwards (the context copies it).
 */
public interface WindowListener {
	/**
	 * Where the window system placed the window when it opened.
	 * @param position its top-left corner, absolute screen coordinates
	 * @param monitorIndex the monitor it is on, -1 when unknown
	 */
	void placed(final Vector2f position, final int monitorIndex);

	/**
	 * The drawing surface has a new size.
	 * @param size the size, in pixels
	 */
	void resized(final Vector2f size);

	/**
	 * The window moved.
	 * @param position its top-left corner, absolute screen coordinates
	 */
	void moved(final Vector2f position);

	/**
	 * The window is now on another monitor.
	 * @param monitorIndex the monitor
	 */
	void monitorChanged(final int monitorIndex);

	/**
	 * The window gained or lost the keyboard focus (another window took it, the window was minimised, Alt+Tab). Reported when it
	 * opens too, with what the window system said then. A window that has no notion of it never calls it.
	 * @param focused true when the window has the focus
	 */
	default void focusChanged(final boolean focused) {
	}

	/**
	 * The window entered or left full screen: after a request that the window system accepted, or on its own (the window
	 * manager, a key of the desktop). Never called for a request the window refused: the state the application reads stays the
	 * real one. A window that has no full screen never calls it.
	 * @param fullScreen true when the window is full screen
	 */
	default void fullScreenChanged(final boolean fullScreen) {
	}

	/** The user asks to close the window: the application is asked, it ends itself. */
	void closeRequested();

	/**
	 * The window system lost what the window showed (exposed, restored after a minimisation): the application is asked to draw
	 * again. A window whose surface keeps its content never calls it.
	 */
	default void exposed() {
	}

	/**
	 * A pointer event.
	 * @param special the keys held
	 * @param type the kind of pointer
	 * @param status what happened
	 * @param pointerId the button (or finger)
	 * @param position where, origin at the bottom-left of the surface (or a relative move while the pointer is grabbed)
	 */
	void pointer(final KeySpecial special, final KeyType type, final KeyStatus status, final int pointerId, final Vector2f position);

	/**
	 * A keyboard event. A held key is one press, a press with {@code repeat} for each auto-repeat, then one release: an
	 * auto-repeat is never a release.
	 * @param special the keys held
	 * @param key the key, {@link KeyKeyboard#CHARACTER} for a character
	 * @param status pressed or released
	 * @param repeat true for the auto-repeat of a held key (a press only)
	 * @param character the character of a {@link KeyKeyboard#CHARACTER} key, 0 otherwise
	 */
	void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character);

	/**
	 * A drag from another program (files from the file manager, a text) over the window. A window that takes no drop never
	 * calls it.
	 * @param status where the drag stands
	 * @param position where the pointer is, origin at the bottom-left of the surface
	 * @param data what it carries (its content only at {@link DragStatus#DROP})
	 */
	default void drag(final DragStatus status, final Vector2f position, final DropData data) {
	}

	/**
	 * A gamepad was plugged, or was there when the window opened. A window without gamepads never calls the gamepad methods.
	 * @param device the number the window gives the pad (SDL's joystick instance id), the same in its later events
	 * @param name the name the system gives it, "" for none
	 */
	default void gamepadAdded(final long device, final String name) {
	}

	/**
	 * A gamepad was unplugged. The window need not release its buttons first: the context does it.
	 * @param device the number the window gave the pad
	 */
	default void gamepadRemoved(final long device) {
	}

	/**
	 * A button of a gamepad went down or up.
	 * @param device the number the window gave the pad
	 * @param button the button
	 * @param down true when pressed
	 */
	default void gamepadButton(final long device, final GamepadButton button, final boolean down) {
	}

	/**
	 * An axis of a gamepad moved.
	 * @param device the number the window gave the pad
	 * @param axis the axis
	 * @param value its value, normalised: -1 to 1 for a stick axis, 0 to 1 for a trigger (the context clamps it)
	 */
	default void gamepadAxis(final long device, final GamepadAxis axis, final float value) {
	}
}
