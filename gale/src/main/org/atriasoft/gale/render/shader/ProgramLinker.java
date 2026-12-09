package org.atriasoft.gale.render.shader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.atriasoft.gale.render.BindingKind;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.BlockMember;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.VertexInput;

/**
 * Makes the {@link ProgramReflection} of a program from the reflections of its two stages: the union of the sets (a
 * binding present in both stages must be the same), the push constants (the same block), the vertex inputs, and the
 * check that every input of the fragment stage is written by the vertex stage with the same type (RENDER_API.md
 * section 5.2). Used by the backends when a program is loaded.
 */
public final class ProgramLinker {
	private ProgramLinker() {
	}

	/**
	 * Link two stages.
	 *
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the reflection of the program
	 * @throws IllegalArgumentException when the stages do not fit together; the message names the first problem
	 */
	public static ProgramReflection link(final StageReflection vertex, final StageReflection fragment) {
		if (vertex.stage() != ShaderStage.VERTEX || fragment.stage() != ShaderStage.FRAGMENT) {
			throw new IllegalArgumentException("a program is a vertex stage and a fragment stage, got " + vertex.stage() + " and " + fragment.stage());
		}
		final String name = vertex.source() + " + " + fragment.source();
		final Map<Integer, Map<Integer, BindingLayout>> bySet = new TreeMap<>();
		for (final StageReflection stage : List.of(vertex, fragment)) {
			for (final SetLayout set : stage.sets()) {
				final Map<Integer, BindingLayout> bindings = bySet.computeIfAbsent(set.set(), key -> new TreeMap<>());
				for (final BindingLayout binding : set.bindings()) {
					final BindingLayout previous = bindings.putIfAbsent(binding.binding(), binding);
					if (previous != null && !previous.equals(binding)) {
						throw new IllegalArgumentException(name + ": set " + set.set() + " binding " + binding.binding() + " is declared differently by the "
								+ "two stages (" + previous.name() + " and " + binding.name() + "): declare it once, in an include");
					}
				}
			}
		}
		final List<SetLayout> sets = new ArrayList<>();
		final Map<String, String> names = new HashMap<>();
		for (final Map.Entry<Integer, Map<Integer, BindingLayout>> entry : bySet.entrySet()) {
			int nextFreeUnit = 0;
			for (final BindingLayout binding : entry.getValue().values()) {
				final String where = "set " + entry.getKey() + " binding " + binding.binding();
				if (binding.kind() == BindingKind.TEXTURE) {
					if (binding.binding() < nextFreeUnit) {
						throw new IllegalArgumentException(name + ": " + where + " (" + binding.name() + ") is inside the " + nextFreeUnit
								+ " texture units taken by an array of the set");
					}
					nextFreeUnit = binding.binding() + binding.count();
					claim(names, binding.name(), where, name);
				} else {
					for (final BlockMember member : binding.block().members()) {
						claim(names, member.name(), where, name);
					}
				}
			}
			sets.add(new SetLayout(entry.getKey(), new ArrayList<>(entry.getValue().values())));
		}
		final BlockLayout push = mergePush(vertex, fragment, name);
		if (push != null) {
			for (final BlockMember member : push.members()) {
				claim(names, member.name(), "push constants", name);
			}
		}
		checkVaryings(vertex, fragment, name);
		return new ProgramReflection(ShaderDialect.NATIVE, vertex.inputs(), sets, push);
	}

	private static BlockLayout mergePush(final StageReflection vertex, final StageReflection fragment, final String name) {
		final BlockLayout first = vertex.pushConstants();
		final BlockLayout second = fragment.pushConstants();
		if (first == null || second == null) {
			return first != null ? first : second;
		}
		if (first.size() != second.size() || !first.members().equals(second.members())) {
			throw new IllegalArgumentException(name + ": the push constants of the two stages differ: declare the block once, in an include");
		}
		return first;
	}

	private static void claim(final Map<String, String> names, final String uniform, final String where, final String program) {
		final String previous = names.putIfAbsent(uniform, where);
		if (previous != null) {
			throw new IllegalArgumentException(program + ": the name " + uniform + " is declared twice (" + previous + " and " + where + ")");
		}
	}

	private static void checkVaryings(final StageReflection vertex, final StageReflection fragment, final String name) {
		final Map<Integer, VertexInput> written = new HashMap<>();
		for (final VertexInput output : vertex.outputs()) {
			written.put(output.location(), output);
		}
		for (final VertexInput input : fragment.inputs()) {
			final VertexInput output = written.get(input.location());
			if (output == null) {
				throw new IllegalArgumentException(name + ": the fragment input " + input.name() + " at location " + input.location()
						+ " is not written by the vertex stage");
			}
			if (output.type() != input.type()) {
				throw new IllegalArgumentException(name + ": location " + input.location() + " is " + output.type() + " in the vertex stage ("
						+ output.name() + ") and " + input.type() + " in the fragment stage (" + input.name() + ")");
			}
		}
	}
}
