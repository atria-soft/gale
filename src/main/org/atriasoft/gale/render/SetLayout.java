package org.atriasoft.gale.render;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The layout of one set of a program: set 0 view, 1 material, 2 per draw block. A RING_BLOCK can only be the binding 0 of its set.
 * @param set set index, 0 to 2
 * @param bindings the bindings of the set
 */
public record SetLayout(int set, List<BindingLayout> bindings) {
	/** Number of sets of the convention. */
	public static final int SET_COUNT = 3;

	public SetLayout {
		if (set < 0 || set >= SET_COUNT) {
			throw new IllegalArgumentException("set " + set + " is not in [0, " + (SET_COUNT - 1) + "]");
		}
		bindings = List.copyOf(bindings);
		final Set<Integer> seen = new HashSet<>();
		for (final BindingLayout binding : bindings) {
			if (!seen.add(binding.binding())) {
				throw new IllegalArgumentException("set " + set + ": binding " + binding.binding() + " declared twice");
			}
			if (binding.kind() == BindingKind.RING_BLOCK && binding.binding() != 0) {
				throw new IllegalArgumentException("set " + set + ": the RING_BLOCK " + binding.name() + " is at binding "
						+ binding.binding() + ", it must be at binding 0 (one dynamic offset per set)");
			}
		}
	}

	/**
	 * A binding by number.
	 * @param binding binding number
	 * @return the binding, null when absent
	 */
	public BindingLayout binding(final int binding) {
		for (final BindingLayout candidate : this.bindings) {
			if (candidate.binding() == binding) {
				return candidate;
			}
		}
		return null;
	}

	/**
	 * Tell if binding 0 is a block taken from the frame ring (View, Draw).
	 * @return true when the set needs ring data at each bind
	 */
	public boolean hasRingBlock() {
		final BindingLayout first = binding(0);
		return first != null && first.kind() == BindingKind.RING_BLOCK;
	}
}
