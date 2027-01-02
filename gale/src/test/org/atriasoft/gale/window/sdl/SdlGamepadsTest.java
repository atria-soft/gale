package org.atriasoft.gale.window.sdl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.window.WindowListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** SDL's gamepad events as the window reads them, without SDL: the events are written at the offsets of SDL_events.h. */
class SdlGamepadsTest {
	/** Writes down the gamepad events. */
	private static final class Recorder implements WindowListener {
		final List<String> seen = new ArrayList<>();

		@Override
		public void gamepadAdded(final long device, final String name) {
			this.seen.add("added " + device + " " + name);
		}

		@Override
		public void gamepadRemoved(final long device) {
			this.seen.add("removed " + device);
		}

		@Override
		public void gamepadButton(final long device, final GamepadButton button, final boolean down) {
			this.seen.add(device + " " + button + (down ? " down" : " up"));
		}

		@Override
		public void gamepadAxis(final long device, final GamepadAxis axis, final float value) {
			this.seen.add(device + " " + axis + " " + value);
		}

		@Override
		public void resized(final Vector2f size) {
		}

		@Override
		public void placed(final Vector2f position, final int monitorIndex) {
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
		}

		@Override
		public void keyboard(final KeySpecial special, final KeyKeyboard key, final KeyStatus status, final boolean repeat, final char character) {
		}
	}

	/** SDL's side: pads that open (or not), named, counted when closed. */
	private static final class FakeNatives implements SdlGamepads.Natives {
		final Set<Integer> refused = new HashSet<>();
		final List<Long> closed = new ArrayList<>();
		boolean closeFails = false;

		@Override
		public MemorySegment open(final int instanceId) {
			if (this.refused.contains(instanceId)) {
				return MemorySegment.NULL;
			}
			return MemorySegment.ofAddress(0x1000L + instanceId);
		}

		@Override
		public String name(final MemorySegment pad) {
			return "Pad " + (pad.address() - 0x1000L);
		}

		@Override
		public void close(final MemorySegment pad) {
			this.closed.add(pad.address() - 0x1000L);
			if (this.closeFails) {
				throw new IllegalStateException("SDL_CloseGamepad failed in the test");
			}
		}

		@Override
		public String error() {
			return "refused by the test";
		}
	}

	private Arena arena;
	private Recorder recorder;
	private FakeNatives natives;
	private SdlGamepads gamepads;

	@BeforeEach
	void setUp() {
		this.arena = Arena.ofConfined();
		this.recorder = new Recorder();
		this.natives = new FakeNatives();
		this.gamepads = new SdlGamepads(this.recorder, this.natives);
	}

	@AfterEach
	void tearDown() {
		this.arena.close();
	}

