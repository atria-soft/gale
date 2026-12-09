package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.gl.LegacyReflection.Active;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/** The reflection of a legacy program from what OpenGL says of it. */
class LegacyReflectionTest {
	@Test
	void looseUniformsAreTheMembersOfTheDrawBlockOfSet2() {
		final LegacyReflection.Result result = LegacyReflection.build(List.of(new Active("in_colors", GL20.GL_FLOAT_VEC4, 1, 0),
				new Active("in_matrixView", GL20.GL_FLOAT_MAT4, 1, 1), new Active("in_weights[0]", GL11.GL_FLOAT, 3, 2),
				new Active("in_time", GL11.GL_FLOAT, 1, 3)), List.of(new Active("in_position", GL20.GL_FLOAT_VEC3, 1, 0)));
		final ProgramReflection reflection = result.reflection();
		assertEquals(ShaderDialect.LEGACY, reflection.dialect());
		assertEquals(1, reflection.inputs().size());
		assertEquals("in_position", reflection.inputs().get(0).name());
		assertNotNull(reflection.set(2));
		final BindingLayout draw = reflection.set(2).binding(0);
		assertEquals(BindingKind.RING_BLOCK, draw.kind());
		assertEquals(16, draw.glSlot());
		assertEquals("Draw", draw.block().name());
		final UniformRef colors = reflection.uniform("in_colors");
		assertEquals(2, colors.set());
		assertEquals(UniformType.VEC4, colors.type());
		final UniformRef weights = reflection.uniform("in_weights");
		assertEquals(3, weights.arrayLength());
		assertEquals(UniformType.FLOAT, reflection.uniform("in_weights[2]").type());
		assertTrue(reflection.uniform("nothing").isAbsent());
		assertEquals(null, reflection.set(1));
	}

	@Test
	void membersOfAUniformBlockHaveNoLocationAndAreLeftOut() {
		final LegacyReflection.Result result = LegacyReflection.build(List.of(new Active("in_colors", GL20.GL_FLOAT_VEC4, 1, 0),
				new Active("in_blockMember", GL20.GL_FLOAT_VEC4, 1, -1)), List.of());
		assertTrue(result.reflection().uniform("in_blockMember").isAbsent());
		assertFalse(result.reflection().uniform("in_colors").isAbsent());
		assertTrue(result.skipped().contains("in_blockMember"));
	}

	@Test
	void structArraysBecomeAStructArrayMember() {
		final LegacyReflection.Result result = LegacyReflection.build(List.of(new Active("in_lights[0].color", GL20.GL_FLOAT_VEC3, 1, 0),
				new Active("in_lights[0].range", GL11.GL_FLOAT, 1, 1), new Active("in_lights[1].color", GL20.GL_FLOAT_VEC3, 1, 2),
				new Active("in_lights[1].range", GL11.GL_FLOAT, 1, 3), new Active("in_lights[2].color", GL20.GL_FLOAT_VEC3, 1, 4),
				new Active("in_count", GL11.GL_INT, 1, 5)), List.of());
		final BlockLayout draw = result.reflection().set(2).binding(0).block();
		assertEquals(3, draw.member("in_lights").arrayLength());
		assertEquals(16, draw.member("in_lights").arrayStride());
		final UniformRef color = result.reflection().uniform("in_lights[1].color");
		assertEquals(2, color.set());
		assertEquals(16, color.offset());
		assertEquals(48, result.reflection().uniform("in_count").offset());
		// the leaves the program writes are named as OpenGL names them
		final List<String> names = BlockLeaves.flatten(draw, "").stream().map(BlockLeaves.Leaf::name).toList();
		assertTrue(names.contains("in_lights[1].range"));
		assertTrue(names.contains("in_lights[2].color"));
	}

	@Test
	void samplersAreTheTexturesOfSet1InTheOrderOfDeclaration() {
		final LegacyReflection.Result result = LegacyReflection.build(
				List.of(new Active("in_textureBase", GL20.GL_SAMPLER_2D, 1, 7), new Active("in_shadowMap[0]", GL20.GL_SAMPLER_2D_SHADOW, 12, 8),
						new Active("in_environment", GL20.GL_SAMPLER_CUBE, 1, 9), new Active("in_atlas", GL30.GL_SAMPLER_2D_ARRAY, 1, 10),
						new Active("in_volume", GL30.GL_SAMPLER_3D, 1, 11)),
				List.of());
		final List<BindingLayout> textures = result.reflection().set(1).bindings();
		assertEquals(4, textures.size());
		assertEquals("in_textureBase", textures.get(0).name());
		assertEquals(0, textures.get(0).binding());
		assertEquals(16, textures.get(0).glSlot());
		assertEquals("in_shadowMap", textures.get(1).name());
		assertEquals(12, textures.get(1).count());
		assertTrue(textures.get(1).shadow());
		assertEquals(1, textures.get(1).binding());
		assertEquals(TextureKind.CUBE, textures.get(2).dimension());
		assertEquals(13, textures.get(2).binding());
		assertEquals(TextureKind.TEXTURE_2D_ARRAY, textures.get(3).dimension());
		assertEquals(List.of(new LegacyReflection.SamplerSlot(7, 16, 1), new LegacyReflection.SamplerSlot(8, 17, 12),
				new LegacyReflection.SamplerSlot(9, 29, 1), new LegacyReflection.SamplerSlot(10, 30, 1)), result.samplers());
		assertEquals(List.of("in_volume"), result.skipped());
		assertFalse(result.reflection().set(2) != null);
	}

	@Test
	void builtInsAndMatrixAttributesAreLeftOut() {
		final LegacyReflection.Result result = LegacyReflection.build(List.of(new Active("gl_InstanceID", GL11.GL_INT, 1, -1)),
				List.of(new Active("gl_VertexID", GL11.GL_INT, 1, -1), new Active("in_position", GL20.GL_FLOAT_VEC3, 1, 0),
						new Active("in_extureCoords", GL20.GL_FLOAT_VEC2, 1, 1), new Active("in_model", GL20.GL_FLOAT_MAT4, 1, 4)));
		assertEquals(List.of("in_position", "in_extureCoords"), result.reflection().inputs().stream().map(input -> input.name()).toList());
		assertEquals(null, result.reflection().set(2));
	}
}
