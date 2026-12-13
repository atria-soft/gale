package org.atriasoft.gale.window.sdl;

import java.util.Arrays;
import java.util.Locale;

/**
 * The delay of the inputs inside gale (doc/SDL_S1.md section 5, S1.3): from the timestamp SDL gave an input event
 * ({@code SDL_GetTicksNS}, set when SDL queued it) to the end of the run of the actions that carried it to the application
 * ({@code onPointer}, {@code onKeyboard}). The window stamps each input event it reads and calls {@link #delivered} once the
 * actions have run; the delay is what the pacing, the wait for the next turn and the application's own handlers add; the
 * presentation of what the input changed comes after and is not in it. One thread (the loop's); the totals are kept whole, the
 * percentiles come from the last {@value #WINDOW} samples. A stamp later than the clock (the clock of X11's events is
 * adjusted to SDL's, it may be a little ahead) counts as 0.
 * <p>
 * A stamp off SDL's clock is not believed: SDL gives the raw motions of x11 the X server's time in milliseconds as nanoseconds of
 * its clock (doc/SDL_S1.md, S1.6 fact 8), which made the delay the age of SDL. An input whose stamp is more than
 * {@value #PLAUSIBLE_AHEAD_NS} ns ahead of its reading or more than {@value #PLAUSIBLE_AGE_NS} ns behind it is timed from its reading
 * (the clock read when the window took it from SDL's queue) and counted ({@link #restamped()}); the line says how many.
 */
final class InputLatency {
	/** How many samples the percentiles are read from. */
	static final int WINDOW = 4096;
	/** The most stamps waiting for the end of the actions (a turn that gets more drops the oldest ones, counted). */
	static final int PENDING_MAX = 8192;
	/** A stamp this far ahead of its reading is believed (X11's clock adjusted to SDL's may be a little ahead). */
	static final long PLAUSIBLE_AHEAD_NS = 5_000_000L;
	/** A stamp this far behind its reading is believed: an input does not wait a second in SDL's queue while the loop runs. */
	static final long PLAUSIBLE_AGE_NS = 1_000_000_000L;

	/**
	 * What was measured, in milliseconds.
	 * @param count the inputs measured since the start
	 * @param meanMs their mean
	 * @param p50Ms the median of the last samples
	 * @param p99Ms the 99th percentile of the last samples
	 * @param maxMs the worst of the whole run
	 * @param recentMaxMs the worst since the last report (one second in the DEBUG log), so that one old outlier does not stick
	 */
	record Summary(long count, double meanMs, double p50Ms, double p99Ms, double maxMs, double recentMaxMs) {
		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d inputs, mean %.2f ms, median %.2f ms, p99 %.2f ms, max %.2f ms since the last report (%.2f ms over the run)",
					this.count, this.meanMs, this.p50Ms, this.p99Ms, this.recentMaxMs, this.maxMs);
		}
	}

	private final long[] pending = new long[InputLatency.PENDING_MAX];
	private int pendingCount;
	private long dropped;
	private long restamped;
	private long restampedAtLastReport;
	private final long[] samples = new long[InputLatency.WINDOW];
	private int sampleCount;
	private long count;
	private long sumNs;
	private long maxNs;
	private long recentMaxNs;
	private long countAtLastReport;
	private long lastReportNs;

	/**
	 * An input event was read, its stamp believed.
	 * @param stampNs the timestamp of the event, nanoseconds of SDL's clock
	 */
	void stamped(final long stampNs) {
		this.stamped(stampNs, stampNs);
	}

	/**
	 * An input event was read: timed from its stamp when it is on SDL's clock, else from its reading.
	 * @param stampNs the timestamp SDL gave the event
	 * @param readNs SDL's clock when the window read it
	 */
	synchronized void stamped(final long stampNs, final long readNs) {
		final long age = readNs - stampNs;
		final long kept;
		if (age >= -InputLatency.PLAUSIBLE_AHEAD_NS && age <= InputLatency.PLAUSIBLE_AGE_NS) {
			kept = stampNs;
		} else {
			kept = readNs;
			this.restamped++;
		}
		this.pend(kept);
	}

	private void pend(final long stampNs) {
		if (this.pendingCount == this.pending.length) {
			System.arraycopy(this.pending, 1, this.pending, 0, this.pending.length - 1);
			this.pendingCount--;
			this.dropped++;
		}
		this.pending[this.pendingCount++] = stampNs;
	}

	/**
	 * Whether inputs wait for the end of the actions (so that the caller reads the clock only then).
	 * @return true when at least one stamp is pending
	 */
	synchronized boolean hasPending() {
		return this.pendingCount > 0;
	}

	/**
	 * The actions that carried the pending inputs have run.
	 * @param nowNs the clock of SDL
	 */
	synchronized void delivered(final long nowNs) {
		for (int i = 0; i < this.pendingCount; i++) {
			final long delay = Math.max(0L, nowNs - this.pending[i]);
			this.samples[(int) (this.count % InputLatency.WINDOW)] = delay;
			this.count++;
			this.sumNs += delay;
			this.maxNs = Math.max(this.maxNs, delay);
			this.recentMaxNs = Math.max(this.recentMaxNs, delay);
		}
		this.sampleCount = (int) Math.min(this.count, InputLatency.WINDOW);
		this.pendingCount = 0;
	}

	/**
	 * What was measured so far.
	 * @return the figures, all 0 before the first input
	 */
	synchronized Summary summary() {
		if (this.count == 0) {
			return new Summary(0, 0, 0, 0, 0, 0);
		}
		final long[] sorted = Arrays.copyOf(this.samples, this.sampleCount);
		Arrays.sort(sorted);
		return new Summary(this.count, InputLatency.ms(this.sumNs) / this.count, InputLatency.ms(sorted[(sorted.length - 1) / 2]),
				InputLatency.ms(sorted[(int) ((sorted.length * 99L + 99) / 100) - 1]), InputLatency.ms(this.maxNs), InputLatency.ms(this.recentMaxNs));
	}

	/**
	 * The inputs dropped because a turn waited with more than {@value #PENDING_MAX} of them (never in practice).
	 * @return how many
	 */
	synchronized long dropped() {
		return this.dropped;
	}

	/**
	 * The inputs whose stamp was off SDL's clock, timed from their reading.
	 * @return how many since the start
	 */
	synchronized long restamped() {
		return this.restamped;
	}

	/**
	 * A line for the DEBUG log, at most once a second, none when no input came since the last one. It gives the worst delay of the second
	 * that ended (SDL's timestamps of the raw motions under x11 may be seconds old: that outlier shows once, not until the end).
	 * @param nowNs the clock of SDL
	 * @return the line, null when it is not due
	 */
	synchronized String reportIfDue(final long nowNs) {
		if (this.count == this.countAtLastReport || nowNs - this.lastReportNs < 1_000_000_000L) {
			return null;
		}
		this.countAtLastReport = this.count;
		this.lastReportNs = nowNs;
		// the timestamps that were off SDL's clock since the last report (the cause is no guess of this line: the raw motions of x11 are the known one)
		final long recentRestamped = this.restamped - this.restampedAtLastReport;
		this.restampedAtLastReport = this.restamped;
		final String line = "Input latency, SDL's timestamp to the end of the actions it posted: " + summary()
				+ (recentRestamped == 0 ? "" : "; " + recentRestamped + " inputs since the last report had a timestamp off SDL's clock and were timed from their reading");
		this.recentMaxNs = 0;
		return line;
	}

	private static double ms(final long nanos) {
		return nanos / 1_000_000.0;
	}
}
