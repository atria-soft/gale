package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockLayout.Packing;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.junit.jupiter.api.Test;

/** The reader of spirv-cross's reflection, on the output of the real tool for the sample pair. */
class SpirvCrossReflectionTest {
	private final StageReflection vertex = SampleFixtures.raw(ShaderStage.VERTEX);
	private final StageReflection fragment = SampleFixtures.raw(ShaderStage.FRAGMENT);

	private static BindingLayout binding(final StageReflection stage, final int set, final int binding) {
		final SetLayout layout = stage.sets().stream().filter(candidate -> candidate.set() == set).findFirst().orElseThrow();
		return layout.binding(binding);
	}

	@Test
	void theStructSizeIsNormalizedSoThatAReflectedBlockEqualsTheHandMadeOne() {
		final BindingLayout draw = binding(this.fragment, 2, 0);
		// spirv-cross declares Light as 72 bytes (the end of range) and gives an array stride of 80
		final BlockLayout light = draw.block().member("in_lights").struct();
		assertEquals(80, light.size());
		assertEquals(80, draw.block().member("in_lights").arrayStride());
		assertEquals(TestLayouts.light(), light);
		assertEquals(TestLayouts.draw(), draw.block());
		assertEquals(648, draw.block().size());
	}

	@Test
	void theViewBlockEqualsTheDeclaredOneAndIsStd140() {
		final BindingLayout view = binding(this.vertex, 0, 0);
		assertEquals(BindingKind.RING_BLOCK, view.kind());
		assertEquals(ViewScene.view(), view.block());
		assertEquals(972, view.block().size());
		// an array of floats has a stride of 16 in std140, a mat4 array one of 64 with a column stride of 16
		assertEquals(16, view.block().member("in_cascadeSplits").arrayStride());
		assertEquals(16, view.block().member("in_lightSpaceMatrix").matrixStride());
		assertEquals(ViewScene.set0(), new SetLayout(0, List.of(view, binding(this.fragment, 0, 1))));
	}

	@Test
	void thePushConstantsAreStd430() {
		final BlockLayout expected = BlockLayout.builder("Push", Packing.STD430).add("in_matrixTransformation", UniformType.MAT4)
				.add("in_colors", UniformType.VEC4).addArray("in_weights", UniformType.FLOAT, 4).build();
		assertEquals(expected, this.vertex.pushConstants());
		assertEquals(expected, this.fragment.pushConstants());
		assertEquals(96, expected.size());
		// std430: a float array keeps a stride of 4 (16 in std140)
		assertEquals(4, this.fragment.pushConstants().member("in_weights").arrayStride());
		assertEquals(80, this.fragment.pushConstants().member("in_weights").offset());
	}

	@Test
	void samplersCarryTheirKindTheirCountAndTheirComparison() {
		final BindingLayout shadow = binding(this.fragment, 0, 1);
		assertEquals(BindingLayout.textures(1, "in_shadowMap", 12, TextureKind.TEXTURE_2D, true, 1), shadow);
		final BindingLayout base = binding(this.fragment, 1, 0);
		assertEquals(BindingLayout.textures(0, "in_textureBase", 1, TextureKind.TEXTURE_2D, false, 16), base);
		assertEquals(TextureKind.CUBE, binding(this.fragment, 1, 1).dimension());
		assertEquals(TextureKind.TEXTURE_2D_ARRAY, binding(this.fragment, 1, 2).dimension());
		assertEquals(false, binding(this.fragment, 1, 1).shadow());
	}

