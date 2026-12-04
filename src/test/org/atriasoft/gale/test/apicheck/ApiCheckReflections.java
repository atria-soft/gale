package org.atriasoft.gale.test.apicheck;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.ProgramLinker;
import org.atriasoft.gale.render.shader.ReflectionJson;

/**
 * What the programs of the API mode are made of, for a null device, which reads no shader: the native twins of the check
 * ({@code data/apicheck/native}) and the native sample {@code litShadow}, from the committed reflection fixtures of the
 * shader build ({@code tools/refresh-shader-fixtures.sh} makes them), linked as the real chain links the two stages.
 */
final class ApiCheckReflections {
	private static final String SAMPLE_FIXTURES = "/org/atriasoft/gale/render/shader/sample/";
	private static final String CHECK_FIXTURES = "/org/atriasoft/gale/render/shader/apicheck/";

	private ApiCheckReflections() {
	}

	/**
	 * Tell a null device the reflections of every program the grid loads.
	 * @param device the device
	 */
	static void register(final NullDevice device) {
		ApiCheckReflections.registerCheck(device, "color.vert", "color.frag");
		ApiCheckReflections.registerCheck(device, "color.vert", "depthOnly.frag");
		ApiCheckReflections.registerCheck(device, "textured.vert", "textured.frag");
		ApiCheckReflections.registerCheck(device, "textured.vert", "depth.frag");
		ApiCheckReflections.registerCheck(device, "textured.vert", "shadow.frag");
		device.registerProgram(ApiCheckReflections.data("sample/litShadow.vert"), ApiCheckReflections.data("sample/litShadow.frag"),
				ProgramLinker.link(ReflectionJson.read(ApiCheckReflections.fixture(ApiCheckReflections.SAMPLE_FIXTURES, "litShadow.vert.refl.json")),
						ReflectionJson.read(ApiCheckReflections.fixture(ApiCheckReflections.SAMPLE_FIXTURES, "litShadow.frag.refl.json"))));
	}

	/** One native twin of the check: its two stages, from the fixtures of the same names. */
	private static void registerCheck(final NullDevice device, final String vertex, final String fragment) {
		device.registerProgram(ApiCheckReflections.data("apicheck/native/" + vertex), ApiCheckReflections.data("apicheck/native/" + fragment),
				ProgramLinker.link(
						ReflectionJson.read(ApiCheckReflections.fixture(ApiCheckReflections.CHECK_FIXTURES, vertex + ".refl.json")),
						ReflectionJson.read(ApiCheckReflections.fixture(ApiCheckReflections.CHECK_FIXTURES, fragment + ".refl.json"))));
	}

	/** The URI the grid loads a stage with. */
	private static Uri data(final String path) {
		return new Uri("DATA", path, "gale");
	}

	private static String fixture(final String folder, final String name) {
		try (InputStream stream = ApiCheckReflections.class.getResourceAsStream(folder + name)) {
			if (stream == null) {
				throw new IllegalStateException("fixture missing: " + name + " (run tools/refresh-shader-fixtures.sh)");
			}
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (final IOException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
