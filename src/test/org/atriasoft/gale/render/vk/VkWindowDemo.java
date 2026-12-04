package org.atriasoft.gale.render.vk;

import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.WindowTarget;

/**
 * Not a unit test: the manual check of lot R6.7 on a real screen (doc/RUNTIME.md, "The SDL3 window"), never run by the tools.
 * A window whose colour drifts, a square that crosses it from left to right (its bottom edge on the bottom of the window: the
 * orientation), the vertical sync turned on and off every 5 seconds with the frames per second of each period printed (with
 * vsync about the refresh rate of the screen, without it far more, without tearing in MAILBOX). Resize it, minimise it, restore
 * it: it keeps drawing; close it to end. A first argument gives a duration in seconds after which it ends by itself.
 */
public final class VkWindowDemo {
	private static final long PERIOD_NANOS = 5_000_000_000L;

	private VkWindowDemo() {
	}

	/** The application: it draws every frame. */
	private static final class DemoApplication extends GaleApplication {
		private final long endNanos;
		private final long start = System.nanoTime();
		private long periodStart = this.start;
		private int periodFrames;
		private boolean vsync;

		DemoApplication(final long seconds) {
			this.endNanos = seconds > 0 ? this.start + seconds * 1_000_000_000L : Long.MAX_VALUE;
			setSize(new Vector2f(640, 480));
		}

		@Override
		public void onCreate(final GaleContext context) {
			setTitle("gale - Vulkan in the SDL3 window (lot R6.7)");
		}

		@Override
		public void onDraw(final GaleContext context) {
			final long now = System.nanoTime();
			final double seconds = (now - this.start) / 1e9;
			final Frame frame = context.getFrame();
			final WindowTarget window = frame.window();
			final float drift = (float) (0.5 + 0.5 * Math.sin(seconds * 0.7));
			try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("background", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
					StoreOp.STORE, new Color(0.1f + 0.3f * drift, 0.2f, 0.5f - 0.3f * drift, 1f), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR,
							StoreOp.DONT_CARE, 1f, null, null), null))) {
				// cleared only
			}
			final int side = Math.max(1, Math.min(window.width(), window.height()) / 4);
			final int travel = Math.max(1, window.width() - side);
			final int x = (int) (seconds * 200 % (2 * travel));
			final PixelRect square = new PixelRect(x < travel ? x : 2 * travel - x, 0, side, side);
			try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("square", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
					StoreOp.STORE, new Color(1f, 0.85f, 0.2f, 1f), null)), new DepthAttachment(window.depth(), LoadOp.LOAD, StoreOp.DONT_CARE, 1f, null, null),
					square))) {
				// the square, its bottom on the bottom of the window
			}
			this.periodFrames++;
			if (now - this.periodStart >= VkWindowDemo.PERIOD_NANOS) {
				System.out.printf("vsync %s: %.0f frames per second (%dx%d)%n", this.vsync ? "on " : "off", this.periodFrames * 1e9 / (now - this.periodStart),
						window.width(), window.height());
				this.vsync = !this.vsync;
				setVsync(this.vsync);
				this.periodStart = now;
				this.periodFrames = 0;
			}
			if (now >= this.endNanos) {
				context.stop();
			} else {
				markDrawingIsNeeded();
			}
		}

		@Override
		public void onKillDemand(final GaleContext context) {
			context.stop();
		}
	}

	/**
	 * @param args an optional duration in seconds
	 */
	public static void main(final String[] args) {
		final long seconds = args.length > 0 ? Long.parseLong(args[0]) : 0;
		Gale.init();
		final int status = Gale.run(new DemoApplication(seconds), new String[0]);
		System.out.println("ended with " + status);
		System.out.flush();
		Runtime.getRuntime().halt(status);
	}
}