	private MemorySegment event(final int type, final int which) {
		final MemorySegment event = Sdl.allocateEvent(this.arena);
		event.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, type);
		event.set(ValueLayout.JAVA_INT, Sdl.GAMEPAD_WHICH, which);
		return event;
	}

	private void device(final int type, final int which) {
		this.gamepads.handle(event(type, which));
	}

	private void button(final int which, final int button, final boolean down) {
		final MemorySegment event = event(down ? Sdl.EVENT_GAMEPAD_BUTTON_DOWN : Sdl.EVENT_GAMEPAD_BUTTON_UP, which);
		event.set(ValueLayout.JAVA_BYTE, Sdl.GAMEPAD_BUTTON, (byte) button);
		event.set(ValueLayout.JAVA_BOOLEAN, Sdl.GAMEPAD_BUTTON_DOWN, down);
		this.gamepads.handle(event);
	}

	private void axis(final int which, final int axis, final short value) {
		final MemorySegment event = event(Sdl.EVENT_GAMEPAD_AXIS_MOTION, which);
		event.set(ValueLayout.JAVA_BYTE, Sdl.GAMEPAD_AXIS, (byte) axis);
		event.set(ValueLayout.JAVA_SHORT, Sdl.GAMEPAD_AXIS_VALUE, value);
		this.gamepads.handle(event);
	}

	@Test
	void aPadIsOpenedNamedAndHeard() {
		device(Sdl.EVENT_GAMEPAD_ADDED, 3);
		button(3, 0, true);
		button(3, 0, false);
		button(3, 14, true);
		axis(3, 1, (short) -32768);
		axis(3, 0, (short) 32767);
		axis(3, 4, (short) 16384);
		axis(3, 5, (short) 20000);
		// a negative trigger reads 0
		axis(3, 5, (short) -5);
		assertEquals(List.of("added 3 Pad 3", "3 SOUTH down", "3 SOUTH up", "3 DPAD_RIGHT down", "3 LEFT_Y -1.0", "3 LEFT_X 1.0",
				"3 LEFT_TRIGGER " + (16384 / 32767.0f), "3 RIGHT_TRIGGER " + (20000 / 32767.0f), "3 RIGHT_TRIGGER 0.0"), this.recorder.seen);
		assertEquals(1, this.gamepads.openCount());
	}

	@Test
	void aValueAlreadySentIsDroppedBeforeTheApplication() {
		device(Sdl.EVENT_GAMEPAD_ADDED, 2);
		// 0 at the start, as in the context
		axis(2, 0, (short) 0);
		axis(2, 0, (short) 1000);
		axis(2, 0, (short) 1000);
		// another axis, another pad: their own last values
		axis(2, 1, (short) 1000);
		device(Sdl.EVENT_GAMEPAD_ADDED, 7);
		axis(7, 0, (short) 1000);
		// a negative trigger after 0 is still 0
		axis(2, 4, (short) -3);
		final float value = 1000 / 32767.0f;
		assertEquals(List.of("added 2 Pad 2", "2 LEFT_X " + value, "2 LEFT_Y " + value, "added 7 Pad 7", "7 LEFT_X " + value), this.recorder.seen);
	}

	@Test
	void aLostFocusForgetsTheValuesSent() {
		device(Sdl.EVENT_GAMEPAD_ADDED, 2);
		axis(2, 0, (short) 1000);
		// the context brings the axes back to 0 at the loss of the focus: the same value after it is news again
		this.gamepads.focusLost();
		axis(2, 0, (short) 1000);
		final float value = 1000 / 32767.0f;
		assertEquals(List.of("added 2 Pad 2", "2 LEFT_X " + value, "2 LEFT_X " + value), this.recorder.seen);
	}

	@Test
	void aRemovalIsToldEvenWhenSdlFailsToClose() {
		this.natives.closeFails = true;
		device(Sdl.EVENT_GAMEPAD_ADDED, 9);
		device(Sdl.EVENT_GAMEPAD_REMOVED, 9);
		assertEquals(List.of("added 9 Pad 9", "removed 9"), this.recorder.seen);
		assertEquals(List.of(9L), this.natives.closed);
		assertEquals(0, this.gamepads.openCount());
	}

	@Test
	void aRemovedPadIsClosed() {
		device(Sdl.EVENT_GAMEPAD_ADDED, 8);
		device(Sdl.EVENT_GAMEPAD_REMOVED, 8);
		// a pad that is gone says nothing more
		button(8, 1, true);
		device(Sdl.EVENT_GAMEPAD_REMOVED, 8);
		assertEquals(List.of("added 8 Pad 8", "removed 8"), this.recorder.seen);
		assertEquals(List.of(8L), this.natives.closed);
		assertEquals(0, this.gamepads.openCount());
	}

	@Test
	void theEventsOfAnUnknownPadOrButtonAreIgnored() {
		button(4, 0, true);
		axis(4, 0, (short) 100);
		device(Sdl.EVENT_GAMEPAD_ADDED, 4);
		// a paddle (SDL_GAMEPAD_BUTTON_RIGHT_PADDLE1 = 16) and an axis SDL may add later
		button(4, 16, true);
		axis(4, 6, (short) 100);
		// announced twice: opened once
		device(Sdl.EVENT_GAMEPAD_ADDED, 4);
		assertEquals(List.of("added 4 Pad 4"), this.recorder.seen);
	}

	@Test
	void aPadThatCannotOpenIsLeftOut() {
		this.natives.refused.add(5);
		device(Sdl.EVENT_GAMEPAD_ADDED, 5);
		button(5, 0, true);
		assertTrue(this.recorder.seen.isEmpty());
		assertEquals(0, this.gamepads.openCount());
	}

	@Test
	void theIdOfSdlIsUnsigned() {
		device(Sdl.EVENT_GAMEPAD_ADDED, -2);
		assertEquals("added 4294967294 Pad -2", this.recorder.seen.get(0));
	}

	@Test
	void theWindowClosesEveryPadItOpened() {
		device(Sdl.EVENT_GAMEPAD_ADDED, 1);
		device(Sdl.EVENT_GAMEPAD_ADDED, 2);
		this.gamepads.closeAll();
		assertEquals(List.of(1L, 2L), this.natives.closed);
		assertEquals(0, this.gamepads.openCount());
		assertEquals(List.of("added 1 Pad 1", "added 2 Pad 2"), this.recorder.seen);
	}

	@Test
	void onlyTheFiveEventsOfTheApiAreRead() {
		assertTrue(SdlGamepads.handles(Sdl.EVENT_GAMEPAD_AXIS_MOTION));
		assertTrue(SdlGamepads.handles(Sdl.EVENT_GAMEPAD_REMOVED));
		// SDL_EVENT_GAMEPAD_REMAPPED, then the touchpads and sensors
		assertFalse(SdlGamepads.handles(0x655));
		// SDL_EVENT_JOYSTICK_BUTTON_DOWN
		assertFalse(SdlGamepads.handles(0x603));
		assertEquals(-1.0f, SdlGamepads.stick((short) -32768));
		assertEquals(0.0f, SdlGamepads.stick((short) 0));
		assertEquals(1.0f, SdlGamepads.trigger((short) 32767));
		assertEquals(0.0f, SdlGamepads.trigger((short) -32768));
	}
}
