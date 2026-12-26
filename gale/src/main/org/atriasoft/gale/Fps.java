package org.atriasoft.gale;

import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * The statistics of one part of the loop: the times of its turns and the rate, printed about every ten seconds. Off by default
 * ({@link #enabled(String, boolean)}).
 */
public class Fps {
	/** The system property that turns the statistics on ({@code true}) or off ({@code false}), whatever the application asks. */
	public static final String PROPERTY = "gale.stats";
	private long startTime = 0;
	private long nbCallTime = 0;
	private long nbDisplayTime = 0;
	private float min = Float.MAX_VALUE;
	private float avg = 0;
	private float max = 0;
	private float minIdle = Float.MAX_VALUE;
	private float avgIdle = 0;
	private float maxIdle = 0;
	private long ticTime = 0;
	private boolean display = false;
	private boolean drawingDone = false;
	private String displayName = null;
	private final boolean displayFPS;
	private final LongSupplier clock;

	public Fps(final String displayName, final boolean displayFPS) {
		this(displayName, displayFPS, System::nanoTime);
	}

	/** With the clock of a test, in nanoseconds. */
	Fps(final String displayName, final boolean displayFPS, final LongSupplier clock) {
		this.displayName = displayName;
		this.displayFPS = displayFPS;
		this.clock = clock;
	}

	/**
	 * Whether the statistics are measured and printed.
	 * @param property the value of {@link #PROPERTY}, may be null
	 * @param asked what the application asks
	 * @return the property when it is {@code true} or {@code false}, else what the application asks
	 */
	public static boolean enabled(final String property, final boolean asked) {
		if (property != null) {
			final String value = property.strip().toLowerCase(Locale.ROOT);
			if (value.equals("true")) {
				return true;
			}
			if (value.equals("false")) {
				return false;
			}
		}
		return asked;
	}

	public void tic() {
		final long currentTime = this.clock.getAsLong();
		this.ticTime = currentTime;
		this.nbCallTime++;
		if (this.startTime == 0) {
			this.startTime = currentTime;
		}
		if ( (currentTime - this.startTime) > 10000000000L) {
			this.display = true;
		}
	}
	public void toc() {
		toc(false);
	}
	public void toc(final boolean displayTime) {
		final long currentTime = this.clock.getAsLong();
		final long processTimeLocal = (currentTime - this.ticTime);
		if (displayTime) {
			System.out.println(String.format(Locale.ROOT, "%s: processTime: %.3f ms", this.displayName, processTimeLocal * 1e-6));
		}
		if (this.drawingDone) {
			this.min = Math.min(this.min, processTimeLocal);
			this.max = Math.max(this.max, processTimeLocal);
			this.avg += processTimeLocal;
			this.drawingDone = false;
		} else {
			this.minIdle = Math.min(this.minIdle, processTimeLocal);
			this.maxIdle = Math.max(this.maxIdle, processTimeLocal);
			this.avgIdle += processTimeLocal;
		}
	}

	public void incrementCounter() {
		this.nbDisplayTime++;
		this.drawingDone = true;
	}

	public void draw() {
		if (this.display) {
			if (this.nbDisplayTime > 0) {
				printTimes("Active", this.min, this.avg / this.nbDisplayTime, this.max);
			}
			if (this.nbCallTime - this.nbDisplayTime > 0) {
				printTimes("idle  ", this.minIdle, this.avgIdle / (this.nbCallTime - this.nbDisplayTime), this.maxIdle);
			}
			if (this.displayFPS) {
				// Counted over the seconds since the first tic (about ten), told by the second.
				final double seconds = Math.max(1e-3, (this.clock.getAsLong() - this.startTime) * 1e-9);
				System.out.println(String.format(Locale.ROOT, "FPS : %.1f drawn / %.1f loops per second",
						this.nbDisplayTime / seconds, this.nbCallTime / seconds));
			}
			reset();
		}
	}

	/** Forget what was counted, so that statistics turned on again do not count the time they were off. */
	public void reset() {
		this.max = 0;
		this.min = Float.MAX_VALUE;
		this.avg = 0;
		this.maxIdle = 0;
		this.minIdle = Float.MAX_VALUE;
		this.avgIdle = 0;
		this.nbCallTime = 0;
		this.nbDisplayTime = 0;
		this.startTime = 0;
		this.display = false;
		this.drawingDone = false;
	}

	/** One line of times: the shortest, the mean and the longest, given in nanoseconds and printed in milliseconds. */
	private void printTimes(final String kind, final float minNs, final float averageNs, final float maxNs) {
		System.out.println(String.format(Locale.ROOT, "%s : %s : min %.3f ms / avg %.3f ms / max %.3f ms", this.displayName, kind, minNs * 1e-6, averageNs * 1e-6,
				maxNs * 1e-6));
	}
}
