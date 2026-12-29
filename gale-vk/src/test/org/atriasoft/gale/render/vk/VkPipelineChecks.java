package org.atriasoft.gale.render.vk;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendFactor;
import org.atriasoft.gale.render.BlendOp;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorMask;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.PassFormats;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderSettings;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;

/**
 * The checks of lot R6.4 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9): the programs and pipelines of a
 * {@link VkRenderDevice} on lavapipe. litShadow and the native twins of apicheck (their outputs built by the script into the
 * class path) loaded, their layouts interned; their VkPipelines made in two dispositions of pass (the window, an off-screen
 * target), shared by the states that differ by dynamic states alone; a legacy program refused; the pipelines of a program
 * destroyed with it two frames later; the disk cache written at the close, read back by a second device (the creation feedback
 * says what came from it), a cache of another device ignored, written every 64 pipelines, off when asked. Each on a device of its
 * own.
 */
final class VkPipelineChecks {
	/** The pipelines of the five programs in the two dispositions. */
	private static final int PER_RUN = 10;

	/** The five programs of the check, with a state each. */
	record Programs(List<ShaderProgram> programs, List<PipelineState> states) {
	}

	private VkPipelineChecks() {
	}

	/** A check on a device of its own, its pipeline cache in a folder (null: off), closed after it. */
	@FunctionalInterface
	private interface OnDevice {
		void run(final VkRenderDevice render) throws Exception;
	}

	private static VkRenderDevice makeDevice(final VulkanInstance instance, final GpuInfo gpu, final Path cache) {
		final VulkanDevice device = new VulkanDevice(instance, gpu, false);
		try {
			final VkRenderDevice render = new VkRenderDevice(device, false, cache);
			render.setWindowSize(64, 48);
			return render;
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
	}

	private static void onDevice(final VulkanInstance instance, final GpuInfo gpu, final Path cache, final OnDevice check) throws Exception {
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkPipelineChecks.makeDevice(instance, gpu, cache);
		try {
			check.run(render);
		} finally {
			render.close();
		}
		VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects left");
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore, "open devices: " + instance.openDevices());
	}