	@Test
	void glSlotsFollowTheSetAndBindingNotTheOtherBindingsOfTheProgram() {
		assertEquals(0, binding(this.fragment, 0, 0).glSlot());
		assertEquals(1, binding(this.fragment, 0, 1).glSlot());
		assertEquals(16, binding(this.fragment, 1, 0).glSlot());
		assertEquals(17, binding(this.fragment, 1, 1).glSlot());
		assertEquals(18, binding(this.fragment, 1, 2).glSlot());
		assertEquals(8 + 3, binding(this.fragment, 1, 3).glSlot());
		assertEquals(BindingKind.BUFFER_BLOCK, binding(this.fragment, 1, 3).kind());
		assertEquals(16, binding(this.fragment, 2, 0).glSlot());
		assertEquals(BindingKind.RING_BLOCK, binding(this.fragment, 2, 0).kind());
	}

	@Test
	void theInterfacesAreReadByLocation() {
		assertEquals(List.of(new VertexInput("in_position", 0, UniformType.VEC3), new VertexInput("in_texCoord", 1, UniformType.VEC2),
				new VertexInput("in_normal", 2, UniformType.VEC3)), this.vertex.inputs());
		assertEquals(3, this.vertex.outputs().size());
		assertEquals(new VertexInput("io_lightSpace", 2, UniformType.VEC4), this.fragment.inputs().get(2));
		assertEquals(List.of(new VertexInput("out_Color", 0, UniformType.VEC4)), this.fragment.outputs());
	}

	@Test
	void everythingDeclaredIsReportedEvenWhenAStageDoesNotUseIt() {
		// the vertex stage declares in_shadowMap through the include and never samples it: the reflection still has it
		assertNotNull(binding(this.vertex, 0, 1));
		assertNull(this.vertex.sets().stream().filter(set -> set.set() == 2).findFirst().orElse(null));
	}

	@Test
	void theSampleStagesPassTheRulesAndLink() {
		ShaderRules.check(this.vertex);
		ShaderRules.check(this.fragment);
		assertEquals(List.of(), ShaderRules.problems(this.fragment));
	}

	private static String block(final String members) {
		return "{ \"types\": { \"_1\": { \"name\": \"B\", \"members\": [" + members + "] } }, \"ubos\": [ { \"type\": \"_1\", \"name\": \"B\", \"block_size\": 0,"
				+ " \"set\": 1, \"binding\": 0 } ] }";
	}

	@Test
	void aStd140StructIsRoundedTo16AndAStd430StructToItsAlignment() {
		final String json = "{ \"types\": {"
				+ " \"_2\": { \"name\": \"Inner\", \"members\": [ { \"name\": \"a\", \"type\": \"float\", \"offset\": 0 }, { \"name\": \"b\", \"type\": \"float\", \"offset\": 4 } ] },"
				+ " \"_3\": { \"name\": \"P\", \"members\": [ { \"name\": \"s\", \"type\": \"_2\", \"offset\": 0 }, { \"name\": \"v\", \"type\": \"vec2\", \"offset\": 8 } ] },"
				+ " \"_4\": { \"name\": \"B\", \"members\": [ { \"name\": \"s\", \"type\": \"_2\", \"offset\": 0 } ] } },"
				+ " \"ubos\": [ { \"type\": \"_4\", \"name\": \"B\", \"block_size\": 8, \"set\": 1, \"binding\": 0 } ],"
				+ " \"push_constants\": [ { \"type\": \"_3\", \"name\": \"_9\", \"push_constant\": true } ] }";
		final StageReflection stage = SpirvCrossReflection.read(json, ShaderStage.VERTEX, "t.vert", "h");
		// std140: Inner is 8 bytes of members, rounded to 16, and the block ends at the rounded end of its struct
		final BlockLayout inner140 = stage.sets().get(0).bindings().get(0).block().member("s").struct();
		assertEquals(16, inner140.size());
		assertEquals(BlockLayout.builder("Inner").add("a", UniformType.FLOAT).add("b", UniformType.FLOAT).buildStruct(), inner140);
		assertEquals(16, stage.sets().get(0).bindings().get(0).block().size());
		// std430: Inner stays 8 (largest alignment 4 rounds 8 to 8)
		final BlockLayout inner430 = stage.pushConstants().member("s").struct();
		assertEquals(8, inner430.size());
		assertEquals(BlockLayout.builder("Inner", Packing.STD430).add("a", UniformType.FLOAT).add("b", UniformType.FLOAT).buildStruct(), inner430);
		assertEquals(16, stage.pushConstants().size());
	}

