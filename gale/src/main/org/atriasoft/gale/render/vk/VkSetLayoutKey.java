package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.vk.ffi.Vk;

/**
 * What a VkDescriptorSetLayout is made of (RENDER_VULKAN.md section 6): per binding its number, its descriptor type and its
 * count, every stage of the graphics pipeline seeing it. The names and the block layouts of the reflection are not part of it:
 * two programs that declare the same kinds at the same bindings share the layout, so a set bound for one stays bound for the
 * other. Interned by the device. Pure.
 * @param slots the bindings, by number
 */
record VkSetLayoutKey(List<Slot> slots) {
	/** The layout of a set a program does not use. */
	static final VkSetLayoutKey EMPTY = new VkSetLayoutKey(List.of());

	/**
	 * One binding.
	 * @param binding its number
	 * @param descriptorType its VkDescriptorType
	 * @param count the number of descriptors (textures of an array)
	 */
	record Slot(int binding, int descriptorType, int count) {
	}

	VkSetLayoutKey {
		slots = List.copyOf(slots);
	}

	/**
	 * The key of a set of a program.
	 * @param layout the set, null when the program does not use it
	 * @return its key, {@link #EMPTY} for null
	 */
	static VkSetLayoutKey of(final SetLayout layout) {
		if (layout == null) {
			return VkSetLayoutKey.EMPTY;
		}
		final List<Slot> slots = new ArrayList<>();
		for (final BindingLayout binding : layout.bindings()) {
			slots.add(new Slot(binding.binding(), VkStates.descriptorType(binding.kind()), binding.count()));
		}
		slots.sort(Comparator.comparingInt(Slot::binding));
		return new VkSetLayoutKey(slots);
	}

	/**
	 * The keys of the sets 0, 1 and 2 of a program, in order: what its pipeline layout is made of (with the push constant range
	 * every layout has). A set the program does not use has the empty layout.
	 * @param reflection the program
	 * @return the three keys
	 */
	static List<VkSetLayoutKey> program(final ProgramReflection reflection) {
		final List<VkSetLayoutKey> keys = new ArrayList<>();
		for (int set = 0; set < SetLayout.SET_COUNT; set++) {
			keys.add(VkSetLayoutKey.of(reflection.set(set)));
		}
		return List.copyOf(keys);
	}

	/**
	 * Number of dynamic offsets a set of this layout takes at its bind (its ring block).
	 * @return 0 or 1
	 */
	int dynamicCount() {
		int count = 0;
		for (final Slot slot : this.slots) {
			if (slot.descriptorType() == Vk.VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER_DYNAMIC) {
				count++;
			}
		}
		return count;
	}
}
