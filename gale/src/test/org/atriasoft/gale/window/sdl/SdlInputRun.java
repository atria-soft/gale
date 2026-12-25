package org.atriasoft.gale.window.sdl;

import java.io.IOException;
import java.io.PrintWriter;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.key.KeyKeyboard;
import org.atriasoft.gale.key.KeySpecial;
import org.atriasoft.gale.key.KeyStatus;
import org.atriasoft.gale.key.KeyType;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.WindowTarget;

/**
 * Not a unit test: the inputs of the SDL window (lot S1.2, doc/SDL_S1.md) as {@code Gale.run} gives them to an application, in
 * tools/sdl-input-check.sh and tools/sdl-x11-input-check.sh. Every event the application gets is one line of a log file:
 * <pre>
 * K down CHARACTER U+00E9 SC     a key: its status, its type, the character (U+XXXX, - when none), the modifiers held
 * P move 0 12.0,40.0 -           a pointer: status, number, position, modifiers
 * I ...                          information (never compared)
 * </pre>
 * Modifiers: S shift, C ctrl, A alt, G altgr (alt right), M meta, L caps lock, N num lock, - none.
 * <ul>
 * <li>{@code push}: no X, SDL's {@code offscreen} driver. The application pushes real SDL structures into the queue
 * ({@code SDL_PushEvent}: keys, text, motion, buttons, wheel, enter, leave, focus), one step per frame, and compares the lines the
 * step produced with the ones it expects. The layout is SDL's default one (US). Exit status 0 when every step matched.</li>
 * <li>{@code x11}: the events come from {@code xdotool} on the Xvfb of the script, which reads the log. The application obeys a few
 * keys that it does not log: F5 and F6 grab and release the pointer, F7 and F8 start and stop the text input, F11 stops. F12 is the
 * barrier the script waits for after each step, and logged like any key. It writes {@code I} lines for the state of the grab and
 * SDL's modifiers when the right Alt goes down.</li>
 * </ul>
 */
public final class SdlInputRun {
	private static final int NONE = 0;
	private static final int SHIFT = SdlKeys.KMOD_LSHIFT;
	private static final int CTRL = SdlKeys.KMOD_LCTRL;
	private static final int SC_A = 4;
	private static final int SC_B = 5;
	private static final int SC_LCTRL = 224;
	private static final int SC_C = 6;
	private static final int SC_1 = 30;
	private static final int SC_F1 = SdlKeys.SC_F1;
	private static final int SC_LEFT = 80;
	private static final int WIDTH = 320;
	private static final int HEIGHT = 240;

	private SdlInputRun() {
	}

	/** The characters and modifiers of an event, as the lines of the log say it. */
	static String mods(final KeySpecial special) {
		final StringBuilder out = new StringBuilder();
		out.append(special.getShift() ? "S" : "");
		out.append(special.getCtrl() ? "C" : "");
		out.append(special.getAltLeft() ? "A" : "");
		out.append(special.getAltRight() ? "G" : "");
		out.append(special.getMeta() ? "M" : "");
		out.append(special.getCapsLock() ? "L" : "");
		out.append(special.getNumLock() ? "N" : "");
		return out.length() == 0 ? "-" : out.toString();
	}

	/** The events SDL would send to the window, built as SDL builds them and pushed into its queue. */
	private static final class SdlPusher {
		private final MethodHandle getWindows;
		private final MethodHandle getWindowId;
		private final MethodHandle pushEvent;
		private final MethodHandle free;
		private final MethodHandle getWindowFlags;
		private final MethodHandle strdup;
		private final MethodHandle warpMouse;
		private MemorySegment window;
		private int windowId;