	/**
	 * Run the checks.
	 * @param instance the instance
	 * @param gpu the device chosen
	 */
	static void run(final VulkanInstance instance, final GpuInfo gpu) {
		Gale.init();
		final VkDebugMessenger messenger = instance.messenger();
		final int from = messenger == null ? 0 : VkDeviceSmoke.problemCount(messenger);
		VkDeviceSmoke.check("R6.4 litShadow and the four native programs of apicheck loaded: 10 modules, 5 set layouts and 4 pipeline layouts (interned)",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::programsLoaded));
		VkDeviceSmoke.check("R6.4 a legacy program (GLSL 400) refused, naming SHADER_LINT.md; nothing made",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::legacyRefused));
		VkDeviceSmoke.check("R6.4 the five programs in two pass layouts (window, off-screen target): 10 VkPipelines, shared by dynamic-only variants",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::twoPassLayouts));
		VkDeviceSmoke.check("a pipeline in six pass layouts: six VkPipelines, each found again from a new equal layout (the last four remembered by the "
				+ "pipeline, the older ones by the key of the program), none made twice",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::sixPassLayouts));
		VkDeviceSmoke.check("the pipelines compiled ahead (RenderDevice.prepare): each found by its first use, none made twice, a refused layout refused at once",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::preparedAhead));
		VkDeviceSmoke.check("the pipelines compiled ahead that no draw asks for: they go with their program, and with the device",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::preparedForNothing));
		VkDeviceSmoke.check("R6.4 destroyLater of a program: its pipelines destroyed with it, its VkPipelines two frames later",
				() -> VkPipelineChecks.onDevice(instance, gpu, null, VkPipelineChecks::destroyedWithProgram));
		VkDeviceSmoke.check("R6.4 the disk cache: written at the close, read back by a second device, another device's file ignored then rewritten",
				() -> VkPipelineChecks.diskCache(instance, gpu));
		VkDeviceSmoke.check("R6.4 the disk cache written every 64 pipelines made, at the end of the frame by its own thread, never by a creation, then at the close",
				() -> VkPipelineChecks.savedEvery64(instance, gpu));
		VkDeviceSmoke.check("R6.4 a VkPipelineCache that cannot be made: the data dropped then the cache gone, the pipelines made all the same, one log line each",
				() -> VkPipelineChecks.cacheCreationFails(instance, gpu));
		VkDeviceSmoke.check("R6.4 the cache off: no VkPipelineCache, nothing written (-Dgale.vk.pipelineCache=off wins over the folder of the application)",
				() -> VkPipelineChecks.cacheOff(instance, gpu));
		if (messenger != null) {
			VkDeviceSmoke.check("R6.4 0 validation message (synchronization included) from the programs and pipelines", () -> {
				final List<String> found = VkDeviceSmoke.unexpected(messenger, from);
				VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
			});
		}
	}

	private static Uri data(final String path) {
		return new Uri("DATA", path, "gale");
	}

	/** The window of the device: BGRA8 + DEPTH24 at closestSupportedSamples(4) (RENDER_VULKAN.md section 9.1, R6.3). */
	private static PassLayout window(final VkRenderDevice render) {
		return new PassLayout(List.of(VkRenderDevice.WINDOW_FORMAT), TextureFormat.DEPTH24, render.capabilities().closestSupportedSamples(VkRenderDevice.WINDOW_SAMPLES));
	}

	/** An off-screen target: RGBA16F + DEPTH32F, one sample. */
	private static PassLayout offScreen() {
		return new PassLayout(List.of(TextureFormat.RGBA16F), TextureFormat.DEPTH32F, 1);
	}

	/** Positions (12 bytes) and texture coordinates (8) interleaved. */
	private static final VertexLayout TEXTURED = new VertexLayout(List.of(new VertexBinding(0, 20, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12)));

	/** litShadow, color, textured, depth (textured.vert + depth.frag), shadow (textured.vert + shadow.frag), a state each. */
	static Programs load(final VkRenderDevice render) {
		final ShaderProgram lit = render.loadProgram(VkPipelineChecks.data("sample/litShadow.vert"), VkPipelineChecks.data("sample/litShadow.frag"));
		final ShaderProgram color = render.loadProgram(VkPipelineChecks.data("apicheck/native/color.vert"), VkPipelineChecks.data("apicheck/native/color.frag"));
		final ShaderProgram textured = render.loadProgram(VkPipelineChecks.data("apicheck/native/textured.vert"),
				VkPipelineChecks.data("apicheck/native/textured.frag"));
		final ShaderProgram depth = render.loadProgram(VkPipelineChecks.data("apicheck/native/textured.vert"), VkPipelineChecks.data("apicheck/native/depth.frag"));
		final ShaderProgram shadow = render.loadProgram(VkPipelineChecks.data("apicheck/native/textured.vert"), VkPipelineChecks.data("apicheck/native/shadow.frag"));
		// litShadow: three streams (position, uv, normal); color: a position and an 8-bit colour, per instance for the colour
		final VertexLayout litLayout = new VertexLayout(List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 8, false), new VertexBinding(2, 12, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 1, VertexFormat.FLOAT2, 0),
						new VertexAttribute(2, 2, VertexFormat.FLOAT3, 0)));
		final VertexLayout colorLayout = new VertexLayout(List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 4, true)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 1, VertexFormat.UNORM8X4, 0)));
		final boolean wireframe = render.capabilities().wireframe();
		final float lineWidth = render.capabilities().wideLines() ? 2f : 1f;
		final BlendState rgbOnly = new BlendState(true, BlendFactor.ONE, BlendFactor.ONE, BlendOp.MAX, BlendFactor.ZERO, BlendFactor.ONE, BlendOp.ADD,
				new ColorMask(true, true, true, false));
		final List<PipelineState> states = List.of(
				new PipelineState(lit, litLayout, Topology.TRIANGLES, new RasterState(CullMode.BACK, FrontFace.CCW, PolygonMode.FILL, new DepthBias(1f, 1f, 0f), 1f),
						DepthState.LESS_WRITE, BlendState.OPAQUE),
				new PipelineState(color, colorLayout, Topology.TRIANGLE_STRIP, RasterState.DEFAULT, DepthState.LEQUAL_READ, BlendState.ALPHA),
				new PipelineState(textured, VkPipelineChecks.TEXTURED, Topology.TRIANGLE_FAN, RasterState.DEFAULT, DepthState.OFF, BlendState.CONSTANT_ALPHA),
				new PipelineState(depth, VkPipelineChecks.TEXTURED, Topology.TRIANGLES,
						new RasterState(CullMode.FRONT, FrontFace.CW, wireframe ? PolygonMode.LINE : PolygonMode.FILL, DepthBias.NONE, lineWidth), DepthState.OFF,
						BlendState.ADDITIVE),
				new PipelineState(shadow, VkPipelineChecks.TEXTURED, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF, rgbOnly));
		return new Programs(List.of(lit, color, textured, depth, shadow), states);
	}

	/** The pipelines of the five states in both dispositions; their handles. */
	static List<Long> specialiseAll(final VkRenderDevice render, final Programs programs) {
		final List<Long> handles = new ArrayList<>();
		for (final PipelineState state : programs.states()) {
			final VulkanPipeline pipeline = (VulkanPipeline) render.pipeline(state, "check " + state.program().label());
			handles.add(render.pipelines().specialise(pipeline, VkPipelineChecks.window(render)));
			handles.add(render.pipelines().specialise(pipeline, VkPipelineChecks.offScreen()));
		}
		return handles;
	}

	private static void programsLoaded(final VkRenderDevice render) {
		final Programs programs = VkPipelineChecks.load(render);
		for (final ShaderProgram program : programs.programs()) {
			VkDeviceSmoke.require(program.reflection().dialect() == ShaderDialect.NATIVE, program.label() + " is not native");
			final VulkanProgram own = (VulkanProgram) program;
			VkDeviceSmoke.require(own.vertexModule() != 0 && own.fragmentModule() != 0, program.label() + ": no module");
		}
		VkDeviceSmoke.require(render.liveObjectCount() == 5, render.liveObjectCount() + " objects, 5 programs expected");
		final VkLayouts layouts = render.pipelines().layouts();
		VkDeviceSmoke.require(layouts.setLayoutCount() == 5 && layouts.pipelineLayoutCount() == 4,
				layouts.setLayoutCount() + " set layouts and " + layouts.pipelineLayoutCount() + " pipeline layouts, 5 and 4 expected");
		final VkLayouts.ProgramLayout textured = ((VulkanProgram) programs.programs().get(2)).layout();
		final VkLayouts.ProgramLayout depth = ((VulkanProgram) programs.programs().get(3)).layout();
		final VkLayouts.ProgramLayout color = ((VulkanProgram) programs.programs().get(1)).layout();
		final VkLayouts.ProgramLayout lit = ((VulkanProgram) programs.programs().get(0)).layout();
		VkDeviceSmoke.require(textured == depth, "textured and depth do not share their layout");
		VkDeviceSmoke.require(color.set(2) == lit.set(2), "the Draw ring block of color and litShadow are not one set layout");
		VkDeviceSmoke.require(color.set(0) == textured.set(0) && color.set(0) != lit.set(0), "the empty set 0 is not shared");
		VkDeviceSmoke.require(render.pipelines().compiled() == 0, "a pipeline made before its first pass");
		System.out.println("  " + layouts.setLayoutCount() + " set layouts, " + layouts.pipelineLayoutCount() + " pipeline layouts for 5 programs");
	}

	private static void legacyRefused(final VkRenderDevice render) {
		try {
			render.loadProgram(VkPipelineChecks.data("apicheck/color.vert"), VkPipelineChecks.data("apicheck/color.frag"));
			throw new IllegalStateException("a legacy program was loaded");
		} catch (final RenderException e) {
			VkDeviceSmoke.require(e.getMessage().contains("GLSL 400") && e.getMessage().contains("SHADER_LINT.md") && e.getMessage().contains("native shaders only"),
					"the message: " + e.getMessage());
			System.out.println("  " + e.getMessage());
		}
		VkDeviceSmoke.require(render.liveObjectCount() == 0 && render.pipelines().layouts().setLayoutCount() == 0, "something was made");
	}

	private static void twoPassLayouts(final VkRenderDevice render) {
		final Programs programs = VkPipelineChecks.load(render);
		final List<Long> handles = VkPipelineChecks.specialiseAll(render, programs);
		VkDeviceSmoke.require(new HashSet<>(handles).size() == VkPipelineChecks.PER_RUN && !handles.contains(0L), "handles " + handles);
		VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN, render.pipelines().compiled() + " made");
		VkDeviceSmoke.require(VkPipelineChecks.specialiseAll(render, programs).equals(handles), "a second pass did not find the same VkPipelines");
		VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN, "made again: " + render.pipelines().compiled());
		// the same state: the same pipeline of the API, the first label kept
		final PipelineState litState = programs.states().get(0);
		final Pipeline first = render.pipeline(litState, "check " + litState.program().label());
		VkDeviceSmoke.require(render.pipeline(new PipelineState(litState.program(), litState.vertexLayout(), litState.topology(), litState.raster(), litState.depth(),
				litState.blend()), "another label") == first && first.label().startsWith("check "), "the cache of the pipelines of the API");
		// differs by dynamic states alone (no culling, no depth, no bias): another pipeline of the API, the same VkPipelines
		final VulkanPipeline dynamicOnly = (VulkanPipeline) render.pipeline(new PipelineState(litState.program(), litState.vertexLayout(), litState.topology(),
				RasterState.DEFAULT, DepthState.OFF, litState.blend()), "lit, dynamic variant");
		VkDeviceSmoke.require(dynamicOnly != first && dynamicOnly.id() != first.id(), "the variant is the same pipeline of the API");
		VkDeviceSmoke.require(render.pipelines().specialise(dynamicOnly, VkPipelineChecks.window(render)) == handles.get(0)
				&& render.pipelines().specialise(dynamicOnly, VkPipelineChecks.offScreen()) == handles.get(1), "the dynamic variant made its own VkPipeline");
		VkDeviceSmoke.require(!dynamicOnly.dynamic().depthTest() && ((VulkanPipeline) first).dynamic().depthTest() && ((VulkanPipeline) first).dynamic().depthBias(),
				"the dynamic values");
		// differs by its blending: a VkPipeline of its own
		final VulkanPipeline blended = (VulkanPipeline) render.pipeline(new PipelineState(litState.program(), litState.vertexLayout(), litState.topology(),
				litState.raster(), litState.depth(), BlendState.ALPHA), "lit, blended");
		final long blendedHandle = render.pipelines().specialise(blended, VkPipelineChecks.window(render));
		VkDeviceSmoke.require(!handles.contains(blendedHandle) && render.pipelines().compiled() == VkPipelineChecks.PER_RUN + 1, "the blended variant");
		VkDeviceSmoke.require(((VulkanProgram) litState.program()).pipelineCount() == 3, ((VulkanProgram) litState.program()).pipelineCount() + " VkPipelines for litShadow");
		// a disposition the device cannot draw into
		try {
			render.pipelines().specialise(blended, new PassLayout(List.of(TextureFormat.RGBA8), null, 64));
			throw new IllegalStateException("64 samples were accepted");
		} catch (final IllegalArgumentException expected) {
			// refused before Vulkan
		}
		VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN + 1, "made for a refused layout");
		System.out.println("  " + render.pipelines().compiled() + " VkPipelines for " + render.pipelines().pipelineCount() + " pipelines of the API in "
				+ VkPipelineChecks.window(render) + " and " + VkPipelineChecks.offScreen() + "; creation feedback on " + render.pipelines().feedbacks());
	}

	/** Asks for the pipelines of the five states in both dispositions. */
	static void prepareAll(final VkRenderDevice render, final Programs programs) {
		for (final PipelineState state : programs.states()) {
			final Pipeline pipeline = render.pipeline(state, "check " + state.program().label());
			for (final PassLayout pass : List.of(VkPipelineChecks.window(render), VkPipelineChecks.offScreen())) {
				render.prepare(pipeline, new PassFormats(pass.colors(), pass.depth(), pass.samples()));
			}
		}
	}

	private static void preparedAhead(final VkRenderDevice render) throws Exception {
		final Programs programs = VkPipelineChecks.load(render);
		final long start = System.nanoTime();
		VkPipelineChecks.prepareAll(render, programs);
		VkPipelineChecks.prepareAll(render, programs);
		final long asked = System.nanoTime();
		VkDeviceSmoke.require(render.pipelines().compiled() == 0, "counted before their use");
		for (final ShaderProgram program : programs.programs()) {
			VkDeviceSmoke.require(((VulkanProgram) program).pipelineCount() == 0, "given before their use");
		}
		Thread.sleep(200);
		final long before = System.nanoTime();
		final List<Long> handles = VkPipelineChecks.specialiseAll(render, programs);
		final long used = System.nanoTime();
		VkDeviceSmoke.require(new HashSet<>(handles).size() == VkPipelineChecks.PER_RUN && !handles.contains(0L), "handles " + handles);
		VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN && render.pipelines().ahead() == VkPipelineChecks.PER_RUN,
				render.pipelines().compiled() + " made, " + render.pipelines().ahead() + " ahead");
		VkPipelineChecks.prepareAll(render, programs);
		VkDeviceSmoke.require(VkPipelineChecks.specialiseAll(render, programs).equals(handles) && render.pipelines().compiled() == VkPipelineChecks.PER_RUN,
				"made again");
		try {
			render.prepare(render.pipeline(programs.states().get(0), "lit"), new PassFormats(List.of(TextureFormat.RGBA8), null, 64));
			throw new IllegalStateException("64 samples were accepted");
		} catch (final IllegalArgumentException expected) {
			// refused before Vulkan
		}
		System.out.printf("  10 VkPipelines asked for in %.2f ms, found at their first use in %.2f ms%n", (asked - start) / 1e6, (used - before) / 1e6);
	}

	private static void preparedForNothing(final VkRenderDevice render) {
		final Programs programs = VkPipelineChecks.load(render);
		VkPipelineChecks.prepareAll(render, programs);
		render.beginFrame().close();
		// some wait for a thread, some are being compiled: the program waits for these before its modules go
		render.destroyLater(programs.programs().get(0));
		for (int i = 0; i < 3; i++) {
			render.beginFrame().close();
		}
		VkDeviceSmoke.require(render.pendingDestroyCount() == 0 && render.pipelines().compiled() == 0, render.pendingDestroyCount() + " pending");
		// the others go with the device, closed after this check
	}

	private static void sixPassLayouts(final VkRenderDevice render) {
		final Programs programs = VkPipelineChecks.load(render);
		final VulkanPipeline lit = (VulkanPipeline) render.pipeline(programs.states().get(0), "lit");
		final List<TextureFormat> colors = List.of(TextureFormat.RGBA8, TextureFormat.BGRA8, TextureFormat.RGBA16F);
		final List<TextureFormat> depths = List.of(TextureFormat.DEPTH32F, TextureFormat.DEPTH16);
		final List<Long> handles = new ArrayList<>();
		for (final TextureFormat depth : depths) {
			for (final TextureFormat color : colors) {
				handles.add(render.pipelines().specialise(lit, new PassLayout(List.of(color), depth, 1)));
			}
		}
		VkDeviceSmoke.require(new HashSet<>(handles).size() == 6 && !handles.contains(0L) && render.pipelines().compiled() == 6,
				"handles " + handles + ", " + render.pipelines().compiled() + " made");
		// the pipeline remembers the last four directly (the program's key map would answer for the others as well)
		final PassLayout[] layouts = new PassLayout[6];
		int slot = 0;
		for (final TextureFormat depth : depths) {
			for (final TextureFormat color : colors) {
				layouts[slot++] = new PassLayout(List.of(color), depth, 1);
			}
		}
		for (int i = 0; i < layouts.length; i++) {
			final long remembered = lit.specialised(layouts[i]);
			if (i < 2) {
				VkDeviceSmoke.require(remembered == 0L, "layout " + i + " should have been evicted, got " + remembered);
			} else {
				VkDeviceSmoke.require(remembered == handles.get(i), "layout " + i + " should be remembered as " + handles.get(i) + ", got " + remembered);
			}
		}
		// the first two left the memory of the pipeline (four places): the program finds them by their key
		for (int round = 0; round < 2; round++) {
			int index = 0;
			for (final TextureFormat depth : depths) {
				for (final TextureFormat color : colors) {
					final long again = render.pipelines().specialise(lit, new PassLayout(List.of(color), depth, 1));
					VkDeviceSmoke.require(again == handles.get(index), color + " + " + depth + ": " + again + " instead of " + handles.get(index));
					index++;
				}
			}
		}
		VkDeviceSmoke.require(render.pipelines().compiled() == 6 && ((VulkanProgram) lit.program()).pipelineCount() == 6,
				"made again: " + render.pipelines().compiled());
	}

	private static void destroyedWithProgram(final VkRenderDevice render) {
		final Programs programs = VkPipelineChecks.load(render);
		VkPipelineChecks.specialiseAll(render, programs);
		final int live = render.liveObjectCount();
		VkDeviceSmoke.require(live == 10, live + " objects: 5 programs and 5 pipelines expected");
		final ShaderProgram lit = programs.programs().get(0);
		final VulkanPipeline litPipeline = (VulkanPipeline) render.pipeline(programs.states().get(0), "lit");
		render.beginFrame().close();
		render.destroyLater(lit);
		VkDeviceSmoke.require(lit.isDestroyed() && litPipeline.isDestroyed(), "the pipeline of the program is not destroyed with it");
		VkDeviceSmoke.require(render.pipelines().pipelineCount() == 4, render.pipelines().pipelineCount() + " pipelines cached");
		try {
			render.pipelines().specialise(litPipeline, VkPipelineChecks.window(render));
			throw new IllegalStateException("a destroyed pipeline was specialised");
		} catch (final IllegalStateException expected) {
			if (!expected.getMessage().contains("destroyed")) {
				throw expected;
			}
		}
		try {
			render.pipeline(programs.states().get(0), "again");
			throw new IllegalStateException("a pipeline of a destroyed program was made");
		} catch (final IllegalStateException expected) {
			// refused
		}
		render.beginFrame().close();
		VkDeviceSmoke.require(render.liveObjectCount() == live && render.pendingDestroyCount() == 2, "destroyed at n + 1: " + render.liveObjectCount() + " alive, "
				+ render.pendingDestroyCount() + " pending");
		render.beginFrame().close();
		VkDeviceSmoke.require(render.liveObjectCount() == live - 2 && render.pendingDestroyCount() == 0, "not destroyed at n + 2: " + render.liveObjectCount()
				+ " alive, " + render.pendingDestroyCount() + " pending");
		// a pipeline alone: the VkPipelines stay with the program, the others of the same key find them
		final VulkanPipeline color = (VulkanPipeline) render.pipeline(programs.states().get(1), "color");
		final long handle = render.pipelines().specialise(color, VkPipelineChecks.window(render));
		render.destroyLater(color);
		final VulkanPipeline colorAgain = (VulkanPipeline) render.pipeline(programs.states().get(1), "color again");
		VkDeviceSmoke.require(colorAgain != color && render.pipelines().specialise(colorAgain, VkPipelineChecks.window(render)) == handle,
				"the VkPipeline of the program is not found again");
	}

	/** A fresh folder for a cache. */
	private static Path folder() throws IOException {
		return Files.createTempDirectory("gale-vk-pipeline-cache");
	}

	private static void delete(final Path folder) throws IOException {
		try (Stream<Path> paths = Files.walk(folder)) {
			for (final Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
				Files.delete(path);
			}
		}
	}

	private static List<Path> files(final Path folder) throws IOException {
		try (Stream<Path> paths = Files.list(folder)) {
			return paths.sorted().toList();
		}
	}

	/** What one run of the device made: VkPipelines, those the driver says came from the cache, bytes read and written. */
	private record Run(int compiled, int hits, int feedbacks, long loaded, String ignored, long saved, Path file) {
	}

	private static Run cacheRun(final VulkanInstance instance, final GpuInfo gpu, final Path folder) throws Exception {
		final Run[] run = new Run[1];
		final VkRenderDevice[] device = new VkRenderDevice[1];
		VkPipelineChecks.onDevice(instance, gpu, folder, render -> {
			device[0] = render;
			VkPipelineChecks.specialiseAll(render, VkPipelineChecks.load(render));
			VkDeviceSmoke.require(render.pipelines().cache().saves() == 0, "written before the close");
		});
		final VkPipelines pipelines = device[0].pipelines();
		final VkPipelineCache cache = pipelines.cache();
		run[0] = new Run(pipelines.compiled(), pipelines.cacheHits(), pipelines.feedbacks(), cache.loadedBytes(), cache.ignored(), cache.savedBytes(), cache.file());
		VkDeviceSmoke.require(cache.saves() == 1 && Files.size(cache.file()) == cache.savedBytes(), "the close wrote " + cache.saves() + " times");
		VkDeviceSmoke.require(VkPipelineChecks.files(folder).equals(List.of(cache.file())), "the folder holds " + VkPipelineChecks.files(folder));
		return run[0];
	}

	private static void diskCache(final VulkanInstance instance, final GpuInfo gpu) throws Exception {
		final Path folder = VkPipelineChecks.folder();
		try {
			final Run first = VkPipelineChecks.cacheRun(instance, gpu, folder);
			VkDeviceSmoke.require(first.loaded() == 0 && first.ignored() == null, "a fresh folder gave " + first.loaded() + " bytes");
			VkDeviceSmoke.require(first.compiled() == VkPipelineChecks.PER_RUN && first.hits() == 0, "first run: " + first);
			VkDeviceSmoke.require(first.file().getFileName().toString().matches("[0-9a-f]{32}\\.bin"), "file " + first.file());
			final byte[] written = Files.readAllBytes(first.file());
			VkDeviceSmoke.require(written.length >= PipelineCacheFiles.HEADER_BYTES, written.length + " bytes written");
			System.out.println("  run 1: " + first.compiled() + " VkPipelines compiled, " + first.hits() + " from the cache (feedback on " + first.feedbacks() + "), "
					+ first.saved() + " bytes written to " + first.file().getFileName());

			// a temporary file a killed write left, two hours old: deleted when the cache is opened (cacheRun requires the folder to hold the file alone)
			final Path stale = Files.createFile(folder.resolve(first.file().getFileName() + "4242.tmp"));
			Files.setLastModifiedTime(stale, FileTime.from(Instant.now().minus(Duration.ofHours(2))));
			final Run second = VkPipelineChecks.cacheRun(instance, gpu, folder);
			VkDeviceSmoke.require(!Files.exists(stale), "the stale temporary file stays");
			VkDeviceSmoke.require(second.ignored() == null && second.loaded() == written.length, "second run: read " + second.loaded() + " of " + written.length
					+ " bytes" + (second.ignored() == null ? "" : ", ignored: " + second.ignored()));
			VkDeviceSmoke.require(second.compiled() == VkPipelineChecks.PER_RUN, "second run: " + second);
			// a driver that says it took some from the cache must take them all (lavapipe says none: its feedback has VALID alone)
			VkDeviceSmoke.require(second.hits() == 0 || second.hits() == VkPipelineChecks.PER_RUN, "second run: " + second.hits() + " of " + VkPipelineChecks.PER_RUN
					+ " from the cache");
			System.out.println("  run 2: " + second.loaded() + " bytes read back (header of this device), " + second.compiled() + " VkPipelines made, "
					+ second.hits() + " from the cache by the creation feedback (" + (second.feedbacks() == 0 ? "the driver gives no feedback"
							: second.hits() == 0 ? "the driver reports no cache hit" : "VALID on " + second.feedbacks()) + "), " + second.saved() + " bytes written");

			// the file of another device (its vendor changed): ignored, said, then written anew for this one
			final byte[] other = written.clone();
			final ByteBuffer header = ByteBuffer.wrap(other).order(ByteOrder.LITTLE_ENDIAN);
			header.putInt(8, header.getInt(8) ^ 0x5a5a);
			Files.write(first.file(), other);
			final Run third = VkPipelineChecks.cacheRun(instance, gpu, folder);
			VkDeviceSmoke.require(third.loaded() == 0 && third.ignored() != null && third.ignored().contains("vendor"), "another device's file: " + third);
			VkDeviceSmoke.require(third.compiled() == VkPipelineChecks.PER_RUN && third.hits() == 0, "third run: " + third);
			final Run fourth = VkPipelineChecks.cacheRun(instance, gpu, folder);
			VkDeviceSmoke.require(fourth.ignored() == null && fourth.loaded() > 0, "the file was not written anew: " + fourth);
			System.out.println("  run 3: another device's file ignored (" + third.ignored() + "), written anew; run 4 read it");
		} finally {
			VkPipelineChecks.delete(folder);
		}
	}

	private static void savedEvery64(final VulkanInstance instance, final GpuInfo gpu) throws Exception {
		final Path folder = VkPipelineChecks.folder();
		try {
			VkPipelineChecks.onDevice(instance, gpu, folder, render -> {
				final ShaderProgram lit = render.loadProgram(VkPipelineChecks.data("sample/litShadow.vert"), VkPipelineChecks.data("sample/litShadow.frag"));
				final VertexLayout layout = new VertexLayout(List.of(new VertexBinding(0, 32, false)), List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0),
						new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12), new VertexAttribute(2, 0, VertexFormat.FLOAT3, 20)));
				final List<Topology> topologies = List.of(Topology.TRIANGLES, Topology.TRIANGLE_STRIP, Topology.TRIANGLE_FAN, Topology.LINES, Topology.LINE_STRIP);
				final Set<Long> made = new HashSet<>();
				final VkPipelineCache cache = render.pipelines().cache();
				for (int i = 0; i < 65; i++) {
					final ColorMask mask = new ColorMask((i & 1) != 0, (i & 2) != 0, (i & 4) != 0, (i & 8) != 0);
					final BlendState blend = new BlendState(false, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, BlendFactor.ONE, BlendFactor.ZERO, BlendOp.ADD, mask);
					final PipelineState state = new PipelineState(lit, layout, topologies.get(i / 16), RasterState.DEFAULT, DepthState.OFF, blend);
					made.add(render.pipelines().specialise((VulkanPipeline) render.pipeline(state, "variant " + i), VkPipelineChecks.offScreen()));
					if (i >= 62) {
						cache.awaitWrites();
						VkDeviceSmoke.require(cache.saves() == 0, "written inside the pass, after " + (i + 1) + " pipelines");
					}
				}
				VkDeviceSmoke.require(made.size() == 65 && render.pipelines().compiled() == 65, made.size() + " VkPipelines");
				// never inside a pass: nothing written by the 64th creation, nor by the 65th, whatever the writer thread does
				cache.awaitWrites();
				VkDeviceSmoke.require(cache.saves() == 0 && !Files.exists(cache.file()), "written by a creation: " + cache.saves() + " writes");
				// the end of the next frame copies the data and hands them to the writer thread
				render.beginFrame().close();
				cache.awaitWrites();
				VkDeviceSmoke.require(cache.saves() == 1 && Files.isRegularFile(cache.file()), "not written at the end of the frame: " + cache.saves() + " writes");
				VkDeviceSmoke.require(Files.size(cache.file()) == cache.savedBytes(), "the file holds " + Files.size(cache.file()) + " bytes, " + cache.savedBytes() + " written");
				render.beginFrame().close();
				cache.awaitWrites();
				VkDeviceSmoke.require(cache.saves() == 1, "written again by a frame with no new pipeline: " + cache.saves() + " writes");
				System.out.println("  written at the end of the frame after the 64th pipeline (" + cache.savedBytes() + " bytes), by the writer thread");
			});
			VkDeviceSmoke.require(VkPipelineChecks.files(folder).size() == 1, "the folder holds " + VkPipelineChecks.files(folder) + " (a temporary file left?)");
		} finally {
			VkPipelineChecks.delete(folder);
		}
	}

	private static void cacheCreationFails(final VulkanInstance instance, final GpuInfo gpu) throws Exception {
		final Path folder = VkPipelineChecks.folder();
		try {
			final Run first = VkPipelineChecks.cacheRun(instance, gpu, folder);
			// the creation fails once: the data of the file are dropped, a cache without them is made
			final int[] problems = new int[1];
			VkPipelineChecks.onDevice(instance, gpu, folder, render -> {
				render.pipelines().cache().failNextCreations(1);
				VkPipelineChecks.specialiseAll(render, VkPipelineChecks.load(render));
				final VkPipelineCache cache = render.pipelines().cache();
				VkDeviceSmoke.require(cache.handle() != 0 && cache.loadedBytes() == 0 && cache.ignored() != null && cache.ignored().contains("refused"),
						"the retry without data: handle " + cache.handle() + ", loaded " + cache.loadedBytes() + ", " + cache.ignored());
				VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN, render.pipelines().compiled() + " made");
				problems[0] = cache.problems();
			});
			VkDeviceSmoke.require(problems[0] == 1, problems[0] + " lines logged for a creation that failed once");
			VkDeviceSmoke.require(Files.size(first.file()) > 0, "the file was not written anew");
			// the creation fails twice: no VkPipelineCache at all, the pipelines are made, nothing written, the file left as it was
			final byte[] kept = Files.readAllBytes(first.file());
			VkPipelineChecks.onDevice(instance, gpu, folder, render -> {
				render.pipelines().cache().failNextCreations(2);
				VkPipelineChecks.specialiseAll(render, VkPipelineChecks.load(render));
				final VkPipelineCache cache = render.pipelines().cache();
				VkDeviceSmoke.require(cache.handle() == 0 && cache.problems() == 1, "no cache expected: handle " + cache.handle() + ", " + cache.problems() + " lines");
				VkDeviceSmoke.require(render.pipelines().compiled() == VkPipelineChecks.PER_RUN, render.pipelines().compiled() + " made");
				VkDeviceSmoke.require(cache.handle() == 0 && cache.problems() == 1, "said again: " + cache.problems());
			});
			VkDeviceSmoke.require(Arrays.equals(kept, Files.readAllBytes(first.file())), "the file changed without a cache");
			System.out.println("  a creation that fails once: data dropped, cache made empty; twice: no cache; " + VkPipelineChecks.PER_RUN + " pipelines made each time");
		} finally {
			VkPipelineChecks.delete(folder);
		}
	}

	private static void cacheOff(final VulkanInstance instance, final GpuInfo gpu) throws Exception {
		final Path folder = VkPipelineChecks.folder();
		try {
			VkPipelineChecks.onDevice(instance, gpu, null, render -> {
				VkPipelineChecks.specialiseAll(render, VkPipelineChecks.load(render));
				VkDeviceSmoke.require(render.pipelines().cache().handle() == 0 && render.pipelines().cache().directory() == null, "a cache that is off");
			});
			// the script runs with -Dgale.vk.pipelineCache=off: it wins over the folder of the application
			VkDeviceSmoke.require(PipelineCacheFiles.OFF.equals(System.getProperty(PipelineCacheFiles.PROPERTY)), "the check runs without -D"
					+ PipelineCacheFiles.PROPERTY + "=off");
			RenderSettings.setPipelineCacheDirectory(folder);
			final int devicesBefore = instance.openDevices().size();
			final VulkanDevice device = new VulkanDevice(instance, gpu, false);
			final VkRenderDevice render = new VkRenderDevice(device, false);
			try {
				VkPipelineChecks.specialiseAll(render, VkPipelineChecks.load(render));
				VkDeviceSmoke.require(render.pipelines().cache().directory() == null && render.pipelines().cache().handle() == 0, "the cache is on");
			} finally {
				render.close();
				RenderSettings.setPipelineCacheDirectory(null);
			}
			VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore, "open devices: " + instance.openDevices());
			VkDeviceSmoke.require(VkPipelineChecks.files(folder).isEmpty(), "written with the cache off: " + VkPipelineChecks.files(folder));
		} finally {
			VkPipelineChecks.delete(folder);
		}
	}
}
