package org.atriasoft.gale.test.apicheck;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.render.shader.GlSlots;
import org.atriasoft.gale.render.shader.ProgramLinker;
import org.atriasoft.gale.render.shader.ReflectionJson;

/**
 * What the programs of the check are made of, for a null device, which reads no shader: the legacy ones as
 * {@code LegacyReflection} builds them from OpenGL (loose uniforms in a Draw block of set 2, samplers in set 1), the native
 * sample {@code litShadow} from the committed reflection fixtures of the shader build.
 */
final class ApiCheckReflections {
	private static final String FIXTURES = "/org/atriasoft/gale/render/shader/sample/";

	private ApiCheckReflections() {
	}

	/**
	 * Tell a null device the reflections of every program the grid loads.
	 * @param device the device
	 */
	static void register(final NullDevice device) {
		final List<VertexInput> colored = List.of(new VertexInput("in_position", 0, UniformType.VEC3),
				new VertexInput("in_colors", 3, UniformType.VEC4));
		final List<VertexInput> textured = List.of(new VertexInput("in_position", 0, UniformType.VEC3),
				new VertexInput("in_extureCoords", 1, UniformType.VEC2));
		device.registerProgram(ApiCheckReflections.data("apicheck/color.vert"), ApiCheckReflections.data("apicheck/color.frag"),
				ApiCheckReflections.legacy(colored, null, false,
						BlockLayout.builder("Draw").add("in_depthMap", UniformType.VEC2).add("in_tint", UniformType.VEC4).build()));
		final BlockLayout depthMap = BlockLayout.builder("Draw").add("in_depthMap", UniformType.VEC2).build();
		device.registerProgram(ApiCheckReflections.data("apicheck/textured.vert"), ApiCheckReflections.data("apicheck/textured.frag"),
				ApiCheckReflections.legacy(textured, "in_texture", false, depthMap));
		device.registerProgram(ApiCheckReflections.data("apicheck/textured.vert"), ApiCheckReflections.data("apicheck/depth.frag"),
				ApiCheckReflections.legacy(textured, "in_texture", false, depthMap));
		device.registerProgram(ApiCheckReflections.data("apicheck/textured.vert"), ApiCheckReflections.data("apicheck/shadow.frag"),
				ApiCheckReflections.legacy(textured, "in_shadow", true,
						BlockLayout.builder("Draw").add("in_depthMap", UniformType.VEC2).add("in_reference", UniformType.FLOAT).build()));
		device.registerProgram(ApiCheckReflections.data("sample/litShadow.vert"), ApiCheckReflections.data("sample/litShadow.frag"),
				ProgramLinker.link(ReflectionJson.read(ApiCheckReflections.fixture("litShadow.vert.refl.json")),
						ReflectionJson.read(ApiCheckReflections.fixture("litShadow.frag.refl.json"))));
	}

	/** The URI the grid loads a stage with. */
	private static Uri data(final String path) {
		return new Uri("DATA", path, "gale");
	}

	/** A legacy program: one sampler (or none) in set 1, its loose uniforms in the Draw block of set 2. */
	private static ProgramReflection legacy(final List<VertexInput> inputs, final String sampler, final boolean shadow,
			final BlockLayout draw) {
		final SetLayout drawSet = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw, GlSlots.block(2, 0))));
		if (sampler == null) {
			return new ProgramReflection(ShaderDialect.LEGACY, inputs, List.of(drawSet), null);
		}
		final SetLayout textures = new SetLayout(1,
				List.of(BindingLayout.textures(0, sampler, 1, TextureKind.TEXTURE_2D, shadow, GlSlots.texture(1, 0, 1))));
		return new ProgramReflection(ShaderDialect.LEGACY, inputs, List.of(textures, drawSet), null);
	}

	private static String fixture(final String name) {
		try (InputStream stream = ApiCheckReflections.class.getResourceAsStream(ApiCheckReflections.FIXTURES + name)) {
			if (stream == null) {
				throw new IllegalStateException("fixture missing: " + name + " (run tools/refresh-shader-fixtures.sh)");
			}
			return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
		} catch (final IOException ex) {
			throw new IllegalStateException(ex);
		}
	}
}
