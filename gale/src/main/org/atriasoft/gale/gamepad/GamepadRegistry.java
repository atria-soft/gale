package org.atriasoft.gale.gamepad;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The gamepads plugged in one window, as the context keeps them. The window names a pad by its own number (SDL's joystick
 * instance id, the handle of the headless window); the registry gives it an {@link Gamepad#id()} and a
 * {@link Gamepad#slot()}, keeps its state, drops the events that change nothing and releases what an unplugged pad held.
 * <p>
 * The changes come from one thread (the context applies them on the thread of the application); the reads
 * ({@link #list()}, {@link #state(int)}) may come from any thread. The listener is called outside the lock, after the
 * state moved.
 */
public final class GamepadRegistry {
	private static final int BUTTONS = GamepadButton.values().length;
	private static final int AXES = GamepadAxis.values().length;

	/** One plugged pad. Guarded by the registry. */
	private static final class Entry {
		final Gamepad pad;
		final boolean[] buttons = new boolean[GamepadRegistry.BUTTONS];
		final float[] axes = new float[GamepadRegistry.AXES];

		Entry(final Gamepad pad) {
			this.pad = pad;
		}
	}

	private final Object lock = new Object();
	/** The pads by the number of the window. Guarded by {@link #lock}. */
	private final Map<Long, Entry> byDevice = new HashMap<>();
	/** The last id given. Guarded by {@link #lock}. */
	private int lastId = 0;

	/**
	 * A pad was plugged. A device already known is ignored (SDL may announce a pad twice around its initialisation).
	 * @param device the number the window gives the pad
	 * @param name the name the system gives it, null for none
	 * @param listener who hears it
	 * @return the new pad, null when the device was known
	 */
	public Gamepad add(final long device, final String name, final GamepadListener listener) {
		final Gamepad pad;
		synchronized (this.lock) {
			if (this.byDevice.containsKey(device)) {
				return null;
			}
			this.lastId++;
			pad = new Gamepad(this.lastId, freeSlot(), name == null ? "" : name);
			this.byDevice.put(device, new Entry(pad));
		}
		listener.gamepadAdded(pad);
		return pad;
	}

	/** The smallest slot no pad holds. Under {@link #lock}. */
	private int freeSlot() {
		int slot = 0;
		boolean taken = true;
		while (taken) {
			taken = false;
			for (final Entry entry : this.byDevice.values()) {
				if (entry.pad.slot() == slot) {
					taken = true;
					slot++;
					break;
				}
			}
		}
		return slot;
	}

	/**
	 * A pad was unplugged: each button it held is released and each axis off 0 is brought back to 0 (ordinary events, so an
	 * application that counts its presses never keeps one), then it is removed. An unknown device is ignored.
	 * @param device the number the window gave the pad
	 * @param listener who hears it
	 * @return the removed pad, null when the device was unknown
	 */
	public Gamepad remove(final long device, final GamepadListener listener) {
		final Entry entry;
		final boolean[] held;
		final float[] moved;
		synchronized (this.lock) {
			entry = this.byDevice.get(device);
			if (entry == null) {
				return null;
			}
			held = entry.buttons.clone();
			moved = entry.axes.clone();
		}
		for (final GamepadButton button : GamepadButton.values()) {
			if (held[button.ordinal()]) {
				button(device, button, false, listener);
			}
		}
		for (final GamepadAxis axis : GamepadAxis.values()) {
			if (moved[axis.ordinal()] != 0.0f) {
				axis(device, axis, 0.0f, listener);
			}
		}
		synchronized (this.lock) {
			this.byDevice.remove(device);
		}
		listener.gamepadRemoved(entry.pad);
		return entry.pad;
	}

	/**
	 * A button of a pad went down or up. Ignored when the device is unknown or the button already in that state.
	 * @param device the number the window gave the pad
	 * @param button the button
	 * @param down true when pressed
	 * @param listener who hears it
	 */
	public void button(final long device, final GamepadButton button, final boolean down, final GamepadListener listener) {
		Objects.requireNonNull(button, "button");
		final Gamepad pad;
		synchronized (this.lock) {
			final Entry entry = this.byDevice.get(device);
			if (entry == null || entry.buttons[button.ordinal()] == down) {
				return;
			}
			entry.buttons[button.ordinal()] = down;
			pad = entry.pad;
		}
		listener.gamepadButton(pad, button, down);
	}

	/**
	 * An axis of a pad moved. The value is brought into the range of the axis ({@link GamepadAxis#clamp(float)}); ignored
	 * when the device is unknown or the value unchanged.
	 * @param device the number the window gave the pad
	 * @param axis the axis
	 * @param value its new value
	 * @param listener who hears it
	 */
	public void axis(final long device, final GamepadAxis axis, final float value, final GamepadListener listener) {
		Objects.requireNonNull(axis, "axis");
		final float clamped = axis.clamp(value);
		final Gamepad pad;
		synchronized (this.lock) {
			final Entry entry = this.byDevice.get(device);
			if (entry == null || entry.axes[axis.ordinal()] == clamped) {
				return;
			}
			entry.axes[axis.ordinal()] = clamped;
			pad = entry.pad;
		}
		listener.gamepadAxis(pad, axis, clamped);
	}

	/**
	 * The pads plugged now.
	 * @return a copy, by slot
	 */
	public List<Gamepad> list() {
		final List<Gamepad> out = new ArrayList<>();
		synchronized (this.lock) {
			for (final Entry entry : this.byDevice.values()) {
				out.add(entry.pad);
			}
		}
		out.sort(Comparator.comparingInt(Gamepad::slot));
		return out;
	}

	/**
	 * What a pad holds now.
	 * @param id the {@link Gamepad#id()} of the pad
	 * @return a copy of its state, null when no pad plugged has this id
	 */
	public GamepadState state(final int id) {
		synchronized (this.lock) {
			for (final Entry entry : this.byDevice.values()) {
				if (entry.pad.id() == id) {
					return new GamepadState(entry.pad, entry.buttons, entry.axes);
				}
			}
		}
		return null;
	}
}
