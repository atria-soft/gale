package org.atriasoft.gale.render.gl;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.ffi.Gl;
import org.atriasoft.gale.render.gl.ffi.GlProcAddress;

/**
 * Not a unit test: what an OpenGL call costs, and whether a draw or a program change may be a critical call (doc/SDL_S5.md section 3.5,
 * lot S5.8; {@code tools/gl-device-check.sh} runs it). A critical downcall ({@code Linker.Option.critical(false)}) saves a few
 * nanoseconds and keeps the thread out of the safepoints of the JVM for the whole call, so it suits a call that is short and never waits:
 * a draw can compile a variant of a shader, or wait for the thread of the driver (llvmpipe, radeonsi), and then it holds back every
 * collection of the garbage. Three questions, one mode each:
 * <ul>
 * <li>{@code ns}: N draws of a pass of the render API, on a device whose short calls are critical and on one whose calls are not, the two
 * alternated and warmed up (the median of the rounds); then the raw {@code glDrawArrays} and {@code glUseProgram} as a normal handle and as
 * a critical one on the same program, the same way;</li>
 * <li>{@code ttsp-normal} and {@code ttsp-critical}: the raw draws for a few seconds while another thread asks the JVM for a safepoint every
 * millisecond (a thread dump), with the duration of every call recorded (the longest bounds the time a critical call keeps a safepoint
 * waiting); the script runs each with {@code -Xlog:safepoint} and reads the time to safepoint of the log.</li>
 * </ul>
 * The context is the one of an SDL3 window of the script (Xvfb and llvmpipe, never a real GPU). Prints the numbers, and exits 0.
 */
public final class GlDrawCost {
	private static final int WIDTH = 320;
	private static final int HEIGHT = 240;

	private GlDrawCost() {
	}

	/** A device with the one program, pipeline and triangle of the measure. */
	private static final class Scene implements AutoCloseable {
		private final GlDevice device;
		private final ShaderProgram program;
		private final ShaderProgram other;
		private final Pipeline pipeline;
		private final GpuBuffer vertices;
		private final UniformData draw;

		Scene(final boolean critical) {
			this.device = new GlDevice(SdlGlHarness.loader(), new GlStateCache(), critical);
			Uri.addLibrary("gale", Gale.class, "/resources/gale/");
			this.program = this.device.loadProgram(new Uri("DATA", "apicheck/color.vert", "gale"), new Uri("DATA", "apicheck/color.frag", "gale"));
			this.other = this.device.loadProgram(new Uri("DATA", "apicheck/textured.vert", "gale"), new Uri("DATA", "apicheck/textured.frag", "gale"));
			final VertexLayout colored = new VertexLayout(List.of(new VertexBinding(0, 28, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 0, VertexFormat.FLOAT4, 12)));
			this.pipeline = this.device.pipeline(new PipelineState(this.program, colored, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.OFF, BlendState.OPAQUE), "cost");
			// a triangle of a few pixels in the corner: the cost of the call, not the one of the raster
			final float[] triangle = { -1f, -1f, 0f, 1f, 0f, 0f, 1f, -0.98f, -1f, 0f, 1f, 0f, 0f, 1f, -1f, -0.98f, 0f, 1f, 0f, 0f, 1f };
			final java.lang.foreign.Arena arena = java.lang.foreign.Arena.ofAuto();
			final MemorySegment data = arena.allocate(4L * triangle.length, 4L);
			MemorySegment.copy(triangle, 0, data, ValueLayout.JAVA_FLOAT, 0L, triangle.length);
			this.vertices = this.device.createBuffer(new BufferDesc("triangle", 4L * triangle.length, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					data);
			this.draw = UniformData.forBinding(2, this.program.reflection().set(2).binding(0));
			this.draw.set(this.program.uniform("in_depthMap"), 1f, 0f);
			this.draw.set(this.program.uniform("in_tint"), 1f, 1f, 1f, 1f);
		}

		/** The device writes through its cache, which other devices on the context do not keep right: forget what it knew. */
		private void begin() {
			this.device.stateCache().forgetApiState();
		}

		private RenderPassEncoder open(final Frame frame) {
			final RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("cost",
					List.of(new ColorAttachment(frame.window().color(), LoadOp.CLEAR, StoreOp.STORE, Color.BLACK, null)), null, null));
			pass.setPipeline(this.pipeline);
			pass.setDrawUniforms(this.draw);
			pass.setVertexBuffer(0, this.vertices, 0);
			return pass;
		}

		/**
		 * N draws of a pass of the API.
		 * @return nanoseconds per draw
		 */
		double passDraws(final int draws) {
			begin();
			try (Frame frame = this.device.beginFrame(); RenderPassEncoder pass = open(frame)) {
				final long start = System.nanoTime();
				for (int i = 0; i < draws; i++) {
					pass.draw(3, 0);
				}
				return (double) (System.nanoTime() - start) / draws;
			}
		}

		/** Raw calls in the state of an open pass: the handles of the one kind or the other, loaded by the caller. */
		RawCalls raw(final boolean critical) {
			return new RawCalls(SdlGlHarness.loader(), critical, ((GlProgram) this.program).name(), ((GlProgram) this.other).name());
		}