	@Test
	void aStructArrayWhoseStrideIsNotThePackingSizeIsRefused() {
		final String json = "{ \"types\": {"
				+ " \"_2\": { \"name\": \"Inner\", \"members\": [ { \"name\": \"a\", \"type\": \"float\", \"offset\": 0 } ] },"
				+ " \"_4\": { \"name\": \"B\", \"members\": [ { \"name\": \"s\", \"type\": \"_2\", \"offset\": 0, \"array\": [ 2 ],"
				+ " \"array_size_is_literal\": [ true ], \"array_stride\": 4 } ] } },"
				+ " \"ubos\": [ { \"type\": \"_4\", \"name\": \"B\", \"block_size\": 8, \"set\": 1, \"binding\": 0 } ] }";
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> SpirvCrossReflection.read(json, ShaderStage.VERTEX, "t.vert", "h"));
		assertTrue(error.getMessage().contains("array stride"), error.getMessage());
	}

	@Test
	void whatTheApiCannotBindIsRefusedByName() {
		assertRefused("{ \"ssbos\": [ { \"name\": \"Data\" } ] }", "ssbos");
		assertRefused("{ \"separate_images\": [ { \"name\": \"tex\" } ] }", "combined sampler");
		assertRefused("{ \"textures\": [ { \"type\": \"isampler2D\", \"name\": \"ids\", \"set\": 1, \"binding\": 0 } ] }", "isampler2D");
		assertRefused(block("{ \"name\": \"m\", \"type\": \"mat4\", \"offset\": 0, \"matrix_stride\": 16, \"row_major\": true }"), "row_major");
		assertRefused(block("{ \"name\": \"m\", \"type\": \"mat2\", \"offset\": 0, \"matrix_stride\": 8 }"), "mat2");
		assertRefused(block("{ \"name\": \"a\", \"type\": \"float\", \"offset\": 0, \"array\": [ 2, 2 ], \"array_size_is_literal\": [ true, true ],"
				+ " \"array_stride\": 16 }"), "array of arrays");
		assertRefused("{ \"inputs\": [ { \"type\": \"vec3\", \"name\": \"in_position\" } ] }", "location");
		assertRefused("{ \"textures\": [ { \"type\": \"sampler2D\", \"name\": \"t\" } ] }", "set");
	}

	private static void assertRefused(final String json, final String mentioned) {
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> SpirvCrossReflection.read(json, ShaderStage.FRAGMENT, "t.frag", "h"));
		assertTrue(error.getMessage().contains(mentioned), error.getMessage());
		assertTrue(error.getMessage().startsWith("t.frag"), error.getMessage());
	}

	@Test
	void aMemberOfTheViewBlockIsFoundByItsGlslName() {
		final ProgramReflection program = ProgramLinker.link(this.vertex, this.fragment);
		assertEquals(0, program.uniform("in_matrixProjection").set());
		assertEquals(896 + 2 * 16, program.uniform("in_cascadeSplits[2]").offset());
		assertEquals(2, program.uniform("in_lights[3].color").set());
		assertEquals(3 * 80, program.uniform("in_lights[3].color").offset());
		final UniformRef weights = program.uniform("in_weights[2]");
		assertEquals(-1, weights.set());
		assertEquals(80 + 2 * 4, weights.offset());
		assertEquals(4, program.uniform("in_weights").arrayStride());
		assertTrue(program.uniform("nothing").isAbsent());
		// the same block, hand made, gives the same reference
		assertEquals(new BlockMember("in_lights", UniformType.STRUCT, 0, 8, 80, TestLayouts.light()),
				program.set(2).binding(0).block().member("in_lights"));
	}
}
