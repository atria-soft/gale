package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.shader.GlSlots;
import org.atriasoft.gale.render.shader.ReflectionJson;
import org.atriasoft.gale.render.shader.ShaderBuild;
import org.atriasoft.gale.render.shader.ShaderIncludes;
import org.atriasoft.gale.render.shader.ShaderStage;
import org.atriasoft.gale.render.shader.StageReflection;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The null device reads the reflection of a native program from the build outputs next to its sources (X.refl.json),
 * as the OpenGL device does: a headless application loads its native programs and draws them. The outputs are written
 * by hand here (the shader build needs glslc and spirv-cross, which mvn test does not).
 */
class NullDeviceNativeProgramTest {
	private static final String VERTEX_SOURCE = """
			#version 450
			layout(location = 0) in vec3 in_position;
			void main(void) {
				gl_Position = vec4(in_position, 1.0);
			}
			""";
	private static final String FRAGMENT_SOURCE = """
			#version 450
			layout(set = 2, binding = 0) uniform Draw {
				vec4 in_tint;
			};
			layout(location = 0) out vec4 out_Color;
			void main(void) {
				out_Color = in_tint;
			}
			""";
	private static final BlockLayout DRAW = BlockLayout.builder("Draw").add("in_tint", UniformType.VEC4).build();

	@TempDir
	Path folder;
	private NullDevice device;
	private Uri vertex;
	private Uri fragment;

	@BeforeEach
	void writeTheBuildOutputs() throws IOException {
		ShaderIncludes.invalidate();
		this.device = new NullDevice();
		this.vertex = stage("tiny.vert", VERTEX_SOURCE, new StageReflection(ShaderStage.VERTEX, ShaderDialect.NATIVE, "tiny.vert", "",
				List.of(new VertexInput("in_position", 0, UniformType.VEC3)), List.of(), List.of(), null));
		this.fragment = stage("tiny.frag", FRAGMENT_SOURCE, new StageReflection(ShaderStage.FRAGMENT, ShaderDialect.NATIVE, "tiny.frag", "",
				List.of(), List.of(new VertexInput("out_Color", 0, UniformType.VEC4)),
				List.of(new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, DRAW, GlSlots.block(2, 0))))), null));
	}

	@AfterEach
	void forgetTheSources() {
		ShaderIncludes.invalidate();
	}

	/** A source and its build outputs as the shader build writes them: X.spv (its content is not read here), X.refl.json. */
	private Uri stage(final String name, final String source, final StageReflection reflection) throws IOException {
		final Path path = this.folder.resolve(name);
		Files.writeString(path, source);
		final Uri uri = new Uri("FILE", path.toString());
		final StageReflection built = new StageReflection(reflection.stage(), reflection.dialect(), reflection.source(),
				ShaderBuild.sourceHash(ShaderIncludes.assemble(uri)), reflection.inputs(), reflection.outputs(), reflection.sets(),
				reflection.pushConstants());
		Files.write(this.folder.resolve(name + ".spv"), new byte[] { 3, 2, 35, 7 });
		Files.writeString(this.folder.resolve(name + ".refl.json"), ReflectionJson.write(built));
		return uri;
	}

	@Test
	void aNativeProgramHasTheReflectionOfItsBuildOutputsAndDraws() {
		final ShaderProgram program = this.device.loadProgram(this.vertex, this.fragment);
		final ProgramReflection reflection = program.reflection();
		assertEquals(ShaderDialect.NATIVE, reflection.dialect());
		assertNotNull(reflection.set(2));
		assertEquals(DRAW, reflection.set(2).binding(0).block());
		assertFalse(program.uniform("in_tint").isAbsent());
		final UniformData draw = UniformData.forBinding(2, reflection.set(2).binding(0));
		draw.set(program.uniform("in_tint"), 1f, 0.5f, 0.25f, 1f);
		final VertexLayout layout = new VertexLayout(List.of(new VertexBinding(0, 12, false)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0)));
		final Pipeline pipeline = this.device.pipeline(
				new PipelineState(program, layout, Topology.TRIANGLES, RasterState.DEFAULT, DepthState.OFF, BlendState.OPAQUE), "tiny");
		final GpuBuffer vertices = this.device.createBuffer(new BufferDesc("tiny.vertices", 36, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new float[] { -1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f }));
		try (Frame frame = this.device.beginFrame()) {
			try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("tiny",
					List.of(new ColorAttachment(frame.window().color(), LoadOp.LOAD, StoreOp.STORE, null, null)), null, null))) {
				pass.setPipeline(pipeline);
				pass.setVertexBuffer(0, vertices, 0);
				pass.setDrawUniforms(draw);
				pass.draw(3, 0);
			}
		}
		assertEquals(1, this.device.drawCalls());
	}

	@Test
	void aRegisteredReflectionWinsOverTheBuildOutputs() {
		final ProgramReflection registered = TestLayouts.program();
		this.device.registerProgram(this.vertex, this.fragment, registered);
		assertSame(registered, this.device.loadProgram(this.vertex, this.fragment).reflection());
	}

	@Test
	void staleBuildOutputsAreRefused() throws IOException {
		Files.writeString(this.folder.resolve("tiny.frag"), FRAGMENT_SOURCE.replace("in_tint;", "in_tint ;"));
		ShaderIncludes.invalidate();
		final RenderException error = assertThrows(RenderException.class, () -> this.device.loadProgram(this.vertex, this.fragment));
		assertTrue(error.getMessage().contains("stale"), error.getMessage());
	}

	@Test
	void aProgramWithOneNativeStageIsRefused() throws IOException {
		Files.delete(this.folder.resolve("tiny.frag.spv"));
		final RenderException error = assertThrows(RenderException.class, () -> this.device.loadProgram(this.vertex, this.fragment));
		assertTrue(error.getMessage().contains("same dialect"), error.getMessage());
	}

	@Test
	void aNativeSourceWithoutBuildOutputsIsRefusedAsTheOpenGlDeviceDoes() throws IOException {
		Files.delete(this.folder.resolve("tiny.vert.spv"));
		Files.delete(this.folder.resolve("tiny.frag.spv"));
		final RenderException refused = assertThrows(RenderException.class, () -> this.device.loadProgram(this.vertex, this.fragment));
		assertTrue(refused.getMessage().contains("a native (#version 450) shader has no build outputs"), refused.getMessage());
		assertTrue(refused.getMessage().contains("run the shader build"), refused.getMessage());
	}

	@Test
	void aLegacyProgramHasNoReflectionUnderTheNullBackend() throws IOException {
		final Path legacyVertex = this.folder.resolve("old.vert");
		final Path legacyFragment = this.folder.resolve("old.frag");
		Files.writeString(legacyVertex, "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }\n");
		Files.writeString(legacyFragment, "void main() { gl_FragColor = vec4(1.0); }\n");
		assertEquals(ProgramReflection.EMPTY,
				this.device.loadProgram(new Uri("FILE", legacyVertex.toString()), new Uri("FILE", legacyFragment.toString())).reflection());
	}
}
