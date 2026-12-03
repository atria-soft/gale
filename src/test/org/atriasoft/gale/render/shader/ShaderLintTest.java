package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.atriasoft.gale.render.shader.ShaderLint.FileReport;
import org.atriasoft.gale.render.shader.ShaderLint.Impact;
import org.atriasoft.gale.render.shader.ShaderLint.Issue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The rules of the legacy shader lint. */
class ShaderLintTest {
	private static Issue issue(final List<Issue> issues, final String rule) {
		return issues.stream().filter(candidate -> candidate.rule().equals(rule)).findFirst().orElse(null);
	}

	private static List<Issue> fragment(final String source) {
		return ShaderLint.analyze(source, ShaderStage.FRAGMENT);
	}

	@Test
	void aTypicalVersion400ShaderPortsMechanically() {
		final String source = "#version 400 core\n#ifdef GL_ES\nprecision mediump float;\n#endif\nuniform mat4 in_matrixView;\nuniform vec4 in_colors;\n"
				+ "uniform sampler2D in_textureBase;\nin vec2 io_uv;\nout vec4 out_Color;\nvoid main() { out_Color = texture(in_textureBase, io_uv); }\n";
		final List<Issue> issues = fragment(source);
		assertEquals(2, issue(issues, "no-location").count());
		assertEquals("in_matrixView, in_colors", issue(issues, "free-uniforms").detail());
		assertEquals(1, issue(issues, "samplers").count());
		assertEquals(Impact.MECHANICAL, issue(issues, "old-version").impact());
		assertTrue(issue(issues, "gl-es") != null);
		assertTrue(issues.stream().allMatch(found -> found.impact() == Impact.MECHANICAL), issues.toString());
	}

	@Test
	void theOldDialectNeedsCare() {
		final String source = "precision mediump float;\nuniform sampler2D in_tex;\nvarying vec2 v_uv;\nvoid main() { gl_FragColor = texture2D(in_tex, v_uv); }\n";
		final List<Issue> issues = fragment(source);
		assertEquals("no-version", issues.get(0).rule());
		assertEquals(Impact.CARE, issue(issues, "dialect-attribute-varying").impact());
		assertEquals(Impact.CARE, issue(issues, "dialect-fragment-output").impact());
		assertEquals(Impact.CARE, issue(issues, "dialect-texture-function").impact());
		assertTrue(issue(issues, "dialect-texture-function").detail().contains("texture2D"));
	}

	@Test
	void locatedVariablesAndCommentsAreNotFindings() {
		final String source = "#version 450\n// uniform float in_commented;\n/* attribute vec3 x;\n gl_FragColor */\nlayout(location = 0) in vec2 io_uv;\n"
				+ "layout (location = 0) out vec4 out_Color;\nvoid main() {}\n";
		assertEquals(List.of(), fragment(source));
	}

	@Test
	void depthAndCoordinateConventionsNeedCare() {
		final String source = "#version 400 core\nuniform sampler2DShadow in_shadowMap[12];\nuniform int in_count;\nfloat shadowSample(int i) {\n"
				+ "\tvec3 p = vec3(0.5) * 0.5 + 0.5;\n\treturn texture(in_shadowMap[i], p);\n}\nvoid main() {\n\tgl_FragDepth = gl_FragCoord.z;\n\tfloat a = texture(in_shadowMap[3], vec3(0.0));\n}\n";
		final List<Issue> issues = fragment(source);
		assertTrue(issue(issues, "frag-depth-write") != null);
		assertTrue(issue(issues, "frag-coord") != null);
		assertTrue(issue(issues, "shadow-depth-remap") != null);
		final Issue dynamic = issue(issues, "sampler-array-dynamic-index");
		assertEquals(1, dynamic.count(), "the constant index and the declaration are not dynamic");
		assertEquals("in_shadowMap[i]", dynamic.detail());
		assertTrue(ShaderLint.analyze(source, ShaderStage.VERTEX).stream().noneMatch(found -> found.rule().equals("frag-coord")));
	}

	@Test
	void typesTheApiHasNoModelForAreFlagged() {
		final Issue issue = issue(fragment("#version 400\nuniform mat2 in_m;\nuniform uvec2 in_ids;\nuniform isampler2D in_t;\nvoid main() {}\n"),
				"unsupported-type");
		assertEquals(Impact.CARE, issue.impact());
		assertTrue(issue.detail().contains("mat2") && issue.detail().contains("uvec2") && issue.detail().contains("isampler2D"), issue.detail());
	}

	@Test
	void anIncludeWithoutLibraryIsMechanical() {
		final Issue issue = issue(fragment("#version 400\n#include \"shadow/csm.glsl\"\n#include \"ege:x.glsl\"\nvoid main() {}\n"), "include-without-library");
		assertEquals(1, issue.count());
		assertEquals("shadow/csm.glsl", issue.detail());
	}

	@Test
	void theVersionLineIsFoundAfterCommentsOnly() {
		assertEquals(450, ShaderSources.versionOf("// header\n/* block\n*/\n#version 450\n"));
		assertEquals(400, ShaderSources.versionOf("#version 400 core\n"));
		assertEquals(0, ShaderSources.versionOf("uniform float x;\n#version 450\n"));
		assertEquals(0, ShaderSources.versionOf(""));
		assertTrue(ShaderSources.isNative("#version 450\nvoid main() {}"));
		assertFalse(ShaderSources.isNative("#version 440\n"));
	}

	@Test
	void aCheckoutIsLintedAndTheReportSaysWhatEachNeeds(@TempDir final Path root) throws IOException {
		final Path data = root.resolve("mod/src/resources/resources/mod/data");
		Files.createDirectories(data);
		Files.writeString(data.resolve("a.vert"), "#version 400 core\nuniform mat4 in_m;\nlayout(location = 0) in vec3 in_position;\nvoid main() { gl_Position = in_m * vec4(in_position, 1.0); }\n",
				StandardCharsets.UTF_8);
		Files.writeString(data.resolve("b.frag"), "varying vec2 uv;\nvoid main() { gl_FragColor = vec4(uv, 0.0, 1.0); }\n", StandardCharsets.UTF_8);
		Files.writeString(data.resolve("n.frag"), "#version 450\nlayout(location = 0) out vec4 out_Color;\nvoid main() { out_Color = vec4(1.0); }\n", StandardCharsets.UTF_8);
		Files.createDirectories(root.resolve("mod/target"));
		Files.writeString(root.resolve("mod/target/skipped.frag"), "void main() {}", StandardCharsets.UTF_8);
		final List<FileReport> reports = ShaderLint.lint(root, "mod", false);
		assertEquals(2, reports.size(), "the native shader and the target folder are left out");
		assertTrue(reports.get(0).mechanical());
		assertFalse(reports.get(1).mechanical());
		final String markdown = ShaderLint.markdown(reports);
		assertTrue(markdown.contains("| mod | 2 | 1 | 1 |"), markdown);
		assertTrue(markdown.contains("`dialect-attribute-varying`"), markdown);
	}
}
