package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Two stages linked, with what the build-time reflection says about them.
 * @param dialect NATIVE or LEGACY
 * @param inputs the vertex inputs
 * @param sets the sets the program uses (0 to 2)
 * @param pushConstants the push constants block, null when there are none
 */
public record ProgramReflection(ShaderDialect dialect, List<VertexInput> inputs, List<SetLayout> sets,
		BlockLayout pushConstants) {
	/** A program with nothing to bind (what a null device gives to a program it was not told about). */
	public static final ProgramReflection EMPTY = new ProgramReflection(ShaderDialect.NATIVE, List.of(), List.of(), null);

	public ProgramReflection {
		Objects.requireNonNull(dialect, "dialect");
		inputs = List.copyOf(inputs);
		sets = List.copyOf(sets);
		final Set<Integer> seen = new HashSet<>();
		for (final SetLayout set : sets) {
			if (!seen.add(set.set())) {
				throw new IllegalArgumentException("set " + set.set() + " declared twice");
			}
		}
	}

	/**
	 * The layout of a set.
	 * @param set set index
	 * @return the layout, null when the program does not use the set
	 */
	public SetLayout set(final int set) {
		for (final SetLayout layout : this.sets) {
			if (layout.set() == set) {
				return layout;
			}
		}
		return null;
	}

	/**
	 * Where a uniform lives, by its GLSL name: {@code in_lights[3].color}, {@code in_lightSpaceMatrix},
	 * {@code in_cascadeSplits[2]}. Block members are looked up by their own name (the block name is not part of it).
	 * An indexed name gives a reference to one element (arrayLength 0); a name of an array without index gives the
	 * whole array. A struct element can only be reached member by member.
	 * @param name GLSL name of the uniform
	 * @return the reference, {@link UniformRef#ABSENT} when the program has no such uniform or the index is out of range
	 */
	public UniformRef uniform(final String name) {
		final List<Step> steps = parse(name);
		if (steps == null) {
			return UniformRef.ABSENT;
		}
		if (this.pushConstants != null) {
			final UniformRef found = walk(this.pushConstants, steps, UniformRef.PUSH_CONSTANTS, -1);
			if (found != null) {
				return found;
			}
		}
		for (final SetLayout set : this.sets) {
			for (final BindingLayout binding : set.bindings()) {
				if (binding.block() != null) {
					final UniformRef found = walk(binding.block(), steps, set.set(), binding.binding());
					if (found != null) {
						return found;
					}
				}
			}
		}
		return UniformRef.ABSENT;
	}

	/** One segment of a uniform name: an identifier and an optional index. */
	private record Step(String name, int index) {
	}

	private static List<Step> parse(final String name) {
		if (name == null || name.isEmpty()) {
			return null;
		}
		final List<Step> steps = new ArrayList<>();
		for (final String part : name.split("\\.", -1)) {
			final int open = part.indexOf('[');
			if (open < 0) {
				if (part.isEmpty()) {
					return null;
				}
				steps.add(new Step(part, -1));
				continue;
			}
			if (open == 0 || !part.endsWith("]")) {
				return null;
			}
			try {
				final int index = Integer.parseInt(part.substring(open + 1, part.length() - 1));
				if (index < 0) {
					return null;
				}
				steps.add(new Step(part.substring(0, open), index));
			} catch (final NumberFormatException e) {
				return null;
			}
		}
		return steps;
	}

	/** Look the steps up in one block; null when this block does not have the first member. */
	private static UniformRef walk(final BlockLayout block, final List<Step> steps, final int set, final int binding) {
		if (block.member(steps.get(0).name()) == null) {
			return null;
		}
		BlockLayout current = block;
		int offset = 0;
		for (int i = 0; i < steps.size(); i++) {
			final Step step = steps.get(i);
			final BlockMember member = current.member(step.name());
			if (member == null) {
				return UniformRef.ABSENT;
			}
			offset += member.offset();
			final boolean last = i == steps.size() - 1;
			int arrayLength = member.arrayLength();
			if (step.index() >= 0) {
				if (member.arrayLength() == 0 || step.index() >= member.arrayLength()) {
					return UniformRef.ABSENT;
				}
				offset += step.index() * member.arrayStride();
				arrayLength = 0;
			}
			if (last) {
				return new UniformRef(set, binding, offset, member.type(), arrayLength, arrayLength > 0 ? member.arrayStride() : 0,
						member.matrixStride());
			}
			if (!member.type().isStruct() || arrayLength > 0) {
				return UniformRef.ABSENT;
			}
			current = member.struct();
		}
		return UniformRef.ABSENT;
	}
}
