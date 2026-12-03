package org.atriasoft.gale.render.shader;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.SetLayout;

/**
 * The checks the build makes on the reflection of a native stage (RENDER_API.md sections 2.7 and 5.2): the three-set
 * convention, set 0 equal to the declared one, the limits, the names. The reflection reader has already refused what
 * the API cannot express at all; these are the rules of the convention.
 */
public final class ShaderRules {
	/** Largest push constant block of a program, bytes (the Vulkan guarantee). */
	public static final int MAX_PUSH_BYTES = 128;
	/** Largest uniform block, bytes. */
	public static final int MAX_BLOCK_BYTES = 16 * 1024;
	/** Most texture units a stage may use. */
	public static final int MAX_TEXTURES = 16;
	/** Name of the block at binding 0 of set 0. */
	public static final String VIEW_BLOCK = "View";
	/** Name of the block at binding 0 of set 2. */
	public static final String DRAW_BLOCK = "Draw";

	private ShaderRules() {
	}

	/**
	 * Check one stage; a stage that breaks a rule is refused.
	 *
	 * @param stage the reflection of the stage
	 * @throws IllegalArgumentException listing every broken rule, one per line
	 */
	public static void check(final StageReflection stage) {
		final List<String> problems = problems(stage);
		if (!problems.isEmpty()) {
			throw new IllegalArgumentException(stage.source() + " breaks the shader conventions:\n  " + String.join("\n  ", problems));
		}
	}

	/**
	 * The rules a stage breaks.
	 *
	 * @param stage the reflection of the stage
	 * @return one sentence per broken rule, empty when the stage is fine
	 */
	public static List<String> problems(final StageReflection stage) {
		final List<String> problems = new ArrayList<>();
		int textureUnits = 0;
		final Map<String, String> names = new HashMap<>();
		for (final SetLayout set : stage.sets()) {
			for (final BindingLayout binding : set.bindings()) {
				final String where = "set " + set.set() + " binding " + binding.binding() + " (" + binding.name() + ")";
				if (binding.kind() == BindingKind.TEXTURE) {
					textureUnits += binding.count();
					if (set.set() == 2) {
						problems.add(where + ": set 2 holds the Draw block only, put textures in set 0 or 1");
					}
					claim(names, binding.name(), where, problems);
					continue;
				}
				if (binding.block().size() > MAX_BLOCK_BYTES) {
					problems.add(where + ": block of " + binding.block().size() + " bytes, the limit is " + MAX_BLOCK_BYTES);
				}
				blockNames(binding.block(), where, names, problems);
				if (binding.name().equals(VIEW_BLOCK) && !(set.set() == 0 && binding.binding() == 0)
						|| binding.name().equals(DRAW_BLOCK) && !(set.set() == 2 && binding.binding() == 0)) {
					problems.add(where + ": the block name is reserved for " + (binding.name().equals(VIEW_BLOCK) ? "set 0 binding 0" : "set 2 binding 0"));
				}
				if (set.set() == 2 && !(binding.binding() == 0 && binding.name().equals(DRAW_BLOCK))) {
					problems.add(where + ": set 2 holds the block " + DRAW_BLOCK + " at binding 0 only");
				}
				if (set.set() == 0 && binding.binding() == 0 && !binding.name().equals(VIEW_BLOCK)) {
					problems.add(where + ": set 0 binding 0 is the block " + VIEW_BLOCK);
				}
			}
			int nextFreeUnit = 0;
			for (final BindingLayout binding : set.bindings().stream().filter(candidate -> candidate.kind() == BindingKind.TEXTURE)
					.sorted(Comparator.comparingInt(BindingLayout::binding)).toList()) {
				if (binding.binding() < nextFreeUnit) {
					problems.add("set " + set.set() + " binding " + binding.binding() + " (" + binding.name() + ") is inside the " + nextFreeUnit
							+ " texture units taken by an array of the set");
				}
				nextFreeUnit = Math.max(nextFreeUnit, binding.binding() + binding.count());
			}
			if (set.set() == 0) {
				final SetLayout view = ViewScene.set0();
				for (final BindingLayout binding : set.bindings()) {
					final BindingLayout declared = view.binding(binding.binding());
					if (declared == null) {
						problems.add("set 0 binding " + binding.binding() + " (" + binding.name() + "): not in gale:view_scene.glsl, set 0 is the view/scene set only");
					} else if (!declared.equals(binding)) {
						problems.add("set 0 binding " + binding.binding() + " (" + binding.name() + ") differs from gale:view_scene.glsl: use the include instead of declaring it");
					}
				}
			}
		}
		if (textureUnits > MAX_TEXTURES) {
			problems.add(textureUnits + " textures in one stage, the limit is " + MAX_TEXTURES);
		}
		if (stage.pushConstants() != null) {
			if (stage.pushConstants().size() > MAX_PUSH_BYTES) {
				problems.add("push constants of " + stage.pushConstants().size() + " bytes, the limit is " + MAX_PUSH_BYTES);
			}
			blockNames(stage.pushConstants(), "push constants", names, problems);
		}
		return problems;
	}

	private static void blockNames(final BlockLayout block, final String where, final Map<String, String> names, final List<String> problems) {
		for (final BlockMember member : block.members()) {
			claim(names, member.name(), where, problems);
		}
	}

	private static void claim(final Map<String, String> names, final String name, final String where, final List<String> problems) {
		final String previous = names.putIfAbsent(name, where);
		if (previous != null) {
			problems.add("the name " + name + " is declared twice: " + previous + " and " + where + " (a uniform name must be unique in a program)");
		}
	}
}
