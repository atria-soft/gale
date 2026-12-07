package org.atriasoft.gale.render.gl;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.GlState;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.atriasoft.gale.backend3d.VertexArray;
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
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;

/**
 * Not a unit test: makes a {@link GlDevice} on a real context (a window of an X server, run it under Xvfb with the
 * software OpenGL of Mesa, see {@code tools/gl-device-check.sh}) and makes one object of each kind. Prints one line per
 * check and exits with 0 when all passed, 1 when one failed.
 */
public final class GlDeviceSmoke {
	private static final AtomicInteger FAILURES = new AtomicInteger();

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
		final JFrame frame = new JFrame("gl device check");
		final GLData data = new GLData();
		data.samples = 4;
		final AWTGLCanvas canvas = new AWTGLCanvas(data) {
			private boolean done;

			@Override
			public void initGL() {
				GL.createCapabilities();
			}

			@Override
			public void paintGL() {
				if (this.done) {
					return;
				}
				this.done = true;
				try {
					runChecks();
				} catch (final Throwable t) {
					FAILURES.incrementAndGet();
					t.printStackTrace(System.out);
				}
				System.out.flush();
				Runtime.getRuntime().halt(FAILURES.get() == 0 ? 0 : 1);
			}
		};
		SwingUtilities.invokeAndWait(() -> {
			frame.setLayout(new BorderLayout());
			frame.setPreferredSize(new Dimension(320, 240));
			frame.add(canvas, BorderLayout.CENTER);
			frame.pack();
			frame.setVisible(true);
		});
		SwingUtilities.invokeLater(canvas::render);
		Thread.sleep(60000);
		System.out.println("FAIL timeout");
		Runtime.getRuntime().halt(1);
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
			org.lwjgl.opengl.GL20C.glGetUniformfv(gl.name(), org.lwjgl.opengl.GL20C.glGetUniformLocation(gl.name(), "gale_push.in_colors"), colors);
			require(Arrays.equals(colors, new float[] { 1f, 2f, 3f, 4f }), "in_colors = " + Arrays.toString(colors));
			final float[] weight = new float[1];
			org.lwjgl.opengl.GL20C.glGetUniformfv(gl.name(), org.lwjgl.opengl.GL20C.glGetUniformLocation(gl.name(), "gale_push.in_weights[1]"), weight);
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
			org.lwjgl.opengl.GL20C.glGetUniformfv(gl.name(), org.lwjgl.opengl.GL20C.glGetUniformLocation(gl.name(), "in_colors"), colors);
			require(Arrays.equals(colors, new float[] { 0.25f, 0.5f, 0.75f, 1f }), "in_colors = " + Arrays.toString(colors));
		});
		check("GlInterop: a program the facade linked, adopted as is, refused by a pipeline, deleted by destroyLater", () -> {
			final int program = GL20C.glCreateProgram();
			final int vertex = GL20C.glCreateShader(GL20C.GL_VERTEX_SHADER);
			GL20C.glShaderSource(vertex, "#version 400\nin vec3 in_position;\nuniform mat4 in_matrix;\n"
					+ "void main() { gl_Position = in_matrix * vec4(in_position, 1.0); }\n");
			GL20C.glCompileShader(vertex);
			final int fragment = GL20C.glCreateShader(GL20C.GL_FRAGMENT_SHADER);
			GL20C.glShaderSource(fragment, "#version 400\nuniform sampler2D in_texture;\nout vec4 out_color;\n"
					+ "void main() { out_color = texture(in_texture, vec2(0.5)); }\n");
			GL20C.glCompileShader(fragment);
			GL20C.glAttachShader(program, vertex);
			GL20C.glAttachShader(program, fragment);
			GL20C.glBindAttribLocation(program, 0, "in_position");
			GL20C.glLinkProgram(program);
			GL20C.glDeleteShader(vertex);
			GL20C.glDeleteShader(fragment);
			require(GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) != 0, "the sample does not link: " + GL20C.glGetProgramInfoLog(program));
			final int sampler = GL20C.glGetUniformLocation(program, "in_texture");
			org.lwjgl.opengl.GL41C.glProgramUniform1i(program, sampler, 3);
			final ShaderProgram adopted = GlInterop.adoptProgram(device, program, "facade program");
			require(GlInterop.glName(adopted) == program, "another name");
			require(adopted.reflection().dialect() == ShaderDialect.LEGACY, "not legacy");
			require(adopted.reflection().inputs().size() == 1 && adopted.reflection().inputs().get(0).location() == 0, "inputs");
			require(GL20C.glGetUniformi(program, sampler) == 3, "the unit the facade gave was changed");
			final VertexLayout positions = new VertexLayout(List.of(new VertexBinding(0, 12, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));
			try {
				device.pipeline(new PipelineState(adopted, positions, Topology.TRIANGLES,
						new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.OFF, BlendState.OPAQUE), "refused");
				throw new IllegalStateException("a pipeline took a program of the facade");
			} catch (final IllegalArgumentException e) {
				require(e.getMessage().contains("facade"), e.getMessage());
			}
			try {
				GlInterop.adoptProgram(device, 0, "none");
				throw new IllegalStateException("0 was adopted");
			} catch (final IllegalArgumentException e) {
				// expected
			}
			device.destroyLater(adopted);
			device.collectRetired(150);
			require(!GL20C.glIsProgram(program), "not deleted by destroyLater");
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
			cache.apply(((GlPipeline) pipeline).glState(), GlWriter.INSTANCE);
			require(GL11C.glGetInteger(GL20C.GL_CURRENT_PROGRAM) == ((GlProgram) program).name(), "program not in use");
			require(GL11C.glIsEnabled(GL11C.GL_BLEND) && GL11C.glIsEnabled(GL11C.GL_CULL_FACE) && GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), "flags");
			require(GL11C.glGetInteger(GL14C.GL_BLEND_SRC_RGB) == GL11C.GL_SRC_ALPHA && GL11C.glGetInteger(GL14C.GL_BLEND_DST_ALPHA) == GL11C.GL_ONE_MINUS_SRC_ALPHA,
					"blend func");
			cache.apply(((GlPipeline) wire).glState(), GlWriter.INSTANCE);
			require(!GL11C.glIsEnabled(GL11C.GL_BLEND) && !GL11C.glIsEnabled(GL11C.GL_CULL_FACE) && !GL11C.glIsEnabled(GL11C.GL_DEPTH_TEST), "flags off");
			require(GL11C.glIsEnabled(GL11C.GL_POLYGON_OFFSET_LINE), "polygon offset line");
			require(GL11C.glGetInteger(GL11C.GL_POLYGON_MODE) == GL11C.GL_LINE, "polygon mode");
			require(GL11C.glGetFloat(GL11C.GL_LINE_WIDTH) == 2f, "line width");
			cache.clipControl(true, GlWriter.INSTANCE);
			require(GL11C.glGetInteger(GL45C.GL_CLIP_DEPTH_MODE) == GL45C.GL_ZERO_TO_ONE, "clip control");
			cache.restoreForFacade(GlWriter.INSTANCE);
			require(GL11C.glGetInteger(GL45C.GL_CLIP_DEPTH_MODE) == GL45C.GL_NEGATIVE_ONE_TO_ONE, "clip control restored");
			// back to the facade's defaults for the checks that follow
			cache.apply(GlPipelineState.of(0, new PipelineState(program, positions, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.OFF, BlendState.OPAQUE)), GlWriter.INSTANCE);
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
			final int boundBefore = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
			final GlVertexInput input = device.vertexInput(litLayout);
			require(input == device.vertexInput(litLayout), "one vertex array per layout");
			require(GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING) == boundBefore, "a vertex array was bound by its creation");
			require(GL30C.glIsVertexArray(input.name()), "not a vertex array");
			final int uvName = ((GlBuffer) uvs).name();
			require(input.bindVertexBuffer(0, ((GlBuffer) positions).name(), 0) && input.bindVertexBuffer(1, uvName, 0), "first binds");
			require(!input.bindVertexBuffer(1, uvName, 0), "the same buffer bound again");
			require(input.bindVertexBuffer(1, uvName, 8), "a new offset");
			require(GL45C.glGetVertexArrayIndexed64i(input.name(), 1, GL43C.GL_VERTEX_BINDING_OFFSET) == 8, "offset in the vertex array");
			device.destroyLater(uvs);
			device.collectRetired(200);
			require(input.bindVertexBuffer(1, uvName, 8), "a deleted buffer is forgotten: its name may come back");
		});
		check("GlInterop: a vertex array of the facade, set without binding anything, deleted by destroyLater", () -> {
			final GpuBuffer positions = device.createBuffer(new BufferDesc("fp", 36, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					floats(arena, 0, 0, 0, 1, 0, 0, 0, 1, 0));
			final GpuBuffer colours = device.createBuffer(new BufferDesc("fc", 48, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					floats(arena, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1));
			final int boundBefore = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
			final GlInterop.FacadeVertexArray array = GlInterop.vertexArray(device, VertexLayout.SEPARATE_STREAMS, false, "facade");
			array.vertexBuffer(0, positions);
			array.vertexBuffer(3, colours);
			array.vertexBuffer(1, null);
			require(GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING) == boundBefore, "a vertex array was bound");
			final int name = array.glName();
			require(GL30C.glIsVertexArray(name), "not a vertex array");
			require(GL45C.glGetVertexArrayIndexedi(name, 3, GL20C.GL_VERTEX_ATTRIB_ARRAY_SIZE) == 4, "the colour has 4 components");
			require(GL45C.glGetVertexArrayIndexedi(name, 1, GL20C.GL_VERTEX_ATTRIB_ARRAY_SIZE) == 2, "the uv has 2 components");
			require(GL45C.glGetVertexArrayIndexedi(name, 0, GL20C.GL_VERTEX_ATTRIB_ARRAY_ENABLED) == 0, "the attributes are the facade's to enable");
			final GlInterop.FacadeVertexArray enabled = GlInterop.vertexArray(device, VertexLayout.SEPARATE_STREAMS, true, "enabled");
			require(GL45C.glGetVertexArrayIndexedi(enabled.glName(), 2, GL20C.GL_VERTEX_ATTRIB_ARRAY_ENABLED) != 0, "enabled at creation");
			device.destroyLater(array);
			device.destroyLater(enabled);
			device.destroyLater(positions);
			device.destroyLater(colours);
			device.collectRetired(300);
			require(!GL30C.glIsVertexArray(name), "not deleted by destroyLater");
		});
	}

	private static void runChecks() {
		try (GlDevice device = new GlDevice(new GlStateCache()); Arena arena = Arena.ofConfined()) {
			check("no OpenGL error so far", () -> {
				final int error = org.lwjgl.opengl.GL11C.glGetError();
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
			check("GlInterop: a DYNAMIC buffer with headroom updated in place twice in a frame, read back", () -> {
				final GpuBuffer buffer = device.createBuffer(
						new BufferDesc("inplace", GlInterop.capacityFor(48), EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC),
						floats(arena, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12));
				require(buffer.desc().size() == 64, "no headroom: " + buffer.desc().size());
				require(GlInterop.fitsInPlace(buffer, 64) && !GlInterop.fitsInPlace(buffer, 65), "the fit is wrong");
				GlInterop.uploadBufferForFacade(buffer, floats(arena, 13, 14, 15, 16));
				GlInterop.uploadBufferForFacade(buffer, floats(arena, 21, 22, 23));
				final float[] back = new float[5];
				GL45C.glGetNamedBufferSubData(GlInterop.glName(buffer), 0L, back);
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
				final int error = org.lwjgl.opengl.GL11C.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			programChecks(device, arena);
			check("no OpenGL error after the programs", () -> {
				final int error = org.lwjgl.opengl.GL11C.glGetError();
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
			check("VertexArray: follows the device of a rebuilt context, sends its static content again, in place for a stream", () -> {
				final GaleContextTest context = new GaleContextTest();
				try (GlDevice first = new GlDevice(new GlStateCache()); GlDevice second = new GlDevice(new GlStateCache())) {
					context.setRenderDevice(first);
					final VertexArray array = VertexArray.create(12, VertexArray.Attribute.floats(0, 3, 0));
					final FloatBuffer data = BufferUtils.createFloatBuffer(9);
					data.put(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 }).flip();
					array.upload(data, Usage.staticDraw);
					final GpuBuffer before = array.getVertexBuffer();
					final int arrayBefore = array.getVertexArrayId();
					require(before != null && array.getBufferId() == GlInterop.glName(before), "the cached name is the buffer's");
					// the context is rebuilt: the device is abandoned, the next one is the context's
					first.abandon();
					context.setRenderDevice(second);
					array.bind();
					VertexArray.unbind();
					final GpuBuffer after = array.getVertexBuffer();
					require(after != null && after != before && !after.isDestroyed(), "the static content is sent again on the new device");
					require(array.getBufferId() == GlInterop.glName(after), "the cached name follows the new buffer");
					require(GL30C.glIsVertexArray(array.getVertexArrayId()) && array.getVertexArrayId() != arrayBefore, "a new vertex array");
					// a stream goes in place once its buffer has headroom
					array.upload(data, Usage.streamDraw);
					final GpuBuffer streamed = array.getVertexBuffer();
					data.rewind();
					array.upload(data, Usage.streamDraw);
					require(array.getVertexBuffer() == streamed && streamed.desc().size() == 64, "an upload that fits is written in place");
					// no device at all: nothing is uploaded nor drawn, nothing is thrown
					second.abandon();
					array.upload(data, Usage.streamDraw);
					array.drawArrays(OpenGL.RenderMode.TRIANGLE, 0, 3);
					array.destroy();
					GaleContext.setContext(null);
				}
			});
			frameChecks(device, arena);
			check("no OpenGL error after the frames", () -> {
				final int error = org.lwjgl.opengl.GL11C.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
		}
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
				// what the device does not own (a facade resource's names) goes with the same frames
				device.deferDestruction(() -> deletedAt.add(device.lastFrameIndex()));
				final TransientSlice vertices = frame.transientVertices(48);
				vertices.memory().set(ValueLayout.JAVA_FLOAT, 0, 1f);
				final TransientSlice block = frame.transientUniforms(64);
				require(block.offset() % device.capabilities().uniformOffsetAlignment() == 0, "uniform slice alignment " + block.offset());
				require(vertices.buffer() == block.buffer(), "one ring buffer");
				GL11C.glClearColor(0.25f, 0.5f, 0.75f, 1f);
				GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT);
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
		check("passes: clears, MSAA resolve, readback, framebuffers cached, the facade's state given back", () -> {
			final GpuTexture resolved = device.createTexture(new TextureDesc("resolved", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1,
					1, 1, EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			final GpuTexture msaa = device.createTexture(new TextureDesc("msaa", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1, 1, 4,
					EnumSet.of(TextureUsage.COLOR_TARGET)));
			final GpuTexture depth = device.createTexture(new TextureDesc("msaaDepth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 32, 32,
					1, 1, 4, EnumSet.of(TextureUsage.DEPTH_TARGET)));
			GL11C.glViewport(1, 2, 3, 4);
			device.cache().tracker().setViewport(1, 2, 3, 4);
			final int framebufferBefore = GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING);
			int made = 0;
			for (int round = 0; round < 2; round++) {
				try (Frame frame = device.beginFrame()) {
					try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("smoke",
							List.of(new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.RED, TextureView.of(resolved))),
							new DepthAttachment(TextureView.of(depth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
						require(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) != framebufferBefore, "the pass binds its framebuffer");
						pass.clearColor(new PixelRect(0, 0, 8, 4), 0, Color.GREEN);
					}
					require(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) == framebufferBefore, "the facade's framebuffer is bound again");
					final int[] viewport = new int[4];
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, viewport);
					require(viewport[0] == 1 && viewport[3] == 4, "the facade's viewport is set again " + Arrays.toString(viewport));
					require(!GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST), "the scissor test of the API is off again");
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
		check("passes: a pass the facade draws in is no hand-back, and gives back the viewport and the scissor box OpenGL had", () -> {
			// a cache whose tracker never saw a viewport nor a scissor box: OpenGL has its own (the window's)
			try (GlDevice fresh = new GlDevice(new GlStateCache())) {
				final GlStateCache cache = fresh.cache();
				final GpuTexture map = fresh.createTexture(new TextureDesc("map", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				GL11C.glViewport(5, 6, 700, 300);
				GL11C.glScissor(9, 10, 600, 200);
				// what the facade asked for: no write of the depth buffer, no write of alpha, no scissor test
				GL11C.glDepthMask(false);
				cache.tracker().setDepthMask(false);
				GL11C.glColorMask(true, true, true, false);
				cache.colorMaskSet(true, true, true, false);
				GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
				final int[] box = new int[4];
				for (int round = 0; round < 2; round++) {
					try (Frame frame = fresh.beginFrame()) {
						try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("map", List.of(),
								new DepthAttachment(TextureView.of(map), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null))) {
							GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
							require(box[2] == 64 && box[3] == 64, "the pass draws with the viewport of the map " + Arrays.toString(box));
							require(!cache.isApiTouched(), "the opening of a pass is not a write of the API (round " + round + ")");
							require(!GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST), "the clear gave the scissor test back");
							require(!GL11C.glGetBoolean(GL11C.GL_DEPTH_WRITEMASK), "the clear gave the depth mask back");
							final ByteBuffer colors = ByteBuffer.allocateDirect(4);
							GL11C.glGetBooleanv(GL11C.GL_COLOR_WRITEMASK, colors);
							require(colors.get(0) != 0 && colors.get(1) != 0 && colors.get(2) != 0 && colors.get(3) == 0,
									"the colour mask is the facade's");
						}
						require(!cache.isApiTouched(), "the close of a pass nobody drew in is not a write of the API");
					}
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(box[0] == 5 && box[1] == 6 && box[2] == 700 && box[3] == 300,
							"the viewport OpenGL had is back, not the map's (round " + round + "): " + Arrays.toString(box));
					GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, box);
					require(box[0] == 9 && box[1] == 10 && box[2] == 600 && box[3] == 200, "the scissor box is back: " + Arrays.toString(box));
					final org.atriasoft.gale.backend3d.PixelRect viewport = cache.tracker().getViewport();
					require(viewport != null && viewport.width() == 700, "the tracker records what OpenGL has");
				}
				require(cache.handBackCount() == 0, "no hand-back for passes the facade alone draws in: " + cache.handBackCount());
				GL11C.glDepthMask(true);
				GL11C.glColorMask(true, true, true, true);
				fresh.destroyLater(map);
			}
		});
		check("window: a resize takes the viewport and the scissor box that covered the window along, a viewport the application chose stays", () -> {
			final int[] savedViewport = new int[4];
			final int[] savedScissor = new int[4];
			GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, savedViewport);
			GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, savedScissor);
			try {
				GL11C.glViewport(0, 0, 640, 480);
				GL11C.glScissor(0, 0, 640, 480);
				try (GlDevice fresh = new GlDevice(new GlStateCache())) {
					// the tracker never saw the viewport: OpenGL has the window's, the one the device was made for
					final int[] box = new int[4];
					fresh.setWindowSize(640, 480);
					fresh.setWindowSize(1000, 700);
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1000, 700 }), "OpenGL's viewport follows the window " + Arrays.toString(box));
					GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1000, 700 }), "OpenGL's scissor box follows the window " + Arrays.toString(box));
					// what a view drawn through the API takes as its rectangle is what the tracker says
					GlInterop.Target target = GlInterop.currentTarget(fresh);
					require(target.viewport().equals(new PixelRect(0, 0, 1000, 700)), "the view's viewport is the new window: " + target.viewport());
					require(target.clip().equals(new PixelRect(0, 0, 1000, 700)), "the view's clip is the new window: " + target.clip());
					// a second resize, the tracker now knows the first
					fresh.setWindowSize(1600, 1200);
					target = GlInterop.currentTarget(fresh);
					require(target.viewport().equals(new PixelRect(0, 0, 1600, 1200)), "the viewport follows again: " + target.viewport());
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 0, 0, 1600, 1200 }), "OpenGL's viewport follows again " + Arrays.toString(box));
					// a viewport the application chose (a part of the window, as the facade sets it) is not touched
					GL11C.glViewport(10, 20, 300, 200);
					fresh.cache().tracker().setViewport(10, 20, 300, 200);
					fresh.setWindowSize(800, 600);
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 10, 20, 300, 200 }), "a chosen viewport stays " + Arrays.toString(box));
					require(GlInterop.currentTarget(fresh).viewport().equals(new PixelRect(10, 20, 300, 200)), "the tracker keeps the chosen viewport");
					// the same size twice changes nothing
					GL11C.glViewport(0, 0, 800, 600);
					fresh.cache().tracker().setViewport(0, 0, 800, 600);
					fresh.setWindowSize(800, 600);
					require(GlInterop.currentTarget(fresh).viewport().equals(new PixelRect(0, 0, 800, 600)), "the same size keeps the viewport");
				}
			} finally {
				GL11C.glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3]);
				GL11C.glScissor(savedScissor[0], savedScissor[1], savedScissor[2], savedScissor[3]);
			}
		});
		check("passes: a resolve is the pass's own write, no hand-back, and the scissor test the facade had is back", () -> {
			try (GlDevice fresh = new GlDevice(new GlStateCache())) {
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
					// the scissor test as the facade applied it (its box is the pass's: the area)
					if (scissorTest) {
						GL11C.glEnable(GL11C.GL_SCISSOR_TEST);
					} else {
						GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
					}
					cache.flagStates().get(Flag.flag_scissorTest).current = scissorTest;
					final long handBacks = cache.handBackCount();
					try (Frame frame = fresh.beginFrame()) {
						try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("resolve",
								List.of(new ColorAttachment(TextureView.of(msaa), LoadOp.CLEAR, StoreOp.DONT_CARE, Color.BLUE, TextureView.of(color))),
								new DepthAttachment(TextureView.of(msaaDepth), LoadOp.CLEAR, StoreOp.DONT_CARE, 0.25f, TextureView.of(depth),
										DepthResolve.ANY),
								null))) {
							require(!cache.isApiTouched(), "the clears are the pass's own writes");
						}
						require(!cache.isApiTouched(), "the resolves of the close are the pass's own writes (scissor test " + scissorTest + ")");
						require(GL11C.glIsEnabled(GL11C.GL_SCISSOR_TEST) == scissorTest && cache.isFlagApplied(Flag.flag_scissorTest) == scissorTest,
								"the scissor test the facade had is back: " + scissorTest);
						require(cache.handBackCount() == handBacks, "no hand-back for a pass the API only cleared and resolved: "
								+ (cache.handBackCount() - handBacks) + " (scissor test " + scissorTest + ")");
						// a readback is a write of the API outside a pass (its read framebuffer, its pack alignment): not counted above
						final PixelData pixels = frame.encoder().readback(TextureView.of(color), new PixelRect(0, 0, 16, 16)).await();
						require((pixels.data()[0] & 0xFF) == 0 && (pixels.data()[2] & 0xFF) == 255, "the colour was resolved, blue");
					}
				}
				GL11C.glDisable(GL11C.GL_SCISSOR_TEST);
				for (final GpuTexture texture : List.of(msaa, msaaDepth, color, depth)) {
					fresh.destroyLater(texture);
				}
			}
		});
		check("facade: the attachment and storage entries get the facade's state back after the API wrote, the tracker follows OpenGL", () -> {
			// the facade works on the shared cache: a device that takes it is the one whose tracker the facade writes
			try (GlDevice shared = new GlDevice()) {
				final GlStateCache cache = shared.cache();
				final GlState tracker = cache.tracker();
				final GpuTexture target = shared.createTexture(new TextureDesc("handBack", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1,
						1, EnumSet.of(TextureUsage.COLOR_TARGET)));
				final int framebuffer = OpenGL.glGenFramebuffers();
				OpenGL.bindFramebuffer(framebuffer);
				final int color = OpenGL.glGenTextures();
				OpenGL.bindTexture2D(color);
				OpenGL.glTexImage2D(0, GL11C.GL_RGBA8, 16, 8, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
				OpenGL.glFramebufferTexture2D(GL30C.GL_COLOR_ATTACHMENT0, color);
				final int renderbuffer = OpenGL.glGenRenderbuffers();
				OpenGL.glBindRenderbuffer(renderbuffer);
				OpenGL.glRenderbufferStorage(GL14C.GL_DEPTH_COMPONENT24, 16, 8);
				OpenGL.glFramebufferRenderbuffer(GL30C.GL_DEPTH_ATTACHMENT, renderbuffer);
				final int unit = tracker.getActiveTexture();
				// a texture of the API, bound on the unit the facade uses: what a draw of the API leaves behind
				final int intruder = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
				final Runnable apiWrites = () -> {
					try (Frame frame = shared.beginFrame()) {
						try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("api",
								List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR, StoreOp.STORE, Color.RED, null)), null, null))) {
							pass.clearColor(new PixelRect(0, 0, 2, 2), 0, Color.GREEN);
						}
					}
					cache.bindTexture(unit, GlStateCache.TARGET_2D, intruder, GlWriter.INSTANCE);
					require(cache.isApiTouched(), "the API wrote");
				};
				final Runnable inSync = () -> {
					require(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) == tracker.getDrawFramebuffer(), "the framebuffer follows OpenGL");
					require(GL11C.glGetInteger(GL13C.GL_ACTIVE_TEXTURE) - GL13C.GL_TEXTURE0 == tracker.getActiveTexture(), "the unit follows OpenGL");
					require(GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D) == tracker.getTexture2D(unit),
							"the texture follows OpenGL: " + GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D) + " against " + tracker.getTexture2D(unit));
					require(GL11C.glGetInteger(GL30C.GL_RENDERBUFFER_BINDING) == renderbuffer, "the renderbuffer follows OpenGL");
				};
				inSync.run();
				apiWrites.run();
				OpenGL.glTexImage2D(0, GL11C.GL_RGBA8, 32, 16, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
				require(!cache.isApiTouched(), "glTexImage2D gave the state back");
				require(GL45C.glGetTextureLevelParameteri(color, 0, GL11C.GL_TEXTURE_WIDTH) == 32, "the image went to the facade's texture");
				require(GL45C.glGetTextureLevelParameteri(intruder, 0, GL11C.GL_TEXTURE_WIDTH) == 0, "and not to the texture of the API");
				inSync.run();
				apiWrites.run();
				OpenGL.glTexSubImage2D(0, 0, 0, 1, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, new byte[] { 1, 2, 3, 4 });
				require(!cache.isApiTouched(), "glTexSubImage2D gave the state back");
				inSync.run();
				final int other = OpenGL.glGenTextures();
				OpenGL.bindTexture2D(other);
				OpenGL.glTexImage2D(0, GL11C.GL_RGBA8, 16, 8, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE);
				apiWrites.run();
				OpenGL.glFramebufferTexture2D(GL30C.GL_COLOR_ATTACHMENT0, other);
				require(!cache.isApiTouched(), "glFramebufferTexture2D gave the state back");
				require(GL45C.glGetNamedFramebufferAttachmentParameteri(framebuffer, GL30C.GL_COLOR_ATTACHMENT0,
						GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) == other, "the facade's framebuffer got the texture");
				inSync.run();
				final int second = OpenGL.glGenRenderbuffers();
				apiWrites.run();
				OpenGL.glBindRenderbuffer(second);
				require(!cache.isApiTouched(), "glBindRenderbuffer gave the state back");
				apiWrites.run();
				OpenGL.glRenderbufferStorage(GL14C.GL_DEPTH_COMPONENT24, 16, 8);
				require(!cache.isApiTouched(), "glRenderbufferStorage gave the state back");
				apiWrites.run();
				OpenGL.glFramebufferRenderbuffer(GL30C.GL_DEPTH_ATTACHMENT, second);
				require(!cache.isApiTouched(), "glFramebufferRenderbuffer gave the state back");
				require(GL45C.glGetNamedFramebufferAttachmentParameteri(framebuffer, GL30C.GL_DEPTH_ATTACHMENT,
						GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) == second, "the facade's framebuffer got the renderbuffer");
				require(GL11C.glGetInteger(GL30C.GL_RENDERBUFFER_BINDING) == second, "the renderbuffer bound is the facade's");
				OpenGL.glBindRenderbuffer(0);
				OpenGL.bindFramebuffer(0);
				OpenGL.glDeleteFramebuffers(framebuffer);
				OpenGL.glDeleteTextures(color);
				OpenGL.glDeleteTextures(other);
				OpenGL.glDeleteRenderbuffers(renderbuffer);
				OpenGL.glDeleteRenderbuffers(second);
				GL11C.glDeleteTextures(intruder);
				shared.destroyLater(target);
			}
		});
		check("GlInterop: the facade's framebuffer as a target, a facade texture wrapped, a texture of the API named", () -> {
			// a framebuffer of the facade: a colour texture and a depth renderbuffer, bound with a viewport
			final int color = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
			GL45C.glTextureStorage2D(color, 1, GL11C.GL_RGBA8, 16, 8);
			final int depthBuffer = GL45C.glCreateRenderbuffers();
			GL45C.glNamedRenderbufferStorage(depthBuffer, GL14C.GL_DEPTH_COMPONENT24, 16, 8);
			final int framebuffer = GL45C.glCreateFramebuffers();
			GL45C.glNamedFramebufferTexture(framebuffer, GL30C.GL_COLOR_ATTACHMENT0, color, 0);
			GL45C.glNamedFramebufferRenderbuffer(framebuffer, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_RENDERBUFFER, depthBuffer);
			GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
			device.cache().tracker().setDrawFramebuffer(framebuffer);
			device.cache().tracker().setReadFramebuffer(framebuffer);
			GL11C.glViewport(2, 1, 12, 6);
			device.cache().tracker().setViewport(2, 1, 12, 6);
			final GlInterop.Target target = GlInterop.currentTarget(device);
			require(target.framebuffer() == framebuffer && target.width() == 16 && target.height() == 8 && target.samples() == 1,
					"the target " + target);
			require(target.viewport().equals(new PixelRect(2, 1, 12, 6)), "its viewport " + target.viewport());
			require(target.color().texture().desc().format() == TextureFormat.RGBA8
					&& target.depth().texture().desc().format() == TextureFormat.DEPTH24, "its formats");
			// the facade's scissor: its test as asked for, its box; clip() keeps the box inside the attachments, or is all of them
			final boolean scissorBefore = device.cache().tracker().isEnabled(Flag.flag_scissorTest);
			device.cache().tracker().setScissor(-3, 2, 10, 20);
			device.cache().tracker().setFlag(Flag.flag_scissorTest, false);
			final GlInterop.Target unclipped = GlInterop.currentTarget(device);
			require(!unclipped.scissorTest() && unclipped.scissor().equals(new PixelRect(-3, 2, 10, 20))
					&& unclipped.clip().equals(new PixelRect(0, 0, 16, 8)), "the scissor box off: " + unclipped.clip());
			device.cache().tracker().setFlag(Flag.flag_scissorTest, true);
			final GlInterop.Target clipped = GlInterop.currentTarget(device);
			require(clipped.scissorTest() && clipped.clip().equals(new PixelRect(0, 2, 7, 6)), "the scissor box on: " + clipped.clip());
			device.cache().tracker().setFlag(Flag.flag_scissorTest, scissorBefore);
			// what a migrated caller pays per view and per frame (measure only: the time depends on the machine)
			final int calls = 20000;
			final long start = System.nanoTime();
			for (int i = 0; i < calls; i++) {
				GlInterop.currentTarget(device);
			}
			System.out.println("INFO GlInterop.currentTarget on a framebuffer of the facade: " + (System.nanoTime() - start) / calls
					+ " ns per call" + (DebugSetting.enabled() ? " (gale.debug: checked against OpenGL at each call)" : ""));
			// the views are kept from call to call, until the facade changes what the framebuffer holds
			final GlInterop.Target kept = GlInterop.currentTarget(device);
			require(kept.color() == target.color() && kept.depth() == target.depth(), "the same views from call to call");
			device.cache().renderbufferBound(depthBuffer);
			GL45C.glNamedRenderbufferStorage(depthBuffer, GL14C.GL_DEPTH_COMPONENT24, 16, 8);
			device.cache().renderbufferStorageSet();
			final GlInterop.Target renewed = GlInterop.currentTarget(device);
			require(renewed.depth() != target.depth() && renewed.depth().texture().desc().equals(target.depth().texture().desc()),
					"the depth read again once the facade gave its renderbuffer a storage");
			device.cache().renderbufferBound(0);
			final GpuTexture own = device.createTexture(new TextureDesc("own", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 16, 8, 1, 1, 1,
					EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
			try (Frame frame = device.beginFrame()) {
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("facade target",
						List.of(new ColorAttachment(target.color(), LoadOp.CLEAR, StoreOp.STORE, Color.BLUE, null)),
						new DepthAttachment(target.depth(), LoadOp.LOAD, StoreOp.STORE, 1f, null, null), null))) {
					require(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) == framebuffer, "the pass binds the facade's framebuffer");
				}
				boolean refused = false;
				try {
					frame.encoder().beginPass(new RenderPassDesc("mixed",
							List.of(new ColorAttachment(target.color(), LoadOp.LOAD, StoreOp.STORE, null, null)),
							new DepthAttachment(TextureView.of(own), LoadOp.LOAD, StoreOp.STORE, 1f, null, null), null));
				} catch (final IllegalArgumentException e) {
					refused = true;
				}
				require(refused, "a pass mixing the facade's views and a texture of the device is refused");
			}
			require(GL11C.glGetInteger(GL30C.GL_DRAW_FRAMEBUFFER_BINDING) == framebuffer, "the facade's framebuffer is bound again");
			// the facade's texture, wrapped, read by the API: the blue of the pass
			final GpuTexture wrapped = GlInterop.wrap(device, color, new TextureDesc("facade.color", TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
					16, 8, 1, 1, 1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			try (Frame frame = device.beginFrame()) {
				final byte[] data = frame.encoder().readback(TextureView.of(wrapped), new PixelRect(0, 0, 16, 8)).await().data();
				require((data[0] & 0xFF) == 0 && (data[2] & 0xFF) == 255 && (data[data.length - 2] & 0xFF) == 255, "blue read back");
			}
			// a texture of the API named for the facade gets the parameters of a sampler; the window and the facade's views are refused
			final int name = GlInterop.glName(own, SamplerDesc.SHADOW);
			require(GL45C.glGetTextureParameteri(name, GL14C.GL_TEXTURE_COMPARE_MODE) == GL30C.GL_COMPARE_REF_TO_TEXTURE,
					"the comparison of the sampler set on the texture");
			boolean refused = false;
			try {
				GlInterop.glName(target.color().texture());
			} catch (final IllegalArgumentException e) {
				refused = true;
			}
			require(refused, "the name of a view of the facade's framebuffer is refused");
			// the framebuffers of a wrapped texture go at destroyLater, not when the facade's name is released frames later (GL may
			// give the name to another texture by then), and when the facade deletes the name first
			final int cached = device.framebuffers().size();
			device.framebuffers().get(new FramebufferKey(List.of(new FramebufferKey.Attachment(color, false, false, 0, 0, false)), null), "wrapped");
			require(device.framebuffers().size() == cached + 1, "a framebuffer of the wrapped texture is cached");
			final int color2 = GL45C.glCreateTextures(GL11C.GL_TEXTURE_2D);
			GL45C.glTextureStorage2D(color2, 1, GL11C.GL_RGBA8, 16, 8);
			final GpuTexture wrapped2 = GlInterop.wrap(device, color2, new TextureDesc("facade.color2", TextureKind.TEXTURE_2D,
					TextureFormat.RGBA8, 16, 8, 1, 1, 1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			device.framebuffers().get(new FramebufferKey(List.of(new FramebufferKey.Attachment(color2, false, false, 0, 0, false)), null), "wrapped2");
			require(device.framebuffers().size() == cached + 2, "a framebuffer of the second wrapped texture is cached");
			device.cache().textureDeleted(color2);
			GL11C.glDeleteTextures(color2);
			require(device.framebuffers().size() == cached + 1, "the facade deleting a name drops the framebuffers that use it");
			device.destroyLater(wrapped2);
			// destroying the wrapped texture leaves it to the facade
			device.destroyLater(wrapped);
			require(device.framebuffers().size() == cached, "destroyLater of a wrapped texture drops its framebuffers now");
			device.destroyLater(own);
			for (int i = 0; i < 3; i++) {
				try (Frame frame = device.beginFrame()) {
					frame.index();
				}
			}
			require(GL11C.glIsTexture(color), "the facade's texture is the facade's to delete");
			require(!GL11C.glIsTexture(name), "the texture of the API is deleted");
			GL30C.glBindFramebuffer(GL30C.GL_FRAMEBUFFER, 0);
			device.cache().tracker().setDrawFramebuffer(0);
			device.cache().tracker().setReadFramebuffer(0);
			require(device.foreignTargets().size() == 1, "the facade's framebuffer is kept");
			device.cache().framebufferDeleted(framebuffer);
			GL45C.glDeleteFramebuffers(framebuffer);
			require(device.foreignTargets().size() == 0, "the facade deleting its framebuffer drops its views");
			GL11C.glDeleteTextures(color);
			GL30C.glDeleteRenderbuffers(depthBuffer);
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
			require(!GL11C.glIsEnabled(GL30C.GL_FRAMEBUFFER_SRGB), "GL_FRAMEBUFFER_SRGB is off before the blits");
			TransferScenarios.srgbBlits(device, System.out::println);
			TransferScenarios.srgbMips(device, System.out::println);
			// the blit turned it on for itself only: the clear of the next pass must not be encoded
			require(!GL11C.glIsEnabled(GL30C.GL_FRAMEBUFFER_SRGB), "GL_FRAMEBUFFER_SRGB is off again after the blits");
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
		check("interruptible pass: the facade gets back the viewport the pass had when it opened, and takes the scope's again (what ewol's UiFrame does at an interruption)", () -> {
			// the facade works on the shared cache: a device that takes it is the one whose tracker the facade writes
			try (GlDevice shared = new GlDevice()) {
				final GpuTexture side = shared.createTexture(new TextureDesc("viewport side", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC)));
				final int[] box = new int[4];
				final AtomicInteger interruptions = new AtomicInteger();
				try (Frame frame = shared.beginFrame()) {
					OpenGL.setViewPort(new Vector2i(0, 0), new Vector2i(50, 40));
					frame.encoder().beginPass(new RenderPassDesc("ui", List.of(new ColorAttachment(TextureView.of(side), LoadOp.CLEAR, StoreOp.STORE,
							new Color(0f, 0f, 0f, 1f), null)), null, null, interruptions::incrementAndGet));
					// the scope of a widget, in the facade (the bridge of ewol)
					OpenGL.setViewPort(new Vector2i(10, 12), new Vector2i(20, 24));
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 10, 12, 20, 24 }), "the facade's viewport inside the pass: " + Arrays.toString(box));
					frame.encoder().readback(TextureView.of(side), new PixelRect(0, 0, 4, 4));
					require(interruptions.get() == 1, "the readback did not interrupt");
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 0, 0, 50, 40 }), "the close of the pass gives the facade the viewport it had at the opening: " + Arrays.toString(box));
					OpenGL.setViewPort(new Vector2i(10, 12), new Vector2i(20, 24));
					GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
					require(Arrays.equals(box, new int[] { 10, 12, 20, 24 }), "the facade takes the scope's viewport again: " + Arrays.toString(box));
					require(shared.cache().tracker().isViewport(10, 12, 20, 24), "and its tracker follows");
				}
				shared.destroyLater(side);
			}
		});
		check("dither: off on the context the device was made for", () -> {
			require(!GL11C.glIsEnabled(GL11C.GL_DITHER), "GL_DITHER is on: the device switches it off once, the interface no longer does it every frame");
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
