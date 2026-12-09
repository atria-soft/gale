package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.etk.math.Vector4f;
import org.junit.jupiter.api.Test;

/** The std140 layout rules and the writes of UniformData, without any device. */
class Std140UniformDataTest {
	private static float floatAt(final UniformData data, final int offset) {
		return data.data().get(ValueLayout.JAVA_FLOAT_UNALIGNED, offset);
	}

	private static int intAt(final UniformData data, final int offset) {
		return data.data().get(ValueLayout.JAVA_INT_UNALIGNED, offset);
	}

	@Test
	void lightStructIs80Bytes() {
		final BlockLayout light = TestLayouts.light();
		assertEquals(80, light.size());
		assertEquals(0, light.member("color").offset());
		assertEquals(16, light.member("position").offset());
		assertEquals(32, light.member("attenuation").offset());
		assertEquals(48, light.member("direction").offset());
		// a float fits in the 4 bytes left by a vec3
		assertEquals(60, light.member("cutoffCos").offset());
		assertEquals(64, light.member("cutoffCosInner").offset());
		assertEquals(68, light.member("range").offset());
	}

	@Test
	void drawBlockHoldsEightLights() {
		final BlockLayout draw = TestLayouts.draw();
		final BlockMember lights = draw.member("in_lights");
		assertEquals(UniformType.STRUCT, lights.type());
		assertEquals(8, lights.arrayLength());
		assertEquals(80, lights.arrayStride());
		assertEquals(640, draw.member("in_sunCount").offset());
		assertEquals(644, draw.member("in_lightCount").offset());
		assertEquals(648, draw.size());
	}

	@Test
	void vec3AlignsLikeVec4AndLetsAScalarFollow() {
		final BlockLayout block = BlockLayout.builder("B").add("a", UniformType.FLOAT).add("b", UniformType.VEC3)
				.add("c", UniformType.FLOAT).add("d", UniformType.VEC2).add("e", UniformType.FLOAT).add("f", UniformType.VEC2).build();
		assertEquals(0, block.member("a").offset());
		assertEquals(16, block.member("b").offset());
		assertEquals(28, block.member("c").offset());
		assertEquals(32, block.member("d").offset());
		assertEquals(40, block.member("e").offset());
		assertEquals(48, block.member("f").offset());
		assertEquals(56, block.size());
	}

	@Test
	void arraysOfScalarsHaveAStrideOf16() {
		final BlockLayout block = BlockLayout.builder("B").add("a", UniformType.FLOAT).addArray("splits", UniformType.FLOAT, 4)
				.addArray("dirs", UniformType.VEC3, 2).add("tail", UniformType.INT).build();
		final BlockMember splits = block.member("splits");
		assertEquals(16, splits.offset());
		assertEquals(16, splits.arrayStride());
		assertEquals(80, block.member("dirs").offset());
		assertEquals(16, block.member("dirs").arrayStride());
		// the last element of an array takes its whole stride
		assertEquals(112, block.member("tail").offset());
	}

	@Test
	void viewBlockOffsets() {
		final BlockLayout view = TestLayouts.view();
		assertEquals(0, view.member("in_matrixProjection").offset());
		assertEquals(64, view.member("in_matrixView").offset());
		assertEquals(128, view.member("in_lightSpaceMatrix").offset());
		assertEquals(64, view.member("in_lightSpaceMatrix").arrayStride());
		assertEquals(896, view.member("in_cascadeSplits").offset());
		assertEquals(960, view.member("in_cascadeCount").offset());
		assertEquals(964, view.size());
	}

	@Test
	void mat4IsWrittenInColumns() {
		final BlockLayout block = BlockLayout.builder("B").add("m", UniformType.MAT4).build();
		final UniformData data = UniformData.forBlock(0, 0, block);
		final UniformRef ref = new UniformRef(0, 0, 0, UniformType.MAT4, 0);
		// etk matrices are rows: row r, column c holds 4r + c + 1
		data.set(ref, new Matrix4f(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16));
		for (int row = 0; row < 4; row++) {
			for (int col = 0; col < 4; col++) {
				assertEquals(4 * row + col + 1, floatAt(data, (col * 4 + row) * 4), "row " + row + " column " + col);
			}
		}
	}

