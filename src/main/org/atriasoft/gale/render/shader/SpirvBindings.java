package org.atriasoft.gale.render.shader;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

/**
 * Rewrites the resource decorations of a SPIR-V module for the GL backend: the {@code Binding} of every variable
 * becomes its GL slot ({@link GlSlots}) and the {@code DescriptorSet} becomes 0, so that SPIRV-Cross, which writes
 * {@code layout(binding = N)} and knows nothing of sets, gives bindings that are unique in the program.
 */
public final class SpirvBindings {
	private static final int MAGIC = 0x07230203;
	private static final int HEADER_WORDS = 5;
	private static final int OP_DECORATE = 71;
	private static final int DECORATION_BINDING = 33;
	private static final int DECORATION_DESCRIPTOR_SET = 34;

	private SpirvBindings() {
	}

	/** Key of a (set, binding) pair in the slot map of {@link #remap}. */
	public static long key(final int set, final int binding) {
		return ((long) set << 32) | (binding & 0xFFFFFFFFL);
	}

	/**
	 * Make the copy of a module with its bindings replaced.
	 *
	 * @param module the SPIR-V binary
	 * @param glSlots the GL slot of each (set, binding) ({@link #key}); a variable not in the map is left alone
	 * @return the rewritten module
	 * @throws IllegalArgumentException when the bytes are not a SPIR-V module
	 */
	public static byte[] remap(final byte[] module, final Map<Long, Integer> glSlots) {
		if (module.length < HEADER_WORDS * 4 || module.length % 4 != 0) {
			throw new IllegalArgumentException("not a SPIR-V module: " + module.length + " bytes");
		}
		final ByteBuffer words = ByteBuffer.wrap(module.clone());
		words.order(ByteOrder.LITTLE_ENDIAN);
		if (words.getInt(0) != MAGIC) {
			words.order(ByteOrder.BIG_ENDIAN);
			if (words.getInt(0) != MAGIC) {
				throw new IllegalArgumentException("not a SPIR-V module: bad magic number");
			}
		}
		final int count = module.length / 4;
		final Map<Integer, Integer> sets = new HashMap<>();
		final Map<Integer, Integer> bindings = new HashMap<>();
		// first pass: the set and the binding of each variable
		for (int word = HEADER_WORDS; word < count;) {
			final int header = words.getInt(word * 4);
			final int length = header >>> 16;
			if (length == 0 || word + length > count) {
				throw new IllegalArgumentException("not a SPIR-V module: bad instruction at word " + word);
			}
			if ((header & 0xFFFF) == OP_DECORATE && length >= 4) {
				final int target = words.getInt((word + 1) * 4);
				final int decoration = words.getInt((word + 2) * 4);
				if (decoration == DECORATION_DESCRIPTOR_SET) {
					sets.put(target, words.getInt((word + 3) * 4));
				} else if (decoration == DECORATION_BINDING) {
					bindings.put(target, words.getInt((word + 3) * 4));
				}
			}
			word += length;
		}
		// second pass: rewrite
		for (int word = HEADER_WORDS; word < count;) {
			final int header = words.getInt(word * 4);
			final int length = header >>> 16;
			if ((header & 0xFFFF) == OP_DECORATE && length >= 4) {
				final int target = words.getInt((word + 1) * 4);
				final int decoration = words.getInt((word + 2) * 4);
				final Integer slot = sets.containsKey(target) && bindings.containsKey(target)
						? glSlots.get(key(sets.get(target), bindings.get(target)))
						: null;
				if (slot != null && decoration == DECORATION_BINDING) {
					words.putInt((word + 3) * 4, slot);
				} else if (slot != null && decoration == DECORATION_DESCRIPTOR_SET) {
					words.putInt((word + 3) * 4, 0);
				}
			}
			word += length;
		}
		return words.array();
	}
}
