package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The modifiers of a pointer event are those at its place in SDL's queue, not those of {@code SDL_GetModState}, which is the state at
 * the end of the queue: a long frame reads Ctrl down, a click and Ctrl up together. The events of one read are given to the window one
 * after the other, {@code state} standing for what SDL_GetModState says once they are all pumped. Nothing of SDL is loaded.
 */
class SdlWindowModifiersTest {
	private static final int WINDOW = 3;
	private static final int SC_A = 4;
	private static final int SC_LCTRL = 224;
	private static final int SC_LSHIFT = 225;
	private static final int CTRL = SdlKeys.KMOD_LCTRL;
	private static final int SHIFT = SdlKeys.KMOD_LSHIFT;

	/** The pointer events with their modifiers, one line each. */
	private static final class Recorder implements WindowListener {
		final List<String> pointers = new ArrayList<>();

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
			final StringBuilder held = new StringBuilder();
			held.append(special.getCtrl() ? "C" : "");
			held.append(special.getShift() ? "S" : "");
			held.append(special.getCapsLock() ? "L" : "");
			this.pointers.add(status + " " + pointerId + " " + (held.length() == 0 ? "-" : held.toString()));
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character) {
		}
	}

	private final Recorder recorder = new Recorder();
	private final SdlWindow window = new SdlWindow();
	private Arena arena;
	private int state;

	@BeforeEach
	void attach() {
		this.arena = Arena.ofConfined();
		this.window.attach(SdlWindowModifiersTest.WINDOW, this.recorder, new SdlInput(this.recorder, (scancode, mod) -> 'a'), () -> this.state);
	}

	@AfterEach
	void close() {
		this.arena.close();
	}

	private MemorySegment event(final int type, final int windowId) {
		final MemorySegment event = Sdl.allocateEvent(this.arena);
		event.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, type);
		event.set(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID, windowId);
		return event;
	}

	/** A key event, {@code mod} as SDL fills it: a modifier is in it at its press, out of it at its release. */
	private void key(final int scancode, final int mod, final boolean down, final int windowId) {
		final MemorySegment event = event(down ? Sdl.EVENT_KEY_DOWN : Sdl.EVENT_KEY_UP, windowId);
		event.set(ValueLayout.JAVA_INT, Sdl.KEY_SCANCODE, scancode);
		event.set(ValueLayout.JAVA_SHORT, Sdl.KEY_MOD, (short) mod);
		this.window.handle(event);
	}

	private void key(final int scancode, final int mod, final boolean down) {
		key(scancode, mod, down, SdlWindowModifiersTest.WINDOW);
	}

	private void button(final boolean down) {
		final MemorySegment event = event(down ? Sdl.EVENT_MOUSE_BUTTON_DOWN : Sdl.EVENT_MOUSE_BUTTON_UP, SdlWindowModifiersTest.WINDOW);
		event.set(ValueLayout.JAVA_BYTE, Sdl.BUTTON_BUTTON, (byte) 1);
		this.window.handle(event);
	}

	private void click() {
		button(true);
		button(false);
	}

	private void motion() {
		this.window.handle(event(Sdl.EVENT_MOUSE_MOTION, SdlWindowModifiersTest.WINDOW));
	}

	private void wheel() {
		final MemorySegment event = event(Sdl.EVENT_MOUSE_WHEEL, SdlWindowModifiersTest.WINDOW);
		event.set(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_Y, 1.0f);
		this.window.handle(event);
	}

	private void focus(final boolean gained) {
		this.window.handle(event(gained ? Sdl.EVENT_WINDOW_FOCUS_GAINED : Sdl.EVENT_WINDOW_FOCUS_LOST, SdlWindowModifiersTest.WINDOW));
	}

	@Test
	void ctrlReleasedInTheSameReadStillHoldsForTheClick() {
		this.state = 0;
		key(SC_LCTRL, CTRL, true);
		click();
		key(SC_LCTRL, 0, false);
		assertEquals(List.of("down 1 C", "up 1 C"), this.recorder.pointers);
	}

	@Test
	void aModifierPressedAfterTheClickDoesNotCountForIt() {
		this.state = CTRL | SHIFT;
		click();
		key(SC_LCTRL, CTRL, true);
		key(SC_LSHIFT, CTRL | SHIFT, true);
		assertEquals(List.of("down 1 -", "up 1 -"), this.recorder.pointers);
	}

	@Test
	void shiftOnTheWheelAndOnADrag() {
		this.state = 0;
		key(SC_LSHIFT, SHIFT, true);
		wheel();
		button(true);
		motion();
		key(SC_LSHIFT, 0, false);
		motion();
		button(false);
		assertEquals(List.of("down 5 S", "up 5 S", "down 1 S", "move 1 S", "move 1 -", "up 1 -"), this.recorder.pointers);
	}

	@Test
	void theFocusLostLeavesNoModifierStuck() {
		this.state = CTRL;
		key(SC_LCTRL, CTRL, true);
		// Alt+Tab with Ctrl held, its release never read
		focus(false);
		click();
		assertEquals(List.of("down 1 -", "up 1 -"), this.recorder.pointers);
	}

	@Test
	void theFocusGainedTakesWhatIsHeldAndTheLocks() {
		focus(false);
		this.state = CTRL | SdlKeys.KMOD_CAPS;
		focus(true);
		click();
		assertEquals(List.of("down 1 CL", "up 1 CL"), this.recorder.pointers);
		this.recorder.pointers.clear();
		// the release tells, whatever SDL_GetModState said before
		key(SC_LCTRL, SdlKeys.KMOD_CAPS, false);
		click();
		assertEquals(List.of("down 1 L", "up 1 L"), this.recorder.pointers);
	}

	@Test
	void aReleaseThatNamesNoWindowIsNotLost() {
		key(SC_LCTRL, CTRL, true);
		key(SC_LCTRL, 0, false, 0);
		click();
		assertEquals(List.of("down 1 -", "up 1 -"), this.recorder.pointers);
	}

	@Test
	void aLetterTellsTheModifiersToo() {
		key(SC_A, SHIFT, true);
		click();
		assertEquals(List.of("down 1 S", "up 1 S"), this.recorder.pointers);
	}
}