	@Test
	void translationLandsInTheFourthColumn() {
		final UniformData data = UniformData.forPushConstants(TestLayouts.push());
		final UniformRef ref = TestLayouts.program().uniform("in_matrixTransformation");
		data.set(ref, Matrix4f.createMatrixTranslate(new Vector3f(7, 8, 9)));
		assertEquals(7f, floatAt(data, 48));
		assertEquals(8f, floatAt(data, 52));
		assertEquals(9f, floatAt(data, 56));
		assertEquals(1f, floatAt(data, 60));
	}

	@Test
	void matrixArrayIsPackedWithAStrideOf64() {
		final ProgramReflection reflection = TestLayouts.program();
		final UniformData data = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		final UniformRef ref = reflection.uniform("in_lightSpaceMatrix");
		assertEquals(12, ref.arrayLength());
		data.setMatrices(ref, new Matrix4f[] { Matrix4f.createMatrixTranslate(new Vector3f(1, 2, 3)),
				Matrix4f.createMatrixTranslate(new Vector3f(4, 5, 6)) });
		assertEquals(1f, floatAt(data, 128 + 48));
		assertEquals(4f, floatAt(data, 128 + 64 + 48));
		assertEquals(0f, floatAt(data, 128 + 128 + 48));
	}

	@Test
	void arrayOfFloatsIsWrittenWithAStrideOf16() {
		final UniformData data = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		final ProgramReflection reflection = TestLayouts.program();
		data.set(reflection.uniform("in_cascadeSplits"), 0.1f, 0.2f, 0.3f, 0.4f);
		assertEquals(0.1f, floatAt(data, 896));
		assertEquals(0.2f, floatAt(data, 912));
		assertEquals(0.3f, floatAt(data, 928));
		assertEquals(0.4f, floatAt(data, 944));
		assertEquals(0f, floatAt(data, 900));
		data.set(reflection.uniform("in_cascadeSplits[2]"), 9f);
		assertEquals(9f, floatAt(data, 928));
		data.set(reflection.uniform("in_cascadeCount"), 3);
		assertEquals(3, intAt(data, 960));
	}

	@Test
	void structElementsAreWrittenMemberByMember() {
		final UniformData data = UniformData.forBinding(2, TestLayouts.set2().binding(0));
		final ProgramReflection reflection = TestLayouts.program();
		data.set(reflection.uniform("in_lights[3].color"), new Vector3f(1, 2, 3));
		data.set(reflection.uniform("in_lights[3].cutoffCos"), 0.5f);
		data.set(reflection.uniform("in_lights[7].range"), 42f);
		data.set(reflection.uniform("in_sunCount"), 2);
		assertEquals(1f, floatAt(data, 240));
		assertEquals(3f, floatAt(data, 248));
		assertEquals(0.5f, floatAt(data, 300));
		assertEquals(42f, floatAt(data, 560 + 68));
		assertEquals(2, intAt(data, 640));
		assertEquals(0f, floatAt(data, 256), "the position of light 3 is untouched");
		assertEquals(0f, floatAt(data, 252), "the padding after the colour is untouched");
	}

