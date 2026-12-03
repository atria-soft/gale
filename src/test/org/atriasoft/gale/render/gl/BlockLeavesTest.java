package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.BlockLeaves.Leaf;
import org.junit.jupiter.api.Test;

/** A block cut in the uniforms of OpenGL, and unpacked from std140 or std430 memory. */
class BlockLeavesTest {
	private static BlockLayout push() {
		return BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_matrixTransformation", UniformType.MAT4)
				.add("in_colors", UniformType.VEC4).addArray("in_weights", UniformType.FLOAT, 4).build();
	}

	private static BlockLayout lights() {
		final BlockLayout light = BlockLayout.builder("Light").add("color", UniformType.VEC3).add("range", UniformType.FLOAT).buildStruct();
		return BlockLayout.builder("Draw").addStruct("in_lights", light, 3).add("in_count", UniformType.INT).build();
	}

	@Test
	void pushConstantsAreNamedAfterTheInstance() {
		final List<Leaf> leaves = BlockLeaves.flatten(push(), GlProgram.PUSH_INSTANCE);
		assertEquals(List.of("gale_push.in_matrixTransformation", "gale_push.in_colors", "gale_push.in_weights[0]"),
				leaves.stream().map(Leaf::name).toList());
		assertEquals(64, leaves.get(1).offset());
		assertEquals(80, leaves.get(2).offset());
		assertEquals(4, leaves.get(2).count());
		assertEquals(4, leaves.get(2).stride());
	}

	@Test
	void anArrayOfStructsGivesOneUniformPerMemberOfEachElement() {
		final List<Leaf> leaves = BlockLeaves.flatten(lights(), "");
		assertEquals(List.of("in_lights[0].color", "in_lights[0].range", "in_lights[1].color", "in_lights[1].range", "in_lights[2].color",
				"in_lights[2].range", "in_count"), leaves.stream().map(Leaf::name).toList());
		// std140: a Light is 16 bytes (vec3, float in its last 4 bytes)
		assertEquals(0, leaves.get(0).offset());
		assertEquals(12, leaves.get(1).offset());
		assertEquals(16, leaves.get(2).offset());
		assertEquals(48, leaves.get(6).offset());
	}

	@Test
	void floatsAreUnpackedWithTheStridesOfTheBlock() {
		try (Arena arena = Arena.ofConfined()) {
			final BlockLayout layout = BlockLayout.builder("Draw").addArray("w", UniformType.FLOAT, 3).add("m", UniformType.MAT3).build();
			final MemorySegment data = arena.allocate(layout.size());
			// std140: a float array has a stride of 16
			data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 0, 1f);
			data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 16, 2f);
			data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 32, 3f);
			// mat3: three columns of a vec4 each, only 3 floats of each belong to the matrix
			for (int column = 0; column < 3; column++) {
				for (int row = 0; row < 3; row++) {
					data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 48 + column * 16 + row * 4, column * 10 + row);
				}
			}
			final List<Leaf> leaves = BlockLeaves.flatten(layout, "");
			assertArrayEquals(new float[] { 1f, 2f, 3f }, BlockLeaves.floats(leaves.get(0), data));
			assertArrayEquals(new float[] { 0, 1, 2, 10, 11, 12, 20, 21, 22 }, BlockLeaves.floats(leaves.get(1), data));
		}
	}

	@Test
	void std430PushConstantsPackTheFloatArray() {
		try (Arena arena = Arena.ofConfined()) {
			final BlockLayout layout = push();
			final MemorySegment data = arena.allocate(layout.size());
			for (int i = 0; i < 4; i++) {
				data.set(ValueLayout.JAVA_FLOAT_UNALIGNED, 80 + i * 4, i + 1);
			}
			final Leaf weights = BlockLeaves.flatten(layout, "").get(2);
			assertArrayEquals(new float[] { 1, 2, 3, 4 }, BlockLeaves.floats(weights, data));
			assertEquals(12 + 4, weights.extent());
		}
	}

	@Test
	void integersAndBoolsAreUnpacked() {
		try (Arena arena = Arena.ofConfined()) {
			final BlockLayout layout = BlockLayout.builder("Draw").add("a", UniformType.IVEC3).add("b", UniformType.BOOL).build();
			final MemorySegment data = arena.allocate(layout.size());
			data.set(ValueLayout.JAVA_INT_UNALIGNED, 0, 7);
			data.set(ValueLayout.JAVA_INT_UNALIGNED, 4, 8);
			data.set(ValueLayout.JAVA_INT_UNALIGNED, 8, 9);
			data.set(ValueLayout.JAVA_INT_UNALIGNED, 12, 1);
			final List<Leaf> leaves = BlockLeaves.flatten(layout, "");
			assertArrayEquals(new int[] { 7, 8, 9 }, BlockLeaves.ints(leaves.get(0), data));
			assertArrayEquals(new int[] { 1 }, BlockLeaves.ints(leaves.get(1), data));
		}
	}
}
