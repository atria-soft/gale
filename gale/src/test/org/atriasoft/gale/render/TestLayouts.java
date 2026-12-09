package org.atriasoft.gale.render;

import java.util.List;

/** The layouts of the tests: a View block, a Light struct, a Draw block with Light[8], push constants, sets 0 to 2. */
public final class TestLayouts {
	private TestLayouts() {
	}

	/** struct Light of RENDER_API.md §5.1: 80 bytes in std140. */
	public static BlockLayout light() {
		return BlockLayout.builder("Light").add("color", UniformType.VEC3).add("position", UniformType.VEC3)
				.add("attenuation", UniformType.VEC3).add("direction", UniformType.VEC3).add("cutoffCos", UniformType.FLOAT)
				.add("cutoffCosInner", UniformType.FLOAT).add("range", UniformType.FLOAT).buildStruct();
	}

	/** block Draw { Light in_lights[8]; int in_sunCount; int in_lightCount; }: 648 bytes. */
	public static BlockLayout draw() {
		return BlockLayout.builder("Draw").addStruct("in_lights", light(), 8).add("in_sunCount", UniformType.INT)
				.add("in_lightCount", UniformType.INT).build();
	}

	/** block View: projection, view, 12 light space matrices, 4 cascade splits, a count. */
	public static BlockLayout view() {
		return BlockLayout.builder("View").add("in_matrixProjection", UniformType.MAT4).add("in_matrixView", UniformType.MAT4)
				.addArray("in_lightSpaceMatrix", UniformType.MAT4, 12).addArray("in_cascadeSplits", UniformType.FLOAT, 4)
				.add("in_cascadeCount", UniformType.INT).build();
	}

	/** push constants: one mat4. */
	public static BlockLayout push() {
		return BlockLayout.builder("Push").add("in_matrixTransformation", UniformType.MAT4).build();
	}

	/** Static material block: vec4 diffuse, float shininess. */
	public static BlockLayout material() {
		return BlockLayout.builder("Material").add("diffuse", UniformType.VEC4).add("shininess", UniformType.FLOAT).build();
	}

	/** set 0: View ring block + 12 shadow maps. */
	public static SetLayout set0() {
		return new SetLayout(0, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, view(), 0),
				BindingLayout.textures(1, "in_shadowMap", 12, TextureKind.TEXTURE_2D, true, 0)));
	}

	/** set 1: one texture and a static material block. */
	public static SetLayout set1() {
		return new SetLayout(1, List.of(BindingLayout.textures(0, "in_textureBase", 1, TextureKind.TEXTURE_2D, false, 16),
				BindingLayout.block(1, BindingKind.BUFFER_BLOCK, material(), 8)));
	}

	/** set 2: the Draw ring block. */
	public static SetLayout set2() {
		return new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, draw(), 16)));
	}

	/** A native program: position and uv inputs, sets 0 to 2, push constants. */
	public static ProgramReflection program() {
		return new ProgramReflection(ShaderDialect.NATIVE,
				List.of(new VertexInput("in_position", 0, UniformType.VEC3), new VertexInput("in_uv", 1, UniformType.VEC2)),
				List.of(set0(), set1(), set2()), push());
	}
}
