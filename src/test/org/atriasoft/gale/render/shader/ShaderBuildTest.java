package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The build tool: the cases that need no tool always run, the others when glslc and spirv-cross are installed. */
class ShaderBuildTest {
	private static final Path SOURCES = Path.of("src/resources");
	private static final String SAMPLE = "resources/gale/data/sample/litShadow";

	private static ShaderBuild.Result build(final List<Path> sources, final Path out, final Path work, final boolean force) {
		return ShaderBuild.build(sources, out, work, null, force, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
	}

	private static String read(final Path file) throws IOException {
		return Files.readString(file, StandardCharsets.UTF_8);
	}

	private static void write(final Path file, final String text) throws IOException {
		Files.createDirectories(file.getParent());
		Files.writeString(file, text, StandardCharsets.UTF_8);
	}

	@Test
	void aModuleWithoutNativeShaderNeedsNoTool(@TempDir final Path directory) throws IOException {
		write(directory.resolve("src/resources/resources/lib/data/old.vert"), "#version 400 core\nvoid main() {}\n");
		write(directory.resolve("src/resources/resources/lib/data/older.frag"), "void main() {}\n");
		final String previous = System.getProperty("gale.glslc");
		System.setProperty("gale.glslc", "/nonexistent/glslc");
		try {
			final ShaderBuild.Result result = build(List.of(directory.resolve("src/resources")), directory.resolve("out"), directory.resolve("work"), false);
			assertEquals(new ShaderBuild.Result(0, 0, 2, List.of()), result);
			assertFalse(Files.exists(directory.resolve("out")), "nothing is written for legacy shaders");
		} finally {
			restore("gale.glslc", previous);
		}
	}

	@Test
	void aNativeShaderWithoutTheToolsFailsWithTheWayToInstallThem(@TempDir final Path directory) throws IOException {
		write(directory.resolve("src/resources/resources/lib/data/new.vert"), "#version 450\nvoid main() { gl_Position = vec4(0.0); }\n");
		final String previous = System.getProperty("gale.spirvcross");
		System.setProperty("gale.spirvcross", "/nonexistent/spirv-cross");
		try {
			final IllegalStateException error = assertThrows(IllegalStateException.class,
					() -> build(List.of(directory.resolve("src/resources")), directory.resolve("out"), directory.resolve("work"), false));
			assertTrue(error.getMessage().contains("spirv-cross") && error.getMessage().contains("pacman -S"), error.getMessage());
			assertTrue(error.getMessage().contains("native"), error.getMessage());
		} finally {
			restore("gale.spirvcross", previous);
		}
	}

	private static void restore(final String property, final String previous) {
		if (previous == null) {
			System.clearProperty(property);
		} else {
			System.setProperty(property, previous);
		}
	}

	@Test
	void theSampleBuildsToTheCommittedReflection(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path out = directory.resolve("classes");
		final Path work = directory.resolve("work");
		final ShaderBuild.Result result = build(List.of(SOURCES), out, work, false);
		assertEquals(List.of(), result.failures());
		assertEquals(2, result.built());
		for (final ShaderStage stage : ShaderStage.values()) {
			final String base = SAMPLE + "." + stage.extension();
			assertTrue(Files.size(out.resolve(base + ".spv")) > 0, base + ".spv");
			assertEquals(SampleFixtures.text("litShadow." + stage.extension() + ".refl.json"), read(out.resolve(base + ".refl.json")),
					base + ".refl.json differs from the committed fixture: run tools/refresh-shader-fixtures.sh");
		}
		final String fragment = read(out.resolve(SAMPLE + ".frag.gl"));
		assertTrue(fragment.startsWith("#version 450"));
		assertTrue(fragment.contains("layout(binding = 16) uniform sampler2D in_textureBase;"), "set 1 binding 0 is unit 16");
		assertTrue(fragment.contains("layout(binding = 1) uniform sampler2DShadow in_shadowMap[12];"));
		assertTrue(fragment.contains("layout(binding = 16, std140) uniform Draw"), "the Draw block of set 2 is point 16");
		assertTrue(fragment.contains("uniform Push gale_push;"), "the push constants are a plain uniform struct");
		assertFalse(fragment.contains("set ="), "no set is left in the GL source");
		assertTrue(read(out.resolve(SAMPLE + ".vert.gl")).contains("gale_push.in_matrixTransformation"));
	}

	@Test
	void aBuildThatChangedNothingBuildsNothing(@TempDir final Path directory) {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path out = directory.resolve("classes");
		assertEquals(2, build(List.of(SOURCES), out, directory.resolve("work"), false).built());
		final ShaderBuild.Result again = build(List.of(SOURCES), out, directory.resolve("work"), false);
		assertEquals(0, again.built());
		assertEquals(2, again.upToDate());
		assertEquals(2, build(List.of(SOURCES), out, directory.resolve("work"), true).built(), "force rebuilds");
	}

	@Test
	void aChangeInAnIncludeRebuildsTheStagesThatUseIt(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/inc.glsl"), "layout(location = 0) out vec4 out_Color;\n");
		write(sources.resolve("resources/lib/data/t.frag"), "#version 450\n#include \"lib:inc.glsl\"\nvoid main() { out_Color = vec4(1.0); }\n");
		final Path out = directory.resolve("out");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built());
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).upToDate());
		write(sources.resolve("resources/lib/data/inc.glsl"), "layout(location = 0) out vec4 out_Color; // changed\n");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built());
	}

	@Test
	void aShaderTheCompilerRefusesFailsTheBuildWithItsMessage(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/bad.frag"), "#version 450\nvoid main() { undefinedCall(); }\n");
		final ShaderBuild.Result result = build(List.of(sources), directory.resolve("out"), directory.resolve("work"), false);
		assertEquals(1, result.failures().size());
		assertTrue(result.failures().get(0).contains("lib/data/bad.frag") && result.failures().get(0).contains("undefinedCall"), result.failures().get(0));
	}

	@Test
	void aShaderThatBreaksTheConventionsFailsTheBuild(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/odd.frag"), "#version 450\nlayout(set = 3, binding = 0) uniform sampler2D in_t;\n"
				+ "layout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = texture(in_t, vec2(0.0)); }\n");
		final ShaderBuild.Result result = build(List.of(sources), directory.resolve("out"), directory.resolve("work"), false);
		assertEquals(1, result.failures().size());
		assertTrue(result.failures().get(0).contains("set 3"), result.failures().get(0));
	}

	@Test
	void aVertexAndAFragmentThatDoNotFitFailTheBuild(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/p.vert"), "#version 450\nlayout(location = 0) out vec2 io_a;\nvoid main() { io_a = vec2(1.0); gl_Position = vec4(0.0); }\n");
		write(sources.resolve("resources/lib/data/p.frag"), "#version 450\nlayout(location = 0) in vec3 io_a;\nlayout(location = 0) out vec4 out_Color;\n"
				+ "void main() { out_Color = vec4(io_a, 1.0); }\n");
		final ShaderBuild.Result result = build(List.of(sources), directory.resolve("out"), directory.resolve("work"), false);
		assertEquals(1, result.failures().size());
		assertTrue(result.failures().get(0).contains("location 0"), result.failures().get(0));
	}
}
