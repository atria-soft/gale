package org.atriasoft.gale.window.headless;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.gamepad.Gamepad;
import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.gamepad.GamepadState;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.render.nil.NullBackendProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Virtual gamepads of the headless window reach the application on its GUI thread, in order, like the keyboard; the list
 * and the states the context gives agree with the events heard.
 */
@Timeout(30)
class HeadlessGamepadTest {
	/** Runs one step per frame, then stops. */
	private static class StepApplication extends GaleApplication {
		private final List<Runnable> steps;
		private int frame = 0;
		/** What the context says at the start of each frame, after the events of the step before. */
		final List<String> polled = new ArrayList<>();

		StepApplication(final List<Runnable> steps) {
			this.steps = steps;
			setSize(new Vector2f(64, 64));
		}

		@Override
		public void onDraw(final GaleContext context) {
			if (this.frame > 0) {
				this.polled.add(HeadlessGamepadTest.describe(context));
			}
			if (this.frame < this.steps.size()) {
				this.steps.get(this.frame).run();
				this.frame++;
				markDrawingIsNeeded();
				return;
			}
			context.stop(0);
		}
	}

	/** Writes down each gamepad event, with the state the context gives while it is heard. */
	private static final class GamepadApplication extends StepApplication {
		final List<String> seen = new ArrayList<>();
		final List<Thread> threads = new ArrayList<>();

		GamepadApplication(final List<Runnable> steps) {
			super(steps);
		}

		private void heard(final String what) {
			this.threads.add(Thread.currentThread());
			this.seen.add(what);
		}

		@Override
		public void onGamepadAdded(final Gamepad pad) {
			heard("added " + pad.id() + "@" + pad.slot() + " " + pad.name());
		}

		@Override
		public void onGamepadRemoved(final Gamepad pad) {
			heard("removed " + pad.id() + " listed=" + GaleContext.getContext().getGamepads().size());
		}

		@Override
		public void onGamepadButton(final Gamepad pad, final GamepadButton button, final boolean down) {
			final GamepadState state = GaleContext.getContext().getGamepadState(pad.id());
			// the releases of an unplug come after the pad left the list
			heard(pad.id() + " " + button + (down ? " down" : " up") + " polled=" + (state == null ? "gone" : String.valueOf(state.isDown(button))));
		}

		@Override
		public void onGamepadAxis(final Gamepad pad, final GamepadAxis axis, final float value) {
			final GamepadState state = GaleContext.getContext().getGamepadState(pad.id());
			heard(pad.id() + " " + axis + " " + value + " polled=" + (state == null ? "gone" : String.valueOf(state.axis(axis))));
		}

		@Override
		public void onKeyboard(final KeySpecial special, final KeyKeyboard type, final Character value, final KeyStatus state) {
			heard("key " + type + " " + state);
		}
	}

	/** A key as a window sends it, in the same queue as the gamepads. */
	static void key(final KeyKeyboard type, final KeyStatus status) {
		GaleContext.getContext().operatingSystemsetKeyboard(new KeySpecial(), type, status, false);
	}

	/** The pads the context lists, with what each holds. */
	static String describe(final GaleContext context) {
		final StringBuilder out = new StringBuilder();
		for (final Gamepad pad : context.getGamepads()) {
			final GamepadState state = context.getGamepadState(pad.id());
			out.append(out.isEmpty() ? "" : " | ").append(pad.id()).append('@').append(pad.slot());
			for (final GamepadButton button : GamepadButton.values()) {
				if (state.isDown(button)) {
					out.append(' ').append(button);
				}
			}
			for (final GamepadAxis axis : GamepadAxis.values()) {
				if (state.axis(axis) != 0.0f) {
					out.append(' ').append(axis).append('=').append(state.axis(axis));
				}
			}
		}
		return out.toString();
	}

