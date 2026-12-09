package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorSetLayoutBinding;
import org.atriasoft.gale.render.vk.ffi.VkDescriptorSetLayoutCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkPipelineLayoutCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPushConstantRange;

/**
 * The descriptor set layouts and pipeline layouts of a device (RENDER_VULKAN.md section 6), interned: a set layout per
 * {@link VkSetLayoutKey}, a pipeline layout per (set 0, set 1, set 2) with the same push constant range of
 * {@link VkCapabilities#PUSH_CONSTANT_BYTES} bytes, every graphics stage, in all of them (the push constants survive a change of
 * pipeline). Two programs whose sets have the same kinds at the same bindings get the same handles: lot R6.5 compares them to
 * know what a new pipeline disturbs. They live as long as the device. Render thread only.
 */
final class VkLayouts {
	/**
	 * The layout of a program.
	 * @param keys the keys of its sets 0, 1 and 2
	 * @param sets the VkDescriptorSetLayout of its sets 0, 1 and 2 (the empty one for a set it does not use)
	 * @param handle the VkPipelineLayout
	 */
	record ProgramLayout(List<VkSetLayoutKey> keys, List<Long> sets, long handle) {
		ProgramLayout {
			keys = List.copyOf(keys);
			sets = List.copyOf(sets);
		}

		/**
		 * The VkDescriptorSetLayout of a set.
		 * @param set 0 to 2
		 * @return its handle
		 */
		long set(final int set) {
			return this.sets.get(set);
		}
	}

	private final VulkanDevice device;
	private final Map<VkSetLayoutKey, Long> setLayouts = new HashMap<>();
	private final Map<List<VkSetLayoutKey>, ProgramLayout> pipelineLayouts = new HashMap<>();

	/**
	 * @param device the device that owns the layouts
	 */
	VkLayouts(final VulkanDevice device) {
		this.device = device;
	}

	/**
	 * The layout of a program, made on first use.
	 * @param reflection the program
	 * @param label the program, for the messages and the debug names
	 * @return its layout
	 */
	ProgramLayout program(final ProgramReflection reflection, final String label) {
		final List<VkSetLayoutKey> keys = VkSetLayoutKey.program(reflection);
		final ProgramLayout known = this.pipelineLayouts.get(keys);
		if (known != null) {
			return known;
		}
		final List<Long> sets = new ArrayList<>();
		for (int set = 0; set < SetLayout.SET_COUNT; set++) {
			sets.add(this.setLayout(keys.get(set), label + " set " + set));
		}
		final VkDeviceFunctions vk = this.device.functions();
		final long handle;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment layouts = this.device.scratch().allocate(ValueLayout.JAVA_LONG, SetLayout.SET_COUNT);
			for (int set = 0; set < SetLayout.SET_COUNT; set++) {
				layouts.setAtIndex(ValueLayout.JAVA_LONG, set, sets.get(set));
			}
			final MemorySegment range = VkPushConstantRange.allocate(this.device.scratch());
			VkPushConstantRange.stageFlags(range, Vk.VK_SHADER_STAGE_ALL_GRAPHICS);
			VkPushConstantRange.offset(range, 0);
			VkPushConstantRange.size(range, VkCapabilities.PUSH_CONSTANT_BYTES);
			final MemorySegment info = VkPipelineLayoutCreateInfo.allocate(this.device.scratch());
			VkPipelineLayoutCreateInfo.setLayoutCount(info, SetLayout.SET_COUNT);
			VkPipelineLayoutCreateInfo.pSetLayouts(info, layouts);
			VkPipelineLayoutCreateInfo.pushConstantRangeCount(info, 1);
			VkPipelineLayoutCreateInfo.pPushConstantRanges(info, range);
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreatePipelineLayout(this.device.handle(), info, MemorySegment.NULL, out), label, "vkCreatePipelineLayout");
			handle = out.get(ValueLayout.JAVA_LONG, 0);
		}
		final ProgramLayout layout = new ProgramLayout(keys, sets, handle);
		this.pipelineLayouts.put(keys, layout);
		this.device.instance().raiseIfFatal("vkCreatePipelineLayout");
		this.device.name(Vk.VK_OBJECT_TYPE_PIPELINE_LAYOUT, handle, "layout of " + label);
		return layout;
	}

	/**
	 * The set layout of a set of the API (a resource set is made for it), made on first use: the one of every program whose set
	 * has the same kinds at the same bindings.
	 * @param layout the set
	 * @param label what needs it, for the debug name of a new one
	 * @return the VkDescriptorSetLayout
	 */
	long setLayout(final SetLayout layout, final String label) {
		return this.setLayout(VkSetLayoutKey.of(layout), label);
	}

	/** The set layout of a key, made on first use (named after the first program that needs it). */
	private long setLayout(final VkSetLayoutKey key, final String label) {
		final Long known = this.setLayouts.get(key);
		if (known != null) {
			return known;
		}
		final long handle;
		try (VkScratch.Mark mark = this.device.scratch().mark()) {
			final MemorySegment info = VkDescriptorSetLayoutCreateInfo.allocate(this.device.scratch());
			if (!key.slots().isEmpty()) {
				final MemorySegment bindings = VkDescriptorSetLayoutBinding.allocateArray(this.device.scratch(), key.slots().size());
				for (int i = 0; i < key.slots().size(); i++) {
					final VkSetLayoutKey.Slot slot = key.slots().get(i);
					final MemorySegment one = VkDescriptorSetLayoutBinding.at(bindings, i);
					VkDescriptorSetLayoutBinding.binding(one, slot.binding());
					VkDescriptorSetLayoutBinding.descriptorType(one, slot.descriptorType());
					VkDescriptorSetLayoutBinding.descriptorCount(one, slot.count());
					VkDescriptorSetLayoutBinding.stageFlags(one, Vk.VK_SHADER_STAGE_ALL_GRAPHICS);
				}
				VkDescriptorSetLayoutCreateInfo.bindingCount(info, key.slots().size());
				VkDescriptorSetLayoutCreateInfo.pBindings(info, bindings);
			}
			final MemorySegment out = this.device.scratch().allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(this.device.functions().vkCreateDescriptorSetLayout(this.device.handle(), info, MemorySegment.NULL, out), label,
					"vkCreateDescriptorSetLayout");
			handle = out.get(ValueLayout.JAVA_LONG, 0);
		}
		this.setLayouts.put(key, handle);
		this.device.instance().raiseIfFatal("vkCreateDescriptorSetLayout");
		this.device.name(Vk.VK_OBJECT_TYPE_DESCRIPTOR_SET_LAYOUT, handle, key.slots().isEmpty() ? "empty set layout" : "set layout of " + label);
		return handle;
	}

	/**
	 * Number of set layouts made.
	 * @return the count
	 */
	int setLayoutCount() {
		return this.setLayouts.size();
	}

	/**
	 * Number of pipeline layouts made.
	 * @return the count
	 */
	int pipelineLayoutCount() {
		return this.pipelineLayouts.size();
	}

	/** Destroy every layout: the pipeline layouts, then the set layouts. Render thread, once the GPU no longer uses them. */
	void close() {
		final MemorySegment dev = this.device.handle();
		final VkDeviceFunctions vk = this.device.functions();
		for (final ProgramLayout layout : this.pipelineLayouts.values()) {
			vk.vkDestroyPipelineLayout(dev, layout.handle(), MemorySegment.NULL);
		}
		this.pipelineLayouts.clear();
		for (final long handle : this.setLayouts.values()) {
			vk.vkDestroyDescriptorSetLayout(dev, handle, MemorySegment.NULL);
		}
		this.setLayouts.clear();
	}
}
