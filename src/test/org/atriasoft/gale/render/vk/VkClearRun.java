package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.WindowTarget;

/**
 * Not a unit test: the application of lot R6.3 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9), run by
 * {@code Gale.run} with {@code -Dgale.backend=vulkan -Dgale.window=headless}. It clears the window of each frame of its own
 * colour (no draw before R6.5), captures the last one and stops: the capture is delivered before onDestroy at the latest
 * (GaleContext calls flushCaptures), where it is checked to the byte. Once {@code Gale.run} returned (the device and its
 * instance closed), the validation messages of the whole run are counted (none expected but the loader's notes on the
 * implicit layers the script turns off). Exit status 0 when all passed.
 */
public final class VkClearRun {
	private static final int WIDTH = 80;
	private static final int HEIGHT = 60;
	private static final int FRAMES = 4;
	private static final String LOADER_FILTER = "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'";

	private VkClearRun() {
	}

	/** The colour of frame i: bytes exact (k / 255). */
	private static Color colorOf(final int frame) {
		return new Color(frame * 40f / 255f, 255f / 255f - frame * 30f / 255f, 17f / 255f, 1f);
	}

	/** The application: it clears, captures the last frame, stops. */
	private static final class ClearApplication extends GaleApplication {
		private final List<String> problems = new ArrayList<>();
		private final AtomicReference<PixelData> captured = new AtomicReference<>();
		private final List<String> lifecycle = new ArrayList<>();
		private VkDebugMessenger messenger;
		private int drawn;

		ClearApplication() {
			setSize(new Vector2f(VkClearRun.WIDTH, VkClearRun.HEIGHT));
		}

		@Override
		public void onDraw(final GaleContext context) {
			try {
				final RenderDevice device = context.getRenderDevice();
				if (!(device instanceof final VkRenderDevice vulkan)) {
					throw new IllegalStateException("the device is " + device + ", not the Vulkan one");
				}
				this.messenger = vulkan.raw().instance().messenger();
				final Frame frame = context.getFrame();
				final WindowTarget window = frame.window();
				this.drawn++;
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear " + this.drawn, List.of(new ColorAttachment(window.color(),
						LoadOp.CLEAR, StoreOp.STORE, VkClearRun.colorOf(this.drawn), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f,
								null, null), null))) {
					// nothing drawn before R6.5
				}
				if (this.drawn == VkClearRun.FRAMES) {
					frame.captureWindow(pixels -> {
						this.lifecycle.add("captured");
						this.captured.set(pixels);
					});
				}
			} catch (final RuntimeException ex) {
				this.problems.add("frame " + this.drawn + ": " + ex);
				ex.printStackTrace(System.out);
				context.stop();
				return;
			}
			if (this.drawn >= VkClearRun.FRAMES) {
				context.stop();
			} else {
				markDrawingIsNeeded();
			}
		}

		@Override
		public void onDestroy(final GaleContext context) {
			this.lifecycle.add("onDestroy");
		}

		/** The verdict once the device is closed. */
		boolean verdict() {
			if (this.drawn != VkClearRun.FRAMES) {
				this.problems.add(this.drawn + " frames drawn, " + VkClearRun.FRAMES + " expected");
			}
			if (!this.lifecycle.equals(List.of("captured", "onDestroy"))) {
				this.problems.add("the capture is not delivered before onDestroy: " + this.lifecycle);
			}
			final PixelData pixels = this.captured.get();
			if (pixels != null) {
				if (pixels.width() != VkClearRun.WIDTH || pixels.height() != VkClearRun.HEIGHT || pixels.format() != TextureFormat.RGBA8) {
					this.problems.add("the capture is " + pixels.width() + "x" + pixels.height() + " " + pixels.format());
				} else {
					final Color color = VkClearRun.colorOf(VkClearRun.FRAMES);
					final byte[] expected = { (byte) Math.round(color.r() * 255f), (byte) Math.round(color.g() * 255f), (byte) Math.round(color.b() * 255f), (byte) 255 };
					int wrong = 0;
					for (int i = 0; i < pixels.data().length; i++) {
						if (pixels.data()[i] != expected[i % 4]) {
							wrong++;
						}
					}
					if (wrong > 0) {
						this.problems.add(wrong + " bytes of the capture differ from the clear colour of frame " + VkClearRun.FRAMES);
					} else {
						System.out.println("capture " + pixels.width() + "x" + pixels.height() + " RGBA8: every pixel " + (expected[0] & 0xFF) + ", " + (expected[1] & 0xFF)
								+ ", " + (expected[2] & 0xFF) + ", 255");
					}
				}
			}
			if (this.messenger != null) {
				final List<String> found = this.messenger.problems().stream().filter(problem -> !problem.contains(VkClearRun.LOADER_FILTER)).toList();
				if (!found.isEmpty()) {
					this.problems.add(found.size() + " validation messages: " + found);
				} else {
					System.out.println("0 validation message, from the instance to its destruction");
				}
			} else if (DebugSetting.enabled()) {
				this.problems.add("no messenger under -Dgale.debug=true");
			}
			for (final String problem : this.problems) {
				System.out.println("FAIL " + problem);
			}
			return this.problems.isEmpty();
		}
	}

	public static void main(final String[] args) {
		Gale.init();
		final ClearApplication application = new ClearApplication();
		final int status = Gale.run(application, args);
		final boolean passed = status == 0 && application.verdict();
		if (status != 0) {
			System.out.println("FAIL Gale.run ended with " + status);
		}
		System.out.println(passed ? "vk-clear-run: PASS" : "vk-clear-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
