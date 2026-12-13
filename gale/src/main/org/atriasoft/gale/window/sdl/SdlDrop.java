package org.atriasoft.gale.window.sdl;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.window.WindowListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The translator of SDL's drop events into the drags of gale, without SDL (lot S5.1, doc/SDL_S5.md section 2.2). The events of a drop
 * come in a sequence: {@code DROP_BEGIN} (no position), {@code DROP_POSITION} while the drag moves, then at the drop one
 * {@code DROP_FILE} per file or one {@code DROP_TEXT} per line of a text, and {@code DROP_COMPLETE}; a drag that leaves ends with a
 * {@code DROP_COMPLETE} and nothing before it (SDL 3.4.20, the x11 and Wayland drivers: {@code SDL_x11events.c}, {@code
 * SDL_waylandevents.c}).
 * <ul>
 * <li>The first position gives {@link DragStatus#ENTER}, the next ones {@link DragStatus#OVER}, with {@link DropData#SOME_DATA}: SDL
 * does not say what a drag carries before the drop (the kind is lost, it is not guessed).</li>
 * <li>The complete gives {@link DragStatus#DROP} with the files (a list of paths) or the text, else {@link DragStatus#LEAVE}. The lines of
 * a text come one event each (SDL cuts at every line break), they are joined by {@code \n}: the empty lines are lost, SDL drops them. A
 * drop that holds files and text gives the files. A uri-list that names nothing local ({@code http:}) gives no data: it ends as a leave.</li>
 * <li>Positions are pixels of the surface with their origin at the bottom-left, as the pointer's: {@code (x * density, height - y *
 * density)}. SDL gives the drop events the window's own units, floats.</li>
 * </ul>
 * The window answers nothing to the source (SDL has no function for it): {@code acceptDrop} has no effect under SDL.
 */
final class SdlDrop {
	private static final Logger LOGGER = LoggerFactory.getLogger(SdlDrop.class);

	private final WindowListener listener;
	private float surfaceHeight;
	private float density = 1.0f;
	private boolean entered;
	private final List<Path> files = new ArrayList<>();
	private final List<String> lines = new ArrayList<>();

	/**
	 * @param listener who gets the drags
	 */
	SdlDrop(final WindowListener listener) {
		this.listener = Objects.requireNonNull(listener, "listener");
	}

	/**
	 * The surface the positions are given on (as {@link SdlInput#surface}).
	 * @param heightPixels the height of the surface, in pixels
	 * @param pixelDensity the pixels of the surface for one coordinate of the window
	 */
	void surface(final float heightPixels, final float pixelDensity) {
		this.surfaceHeight = heightPixels;
		this.density = pixelDensity > 0.0f ? pixelDensity : 1.0f;
	}

	private Vector2f toSurface(final float x, final float y) {
		return new Vector2f(x * this.density, this.surfaceHeight - y * this.density);
	}

	/** {@code SDL_EVENT_DROP_BEGIN}: a drag came over the window; nothing is told before its first position. */
	void begin() {
		this.entered = false;
		this.files.clear();
		this.lines.clear();
	}

	/**
	 * {@code SDL_EVENT_DROP_POSITION}.
	 * @param x where the drag is, in the units of the window
	 * @param y from the top of the window
	 */
	void position(final float x, final float y) {
		final DragStatus status = this.entered ? DragStatus.OVER : DragStatus.ENTER;
		this.entered = true;
		this.listener.drag(status, toSurface(x, y), DropData.SOME_DATA);
	}

	/**
	 * {@code SDL_EVENT_DROP_FILE}: one file of the drop.
	 * @param path its path, as SDL gives it (a local path, decoded from the URI)
	 */
	void file(final String path) {
		try {
			this.files.add(Path.of(path).toAbsolutePath());
		} catch (final InvalidPathException ex) {
			LOGGER.warn("A dropped file has no usable path ({}): skipped", ex.getMessage());
		}
	}

	/**
	 * {@code SDL_EVENT_DROP_TEXT}: one line of the text dropped.
	 * @param line the line, without its line break
	 */
	void text(final String line) {
		this.lines.add(line);
	}

	/**
	 * {@code SDL_EVENT_DROP_COMPLETE}: the drop was made, or the drag left.
	 * @param x where the pointer was, in the units of the window
	 * @param y from the top of the window
	 */
	void complete(final float x, final float y) {
		final boolean wasOver = this.entered;
		final DropData data;
		if (!this.files.isEmpty()) {
			data = DropData.ofFiles(this.files);
		} else if (!this.lines.isEmpty()) {
			data = DropData.ofText(String.join("\n", this.lines));
		} else {
			data = null;
		}
		this.begin();
		if (data != null) {
			this.listener.drag(DragStatus.DROP, toSurface(x, y), data);
		} else if (wasOver) {
			this.listener.drag(DragStatus.LEAVE, toSurface(x, y), DropData.SOME_DATA);
		}
	}
}
