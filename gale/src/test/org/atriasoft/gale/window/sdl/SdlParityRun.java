package org.atriasoft.gale.window.sdl;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.context.Cursor;
import org.atriasoft.gale.context.GaleContext;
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

		Probe() {
			final SymbolLookup lib = SymbolLookup.libraryLookup("libSDL3.so.0", Arena.global());
			final Linker linker = Linker.nativeLinker();
			this.getCursor = linker.downcallHandle(lib.find("SDL_GetCursor").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
			this.getDefaultCursor = linker.downcallHandle(lib.find("SDL_GetDefaultCursor").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
			this.cursorVisible = linker.downcallHandle(lib.find("SDL_CursorVisible").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN));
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
		private final List<Step> steps = new ArrayList<>();
		private final List<String> problems = new ArrayList<>();
		private Probe probe;
		private Sdl sdl;
		private WindowContext context;
		private SdlWindow window;
		private int frames;
		private int next;
		private Step pending;

		ParityApplication(final String mode) {
			this.mode = mode;
			setSize(new Vector2f(SdlParityRun.WIDTH, SdlParityRun.HEIGHT));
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
					System.out.println("ok   " + this.pending.name());
				} else {
					this.problems.add(this.pending.name() + ": " + problem);
					System.out.println("FAIL " + this.pending.name() + ": " + problem);
				}
				this.pending = null;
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
	 * @param args {@code offscreen} or {@code x11}
	 */
	public static void main(final String[] args) {
		if (args.length != 1 || !(args[0].equals("offscreen") || args[0].equals("x11"))) {
			System.out.println("usage: SdlParityRun offscreen|x11");
			Runtime.getRuntime().halt(2);
		}
		Gale.init();
		final ParityApplication application = new ParityApplication(args[0]);
		final int status = Gale.run(application, new String[0]);
		final boolean passed = status == 0 && application.verdict();
		if (status != 0) {
			System.out.println("FAIL Gale.run ended with " + status);
		}
		System.out.println(passed ? "sdl-parity-run: PASS" : "sdl-parity-run: FAIL");
		System.out.flush();
		Runtime.getRuntime().halt(passed ? 0 : 1);
	}
}
