package org.atriasoft.gale.window.sdl;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.GuiPoster;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.WindowTarget;

/**
 * Not a unit test: the loop of the SDL window as {@code Gale.run} drives it (lot S1.3, doc/SDL_S1.md section 2.6), in
 * tools/sdl-input-check.sh (SDL's {@code offscreen} driver, Vulkan on lavapipe, vsync off). Two phases:
 * <ol>
 * <li><b>pace</b>: the application asks a redraw each turn for {@value #PACE_MS} ms; the loop must keep to the frame budget, at most 60
 * images a second, and not much under it (a clear of 320x240 costs far less than 16 ms).</li>
 * <li><b>wake</b>: the application is idle (the loop waits for events, 10 ms at most) and a thread posts {@value #POSTS} actions to the
 * GUI queue at random intervals; the time from the post to the run of the action, on the loop's thread, is measured. Without the
 * wake-up an action waited for the end of the idle wait (up to 10 ms, 5 ms on average); with it the wait ends at once.</li>
 * </ol>
 * Prints {@code ok} / {@code FAIL} lines and the figures, exit status 0 when both phases passed.
 */
public final class SdlPaceRun {
	private static final int PACE_MS = 4000;
	private static final int POSTS = 300;
	private static final double MAX_FPS = 60.5;
	private static final double MIN_FPS = 45.0;
	private static final double MAX_MEDIAN_MS = 2.0;
	private static final double MAX_P95_MS = 8.0;
	/** The p95 is a bound only when asked ({@code strict}): under the x11 driver, on a shared and CPU-capped machine, a stall of 30 to 50 ms hits a few posts in bursts. */
	private static boolean strict = true;

	private SdlPaceRun() {
	}

	private static final class PaceApplication extends GaleApplication {
		private final List<String> problems = new ArrayList<>();
		private final double[] delaysMs = new double[SdlPaceRun.POSTS];
		private final AtomicBoolean posting = new AtomicBoolean();
		private long firstFrameNs;
		private long lastFrameNs;
		private int frames;
		private int served;
		private boolean paced;
		private double fps;

		PaceApplication() {
			setSize(new Vector2f(320, 240));
			setVsync(false);
		}

		@Override
		public void onCreate(final GaleContext context) {
			// a fixed limit: the default one follows the display, which an offscreen display does not say
			context.setTargetFps(60);
		}

		@Override
		public void onDraw(final GaleContext drawing) {
			try {
				final Frame frame = drawing.getFrame();
				final WindowTarget window = frame.window();
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
						StoreOp.STORE, new Color(0.2f, 0.4f, 0.6f, 1f), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
					// cleared only
				}
			} catch (final Throwable ex) {
				this.problems.add("frame " + this.frames + ": " + ex);
				ex.printStackTrace(System.out);
				drawing.stop();
				return;
			}
			if (this.paced) {
				return;
			}
			final long now = System.nanoTime();
			if (this.frames == 0) {
				this.firstFrameNs = now;
			}
			this.lastFrameNs = now;
			this.frames++;
			if ((now - this.firstFrameNs) / 1_000_000L < SdlPaceRun.PACE_MS) {
				markDrawingIsNeeded();
				return;
			}
			// the first phase is over: the loop goes idle (nothing asks a redraw), a thread posts the actions
			this.paced = true;
			this.fps = (this.frames - 1) * 1e9 / (this.lastFrameNs - this.firstFrameNs);
			System.out.println(String.format(Locale.ROOT, "     %d frames in %d ms: %.1f images a second", this.frames - 1, (this.lastFrameNs - this.firstFrameNs) / 1_000_000L, this.fps));
			if (this.fps > SdlPaceRun.MAX_FPS) {
				this.problems.add(String.format(Locale.ROOT, "the loop ran at %.1f images a second, over the 60 of its budget", this.fps));
			}
			if (this.fps < SdlPaceRun.MIN_FPS) {
				this.problems.add(String.format(Locale.ROOT, "the loop ran at %.1f images a second, under its 60", this.fps));
			}
			if (drawing instanceof final WindowContext windowContext && windowContext.getWindow() instanceof final SdlWindow sdlWindow) {
				final long period = sdlWindow.displayPeriodNanos();
				System.out.println(period > 0 ? String.format(Locale.ROOT, "     SDL says the display refreshes at %.2f Hz (the loop does not wait for its budget when it presents with the vsync at this rate or less)", 1e9 / period)
						: "     SDL does not say the refresh rate of the display (the loop then keeps to its own budget with the vsync on)");
			}
			System.out.println((this.fps <= SdlPaceRun.MAX_FPS && this.fps >= SdlPaceRun.MIN_FPS ? "ok   " : "FAIL ") + "the frames keep to the budget of 60 images a second, vsync off");
			startPosting(drawing);
		}

