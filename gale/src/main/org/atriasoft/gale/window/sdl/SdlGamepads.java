package org.atriasoft.gale.window.sdl;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.atriasoft.gale.gamepad.GamepadAxis;
import org.atriasoft.gale.gamepad.GamepadButton;
import org.atriasoft.gale.window.WindowListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The gamepads of the SDL window: SDL's gamepad events translated into {@link WindowListener} events. Pure (the calls to
 * SDL go through {@link Natives}), tested without SDL. A pad is opened at its {@code SDL_EVENT_GAMEPAD_ADDED} (SDL sends
 * one for each pad already plugged when the subsystem starts) and closed at its removal or with the window. The window
 * names a pad by its {@code SDL_JoystickID}, unsigned. Video thread only.
 */
final class SdlGamepads {
	private static final Logger LOGGER = LoggerFactory.getLogger(SdlGamepads.class);
	/** {@code SDL_JOYSTICK_AXIS_MAX} (SDL_joystick.h). */
	private static final float AXIS_MAX = 32767.0f;

	/** The calls to SDL. */
	interface Natives {
		/**
		 * {@code SDL_OpenGamepad}.
		 * @param instanceId the joystick id of the event
		 * @return the pad, null or address 0 when it cannot be opened
		 */
		MemorySegment open(int instanceId);

		/**
		 * {@code SDL_GetGamepadName}.
		 * @param pad an opened pad
		 * @return its name, "" for none
		 */
		String name(MemorySegment pad);

		/**
		 * {@code SDL_CloseGamepad}.
		 * @param pad an opened pad
		 */
		void close(MemorySegment pad);

		/**
		 * {@code SDL_GetError}.
		 * @return why the last call failed
		 */
		String error();
	}

	private final WindowListener listener;
	private final Natives natives;
	/** The opened pads, by joystick id. */
	private final Map<Integer, MemorySegment> opened = new LinkedHashMap<>();

	SdlGamepads(final WindowListener listener, final Natives natives) {
		this.listener = Objects.requireNonNull(listener, "listener");
		this.natives = Objects.requireNonNull(natives, "natives");
	}

	/**
	 * Whether an event type is a gamepad event this class reads.
	 * @param type the {@code type} of an {@code SDL_Event}
	 * @return true for the axis, button, added and removed events
	 */
	static boolean handles(final int type) {
		return type >= Sdl.EVENT_GAMEPAD_AXIS_MOTION && type <= Sdl.EVENT_GAMEPAD_REMOVED;
	}

	/**
	 * A stick axis of SDL, normalised.
	 * @param raw SDL's value, -32768 to 32767
	 * @return -1 to 1 (SDL's -32768 reads -1)
	 */
	static float stick(final short raw) {
		return Math.max(-1.0f, raw / SdlGamepads.AXIS_MAX);
	}

	/**
	 * A trigger of SDL, normalised.
	 * @param raw SDL's value, 0 (released) to 32767
	 * @return 0 to 1 (a negative value some drivers give reads 0)
	 */
	static float trigger(final short raw) {
		return Math.max(0.0f, raw / SdlGamepads.AXIS_MAX);
	}

	/**
	 * One gamepad event of SDL ({@link #handles(int)}).
	 * @param event the {@code SDL_Event}
	 */
	void handle(final MemorySegment event) {
		final int type = event.get(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE);
		final int which = event.get(ValueLayout.JAVA_INT, Sdl.GAMEPAD_WHICH);
		final long device = Integer.toUnsignedLong(which);
		switch (type) {
			case Sdl.EVENT_GAMEPAD_ADDED -> this.added(which, device);
			case Sdl.EVENT_GAMEPAD_REMOVED -> {
				final MemorySegment pad = this.opened.remove(which);
				if (pad != null) {
					this.natives.close(pad);
					this.listener.gamepadRemoved(device);
				}
			}
			case Sdl.EVENT_GAMEPAD_BUTTON_DOWN, Sdl.EVENT_GAMEPAD_BUTTON_UP -> {
				final GamepadButton button = GamepadButton.fromIndex(Byte.toUnsignedInt(event.get(ValueLayout.JAVA_BYTE, Sdl.GAMEPAD_BUTTON)));
				if (button != null && this.opened.containsKey(which)) {
					this.listener.gamepadButton(device, button, type == Sdl.EVENT_GAMEPAD_BUTTON_DOWN);
				}
			}
			case Sdl.EVENT_GAMEPAD_AXIS_MOTION -> {
				final GamepadAxis axis = GamepadAxis.fromIndex(Byte.toUnsignedInt(event.get(ValueLayout.JAVA_BYTE, Sdl.GAMEPAD_AXIS)));
				if (axis != null && this.opened.containsKey(which)) {
					final short raw = event.get(ValueLayout.JAVA_SHORT, Sdl.GAMEPAD_AXIS_VALUE);
					this.listener.gamepadAxis(device, axis, axis.isTrigger() ? SdlGamepads.trigger(raw) : SdlGamepads.stick(raw));
				}
			}
			default -> {
				// the other gamepad events (remapped, touchpads, sensors) are not part of the API
			}
		}
	}

	private void added(final int which, final long device) {
		if (this.opened.containsKey(which)) {
			return;
		}
		final MemorySegment pad = this.natives.open(which);
		if (pad == null || pad.address() == 0) {
			LOGGER.warn("SDL cannot open the gamepad {}: {}", device, this.natives.error());
			return;
		}
		this.opened.put(which, pad);
		final String name = this.natives.name(pad);
		LOGGER.info("Gamepad plugged: '{}'", name);
		this.listener.gamepadAdded(device, name == null ? "" : name);
	}

	/** The window closes: every pad still opened is closed, without an event (the application ends with the window). */
	void closeAll() {
		final List<MemorySegment> pads = new ArrayList<>(this.opened.values());
		this.opened.clear();
		for (final MemorySegment pad : pads) {
			try {
				this.natives.close(pad);
			} catch (final RuntimeException ex) {
				LOGGER.warn("SDL_CloseGamepad failed", ex);
			}
		}
	}

	/**
	 * The pads opened now.
	 * @return their count
	 */
	int openCount() {
		return this.opened.size();
	}
}
