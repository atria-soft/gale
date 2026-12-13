package org.atriasoft.gale.window.sdl;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.MonitorInfo;

/**
 * The monitors of the SDL window (lot S5.1, doc/SDL_S5.md section 2.5), from what SDL says of its displays, without SDL. The index of
 * a monitor is its rank in the list gale shows ({@link MonitorInfo}: the primary one first, the others in SDL's order); SDL's own
 * identifiers of displays are not stable numbers and never leave the window.
 */
final class SdlMonitors {
	/**
	 * One display as SDL describes it.
	 * @param id the identifier SDL gave it ({@code SDL_DisplayID})
	 * @param name its name
	 * @param x the left of its bounds in the desktop space
	 * @param y the top of its bounds
	 * @param width the width of its bounds
	 * @param height the height of its bounds
	 */
	record Display(int id, String name, int x, int y, int width, int height) {
	}

	/** The displays of the machine in the order gale numbers them. */
	private final List<Display> ordered;
	private final List<MonitorInfo> infos;

	/**
	 * @param displays the displays in SDL's order
	 * @param primaryId the identifier of the primary display (0 or unknown: the first one is the primary)
	 */
	SdlMonitors(final List<Display> displays, final int primaryId) {
		final List<Display> sorted = new ArrayList<>(displays.size());
		for (final Display display : displays) {
			if (display.id() == primaryId) {
				sorted.add(0, display);
			} else {
				sorted.add(display);
			}
		}
		this.ordered = List.copyOf(sorted);
		final List<MonitorInfo> made = new ArrayList<>(sorted.size());
		for (int index = 0; index < sorted.size(); index++) {
			final Display display = sorted.get(index);
			made.add(new MonitorInfo(index, display.name(), new Vector2f(display.x(), display.y()), new Vector2f(display.width(), display.height()), index == 0));
		}
		this.infos = List.copyOf(made);
	}

	/**
	 * @return the monitors, the primary one first (empty when SDL knows no display)
	 */
	List<MonitorInfo> infos() {
		return this.infos;
	}

	/**
	 * The index of a display.
	 * @param displayId the identifier SDL gave it
	 * @return its index, -1 when it is not one of the monitors
	 */
	int indexOf(final int displayId) {
		for (int index = 0; index < this.ordered.size(); index++) {
			if (this.ordered.get(index).id() == displayId) {
				return index;
			}
		}
		return -1;
	}

	/**
	 * The display of an index.
	 * @param index the index, -1 for the primary monitor
	 * @return the identifier of the display, 0 when there is none (an index past the monitors, or no monitor at all)
	 */
	int displayOf(final int index) {
		if (this.ordered.isEmpty() || index >= this.ordered.size() || index < -1) {
			return 0;
		}
		return this.ordered.get(Math.max(0, index)).id();
	}
}
