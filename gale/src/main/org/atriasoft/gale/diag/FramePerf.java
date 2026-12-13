package org.atriasoft.gale.diag;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Why it lags: the time of each frame of the render loop and where it went (doc/RUNTIME.md, "Diagnostics"). gale's context marks a
 * turn of its loop ({@link #turnBegin}), the update of the application ({@code onRegenerateDisplay}: the game and the layout) and the
 * draw (the frame of the device, {@code onDraw}, the submission); the backends report the time they block on the GPU or the
 * presentation ({@link #gpuWait}: the acquisition of a swapchain image, the wait of a frame's fence, the present, OpenGL's swap), the
 * shaders and pipelines they compile ({@link #compiled}) and the swapchains made again ({@link #swapchainRecreated}); the garbage
 * collector's pauses are read from its beans. A frame is closed at the next turn, so the swap after it counts.
 * <p>
 * The vertical sync changes what a wait means: with it on, the present waits for the next blank of the display, whatever the GPU does.
 * The context says it ({@link #setPacing}, with the refresh rate of the display when the window knows it) and the verdict then judges
 * by the CPU time of the frame (the update, the draw, the compilations) against its budget: over it the frames are CPU-bound, under it
 * the wait is the display's ({@link Verdict#DISPLAY}), and only frames that miss the blanks of a known display are GPU-bound.
 * <p>
 * A gap where the loop does not turn (a debugger stop, a suspended process, a load in an event handler) is no frame: a turn that drew
 * and spent more than {@value #PAUSE_SECONDS} s outside the update, the draw and the waits of the device is a pause, logged apart
 * ({@code Perf: pause}) and left out of the frames, the frame rate, the percentiles and the hitches. A long frame, one whose update or
 * draw took the time (a synchronous load inside the frame), stays a frame, and a hitch.
 * <p>
 * Every {@value #WINDOW_SECONDS} s with frames drawn, one {@code Perf:} line: the frame rate, the percentiles of the frame time, the
 * hitches, the split per frame and a verdict ({@link Verdict}); one {@code Hitch:} line for a frame over 100 ms (at most one a second,
 * {@value #MAX_HITCH_LINES} a window), naming its biggest part; a {@code Perf: session} line at the end. The lines are INFO while the
 * application says the activity matters ({@link #setActivity}, a match), DEBUG otherwise; {@code -Dgale.diag.perf=info|debug|off}
 * forces it. Render thread only (the calls of another thread are ignored), no allocation per frame (primitive arrays, sorted in place
 * every {@value #WINDOW_SECONDS} s).
 */
public final class FramePerf {
	/** {@code auto} (the default), {@code info}, {@code debug} or {@code off}. */
	public static final String PROPERTY = "gale.diag.perf";
	static final int WINDOW_SECONDS = 10;
	static final long WINDOW_NANOS = FramePerf.WINDOW_SECONDS * 1_000_000_000L;
	/** A frame longer than this gets its own {@code Hitch:} line. */
	static final long HITCH_LINE_NANOS = 100_000_000L;
	/** The threshold of a hitch: twice the frame budget, at least {@link #HITCH_FLOOR_NANOS}, at most this. */
	static final long HITCH_CAP_NANOS = 50_000_000L;
	/**
	 * A frame under this is never a hitch: on a display at 165 Hz a frame held two blanks (12.1 ms) is a missed blank, not a stall the
	 * player sees. 33.3 ms, two frames at 60 images a second, the threshold of the old 60 fps budget.
	 */
	static final long HITCH_FLOOR_NANOS = 33_333_333L;
	/** At most one {@code Hitch:} line in this time. */
	static final long HITCH_LINE_GAP_NANOS = 1_000_000_000L;
	static final int MAX_HITCH_LINES = 5;
	/** The time outside the frame (the loop, the events) over which a turn is a pause, not a frame. */
	static final int PAUSE_SECONDS = 2;
	static final long PAUSE_NANOS = FramePerf.PAUSE_SECONDS * 1_000_000_000L;
	/** The frames of a window whose times are sorted for the percentiles (the last ones when more were drawn). */
	static final int CAPACITY = 8192;
	private static final long DEFAULT_TARGET_NANOS = 16_666_667L;
	/** The buckets of the frame times of the whole session: 0.1 ms up to 100 ms, 1 ms up to 2 s, then one bucket. */
	private static final int FINE_BUCKETS = 1000;
	private static final int COARSE_BUCKETS = 1900;
	private static final int BUCKETS = FramePerf.FINE_BUCKETS + FramePerf.COARSE_BUCKETS + 1;
	private static final int NONE = 0;
	private static final int UPDATE = 1;
	private static final int DRAW = 2;

	/** How the lines are logged. */
	enum Mode {
		AUTO, INFO, DEBUG, OFF;

		static Mode of(final String property) {
			if (property == null || property.isBlank()) {
				return AUTO;
			}
			return switch (property.strip().toLowerCase(Locale.ROOT)) {
				case "info" -> INFO;
				case "debug" -> DEBUG;
				case "off", "false" -> OFF;
				default -> AUTO;
			};
		}
	}

	/** The frame limit follows the display ({@link #setPacing}). */
	public static final String LIMIT_DISPLAY = "display";
	/** The frame limit is off ({@link #setPacing}). */
	public static final String LIMIT_UNLIMITED = "unlimited";

	/** What a window of frames was bound by. */
	public enum Verdict {
		/** The frame time holds the target and the hitches are rare. */
		SMOOTH("smooth", "nothing"),
		/** The frames wait for the GPU or the presentation (acquire, fence, present, swap): the device is too slow for the frame. */
		GPU("GPU-bound", "GPU wait"),
		/** The vertical sync is on and the CPU holds the budget: the frames wait for the blank of the display, which sets the frame rate. */
		DISPLAY("display-paced", "display wait (vsync)"),
		/** The update of the application (the game, the layout of the widgets) takes the time. */
		GAME("CPU-bound game", "game"),
		/** Recording the draw (the passes, the commands, the uploads) takes the time. */
		DRAW("CPU-bound draw", "draw"),
		/** The pauses of the garbage collector take the time. */
		GC("GC", "GC"),
		/** Shaders or pipelines compiled while playing take the time. */
		COMPILE("shader compile", "shader compile"),
		/** The time goes outside the frame: the events, the wait of the loop. */
		LOOP("loop", "loop (events, waits)");

		private final String word;
		private final String part;

		Verdict(final String word, final String part) {
			this.word = word;
			this.part = part;
		}

		/**
		 * The word of the {@code Perf:} line.
		 * @return the word
		 */
		public String word() {
			return this.word;
		}

		/**
		 * The name of the part of a frame, for a {@code Hitch:} line.
		 * @return the name
		 */
		String part() {
			return this.part;
		}
	}

	/** Where the lines go. */
	@FunctionalInterface
	public interface Sink {
		/**
		 * @param info true for INFO, false for DEBUG
		 * @param line the line
		 */
		void log(boolean info, String line);
	}

	/** What the application is doing, as it said ({@link #setActivity}). */
	private record Activity(String name, boolean important) {}

	/**
	 * What paces the frames: the vertical sync, the refresh period of the display and the frame limit of the loop ({@link #setPacing}).
	 * @param vsync whether the present waits for the blank of the display
	 * @param displayNanos the refresh period of the display, 0 when unknown
	 * @param limit how the frame limit is said in the {@code Perf:} line: {@value #LIMIT_DISPLAY}, {@value #LIMIT_UNLIMITED}, or empty for a fixed one
	 */
	record Pacing(boolean vsync, long displayNanos, String limit) {
		/** No vertical sync: nothing but the GPU makes the frames wait. */
		static final Pacing FREE = new Pacing(false, 0L, "");

		/**
		 * The target of the {@code Perf:} line.
		 * @param target the frame budget of the loop
		 * @return {@code 60}, {@code 165 (display)} or {@code unlimited}
		 */
		String targetText(final long target) {
			if (LIMIT_UNLIMITED.equals(this.limit)) {
				return "unlimited";
			}
			return String.format(Locale.ROOT, LIMIT_DISPLAY.equals(this.limit) ? "%.0f (display)" : "%.0f", 1e9 / target);
		}

		/**
		 * The time a frame may take on the CPU before it is the CPU that holds the frame rate: the period of the display when it is
		 * known and slower than the target, else the target.
		 * @param target the frame budget of the loop
		 * @return nanoseconds
		 */
		long budget(final long target) {
			return Math.max(target, this.displayNanos);
		}

		/** @return the words of the {@code Perf:} line, empty without the vertical sync */
		String text() {
			if (!this.vsync) {
				return "";
			}
			return this.displayNanos > 0 ? String.format(Locale.ROOT, ", vsync on, display %.1f Hz", 1e9 / this.displayNanos) : ", vsync on, display unknown";
		}
	}

	/** The sums of a set of frames, nanoseconds. Mutable, reused: no allocation per frame. */
	static final class Sums {
		int frames;
		long total;
		long update;
		long draw;
		long gpu;
		long gc;
		long compile;

		void clear() {
			this.frames = 0;
			this.total = 0;
			this.update = 0;
			this.draw = 0;
			this.gpu = 0;
			this.gc = 0;
			this.compile = 0;
		}

		void add(final long total, final long update, final long draw, final long gpu, final long gc, final long compile) {
			this.frames++;
			this.total += total;
			this.update += update;
			this.draw += draw;
			this.gpu += gpu;
			this.gc += gc;
			this.compile += compile;
		}
	}

	private final LongSupplier clock;
	private final LongSupplier gcMillis;
	private final Sink sink;
	private final Mode mode;
	private volatile Activity activity = new Activity("app", false);
	private volatile Pacing pacing = Pacing.FREE;

	// the turn in progress (render thread)
	private Thread renderThread;
	private boolean open;
	private boolean drawn;
	private long turnStart;
	private long targetNanos = FramePerf.DEFAULT_TARGET_NANOS;
	private int phase = FramePerf.NONE;
	private long phaseStart;
	private long update;
	private long drawWall;
	private long gpu;
	private long gpuInUpdate;
	private long gpuInDraw;
	private long compile;
	private long compileInUpdate;
	private long compileInDraw;
	private int compiles;
	private int swapchains;
	private long lastGcMillis = -1;
	private long frameNumber;
	private Activity windowActivity;
	private Pacing windowPacing;
	/** The frame budget the window in progress runs under (0 before its first turn): another budget starts another window. */
	private long windowTarget;

	// the window of WINDOW_SECONDS
	private final long[] intervals = new long[FramePerf.CAPACITY];
	private final long[] sorted = new long[FramePerf.CAPACITY];
	private int count;
	private long windowStart = -1;
	private long windowMax;
	private int windowHitches;
	private int windowCompiles;
	private int windowSwapchains;
	private int hitchLines;
	private int hitchesNotLogged;
	private long lastHitchLine;
	private boolean hitchLogged;
	private final Sums window = new Sums();
	private final Sums windowHitchSums = new Sums();
	private final Sums frame = new Sums();

	// the session
	private final int[] histogram = new int[FramePerf.BUCKETS];
	private final Sums session = new Sums();
	private final Sums sessionHitchSums = new Sums();
	private final int[] verdicts = new int[Verdict.values().length];
	private long sessionStart = -1;
	private long sessionMax;
	private int sessionCompiles;
	private int sessionSwapchains;
	private int sessionPauses;
	private long sessionPauseNanos;
	private boolean ended;

	/**
	 * @param clock the clock, nanoseconds
	 * @param gcMillis the total pause time of the garbage collector so far, milliseconds
	 * @param sink where the lines go
	 * @param mode how they are logged
	 */
	FramePerf(final LongSupplier clock, final LongSupplier gcMillis, final Sink sink, final Mode mode) {
		this.clock = clock;
		this.gcMillis = gcMillis;
		this.sink = sink;
		this.mode = mode;
	}

	/**
	 * The monitor of this process: the real clock, the beans of the garbage collector, SLF4J, {@code -Dgale.diag.perf}.
	 * @return a new monitor
	 */
	static FramePerf create() {
		final Logger logger = LoggerFactory.getLogger(FramePerf.class);
		return new FramePerf(System::nanoTime, FramePerf.gcPauseMillisOrNone(), (info, line) -> {
			if (info) {
				logger.info(line);
			} else {
				logger.debug(line);
			}
		}, Mode.of(System.getProperty(FramePerf.PROPERTY)));
	}

	/** {@link #gcPauseMillis()}, or always 0 in a runtime without the module {@code java.management} (an application's jlink image). */
	private static LongSupplier gcPauseMillisOrNone() {
		try {
			return FramePerf.gcPauseMillis();
		} catch (final LinkageError e) {
			LoggerFactory.getLogger(FramePerf.class).debug("No java.management in this runtime: the Perf: lines count no GC pause");
			return () -> 0L;
		}
	}

	/**
	 * The pause time of the garbage collector, from the beans that count pauses: those named {@code Pauses} when there are
	 * (ZGC, Shenandoah), else all but the concurrent ones (G1's {@code Concurrent GC}, the {@code Cycles} of a concurrent collector).
	 * @return the total so far, milliseconds
	 */
	static LongSupplier gcPauseMillis() {
		final List<GarbageCollectorMXBean> all = ManagementFactory.getGarbageCollectorMXBeans();
		boolean named = false;
		for (final GarbageCollectorMXBean bean : all) {
			named |= bean.getName().contains("Pauses");
		}
		final List<GarbageCollectorMXBean> kept = new ArrayList<>();
		for (final GarbageCollectorMXBean bean : all) {
			final String name = bean.getName();
			if (named ? name.contains("Pauses") : !(name.contains("Cycles") || name.contains("Concurrent"))) {
				kept.add(bean);
			}
		}
		final GarbageCollectorMXBean[] beans = kept.toArray(new GarbageCollectorMXBean[0]);
		return () -> {
			long sum = 0;
			for (final GarbageCollectorMXBean bean : beans) {
				final long time = bean.getCollectionTime();
				if (time > 0) {
					sum += time;
				}
			}
			return sum;
		};
	}

	/**
	 * What the application is doing: its name goes in the {@code Perf:} lines, which are INFO while it is important (a match) and DEBUG
	 * otherwise (the menus). The window in progress ends at the change. Any thread.
	 * @param name a short word ({@code match}, {@code menu})
	 * @param important whether the frame rate matters now
	 */
	public void setActivity(final String name, final boolean important) {
		final Activity current = this.activity;
		if (!current.name().equals(name) || current.important() != important) {
			this.activity = new Activity(name, important);
		}
	}

	/**
	 * Whether the present waits for the blank of the display, and the refresh rate of that display: the verdict does not call the wait of
	 * the present a GPU wait while the vertical sync is on. The window in progress ends at a change. Any thread.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when it is not known
	 */
	public void setPacing(final boolean vsync, final double displayHertz) {
		setPacing(vsync, displayHertz, "");
	}

	/**
	 * {@link #setPacing(boolean, double)} with the frame limit of the loop, which the {@code Perf:} line says in its target.
	 * @param vsync whether the vertical sync is on
	 * @param displayHertz the refresh rate of the display, 0 or less when it is not known
	 * @param limit {@link #LIMIT_DISPLAY}, {@link #LIMIT_UNLIMITED}, or anything else (empty) for a fixed limit
	 */
	public void setPacing(final boolean vsync, final double displayHertz, final String limit) {
		final long period = displayHertz > 1.0 ? Math.round(1e9 / displayHertz) : 0L;
		final String said = FramePerf.LIMIT_DISPLAY.equals(limit) || FramePerf.LIMIT_UNLIMITED.equals(limit) ? limit : "";
		final Pacing current = this.pacing;
		if (current.vsync() != vsync || current.displayNanos() != period || !current.limit().equals(said)) {
			this.pacing = new Pacing(vsync, period, said);
		}
	}

	/**
	 * A turn of the render loop begins: the one before is closed (a frame when it drew). Render thread.
	 * @param target the time a frame should take, nanoseconds (the frame budget of the loop: the sleep of a limited loop, the refresh
	 *        period of the display when the loop is paced by the present)
	 */
	public void turnBegin(final long target) {
		if (this.mode == Mode.OFF) {
			return;
		}
		final long now = this.clock.getAsLong();
		final Thread current = Thread.currentThread();
		if (this.renderThread != current) {
			// the first turn, or a new loop on another thread (a window made again): nothing to close
			this.renderThread = current;
			this.open = false;
		}
		if (this.open) {
			this.commit(now);
		}
		this.targetNanos = target > 0 ? target : FramePerf.DEFAULT_TARGET_NANOS;
		this.open = true;
		this.drawn = false;
		this.turnStart = now;
		this.phase = FramePerf.NONE;
		this.update = 0;
		this.drawWall = 0;
		this.gpu = 0;
		this.gpuInUpdate = 0;
		this.gpuInDraw = 0;
		this.compile = 0;
		this.compileInUpdate = 0;
		this.compileInDraw = 0;
		this.compiles = 0;
		this.swapchains = 0;
	}

	/** The update of the application begins ({@code onRegenerateDisplay}). Render thread. */
	public void updateBegin() {
		if (this.onRenderThread()) {
			this.phaseStart = this.clock.getAsLong();
			this.phase = FramePerf.UPDATE;
		}
	}

	/** The update of the application ended. Render thread. */
	public void updateEnd() {
		if (this.onRenderThread() && this.phase == FramePerf.UPDATE) {
			this.update += this.clock.getAsLong() - this.phaseStart;
			this.phase = FramePerf.NONE;
		}
	}

	/** The draw begins (the frame of the device, before the uploads and {@code onDraw}). Render thread. */
	public void drawBegin() {
		if (this.onRenderThread()) {
			this.phaseStart = this.clock.getAsLong();
			this.phase = FramePerf.DRAW;
		}
	}

	/**
	 * The draw ended: the frame of the device is closed (submitted, presented under Vulkan). Render thread.
	 * @param drewFrame whether a frame was drawn (a turn that draws nothing is no frame)
	 */
	public void drawEnd(final boolean drewFrame) {
		if (this.onRenderThread() && this.phase == FramePerf.DRAW) {
			this.drawWall += this.clock.getAsLong() - this.phaseStart;
			this.phase = FramePerf.NONE;
			this.drawn |= drewFrame;
		}
	}

	/**
	 * Time blocked on the GPU or the presentation: the acquisition of a swapchain image, the wait of a frame's fence, the present,
	 * OpenGL's swap. Render thread (a wait of another thread is not the frame's).
	 * @param nanos the time
	 */
	public void gpuWait(final long nanos) {
		if (!this.onRenderThread()) {
			return;
		}
		this.gpu += nanos;
		if (this.phase == FramePerf.UPDATE) {
			this.gpuInUpdate += nanos;
		} else if (this.phase == FramePerf.DRAW) {
			this.gpuInDraw += nanos;
		}
	}

	/**
	 * A shader program or a pipeline was compiled. Render thread (the ones made before the loop starts are loading, not a frame).
	 * @param nanos the time it took
	 */
	public void compiled(final long nanos) {
		if (!this.onRenderThread()) {
			return;
		}
		this.compile += nanos;
		this.compiles++;
		if (this.phase == FramePerf.UPDATE) {
			this.compileInUpdate += nanos;
		} else if (this.phase == FramePerf.DRAW) {
			this.compileInDraw += nanos;
		}
	}

	/** The swapchain was made again (a resize, a lost surface, a change of the vertical sync). Render thread. */
	public void swapchainRecreated() {
		if (this.onRenderThread()) {
			this.swapchains++;
		}
	}

	/**
	 * The application ends: the last frame and the last window are closed, and the {@code Perf: session} line is logged (INFO).
	 * Once; the render thread, or any thread after the loop ended.
	 */
	public void sessionEnd() {
		if (this.mode == Mode.OFF || this.ended) {
			return;
		}
		this.ended = true;
		final long now = this.clock.getAsLong();
		if (this.open && Thread.currentThread() == this.renderThread) {
			this.commit(now);
		}
		this.open = false;
		this.endWindow(now);
		if (this.session.frames == 0) {
			return;
		}
		final long p50 = this.sessionPercentile(50);
		final long p95 = this.sessionPercentile(95);
		final long p99 = this.sessionPercentile(99);
		final double seconds = Math.max(1e-9, (now - this.sessionStart - this.sessionPauseNanos) / 1e9);
		final Verdict verdict = FramePerf.verdict(this.session, this.sessionHitchSums, this.targetNanos, p50, p95, this.pacing);
		final StringBuilder windows = new StringBuilder();
		for (final Verdict each : Verdict.values()) {
			if (this.verdicts[each.ordinal()] > 0) {
				windows.append(windows.isEmpty() ? "" : ", ").append(each.word()).append(' ').append(this.verdicts[each.ordinal()]);
			}
		}
		this.sink.log(true, String.format(Locale.ROOT,
				"Perf: session, %.1f s, %d frames, %.1f fps, frame p50 %.1f / p95 %.1f / p99 %.1f / max %.1f ms, %d hitches; per frame game %.2f, draw %.2f,"
						+ " GPU wait %.2f, GC %.2f, compile %.2f ms; %d shaders compiled, %d swapchain remakes; verdict %s; windows: %s%s",
				seconds, this.session.frames, this.session.frames / seconds, FramePerf.ms(p50), FramePerf.ms(p95), FramePerf.ms(p99), FramePerf.ms(this.sessionMax),
				this.sessionHitchSums.frames, FramePerf.perFrame(this.session.update, this.session.frames), FramePerf.perFrame(this.session.draw, this.session.frames),
				FramePerf.perFrame(this.session.gpu, this.session.frames), FramePerf.perFrame(this.session.gc, this.session.frames),
				FramePerf.perFrame(this.session.compile, this.session.frames), this.sessionCompiles, this.sessionSwapchains, verdict.word(),
				windows.isEmpty() ? "none" : windows, this.sessionPauses == 0 ? ""
						: String.format(Locale.ROOT, "; %d pause%s, %.1f s, left out", this.sessionPauses, this.sessionPauses == 1 ? "" : "s", this.sessionPauseNanos / 1e9)));
	}

	private boolean onRenderThread() {
		return this.mode != Mode.OFF && Thread.currentThread() == this.renderThread;
	}

	/** Close the turn in progress: a frame when it drew (a pause when the loop did not turn), and the window when it is due or the activity changed. */
	private void commit(final long now) {
		final long gcNow = this.gcMillis.getAsLong();
		final long gcNanos = this.lastGcMillis < 0 ? 0L : Math.max(0L, gcNow - this.lastGcMillis) * 1_000_000L;
		this.lastGcMillis = gcNow;
		if (this.windowActivity == null) {
			this.windowActivity = this.activity;
			this.windowPacing = this.pacing;
		}
		if (this.windowTarget == 0L) {
			this.windowTarget = this.targetNanos;
		}
		if (this.windowStart < 0) {
			this.windowStart = this.turnStart;
		}
		if (this.targetNanos != this.windowTarget) {
			// the budget of the frames changed (a fixed 60 to 120, a display of another rate): the frames of the turn belong to the next window
			this.endWindow(this.turnStart);
			this.windowTarget = this.targetNanos;
		}
		if (this.drawn) {
			final long span = now - this.turnStart;
			// what the frame itself did: the update, the draw, and the waits and compilations of the device after it (the swap)
			final long framed = this.update + this.drawWall + Math.max(0L, this.gpu - this.gpuInUpdate - this.gpuInDraw)
					+ Math.max(0L, this.compile - this.compileInUpdate - this.compileInDraw);
			if (span - framed > FramePerf.PAUSE_NANOS) {
				this.pause(span);
			} else {
				this.record(span, Math.max(0L, this.update - this.gpuInUpdate - this.compileInUpdate),
						Math.max(0L, this.drawWall - this.gpuInDraw - this.compileInDraw), gcNanos);
			}
		}
		// the turn ran under the activity and the pacing of the window: a new one starts a new window
		final Activity current = this.activity;
		final Pacing paced = this.pacing;
		if (current != this.windowActivity || paced != this.windowPacing) {
			this.endWindow(now);
			this.windowActivity = current;
			this.windowPacing = paced;
		} else if (now - this.windowStart >= FramePerf.WINDOW_NANOS) {
			this.endWindow(now);
		}
	}

	/**
	 * A turn that spent more than {@value #PAUSE_SECONDS} s outside the frame: the loop did not turn (a debugger stop, a suspended
	 * process, a synchronous load in an event handler). Not a frame: the window before it ends where the turn began, the next one
	 * starts after the pause, and the pause is logged apart and counted in the session.
	 * @param span the time of the turn
	 */
	private void pause(final long span) {
		this.endWindow(this.turnStart);
		this.windowStart = this.turnStart + span;
		this.sessionPauses++;
		this.sessionPauseNanos += span;
		this.sink.log(this.info(), String.format(Locale.ROOT,
				"Perf: pause of %.1f s, the loop did not turn (a debugger stop, a suspended process, a load in an event handler): left out of the frames, the frame rate and the hitches",
				span / 1e9));
	}

	private void record(final long interval, final long updateCpu, final long drawCpu, final long gcNanos) {
		this.frameNumber++;
		if (this.sessionStart < 0) {
			this.sessionStart = this.turnStart;
		}
		this.intervals[this.count % FramePerf.CAPACITY] = interval;
		this.count++;
		this.window.add(interval, updateCpu, drawCpu, this.gpu, gcNanos, this.compile);
		this.session.add(interval, updateCpu, drawCpu, this.gpu, gcNanos, this.compile);
		this.histogram[FramePerf.bucket(interval)]++;
		this.windowMax = Math.max(this.windowMax, interval);
		this.sessionMax = Math.max(this.sessionMax, interval);
		this.windowCompiles += this.compiles;
		this.windowSwapchains += this.swapchains;
		this.sessionCompiles += this.compiles;
		this.sessionSwapchains += this.swapchains;
		if (interval > FramePerf.hitchThreshold(this.targetNanos)) {
			this.windowHitches++;
			this.windowHitchSums.add(interval, updateCpu, drawCpu, this.gpu, gcNanos, this.compile);
			this.sessionHitchSums.add(interval, updateCpu, drawCpu, this.gpu, gcNanos, this.compile);
		}
		if (interval > FramePerf.HITCH_LINE_NANOS) {
			this.hitch(interval, updateCpu, drawCpu, gcNanos);
		}
	}

	/** The {@code Hitch:} line of a long frame, unless one was logged less than a second ago or the window had its share. */
	private void hitch(final long interval, final long updateCpu, final long drawCpu, final long gcNanos) {
		if (this.hitchLines >= FramePerf.MAX_HITCH_LINES || this.hitchLogged && this.turnStart - this.lastHitchLine < FramePerf.HITCH_LINE_GAP_NANOS) {
			this.hitchesNotLogged++;
			return;
		}
		this.frame.clear();
		this.frame.add(interval, updateCpu, drawCpu, this.gpu, gcNanos, this.compile);
		final Verdict biggest = FramePerf.dominant(this.frame, this.targetNanos, this.windowPacing == null ? this.pacing : this.windowPacing);
		this.hitchLines++;
		this.hitchLogged = true;
		this.lastHitchLine = this.turnStart;
		this.sink.log(this.info(), String.format(Locale.ROOT,
				"Hitch: frame %d took %.1f ms (target %.1f ms), mostly %s: game %.1f, draw %.1f, GPU wait %.1f, GC %.1f, compile %.1f ms (%d shaders),"
						+ " %d swapchain remakes",
				this.frameNumber, FramePerf.ms(interval), FramePerf.ms(this.targetNanos), biggest.part(), FramePerf.ms(updateCpu), FramePerf.ms(drawCpu),
				FramePerf.ms(this.gpu), FramePerf.ms(gcNanos), FramePerf.ms(this.compile), this.compiles, this.swapchains));
	}

	/** Log the window that ends (nothing when it drew no frame) and start the next one. */
	private void endWindow(final long now) {
		if (this.window.frames > 0) {
			final int n = Math.min(this.count, FramePerf.CAPACITY);
			System.arraycopy(this.intervals, 0, this.sorted, 0, n);
			Arrays.sort(this.sorted, 0, n);
			final long p50 = FramePerf.percentile(this.sorted, n, 50);
			final long p95 = FramePerf.percentile(this.sorted, n, 95);
			final long p99 = FramePerf.percentile(this.sorted, n, 99);
			final double seconds = Math.max(1e-9, (now - this.windowStart) / 1e9);
			final Pacing paced = this.windowPacing == null ? this.pacing : this.windowPacing;
			final long shownTarget = this.windowTarget > 0L ? this.windowTarget : this.targetNanos;
			final Verdict verdict = FramePerf.verdict(this.window, this.windowHitchSums, shownTarget, p50, p95, paced);
			this.verdicts[verdict.ordinal()]++;
			final Activity shown = this.windowActivity == null ? this.activity : this.windowActivity;
			final int frames = this.window.frames;
			this.sink.log(this.info(), String.format(Locale.ROOT,
					"Perf: %s, %.1f s, %d frames, %.1f fps (target %s%s), frame p50 %.1f / p95 %.1f / p99 %.1f / max %.1f ms, %d hitches over %.1f ms;"
							+ " per frame game %.2f, draw %.2f, GPU wait %.2f, GC %.2f, compile %.2f ms; %d shaders compiled, %d swapchain remakes; verdict %s%s",
					shown.name(), seconds, frames, frames / seconds, paced.targetText(shownTarget), paced.text(), FramePerf.ms(p50), FramePerf.ms(p95), FramePerf.ms(p99),
					FramePerf.ms(this.windowMax), this.windowHitches, FramePerf.ms(FramePerf.hitchThreshold(shownTarget)),
					FramePerf.perFrame(this.window.update, frames), FramePerf.perFrame(this.window.draw, frames), FramePerf.perFrame(this.window.gpu, frames),
					FramePerf.perFrame(this.window.gc, frames), FramePerf.perFrame(this.window.compile, frames), this.windowCompiles, this.windowSwapchains,
					verdict.word(), this.hitchesNotLogged > 0 ? "; " + this.hitchesNotLogged + " long frames without their Hitch line" : ""));
		}
		this.window.clear();
		this.windowHitchSums.clear();
		this.count = 0;
		this.windowStart = now;
		this.windowMax = 0;
		this.windowHitches = 0;
		this.windowCompiles = 0;
		this.windowSwapchains = 0;
		this.hitchLines = 0;
		this.hitchesNotLogged = 0;
	}

	private boolean info() {
		return switch (this.mode) {
			case INFO -> true;
			case DEBUG, OFF -> false;
			case AUTO -> (this.windowActivity == null ? this.activity : this.windowActivity).important();
		};
	}

	/**
	 * The verdict of a set of frames: smooth when the median holds the target (15 % of slack), the 95th percentile is under 1.5 times
	 * it and at most 1 % of the frames are hitches; else the part that took the most time: over all the frames when the frame time is
	 * slow, over the hitches only when they alone spoil it.
	 * @param all the sums of every frame
	 * @param hitches the sums of the hitches
	 * @param target the frame budget, nanoseconds
	 * @param p50 the median frame time
	 * @param p95 the 95th percentile
	 * @param pacing the vertical sync and the display
	 * @return the verdict
	 */
	static Verdict verdict(final Sums all, final Sums hitches, final long target, final long p50, final long p95, final Pacing pacing) {
		final boolean slow = p50 > target + target * 15 / 100 || p95 > target + target / 2;
		final boolean hitchy = hitches.frames * 100L > all.frames;
		if (all.frames == 0 || !slow && !hitchy) {
			return Verdict.SMOOTH;
		}
		return FramePerf.dominant(slow ? all : hitches, target, pacing);
	}

	/**
	 * The part that took the most time in a set of frames: the GC when its pauses are at least half the time over the budget (they
	 * stop whatever runs, so they are also inside the other parts); else the largest of the update, the draw, the GPU wait, the
	 * compilation and what is left (the loop: events, waits).
	 * <p>
	 * With the vertical sync on, the wait of the present is the display's, whatever the GPU does, so it is not a GPU wait by itself:
	 * when the CPU time of the frames (update, draw, compilation) is over their budget, the CPU is the cause, unless a frame waits more
	 * than one period for the blank, which only the GPU explains (the part of the wait beyond a period then counts as a GPU wait);
	 * under the budget the wait is {@link Verdict#DISPLAY}, or {@link Verdict#GPU} when the frames take more than one period of the display
	 * (the blanks are missed: the GPU does not finish in time), the display unknown more than a hitch.
	 * @param sums the frames
	 * @param target the frame budget
	 * @param pacing the vertical sync and the display
	 * @return the part
	 */
	static Verdict dominant(final Sums sums, final long target, final Pacing pacing) {
		final long excess = Math.max(1L, sums.total - sums.frames * target);
		if (sums.gc > 0 && sums.gc * 2 >= excess) {
			return Verdict.GC;
		}
		final long loop = sums.total - sums.update - sums.draw - sums.gpu - sums.compile;
		Verdict best = Verdict.GAME;
		long most = sums.update;
		if (sums.draw > most) {
			best = Verdict.DRAW;
			most = sums.draw;
		}
		if (sums.compile > most) {
			best = Verdict.COMPILE;
			most = sums.compile;
		}
		if (!pacing.vsync()) {
			if (sums.gpu > most) {
				best = Verdict.GPU;
				most = sums.gpu;
			}
		} else if (sums.update + sums.draw + sums.compile > sums.frames * pacing.budget(target)) {
			// the CPU alone is over the budget: the wait is the display's up to one period of each frame, only what is beyond is the GPU's
			final long beyond = Math.max(0L, sums.gpu - sums.frames * pacing.budget(target));
			if (beyond > most) {
				best = Verdict.GPU;
				most = beyond;
			}
		} else if (sums.gpu > most) {
			best = FramePerf.waitVerdict(sums, target, pacing);
			most = sums.gpu;
		}
		if (loop > most) {
			best = Verdict.LOOP;
		}
		return best;
	}

	/**
	 * What a wait of the present is while the vertical sync is on and the CPU holds the budget: the display's, unless the frames miss
	 * its blanks.
	 * @param sums the frames
	 * @param target the frame budget
	 * @param pacing the vertical sync and the display
	 * @return {@link Verdict#DISPLAY} or {@link Verdict#GPU}
	 */
	private static Verdict waitVerdict(final Sums sums, final long target, final Pacing pacing) {
		final long mean = sums.frames == 0 ? 0L : sums.total / sums.frames;
		final long period = pacing.displayNanos();
		final long limit = period > 0 ? period + period * 15 / 100 : FramePerf.hitchThreshold(target);
		return mean > limit ? Verdict.GPU : Verdict.DISPLAY;
	}

	/**
	 * The threshold of a hitch: twice the frame budget, at least {@value #HITCH_FLOOR_NANOS} ns (a frame held two blanks of a fast display
	 * is no hitch), at most {@value #HITCH_CAP_NANOS} ns.
	 * @param target the frame budget
	 * @return nanoseconds
	 */
	static long hitchThreshold(final long target) {
		return Math.min(Math.max(2 * target, FramePerf.HITCH_FLOOR_NANOS), FramePerf.HITCH_CAP_NANOS);
	}

	/**
	 * A percentile of sorted values (nearest rank).
	 * @param sorted the values, sorted
	 * @param n how many
	 * @param percent the percentile
	 * @return the value
	 */
	static long percentile(final long[] sorted, final int n, final int percent) {
		final int rank = (int) Math.max(1, Math.min(n, (n * (long) percent + 99) / 100));
		return sorted[rank - 1];
	}

	/**
	 * The bucket of the session histogram of a frame time.
	 * @param nanos the frame time
	 * @return the bucket
	 */
	static int bucket(final long nanos) {
		final long micros = Math.max(0L, nanos / 1000L);
		if (micros < 100_000L) {
			return (int) (micros / 100L);
		}
		if (micros < 2_000_000L) {
			return FramePerf.FINE_BUCKETS + (int) ((micros - 100_000L) / 1000L);
		}
		return FramePerf.BUCKETS - 1;
	}

	/**
	 * The upper bound of a bucket.
	 * @param bucket the bucket
	 * @return nanoseconds, the longest frame for the last bucket
	 */
	private long bucketTop(final int bucket) {
		if (bucket < FramePerf.FINE_BUCKETS) {
			return (bucket + 1) * 100_000L;
		}
		if (bucket < FramePerf.BUCKETS - 1) {
			return 100_000_000L + (bucket - FramePerf.FINE_BUCKETS + 1) * 1_000_000L;
		}
		return this.sessionMax;
	}

	private long sessionPercentile(final int percent) {
		final long rank = Math.max(1L, (this.session.frames * (long) percent + 99) / 100);
		long seen = 0;
		for (int bucket = 0; bucket < FramePerf.BUCKETS; bucket++) {
			seen += this.histogram[bucket];
			if (seen >= rank) {
				return Math.min(this.bucketTop(bucket), this.sessionMax);
			}
		}
		return this.sessionMax;
	}

	private static double ms(final long nanos) {
		return nanos / 1e6;
	}

	private static double perFrame(final long nanos, final int frames) {
		return frames == 0 ? 0.0 : nanos / 1e6 / frames;
	}
}