	@Test
	void vectorAndColorOverloads() {
		final BlockLayout block = BlockLayout.builder("B").add("v2", UniformType.VEC2).add("v4", UniformType.VEC4)
				.add("c3", UniformType.VEC3).add("c4", UniformType.VEC4).add("flag", UniformType.BOOL).build();
		final UniformData data = UniformData.forBlock(1, 3, block);
		data.set(new UniformRef(1, 3, 0, UniformType.VEC2, 0), new Vector2f(1, 2));
		data.set(new UniformRef(1, 3, 16, UniformType.VEC4, 0), new Vector4f(3, 4, 5, 6));
		data.set(new UniformRef(1, 3, 32, UniformType.VEC3, 0), new Color(0.1f, 0.2f, 0.3f, 0.4f));
		data.set(new UniformRef(1, 3, 48, UniformType.VEC4, 0), new Color(0.1f, 0.2f, 0.3f, 0.4f));
		data.set(new UniformRef(1, 3, 64, UniformType.BOOL, 0), true);
		assertEquals(2f, floatAt(data, 4));
		assertEquals(6f, floatAt(data, 28));
		assertEquals(0.3f, floatAt(data, 40));
		assertEquals(0.4f, floatAt(data, 60));
		assertEquals(1, intAt(data, 64));
	}

	@Test
	void versionChangesOnlyWhenTheBytesChange() {
		final UniformData data = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		final UniformRef count = TestLayouts.program().uniform("in_cascadeCount");
		final long initial = data.version();
		data.set(count, 4);
		final long afterFirst = data.version();
		assertNotEquals(initial, afterFirst);
		data.set(count, 4);
		assertEquals(afterFirst, data.version(), "the same value again changes nothing");
		data.set(count, 5);
		assertTrue(data.version() > afterFirst);
	}

	@Test
	void absentReferencesAreIgnored() {
		final UniformData data = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		final long version = data.version();
		data.set(UniformRef.ABSENT, 1f, 2f, 3f);
		data.set(UniformRef.ABSENT, 1);
		data.set(UniformRef.ABSENT, new Vector3f(1, 2, 3));
		data.set(UniformRef.ABSENT, Matrix4f.createMatrixTranslate(new Vector3f(1, 2, 3)));
		assertEquals(version, data.version());
	}

	@Test
	void aReferenceOfAnotherBlockIsRefused() {
		final ProgramReflection reflection = TestLayouts.program();
		final UniformData view = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		assertThrows(IllegalArgumentException.class, () -> view.set(reflection.uniform("in_sunCount"), 1));
		assertThrows(IllegalArgumentException.class, () -> view.set(reflection.uniform("in_matrixTransformation"), Matrix4f.createMatrixTranslate(new Vector3f(1, 1, 1))));
		final UniformData draw = UniformData.forBinding(2, TestLayouts.set2().binding(0));
		assertThrows(IllegalArgumentException.class, () -> draw.set(reflection.uniform("in_cascadeCount"), 1));
	}

	@Test
	void wrongTypesAndCountsAreRefused() {
		final ProgramReflection reflection = TestLayouts.program();
		final UniformData draw = UniformData.forBinding(2, TestLayouts.set2().binding(0));
		assertThrows(IllegalArgumentException.class, () -> draw.set(reflection.uniform("in_sunCount"), 1f), "float into an int");
		assertThrows(IllegalArgumentException.class, () -> draw.set(reflection.uniform("in_lights[0].color"), 1f, 2f), "two floats into a vec3");
		assertThrows(IllegalArgumentException.class, () -> draw.set(reflection.uniform("in_lights[0]"), 1f), "a struct as a whole");
		assertThrows(IllegalArgumentException.class, () -> draw.set(reflection.uniform("in_lights[0].range"), 1));
		final UniformData view = UniformData.forBinding(0, TestLayouts.set0().binding(0));
		assertThrows(IllegalArgumentException.class, () -> view.set(reflection.uniform("in_cascadeSplits"), new float[5]), "five values for four floats");
		assertThrows(IllegalArgumentException.class, () -> view.set(reflection.uniform("in_matrixView"), new Vector3f(1, 2, 3)));
	}

	@Test
	void dataIsTheSizeOfTheBlock() {
		final UniformData data = UniformData.forBinding(2, TestLayouts.set2().binding(0));
		final MemorySegment segment = data.data();
		assertEquals(648, segment.byteSize());
		assertThrows(IllegalArgumentException.class, () -> UniformData.forPushConstants(null));
	}
}
