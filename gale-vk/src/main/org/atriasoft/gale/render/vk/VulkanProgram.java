package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.HashMap;
import java.util.Map;

import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;

/**
 * A program of the Vulkan device (RENDER_VULKAN.md section 6): a VkShaderModule per stage, made from the SPIR-V of the shader
 * build ({@code X.vert.spv}, its sets and bindings as written), the reflection of the build, the interned layout of its sets, and
 * the VkPipelines made for it, one per {@link VkPipelineKey} (the pipelines of the API that differ by their dynamic states alone
 * share one). Its VkPipelines go with it: destroyLater of the program destroys them two frames later, with the modules.
 */
final class VulkanProgram extends VulkanObject implements ShaderProgram {
	private final ProgramReflection reflection;
	private final long vertexModule;
	private final long fragmentModule;
	private final VkLayouts.ProgramLayout layout;
	/** The layout of each set of the reflection, null for a set it does not use: what a draw reads, without a search. */
	private final SetLayout[] sets = new SetLayout[SetLayout.SET_COUNT];
	/** Whether each set has a ring block (binding 0). */
	private final boolean[] ringBlocks = new boolean[SetLayout.SET_COUNT];
	/** Its VkPipelines (render thread). */
	private final Map<VkPipelineKey, Long> pipelines = new HashMap<>();
	/** Those compiled ahead that no draw has asked for yet (render thread). */
	private final Map<VkPipelineKey, VkPipelineJob> jobs = new HashMap<>();

	/**
	 * @param owner the device
	 * @param label vertex + fragment
	 * @param reflection what the build says about it
	 * @param vertexModule the VkShaderModule of the vertex stage
	 * @param fragmentModule the VkShaderModule of the fragment stage
	 * @param layout the layout of its sets (interned by the device, not owned)
	 */
	VulkanProgram(final VkRenderDevice owner, final String label, final ProgramReflection reflection, final long vertexModule, final long fragmentModule,
			final VkLayouts.ProgramLayout layout) {
		super(owner, label);
		this.reflection = reflection;
		this.vertexModule = vertexModule;
		this.fragmentModule = fragmentModule;
		this.layout = layout;
		for (final SetLayout set : reflection.sets()) {
			this.sets[set.set()] = set;
			this.ringBlocks[set.set()] = set.hasRingBlock();
		}
	}

	/**
	 * The layout of a set, as {@code reflection().set(set)} gives it.
	 * @param set 0 to 2
	 * @return the layout, null when the program does not use the set
	 */
	SetLayout set(final int set) {
		return this.sets[set];
	}

	/**
	 * Whether a set the program uses has a ring block, as {@code set(set).hasRingBlock()} says.
	 * @param set 0 to 2, used by the program
	 * @return true for a View or a Draw block
	 */
	boolean hasRingBlock(final int set) {
		return this.ringBlocks[set];
	}

	@Override
	public ProgramReflection reflection() {
		return this.reflection;
	}

	/**
	 * The VkShaderModule of the vertex stage.
	 * @return its handle
	 */
	long vertexModule() {
		return this.vertexModule;
	}

	/**
	 * The VkShaderModule of the fragment stage.
	 * @return its handle
	 */
	long fragmentModule() {
		return this.fragmentModule;
	}

	/**
	 * The layout of its sets and its VkPipelineLayout.
	 * @return the layout
	 */
	VkLayouts.ProgramLayout layout() {
		return this.layout;
	}

	/**
	 * A VkPipeline made for it.
	 * @param key what it is made of
	 * @return its handle, null when none is made yet
	 */
	Long pipeline(final VkPipelineKey key) {
		return this.pipelines.get(key);
	}

	/**
	 * Keep a VkPipeline made for it, destroyed with it.
	 * @param key what it is made of
	 * @param handle the VkPipeline
	 */
	void addPipeline(final VkPipelineKey key, final long handle) {
		this.pipelines.put(key, handle);
	}

	/**
	 * Number of VkPipelines made for it.
	 * @return the count
	 */
	int pipelineCount() {
		return this.pipelines.size();
	}

	/**
	 * The pipeline being compiled ahead for a key, now the caller's.
	 * @param key the key
	 * @return the compilation, null when there is none
	 */
	VkPipelineJob takeJob(final VkPipelineKey key) {
		return this.jobs.remove(key);
	}

	/** Whether the pipeline of a key is there or being compiled. */
	boolean isPrepared(final VkPipelineKey key) {
		return this.pipelines.containsKey(key) || this.jobs.containsKey(key);
	}

	/** Keep a compilation: a draw takes it, or it goes with this program. */
	void addJob(final VkPipelineKey key, final VkPipelineJob job) {
		this.jobs.put(key, job);
	}

	@Override
	void release() {
		final VkDeviceFunctions vk = owner().raw().functions();
		final MemorySegment dev = owner().raw().handle();
		for (final long pipeline : this.pipelines.values()) {
			vk.vkDestroyPipeline(dev, pipeline, MemorySegment.NULL);
		}
		this.pipelines.clear();
		// a compilation reads the modules destroyed below: it is waited for
		for (final VkPipelineJob job : this.jobs.values()) {
			final long pipeline = job.abandon();
			if (pipeline != 0) {
				vk.vkDestroyPipeline(dev, pipeline, MemorySegment.NULL);
			}
		}
		this.jobs.clear();
		vk.vkDestroyShaderModule(dev, this.vertexModule, MemorySegment.NULL);
		vk.vkDestroyShaderModule(dev, this.fragmentModule, MemorySegment.NULL);
	}
}