		private void startPosting(final GaleContext drawing) {
			if (!this.posting.compareAndSet(false, true)) {
				return;
			}
			final Thread poster = new Thread(() -> {
				final Random random = new Random(7);
				try {
					// the loop is idle by now; each post starts from a different phase of its idle wait
					for (int i = 0; i < SdlPaceRun.POSTS; i++) {
						Thread.sleep(8 + random.nextInt(9));
						final int index = i;
						final long posted = System.nanoTime();
						GuiPoster.post(drawing, () -> {
							this.delaysMs[index] = (System.nanoTime() - posted) / 1e6;
							this.served++;
						});
					}
					Thread.sleep(30);
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				GuiPoster.post(drawing, drawing::stop);
			}, "pace-poster");
			poster.setDaemon(true);
			poster.start();
		}

		boolean verdict() {
			if (this.served != SdlPaceRun.POSTS) {
				this.problems.add(this.served + " actions served out of " + SdlPaceRun.POSTS);
			} else {
				final double[] sorted = this.delaysMs.clone();
				Arrays.sort(sorted);
				final double median = sorted[sorted.length / 2];
				final double p95 = sorted[(int) (sorted.length * 0.95) - 1];
				final double max = sorted[sorted.length - 1];
				System.out.println(String.format(Locale.ROOT, "     %d actions posted from another thread to an idle loop: median %.2f ms, p95 %.2f ms, max %.2f ms", this.served, median, p95, max));
				final StringBuilder slow = new StringBuilder();
				for (int i = 0; i < this.delaysMs.length; i++) {
					if (this.delaysMs[i] > SdlPaceRun.MAX_P95_MS) {
						slow.append(' ').append(i).append(':').append(String.format(Locale.ROOT, "%.1f", this.delaysMs[i]));
					}
				}
				if (slow.length() > 0) {
					System.out.println("     over " + SdlPaceRun.MAX_P95_MS + " ms (index:ms):" + slow);
				}
				final boolean good = median <= SdlPaceRun.MAX_MEDIAN_MS && (!SdlPaceRun.strict || p95 <= SdlPaceRun.MAX_P95_MS);
				System.out.println((good ? "ok   " : "FAIL ") + String.format(Locale.ROOT, "an action posted from another thread is served at once (median under %.0f ms%s; the idle wait is 10)", SdlPaceRun.MAX_MEDIAN_MS,
						SdlPaceRun.strict ? String.format(Locale.ROOT, ", p95 under %.0f ms", SdlPaceRun.MAX_P95_MS) : ", the p95 is only shown"));
				if (!good) {
					this.problems.add("the wake-up is too slow");
				}
			}
			for (final String problem : this.problems) {
				System.out.println("FAIL " + problem);
			}
			return this.problems.isEmpty();
		}
	}

	/**
	 * @param args {@code relaxed} to only show the p95 of the wake-up (the x11 run)
	 */
	public static void main(final String[] args) {
		SdlPaceRun.strict = !(args.length > 0 && args[0].equals("relaxed"));
		Gale.init();
		final PaceApplication application = new PaceApplication();
		final int status = Gale.run(application, new String[0]);
		final boolean passed = status == 0 && application.verdict();
		if (status != 0) {
			System.out.println("FAIL Gale.run ended with " + status);
		}
		System.out.println(passed ? "sdl-pace-run: PASS" : "sdl-pace-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
