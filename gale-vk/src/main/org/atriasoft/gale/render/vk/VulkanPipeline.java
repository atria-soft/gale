package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;

/**
 * A pipeline of the Vulkan device, as the API sees it: its state, cached by the device (record equality), and the values of its
 * dynamic states. Its VkPipelines are made per disposition of pass, on first use ({@link VkPipelines#specialise}), and belong to
 * its program: they are shared with the pipelines that differ by dynamic states alone, and destroyed with the program. The last
 * dispositions it was specialised for are kept with their VkPipeline ({@link #specialised}): a pass finds its VkPipeline without
 * the key of the program, whose hash walks the whole state.
 */
final class VulkanPipeline extends VulkanObject implements Pipeline {
	/** Dispositions of pass remembered (a pipeline is drawn in one or two: the window, a target, a shadow map). */
	private static final int SPECIALISED = 4;

	private final PipelineState state;
	private final int id;
	private final VkDynamicState dynamic;
	/** The dispositions of pass it was specialised for, the most recent first (render thread). */
	private final PassLayout[] specialisedFor = new PassLayout[VulkanPipeline.SPECIALISED];
	/** Their VkPipelines. */
	private final long[] specialisedHandles = new long[VulkanPipeline.SPECIALISED];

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

	/**
	 * The VkPipeline made for a disposition of pass, when it is one of the last ones. Valid while the program is alive (its
	 * VkPipelines go with it): the caller checks it first. Render thread.
	 * @param pass the disposition
	 * @return the VkPipeline, 0 when it is not remembered
	 */
	long specialised(final PassLayout pass) {
		for (int i = 0; i < VulkanPipeline.SPECIALISED; i++) {
			final PassLayout known = this.specialisedFor[i];
			if (known == null) {
				return 0L;
			}
			if (known == pass) {
				return this.specialisedHandles[i];
			}
			if (known.equals(pass)) {
				// the same disposition in another pass: kept as this one, the next draws of the pass find it without comparing
				this.specialisedFor[i] = pass;
				return this.specialisedHandles[i];
			}
		}
		return 0L;
	}

	/**
	 * Remember the VkPipeline of a disposition of pass, first; the oldest one goes when they are all taken. Render thread.
	 * @param pass the disposition
	 * @param handle its VkPipeline, of the program of the pipeline
	 */
	void keepSpecialised(final PassLayout pass, final long handle) {
		System.arraycopy(this.specialisedFor, 0, this.specialisedFor, 1, VulkanPipeline.SPECIALISED - 1);
		System.arraycopy(this.specialisedHandles, 0, this.specialisedHandles, 1, VulkanPipeline.SPECIALISED - 1);
		this.specialisedFor[0] = pass;
		this.specialisedHandles[0] = handle;
	}

	/** Nothing of its own: its VkPipelines belong to its program. */
	@Override
	void release() {
	}
}
