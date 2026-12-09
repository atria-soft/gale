package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;

/**
 * A pipeline of the Vulkan device, as the API sees it: its state, cached by the device (record equality), and the values of its
 * dynamic states. Its VkPipelines are made per disposition of pass, on first use ({@link VkPipelines#specialise}), and belong to
 * its program: they are shared with the pipelines that differ by dynamic states alone, and destroyed with the program.
 */
final class VulkanPipeline extends VulkanObject implements Pipeline {
	private final PipelineState state;
	private final int id;
	private final VkDynamicState dynamic;

	/**
	 * @param owner the device
	 * @param state the state, the cache key
	 * @param label name for the debug tools
	 * @param id number in the device, from 1
	 */
	VulkanPipeline(final VkRenderDevice owner, final PipelineState state, final String label, final int id) {
		super(owner, label);
		this.state = state;
		this.id = id;
		this.dynamic = VkDynamicState.of(state);
	}

	@Override
	public PipelineState state() {
		return this.state;
	}

	@Override
	public int id() {
		return this.id;
	}

	/**
	 * The values the draw sets dynamically.
	 * @return them
	 */
	VkDynamicState dynamic() {
		return this.dynamic;
	}

	/**
	 * Its program.
	 * @return the program of its state
	 */
	VulkanProgram program() {
		return (VulkanProgram) this.state.program();
	}

	/** Nothing of its own: its VkPipelines belong to its program. */
	@Override
	void release() {
	}
}
