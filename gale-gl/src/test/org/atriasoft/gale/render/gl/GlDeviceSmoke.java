package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.GaleContextTest;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DebugSetting;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.InterruptScenarios;
import org.atriasoft.gale.render.TransferScenarios;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.ffi.Gl;

/**
 * Not a unit test: makes a {@link GlDevice} on a real context (the SDL3 window of an X server, run it under Xvfb with the
 * software OpenGL of Mesa, see {@code tools/gl-device-check.sh}) and makes one object of each kind. Prints one line per
 * check and exits with 0 when all passed, 1 when one failed.
 */
public final class GlDeviceSmoke {
	private static final AtomicInteger FAILURES = new AtomicInteger();
	/** {@code -Dgale.glcheck.provoke=true}: makes one invalid call before the debug output is checked, so that the check must fail (the negative run of the script). */
	private static final String PROVOKE_PROPERTY = "gale.glcheck.provoke";

	private GlDeviceSmoke() {
	}

	private interface Check {
		void run() throws Exception;
	}

	private static void check(final String name, final Check check) {
		try {
			check.run();
			System.out.println("PASS " + name);
		} catch (final Throwable t) {
			FAILURES.incrementAndGet();
			System.out.println("FAIL " + name + ": " + t);
			t.printStackTrace(System.out);
		}
	}

	public static void main(final String[] args) throws Exception {
		// the SDL3 window with its OpenGL context (lot S5.2, doc/SDL_S5.md): the video driver is SDL's, tools/gl-device-check.sh gives it
		final int code = SdlGlHarness.run("gl device check", 320, 240, 60000, () -> {
			try {
				runChecks();
			} catch (final Throwable t) {
				FAILURES.incrementAndGet();
				t.printStackTrace(System.out);
			}
		});
		System.out.flush();
		Runtime.getRuntime().halt(FAILURES.get() == 0 && code == 0 ? 0 : 1);
	}

	/** The functions and the helpers of the device under test: the checks read the state of the context back through them. */
	private static GlApi api;

	private static boolean enabled(final int capability) {
		return api.gl.glIsEnabled(capability) != 0;
	}

