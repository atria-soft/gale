package org.atriasoft.gale.gamepad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The registry of the context: ids, slots, state, the events that change nothing, what an unplugged pad held. */
class GamepadRegistryTest {
	/** Writes down what it hears. */
	private static class Recorder implements GamepadListener {
		final List<String> seen = new ArrayList<>();

		@Override
		public void gamepadAdded(final Gamepad pad) {
			this.seen.add("added " + pad.id() + "@" + pad.slot() + " " + pad.name());
		}

		@Override
		public void gamepadRemoved(final Gamepad pad) {
			this.seen.add("removed " + pad.id());
		}

		@Override
		public void gamepadButton(final Gamepad pad, final GamepadButton button, final boolean down) {
			this.seen.add(pad.id() + " " + button + (down ? " down" : " up"));
		}

		@Override
		public void gamepadAxis(final Gamepad pad, final GamepadAxis axis, final float value) {
			this.seen.add(pad.id() + " " + axis + " " + value);
		}
	}

	@Test
	void aPlugGivesAnIdAndTheFirstSlot() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		final Gamepad first = registry.add(100L, "Pad A", recorder);
		final Gamepad second = registry.add(7L, null, recorder);
		assertEquals(new Gamepad(1, 0, "Pad A"), first);
		assertEquals(new Gamepad(2, 1, ""), second);
		assertEquals(List.of("added 1@0 Pad A", "added 2@1 "), recorder.seen);
		assertEquals(List.of(first, second), registry.list());
		// the same device announced twice stays one pad
		assertNull(registry.add(100L, "Pad A", recorder));
		assertEquals(2, registry.list().size());
	}

	@Test
	void theSlotOfAnUnpluggedPadGoesToTheNextOne() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		registry.add(1L, "a", recorder);
		final Gamepad b = registry.add(2L, "b", recorder);
		registry.add(3L, "c", recorder);
		registry.remove(2L, recorder);
		final Gamepad d = registry.add(4L, "d", recorder);
		assertEquals(b.slot(), d.slot());
		assertNotEquals(b.id(), d.id());
		assertEquals(4, d.id());
		final Gamepad e = registry.add(5L, "e", recorder);
		assertEquals(3, e.slot());
		final List<Integer> slots = new ArrayList<>();
		for (final Gamepad pad : registry.list()) {
			slots.add(pad.slot());
		}
		assertEquals(List.of(0, 1, 2, 3), slots);
		// the same device plugged back is a new pad
		registry.remove(1L, recorder);
		final Gamepad again = registry.add(1L, "a", recorder);
		assertEquals(0, again.slot());
		assertEquals(6, again.id());
	}

	@Test
	void theStateFollowsTheEventsAndDropsTheUselessOnes() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		final Gamepad pad = registry.add(9L, "p", recorder);
		registry.button(9L, GamepadButton.SOUTH, true, recorder);
		registry.button(9L, GamepadButton.SOUTH, true, recorder);
		registry.axis(9L, GamepadAxis.LEFT_X, -0.5f, recorder);
		registry.axis(9L, GamepadAxis.LEFT_X, -0.5f, recorder);
		registry.axis(9L, GamepadAxis.LEFT_TRIGGER, -0.2f, recorder);
		registry.axis(9L, GamepadAxis.RIGHT_Y, 3.0f, recorder);
		assertEquals(List.of("added 1@0 p", "1 SOUTH down", "1 LEFT_X -0.5", "1 RIGHT_Y 1.0"), recorder.seen);
		final GamepadState state = registry.state(pad.id());
		assertEquals(pad, state.pad());
		assertTrue(state.isDown(GamepadButton.SOUTH));
		assertFalse(state.isDown(GamepadButton.EAST));
		assertEquals(-0.5f, state.axis(GamepadAxis.LEFT_X));
		assertEquals(0.0f, state.axis(GamepadAxis.LEFT_TRIGGER));
		assertEquals(1.0f, state.axis(GamepadAxis.RIGHT_Y));
		// a copy: it does not move afterwards
		registry.button(9L, GamepadButton.SOUTH, false, recorder);
		assertTrue(state.isDown(GamepadButton.SOUTH));
		assertFalse(registry.state(pad.id()).isDown(GamepadButton.SOUTH));
	}

	@Test
	void anUnpluggedPadReleasesWhatItHeld() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		final Gamepad pad = registry.add(5L, "p", recorder);
		registry.button(5L, GamepadButton.DPAD_LEFT, true, recorder);
		registry.button(5L, GamepadButton.START, true, recorder);
		registry.axis(5L, GamepadAxis.RIGHT_TRIGGER, 0.75f, recorder);
		recorder.seen.clear();
		assertEquals(pad, registry.remove(5L, recorder));
		assertEquals(List.of("1 START up", "1 DPAD_LEFT up", "1 RIGHT_TRIGGER 0.0", "removed 1"), recorder.seen);
		assertTrue(registry.list().isEmpty());
		assertNull(registry.state(pad.id()));
	}

	@Test
	void aPadIsRemovedEvenWhenTheApplicationThrows() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		registry.add(5L, "p", recorder);
		registry.button(5L, GamepadButton.SOUTH, true, recorder);
		final GamepadListener throwing = new Recorder() {
			@Override
			public void gamepadButton(final Gamepad pad, final GamepadButton button, final boolean down) {
				throw new IllegalStateException("the application failed");
			}
		};
		assertThrows(IllegalStateException.class, () -> registry.remove(5L, throwing));
		assertTrue(registry.list().isEmpty());
		assertNull(registry.state(1));
		// its slot is free again
		assertEquals(0, registry.add(6L, "q", recorder).slot());
	}

	@Test
	void aLostFocusReleasesEveryPadThatStaysPlugged() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		final Gamepad first = registry.add(1L, "a", recorder);
		final Gamepad second = registry.add(2L, "b", recorder);
		registry.button(2L, GamepadButton.EAST, true, recorder);
		registry.axis(2L, GamepadAxis.LEFT_Y, -1.0f, recorder);
		registry.button(1L, GamepadButton.DPAD_UP, true, recorder);
		registry.button(1L, GamepadButton.SOUTH, true, recorder);
		registry.axis(1L, GamepadAxis.RIGHT_TRIGGER, 0.5f, recorder);
		recorder.seen.clear();
		registry.releaseAll(recorder);
		assertEquals(List.of("1 SOUTH up", "1 DPAD_UP up", "1 RIGHT_TRIGGER 0.0", "2 EAST up", "2 LEFT_Y 0.0"), recorder.seen);
		assertEquals(List.of(first, second), registry.list());
		assertFalse(registry.state(first.id()).isDown(GamepadButton.SOUTH));
		assertEquals(0.0f, registry.state(second.id()).axis(GamepadAxis.LEFT_Y));
		// nothing held: nothing to tell; and the pads move again afterwards
		recorder.seen.clear();
		registry.releaseAll(recorder);
		registry.axis(2L, GamepadAxis.LEFT_Y, -1.0f, recorder);
		assertEquals(List.of("2 LEFT_Y -1.0"), recorder.seen);
	}

	@Test
	void anUnknownDeviceIsIgnored() {
		final GamepadRegistry registry = new GamepadRegistry();
		final Recorder recorder = new Recorder();
		registry.button(3L, GamepadButton.NORTH, true, recorder);
		registry.axis(3L, GamepadAxis.LEFT_Y, 0.3f, recorder);
		assertNull(registry.remove(3L, recorder));
		assertTrue(recorder.seen.isEmpty());
		assertNull(registry.state(1));
	}

	@Test
	void theEnumsFollowSdlsOrder() {
		assertEquals(GamepadButton.SOUTH, GamepadButton.fromIndex(0));
		assertEquals(GamepadButton.DPAD_RIGHT, GamepadButton.fromIndex(14));
		// the paddles, the touchpad click and the misc buttons of SDL are outside the API
		assertNull(GamepadButton.fromIndex(15));
		assertNull(GamepadButton.fromIndex(-1));
		assertEquals(GamepadAxis.LEFT_X, GamepadAxis.fromIndex(0));
		assertEquals(GamepadAxis.RIGHT_TRIGGER, GamepadAxis.fromIndex(5));
		assertNull(GamepadAxis.fromIndex(6));
		assertTrue(GamepadAxis.LEFT_TRIGGER.isTrigger());
		assertFalse(GamepadAxis.RIGHT_X.isTrigger());
		assertEquals(0.0f, GamepadAxis.LEFT_X.clamp(Float.NaN));
		assertEquals(-1.0f, GamepadAxis.LEFT_X.clamp(-2.0f));
	}
}
