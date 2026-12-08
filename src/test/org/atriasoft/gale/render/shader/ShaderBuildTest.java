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

import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.UniformType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The build tool: the cases that need no tool always run, the others when glslc and spirv-cross are installed. */
class ShaderBuildTest {
	private static final Path SOURCES = Path.of("src/test/resources");
	private static final String SAMPLE = "resources/gale/data/sample/litShadow";
	/** The native stages of the test resources: the two of the sample, the seven of the native twins of the render API check. */
	private static final int TEST_RESOURCE_STAGES = 9;
	/** The native twins of the render API check, whose reflection files are committed too. */
	private static final List<String> CHECK_STAGES = List.of("color.vert", "color.frag", "textured.vert", "textured.frag", "depth.frag",
			"depthOnly.frag", "shadow.frag");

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
	void theEarlyCheckNamesTheMissingToolOnlyWhenANativeShaderExists(@TempDir final Path directory) throws IOException {
		final Path legacy = directory.resolve("legacy/resources");
		write(legacy.resolve("resources/lib/data/old.vert"), "#version 400 core\nvoid main() {}\n");
		final Path natives = directory.resolve("natives/resources");
		write(natives.resolve("resources/lib/data/new.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(1.0); }\n");
		final String previous = System.getProperty("gale.glslc");
		System.setProperty("gale.glslc", "/nonexistent/glslc");
		try {
			ShaderBuild.requireToolsForNativeShaders(List.of(legacy));
			final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> ShaderBuild.requireToolsForNativeShaders(List.of(natives)));
			assertTrue(failure.getMessage().contains("missing glslc"), failure.getMessage());
			assertTrue(failure.getMessage().contains("-Dgale.glslc=PATH") && failure.getMessage().contains("ignore -Dexec.skip"), failure.getMessage());
		} finally {
			restore("gale.glslc", previous);
		}
	}

	@Test
	void aNativeShaderOutsideTheDataFolderFailsOnItsOwnWithoutTheTools(@TempDir final Path directory) throws IOException {
		write(directory.resolve("src/resources/resources/lib/other/odd.vert"), "#version 450\nvoid main() { gl_Position = vec4(0.0); }\n");
		final String previous = System.getProperty("gale.glslc");
		System.setProperty("gale.glslc", "/nonexistent/glslc");
		try {
			final ShaderBuild.Result result = build(List.of(directory.resolve("src/resources")), directory.resolve("out"), directory.resolve("work"), false);
			assertEquals(1, result.failures().size());
			assertTrue(result.failures().get(0).contains("lib/other/odd.vert") && result.failures().get(0).contains("resources/<lib>/data/"),
					result.failures().get(0));
		} finally {
			restore("gale.glslc", previous);
		}
	}

	@Test
	void theOutputsOfADeletedShaderAreRemovedWithoutTheTools(@TempDir final Path directory) throws IOException {
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/old.vert"), "#version 400 core\nvoid main() {}\n");
		final Path out = directory.resolve("out");
		final String[] names = { "gone.vert.spv", "gone.vert.refl.json", "gone.vert.gl", "gone.vert.chain", "gone.frag.spv", "old.vert.gl", "old.vert.spv" };
		for (final String name : names) {
			write(out.resolve("resources/lib/data/" + name), "x");
		}
		write(out.resolve("resources/lib/data/old.vert"), "#version 400 core\nvoid main() {}\n");
		write(out.resolve("resources/lib/data/notes.spv"), "x");
		final String previous = System.getProperty("gale.glslc");
		System.setProperty("gale.glslc", "/nonexistent/glslc");
		try {
			build(List.of(sources), out, directory.resolve("work"), false);
		} finally {
			restore("gale.glslc", previous);
		}
		for (final String name : names) {
			assertFalse(Files.exists(out.resolve("resources/lib/data/" + name)), name + " has no native source any more");
		}
		assertTrue(Files.exists(out.resolve("resources/lib/data/old.vert")), "a copied source is not an output");
		assertTrue(Files.exists(out.resolve("resources/lib/data/notes.spv")), "a file that is not the output of a stage stays");
	}

