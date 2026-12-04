package org.atriasoft.gale.render.vk;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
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
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * Not a unit test: the swapchain of lot R6.7 in tools/vk-swapchain-check.sh (RENDER_VULKAN.md sections 5 and 9), run by
 * {@code Gale.run} under {@code -Dgale.backend=vulkan}: in the sdl window (its default window; the script sets SDL's
 * {@code offscreen} video driver, whose surface is a VK_EXT_headless_surface) or, for the comparison, in the headless one
 * ({@code -Dgale.window=headless}, no swapchain). The same script of 300 frames in both: each frame clears the window of its
 * own colour and its bottom-left quarter of another, the window is resized three times (frames 40, 120, 200), minimised then
 * restored (frames 70 to 100: SDL's offscreen driver cannot minimise, so the events SDL would send are pushed; nothing is
 * presented in between), the vertical sync is turned on once while it runs (frame 160: MAILBOX becomes FIFO, the swapchain
 * made again), the last frame is captured into the file named by the first argument. In the sdl window the counts of the
 * swapchain are checked: every frame presented but the minimised ones, made again at least four times, FIFO at the end. Then,
 * once {@code Gale.run} returned, the validation messages of the whole run are counted (none expected but the loader's notes
 * on the implicit layers the script turns off). Exit status 0 when all passed.
 */
public final class VkSwapchainRun {
	private static final int FRAMES = 300;
	private static final int MINIMISE_AT = 70;
	private static final int RESTORE_AT = 100;
	private static final int VSYNC_AT = 160;
	private static final int[][] RESIZES = { { 40, 96, 64 }, { 120, 120, 90 }, { 200, 72, 56 } };
	private static final String LOADER_FILTER = "forced disabled because name matches filter of env var 'VK_LOADER_LAYERS_DISABLE'";
	private static final int SDL_EVENT_WINDOW_MINIMIZED = 0x209;
	private static final int SDL_EVENT_WINDOW_RESTORED = 0x20b;

	private VkSwapchainRun() {
	}

	/** The colour of frame i: bytes exact (k / 255). */
	private static Color colorOf(final int frame, final int shift) {
		return new Color((frame * 7 + shift) % 256 / 255f, (255 - frame % 200) / 255f, shift / 255f, 1f);
	}

	/** The events SDL would send to the window, pushed into its queue (SDL_PushEvent). */
	private static final class SdlEvents {
		private final MethodHandle getWindows;
		private final MethodHandle getWindowId;
		private final MethodHandle pushEvent;
		private final MethodHandle free;

		SdlEvents() {
			final SymbolLookup sdl = SymbolLookup.libraryLookup("libSDL3.so.0", Arena.global());
			final Linker linker = Linker.nativeLinker();
			this.getWindows = linker.downcallHandle(sdl.find("SDL_GetWindows").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			this.getWindowId = linker.downcallHandle(sdl.find("SDL_GetWindowID").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
			this.pushEvent = linker.downcallHandle(sdl.find("SDL_PushEvent").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN, ValueLayout.ADDRESS));
			this.free = linker.downcallHandle(sdl.find("SDL_free").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
		}

		void push(final int type) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
				final MemorySegment windows = (MemorySegment) this.getWindows.invokeExact(count);
				if (windows.address() == 0 || count.get(ValueLayout.JAVA_INT, 0) != 1) {
					throw new IllegalStateException("SDL has " + count.get(ValueLayout.JAVA_INT, 0) + " windows, 1 expected");
				}
				final MemorySegment window = windows.reinterpret(ValueLayout.ADDRESS.byteSize()).get(ValueLayout.ADDRESS, 0);
				final int id = (int) this.getWindowId.invokeExact(window);
				this.free.invokeExact(windows);
				final MemorySegment event = call.allocate(128, 8);
				event.set(ValueLayout.JAVA_INT, 0, type);
				event.set(ValueLayout.JAVA_INT, 16, id);
				if (!(boolean) this.pushEvent.invokeExact(event)) {
					throw new IllegalStateException("SDL_PushEvent failed");
				}
			}
		}
	}

	/** The application: the script of the frames, the capture of the last one. */
	private static final class SwapchainApplication extends GaleApplication {
		private final boolean presenting;
		private final List<String> problems = new ArrayList<>();
		private final AtomicReference<PixelData> captured = new AtomicReference<>();
		private VkDebugMessenger messenger;
		private VkSwapchain swapchain;
		private SdlEvents events;
		private int modeBeforeVsync = -1;
		private int drawn;

		SwapchainApplication(final boolean presenting) {
			this.presenting = presenting;
			setSize(new Vector2f(80, 60));
		}

