package org.atriasoft.gale.render.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.UniformType;
import org.junit.jupiter.api.Test;

/** The conventions the build enforces on a stage. */
class ShaderRulesTest {
	private static StageReflection stage(final List<SetLayout> sets, final BlockLayout push) {
		return new StageReflection(ShaderStage.FRAGMENT, ShaderDialect.NATIVE, "t.frag", "h", List.of(), List.of(), sets, push);
	}

	private static BlockLayout block(final String name, final String member) {
		return BlockLayout.builder(name).add(member, UniformType.VEC4).build();
	}

	private static List<String> problems(final List<SetLayout> sets, final BlockLayout push) {
		return ShaderRules.problems(stage(sets, push));
	}

	private static boolean mentions(final List<String> problems, final String text) {
		return problems.stream().anyMatch(problem -> problem.contains(text));
	}

	@Test
	void theSampleAndTheDeclaredSetPass() {
		assertEquals(List.of(), problems(List.of(ViewScene.set0()), null));
	}

	@Test
	void set0IsTheViewSceneSetOnly() {
		final BlockLayout changed = BlockLayout.builder("View").add("in_matrixProjection", UniformType.MAT4).build();
		final SetLayout set0 = new SetLayout(0, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, changed, 0)));
		assertTrue(mentions(problems(List.of(set0), null), "differs from gale:view_scene.glsl"));
		final SetLayout extra = new SetLayout(0, List.of(BindingLayout.textures(2, "in_other", 1, TextureKind.TEXTURE_2D, false, 2)));
		assertTrue(mentions(problems(List.of(extra), null), "not in gale:view_scene.glsl"));
		final SetLayout wrongName = new SetLayout(0, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, block("Scene", "in_x"), 0)));
		assertTrue(mentions(problems(List.of(wrongName), null), "set 0 binding 0 is the block View"));
	}

	@Test
	void set2IsTheDrawBlockOnly() {
		final SetLayout good = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, block("Draw", "in_a"), 16)));
		assertEquals(List.of(), problems(List.of(good), null));
		final SetLayout wrongName = new SetLayout(2, List.of(BindingLayout.block(0, BindingKind.RING_BLOCK, block("PerDraw", "in_a"), 16)));
		assertTrue(mentions(problems(List.of(wrongName), null), "set 2 holds the block Draw"));
		final SetLayout texture = new SetLayout(2, List.of(BindingLayout.textures(1, "in_t", 1, TextureKind.TEXTURE_2D, false, 33)));
		assertTrue(mentions(problems(List.of(texture), null), "set 2 holds the Draw block only"));
		final SetLayout drawInSet1 = new SetLayout(1, List.of(BindingLayout.block(1, BindingKind.BUFFER_BLOCK, block("Draw", "in_a"), 9)));
		assertTrue(mentions(problems(List.of(drawInSet1), null), "reserved for set 2 binding 0"));
	}

	@Test
	void theLimitsAreChecked() {
		final BlockLayout big = BlockLayout.builder("Material").addArray("in_big", UniformType.VEC4, 1100).build();
		final SetLayout huge = new SetLayout(1, List.of(BindingLayout.block(0, BindingKind.BUFFER_BLOCK, big, 8)));
		assertTrue(mentions(problems(List.of(huge), null), "limit is 16384"));
		final List<BindingLayout> textures = new ArrayList<>();
		textures.add(BindingLayout.textures(0, "in_a", 9, TextureKind.TEXTURE_2D, false, 16));
		textures.add(BindingLayout.textures(9, "in_b", 8, TextureKind.TEXTURE_2D, false, 25));
		assertTrue(mentions(problems(List.of(new SetLayout(1, textures)), null), "17 textures"));
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_m", UniformType.MAT4).add("in_n", UniformType.MAT4)
				.add("in_c", UniformType.VEC4).build();
		assertTrue(mentions(problems(List.of(), push), "push constants of 144 bytes"));
	}

	@Test
	void aTextureInsideTheUnitsOfAnArrayIsRefusedInALoneStage() {
		final SetLayout overlapping = new SetLayout(1, List.of(BindingLayout.textures(2, "in_b", 1, TextureKind.TEXTURE_2D, false, 18),
				BindingLayout.textures(0, "in_a", 4, TextureKind.TEXTURE_2D, false, 16)));
		assertTrue(mentions(problems(List.of(overlapping), null), "set 1 binding 2 (in_b) is inside the 4 texture units taken by an array"));
		final SetLayout fine = new SetLayout(1, List.of(BindingLayout.textures(0, "in_a", 4, TextureKind.TEXTURE_2D, false, 16),
				BindingLayout.textures(4, "in_b", 1, TextureKind.TEXTURE_2D, false, 20)));
		assertEquals(List.of(), problems(List.of(fine), null));
	}

	@Test
	void aNameUsedTwiceInAStageIsRefused() {
		final SetLayout set1 = new SetLayout(1, List.of(BindingLayout.block(0, BindingKind.BUFFER_BLOCK, block("Material", "in_color"), 8),
				BindingLayout.textures(1, "in_color", 1, TextureKind.TEXTURE_2D, false, 17)));
		assertTrue(mentions(problems(List.of(set1), null), "in_color is declared twice"));
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_color", UniformType.VEC4).build();
		assertTrue(mentions(problems(List.of(set1), push), "in_color is declared twice"));
	}

	@Test
	void checkListsEveryProblemInOneMessage() {
		final BlockLayout push = BlockLayout.builder("Push", BlockLayout.Packing.STD430).add("in_m", UniformType.MAT4).add("in_n", UniformType.MAT4)
				.add("in_c", UniformType.VEC4).build();
		final SetLayout extra = new SetLayout(0, List.of(BindingLayout.textures(2, "in_other", 1, TextureKind.TEXTURE_2D, false, 2)));
		final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> ShaderRules.check(stage(List.of(extra), push)));
		assertTrue(error.getMessage().contains("t.frag"), error.getMessage());
		assertTrue(error.getMessage().contains("not in gale:view_scene.glsl") && error.getMessage().contains("push constants of 144"), error.getMessage());
	}
}