		@Override
		public void close() {
			this.device.close();
		}
	}

	/** glDrawArrays and glUseProgram as plain downcalls, normal or critical, in fields (not constants, as the table of the device has them). */
	private static final class RawCalls {
		private final MethodHandle drawArrays;
		private final MethodHandle useProgram;
		private final MethodHandle enable;
		private final MethodHandle disable;
		private final int first;
		private final int second;

		RawCalls(final GlProcAddress loader, final boolean critical, final int first, final int second) {
			final Linker linker = Linker.nativeLinker();
			final Linker.Option[] options = critical ? new Linker.Option[] { Linker.Option.critical(false) } : new Linker.Option[0];
			this.drawArrays = linker.downcallHandle(loader.procAddress("glDrawArrays"),
					FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT), options);
			this.useProgram = linker.downcallHandle(loader.procAddress("glUseProgram"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT), options);
			// the state calls of the device (glEnable, glDisable): what glthread may queue behind draws, the reason they are not critical by default
			this.enable = linker.downcallHandle(loader.procAddress("glEnable"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT), options);
			this.disable = linker.downcallHandle(loader.procAddress("glDisable"), FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT), options);
			this.first = first;
			this.second = second;
		}

		void draw() {
			try {
				this.drawArrays.invokeExact(Gl.GL_TRIANGLES, 0, 3);
			} catch (final Throwable t) {
				throw new IllegalStateException(t);
			}
		}

		void state(final boolean on) {
			try {
				if (on) {
					this.enable.invokeExact(Gl.GL_SCISSOR_TEST);
				} else {
					this.disable.invokeExact(Gl.GL_SCISSOR_TEST);
				}
			} catch (final Throwable t) {
				throw new IllegalStateException(t);
			}
		}

		void use(final boolean one) {
			try {
				this.useProgram.invokeExact(one ? this.first : this.second);
			} catch (final Throwable t) {
				throw new IllegalStateException(t);
			}
		}
	}

	private static double median(final double[] values) {
		final double[] sorted = values.clone();
		Arrays.sort(sorted);
		return sorted[sorted.length / 2];
	}

	private static void ns(final int draws, final int rounds) {
		// the two devices share the one context of the window, each with its own state cache: fine for timing (each begin() forgets what the
		// cache knew), wrong for anything that would read the state back
		try (Scene normal = new Scene(false); Scene critical = new Scene(true)) {
			final double[] passNormal = new double[rounds];
			final double[] passCritical = new double[rounds];
			// warm up: the JIT compiles the pass path on each device
			for (int i = 0; i < 3; i++) {
				normal.passDraws(draws);
				critical.passDraws(draws);
			}
			for (int round = 0; round < rounds; round++) {
				// alternated, the first one swapping at each round
				if (round % 2 == 0) {
					passNormal[round] = normal.passDraws(draws);
					passCritical[round] = critical.passDraws(draws);
				} else {
					passCritical[round] = critical.passDraws(draws);
					passNormal[round] = normal.passDraws(draws);
				}
			}
			System.out.printf("pass of the API, %d draws: state calls normal %.1f ns per draw, critical %.1f ns per draw (median of %d rounds, all rounds %s | %s)%n",
					draws, median(passNormal), median(passCritical), rounds, fmt(passNormal), fmt(passCritical));
			// raw calls, in the state of an open pass of the device `normal`
			final RawCalls rawNormal = normal.raw(false);
			final RawCalls rawCritical = normal.raw(true);
			final double[] drawNormal = new double[rounds];
			final double[] drawCritical = new double[rounds];
			final double[] useNormal = new double[rounds];
			final double[] useCritical = new double[rounds];
			final double[] stateNormal = new double[rounds];
			final double[] stateCritical = new double[rounds];
			normal.begin();
			try (Frame frame = normal.device.beginFrame(); RenderPassEncoder pass = normal.open(frame)) {
				// the state of the draw is applied by the first draw of the pass: after it the raw draws repeat it
				pass.draw(3, 0);
				for (int i = 0; i < 3; i++) {
					rawLoop(rawNormal, draws);
					rawLoop(rawCritical, draws);
					useLoop(rawNormal, draws);
					useLoop(rawCritical, draws);
					stateLoop(rawNormal, draws);
					stateLoop(rawCritical, draws);
				}
				for (int round = 0; round < rounds; round++) {
					final boolean swap = round % 2 == 1;
					drawNormal[round] = swap ? Double.NaN : rawLoop(rawNormal, draws);
					drawCritical[round] = rawLoop(rawCritical, draws);
					if (swap) {
						drawNormal[round] = rawLoop(rawNormal, draws);
					}
					useNormal[round] = swap ? Double.NaN : useLoop(rawNormal, draws);
					useCritical[round] = useLoop(rawCritical, draws);
					if (swap) {
						useNormal[round] = useLoop(rawNormal, draws);
					}
					stateNormal[round] = swap ? Double.NaN : stateLoop(rawNormal, draws);
					stateCritical[round] = stateLoop(rawCritical, draws);
					if (swap) {
						stateNormal[round] = stateLoop(rawNormal, draws);
					}
				}
				// the program in use is the first one again, as the pass left it
				rawNormal.use(true);
			}
			System.out.printf("raw glDrawArrays, %d draws: normal %.1f ns, critical %.1f ns per call (median of %d rounds)%n", draws,
					median(drawNormal), median(drawCritical), rounds);
			System.out.printf("raw glUseProgram, %d switches: normal %.1f ns, critical %.1f ns per call (median of %d rounds)%n", draws,
					median(useNormal), median(useCritical), rounds);
			System.out.printf("raw glEnable/glDisable, %d switches: normal %.1f ns, critical %.1f ns per call (median of %d rounds)%n", draws,
					median(stateNormal), median(stateCritical), rounds);
		}
	}

	private static String fmt(final double[] values) {
		final StringBuilder out = new StringBuilder("[");
		for (int i = 0; i < values.length; i++) {
			out.append(i == 0 ? "" : " ").append(String.format("%.0f", values[i]));
		}
		return out.append(']').toString();
	}

	private static double rawLoop(final RawCalls calls, final int draws) {
		final long start = System.nanoTime();
		for (int i = 0; i < draws; i++) {
			calls.draw();
		}
		return (double) (System.nanoTime() - start) / draws;
	}

	/** glEnable and glDisable alternated, the scissor test left disabled (the raw draws of the measure do not need it). */
	private static double stateLoop(final RawCalls calls, final int switches) {
		final long start = System.nanoTime();
		for (int i = 0; i < switches; i++) {
			calls.state((i & 1) == 0);
		}
		final double result = (double) (System.nanoTime() - start) / switches;
		calls.state(false);
		return result;
	}

	private static double useLoop(final RawCalls calls, final int switches) {
		final long start = System.nanoTime();
		for (int i = 0; i < switches; i++) {
			calls.use((i & 1) == 0);
		}
		return (double) (System.nanoTime() - start) / switches;
	}

	/**
	 * The raw draws for a while with a thread that asks for a safepoint every millisecond, every call timed.
	 * @param critical whether the draws are critical calls
	 * @param seconds how long
	 */
	private static void ttsp(final boolean critical, final int seconds) {
		try (Scene scene = new Scene(false)) {
			final RawCalls calls = scene.raw(critical);
			final AtomicBoolean stop = new AtomicBoolean();
			final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
			final Thread pusher = new Thread(() -> {
				while (!stop.get()) {
					// a thread dump is a VM operation: it needs a safepoint, and waits for the threads in a critical call
					threads.dumpAllThreads(false, false);
					try {
						Thread.sleep(1);
					} catch (final InterruptedException e) {
						return;
					}
				}
			}, "safepoint-pusher");
			pusher.setDaemon(true);
			scene.begin();
			final long[] durations = new long[2_000_000];
			int count = 0;
			try (Frame frame = scene.device.beginFrame(); RenderPassEncoder pass = scene.open(frame)) {
				pass.draw(3, 0);
				for (int i = 0; i < 20000; i++) {
					calls.draw();
				}
				pusher.start();
				final long end = System.nanoTime() + seconds * 1_000_000_000L;
				while (System.nanoTime() < end && count < durations.length) {
					final long start = System.nanoTime();
					calls.draw();
					durations[count++] = System.nanoTime() - start;
				}
				stop.set(true);
			}
			final long[] sorted = Arrays.copyOf(durations, count);
			Arrays.sort(sorted);
			System.out.printf("ttsp %s: %d raw glDrawArrays in %d s with a safepoint asked every ms: call duration p50 %d ns, p99 %d ns, p99.9 %d ns, max %d ns%n",
					critical ? "critical" : "normal", count, seconds, sorted[count / 2], sorted[(int) (count * 0.99)], sorted[(int) (count * 0.999)],
					sorted[count - 1]);
		}
	}

	/**
	 * Run the measure.
	 * @param args {@code ns} (default), {@code ttsp-normal} or {@code ttsp-critical}
	 */
	public static void main(final String[] args) {
		final String mode = args.length > 0 ? args[0] : "ns";
		final int draws = Integer.getInteger("gale.drawcost.draws", 20000);
		final int rounds = Integer.getInteger("gale.drawcost.rounds", 9);
		final int seconds = Integer.getInteger("gale.drawcost.seconds", 5);
		final int code = SdlGlHarness.run("gl draw cost", GlDrawCost.WIDTH, GlDrawCost.HEIGHT, 300_000, () -> {
			switch (mode) {
			case "ns" -> ns(draws, rounds);
			case "ttsp-normal" -> ttsp(false, seconds);
			case "ttsp-critical" -> ttsp(true, seconds);
			default -> throw new IllegalArgumentException("mode " + mode + ": ns, ttsp-normal or ttsp-critical");
			}
		});
		System.out.flush();
		Runtime.getRuntime().halt(code == 0 ? 0 : 1);
	}
}