		SdlPusher() {
			final SymbolLookup sdl = SymbolLookup.libraryLookup("libSDL3.so.0", Arena.global());
			final Linker linker = Linker.nativeLinker();
			this.getWindows = linker.downcallHandle(sdl.find("SDL_GetWindows").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			this.getWindowId = linker.downcallHandle(sdl.find("SDL_GetWindowID").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
			this.pushEvent = linker.downcallHandle(sdl.find("SDL_PushEvent").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN, ValueLayout.ADDRESS));
			this.free = linker.downcallHandle(sdl.find("SDL_free").orElseThrow(), FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
			this.strdup = linker.downcallHandle(sdl.find("SDL_strdup").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
			this.warpMouse = linker.downcallHandle(sdl.find("SDL_WarpMouseInWindow").orElseThrow(),
					FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
			this.getWindowFlags = linker.downcallHandle(sdl.find("SDL_GetWindowFlags").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
		}

		long windowFlags() throws Throwable {
			windowId();
			return (long) this.getWindowFlags.invokeExact(this.window);
		}

		private int windowId() throws Throwable {
			if (this.windowId == 0) {
				try (Arena call = Arena.ofConfined()) {
					final MemorySegment count = call.allocate(ValueLayout.JAVA_INT);
					final MemorySegment windows = (MemorySegment) this.getWindows.invokeExact(count);
					if (windows.address() == 0 || count.get(ValueLayout.JAVA_INT, 0) != 1) {
						throw new IllegalStateException("SDL has " + count.get(ValueLayout.JAVA_INT, 0) + " windows, 1 expected");
					}
					this.window = windows.reinterpret(ValueLayout.ADDRESS.byteSize()).get(ValueLayout.ADDRESS, 0);
					this.windowId = (int) this.getWindowId.invokeExact(this.window);
					this.free.invokeExact(windows);
				}
			}
			return this.windowId;
		}

		private MemorySegment event(final Arena call, final int type) throws Throwable {
			final MemorySegment event = call.allocate(Sdl.EVENT_SIZE, 8);
			event.set(ValueLayout.JAVA_INT, Sdl.EVENT_TYPE, type);
			event.set(ValueLayout.JAVA_INT, Sdl.EVENT_WINDOW_ID, windowId());
			return event;
		}

		private void push(final MemorySegment event) throws Throwable {
			if (!(boolean) this.pushEvent.invokeExact(event)) {
				throw new IllegalStateException("SDL_PushEvent failed");
			}
		}

		/**
		 * Puts the pointer of SDL at a position of the window ({@code SDL_WarpMouseInWindow}): SDL's state is that position at once,
		 * and a motion event to it is queued behind the events already pushed.
		 */
		void warp(final float x, final float y) throws Throwable {
			windowId();
			this.warpMouse.invokeExact(this.window, x, y);
		}

		void window(final int type) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				push(event(call, type));
			}
		}

		void key(final int scancode, final int mod, final boolean down, final boolean repeat) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = event(call, down ? Sdl.EVENT_KEY_DOWN : Sdl.EVENT_KEY_UP);
				event.set(ValueLayout.JAVA_INT, Sdl.KEY_SCANCODE, scancode);
				event.set(ValueLayout.JAVA_SHORT, Sdl.KEY_MOD, (short) mod);
				event.set(ValueLayout.JAVA_BYTE, Sdl.KEY_DOWN, (byte) (down ? 1 : 0));
				event.set(ValueLayout.JAVA_BYTE, Sdl.KEY_REPEAT, (byte) (repeat ? 1 : 0));
				push(event);
			}
		}

		void text(final String text) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = event(call, Sdl.EVENT_TEXT_INPUT);
				// SDL keeps the pointer of a pushed text event until its next poll, then frees it: memory of SDL's own, not an arena
				event.set(ValueLayout.ADDRESS, Sdl.TEXT_TEXT, (MemorySegment) this.strdup.invokeExact(call.allocateFrom(text, StandardCharsets.UTF_8)));
				push(event);
			}
		}

