package org.atriasoft.gale.window.sdl;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The translation of the input events of SDL3 into the events of gale (lot S1, doc/SDL_S1.md section 2): the contract the AWT
 * window keeps, so ewol, ege and dementia see the same events from either window. Pure: it reads events already decoded (the
 * window reads the structures of SDL and calls one method per event) and calls the {@link WindowListener}; no SDL function is
 * called, the character of a key comes from a {@link KeyLayout}. Used on one thread, the one that polls SDL.
 * <ul>
 * <li>Positions are in pixels of the surface, the origin at the bottom-left: {@code (x * density, height - y * density)}.</li>
 * <li>Buttons 1, 2, 3 as AWT numbers them (SDL's X1 and X2 are 6 and 7); the wheel is a press and a release per notch,
 * {@code 5} away from the user ({@code y > 0}), {@code 4} toward.</li>
 * <li>While the pointer is grabbed (relative mouse) a motion gives {@code (-xrel, +yrel)}, and the first one after the grab,
 * the recentring of the pointer, is dropped. The motion without any move that follows the release, SDL putting the pointer
 * back where it believes it is, is dropped too: nobody moved, and AWT sends nothing there.</li>
 * <li>A key without character is its {@link KeyKeyboard}; any other is {@link KeyKeyboard#CHARACTER} with the character the
 * layout types (Shift, Caps Lock and AltGr applied, Ctrl, Alt and Meta not), Enter being {@code '\n'}; a release carries the
 * character of its press; an auto-repeat is a press flagged as repeat, never a release (one press, the repeats, then one
 * release).</li>
 * <li>In text mode the characters come from {@link #text}: a key with a character sends nothing, unless held with Ctrl, Alt or
 * Meta (and without AltGr) so the shortcuts keep their letter; the text SDL sends for such a key (it does for Meta under x11) is
 * not typed again while the key is held.</li>
 * <li>The keys that arrive while the window has no focus are ignored; losing the focus releases what is held.</li>
 * <li>A pointer event carries the modifiers left by the last key event read before it ({@link #key}, {@link #keyState}), never
 * {@code SDL_GetModState}: SDL pumps every waiting event before the first is read, so that state is the one at the end of the
 * queue. {@link #modifiers} is for what no key event tells.</li>
 * </ul>
 */
public final class SdlInput {
	private static final Logger LOGGER = LoggerFactory.getLogger(SdlInput.class);

	/** The pointer numbers: SDL's buttons 1 to 5 (left, middle, right, X1, X2) as AWT numbers them, X1 and X2 after the wheel. */
	private static final int[] BUTTONS = { 0, 1, 2, 3, 6, 7 };
	/** Number of pointer numbers a button can have (buttons 1 to 7, 0 is the hover). */
	private static final int MAX_BUTTONS = 8;
	/** The wheel: pointer number away from the user. */
	private static final int WHEEL_AWAY = 5;
	/** The wheel: pointer number toward the user. */
	private static final int WHEEL_TOWARD = 4;

	/**
	 * What a key held sent when it was pressed: its release says the same.
	 * @param chord true for a key sent in text mode only because Ctrl, Alt or Meta is held: SDL may send the text of it too
	 */
	private record Held(KeyKeyboard key, char character, boolean chord) {
	}

	private final WindowListener listener;
	private final KeyLayout layout;
	private final KeySpecial special = new KeySpecial();
	/** The keys held, by scancode, with what their press sent. */
	private final Map<Integer, Held> held = new HashMap<>();
	private final boolean[] buttonDown = new boolean[SdlInput.MAX_BUTTONS];
	private float surfaceHeight = 0.0f;
	private float density = 1.0f;
	/** The last position of the pointer in the surface (not the relative moves), origin at the bottom-left. */
	private Vector2f cursor = Vector2f.ZERO;
	/** The pointer has been seen in the window: {@link #cursor} is its position, not the zero it starts with. */
	private boolean cursorKnown = false;
	private boolean focused = true;
	private boolean textMode = false;
	private boolean grabbed = false;
	/** The next motion is the recentring of the pointer that follows the grab. */
	private boolean dropNextMotion = false;
	/** The grab was released: the next motion may be SDL's warp of the pointer back to where it believes it is. */
	private boolean releaseWarp = false;
	private float wheelRest = 0.0f;

	/**
	 * @param listener receives the events of gale
	 * @param layout the character a key types
	 */
	public SdlInput(final WindowListener listener, final KeyLayout layout) {
		this.listener = Objects.requireNonNull(listener, "listener");
		this.layout = Objects.requireNonNull(layout, "layout");
	}

	/**
	 * The surface the positions are taken in.
	 * @param heightPixels its height in pixels
	 * @param pixelDensity {@code SDL_GetWindowPixelDensity}: pixels of the surface for one coordinate of the window
	 */
	public void surface(final float heightPixels, final float pixelDensity) {
		this.surfaceHeight = heightPixels;
		this.density = pixelDensity;
	}

	/**
	 * The window gained or lost the keyboard focus. Losing it releases the keys and the buttons held (SDL does it for the
	 * keys too, before this call: nothing is sent twice) and the keys that come afterwards are ignored.
	 * @param status true when the window has the focus
	 */
	public void focus(final boolean status) {
		if (this.focused == status) {
			return;
		}
		this.focused = status;
		LOGGER.debug("Keyboard focus {}{}", status ? "gained" : "lost", this.grabbed ? " while the pointer is grabbed" : "");
		if (status) {
			// SDL gives the grab back with the focus and recentres the pointer: that jump is not a move of the aim
			this.dropNextMotion = this.grabbed;
			return;
		}
		for (final Map.Entry<Integer, Held> entry : Map.copyOf(this.held).entrySet()) {
			this.held.remove(entry.getKey());
			this.listener.keyboard(this.special, entry.getValue().key(), KeyStatus.up, false, entry.getValue().character());
		}
		for (int number = 0; number < this.buttonDown.length; number++) {
			if (this.buttonDown[number]) {
				this.buttonDown[number] = false;
				this.listener.pointer(this.special, KeyType.mouse, KeyStatus.up, number, this.cursor);
			}
		}
		// the keys are up, the locks keep their state
		modifiers((this.special.getCapsLock() ? SdlKeys.KMOD_CAPS : 0) | (this.special.getNumLock() ? SdlKeys.KMOD_NUM : 0));
	}

	/**
	 * The window starts or stops the text input of SDL ({@code SDL_StartTextInput}): the characters then come from
	 * {@link #text}.
	 * @param status true while text input is on
	 */
	public void textMode(final boolean status) {
		this.textMode = status;
	}

	/**
	 * The relative mouse mode of SDL was turned on or off ({@code SDL_SetWindowRelativeMouseMode}). The first motion that
	 * follows the turning on is dropped. Turned off, SDL warps the pointer back to the position it kept
	 * ({@code SDL_PerformWarpMouseInWindow}) and sends that position as a motion without any move ({@code xrel} and
	 * {@code yrel} 0): the first motion that follows, when it does not move, only sets the position of the pointer. Sent, it
	 * would make ewol hover what lies under a pointer nobody moved (the line of a menu, selected in place of the one the
	 * keyboard had); AWT sends nothing when its grab ends. A real move is sent, and ends the wait.
	 * @param status true while the pointer is grabbed
	 */
	public void grab(final boolean status) {
		if (this.grabbed == status) {
			// already so: SDL does not recentre the pointer again, nothing to drop
			return;
		}
		this.grabbed = status;
		this.dropNextMotion = status;
		this.releaseWarp = !status;
		LOGGER.debug(status ? "Pointer grabbed: the next motion is dropped" : "Pointer released");
	}

	/**
	 * Whether the translator reads the motions as relative ones.
	 * @return true while the pointer is grabbed
	 */
	public boolean isGrabbed() {
		return this.grabbed;
	}

	/**
	 * The keys held and the locks, all at once. From {@code SDL_GetModState} only where no key event tells (the opening of the
	 * window, the focus gained): never for a pointer event.
	 * @param mod the {@code SDL_Keymod}
	 */
	public void modifiers(final int mod) {
		this.special.setCapsLock((mod & SdlKeys.KMOD_CAPS) != 0);
		this.special.setNumLock((mod & SdlKeys.KMOD_NUM) != 0);
		this.special.setShiftLeft((mod & SdlKeys.KMOD_LSHIFT) != 0);
		this.special.setShiftRight((mod & SdlKeys.KMOD_RSHIFT) != 0);
		this.special.setCtrlLeft((mod & SdlKeys.KMOD_LCTRL) != 0);
		this.special.setCtrlRight((mod & SdlKeys.KMOD_RCTRL) != 0);
		this.special.setMetaLeft((mod & SdlKeys.KMOD_LGUI) != 0);
		this.special.setMetaRight((mod & SdlKeys.KMOD_RGUI) != 0);
		this.special.setAltLeft((mod & SdlKeys.KMOD_LALT) != 0);
		this.special.setAltRight((mod & (SdlKeys.KMOD_RALT | SdlKeys.KMOD_MODE)) != 0);
	}

	/**
	 * A key went down or up ({@code SDL_EVENT_KEY_DOWN}, {@code SDL_EVENT_KEY_UP}).
	 * @param scancode the physical key
	 * @param mod the modifiers at the event ({@code SDL_Keymod})
	 * @param down true for a press
	 * @param repeat true for the auto-repeat of a held key
	 */
	public void key(final int scancode, final int mod, final boolean down, final boolean repeat) {
		if (!this.focused) {
			return;
		}
		final KeyKeyboard named = track(scancode, mod, down);
		final Held pressed = this.held.get(scancode);
		if (!down) {
			if (pressed == null) {
				return;
			}
			this.held.remove(scancode);
			if (pressed.key() == KeyKeyboard.INSERT) {
				this.special.setInsert(!this.special.getInsert());
			}
			this.listener.keyboard(this.special, pressed.key(), KeyStatus.up, false, pressed.character());
			return;
		}
		if (pressed != null || repeat) {
			// The repeat of a key held: a press flagged as repeat, never a release (the one up comes at the real release).
			// A repeat of a key that sent nothing (a character in text mode) sends nothing.
			if (pressed != null) {
				this.listener.keyboard(this.special, pressed.key(), KeyStatus.down, true, pressed.character());
			}
			return;
		}
		final Held now = resolve(scancode, mod, named);
		if (now == null) {
			LOGGER.debug("Key {} (modifiers {}) types no character: ignored", scancode, mod);
			return;
		}
		this.held.put(scancode, now);
		this.listener.keyboard(this.special, now.key(), KeyStatus.down, false, now.character());
	}

	/**
	 * The keyboard as a key event leaves it, without sending the key: for the key events that are not the window's own (they name
	 * another window, or none). Ignored without the focus, as the keys are.
	 * @param scancode the physical key
	 * @param mod the modifiers at the event ({@code SDL_Keymod})
	 * @param down true for a press
	 */
	public void keyState(final int scancode, final int mod, final boolean down) {
		if (this.focused) {
			track(scancode, mod, down);
		}
	}

	/** Takes the modifiers of a key event; returns the key without character of this scancode, null when it types one. */
	private KeyKeyboard track(final int scancode, final int mod, final boolean down) {
		modifiers(mod);
		final KeyKeyboard named = SdlKeys.special(scancode, (mod & SdlKeys.KMOD_NUM) != 0);
		if (named != null && SdlInput.isModifier(named)) {
			// The key itself: SDL may not have it in the modifiers of its own event yet (or still has it at the release).
			this.special.update(named, down);
		}
		return named;
	}

	/** What a key pressed sends, null for nothing. */
	private Held resolve(final int scancode, final int mod, final KeyKeyboard named) {
		if (named != null) {
			return new Held(named, (char) 0, false);
		}
		final boolean numLock = (mod & SdlKeys.KMOD_NUM) != 0;
		final boolean chord = (mod & (SdlKeys.KMOD_CTRL | SdlKeys.KMOD_ALT | SdlKeys.KMOD_GUI)) != 0
				&& (mod & SdlKeys.KMOD_MODE) == 0;
		final char fixed = SdlKeys.fixedCharacter(scancode, numLock);
		if (fixed != 0) {
			if (this.textMode && !chord && fixed >= 0x20 && fixed != 0x7F) {
				// a printable character of the keypad: SDL sends it as text too, it would arrive twice
				return null;
			}
			return new Held(KeyKeyboard.CHARACTER, fixed, this.textMode);
		}
		if (this.textMode && !chord) {
			return null;
		}
		final char typed = SdlKeys.characterOf(this.layout.keyCode(scancode, mod & SdlKeys.KMOD_TYPING));
		return typed == 0 ? null : new Held(KeyKeyboard.CHARACTER, typed, this.textMode);
	}

	/**
	 * Text typed ({@code SDL_EVENT_TEXT_INPUT}, in text mode): dead keys, composition and input methods land here. Each
	 * printable character is a press and a release.
	 * @param text the text, as Java reads the UTF-8 of SDL
	 */
	public void text(final String text) {
		if (!this.focused || !this.textMode || text == null) {
			return;
		}
		for (int index = 0; index < text.length(); index++) {
			final char typed = text.charAt(index);
			if (Character.isISOControl(typed) || this.isChordCharacter(typed)) {
				continue;
			}
			this.listener.keyboard(this.special, KeyKeyboard.CHARACTER, KeyStatus.down, false, typed);
			this.listener.keyboard(this.special, KeyKeyboard.CHARACTER, KeyStatus.up, false, typed);
		}
	}

	/**
	 * Whether a key held in text mode already sent this character as a shortcut: SDL's x11 driver sends the text of Meta and a
	 * letter too (Ctrl and Alt send none), which would type the letter after the shortcut. S1.2 facts.
	 */
	private boolean isChordCharacter(final char typed) {
		for (final Held pressed : this.held.values()) {
			if (pressed.chord() && pressed.character() == typed) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The pointer moved ({@code SDL_EVENT_MOUSE_MOTION}).
	 * @param x the position in the window, in coordinates of the window
	 * @param y the position in the window, origin at the top
	 * @param xrel the move since the previous event
	 * @param yrel the move since the previous event
	 */
	public void motion(final float x, final float y, final float xrel, final float yrel) {
		final Vector2f position;
		if (this.grabbed) {
			if (!this.focused) {
				// SDL suspends the grab without the focus: what arrives is the pointer of the desktop, not an aim
				LOGGER.debug("Motion ignored, grabbed without focus: xrel {} yrel {}", xrel, yrel);
				return;
			}
			if (this.dropNextMotion) {
				this.dropNextMotion = false;
				LOGGER.debug("Motion dropped, the recentring of the pointer: xrel {} yrel {}", xrel, yrel);
				return;
			}
			// 0 - xrel, not -xrel: a null move stays +0.0
			position = new Vector2f(0.0f - xrel, yrel);
		} else {
			position = at(x, y);
			this.cursor = position;
			this.cursorKnown = true;
			if (this.releaseWarp) {
				this.releaseWarp = false;
				if (xrel == 0.0f && yrel == 0.0f) {
					LOGGER.debug("Motion dropped, the warp of the pointer that ends the grab: x {} y {}", x, y);
					return;
				}
			}
		}
		boolean any = false;
		for (int number = 1; number < this.buttonDown.length; number++) {
			if (this.buttonDown[number]) {
				this.listener.pointer(this.special, KeyType.mouse, KeyStatus.move, number, position);
				any = true;
			}
		}
		if (!any) {
			this.listener.pointer(this.special, KeyType.mouse, KeyStatus.move, 0, position);
		}
	}

	/**
	 * A button went down or up ({@code SDL_EVENT_MOUSE_BUTTON_DOWN}, {@code ..._UP}).
	 * @param sdlButton the button of SDL: 1 left, 2 middle, 3 right, 4 and 5 the side buttons
	 * @param down true for a press
	 * @param x the position in the window
	 * @param y the position in the window, origin at the top
	 */
	public void button(final int sdlButton, final boolean down, final float x, final float y) {
		if (sdlButton < 1 || sdlButton >= SdlInput.BUTTONS.length) {
			return;
		}
		final int number = SdlInput.BUTTONS[sdlButton];
		if (!down && !this.buttonDown[number]) {
			// released already by a loss of focus
			return;
		}
		this.cursor = at(x, y);
		this.cursorKnown = true;
		this.buttonDown[number] = down;
		this.listener.pointer(this.special, KeyType.mouse, down ? KeyStatus.down : KeyStatus.up, number, this.cursor);
	}

	/**
	 * The wheel turned ({@code SDL_EVENT_MOUSE_WHEEL}). The notches are counted over the events, a fraction is kept for the
	 * next one; each notch is a press and a release of the button 5 ({@code y > 0}, away from the user) or 4.
	 * @param y the scroll of the event, as SDL gives it (positive away from the user)
	 * @param mouseX the position of the pointer in the window
	 * @param mouseY the position of the pointer in the window, origin at the top
	 */
	public void wheel(final float y, final float mouseX, final float mouseY) {
		this.wheelRest += y;
		final int notches = (int) this.wheelRest;
		this.wheelRest -= notches;
		if (notches == 0) {
			return;
		}
		this.cursor = at(mouseX, mouseY);
		this.cursorKnown = true;
		final int number = notches > 0 ? SdlInput.WHEEL_AWAY : SdlInput.WHEEL_TOWARD;
		for (int count = Math.abs(notches); count > 0; count--) {
			this.listener.pointer(this.special, KeyType.mouse, KeyStatus.down, number, this.cursor);
			this.listener.pointer(this.special, KeyType.mouse, KeyStatus.up, number, this.cursor);
		}
	}

	/**
	 * The pointer entered the window ({@code SDL_EVENT_WINDOW_MOUSE_ENTER}) at a position SDL gave. Nothing is sent while
	 * grabbed: that position is absolute, the aim would read it as a delta (as the former AWT window did).
	 * @param x the position in the window, in coordinates of the window
	 * @param y the position in the window, origin at the top
	 */
	public void enter(final float x, final float y) {
		if (this.grabbed) {
			return;
		}
		this.cursor = at(x, y);
		this.cursorKnown = true;
		this.listener.pointer(this.special, KeyType.mouse, KeyStatus.enter, 0, this.cursor);
	}

	/**
	 * The pointer entered the window and SDL does not say where. It is reported at the last position seen; before any, nothing
	 * is sent (the cursor is not the origin of the window): the pointer is placed by its first motion. Nothing while grabbed.
	 */
	public void enter() {
		if (this.grabbed || !this.cursorKnown) {
			return;
		}
		this.listener.pointer(this.special, KeyType.mouse, KeyStatus.enter, 0, this.cursor);
	}

	/**
	 * The pointer left the window ({@code SDL_EVENT_WINDOW_MOUSE_LEAVE}), from its last known position; nothing while grabbed, as
	 * {@link #enter()}, and nothing when it was never seen in the window.
	 */
	public void leave() {
		if (this.grabbed || !this.cursorKnown) {
			return;
		}
		this.listener.pointer(this.special, KeyType.mouse, KeyStatus.leave, 0, this.cursor);
	}

	/** The keys held that {@link KeySpecial} follows: Shift, Ctrl, Alt and Meta (the locks are read from the state of SDL). */
	private static boolean isModifier(final KeyKeyboard key) {
		switch (key) {
			case SHIFT_LEFT:
			case SHIFT_RIGHT:
			case CTRL_LEFT:
			case CTRL_RIGHT:
			case META_LEFT:
			case META_RIGHT:
			case ALT_LEFT:
			case ALT_RIGHT:
				return true;
			default:
				return false;
		}
	}

	/** A position of the window in the pixels of the surface, the origin at the bottom-left. */
	private Vector2f at(final float x, final float y) {
		return new Vector2f(x * this.density, this.surfaceHeight - y * this.density);
	}
}
