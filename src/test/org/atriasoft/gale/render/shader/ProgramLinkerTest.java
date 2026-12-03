package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.atriasoft.gale.render.VertexInput;
import org.junit.jupiter.api.Test;

/** Two stages make a program. */
class ProgramLinkerTest {
	private final StageReflection vertex = SampleFixtures.built(ShaderStage.VERTEX);
	private final StageReflection fragment = SampleFixtures.built(ShaderStage.FRAGMENT);

	private static StageReflection with(final StageReflection stage, final List<VertexInput> inputs, final List<VertexInput> outputs,
			final List<SetLayout> sets, final BlockLayout push) {
		return new StageReflection(stage.stage(), ShaderDialect.NATIVE, stage.source(), stage.sourceHash(), inputs, outputs, sets, push);
	}

	@Test
	void theProgramIsTheUnionOfTheSetsAndTheCommonPushBlock() {
		final ProgramReflection program = ProgramLinker.link(this.vertex, this.fragment);
		assertEquals(ShaderDialect.NATIVE, program.dialect());
		assertEquals(List.of(0, 1, 2), program.sets().stream().map(SetLayout::set).toList());
		assertEquals(2, program.set(0).bindings().size());
		assertEquals(4, program.set(1).bindings().size());
		assertEquals(this.vertex.inputs(), program.inputs());
		assertEquals(this.fragment.pushConstants(), program.pushConstants());
		assertNotNull(program.set(2).binding(0));
	}

	@Test
	void aBindingDeclaredDifferentlyByTheTwoStagesIsRefused() {
		final List<SetLayout> sets = new ArrayList<>(this.vertex.sets());
		final SetLayout set0 = sets.get(0);
		final SetLayout changed = new SetLayout(0, List.of(set0.bindings().get(0)));
		sets.set(0, changed);
		// the vertex stage now has no shadow map: a union, fine
		ProgramLinker.link(with(this.vertex, this.vertex.inputs(), this.vertex.outputs(), sets, this.vertex.pushConstants()), this.fragment);
		final SetLayout other = new SetLayout(0, List.of(set0.bindings().get(0), BindingLayout.textures(1, "in_shadowMap", 12,
				TextureKind.TEXTURE_2D, false, 1)));
		sets.set(0, other);
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ProgramLinker.link(with(this.vertex, this.vertex.inputs(), this.vertex.outputs(), sets, this.vertex.pushConstants()), this.fragment));
		assertTrue(error.getMessage().contains("set 0 binding 1"), error.getMessage());
	}

	@Test
	void differentPushBlocksAreRefused() {
		final BlockLayout other = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_matrixTransformation", UniformType.MAT4).build();
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ProgramLinker.link(with(this.vertex, this.vertex.inputs(), this.vertex.outputs(), this.vertex.sets(), other), this.fragment));
		assertTrue(error.getMessage().contains("push constants"), error.getMessage());
	}

	@Test
	void aFragmentInputTheVertexStageDoesNotWriteIsRefused() {
		final List<VertexInput> fewer = this.vertex.outputs().subList(0, 2);
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ProgramLinker.link(with(this.vertex, this.vertex.inputs(), fewer, this.vertex.sets(), this.vertex.pushConstants()), this.fragment));
		assertTrue(error.getMessage().contains("location 2"), error.getMessage());
	}

	@Test
	void aVaryingOfAnotherTypeIsRefused() {
		final List<VertexInput> changed = new ArrayList<>(this.vertex.outputs());
		changed.set(0, new VertexInput("io_texCoord", 0, UniformType.VEC3));
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ProgramLinker.link(with(this.vertex, this.vertex.inputs(), changed, this.vertex.sets(), this.vertex.pushConstants()), this.fragment));
		assertTrue(error.getMessage().contains("location 0"), error.getMessage());
	}

	@Test
	void theStagesMustBeAVertexAndAFragment() {
		assertThrows(IllegalArgumentException.class, () -> ProgramLinker.link(this.fragment, this.vertex));
	}

	@Test
	void aUniformNameDeclaredInTwoBlocksIsRefused() {
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_matrixView", UniformType.MAT4).build();
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
				() -> ProgramLinker.link(with(this.vertex, this.vertex.inputs(), this.vertex.outputs(), this.vertex.sets(), push),
						with(this.fragment, this.fragment.inputs(), this.fragment.outputs(), this.fragment.sets(), push)));
		assertTrue(error.getMessage().contains("in_matrixView"), error.getMessage());
	}
}