	@Test
	void aNativeShaderTurnedLegacyOrDeletedLosesItsOutputs(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/a.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(1.0); }\n");
		write(sources.resolve("resources/lib/data/b.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(0.5); }\n");
		final Path out = directory.resolve("out");
		assertEquals(2, build(List.of(sources), out, directory.resolve("work"), false).built());
		for (final String suffix : new String[] { ".spv", ".refl.json", ".gl", ".chain" }) {
			assertTrue(Files.exists(out.resolve("resources/lib/data/a.frag" + suffix)), suffix);
		}
		Files.delete(sources.resolve("resources/lib/data/a.frag"));
		write(sources.resolve("resources/lib/data/b.frag"), "#version 400 core\nvoid main() {}\n");
		write(sources.resolve("resources/lib/data/c.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(0.1); }\n");
		final ShaderBuild.Result result = build(List.of(sources), out, directory.resolve("work"), false);
		assertEquals(1, result.built());
		for (final String suffix : new String[] { ".spv", ".refl.json", ".gl", ".chain" }) {
			assertFalse(Files.exists(out.resolve("resources/lib/data/a.frag" + suffix)), "deleted a" + suffix);
			assertFalse(Files.exists(out.resolve("resources/lib/data/b.frag" + suffix)), "legacy b" + suffix);
			assertTrue(Files.exists(out.resolve("resources/lib/data/c.frag" + suffix)), "new c" + suffix);
		}
	}

	@Test
	void aChangeOfTheChainOrOfTheSourceRebuilds(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/t.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(1.0); }\n");
		final Path out = directory.resolve("out");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built());
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).upToDate());
		final Path chain = out.resolve("resources/lib/data/t.frag.chain");
		assertTrue(read(chain).startsWith("sha256:"), "the fingerprint of the chain is written");
		write(chain, "sha256:from-another-compiler");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built(), "another chain (tools, rules, slots) rebuilds");
		Files.delete(chain);
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built(), "a missing output rebuilds");
		final Path reflection = out.resolve("resources/lib/data/t.frag.refl.json");
		write(reflection, read(reflection).replaceFirst("\"sourceHash\"\\s*:\\s*\"[^\"]*\"", "\"sourceHash\": \"sha256:stale\""));
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built(), "a stale source hash rebuilds");
	}

	@Test
	void aStageThatFailsLeavesNoOutputsBehind(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		final Path file = sources.resolve("resources/lib/data/t.frag");
		write(file, "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(1.0); }\n");
		final Path out = directory.resolve("out");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).built());
		write(file, "#version 450\nvoid main() { undefinedCall(); }\n");
		assertEquals(1, build(List.of(sources), out, directory.resolve("work"), false).failures().size());
		assertFalse(Files.exists(out.resolve("resources/lib/data/t.frag.spv")), "the old outputs of a failing shader would run its old code");
	}

	@Test
	void theGlSourceOfTheSampleLinksWithItsVertexStage(@TempDir final Path directory) throws IOException, InterruptedException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		assumeTrue(commandExists("glslangValidator"), "glslangValidator is not installed");
		final Path out = directory.resolve("classes");
		assertEquals(List.of(), build(List.of(SOURCES), out, directory.resolve("work"), false).failures());
		// glslangValidator takes the stage from the extension: the two stages are copied under it
		final Path vertex = directory.resolve("link/litShadow.vert");
		final Path fragment = directory.resolve("link/litShadow.frag");
		write(vertex, read(out.resolve(SAMPLE + ".vert.gl")));
		write(fragment, read(out.resolve(SAMPLE + ".frag.gl")));
		final ToolProcess.Result result = ToolProcess.run(List.of("glslangValidator", "-l", vertex.toString(), fragment.toString()), directory, 60);
		assertFalse(result.timedOut(), "glslangValidator timed out");
		assertEquals(0, result.exit(), result.output());
	}

	private static boolean commandExists(final String command) {
		try {
			return !ToolProcess.run(List.of(command, "--version"), null, 30).timedOut();
		} catch (final IOException e) {
			return false;
		} catch (final InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	@Test
	void thePushInstanceIsRenamedAtItsDeclarationAndItsUsesOnly() {
		final String glsl = "struct Push\n{\n    mat4 mvp;\n};\n\nuniform Push _87;\n\nvoid main()\n{\n    float s = _87.mvp[0].x + _87 . mvp[1].y;\n    float _870 = x._87.y;\n}\n";
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("mvp", UniformType.MAT4).build();
		final String renamed = ShaderBuild.renamePushInstance(glsl, "_87", push);
		assertTrue(renamed.contains("uniform Push gale_push;"), renamed);
		assertTrue(renamed.contains("gale_push.mvp[0].x + gale_push . mvp[1].y"), renamed);
		assertTrue(renamed.contains("float _870 = x._87.y;"), "the name inside a longer name or after a dot is not an instance use: " + renamed);
		assertEquals("uniform Push gale_push;\n", ShaderBuild.renamePushInstance("uniform Push gale_push;\n", "gale_push", push));
	}

	@Test
	void aPushMemberSpelledLikeTheInstanceIsRefused() {
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("pc", UniformType.MAT4).build();
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ShaderBuild.renamePushInstance("struct Push { mat4 pc; };\nuniform Push pc;\n", "pc", push));
		assertTrue(error.getMessage().contains("'pc'") && error.getMessage().contains("block instance"), error.getMessage());
		final BlockLayout fine = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("mvp", UniformType.MAT4).build();
		assertEquals("struct Push { mat4 mvp; };\nuniform Push gale_push;\nx = gale_push.mvp;\n",
				ShaderBuild.renamePushInstance("struct Push { mat4 mvp; };\nuniform Push pc;\nx = pc.mvp;\n", "pc", fine));
		assertThrows(IllegalStateException.class, () -> ShaderBuild.renamePushInstance("nothing here\n", "pc", fine));
	}

	@Test
	void aPushInstanceWithAMemberOfTheSameNameFailsTheBuild(@TempDir final Path directory) throws IOException {
		assumeTrue(ShaderTools.available(), "glslc or spirv-cross is not installed");
		final Path sources = directory.resolve("src/resources");
		write(sources.resolve("resources/lib/data/p.vert"), "#version 450\nlayout(push_constant) uniform Push { mat4 pc; } pc;\n"
				+ "layout(location = 0) in vec4 in_pos;\nvoid main() { gl_Position = pc.pc * in_pos; }\n");
		write(sources.resolve("resources/lib/data/q.vert"), "#version 450\nlayout(push_constant) uniform Push { mat4 mvp; } pc;\n"
				+ "layout(location = 0) in vec4 in_pos;\nvoid main() { gl_Position = pc.mvp * in_pos; }\n");
		final Path out = directory.resolve("out");
		final ShaderBuild.Result result = build(List.of(sources), out, directory.resolve("work"), false);
		assertEquals(1, result.failures().size(), result.failures().toString());
		assertTrue(result.failures().get(0).contains("lib/data/p.vert") && result.failures().get(0).contains("block instance"), result.failures().get(0));
		assertTrue(read(out.resolve("resources/lib/data/q.vert.gl")).contains("uniform Push gale_push;"));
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
			assertTrue(error.getMessage().contains("-Dgale.spirvcross=") && error.getMessage().contains("ignore -Dexec.skip"), error.getMessage());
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
		assertEquals(ShaderBuildTest.TEST_RESOURCE_STAGES, result.built());
		for (final ShaderStage stage : ShaderStage.values()) {
			final String base = SAMPLE + "." + stage.extension();
			assertTrue(Files.size(out.resolve(base + ".spv")) > 0, base + ".spv");
			assertEquals(SampleFixtures.text("litShadow." + stage.extension() + ".refl.json"), read(out.resolve(base + ".refl.json")),
					base + ".refl.json differs from the committed fixture: run tools/refresh-shader-fixtures.sh");
		}
		for (final String stage : ShaderBuildTest.CHECK_STAGES) {
			final String name = "resources/gale/data/apicheck/native/" + stage;
			assertEquals(SampleFixtures.checkText(stage), read(out.resolve(name + ".refl.json")),
					name + ".refl.json differs from the committed fixture: run tools/refresh-shader-fixtures.sh");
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
		assertEquals(ShaderBuildTest.TEST_RESOURCE_STAGES, build(List.of(SOURCES), out, directory.resolve("work"), false).built());
		final ShaderBuild.Result again = build(List.of(SOURCES), out, directory.resolve("work"), false);
		assertEquals(0, again.built());
		assertEquals(ShaderBuildTest.TEST_RESOURCE_STAGES, again.upToDate());
		assertEquals(ShaderBuildTest.TEST_RESOURCE_STAGES, build(List.of(SOURCES), out, directory.resolve("work"), true).built(), "force rebuilds");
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
