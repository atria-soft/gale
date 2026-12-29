package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BlockLayout;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.RenderRules;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.shader.NativeOutputs;
import org.atriasoft.gale.render.shader.ShaderSources;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkGraphicsPipelineCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineColorBlendAttachmentState;
import org.atriasoft.gale.render.vk.ffi.VkPipelineColorBlendStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineCreationFeedback;
import org.atriasoft.gale.render.vk.ffi.VkPipelineCreationFeedbackCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineDepthStencilStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineDynamicStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineInputAssemblyStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineMultisampleStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineRasterizationStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineRenderingCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineShaderStageCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineVertexInputStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkPipelineViewportStateCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkShaderModuleCreateInfo;
import org.atriasoft.gale.render.vk.ffi.VkVertexInputAttributeDescription;
import org.atriasoft.gale.render.vk.ffi.VkVertexInputBindingDescription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The programs and pipelines of the Vulkan device (RENDER_VULKAN.md section 6, lot R6.4). A program is native only: its two
 * VkShaderModules come from the SPIR-V of the shader build, its reflection from the build too (as on OpenGL and the null
 * device), its set and pipeline layouts are interned ({@link VkLayouts}); a legacy program is refused. A pipeline of the API is
 * cached by its state; its VkPipelines are made per disposition of pass at the first use ({@link #specialise}), with the dynamic
 * states of {@link VkStates#dynamicStates}, through the disk cache ({@link VkPipelineCache}), and kept by the program for the
 * pipelines that share their {@link VkPipelineKey}. The draws (lot R6.5) ask {@link #specialise} for the VkPipeline of the pass
 * they are in. Render thread, but {@link #forget} (destroyLater, any thread).
 */
final class VkPipelines {
	private static final Logger LOGGER = LoggerFactory.getLogger(VkPipelines.class);
	/** The first word of a SPIR-V module, little-endian. */
	private static final int SPIRV_MAGIC = 0x07230203;
	/** Words of the header of a SPIR-V module. */
	private static final int SPIRV_HEADER_WORDS = 5;

	private final VkRenderDevice owner;
	private final VulkanDevice device;
	private final DeviceCapabilities caps;
	private final Consumer<VulkanObject> tracker;
	private final VkLayouts layouts;
	private final VkPipelineCache cache;
	private final Map<PipelineState, VulkanPipeline> pipelines = new ConcurrentHashMap<>();
	private final AtomicInteger ids = new AtomicInteger();
	private final int[] dynamicStates;
	private int compiled;
	private int ahead;
	private int cacheHits;
	private int feedbacks;

	/**
	 * @param owner the device
	 * @param tracker what makes an object one of the device (destroyed with it)
	 * @param cacheDirectory the folder of the disk cache, null when it is off
	 */
	VkPipelines(final VkRenderDevice owner, final Consumer<VulkanObject> tracker, final Path cacheDirectory) {
		this.owner = owner;
		this.device = owner.raw();
		this.caps = owner.capabilities();
		this.tracker = tracker;
		this.layouts = new VkLayouts(this.device);
		this.cache = new VkPipelineCache(this.device, cacheDirectory);
		this.dynamicStates = VkStates.dynamicStates(this.caps.wideLines());
	}

	/**
	 * Load a native program: its reflection (checked against its sources, linked), its SPIR-V, its layout, its modules. A legacy
	 * program (GLSL 400 with loose uniforms, no build outputs) is refused: Vulkan loads native shaders only.
	 * @param vertex the vertex stage
	 * @param fragment the fragment stage
	 * @return the program, not tracked yet
	 * @throws RenderException for a legacy program, missing or stale build outputs, stages that do not link, a SPIR-V that is
	 *         not one, push constants larger than every layout's range, or a failed creation
	 */
	VulkanProgram load(final Uri vertex, final Uri fragment) {
		Objects.requireNonNull(vertex, "vertex");
		Objects.requireNonNull(fragment, "fragment");
		final String label = vertex + " + " + fragment;
		if (!NativeOutputs.isNative(vertex, fragment)) {
			final String vertexSource = VkPipelines.sourceOf(vertex);
			final String fragmentSource = VkPipelines.sourceOf(fragment);
			// a #version 450 source without outputs: the shader build did not run (the message of the other backends)
			NativeOutputs.rejectUnbuilt(label, vertexSource, fragmentSource);
			throw new RenderException(label, VkPipelines.legacyName(vertexSource, fragmentSource)
					+ " shader: port it to #version 450 (doc/SHADER_LINT.md), Vulkan loads native shaders only", "");
		}
		final ProgramReflection reflection = NativeOutputs.program(vertex, fragment);
		final BlockLayout push = reflection.pushConstants();
		if (push != null && push.size() > VkCapabilities.PUSH_CONSTANT_BYTES) {
			throw new RenderException(label, "push constants of " + push.size() + " bytes, the layouts have " + VkCapabilities.PUSH_CONSTANT_BYTES, "");
		}
		final byte[] vertexCode = VkPipelines.spirv(vertex);
		final byte[] fragmentCode = VkPipelines.spirv(fragment);
		final VkLayouts.ProgramLayout layout = this.layouts.program(reflection, label);
		final long vertexModule = this.module(vertexCode, label + " (vertex)");
		final long fragmentModule;
		try {
			fragmentModule = this.module(fragmentCode, label + " (fragment)");
		} catch (final RuntimeException | Error e) {
			this.device.functions().vkDestroyShaderModule(this.device.handle(), vertexModule, MemorySegment.NULL);
			throw e;
		}
		return new VulkanProgram(this.owner, label, reflection, vertexModule, fragmentModule, layout);
	}

	/** The text of a shader, null when it cannot be read. */
	private static String sourceOf(final Uri stage) {
		return stage.exist() ? Uri.getAllDataString(stage) : null;
	}

	/** "GLSL 400" (the version of the stages, both when they differ), or "GLSL" when none can be read. */
	private static String legacyName(final String vertexSource, final String fragmentSource) {
		final int vertexVersion = vertexSource == null ? 0 : ShaderSources.versionOf(vertexSource);
		final int fragmentVersion = fragmentSource == null ? 0 : ShaderSources.versionOf(fragmentSource);
		if (vertexVersion == 0 && fragmentVersion == 0) {
			return "legacy GLSL";
		}
		if (vertexVersion == fragmentVersion || fragmentVersion == 0) {
			return "GLSL " + vertexVersion;
		}
		if (vertexVersion == 0) {
			return "GLSL " + fragmentVersion;
		}
		return "GLSL " + vertexVersion + " + " + fragmentVersion;
	}

	/**
	 * The SPIR-V of a stage, as the build wrote it ({@code X.spv}).
	 * @param stage the source of the stage
	 * @return its words, little-endian
	 */
	static byte[] spirv(final Uri stage) {
		final Uri uri = NativeOutputs.output(stage, ".spv");
		if (!uri.exist()) {
			throw new RenderException(uri.toString(), "the SPIR-V of the shader build not found", "");
		}
		final byte[] code = Uri.getAllData(uri);
		final String problem = VkPipelines.spirvProblem(code);
		if (problem != null) {
			throw new RenderException(uri.toString(), problem + ": run the shader build again (mvn compile)", "");
		}
		return code;
	}

	/**
	 * Why bytes are not a SPIR-V module: too short, not made of words, no magic number.
	 * @param code the bytes
	 * @return the reason, null when they look like one
	 */
	static String spirvProblem(final byte[] code) {
		if (code == null || code.length < VkPipelines.SPIRV_HEADER_WORDS * Integer.BYTES) {
			return "not a SPIR-V module (" + (code == null ? 0 : code.length) + " bytes, shorter than its header)";
		}
		if (code.length % Integer.BYTES != 0) {
			return "not a SPIR-V module (" + code.length + " bytes, not a whole number of words)";
		}
		final int magic = ByteBuffer.wrap(code).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
		if (magic != VkPipelines.SPIRV_MAGIC) {
			return "not a SPIR-V module (first word 0x" + Integer.toHexString(magic) + ")";
		}
		return null;
	}

	/** A VkShaderModule (its code copied into memory of the call: a module may be larger than the scratch). */
	private long module(final byte[] code, final String label) {
		final VkDeviceFunctions vk = this.device.functions();
		final long handle;
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment words = call.allocate(code.length, Integer.BYTES);
			MemorySegment.copy(code, 0, words, ValueLayout.JAVA_BYTE, 0, code.length);
			final MemorySegment info = VkShaderModuleCreateInfo.allocate(call);
			VkShaderModuleCreateInfo.codeSize(info, code.length);
			VkShaderModuleCreateInfo.pCode(info, words);
			final MemorySegment out = call.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateShaderModule(this.device.handle(), info, MemorySegment.NULL, out), label, "vkCreateShaderModule");
			handle = out.get(ValueLayout.JAVA_LONG, 0);
		}
		try {
			this.device.instance().raiseIfFatal("vkCreateShaderModule");
			this.device.name(Vk.VK_OBJECT_TYPE_SHADER_MODULE, handle, label);
		} catch (final RuntimeException | Error e) {
			vk.vkDestroyShaderModule(this.device.handle(), handle, MemorySegment.NULL);
			throw e;
		}
		return handle;
	}

	/**
	 * The pipeline of a state, cached by its state (record equality); the first label given wins. No Vulkan call: the
	 * VkPipelines are made at their first pass. Called under the lock of the device's life cycle.
	 * @param state the state, its program one of the device
	 * @param label name for the debug tools
	 * @return the pipeline
	 */
	VulkanPipeline pipeline(final PipelineState state, final String label) {
		if (!(state.program() instanceof VulkanProgram)) {
			throw new IllegalArgumentException("pipeline: " + state.program() + " is not a program of the Vulkan device");
		}
		return this.pipelines.computeIfAbsent(state, key -> {
			final VulkanPipeline made = new VulkanPipeline(this.owner, key, label, this.ids.incrementAndGet());
			this.tracker.accept(made);
			return made;
		});
	}

	/**
	 * The VkPipeline of a pipeline in a disposition of pass, made on first use (the program keeps it for every pipeline of the
	 * same {@link VkPipelineKey}; the pipeline remembers the last dispositions it was drawn in, so that a pass finds its VkPipeline
	 * without hashing the key). What a draw binds (lot R6.5). Render thread; inside a frame or outside.
	 * @param pipeline the pipeline, of this device and alive
	 * @param pass the disposition of the pass
	 * @return the VkPipeline
	 * @throws IllegalArgumentException for a disposition the device cannot draw into
	 * @throws IllegalStateException when the pipeline or its program is destroyed, or the device closed
	 */
	long specialise(final VulkanPipeline pipeline, final PassLayout pass) {
		this.owner.requireFrameLive("pipeline");
		Objects.requireNonNull(pass, "pass");
		RenderRules.requireAlive(pipeline, "pipeline");
		final VulkanProgram program = pipeline.program();
		RenderRules.requireAlive(program, "pipeline program");
		final long remembered = pipeline.specialised(pass);
		if (remembered != 0L) {
			return remembered;
		}
		final VkPipelineKey key = VkPipelineKey.of(pipeline.state(), pass);
		final Long known = program.pipeline(key);
		final long handle;
		if (known != null) {
			handle = known;
		} else {
			pass.check(this.caps, key.blend(), pipeline.label());
			final VkPipelineJob job = program.takeJob(key);
			handle = job == null ? this.create(program, key, pipeline.label()) : this.finish(job, key, pipeline.label());
			program.addPipeline(key, handle);
		}
		pipeline.keepSpecialised(pass, handle);
		return handle;
	}

	/**
	 * Have the VkPipeline of a pipeline in a disposition of pass compiled by another thread, for {@link #specialise} to find it at
	 * the first draw. Nothing when it is there or being compiled. What the compilation reads is not changed by anyone: the key,
	 * the modules and the layout of the program, which waits for it before it goes; the VkPipelineCache locks itself. Render thread.
	 * @param pipeline the pipeline, of this device and alive
	 * @param pass the disposition of the passes
	 * @throws IllegalArgumentException for a disposition the device cannot draw into
	 * @throws IllegalStateException when the pipeline or its program is destroyed, or the device closed
	 */
	void prepare(final VulkanPipeline pipeline, final PassLayout pass) {
		this.owner.requireFrameLive("pipeline");
		Objects.requireNonNull(pass, "pass");
		RenderRules.requireAlive(pipeline, "pipeline");
		final VulkanProgram program = pipeline.program();
		RenderRules.requireAlive(program, "pipeline program");
		final VkPipelineKey key = VkPipelineKey.of(pipeline.state(), pass);
		if (program.isPrepared(key)) {
			return;
		}
		pass.check(this.caps, key.blend(), pipeline.label());
		// opened here: only the render thread opens it
		final long cacheHandle = this.cache.handle();
		final String name = VkPipelines.name(pipeline.label(), key);
		final VkPipelineJob job = new VkPipelineJob(() -> this.compile(program, key, name, cacheHandle));
		program.addJob(key, job);
		job.start();
	}

	private static String name(final String label, final VkPipelineKey key) {
		return label + " [" + key.pass() + "]";
	}

	/** Make a VkPipeline for the draw that waits for it. */
	private long create(final VulkanProgram program, final VkPipelineKey key, final String label) {
		final String name = VkPipelines.name(label, key);
		final long start = System.nanoTime();
		final VkPipelineJob.Made made = this.compile(program, key, name, this.cache.handle());
		// a pipeline compiled while the game runs costs a frame (the Perf: and Hitch: lines)
		Diagnostics.perf().compiled(System.nanoTime() - start);
		return this.adopt(made, name, "");
	}

	/** Take a VkPipeline compiled ahead; the frame pays what is left of it. */
	private long finish(final VkPipelineJob job, final VkPipelineKey key, final String label) {
		final String name = VkPipelines.name(label, key);
		this.ahead++;
		if (job.isDone()) {
			return this.adopt(job.take(), name, ", ahead");
		}
		final long start = System.nanoTime();
		final VkPipelineJob.Made made = job.take();
		Diagnostics.perf().compiled(System.nanoTime() - start);
		return this.adopt(made, name, ", ahead but not in time");
	}

	/**
	 * Compile a VkPipeline: every state of the key, the dynamic ones left to the draw, through the cache, with its feedback. Any
	 * thread: it writes nothing of this object.
	 */
	private VkPipelineJob.Made compile(final VulkanProgram program, final VkPipelineKey key, final String name, final long cacheHandle) {
		final VkDeviceFunctions vk = this.device.functions();
		try (Arena call = Arena.ofConfined()) {
			final MemorySegment entry = call.allocateFrom("main");
			final MemorySegment stages = VkPipelineShaderStageCreateInfo.allocateArray(call, 2);
			VkPipelineShaderStageCreateInfo.stage(VkPipelineShaderStageCreateInfo.at(stages, 0), Vk.VK_SHADER_STAGE_VERTEX_BIT);
			VkPipelineShaderStageCreateInfo.module(VkPipelineShaderStageCreateInfo.at(stages, 0), program.vertexModule());
			VkPipelineShaderStageCreateInfo.pName(VkPipelineShaderStageCreateInfo.at(stages, 0), entry);
			VkPipelineShaderStageCreateInfo.stage(VkPipelineShaderStageCreateInfo.at(stages, 1), Vk.VK_SHADER_STAGE_FRAGMENT_BIT);
			VkPipelineShaderStageCreateInfo.module(VkPipelineShaderStageCreateInfo.at(stages, 1), program.fragmentModule());
			VkPipelineShaderStageCreateInfo.pName(VkPipelineShaderStageCreateInfo.at(stages, 1), entry);

			final MemorySegment info = VkGraphicsPipelineCreateInfo.allocate(call);
			VkGraphicsPipelineCreateInfo.stageCount(info, 2);
			VkGraphicsPipelineCreateInfo.pStages(info, stages);
			VkGraphicsPipelineCreateInfo.pVertexInputState(info, VkPipelines.vertexInput(call, key.vertexLayout()));
			final MemorySegment assembly = VkPipelineInputAssemblyStateCreateInfo.allocate(call);
			VkPipelineInputAssemblyStateCreateInfo.topology(assembly, VkStates.topology(key.topology()));
			VkGraphicsPipelineCreateInfo.pInputAssemblyState(info, assembly);
			// viewport and scissor are dynamic: one of each, given at the draw
			final MemorySegment viewport = VkPipelineViewportStateCreateInfo.allocate(call);
			VkPipelineViewportStateCreateInfo.viewportCount(viewport, 1);
			VkPipelineViewportStateCreateInfo.scissorCount(viewport, 1);
			VkGraphicsPipelineCreateInfo.pViewportState(info, viewport);
			// culling, front face, depth bias and (with wide lines) line width are dynamic: placeholders here
			final MemorySegment raster = VkPipelineRasterizationStateCreateInfo.allocate(call);
			VkPipelineRasterizationStateCreateInfo.polygonMode(raster, VkStates.polygonMode(key.polygonMode()));
			VkPipelineRasterizationStateCreateInfo.cullMode(raster, Vk.VK_CULL_MODE_NONE);
			VkPipelineRasterizationStateCreateInfo.frontFace(raster, Vk.VK_FRONT_FACE_COUNTER_CLOCKWISE);
			VkPipelineRasterizationStateCreateInfo.lineWidth(raster, 1f);
			VkGraphicsPipelineCreateInfo.pRasterizationState(info, raster);
			final MemorySegment multisample = VkPipelineMultisampleStateCreateInfo.allocate(call);
			// the bit of a sample count is the count
			VkPipelineMultisampleStateCreateInfo.rasterizationSamples(multisample, key.pass().samples());
			VkGraphicsPipelineCreateInfo.pMultisampleState(info, multisample);
			// test, write and function of the depth are dynamic; no stencil, no depth bounds
			final MemorySegment depth = VkPipelineDepthStencilStateCreateInfo.allocate(call);
			VkPipelineDepthStencilStateCreateInfo.depthCompareOp(depth, Vk.VK_COMPARE_OP_LESS);
			VkPipelineDepthStencilStateCreateInfo.maxDepthBounds(depth, 1f);
			VkGraphicsPipelineCreateInfo.pDepthStencilState(info, depth);
			VkGraphicsPipelineCreateInfo.pColorBlendState(info, VkPipelines.colorBlend(call, key.blend(), key.pass().colors().size()));
			final MemorySegment dynamic = VkPipelineDynamicStateCreateInfo.allocate(call);
			VkPipelineDynamicStateCreateInfo.dynamicStateCount(dynamic, this.dynamicStates.length);
			VkPipelineDynamicStateCreateInfo.pDynamicStates(dynamic, call.allocateFrom(ValueLayout.JAVA_INT, this.dynamicStates));
			VkGraphicsPipelineCreateInfo.pDynamicState(info, dynamic);
			VkGraphicsPipelineCreateInfo.layout(info, program.layout().handle());
			VkGraphicsPipelineCreateInfo.basePipelineIndex(info, -1);

			// dynamic rendering: the formats of the pass instead of a render pass; no stencil attachment (VkFrame binds none)
			final MemorySegment rendering = VkPipelineRenderingCreateInfo.allocate(call);
			final List<TextureFormat> colors = key.pass().colors();
			if (!colors.isEmpty()) {
				final MemorySegment formats = call.allocate(ValueLayout.JAVA_INT, colors.size());
				for (int i = 0; i < colors.size(); i++) {
					formats.setAtIndex(ValueLayout.JAVA_INT, i, this.owner.vkFormat(colors.get(i)));
				}
				VkPipelineRenderingCreateInfo.colorAttachmentCount(rendering, colors.size());
				VkPipelineRenderingCreateInfo.pColorAttachmentFormats(rendering, formats);
			}
			VkPipelineRenderingCreateInfo.depthAttachmentFormat(rendering, key.pass().depth() == null ? Vk.VK_FORMAT_UNDEFINED : this.owner.vkFormat(key.pass().depth()));
			final MemorySegment feedback = VkPipelineCreationFeedback.allocate(call);
			final MemorySegment feedbackInfo = VkPipelineCreationFeedbackCreateInfo.allocate(call);
			VkPipelineCreationFeedbackCreateInfo.pPipelineCreationFeedback(feedbackInfo, feedback);
			Vk.chain(info, rendering, feedbackInfo);

			final MemorySegment out = call.allocate(ValueLayout.JAVA_LONG);
			VkErrors.check(vk.vkCreateGraphicsPipelines(this.device.handle(), cacheHandle, 1, info, MemorySegment.NULL, out), name,
					"vkCreateGraphicsPipelines");
			return new VkPipelineJob.Made(out.get(ValueLayout.JAVA_LONG, 0), VkPipelineCreationFeedback.flags(feedback),
					VkPipelineCreationFeedback.duration(feedback));
		}
	}

	/** What the render thread does with a VkPipeline just made: its name, the counts, the cache to write. */
	private long adopt(final VkPipelineJob.Made made, final String name, final String how) {
		final long handle = made.handle();
		final int feedbackFlags = made.feedbackFlags();
		try {
			this.device.instance().raiseIfFatal("vkCreateGraphicsPipelines");
			this.device.name(Vk.VK_OBJECT_TYPE_PIPELINE, handle, name);
		} catch (final RuntimeException | Error e) {
			this.device.functions().vkDestroyPipeline(this.device.handle(), handle, MemorySegment.NULL);
			throw e;
		}
		this.compiled++;
		final boolean valid = (feedbackFlags & Vk.VK_PIPELINE_CREATION_FEEDBACK_VALID_BIT) != 0;
		final boolean hit = valid && (feedbackFlags & Vk.VK_PIPELINE_CREATION_FEEDBACK_APPLICATION_PIPELINE_CACHE_HIT_BIT) != 0;
		if (valid) {
			this.feedbacks++;
		}
		if (hit) {
			this.cacheHits++;
		}
		LOGGER.debug("Vulkan pipeline {}: {}{}{}", name, valid ? String.format("%.2f ms", made.duration() / 1e6) : "made", hit ? ", from the pipeline cache" : "",
				how);
		// only counted: the file is written at the end of a frame, never inside a pass
		this.cache.created();
		return handle;
	}

	/** The vertex input of a layout: its bindings (stride, rate) and attributes (location, binding, format, offset). */
	private static MemorySegment vertexInput(final Arena call, final VertexLayout layout) {
		final MemorySegment input = VkPipelineVertexInputStateCreateInfo.allocate(call);
		final List<VertexBinding> bindings = layout.bindings();
		if (!bindings.isEmpty()) {
			final MemorySegment descriptions = VkVertexInputBindingDescription.allocateArray(call, bindings.size());
			for (int i = 0; i < bindings.size(); i++) {
				final VertexBinding binding = bindings.get(i);
				final MemorySegment one = VkVertexInputBindingDescription.at(descriptions, i);
				VkVertexInputBindingDescription.binding(one, binding.binding());
				VkVertexInputBindingDescription.stride(one, binding.stride());
				VkVertexInputBindingDescription.inputRate(one, binding.perInstance() ? Vk.VK_VERTEX_INPUT_RATE_INSTANCE : Vk.VK_VERTEX_INPUT_RATE_VERTEX);
			}
			VkPipelineVertexInputStateCreateInfo.vertexBindingDescriptionCount(input, bindings.size());
			VkPipelineVertexInputStateCreateInfo.pVertexBindingDescriptions(input, descriptions);
		}
		final List<VertexAttribute> attributes = layout.attributes();
		if (!attributes.isEmpty()) {
			final MemorySegment descriptions = VkVertexInputAttributeDescription.allocateArray(call, attributes.size());
			for (int i = 0; i < attributes.size(); i++) {
				final VertexAttribute attribute = attributes.get(i);
				final MemorySegment one = VkVertexInputAttributeDescription.at(descriptions, i);
				VkVertexInputAttributeDescription.location(one, attribute.location());
				VkVertexInputAttributeDescription.binding(one, attribute.binding());
				VkVertexInputAttributeDescription.format(one, VkStates.vertexFormat(attribute.format()));
				VkVertexInputAttributeDescription.offset(one, attribute.offset());
			}
			VkPipelineVertexInputStateCreateInfo.vertexAttributeDescriptionCount(input, attributes.size());
			VkPipelineVertexInputStateCreateInfo.pVertexAttributeDescriptions(input, descriptions);
		}
		return input;
	}

	/** The same blending on every colour attachment (no independentBlend); the constant colour is dynamic. */
	private static MemorySegment colorBlend(final Arena call, final BlendState blend, final int attachments) {
		final MemorySegment state = VkPipelineColorBlendStateCreateInfo.allocate(call);
		if (attachments > 0) {
			final MemorySegment each = VkPipelineColorBlendAttachmentState.allocateArray(call, attachments);
			for (int i = 0; i < attachments; i++) {
				final MemorySegment one = VkPipelineColorBlendAttachmentState.at(each, i);
				VkPipelineColorBlendAttachmentState.blendEnable(one, blend.enabled() ? Vk.VK_TRUE : Vk.VK_FALSE);
				VkPipelineColorBlendAttachmentState.srcColorBlendFactor(one, VkStates.blendFactor(blend.srcColor()));
				VkPipelineColorBlendAttachmentState.dstColorBlendFactor(one, VkStates.blendFactor(blend.dstColor()));
				VkPipelineColorBlendAttachmentState.colorBlendOp(one, VkStates.blendOp(blend.colorOp()));
				VkPipelineColorBlendAttachmentState.srcAlphaBlendFactor(one, VkStates.blendFactor(blend.srcAlpha()));
				VkPipelineColorBlendAttachmentState.dstAlphaBlendFactor(one, VkStates.blendFactor(blend.dstAlpha()));
				VkPipelineColorBlendAttachmentState.alphaBlendOp(one, VkStates.blendOp(blend.alphaOp()));
				VkPipelineColorBlendAttachmentState.colorWriteMask(one, VkStates.colorMask(blend.writeMask()));
			}
			VkPipelineColorBlendStateCreateInfo.attachmentCount(state, attachments);
			VkPipelineColorBlendStateCreateInfo.pAttachments(state, each);
		}
		return state;
	}

	/**
	 * Take out of the cache what goes with an object given to destroyLater: the pipeline itself, or the pipelines of a program
	 * (they go with it, marked destroyed here). Any thread, under the lock of the device's life cycle.
	 * @param object the object destroyed
	 * @return the pipelines that go with a program, to destroy with it; none for another object
	 */
	List<VulkanPipeline> forget(final VulkanObject object) {
		final List<VulkanPipeline> gone = new ArrayList<>();
		if (object instanceof final VulkanPipeline pipeline) {
			this.pipelines.remove(pipeline.state(), pipeline);
		} else if (object instanceof VulkanProgram) {
			this.pipelines.values().removeIf(pipeline -> {
				if (pipeline.state().program() == object && pipeline.markDestroyed()) {
					gone.add(pipeline);
					return true;
				}
				return false;
			});
		}
		return gone;
	}

	/**
	 * At the teardown, once the programs (and their VkPipelines) are destroyed: the cache written (by a close) and destroyed, the
	 * layouts destroyed. Render thread.
	 * @param save whether the cache file is written
	 */
	void close(final boolean save) {
		this.pipelines.clear();
		try {
			this.cache.close(save);
		} finally {
			this.layouts.close();
		}
	}

	/**
	 * The layouts of the device.
	 * @return them
	 */
	VkLayouts layouts() {
		return this.layouts;
	}

	/**
	 * The disk cache.
	 * @return it
	 */
	VkPipelineCache cache() {
		return this.cache;
	}

	/**
	 * Number of pipelines of the API cached.
	 * @return the count
	 */
	int pipelineCount() {
		return this.pipelines.size();
	}

	/** @return how many of them were asked for ahead of their first draw ({@link #prepare}) */
	int ahead() {
		return this.ahead;
	}

	/**
	 * Number of VkPipelines made since the device was made.
	 * @return the count
	 */
	int compiled() {
		return this.compiled;
	}

	/**
	 * Number of VkPipelines the driver says came from the pipeline cache (VkPipelineCreationFeedback).
	 * @return the count
	 */
	int cacheHits() {
		return this.cacheHits;
	}

	/**
	 * Number of VkPipelines whose creation feedback the driver filled (its VALID bit).
	 * @return the count
	 */
	int feedbacks() {
		return this.feedbacks;
	}
}