	private static void uniformFloats(final int program, final String name, final float[] values) {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment out = arena.allocate(4L * values.length, 4L);
			api.gl.glGetUniformfv(program, api.uniformLocation(program, name), out);
			MemorySegment.copy(out, ValueLayout.JAVA_FLOAT, 0L, values, 0, values.length);
		}
	}

	private static void bufferFloats(final int buffer, final float[] values) {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment out = arena.allocate(4L * values.length, 4L);
			api.gl.glGetNamedBufferSubData(buffer, 0L, 4L * values.length, out);
			MemorySegment.copy(out, ValueLayout.JAVA_FLOAT, 0L, values, 0, values.length);
		}
	}

	private static int vertexBindingOffset(final int vertexArray, final int index) {
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment out = arena.allocate(8L, 8L);
			api.gl.glGetVertexArrayIndexed64iv(vertexArray, index, Gl.GL_VERTEX_BINDING_OFFSET, out);
			return (int) out.get(ValueLayout.JAVA_LONG, 0L);
		}
	}

	private static MemorySegment floats(final Arena arena, final float... values) {
		final MemorySegment segment = arena.allocate((long) values.length * Float.BYTES);
		for (int i = 0; i < values.length; i++) {
			segment.setAtIndex(ValueLayout.JAVA_FLOAT, i, values[i]);
		}
		return segment;
	}

	private static void require(final boolean condition, final String message) {
		if (!condition) {
			throw new IllegalStateException(message);
		}
	}

	private static void programChecks(final GlDevice device, final Arena arena) {
		Uri.addLibrary("gale", Gale.class, "/resources/gale/");
		final Uri nativeVertex = new Uri("DATA", "sample/litShadow.vert", "gale");
		final Uri nativeFragment = new Uri("DATA", "sample/litShadow.frag", "gale");
		final VertexLayout litLayout = new VertexLayout(
				List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 8, false), new VertexBinding(2, 12, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 1, VertexFormat.FLOAT2, 0),
						new VertexAttribute(2, 2, VertexFormat.FLOAT3, 0)));
		check("native program: reflection, push constants written and read back", () -> {
			final ShaderProgram program = device.loadProgram(nativeVertex, nativeFragment);
			require(program.reflection().dialect() == ShaderDialect.NATIVE, "not native");
			require(program.reflection().set(0) != null && program.reflection().set(1) != null && program.reflection().set(2) != null, "sets");
			require(program.uniform("in_lights[3].color").set() == 2, "in_lights");
			require(program.uniform("in_matrixTransformation").set() == UniformRef.PUSH_CONSTANTS, "push");
			final UniformData push = UniformData.forPushConstants(program.reflection().pushConstants());
			push.set(program.uniform("in_colors"), 1f, 2f, 3f, 4f);
			push.set(program.uniform("in_weights[1]"), 7f);
			final GlProgram gl = (GlProgram) program;
			final int written = gl.writePushConstants(push);
			require(written >= 2, "written " + written);
			final float[] colors = new float[4];
			uniformFloats(gl.name(), "gale_push.in_colors", colors);
			require(Arrays.equals(colors, new float[] { 1f, 2f, 3f, 4f }), "in_colors = " + Arrays.toString(colors));
			final float[] weight = new float[1];
			uniformFloats(gl.name(), "gale_push.in_weights[1]", weight);
			require(weight[0] == 7f, "in_weights[1] = " + weight[0]);
			require(gl.writePushConstants(push) == 0, "an unchanged block is written again");
			push.set(program.uniform("in_colors"), 1f, 2f, 3f, 5f);
			require(gl.writePushConstants(push) == 1, "only the changed uniform must be written");
		});
		check("native program: a resource set for set 1 and set 0 with the textures of the program", () -> {
			final ShaderProgram program = device.loadProgram(nativeVertex, nativeFragment);
			final EnumSet<TextureUsage> sampled = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);
			final SetLayout set1 = program.reflection().set(1);
			final List<ResourceBinding> bindings = new ArrayList<>();
			for (final BindingLayout slot : set1.bindings()) {
				if (slot.kind() == BindingKind.TEXTURE) {
					final GpuTexture texture = device.createTexture(new TextureDesc(slot.name(), slot.dimension(), TextureFormat.RGBA8, 8, 8,
							slot.dimension() == TextureKind.CUBE ? 6 : slot.dimension() == TextureKind.TEXTURE_2D_ARRAY ? 2 : 1, 1, 1, sampled));
					bindings.add(new ResourceBinding.Textures(slot.binding(), List.of(texture), device.sampler(SamplerDesc.LINEAR_CLAMP)));
				} else {
					final GpuBuffer block = device.createBuffer(new BufferDesc("material", 256, EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.DYNAMIC), null);
					bindings.add(new ResourceBinding.Block(slot.binding(), block, 0));
				}
			}
			device.createResourceSet(set1, bindings);
			final SetLayout set0 = program.reflection().set(0);
			final GpuTexture[] cascades = new GpuTexture[12];
			final List<GpuTexture> maps = new ArrayList<>();
			for (int i = 0; i < cascades.length; i++) {
				maps.add(device.createTexture(new TextureDesc("map" + i, TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 16, 16, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED))));
			}
			device.createResourceSet(set0, List.of(new ResourceBinding.Ring(0), new ResourceBinding.Textures(1, maps, device.sampler(SamplerDesc.SHADOW))));
		});
		check("legacy program: introspection, loose uniforms written and read back", () -> {
			final Uri vertex = new Uri("DATA", "simple3D.vert", "gale");
			final ShaderProgram program = device.loadProgram(vertex, new Uri("DATA", "simple3D.frag", "gale"));
			require(program.reflection().dialect() == ShaderDialect.LEGACY, "not legacy");
			require(program.reflection().inputs().size() == 1 && program.reflection().inputs().get(0).location() == 0, "inputs");
			require(program.uniform("in_matrixView").set() == 2, "in_matrixView");
			final UniformData draw = UniformData.forBinding(2, program.reflection().set(2).binding(0));
			draw.set(program.uniform("in_colors"), 0.25f, 0.5f, 0.75f, 1f);
			final GlProgram gl = (GlProgram) program;
			require(gl.writeDrawUniforms(draw) == 4, "all four uniforms are written the first time");
			final float[] colors = new float[4];
			uniformFloats(gl.name(), "in_colors", colors);
			require(Arrays.equals(colors, new float[] { 0.25f, 0.5f, 0.75f, 1f }), "in_colors = " + Arrays.toString(colors));
		});
		check("pipelines are cached, translate their state and go with their program", () -> {
			final ShaderProgram program = device.loadProgram(new Uri("DATA", "simple3D.vert", "gale"), new Uri("DATA", "simple3D.frag", "gale"));
			final VertexLayout positions = new VertexLayout(List.of(new VertexBinding(0, 12, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));
			final PipelineState state = new PipelineState(program, positions, Topology.TRIANGLES,
					new RasterState(CullMode.BACK, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.LESS_WRITE, BlendState.ALPHA);
			final Pipeline pipeline = device.pipeline(state, "first");
			require(pipeline == device.pipeline(state, "second") && "first".equals(pipeline.label()), "not cached");
			final Pipeline wire = device.pipeline(new PipelineState(program, positions, Topology.LINES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.LINE, new DepthBias(1f, 1f, 0f), 2f), DepthState.OFF, BlendState.OPAQUE), "wire");
			require(wire != pipeline && wire.id() != pipeline.id(), "same pipeline");
			// the cache writes the pipeline for real, and the context says so
			final GlStateCache cache = device.stateCache();
			cache.apply(((GlPipeline) pipeline).glState(), device.writer());
			require(api.integer(Gl.GL_CURRENT_PROGRAM) == ((GlProgram) program).name(), "program not in use");
			require(enabled(Gl.GL_BLEND) && enabled(Gl.GL_CULL_FACE) && enabled(Gl.GL_DEPTH_TEST), "flags");
			require(api.integer(Gl.GL_BLEND_SRC_RGB) == Gl.GL_SRC_ALPHA && api.integer(Gl.GL_BLEND_DST_ALPHA) == Gl.GL_ONE_MINUS_SRC_ALPHA,
					"blend func");
			cache.apply(((GlPipeline) wire).glState(), device.writer());
			require(!enabled(Gl.GL_BLEND) && !enabled(Gl.GL_CULL_FACE) && !enabled(Gl.GL_DEPTH_TEST), "flags off");
			require(enabled(Gl.GL_POLYGON_OFFSET_LINE), "polygon offset line");
			require(api.integer(Gl.GL_POLYGON_MODE) == Gl.GL_LINE, "polygon mode");
			require(api.floating(Gl.GL_LINE_WIDTH) == 2f, "line width");
			cache.clipControl(true, device.writer());
			require(api.integer(Gl.GL_CLIP_DEPTH_MODE) == Gl.GL_ZERO_TO_ONE, "clip control");
			// back to a neutral state for the checks that follow
			cache.apply(GlPipelineState.of(0, new PipelineState(program, positions, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.OFF, BlendState.OPAQUE)), device.writer());
			final int before = device.liveObjectCount();
			device.destroyLater(program);
			require(device.pendingDestroyCount() >= 3, "the program and its two pipelines must be retired");
			device.collectRetired(100);
			require(device.liveObjectCount() < before, "nothing was deleted");
			final PipelineState dead = state;
			try {
				device.pipeline(dead, "again");
				throw new IllegalStateException("a destroyed program made a pipeline");
			} catch (final IllegalStateException e) {
				if (e.getMessage().startsWith("a destroyed")) {
					throw e;
				}
			}
		});
		check("vertex arrays: one per layout, made without binding anything, buffers bound into it by difference", () -> {
			final GpuBuffer positions = device.createBuffer(new BufferDesc("p", 36, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					floats(arena, 0, 0, 0, 1, 0, 0, 0, 1, 0));
			final GpuBuffer uvs = device.createBuffer(new BufferDesc("uv", 24, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					floats(arena, 0, 0, 1, 0, 0, 1));
			final int boundBefore = api.integer(Gl.GL_VERTEX_ARRAY_BINDING);
			final GlVertexInput input = device.vertexInput(litLayout);
			require(input == device.vertexInput(litLayout), "one vertex array per layout");
			require(api.integer(Gl.GL_VERTEX_ARRAY_BINDING) == boundBefore, "a vertex array was bound by its creation");
			require(api.gl.glIsVertexArray(input.name()) != 0, "not a vertex array");
			final int uvName = ((GlBuffer) uvs).name();
			require(input.bindVertexBuffer(0, ((GlBuffer) positions).name(), 0) && input.bindVertexBuffer(1, uvName, 0), "first binds");
			require(!input.bindVertexBuffer(1, uvName, 0), "the same buffer bound again");
			require(input.bindVertexBuffer(1, uvName, 8), "a new offset");
			require(vertexBindingOffset(input.name(), 1) == 8, "offset in the vertex array");
			device.destroyLater(uvs);
			device.collectRetired(200);
			require(input.bindVertexBuffer(1, uvName, 8), "a deleted buffer is forgotten: its name may come back");
		});
	}

	private static void runChecks() {
		try (GlDevice device = new GlDevice(SdlGlHarness.loader(), new GlStateCache()); Arena arena = Arena.ofConfined()) {
			api = device.api();
			check("no OpenGL error so far", () -> {
				final int error = api.gl.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			check("capabilities", () -> {
				System.out.println("     " + device.capabilities());
				if (!"gl".equals(device.capabilities().backend()) || device.capabilities().maxTextureSize() < 1024) {
					throw new IllegalStateException("bad capabilities");
				}
			});
			check("static and dynamic buffers", () -> {
				final GpuBuffer staticBuffer = device.createBuffer(new BufferDesc("verts", 48, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
						floats(arena, 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0));
				final GpuBuffer dynamic = device.createBuffer(new BufferDesc("block", 256, EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.DYNAMIC), null);
				device.upload(dynamic, 16, floats(arena, 1, 2, 3, 4));
				final GpuBuffer heap = device.createBuffer(new BufferDesc("heap", 16, EnumSet.of(BufferUsage.INDEX), BufferUpdate.STATIC),
						MemorySegment.ofArray(new int[] { 0, 1, 2, 3 }));
				device.destroyLater(staticBuffer);
				device.destroyLater(heap);
			});
			check("GlUploads: a DYNAMIC buffer with headroom updated in place twice in a frame, read back", () -> {
				final GpuBuffer buffer = device.createBuffer(
						new BufferDesc("inplace", GlUploads.capacityFor(48), EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC),
						floats(arena, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12));
				require(buffer.desc().size() == 64, "no headroom: " + buffer.desc().size());
				require(GlUploads.fitsInPlace(buffer, 64) && !GlUploads.fitsInPlace(buffer, 65), "the fit is wrong");
				GlUploads.uploadBuffer(buffer, floats(arena, 13, 14, 15, 16));
				GlUploads.uploadBuffer(buffer, floats(arena, 21, 22, 23));
				final float[] back = new float[5];
				bufferFloats(((GlBuffer) buffer).name(), back);
				require(back[0] == 21 && back[2] == 23 && back[3] == 16 && back[4] == 5, "the content is not the one written in place");
				device.destroyLater(buffer);
			});
			check("textures: 2D with mips, array, cube, R32F, depth, renderbuffer", () -> {
				final EnumSet<TextureUsage> sampled = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);
				final GpuTexture twoD = device.createTexture(new TextureDesc("2d", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 0, 1, sampled));
				device.upload(twoD, new TextureRegion(0, 0, 4, 4, 0, 0), arena.allocate(4 * 4 * 4));
				final GpuTexture array = device.createTexture(new TextureDesc("array", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 16, 16, 3, 1, 1, sampled));
				device.upload(array, new TextureRegion(0, 0, 16, 16, 0, 2), arena.allocate(16 * 16 * 4));
				final GpuTexture cube = device.createTexture(new TextureDesc("cube", TextureKind.CUBE, TextureFormat.BGRA8, 8, 8, 6, 1, 1, sampled));
				for (int face = 0; face < 6; face++) {
					device.upload(cube, new TextureRegion(0, 0, 8, 8, 0, face), arena.allocate(8 * 8 * 4));
				}
				final GpuTexture r32 = device.createTexture(new TextureDesc("r32f", TextureKind.TEXTURE_2D, TextureFormat.R32F, 8, 8, 1, 1, 1, sampled));
				device.upload(r32, new TextureRegion(0, 0, 8, 8, 0, 0), arena.allocate(8 * 8 * 4));
				device.createTexture(new TextureDesc("shadow", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				device.createTexture(new TextureDesc("depth32", TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				final GpuTexture msaa = device.createTexture(new TextureDesc("msaa", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 4,
						EnumSet.of(TextureUsage.COLOR_TARGET)));
				device.destroyLater(msaa);
				device.destroyLater(twoD);
			});
			check("samplers (cached) and the shadow sampler", () -> {
				final Sampler shadow = device.sampler(SamplerDesc.SHADOW);
				if (shadow != device.sampler(SamplerDesc.SHADOW)) {
					throw new IllegalStateException("not cached");
				}
				device.sampler(SamplerDesc.LINEAR_MIPMAP_REPEAT);
				device.sampler(SamplerDesc.NEAREST_CLAMP);
			});
			check("no OpenGL error after the objects", () -> {
				final int error = api.gl.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			programChecks(device, arena);
			check("no OpenGL error after the programs", () -> {
				final int error = api.gl.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			check("retired objects are deleted when their frames are over", () -> {
				final GpuBuffer doomed = device.createBuffer(new BufferDesc("doomed", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
						floats(arena, 1, 2, 3, 4));
				final int before = device.liveObjectCount();
				device.destroyLater(doomed);
				if (!doomed.isDestroyed() || device.pendingDestroyCount() != 1) {
					throw new IllegalStateException("not retired");
				}
				device.collectRetired(1);
				if (device.pendingDestroyCount() != 1) {
					throw new IllegalStateException("deleted before the frames in flight are over");
				}
				device.collectRetired(2);
				if (device.liveObjectCount() != before - 1 || device.pendingDestroyCount() != 0) {
					throw new IllegalStateException("not deleted: " + before + " -> " + device.liveObjectCount());
				}
			});
			frameChecks(device, arena);
			check("no OpenGL error after the frames", () -> {
				final int error = api.gl.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			if (Boolean.getBoolean(GlDeviceSmoke.PROVOKE_PROPERTY)) {
				// the negative run of tools/gl-device-check.sh: one invalid call hides in the scenes, the check below must fail on it
				api.gl.glUseProgram(api.gl.glCreateProgram());
				api.gl.glGetError();
			}
			debugOutputChecks(device);
		}
	}

	/**
	 * The debug output (lot S5.9): the run is under {@code -Dgale.debug=true}, so the driver reported to the callback of the device what it
	 * found wrong in every call the checks above made; then one invalid call is provoked and must be reported, with the name of its object.
	 */
	private static void debugOutputChecks(final GlDevice device) {
		check("debug output: 0 error, 0 high and 0 medium-severity message over all the scenes above", () -> {
			final GlDebugOutput output = device.debugOutput();
			require(output != null, "no debug output under -Dgale.debug=true");
			System.out.println("     " + output.summary());
			for (final String problem : output.problems()) {
				System.out.println("     " + problem);
			}
			require(output.highCount() == 0 && output.errorCount() == 0, "the driver reported " + output.summary() + ": " + output.problems());
			require(output.mediumCount() == 0, "the driver reported " + output.mediumCount() + " medium-severity messages: " + output.problems());
		});
		check("debug output: an invalid call is reported, with the label of its object, once", () -> {
			final GlDebugOutput output = device.debugOutput();
			// a program that was never linked, named as the device names its programs: using it is GL_INVALID_OPERATION, and the driver says
			// "program N not linked" in the message
			final int program = api.gl.glCreateProgram();
			device.objectLabel(Gl.GL_PROGRAM, program, "provoked program");
			final int highBefore = output.highCount();
			final int errorsBefore = output.errorCount();
			final int listed = output.problems().size();
			api.gl.glUseProgram(program);
			final int error = api.gl.glGetError();
			api.gl.glDeleteProgram(program);
			require(error == Gl.GL_INVALID_OPERATION, "glGetError 0x" + Integer.toHexString(error) + ", GL_INVALID_OPERATION expected");
			require(output.highCount() == highBefore + 1 && output.errorCount() == errorsBefore + 1,
					"the invalid call was not reported once: " + output.summary());
			final List<String> problems = output.problems();
			final String reported = problems.get(problems.size() - 1);
			System.out.println("     reported: " + reported);
			require(problems.size() == listed + 1 && reported.startsWith("HIGH "), "not a high-severity message: " + reported);
			require(reported.contains("glUseProgram") && reported.contains("\"provoked program\""), "the message does not name the call and the object: " + reported);
		});
	}

	private static void frameChecks(final GlDevice device, final Arena arena) {
		check("frames: two in flight, deferred destruction driven by the frames, captures", () -> {
			final GpuBuffer doomed = device.createBuffer(new BufferDesc("doomed", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					floats(arena, 1, 2, 3, 4));
			final long first;
			final List<PixelData> captured = new ArrayList<>();
			final List<Long> deletedAt = new ArrayList<>();
			try (Frame frame = device.beginFrame()) {
				first = frame.index();
				require(first == device.lastFrameIndex(), "lastFrameIndex");
				require(frame.window().width() > 0 && frame.window().color().texture().isWindow(), "window " + frame.window().width());
				device.destroyLater(doomed);
				// what the device does not own (raw names) goes with the same frames
				device.deferDestruction(() -> deletedAt.add(device.lastFrameIndex()));
				final TransientSlice vertices = frame.transientVertices(48);
				vertices.memory().set(ValueLayout.JAVA_FLOAT, 0, 1f);
				final TransientSlice block = frame.transientUniforms(64);
				require(block.offset() % device.capabilities().uniformOffsetAlignment() == 0, "uniform slice alignment " + block.offset());
				require(vertices.buffer() == block.buffer(), "one ring buffer");
				api.gl.glClearColor(0.25f, 0.5f, 0.75f, 1f);
				api.gl.glClear(Gl.GL_COLOR_BUFFER_BIT);
				frame.captureWindow(captured::add);
			}
			require(device.framesInFlight() == 1, "frames in flight " + device.framesInFlight());
			require(captured.size() == 1, "capture served once");
			final PixelData pixels = captured.get(0);
			final int center = (pixels.height() / 2 * pixels.width() + pixels.width() / 2) * 4;
			require(Math.abs((pixels.data()[center] & 0xFF) - 64) <= 1 && Math.abs((pixels.data()[center + 2] & 0xFF) - 191) <= 1,
					"captured colour " + (pixels.data()[center] & 0xFF) + "," + (pixels.data()[center + 2] & 0xFF));
			try (Frame frame = device.beginFrame()) {
				require(device.pendingDestroyCount() == 1, "deleted while its frame may be in flight");
				require(deletedAt.isEmpty() && device.pendingDeletionCount() == 1, "a deferred deletion ran while its frame may be in flight");
			}
			require(device.framesInFlight() == 2, "frames in flight " + device.framesInFlight());
			try (Frame frame = device.beginFrame()) {
				require(frame.index() == first + 2, "frame index");
				require(device.pendingDestroyCount() == 0, "not deleted two frames later");
				require(deletedAt.equals(List.of(first + 2)) && device.pendingDeletionCount() == 0, "deferred deletion ran at " + deletedAt);
				require(device.framesInFlight() == 1, "the fence of the first frame was waited for");
			}
		});
		check("passes: clears, MSAA resolve, readback, framebuffers cached, the state of the window kept", () -> {
			final GpuTexture resolved = device.createTexture(new TextureDesc("resolved", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1,
					1, 1, EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			final GpuTexture msaa = device.createTexture(new TextureDesc("msaa", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1, 1, 4,
					EnumSet.of(TextureUsage.COLOR_TARGET)));
			final GpuTexture depth = device.createTexture(new TextureDesc("msaaDepth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 32, 32,
					1, 1, 4, EnumSet.of(TextureUsage.DEPTH_TARGET)));
			api.gl.glViewport(1, 2, 3, 4);
			device.cache().tracker().setViewport(1, 2, 3, 4);
			final int framebufferBefore = api.integer(Gl.GL_DRAW_FRAMEBUFFER_BINDING);
			int made = 0;
			for (int round = 0; round < 2; round++) {
				try (Frame frame = device.beginFrame()) {
					try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("smoke",
							List.of(new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.RED, TextureView.of(resolved))),
							new DepthAttachment(TextureView.of(depth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
						require(api.integer(Gl.GL_DRAW_FRAMEBUFFER_BINDING) != framebufferBefore, "the pass binds its framebuffer");
						pass.clearColor(new PixelRect(0, 0, 8, 4), 0, Color.GREEN);
					}
					require(!enabled(Gl.GL_SCISSOR_TEST), "the scissor test of the API is off again");
					final PixelData pixels = frame.encoder().readback(TextureView.of(resolved), new PixelRect(0, 0, 32, 32)).await();
					// rows top-down: the bottom-left green rectangle is in the last rows
					final byte[] data = pixels.data();
					final int bottomLeft = (31 * 32) * 4;
					final int topRight = (0 * 32 + 31) * 4;
					require((data[bottomLeft] & 0xFF) == 0 && (data[bottomLeft + 1] & 0xFF) == 128,
							"green (0, 128, 0) at the bottom left: " + (data[bottomLeft] & 0xFF) + "," + (data[bottomLeft + 1] & 0xFF));
					require((data[topRight] & 0xFF) == 255 && (data[topRight + 1] & 0xFF) == 0, "red elsewhere");
				}
				if (round == 0) {
					made = device.framebuffers().size();
				}
			}
			require(device.framebuffers().size() == made, "framebuffers made again: " + made + " -> " + device.framebuffers().size());
			device.destroyLater(msaa);
			for (int i = 0; i < 3; i++) {
				try (Frame frame = device.beginFrame()) {
					frame.index();
				}
			}
			require(device.framebuffers().size() < made, "the framebuffers of a deleted attachment must go");
		});
		check("window: a resize takes the viewport and the scissor box that covered the window along, a viewport the application chose stays", () -> {
			final int[] savedViewport = new int[4];
			final int[] savedScissor = new int[4];
			api.integers(Gl.GL_VIEWPORT, savedViewport);
			api.integers(Gl.GL_SCISSOR_BOX, savedScissor);
			try {
				api.gl.glViewport(0, 0, 640, 480);
				api.gl.glScissor(0, 0, 640, 480);
				try (GlDevice fresh = new GlDevice(SdlGlHarness.loader(), new GlStateCache())) {
					// the tracker never saw the viewport: OpenGL has the window's, the one the device was made for
					final int[] box = new int[4];
					fresh.setWindowSize(640, 480);
					fresh.setWindowSize(1000, 700);
					api.integers(Gl.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1000, 700 }), "OpenGL's viewport follows the window " + Arrays.toString(box));
					api.integers(Gl.GL_SCISSOR_BOX, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1000, 700 }), "OpenGL's scissor box follows the window " + Arrays.toString(box));
					require(fresh.cache().tracker().getViewport().equals(new PixelRect(0, 0, 1000, 700)), "the tracker's viewport is the new window");
					// a second resize, the tracker now knows the first
					fresh.setWindowSize(1600, 1200);
					require(fresh.cache().tracker().getViewport().equals(new PixelRect(0, 0, 1600, 1200)), "the viewport follows again");
					api.integers(Gl.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1600, 1200 }), "OpenGL's viewport follows again " + Arrays.toString(box));
					// a viewport the application chose (a part of the window) is not touched
					api.gl.glViewport(10, 20, 300, 200);
					fresh.cache().tracker().setViewport(10, 20, 300, 200);
					fresh.setWindowSize(800, 600);
					api.integers(Gl.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 10, 20, 300, 200 }), "a chosen viewport stays " + Arrays.toString(box));
					require(fresh.cache().tracker().getViewport().equals(new PixelRect(10, 20, 300, 200)), "the tracker keeps the chosen viewport");
					// the same size twice changes nothing
					api.gl.glViewport(0, 0, 800, 600);
					fresh.cache().tracker().setViewport(0, 0, 800, 600);
					fresh.setWindowSize(800, 600);
					require(fresh.cache().tracker().getViewport().equals(new PixelRect(0, 0, 800, 600)), "the same size keeps the viewport");
				}
			} finally {
				api.gl.glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3]);
				api.gl.glScissor(savedScissor[0], savedScissor[1], savedScissor[2], savedScissor[3]);
			}
		});
		check("passes: a resolve gives the scissor test back", () -> {
			try (GlDevice fresh = new GlDevice(SdlGlHarness.loader(), new GlStateCache())) {
				final GlStateCache cache = fresh.cache();
				final GpuTexture msaa = fresh.createTexture(new TextureDesc("scene", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 4,
						EnumSet.of(TextureUsage.COLOR_TARGET)));
				final GpuTexture msaaDepth = fresh.createTexture(new TextureDesc("sceneDepth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 16,
						16, 1, 1, 4, EnumSet.of(TextureUsage.DEPTH_TARGET)));
				final GpuTexture color = fresh.createTexture(new TextureDesc("sceneColor.resolved", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16,
						16, 1, 1, 1, EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
				final GpuTexture depth = fresh.createTexture(new TextureDesc("sceneDepth.resolved", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24,
						16, 16, 1, 1, 1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				for (final boolean scissorTest : new boolean[] { false, true }) {
					if (scissorTest) {
						api.gl.glEnable(Gl.GL_SCISSOR_TEST);
					} else {
						api.gl.glDisable(Gl.GL_SCISSOR_TEST);
					}
					cache.flag(GlFlag.flag_scissorTest, scissorTest, fresh.writer());
					try (Frame frame = fresh.beginFrame()) {
						try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("resolve",
								List.of(new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.BLUE, TextureView.of(color))),
								new DepthAttachment(TextureView.of(msaaDepth), LoadOp.CLEAR, StoreOp.DONT_CARE, 0.25f, TextureView.of(depth),
										DepthResolve.ANY),
								null))) {
							// the clears are done at the opening
						}
						require(enabled(Gl.GL_SCISSOR_TEST) == scissorTest && cache.isFlagApplied(GlFlag.flag_scissorTest) == scissorTest,
								"the scissor test is back: " + scissorTest);
						final PixelData pixels = frame.encoder().readback(TextureView.of(color), new PixelRect(0, 0, 16, 16)).await();
						require((pixels.data()[0] & 0xFF) == 0 && (pixels.data()[2] & 0xFF) == 255, "the colour was resolved, blue");
					}
				}
				api.gl.glDisable(Gl.GL_SCISSOR_TEST);
				for (final GpuTexture texture : List.of(msaa, msaaDepth, color, depth)) {
					fresh.destroyLater(texture);
				}
			}
		});
		// lot R6.6: the same scenarios as the Vulkan check (VkTransferChecks), compared to the numbers TransferScenarios computes
		check("transfers: the mips of a checkerboard read back level by level, of an array, of an odd size", () -> {
			TransferScenarios.mips(device, System.out::println);
			TransferScenarios.mipsOfAnArray(device, System.out::println);
			TransferScenarios.mipsOfAnOddSize(device, System.out::println);
		});
		check("transfers: an upload after a mip chain of the same frame, then another chain, in the order of the calls", () -> {
			TransferScenarios.uploadsBetweenChains(device, System.out::println);
		});
		check("transfers: a blit into the window, the captured window compared to a model (the Vulkan check runs the same)", () -> {
			TransferScenarios.blitIntoTheWindow(device, System.out::println);
		});
		check("transfers: sRGB blits decode and encode, the mips of an sRGB texture in linear light", () -> {
			require(!enabled(Gl.GL_FRAMEBUFFER_SRGB), "GL_FRAMEBUFFER_SRGB is off before the blits");
			TransferScenarios.srgbBlits(device, System.out::println);
			TransferScenarios.srgbMips(device, System.out::println);
			// the blit turned it on for itself only: the clear of the next pass must not be encoded
			require(!enabled(Gl.GL_FRAMEBUFFER_SRGB), "GL_FRAMEBUFFER_SRGB is off again after the blits");
		});
		check("transfers: texture copies and blits read back", () -> {
			TransferScenarios.textureCopies(device, System.out::println);
			TransferScenarios.blits(device, System.out::println);
		});
		check("interruptible pass: the window in three segments, interrupted by a pass and by a readback, reopened with load (the Vulkan check runs the same)", () -> {
			InterruptScenarios.windowInSegments(device, System.out::println);
		});
		check("interruptible pass: interrupted by a copy, a blit and a readback of an off-screen target (the Vulkan check runs the same)", () -> {
			InterruptScenarios.copiesInterrupt(device, System.out::println);
		});
		check("interruptible pass: an upload after a copy and a debug group end it, the upload lands after the copy (the Vulkan check runs the same)", () -> {
			InterruptScenarios.uploadsAndGroupsInterrupt(device, System.out::println);
		});
		check("interruptible pass: a depth stored and loaded across segments, off screen and in the window (the Vulkan check runs the same)", () -> {
			InterruptScenarios.depthAcrossSegments(device, System.out::println);
		});
		check("interruptible pass: a multisample target resolved at each segment (the Vulkan check runs the same)", () -> {
			InterruptScenarios.multisampleResolvesAcrossSegments(device, System.out::println);
		});
		check("dither: off on the context the device was made for", () -> {
			require(!enabled(Gl.GL_DITHER), "GL_DITHER is on: the device switches it off once, the interface no longer does it every frame");
		});
		check("frames: the ring grows when a frame asks for more than its region", () -> {
			final TransientSlice before;
			final TransientSlice large;
			try (Frame frame = device.beginFrame()) {
				before = frame.transientVertices(1024);
				large = frame.transientVertices(GlDevice.RING_REGION_BYTES + 1024);
				require(large.buffer() != before.buffer(), "a larger ring buffer");
				large.memory().set(ValueLayout.JAVA_BYTE, large.size() - 1, (byte) 7);
				before.memory().set(ValueLayout.JAVA_BYTE, 0, (byte) 7);
				require(large.buffer().desc().size() >= 2 * (GlDevice.RING_REGION_BYTES + 1024), "ring size " + large.buffer().desc().size());
			}
			try (Frame frame = device.beginFrame()) {
				require(frame.transientVertices(16).buffer() == large.buffer(), "the new ring stays");
			}
			try (Frame frame = device.beginFrame()) {
				frame.index();
			}
			try {
				before.memory().set(ValueLayout.JAVA_BYTE, 0, (byte) 7);
				throw new IllegalStateException("a slice of a deleted ring buffer was written");
			} catch (final IllegalStateException e) {
				if (e.getMessage().startsWith("a slice")) {
					throw e;
				}
			}
			try (Frame frame = device.beginFrame()) {
				try (Frame second = device.beginFrame()) {
					throw new IllegalStateException("two frames open " + second.index());
				} catch (final IllegalStateException e) {
					require(e.getMessage().contains("still open"), e.getMessage());
				}
			}
		});
	}
}
