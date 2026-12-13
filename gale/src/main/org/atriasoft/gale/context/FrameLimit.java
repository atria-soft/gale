package org.atriasoft.gale.context;

import java.util.Locale;
import java.util.Objects;

/**
 * How the render loop limits its frame rate (doc/RUNTIME.md, "Frame Rate Control"): {@link #display()} (the default), {@link #unlimited()}
 * or {@link #fixed(int)}. Pure: the effective values follow the state of the device ({@link #sleepNanos}, {@link #budgetNanos}).
 * <ul>
 * <li><b>display</b>: with the vertical sync on, the present paces the loop at the refresh rate of the display, so the loop has no
 * sleep of its own, only a floor of one refresh period (a sleep at the display's rate would miss blanks); with it off, the loop keeps to the refresh rate (60 when the display
 * does not say it).</li>
 * <li><b>unlimited</b>: the loop never sleeps; the vertical sync, when on, still paces it.</li>
 * <li><b>fixed N</b>: the loop sleeps to N images a second, as it always did.</li>
 * </ul>
 */
public final class FrameLimit {
	/** The rate a loop keeps to when the display does not say its own (and the budget a frame is judged against then). */
	public static final int FALLBACK_FPS = 60;
	/** The highest fixed limit. */
	public static final int MAX_FPS = 1000;
	private static final long NANOS_PER_SECOND = 1_000_000_000L;
	private static final FrameLimit DISPLAY = new FrameLimit(Kind.DISPLAY, 0);
	private static final FrameLimit UNLIMITED = new FrameLimit(Kind.UNLIMITED, 0);

	/** What the limit follows. */
	public enum Kind {
		/** The refresh rate of the display. */
		DISPLAY,
		/** No sleep at all. */
		UNLIMITED,
		/** A fixed number of images a second. */
		FIXED
	}

	private final Kind kind;
	private final int fps;

	private FrameLimit(final Kind kind, final int fps) {
		this.kind = kind;
		this.fps = fps;
	}

	/**
	 * @return the limit that follows the display
	 */
	public static FrameLimit display() {
		return FrameLimit.DISPLAY;
	}

	/**
	 * @return the limit that never sleeps
	 */
	public static FrameLimit unlimited() {
		return FrameLimit.UNLIMITED;
	}

	/**
	 * @param fps images a second, clamped to 1-{@value #MAX_FPS}
	 * @return the fixed limit
	 */
	public static FrameLimit fixed(final int fps) {
		return new FrameLimit(Kind.FIXED, Math.max(1, Math.min(fps, FrameLimit.MAX_FPS)));
	}

	/**
	 * Read a limit from its text ({@link #toString()}): {@code display}, {@code unlimited} or a number, case and spaces ignored.
	 * @param text the text, may be null
	 * @return the limit, null when the text is none of these
	 */
	public static FrameLimit parse(final String text) {
		if (text == null) {
			return null;
		}
		final String word = text.strip().toLowerCase(Locale.ROOT);
		switch (word) {
			case "display":
				return FrameLimit.display();
			case "unlimited":
				return FrameLimit.unlimited();
			default:
				break;
		}
		try {
			final int fps = Integer.parseInt(word);
			return fps >= 1 && fps <= FrameLimit.MAX_FPS ? FrameLimit.fixed(fps) : null;
		} catch (final NumberFormatException ex) {
			return null;
		}
	}

	/**
	 * @return what the limit follows
	 */
	public Kind kind() {
		return this.kind;
	}

	/**
	 * @return the images a second of a fixed limit, 0 for the others
	 */
	public int fps() {
		return this.fps;
	}

	/**
	 * Whether the loop sleeps to a budget, now: the time it sleeps to is {@link #sleepNanos}.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when unknown
	 * @return true when the loop has a sleep limiter
	 */
	public boolean sleeps(final boolean vsync, final double displayHertz) {
		return sleepNanos(vsync, displayHertz) > 0L;
	}

	/**
	 * The frame time the loop sleeps to. Display: nothing with the vertical sync on and a refresh rate known (the present paces the loop;
	 * without a known rate there is no proof it does, and the loop keeps to {@value #FALLBACK_FPS}), the refresh period with it off.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when unknown
	 * @return nanoseconds, 0 for no sleep limiter
	 */
	public long sleepNanos(final boolean vsync, final double displayHertz) {
		return switch (this.kind) {
			case FIXED -> FrameLimit.NANOS_PER_SECOND / this.fps;
			case UNLIMITED -> 0L;
			case DISPLAY -> vsync && displayHertz > 1.0 ? 0L : FrameLimit.displayPeriod(displayHertz);
		};
	}

	/**
	 * The frame time the loop is judged against: the sleep when there is one, else the refresh period of the display (the rate the
	 * present holds), else 60 images a second. Never 0: also the length of the waits of a loop that draws nothing.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when unknown
	 * @return nanoseconds
	 */
	public long budgetNanos(final boolean vsync, final double displayHertz) {
		final long sleep = sleepNanos(vsync, displayHertz);
		return sleep > 0L ? sleep : FrameLimit.displayPeriod(displayHertz);
	}

	private static long displayPeriod(final double displayHertz) {
		return displayHertz > 1.0 ? Math.round(FrameLimit.NANOS_PER_SECOND / displayHertz) : FrameLimit.NANOS_PER_SECOND / FrameLimit.FALLBACK_FPS;
	}

	/**
	 * @return {@code display}, {@code unlimited} or the number: what {@link #parse} reads
	 */
	@Override
	public String toString() {
		return switch (this.kind) {
			case DISPLAY -> "display";
			case UNLIMITED -> "unlimited";
			case FIXED -> Integer.toString(this.fps);
		};
	}

	@Override
	public boolean equals(final Object other) {
		return other instanceof FrameLimit that && this.kind == that.kind && this.fps == that.fps;
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.kind, Integer.valueOf(this.fps));
	}
}
