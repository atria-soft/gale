package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The lookup of uniforms by their GLSL name through the reflection model. */
class ProgramReflectionTest {
	private final ProgramReflection reflection = TestLayouts.program();

	@Test
	void anIndexedStructMemberResolvesToSetBindingOffset() {
		final UniformRef ref = this.reflection.uniform("in_lights[3].color");
		assertEquals(new UniformRef(2, 0, 3 * 80, UniformType.VEC3, 0), ref);
		assertEquals(new UniformRef(2, 0, 7 * 80 + 68, UniformType.FLOAT, 0), this.reflection.uniform("in_lights[7].range"));
		assertEquals(new UniformRef(2, 0, 640, UniformType.INT, 0), this.reflection.uniform("in_sunCount"));
	}

	@Test
	void anArrayWithoutIndexIsTheWholeArray() {
		assertEquals(new UniformRef(0, 0, 128, UniformType.MAT4, 12), this.reflection.uniform("in_lightSpaceMatrix"));
		assertEquals(new UniformRef(0, 0, 128 + 11 * 64, UniformType.MAT4, 0), this.reflection.uniform("in_lightSpaceMatrix[11]"));
		assertEquals(new UniformRef(0, 0, 896, UniformType.FLOAT, 4), this.reflection.uniform("in_cascadeSplits"));
		assertEquals(new UniformRef(2, 0, 0, UniformType.STRUCT, 8, 80, 0), this.reflection.uniform("in_lights"));
	}

	@Test
	void pushConstantsAreSetMinusOne() {
		final UniformRef ref = this.reflection.uniform("in_matrixTransformation");
		assertEquals(UniformRef.PUSH_CONSTANTS, ref.set());
		assertEquals(UniformType.MAT4, ref.type());
	}

	@Test
	void unknownOrMalformedNamesAreAbsent() {
		for (final String name : List.of("nope", "in_lights[8].color", "in_lights[-1].color", "in_lights.color", "in_lights[3].nope",
				"in_lights[x].color", "in_sunCount[0]", "in_sunCount.x", "", "[3]", "in_lights[3].", "in_lights[3", "in_lights[3]]")) {
			assertTrue(this.reflection.uniform(name).isAbsent(), "'" + name + "' must be absent");
		}
		assertTrue(this.reflection.uniform(null).isAbsent());
	}

	@Test
	void texturesAreNotUniforms() {
		assertTrue(this.reflection.uniform("in_shadowMap").isAbsent());
		assertTrue(this.reflection.uniform("in_textureBase").isAbsent());
	}

	@Test
	void aStaticBlockMemberIsFoundToo() {
		final UniformRef ref = this.reflection.uniform("shininess");
		assertEquals(new UniformRef(1, 1, 16, UniformType.FLOAT, 0), ref);
	}

	@Test
	void theLayoutRulesAreChecked() {
		assertThrows(IllegalArgumentException.class, () -> new SetLayout(3, List.of()));
		assertThrows(IllegalArgumentException.class, () -> new ProgramReflection(ShaderDialect.NATIVE, List.of(),
				List.of(TestLayouts.set0(), TestLayouts.set0()), null));
		assertThrows(IllegalArgumentException.class, () -> new SetLayout(0, List.of(
				BindingLayout.textures(0, "a", 1, TextureKind.TEXTURE_2D, false, 0),
				BindingLayout.textures(0, "b", 1, TextureKind.TEXTURE_2D, false, 1))));
		assertThrows(IllegalArgumentException.class, () -> new BlockMember("x", UniformType.STRUCT, 0, 0, 0, null));
		assertThrows(IllegalArgumentException.class, () -> new BlockLayout("small", 8, List.of(BlockMember.of("m", UniformType.MAT4, 0))));
	}

	@Test
	void reflectionIsImmutable() {
		final List<VertexInput> inputs = this.reflection.inputs();
		assertThrows(UnsupportedOperationException.class, () -> inputs.add(new VertexInput("x", 5, UniformType.FLOAT)));
		assertSame(this.reflection.set(2), this.reflection.sets().get(2));
	}
}