		@Override
		public void onDraw(final GaleContext context) {
			try {
				final RenderDevice device = context.getRenderDevice();
				if (!(device instanceof final VkRenderDevice vulkan)) {
					throw new IllegalStateException("the device is " + device + ", not the Vulkan one");
				}
				this.messenger = vulkan.raw().instance().messenger();
				this.swapchain = vulkan.swapchain();
				if (this.presenting != (this.swapchain != null)) {
					throw new IllegalStateException(this.presenting ? "the device presents to no surface" : "the device presents off screen");
				}
				this.drawn++;
				this.script(context);
				final Frame frame = context.getFrame();
				final WindowTarget window = frame.window();
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear " + this.drawn, List.of(new ColorAttachment(window.color(),
						LoadOp.CLEAR, StoreOp.STORE, VkSwapchainRun.colorOf(this.drawn, 17), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE,
								1f, null, null), null))) {
					// cleared only
				}
				final PixelRect quarter = new PixelRect(0, 0, window.width() / 2, window.height() / 2);
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("corner " + this.drawn, List.of(new ColorAttachment(window.color(),
						LoadOp.CLEAR, StoreOp.STORE, VkSwapchainRun.colorOf(this.drawn, 200), null)), new DepthAttachment(window.depth(), LoadOp.LOAD, StoreOp.DONT_CARE,
								1f, null, null), quarter))) {
					// the bottom-left quarter: the capture and the presentation keep the window's orientation
				}
				if (this.drawn == VkSwapchainRun.FRAMES) {
					frame.captureWindow(this.captured::set);
				}
			} catch (final Throwable ex) {
				this.problems.add("frame " + this.drawn + ": " + ex);
				ex.printStackTrace(System.out);
				context.stop();
				return;
			}
			if (this.drawn >= VkSwapchainRun.FRAMES) {
				context.stop();
			} else {
				markDrawingIsNeeded();
			}
		}

		/** What happens to the window before frame {@code drawn} is recorded. */
		private void script(final GaleContext context) throws Throwable {
			for (final int[] resize : VkSwapchainRun.RESIZES) {
				if (this.drawn == resize[0]) {
					System.out.println("frame " + this.drawn + ": resize to " + resize[1] + "x" + resize[2]);
					setSize(new Vector2f(resize[1], resize[2]));
				}
			}
			if (this.drawn == VkSwapchainRun.VSYNC_AT) {
				System.out.println("frame " + this.drawn + ": vsync on");
				if (this.swapchain != null) {
					this.modeBeforeVsync = this.swapchain.presentMode();
				}
				setVsync(true);
			}
			if (!this.presenting) {
				return;
			}
			if (this.drawn == VkSwapchainRun.MINIMISE_AT || this.drawn == VkSwapchainRun.RESTORE_AT) {
				if (this.events == null) {
					this.events = new SdlEvents();
				}
				final boolean minimise = this.drawn == VkSwapchainRun.MINIMISE_AT;
				System.out.println("frame " + this.drawn + ": " + (minimise ? "minimised" : "restored") + " (event pushed, the offscreen driver cannot minimise)");
				this.events.push(minimise ? VkSwapchainRun.SDL_EVENT_WINDOW_MINIMIZED : VkSwapchainRun.SDL_EVENT_WINDOW_RESTORED);
			}
		}

		/** The verdict once the device is closed. */
		boolean verdict(final Path out) {
			if (this.drawn != VkSwapchainRun.FRAMES) {
				this.problems.add(this.drawn + " frames drawn, " + VkSwapchainRun.FRAMES + " expected");
			}
			final PixelData pixels = this.captured.get();
			final int[] last = VkSwapchainRun.RESIZES[VkSwapchainRun.RESIZES.length - 1];
			if (pixels == null) {
				this.problems.add("no capture");
			} else if (pixels.width() != last[1] || pixels.height() != last[2]) {
				this.problems.add("the capture is " + pixels.width() + "x" + pixels.height() + ", " + last[1] + "x" + last[2] + " expected");
			} else {
				try {
					Files.write(out, pixels.data());
					System.out.println("capture " + pixels.width() + "x" + pixels.height() + " written to " + out);
				} catch (final IOException e) {
					this.problems.add("the capture cannot be written: " + e);
				}
			}
			if (this.presenting && this.swapchain != null) {
				final int presented = this.swapchain.presented();
				final int skipped = this.swapchain.skipped();
				final int minimised = VkSwapchainRun.RESTORE_AT - VkSwapchainRun.MINIMISE_AT;
				System.out.println("swapchain: " + presented + " frames presented, " + skipped + " not presented, made again " + this.swapchain.remakes() + " times, "
						+ SwapchainRules.modeName(this.modeBeforeVsync) + " then " + SwapchainRules.modeName(this.swapchain.presentMode()));
				if (presented + skipped != VkSwapchainRun.FRAMES) {
					this.problems.add(presented + " presented + " + skipped + " not presented != " + VkSwapchainRun.FRAMES + " frames");
				}
				// the event pushed is read by the loop before the next frame, the restore likewise
				if (skipped < minimised - 2 || skipped > minimised + 2) {
					this.problems.add(skipped + " frames not presented, about " + minimised + " expected (the minimised ones)");
				}
				if (this.swapchain.remakes() < 4) {
					this.problems.add("the swapchain was made again " + this.swapchain.remakes() + " times, at least 4 expected (3 resizes, the vsync)");
				}
				if (this.modeBeforeVsync != Vk.VK_PRESENT_MODE_MAILBOX_KHR || this.swapchain.presentMode() != Vk.VK_PRESENT_MODE_FIFO_KHR) {
					this.problems.add("present modes " + SwapchainRules.modeName(this.modeBeforeVsync) + " then " + SwapchainRules.modeName(this.swapchain.presentMode())
							+ ", MAILBOX then FIFO expected");
				}
			}
			if (this.messenger != null) {
				final List<String> found = this.messenger.problems().stream().filter(problem -> !problem.contains(VkSwapchainRun.LOADER_FILTER)).toList();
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

	/**
	 * @param args the file of the capture, then {@code present} (the sdl window) or {@code offscreen} (the headless one)
	 */
	public static void main(final String[] args) {
		if (args.length != 2 || !(args[1].equals("present") || args[1].equals("offscreen"))) {
			System.out.println("usage: VkSwapchainRun CAPTURE_FILE present|offscreen");
			Runtime.getRuntime().halt(2);
		}
		Gale.init();
		final SwapchainApplication application = new SwapchainApplication(args[1].equals("present"));
		final int status = Gale.run(application, new String[0]);
		final boolean passed = status == 0 && application.verdict(Path.of(args[0]));
		if (status != 0) {
			System.out.println("FAIL Gale.run ended with " + status);
		}
		System.out.println(passed ? "vk-swapchain-run: PASS" : "vk-swapchain-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
