package org.atriasoft.gale.window.sdl;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.ClipBoard;
import org.atriasoft.gale.context.ClipboardList;
import org.atriasoft.gale.context.ColorPickResult;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.DragStatus;
import org.atriasoft.gale.context.DropData;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.MonitorInfo;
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
 * Not a unit test: what the SDL window gives besides the inputs (lot S5.1, doc/SDL_S5.md section 2) as {@code Gale.run} gives it to an
 * application: the cursor shapes, the drops of other programs, the eyedropper, the monitors and the centring, the screensaver, the
 * clipboard. In tools/sdl-input-check.sh ({@code offscreen}: SDL's events pushed, no X) and tools/sdl-x11-input-check.sh ({@code x11}:
 * the Xvfb of the script). One step per frame: the action runs on the loop's thread, the check on the next frame (the events it
 * made have been served since). Prints {@code ok} / {@code skip} / {@code FAIL} lines; exit status 0 when no step failed.
 */
public final class SdlParityRun {
	private static final int WIDTH = 320;
	private static final int HEIGHT = 240;

	private SdlParityRun() {
	}

	/** What the run asks of SDL itself, for the answers the window does not give: SDL's own state. */
	static final class Probe {
		private final MethodHandle getCursor;
		private final MethodHandle cursorVisible;
		private final MethodHandle getDefaultCursor;
		private final MethodHandle pushEvent;
		private final MethodHandle strdup;