		void motion(final float x, final float y, final float xrel, final float yrel) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = event(call, Sdl.EVENT_MOUSE_MOTION);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.MOTION_X, x);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.MOTION_Y, y);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.MOTION_XREL, xrel);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.MOTION_YREL, yrel);
				push(event);
			}
		}

		void button(final int button, final boolean down, final float x, final float y) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = event(call, down ? Sdl.EVENT_MOUSE_BUTTON_DOWN : Sdl.EVENT_MOUSE_BUTTON_UP);
				event.set(ValueLayout.JAVA_BYTE, Sdl.BUTTON_BUTTON, (byte) button);
				event.set(ValueLayout.JAVA_BYTE, Sdl.BUTTON_DOWN, (byte) (down ? 1 : 0));
				event.set(ValueLayout.JAVA_FLOAT, Sdl.BUTTON_X, x);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.BUTTON_Y, y);
				push(event);
			}
		}

		void wheel(final float y, final float mouseX, final float mouseY) throws Throwable {
			try (Arena call = Arena.ofConfined()) {
				final MemorySegment event = event(call, Sdl.EVENT_MOUSE_WHEEL);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_Y, y);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_MOUSE_X, mouseX);
				event.set(ValueLayout.JAVA_FLOAT, Sdl.WHEEL_MOUSE_Y, mouseY);
				push(event);
			}
		}
	}

	/** One step of the scripted run: what is pushed or asked, what the application must then have received. */
	private record Step(String name, Action action, List<String> expected, boolean needsGrab) {
	}

	@FunctionalInterface
	private interface Action {
		void run() throws Throwable;
	}

	/** The application: it logs what it receives, and in {@code push} mode plays the steps. */
	private static final class InputApplication extends GaleApplication {
		private final boolean pushing;
		private final PrintWriter log;
		private final List<String> lines = new ArrayList<>();
		private final List<String> problems = new ArrayList<>();
		private final List<Step> steps = new ArrayList<>();
		private final Sdl sdl;
		private SdlPusher pusher;
		private GaleContext context;
		private boolean skip;
		private int next;
		private int checked;
		private int frames;
		private int stepStart;

		InputApplication(final boolean pushing, final PrintWriter log) {
			this.pushing = pushing;
			this.log = log;
			this.sdl = Sdl.get();
			setSize(new Vector2f(SdlInputRun.WIDTH, SdlInputRun.HEIGHT));
			if (pushing) {
				this.script();
			}
		}

		private static String hex(final char value) {
			return value == 0 ? "-" : String.format(Locale.ROOT, "U+%04X", (int) value);
		}

		private static String position(final float height, final float x, final float yFromTop) {
			return String.format(Locale.ROOT, "%.1f,%.1f", x, height - yFromTop);
		}

		private synchronized void line(final String text) {
			this.lines.add(text);
			this.log.println(text);
			this.log.flush();
		}

		@Override
		public void onCreate(final GaleContext created) {
			this.context = created;
		}

		@Override
		public void onKeyboard(final KeySpecial special, final KeyKeyboard type, final Character value, final KeyStatus state) {
			if (!this.pushing && state == KeyStatus.down) {
				// the keys the script of the x11 run uses to ask something of the application: not logged
				switch (type) {
					case F5 -> {
						this.context.grabPointerEvents(true, Vector2f.ZERO);
						return;
					}
					case F6 -> {
						this.context.grabPointerEvents(false, Vector2f.ZERO);
						return;
					}
					case F7 -> {
						this.context.keyboardShow();
						return;
					}
					case F8 -> {
						this.context.keyboardHide();
						return;
					}
					case F11 -> {
						this.logLatency();
						this.context.stop();
						return;
					}
					default -> {
					}
				}
			}
			if (!this.pushing && (type == KeyKeyboard.F5 || type == KeyKeyboard.F6 || type == KeyKeyboard.F7 || type == KeyKeyboard.F8 || type == KeyKeyboard.F11)) {
				return;
			}
			line("K " + state + " " + type + " " + InputApplication.hex(type == KeyKeyboard.CHARACTER ? value : 0) + " " + SdlInputRun.mods(special));
			if (!this.pushing && type == KeyKeyboard.ALT_RIGHT && state == KeyStatus.down) {
				line("I raw modifiers of SDL with the right Alt down: 0x" + Integer.toHexString(this.sdl.modState()));
			}
		}

		@Override
		public void onPointer(final KeySpecial special, final KeyType type, final int pointerID, final Vector2f pos, final KeyStatus state) {
			line("P " + state + " " + pointerID + " " + String.format(Locale.ROOT, "%.1f,%.1f", pos.x(), pos.y()) + " " + SdlInputRun.mods(special));
		}

		@Override
		public void onDraw(final GaleContext drawing) {
			try {
				final Frame frame = drawing.getFrame();
				final WindowTarget window = frame.window();
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
						StoreOp.STORE, new Color(0.2f, 0.4f, 0.6f, 1f), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
					// cleared only: the surface is the one of the window, so that the inputs are tried on the window of the Vulkan backend
				}
			} catch (final Throwable ex) {
				this.problems.add("frame " + this.frames + ": " + ex);
				ex.printStackTrace(System.out);
				drawing.stop();
				return;
			}
			this.frames++;
			if (this.frames == 1) {
				line("I window " + (int) getSize().x() + "x" + (int) getSize().y() + ", the grab asked is " + drawing.isGrabPointerEvents());
				// lot S4W.1: the layout the window maps the keys to (the x11 run sets a French keyboard: AZERTY)
				line("I keyboard layout " + drawing.getKeyboardLayout());
			}
			if (!this.pushing) {
				return;
			}
			try {
				this.play(drawing);
			} catch (final Throwable ex) {
				this.problems.add("step " + this.next + ": " + ex);
				ex.printStackTrace(System.out);
				drawing.stop();
			}
		}

		/** The delay of the inputs inside gale so far (lot S1.3): SDL's stamp to the end of the actions that gave them to the application. */
		private void logLatency() {
			if (this.context instanceof final WindowContext windowContext && windowContext.getWindow() instanceof final SdlWindow sdlWindow) {
				line("I input latency, SDL stamp to onPointer / onKeyboard done: " + sdlWindow.inputLatency());
			}
		}

		/** One step per frame: the previous step is checked (its events have been processed since), the next one is run. */
		private void play(final GaleContext drawing) throws Throwable {
			if (this.pusher == null) {
				this.pusher = new SdlPusher();
			}
			if (this.next > 0) {
				this.check(this.steps.get(this.next - 1));
			}
			if (this.next >= this.steps.size()) {
				this.logLatency();
				drawing.stop();
				return;
			}
			final Step step = this.steps.get(this.next++);
			synchronized (this) {
				this.stepStart = this.lines.size();
			}
			step.action().run();
			markDrawingIsNeeded();
		}

		private void check(final Step step) {
			final List<String> got;
			synchronized (this) {
				got = new ArrayList<>(this.lines.subList(this.stepStart, this.lines.size()).stream().filter(text -> !text.startsWith("I ")).toList());
			}
			this.checked++;
			if (step.needsGrab() && this.skip) {
				System.out.println("skip " + step.name() + " (the driver refuses the relative mouse mode)");
			} else if (got.equals(step.expected())) {
				System.out.println("ok   " + step.name() + " (" + got.size() + " events)");
			} else {
				this.problems.add(step.name() + ": expected " + step.expected() + ", got " + got);
				System.out.println("FAIL " + step.name() + ":\n  expected " + step.expected() + "\n  got      " + got);
			}
		}

		private void add(final String name, final Action action, final String... expected) {
			this.steps.add(new Step(name, action, List.of(expected), false));
		}

		/** A step that is only expected when SDL granted the relative mouse mode. */
		private void addGrabbed(final String name, final Action action, final String... expected) {
			this.steps.add(new Step(name, action, List.of(expected), true));
		}

		private String at(final float x, final float yFromTop) {
			return InputApplication.position(SdlInputRun.HEIGHT, x, yFromTop);
		}

		/** The steps of the push run. The layout is SDL's default one: US, a on scancode 4, 1 and ! on scancode 30. */
		private void script() {
			add("the focus given by SDL", () -> {
				this.line("I the window had the input focus at open: " + ((this.pusher.windowFlags() & Sdl.WINDOW_INPUT_FOCUS) != 0));
				this.pusher.window(Sdl.EVENT_WINDOW_FOCUS_GAINED);
			});
			add("a character key, with Shift", () -> {
				this.pusher.key(SdlInputRun.SC_A, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_A, NONE, false, false);
				this.pusher.key(SdlInputRun.SC_1, SHIFT, true, false);
				this.pusher.key(SdlInputRun.SC_1, SHIFT, false, false);
			}, "K down CHARACTER U+0061 -", "K up CHARACTER U+0061 -", "K down CHARACTER U+0021 S", "K up CHARACTER U+0021 S");
			add("a function key, an arrow, Enter, Escape", () -> {
				this.pusher.key(SdlInputRun.SC_F1, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_F1, NONE, false, false);
				this.pusher.key(SdlInputRun.SC_LEFT, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_LEFT, NONE, false, false);
				this.pusher.key(SdlKeys.SC_RETURN, NONE, true, false);
				this.pusher.key(SdlKeys.SC_RETURN, NONE, false, false);
				this.pusher.key(SdlKeys.SC_ESCAPE, NONE, true, false);
				this.pusher.key(SdlKeys.SC_ESCAPE, NONE, false, false);
			}, "K down F1 - -", "K up F1 - -", "K down LEFT - -", "K up LEFT - -", "K down CHARACTER U+000A -", "K up CHARACTER U+000A -",
					"K down CHARACTER U+001B -", "K up CHARACTER U+001B -");
			add("the keypad, with and without the Num Lock", () -> {
				this.pusher.key(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM, true, false);
				this.pusher.key(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM, false, false);
				this.pusher.key(SdlKeys.SC_KP_1, NONE, true, false);
				this.pusher.key(SdlKeys.SC_KP_1, NONE, false, false);
			}, "K down CHARACTER U+0031 N", "K up CHARACTER U+0031 N", "K down END - -", "K up END - -");
			add("the repeat of a key is a press flagged as repeat, never a release", () -> {
				this.pusher.key(SdlInputRun.SC_B, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_B, NONE, true, true);
				this.pusher.key(SdlInputRun.SC_B, NONE, false, false);
			}, "K down CHARACTER U+0062 -", "K downRepeat CHARACTER U+0062 -", "K up CHARACTER U+0062 -");
			add("Ctrl and a letter keep the letter", () -> {
				this.pusher.key(SdlInputRun.SC_C, CTRL, true, false);
				this.pusher.key(SdlInputRun.SC_C, CTRL, false, false);
			}, "K down CHARACTER U+0063 C", "K up CHARACTER U+0063 C");
			add("text input starts", () -> this.context.keyboardShow());
			add("in text mode the keys and the text of SDL arrive once", () -> {
				// what SDL sends for a character: the key and the text; for a dead key and its letter: the text only
				this.pusher.key(SdlInputRun.SC_A, NONE, true, false);
				this.pusher.text("a");
				this.pusher.key(SdlInputRun.SC_A, NONE, false, false);
				this.pusher.text("\u00ea\u20ac");
				this.pusher.key(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM, true, false);
				this.pusher.text("1");
				this.pusher.key(SdlKeys.SC_KP_1, SdlKeys.KMOD_NUM, false, false);
				this.pusher.key(SdlKeys.SC_RETURN, NONE, true, false);
				this.pusher.key(SdlKeys.SC_RETURN, NONE, false, false);
				this.pusher.key(SdlInputRun.SC_C, CTRL, true, false);
				this.pusher.key(SdlInputRun.SC_C, CTRL, false, false);
			}, "K down CHARACTER U+0061 -", "K up CHARACTER U+0061 -", "K down CHARACTER U+00EA -", "K up CHARACTER U+00EA -", "K down CHARACTER U+20AC -",
					"K up CHARACTER U+20AC -", "K down CHARACTER U+0031 N", "K up CHARACTER U+0031 N", "K down CHARACTER U+000A -", "K up CHARACTER U+000A -",
					"K down CHARACTER U+0063 C", "K up CHARACTER U+0063 C");
			add("text input stops", () -> this.context.keyboardHide());
			add("outside the text mode the keys type again", () -> {
				this.pusher.key(SdlInputRun.SC_A, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_A, NONE, false, false);
				this.pusher.text("x");
			}, "K down CHARACTER U+0061 -", "K up CHARACTER U+0061 -");
			add("the pointer moves, in pixels with the origin at the bottom", () -> this.pusher.motion(10, 20, 10, 20),
					"P move 0 " + at(10, 20) + " -");
			add("the buttons, the moves under a held button", () -> {
				this.pusher.button(1, true, 5, 5);
				this.pusher.motion(6, 7, 1, 2);
				this.pusher.button(1, false, 6, 7);
				this.pusher.button(2, true, 6, 7);
				this.pusher.button(2, false, 6, 7);
				this.pusher.button(3, true, 6, 7);
				this.pusher.button(3, false, 6, 7);
				this.pusher.button(4, true, 6, 7);
				this.pusher.button(4, false, 6, 7);
			}, "P down 1 " + at(5, 5) + " -", "P move 1 " + at(6, 7) + " -", "P up 1 " + at(6, 7) + " -", "P down 2 " + at(6, 7) + " -", "P up 2 " + at(6, 7) + " -",
					"P down 3 " + at(6, 7) + " -", "P up 3 " + at(6, 7) + " -", "P down 6 " + at(6, 7) + " -", "P up 6 " + at(6, 7) + " -");
			// one read: SDL_GetModState says nothing of these keys, the click must take them from their place in the queue
			add("Ctrl down, a click, Ctrl up read together: the click has Ctrl", () -> {
				this.pusher.key(SdlInputRun.SC_LCTRL, CTRL, true, false);
				this.pusher.button(1, true, 6, 7);
				this.pusher.button(1, false, 6, 7);
				this.pusher.key(SdlInputRun.SC_LCTRL, NONE, false, false);
			}, "K down CTRL_LEFT - C", "P down 1 " + at(6, 7) + " C", "P up 1 " + at(6, 7) + " C", "K up CTRL_LEFT - -");
			add("the wheel: 5 away from the user, 4 toward, a fraction waits", () -> {
				this.pusher.wheel(1, 30, 40);
				this.pusher.wheel(-2, 30, 40);
				this.pusher.wheel(0.5f, 30, 40);
				this.pusher.wheel(0.5f, 30, 40);
			}, "P down 5 " + at(30, 40) + " -", "P up 5 " + at(30, 40) + " -", "P down 4 " + at(30, 40) + " -", "P up 4 " + at(30, 40) + " -", "P down 4 " + at(30, 40) + " -",
					"P up 4 " + at(30, 40) + " -", "P down 5 " + at(30, 40) + " -", "P up 5 " + at(30, 40) + " -");
			add("the pointer leaves and enters", () -> {
				this.pusher.warp(30, 40);
				this.pusher.window(Sdl.EVENT_WINDOW_MOUSE_LEAVE);
				this.pusher.window(Sdl.EVENT_WINDOW_MOUSE_ENTER);
			}, "P move 0 " + at(30, 40) + " -", "P leave 0 " + at(30, 40) + " -", "P enter 0 " + at(30, 40) + " -");
			// the enter is handled before the motion that follows the warp: the position it reports is the one SDL keeps for the pointer
			// (SDL_GetMouseState), not the last motion the application has seen
			add("the pointer enters where SDL says it is, not where it was last seen", () -> {
				this.pusher.window(Sdl.EVENT_WINDOW_MOUSE_ENTER);
				this.pusher.warp(70, 100);
			}, "P enter 0 " + at(70, 100) + " -", "P move 0 " + at(70, 100) + " -");
			add("a key held is released when the focus goes", () -> {
				this.pusher.key(SdlInputRun.SC_A, NONE, true, false);
				this.pusher.window(Sdl.EVENT_WINDOW_FOCUS_LOST);
				this.pusher.key(SdlInputRun.SC_B, NONE, true, false);
			}, "K down CHARACTER U+0061 -", "K up CHARACTER U+0061 -");
			add("the focus comes back", () -> {
				this.pusher.window(Sdl.EVENT_WINDOW_FOCUS_GAINED);
				this.pusher.key(SdlInputRun.SC_B, NONE, true, false);
				this.pusher.key(SdlInputRun.SC_B, NONE, false, false);
			}, "K down CHARACTER U+0062 -", "K up CHARACTER U+0062 -");
			add("the pointer is grabbed", () -> this.context.grabPointerEvents(true, Vector2f.ZERO));
			addGrabbed("the grab is asked: relative motions, the recentring dropped", () -> {
				final boolean granted = this.context.isGrabPointerEvents();
				this.line("I the grab was granted by SDL: " + granted);
				if (!granted) {
					this.line("I SKIPPED: the driver refuses the relative mouse mode (the x11 run proves it)");
					this.skip = true;
					return;
				}
				this.pusher.motion(100, 100, 300, 200);
				this.pusher.motion(100, 100, 10, 5);
				this.pusher.motion(100, 100, -7, -3);
			}, "P move 0 -10.0,5.0 -", "P move 0 7.0,-3.0 -");
			addGrabbed("a grabbed window without the focus ignores the motions, the recentring that follows the focus is dropped", () -> {
				if (this.skip) {
					return;
				}
				this.pusher.window(Sdl.EVENT_WINDOW_FOCUS_LOST);
				this.pusher.motion(100, 100, 12, 8);
				this.pusher.window(Sdl.EVENT_WINDOW_FOCUS_GAINED);
				this.pusher.motion(100, 100, 320, 200);
				this.pusher.motion(100, 100, 4, 1);
			}, "P move 0 -4.0,1.0 -");
			add("a grab SDL refused changes nothing: the pointer is free and its positions absolute", () -> {
				if (this.skip) {
					if (this.context.isGrabPointerEvents()) {
						this.problems.add("the grab was refused by SDL, yet the window says it is grabbed");
					}
				} else {
					this.context.grabPointerEvents(false, Vector2f.ZERO);
				}
				this.pusher.motion(10, 20, 3, 3);
			}, "P move 0 " + at(10, 20) + " -");
			add("the grab is released", () -> this.context.grabPointerEvents(false, Vector2f.ZERO));
			add("absolute positions again", () -> this.pusher.motion(10, 20, 3, 3), "P move 0 " + at(10, 20) + " -");
		}

		/** The verdict once Gale.run returned. */
		boolean verdict() {
			if (this.pushing && this.checked != this.steps.size()) {
				this.problems.add(this.checked + " steps checked out of " + this.steps.size());
			}
			for (final String problem : this.problems) {
				System.out.println("FAIL " + problem);
			}
			return this.problems.isEmpty();
		}
	}

	/**
	 * @param args {@code push} or {@code x11}, then the file of the log
	 */
	public static void main(final String[] args) throws IOException {
		if (args.length != 2 || !(args[0].equals("push") || args[0].equals("x11"))) {
			System.out.println("usage: SdlInputRun push|x11 LOG_FILE");
			Runtime.getRuntime().halt(2);
		}
		Gale.init();
		try (PrintWriter log = new PrintWriter(Files.newBufferedWriter(Path.of(args[1]), StandardCharsets.UTF_8))) {
			final InputApplication application = new InputApplication(args[0].equals("push"), log);
			final int status = Gale.run(application, new String[0]);
			final boolean passed = status == 0 && application.verdict();
			if (status != 0) {
				System.out.println("FAIL Gale.run ended with " + status);
			}
			System.out.println(passed ? "sdl-input-run: PASS" : "sdl-input-run: FAIL");
			System.out.flush();
			log.flush();
			Runtime.getRuntime().halt(passed ? 0 : 1);
		}
	}
}
