package org.atriasoft.gale.render.shader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The committed reflection fixtures of the sample pair and of the native twins of the render API check (made by
 * tools/refresh-shader-fixtures.sh from the real tools).
 */
final class SampleFixtures {
	private SampleFixtures() {
	}

	static String text(final String name) {
		return SampleFixtures.read("sample/", name);
	}

	/** The reflection file of a native twin of the render API check ({@code color.vert}...), in {@code apicheck/}. */
	static String checkText(final String stage) {
		return SampleFixtures.read("apicheck/", stage + ".refl.json");
	}

	private static String read(final String folder, final String name) {
		try (InputStream stream = SampleFixtures.class.getResourceAsStream(folder + name)) {
			if (stream == null) {
				throw new IllegalStateException("fixture missing: " + name + " (run tools/refresh-shader-fixtures.sh)");
			}
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (final IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The reflection file the build wrote for a stage. */
	static StageReflection built(final ShaderStage stage) {
		return ReflectionJson.read(text("litShadow." + stage.extension() + ".refl.json"));
	}

	/** The raw output of spirv-cross for a stage, read with the hash of the built file. */
	static StageReflection raw(final ShaderStage stage) {
		final StageReflection built = built(stage);
		return SpirvCrossReflection.read(text("litShadow." + stage.extension() + ".spirv-cross.json"), stage, built.source(),
				built.sourceHash());
	}
}