		Probe() {
			final SymbolLookup lib = SymbolLookup.libraryLookup("libSDL3.so.0", Arena.global());
			final Linker linker = Linker.nativeLinker();
			this.getCursor = linker.downcallHandle(lib.find("SDL_GetCursor").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
			this.getDefaultCursor = linker.downcallHandle(lib.find("SDL_GetDefaultCursor").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
			this.cursorVisible = linker.downcallHandle(lib.find("SDL_CursorVisible").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN));
			this.pushEvent = linker.downcallHandle(lib.find("SDL_PushEvent").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN, ValueLayout.ADDRESS));
			this.strdup = linker.downcallHandle(lib.find("SDL_strdup").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
		}

		/**
		 * Push an event of a drop into the queue of SDL as its drivers do: the window, the position of the pointer and, for a file or a
		 * line of text, the data (a copy made by SDL, which frees it at the next poll).
		 */
		void drop(final int type, final int windowId, final float x, final float y, final String data) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = call.allocate(Sdl.EVENT_SIZE, 8);
				event.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, type);
				event.set(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID, windowId);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.DROP_X, x);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.DROP_Y, y);
				if (data != null) {
					event.set(ValueLayout.ADDRESS, Sdl.DROP_DATA, (MemorySegment) this.strdup.invokeExact(call.allocateFrom(data, StandardCharsets.UTF_8)));
				}
				if (!(boolean) this.pushEvent.invokeExact(event)) {
					throw new IllegalStateException("SDL_PushEvent failed");
				}
			}
		}

		/** Push an {@code SDL_EVENT_CLIPBOARD_UPDATE} as a driver sends it (no window; no type of data). */
		void clipboardUpdate(final boolean owner) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = call.allocate(Sdl.EVENT_SIZE, 8);
				event.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, Sdl.EVENT_CLIPBOARD_UPDATE);
				event.set(ValueLayout.JAVA_BOOLEAN, Sdl.CLIPBOARD_OWNER, owner);
				if (!(boolean) this.pushEvent.invokeExact(event)) {
					throw new IllegalStateException("SDL_PushEvent failed");
				}
			}
		}

		long cursor() throws Throwable {
			return ((MemorySegment) this.getCursor.invokeExact()).address();
		}

		long defaultCursor() throws Throwable {
			return ((MemorySegment) this.getDefaultCursor.invokeExact()).address();
		}

		boolean cursorVisible() throws Throwable {
			return (boolean) this.cursorVisible.invokeExact();
		}
	}

	/** An action on the loop's thread, and what it must have done one frame later (null for nothing wrong, else the problem). */
	private interface Action {
		void run() throws Throwable;
	}

	private interface Check {
		String problem() throws Throwable;
	}

	private record Step(String name, Action action, Check check) {
	}

	private static final class ParityApplication extends GaleApplication {
		private final String mode;
		/** A private session bus (without a portal) is in the environment: the window can pick, and the portal answers unsupported. */
		private final boolean bus;
		private final List<Step> steps = new ArrayList<>();
		private final List<String> problems = new ArrayList<>();
		private Probe probe;
		private Sdl sdl;
		private WindowContext context;
		private SdlWindow window;
		private int frames;
		private int next;
		private Step pending;
		/** The step that waits for something outside (another program): the frames go on, and the next step comes when it is true or late. */
		private BooleanSupplier waiting;
		private long waitUntil;
		private final List<String> drags = new ArrayList<>();

		ParityApplication(final String mode, final boolean bus) {
			this.mode = mode;
			this.bus = bus;
			setSize(new Vector2f(SdlParityRun.WIDTH, SdlParityRun.HEIGHT));
			this.setScreenSaverAllowed(!"false".equals(System.getProperty("parity.screensaver")));
		}

		@Override
		public void onCreate(final GaleContext created) {
			this.context = (WindowContext) created;
			this.window = (SdlWindow) this.context.getWindow();
			this.sdl = Sdl.get();
			this.probe = new Probe();
			this.script();
		}

		@Override
		public void onExternalDrag(final DragStatus status, final Vector2f pos, final DropData data) {
			this.drags.add(status + " " + String.format(Locale.ROOT, "%.1f,%.1f", pos.x(), pos.y()) + " " + data.kind()
					+ (status == DragStatus.DROP ? (data.isFiles() ? " " + data.files() : " [" + data.text() + "]") : ""));
		}

		@Override
		public void onDraw(final GaleContext drawing) {
			try {
				final Frame frame = drawing.getFrame();
				final WindowTarget target = frame.window();
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear", List.of(new ColorAttachment(target.color(),
						LoadOp.CLEAR, StoreOp.STORE, new Color(0.2f, 0.4f, 0.6f, 1f), null)), new DepthAttachment(target.depth(), LoadOp.CLEAR,
								StoreOp.DONT_CARE, 1f, null, null), null))) {
					// cleared only
				}
			} catch (final Throwable ex) {
				this.problems.add("frame " + this.frames + ": " + ex);
				ex.printStackTrace(System.out);
				drawing.stop();
				return;
			}
			this.frames++;
			try {
				this.play(drawing);
			} catch (final Throwable ex) {
				this.problems.add("step " + this.next + ": " + ex);
				ex.printStackTrace(System.out);
				drawing.stop();
			}
		}

		private void play(final GaleContext drawing) throws Throwable {
			if (this.pending != null) {
				final String problem = this.pending.check() == null ? null : this.pending.check().problem();
				if (problem == null) {
					if (!this.pending.name().isEmpty()) {
						System.out.println("ok   " + this.pending.name());
					}
				} else {
					this.problems.add(this.pending.name() + ": " + problem);
					System.out.println("FAIL " + this.pending.name() + ": " + problem);
				}
				this.pending = null;
			}
			if (this.waiting != null) {
				if (!this.waiting.getAsBoolean() && System.nanoTime() < this.waitUntil) {
					markDrawingIsNeeded();
					return;
				}
				this.waiting = null;
			}
			if (this.next >= this.steps.size()) {
				drawing.stop();
				return;
			}
			final Step step = this.steps.get(this.next++);
			step.action().run();
			this.pending = step;
			markDrawingIsNeeded();
		}

		/** Frames that do nothing, for the events of the window system (a move is told back after the call) to be served. */
		private void settle() {
			for (int frame = 0; frame < 6; frame++) {
				this.add("", () -> {
				}, null);
			}
		}

		private void add(final String name, final Action action, final Check check) {
			this.steps.add(new Step(name, action, check));
		}

		boolean verdict() {
			if (this.next < this.steps.size()) {
				this.problems.add("the run ended after " + this.next + " of " + this.steps.size() + " steps");
			}
			return this.problems.isEmpty();
		}

		private void script() {
			this.cursorSteps();
			this.dropSteps();
			this.pickSteps();
			this.monitorSteps();
			this.screenSaverSteps();
			this.clipboardSteps();
		}

		/** The frames go on (the window serves the events of the system) until the other program is done, at most {@code seconds}. */
		private void await(final BooleanSupplier ready, final int seconds) {
			this.add("", () -> {
				this.waiting = ready;
				this.waitUntil = System.nanoTime() + seconds * 1_000_000_000L;
			}, null);
		}

		/** The frames go on for a while (the events of the system that follow what another program did are served). */
		private void pause(final int millis) {
			final long[] until = new long[1];
			this.add("", () -> until[0] = System.nanoTime() + millis * 1_000_000L, null);
			this.await(() -> System.nanoTime() >= until[0], 5);
		}

		private static String content(final File file) throws java.io.IOException {
			return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
		}

		/**
		 * The clipboard (lot S5.1, decision Q-S5-2): what a copy puts in SDL's clipboard and primary selection, what comes back, the
		 * thread rule, and under x11 with the helper tools/sdl-clipboard.c ({@code -Dparity.clipboard=PATH}) another program on the same
		 * display, both ways. SDL's offscreen driver keeps both buffers in SDL itself.
		 */
		private void clipboardSteps() {
			final boolean real = "x11".equals(this.mode);
			final String copy = "h\u00e9llo w\u00f6rld\nline 2";
			this.add("a copy goes to the clipboard of SDL and comes back", () -> ClipBoard.set(ClipboardList.CLIPBOARD_STD, copy), () -> {
				final String held = this.sdl.clipboardText(false);
				if (!copy.equals(held)) {
					return "SDL holds '" + held + "'";
				}
				return copy.equals(ClipBoard.get(ClipboardList.CLIPBOARD_STD)) ? null : "get gives '" + ClipBoard.get(ClipboardList.CLIPBOARD_STD) + "'";
			});
			this.add("a selection goes to the primary selection of SDL and comes back", () -> ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "selected text"), () -> {
				final String held = this.sdl.clipboardText(true);
				if (!"selected text".equals(held)) {
					return "SDL holds '" + held + "'";
				}
				return "selected text".equals(ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION)) ? null : "get gives '" + ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION) + "'";
			});
			this.add("an internal clipboard stays in the process", () -> ClipBoard.set(ClipboardList.CLIPBOARD_4, "internal"), () -> {
				if ("internal".equals(this.sdl.clipboardText(false)) || "internal".equals(this.sdl.clipboardText(true))) {
					return "an internal buffer reached SDL";
				}
				return "internal".equals(ClipBoard.get(ClipboardList.CLIPBOARD_4)) ? null : "get gives '" + ClipBoard.get(ClipboardList.CLIPBOARD_4) + "'";
			});
			final String[] other = new String[1];
			this.add("another thread than the window's reads the process copy and does not call SDL, its write is queued for the loop", () -> {
				final Thread thread = new Thread(() -> {
					other[0] = ClipBoard.get(ClipboardList.CLIPBOARD_STD);
					ClipBoard.set(ClipboardList.CLIPBOARD_STD, "from the other thread");
				}, "clipboard-other");
				thread.start();
				try {
					thread.join(10_000);
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}, () -> {
				if (!copy.equals(other[0])) {
					return "the other thread read '" + other[0] + "'";
				}
				return null;
			});
			this.settle();
			this.add("the write of the other thread reached SDL by the loop, and the loop reads it", () -> {
			}, () -> {
				final String held = this.sdl.clipboardText(false);
				if (!"from the other thread".equals(held)) {
					return "SDL holds '" + held + "'";
				}
				return "from the other thread".equals(ClipBoard.get(ClipboardList.CLIPBOARD_STD)) ? null : "get gives '" + ClipBoard.get(ClipboardList.CLIPBOARD_STD) + "'";
			});
			this.add("a clipboard SDL holds no text of is no text, not the stale copy of the process", () -> {
				ClipBoard.set(ClipboardList.CLIPBOARD_STD, "stale");
				ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "stale selection");
				this.sdl.setClipboardText(false, "");
				this.sdl.setClipboardText(true, "");
			}, () -> {
				final String std = ClipBoard.get(ClipboardList.CLIPBOARD_STD);
				final String primary = ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION);
				return std == null && primary == null ? null : "gale read '" + std + "' and '" + primary + "'";
			});
			final String[] stale = new String[1];
			this.add("an update of the clipboard by another program drops the copy of the process (SDL_EVENT_CLIPBOARD_UPDATE, no owner)", () -> {
				ClipBoard.set(ClipboardList.CLIPBOARD_STD, "kept by the process");
				this.probe.clipboardUpdate(false);
			}, null);
			this.settle();
			this.add("", () -> {
				final Thread thread = new Thread(() -> stale[0] = ClipBoard.get(ClipboardList.CLIPBOARD_STD), "clipboard-stale");
				thread.start();
				try {
					thread.join(10_000);
				} catch (final InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}, () -> stale[0] == null ? null : "another thread still reads '" + stale[0] + "'");
			final String helper = System.getProperty("parity.clipboard");
			final String owner = System.getProperty("parity.clipboardOwner");
			if (!real || helper == null) {
				return;
			}
			final File[] gets = new File[2];
			final Process[] getters = new Process[2];
			this.add("", () -> {
				ClipBoard.set(ClipboardList.CLIPBOARD_STD, "from gale\nsecond line");
				ClipBoard.set(ClipboardList.CLIPBOARD_SELECTION, "primary from gale");
				final String[] which = { "clipboard", "primary" };
				for (int i = 0; i < 2; i++) {
					gets[i] = File.createTempFile("parity-clip", ".txt");
					gets[i].deleteOnExit();
					getters[i] = new ProcessBuilder(helper, "get", which[i]).redirectOutput(gets[i]).redirectErrorStream(true).start();
				}
			}, null);
			this.await(() -> !getters[0].isAlive() && !getters[1].isAlive(), 20);
			this.add("a text copied in gale is read by another program, in both buffers (the answers)", () -> {
			}, () -> {
				final String std = content(gets[0]);
				final String primary = content(gets[1]);
				if (!"from gale\nsecond line".equals(std) || !"primary from gale".equals(primary)) {
					return "the other program read '" + std + "' and '" + primary + "'";
				}
				return null;
			});
			final File[] sets = new File[2];
			final Process[] setters = new Process[2];
			this.add("", () -> {
				final String[] which = { "clipboard", "primary" };
				final String[] texts = { "from the other program\nline two", "primary from the other program" };
				for (int i = 0; i < 2; i++) {
					sets[i] = File.createTempFile("parity-clip", ".txt");
					sets[i].deleteOnExit();
					// the clipboard of copy and paste is owned by a Tk program when there is one (a client that is not SDL), else by the helper
					final ProcessBuilder builder = i == 0 && owner != null ? new ProcessBuilder("python3", "-I", owner, texts[i], "15")
							: new ProcessBuilder(helper, "set", which[i], texts[i], "15");
					setters[i] = builder.redirectOutput(sets[i]).redirectErrorStream(true).start();
				}
			}, null);
			this.await(() -> {
				try {
					return content(sets[0]).startsWith("ready") && content(sets[1]).startsWith("ready");
				} catch (final java.io.IOException ex) {
					return false;
				}
			}, 20);
			this.pause(2500);
			this.add("a text copied by another program is pasted in gale, in both buffers", () -> {
			}, () -> {
				final String std = ClipBoard.get(ClipboardList.CLIPBOARD_STD);
				final String primary = ClipBoard.get(ClipboardList.CLIPBOARD_SELECTION);
				for (final Process setter : setters) {
					setter.destroy();
					setter.waitFor(5, TimeUnit.SECONDS);
				}
				if (!"from the other program\nline two".equals(std) || !"primary from the other program".equals(primary)) {
					return "gale read '" + std + "' and '" + primary + "' (SDL itself says '" + this.sdl.clipboardText(false) + "')";
				}
				return null;
			});
		}

		/**
		 * The screen saver is what the application asked (lot S5.1): allowed by default, stopped by {@code setScreenSaverAllowed(false)}
		 * ({@code -Dparity.screensaver=false}). The script runs the default with SDL's own hint at 0 and the refusal with the hint at 1, so
		 * that the call of the window, not SDL's default, is what is seen.
		 */
		private void screenSaverSteps() {
			final boolean allowed = !"false".equals(System.getProperty("parity.screensaver"));
			this.add("the screen saver is " + (allowed ? "allowed" : "stopped") + " as the application asked", () -> {
			}, () -> this.window.screenSaverEnabled() == allowed ? null : "SDL_ScreenSaverEnabled is " + this.window.screenSaverEnabled());
		}

		/** Where the window must be to be centred on the first monitor, in the desktop space. */
		private int[] centred(final int width, final int height) {
			final MonitorInfo first = this.window.monitors().get(0);
			return new int[] { (int) first.origin().x() + ((int) first.size().x() - width) / 2, (int) first.origin().y() + ((int) first.size().y() - height) / 2 };
		}

		private String notCentred() {
			return this.notCentred(SdlParityRun.WIDTH, SdlParityRun.HEIGHT);
		}

		/** The window is not centred on the first monitor for a client area of this size, as a text; null when it is. */
		private String notCentred(final int width, final int height) {
			final int[] want = this.centred(width, height);
			final int[] got = this.window.windowPosition();
			if (got == null || Math.abs(got[0] - want[0]) > 1 || Math.abs(got[1] - want[1]) > 1) {
				return "the window is at " + (got == null ? "?" : got[0] + "," + got[1]) + ", centred is " + want[0] + "," + want[1];
			}
			return null;
		}

		/** The displays as monitors, the opening at the centre of the primary one, and the moves to a monitor. */
		private void monitorSteps() {
			final boolean real = "x11".equals(this.mode);
			this.add("the monitors: the first is the primary one and has a size", () -> {
			}, () -> {
				final List<MonitorInfo> monitors = this.window.monitors();
				if (monitors.isEmpty()) {
					return "no monitor";
				}
				if (!monitors.get(0).primary() || monitors.get(0).size().x() <= 0 || monitors.get(0).size().y() <= 0) {
					return "the first monitor is " + monitors.get(0);
				}
				for (int index = 1; index < monitors.size(); index++) {
					if (monitors.get(index).primary()) {
						return "a second primary monitor: " + monitors.get(index);
					}
				}
				System.out.println("     monitors: " + monitors);
				return null;
			});
			this.add("the window opened centred on the primary monitor", () -> {
			}, () -> real ? this.notCentred() : null);
			this.add("setMonitor(0) centres the window again", () -> this.window.setPosition(new Vector2f(5, 7)), null);
			this.settle();
			this.add("", () -> this.window.setMonitor(0), null);
			this.settle();
			this.add("the window is centred again", () -> {
			}, () -> real ? this.notCentred() : null);
			this.add("", () -> this.window.setPosition(new Vector2f(11, 13)), null);
			this.settle();
			final int[][] before = new int[1][];
			this.add("a monitor that does not exist moves nothing and throws nothing", () -> {
				before[0] = this.window.windowPosition();
				this.window.setMonitor(9);
				this.window.setMonitor(-2);
			}, null);
			this.settle();
			this.add("", () -> {
			}, () -> {
				final int[] after = this.window.windowPosition();
				return Arrays.equals(before[0], after) ? null : "the window moved from " + Arrays.toString(before[0]) + " to " + Arrays.toString(after);
			});
			this.add("", () -> this.window.setMonitor(-1), null);
			this.settle();
			this.add("setMonitor(-1) is the primary monitor", () -> {
			}, () -> real ? this.notCentred() : null);
			this.resizeSteps(real);
		}

		/**
		 * Where a window goes when it is resized (the size of the player's settings is set once the window is open). Xvfb has no window
		 * manager, so a maximized window cannot be made here: that rule (a full screen, maximized or minimized window is never placed)
		 * is checked on its flags by SdlPlacementTest, and the position of a full screen window by the window manager steps of
		 * tools/smoke.sh. The window is centred on entry, as the steps before leave it.
		 */
		private void resizeSteps(final boolean real) {
			final int wide = SdlParityRun.WIDTH + 80;
			final int high = SdlParityRun.HEIGHT + 60;
			// a window the application moved is not centred any more: a resize keeps its place (it is inside the screen)
			this.add("", () -> this.window.setPosition(new Vector2f(100, 120)), null);
			this.settle();
			this.add("", () -> this.window.setSize(new Vector2f(wide, high)), null);
			this.settle();
			this.add("a window moved by hand and then resized stays where it is", () -> {
			}, () -> {
				final int[] got = this.window.windowPosition();
				return !real || got != null && Math.abs(got[0] - 100) <= 1 && Math.abs(got[1] - 120) <= 1 ? null
						: "the window is at " + (got == null ? "?" : got[0] + "," + got[1]) + ", it was moved to 100,120";
			});
			// a centred window is centred for its new size, and again for the next one, also when the second comes before the events
			this.add("", () -> this.window.setMonitor(0), null);
			this.settle();
			this.add("", () -> this.window.setSize(new Vector2f(wide, high)), null);
			this.settle();
			this.add("a centred window that is resized is centred for its new size", () -> {
			}, () -> real ? this.notCentred(wide, high) : null);
			this.add("", () -> {
				this.window.setSize(new Vector2f(SdlParityRun.WIDTH + 20, SdlParityRun.HEIGHT + 20));
				this.window.setSize(new Vector2f(SdlParityRun.WIDTH + 40, SdlParityRun.HEIGHT + 30));
			}, null);
			this.settle();
			this.add("two resizes in a row (before the events of the first) leave the window centred for the last size", () -> {
			}, () -> real ? this.notCentred(SdlParityRun.WIDTH + 40, SdlParityRun.HEIGHT + 30) : null);
			// the window as the steps after expect it
			this.add("", () -> this.window.setSize(new Vector2f(SdlParityRun.WIDTH, SdlParityRun.HEIGHT)), null);
			this.settle();
			this.add("", () -> this.window.setMonitor(-1), null);
			this.settle();
		}

		/**
		 * The eyedropper is the portal alone (Q-S5-1): without a session bus the window cannot pick and the answer is unsupported at
		 * once; on the private bus of the script (no portal on it: the chain ends unsupported after the call) it can.
		 */
		private void pickSteps() {
			final List<ColorPickResult> results = new ArrayList<>();
			this.add("the eyedropper " + (this.bus ? "is offered on a session bus, and its portal is missing: unsupported" : "is not offered without a session bus"), () -> {
				results.clear();
				this.window.pickScreenColor(results::add);
			}, () -> {
				if (this.window.canPickScreenColor() != this.bus) {
					return "canPickScreenColor is " + this.window.canPickScreenColor();
				}
				final long deadline = System.nanoTime() + 20_000_000_000L;
				while (results.isEmpty() && System.nanoTime() < deadline) {
					Thread.sleep(20);
				}
				if (results.size() != 1) {
					return "the pick gave " + results.size() + " results";
				}
				return results.get(0).status() == ColorPickResult.Status.UNSUPPORTED ? null : "the pick ended " + results.get(0);
			});
		}

		/** A step that pushes the events of a drop, one per frame boundary, and compares the drags the application got. */
		private void addDrop(final String name, final Action push, final String... expected) {
			this.add(name, () -> {
				this.drags.clear();
				push.run();
			}, () -> {
				final List<String> wanted = List.of(expected);
				return this.drags.equals(wanted) ? null : "expected " + wanted + ", got " + this.drags;
			});
		}

		private void drop(final int type, final float x, final float y, final String data) throws Throwable {
			this.probe.drop(type, this.window.windowId(), x, y, data);
		}

		/** The sequences of SDL's drop events, as the drivers send them, given to the application as the drags of AWT. */
		private void dropSteps() {
			this.addDrop("a drop of two files: an enter, an over, the drop with the paths", () -> {
				drop(Sdl.EVENT_DROP_BEGIN, 0, 0, null);
				drop(Sdl.EVENT_DROP_POSITION, 10, 20, null);
				drop(Sdl.EVENT_DROP_POSITION, 12, 24, null);
				drop(Sdl.EVENT_DROP_FILE, 12, 24, "/tmp/a b.txt");
				drop(Sdl.EVENT_DROP_FILE, 12, 24, "/tmp/c.png");
				drop(Sdl.EVENT_DROP_COMPLETE, 12, 24, null);
			}, "ENTER 10.0," + (SdlParityRun.HEIGHT - 20) + ".0 UNKNOWN", "OVER 12.0," + (SdlParityRun.HEIGHT - 24) + ".0 UNKNOWN",
					"DROP 12.0," + (SdlParityRun.HEIGHT - 24) + ".0 FILES [/tmp/a b.txt, /tmp/c.png]");
			this.addDrop("a drop of text: the lines SDL cut come back joined", () -> {
				drop(Sdl.EVENT_DROP_BEGIN, 0, 0, null);
				drop(Sdl.EVENT_DROP_POSITION, 5, 6, null);
				drop(Sdl.EVENT_DROP_TEXT, 5, 6, "été");
				drop(Sdl.EVENT_DROP_TEXT, 5, 6, "line 2");
				drop(Sdl.EVENT_DROP_COMPLETE, 5, 6, null);
			}, "ENTER 5.0," + (SdlParityRun.HEIGHT - 6) + ".0 UNKNOWN", "DROP 5.0," + (SdlParityRun.HEIGHT - 6) + ".0 TEXT [été\nline 2]");
			this.addDrop("a drag that leaves ends with a complete and no data: a leave", () -> {
				drop(Sdl.EVENT_DROP_BEGIN, 0, 0, null);
				drop(Sdl.EVENT_DROP_POSITION, 1, 2, null);
				drop(Sdl.EVENT_DROP_COMPLETE, 1, 2, null);
			}, "ENTER 1.0," + (SdlParityRun.HEIGHT - 2) + ".0 UNKNOWN", "LEAVE 1.0," + (SdlParityRun.HEIGHT - 2) + ".0 UNKNOWN");
			this.addDrop("the events of another window are not ours", () -> {
				this.probe.drop(Sdl.EVENT_DROP_BEGIN, this.window.windowId() + 77, 0, 0, null);
				this.probe.drop(Sdl.EVENT_DROP_POSITION, this.window.windowId() + 77, 3, 3, null);
				this.probe.drop(Sdl.EVENT_DROP_COMPLETE, this.window.windowId() + 77, 3, 3, null);
			});
			// a drop is placed on the surface as it is now: the height of the pixels is read again at each resize (it was set once)
			final int taller = SdlParityRun.HEIGHT + 60;
			this.add("", () -> this.window.setSize(new Vector2f(SdlParityRun.WIDTH + 40, taller)), null);
			this.settle();
			this.addDrop("a drop after the window was resized is placed on the new height", () -> {
				drop(Sdl.EVENT_DROP_BEGIN, 0, 0, null);
				drop(Sdl.EVENT_DROP_POSITION, 10, 20, null);
				drop(Sdl.EVENT_DROP_TEXT, 10, 20, "x");
				drop(Sdl.EVENT_DROP_COMPLETE, 10, 20, null);
			}, "ENTER 10.0," + (taller - 20) + ".0 UNKNOWN", "DROP 10.0," + (taller - 20) + ".0 TEXT [x]");
			this.add("", () -> this.window.setSize(new Vector2f(SdlParityRun.WIDTH, SdlParityRun.HEIGHT)), null);
			this.settle();
		}

		/** Every shape of gale is shown without an error, and SDL's own cursor is the one made for it. */
		private void cursorSteps() {
			final Map<Cursor, Long> seen = new EnumMap<>(Cursor.class);
			final boolean real = "x11".equals(this.mode);
			for (final Cursor cursor : Cursor.values()) {
				this.add("the cursor " + cursor, () -> this.window.setCursor(cursor), () -> {
					final long shown = this.probe.cursor();
					if (SdlCursors.system(cursor) == SdlCursors.HIDDEN) {
						return this.probe.cursorVisible() ? "the cursor is still visible" : null;
					}
					if (!this.probe.cursorVisible()) {
						return "the cursor stays hidden";
					}
					seen.put(cursor, shown);
					if (real && SdlCursors.system(cursor) != Sdl.SYSTEM_CURSOR_DEFAULT && shown == this.probe.defaultCursor()) {
						return "SDL shows its default cursor, not a made one";
					}
					return shown == 0 ? "SDL has no cursor" : null;
				});
			}
			this.add("the shapes are told apart: the cursors that stand for the same one of SDL are the same, the others are not", () -> {
			}, () -> {
				if (!real) {
					return null;
				}
				for (final Cursor a : seen.keySet()) {
					for (final Cursor b : seen.keySet()) {
						final boolean same = SdlCursors.system(a) == SdlCursors.system(b) && SdlCursors.system(a) >= 0;
						if (a.ordinal() < b.ordinal() && same != (seen.get(a).longValue() == seen.get(b).longValue())) {
							return a + " and " + b + (same ? " differ" : " are the same cursor");
						}
					}
				}
				return null;
			});
			this.add("a shape asked while the pointer is grabbed shows when it is released", () -> {
				this.window.setCursor(Cursor.arrow);
				this.window.grabPointer(true);
				this.window.setCursor(Cursor.text);
			}, () -> {
				if (!this.window.isPointerGrabbed()) {
					return null;
				}
				final long text = seen.get(Cursor.text);
				if (this.probe.cursor() == text) {
					return "the text cursor was shown under the grab";
				}
				this.window.grabPointer(false);
				return this.probe.cursor() == text ? null : "the text cursor is not shown after the release";
			});
		}
	}

	/**
	 * @param args {@code offscreen} or {@code x11}, then {@code bus} when the environment holds the address of a private session bus
	 */
	public static void main(final String[] args) {
		if (args.length < 1 || args.length > 2 || !(args[0].equals("offscreen") || args[0].equals("x11")) || (args.length == 2 && !args[1].equals("bus"))) {
			System.out.println("usage: SdlParityRun offscreen|x11 [bus]");
			Runtime.getRuntime().halt(2);
		}
		Gale.init();
		final ParityApplication application = new ParityApplication(args[0], args.length == 2);
		final int status = Gale.run(application, new String[0]);
		final boolean passed = status == 0 && application.verdict();
		if (status != 0) {
			System.out.println("FAIL Gale.run ended with " + status);
		}
		System.out.println(passed ? "sdl-parity-run: PASS" : "sdl-parity-run: FAIL");
		System.out.flush();
		if (passed && Boolean.getBoolean("parity.nohalt")) {
			// the end of an application whose main ignores the code (AWT ended with System.exit, SDL does not): the JVM must stop alone,
			// every thread of gale being done (a non-daemon thread left behind keeps it alive until the timeout of the script)
			return;
		}
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