	@Test
	void theEventsReachTheApplicationInOrder() {
		final HeadlessWindow window = new HeadlessWindow();
		final long[] pads = new long[3];
		final GamepadApplication application = new GamepadApplication(List.of(() -> {
			pads[0] = window.plugGamepad("Pad A");
			pads[1] = window.plugGamepad("Pad B");
		}, () -> {
			window.simulateGamepadButton(pads[0], GamepadButton.SOUTH, true);
			window.simulateGamepadAxis(pads[1], GamepadAxis.LEFT_X, -0.25f);
			key(KeyKeyboard.LEFT, KeyStatus.down);
			window.simulateGamepadAxis(pads[1], GamepadAxis.RIGHT_TRIGGER, 2.0f);
		}, () -> {
			window.simulateGamepadButton(pads[0], GamepadButton.SOUTH, false);
			window.simulateGamepadButton(pads[1], GamepadButton.DPAD_UP, true);
		}, () -> window.unplugGamepad(pads[1]), () -> {
			// the slot of the unplugged pad goes to the next one
			pads[2] = window.plugGamepad("Pad C");
		}));
		final Thread gui = Thread.currentThread();
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("added 1@0 Pad A", "added 2@1 Pad B", //
				"1 SOUTH down polled=true", "2 LEFT_X -0.25 polled=-0.25", "key LEFT down", "2 RIGHT_TRIGGER 1.0 polled=1.0", //
				"1 SOUTH up polled=false", "2 DPAD_UP down polled=true", //
				"2 DPAD_UP up polled=gone", "2 LEFT_X 0.0 polled=gone", "2 RIGHT_TRIGGER 0.0 polled=gone", "removed 2 listed=1", //
				"added 3@1 Pad C"), application.seen);
		assertEquals(List.of("1@0 | 2@1", "1@0 SOUTH | 2@1 LEFT_X=-0.25 RIGHT_TRIGGER=1.0", "1@0 | 2@1 DPAD_UP LEFT_X=-0.25 RIGHT_TRIGGER=1.0", "1@0", "1@0 | 3@1"),
				application.polled);
		for (final Thread thread : application.threads) {
			assertEquals(gui, thread);
		}
	}

	@Test
	void aLostFocusReleasesWhatThePadsHeld() {
		final HeadlessWindow window = new HeadlessWindow();
		final long[] pads = new long[2];
		final GamepadApplication application = new GamepadApplication(List.of(() -> {
			pads[0] = window.plugGamepad("Pad A");
			pads[1] = window.plugGamepad("Pad B");
		}, () -> {
			window.simulateGamepadButton(pads[0], GamepadButton.SOUTH, true);
			window.simulateGamepadButton(pads[1], GamepadButton.DPAD_UP, true);
			window.simulateGamepadAxis(pads[1], GamepadAxis.LEFT_Y, 0.5f);
		}, () -> window.simulateFocus(false), () -> {
			// nothing held any more: a second loss tells nothing
			window.simulateFocus(false);
		}, () -> {
			window.simulateFocus(true);
			window.simulateGamepadButton(pads[0], GamepadButton.SOUTH, true);
		}));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("added 1@0 Pad A", "added 2@1 Pad B", //
				"1 SOUTH down polled=true", "2 DPAD_UP down polled=true", "2 LEFT_Y 0.5 polled=0.5", //
				"1 SOUTH up polled=false", "2 DPAD_UP up polled=false", "2 LEFT_Y 0.0 polled=0.0", //
				"1 SOUTH down polled=true"), application.seen);
		// the pads stay plugged across the loss
		assertEquals(List.of("1@0 | 2@1", "1@0 SOUTH | 2@1 DPAD_UP LEFT_Y=0.5", "1@0 | 2@1", "1@0 | 2@1", "1@0 SOUTH | 2@1"), application.polled);
	}

	@Test
	void anApplicationThatIgnoresGamepadsRunsAsBefore() {
		final HeadlessWindow window = new HeadlessWindow();
		final List<String> keys = new ArrayList<>();
		final StepApplication application = new StepApplication(List.of(() -> {
			final long pad = window.plugGamepad("Pad");
			window.simulateGamepadButton(pad, GamepadButton.START, true);
			key(KeyKeyboard.UP, KeyStatus.down);
			window.simulateGamepadAxis(pad, GamepadAxis.LEFT_Y, 0.5f);
			window.unplugGamepad(pad);
		}, () -> key(KeyKeyboard.UP, KeyStatus.up))) {
			@Override
			public void onKeyboard(final KeySpecial special, final KeyKeyboard type, final Character value, final KeyStatus state) {
				keys.add(type + " " + state);
			}
		};
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(List.of("UP down", "UP up"), keys);
		assertEquals(List.of("", ""), application.polled);
	}

	@Test
	void theWindowRefusesWhatCannotBe() {
		final HeadlessWindow closed = new HeadlessWindow();
		assertThrows(IllegalStateException.class, () -> closed.plugGamepad("Pad"));
		assertThrows(IllegalStateException.class, () -> closed.simulateGamepadButton(1L, GamepadButton.SOUTH, true));
		final HeadlessWindow window = new HeadlessWindow();
		final List<Class<?>> refused = new ArrayList<>();
		final StepApplication application = new StepApplication(List.of(() -> {
			try {
				window.simulateGamepadAxis(42L, GamepadAxis.LEFT_X, 0.5f);
			} catch (final IllegalArgumentException ex) {
				refused.add(ex.getClass());
			}
			try {
				window.unplugGamepad(42L);
			} catch (final IllegalArgumentException ex) {
				refused.add(ex.getClass());
			}
		}));
		assertEquals(0, new WindowContext(application, new String[0], new NullBackendProvider(), window).run());
		assertEquals(2, refused.size());
	}
}
