package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.foreign.ValueLayout;
import java.util.List;

import org.junit.jupiter.api.Test;

/** std430 push constants (the default of a Vulkan GLSL push_constant block) next to std140: strides come from the layout, not the type. */
class Std430PushConstantsTest {
	private static ProgramReflection program(final BlockLayout push) {
		return new ProgramReflection(ShaderDialect.NATIVE, List.of(), List.of(), push);
	}

	private static float floatAt(final UniformData data, final long offset) {
		return data.data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, offset);
	}

	@Test
	void std430ArraysOfScalarsAreTightlyPacked() {
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("m", UniformType.MAT4)
				.addArray("w", UniformType.FLOAT, 4).build();
		assertEquals(80, push.size());
		final ProgramReflection reflection = program(push);
		assertEquals(4, reflection.uniform("w").arrayStride());
		assertEquals(64, reflection.uniform("w[0]").offset());
		assertEquals(68, reflection.uniform("w[1]").offset());
		assertEquals(72, reflection.uniform("w[2]").offset());
		assertEquals(76, reflection.uniform("w[3]").offset());
		final UniformData data = UniformData.forPushConstants(push);
		data.set(reflection.uniform("w"), 1f, 2f, 3f, 4f);
		for (int i = 0; i < 4; i++) {
			assertEquals(i + 1f, floatAt(data, 64 + 4 * i), "w[" + i + "]");
		}
		data.set(reflection.uniform("w[2]"), 9f);
		assertEquals(9f, floatAt(data, 72));
		assertEquals(4f, floatAt(data, 76));
	}

	@Test
	void std140PadsTheSameArrayTo16Bytes() {
		final BlockLayout push = BlockLayout.builder("Push").add("m", UniformType.MAT4).addArray("w", UniformType.FLOAT, 4).build();
		assertEquals(128, push.size());
		final ProgramReflection reflection = program(push);
		assertEquals(16, reflection.uniform("w").arrayStride());
		assertEquals(64, reflection.uniform("w[0]").offset());
		assertEquals(80, reflection.uniform("w[1]").offset());
		assertEquals(96, reflection.uniform("w[2]").offset());
		assertEquals(112, reflection.uniform("w[3]").offset());
		final UniformData data = UniformData.forPushConstants(push);
		data.set(reflection.uniform("w"), 1f, 2f, 3f, 4f);
		assertEquals(2f, floatAt(data, 80));
		assertEquals(4f, floatAt(data, 112));
	}

	@Test
	void std430StructsAreRoundedToTheirLargestAlignment() {
		final BlockLayout pair = BlockLayout.builder("Pair", BlockLayout.Packing.STD430).add("a", UniformType.VEC2)
				.add("b", UniformType.FLOAT).buildStruct();
		assertEquals(16, pair.size(), "vec2 + float, rounded to 8");
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("f", UniformType.FLOAT)
				.addStruct("pairs", pair, 2).build();
		assertEquals(8, push.member("pairs").offset(), "a struct aligns to its largest member, 8");
		assertEquals(40, push.size());
	}

	@Test
	void aReflectedStrideIsKept() {
		final BlockMember member = new BlockMember("w", UniformType.FLOAT, 64, 4, 4, null);
		final BlockLayout push = new BlockLayout("Push", 80, List.of(BlockMember.of("m", UniformType.MAT4, 0), member));
		final UniformRef ref = program(push).uniform("w");
		assertEquals(4, ref.arrayStride());
		assertEquals(0, program(push).uniform("m").arrayStride());
		assertEquals(16, program(push).uniform("m").matrixStride());
	}
}
