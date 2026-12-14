package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.PassRules;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkClearAttachment;
import org.atriasoft.gale.render.vk.ffi.VkClearColorValue;
import org.atriasoft.gale.render.vk.ffi.VkClearDepthStencilValue;
import org.atriasoft.gale.render.vk.ffi.VkClearRect;
import org.atriasoft.gale.render.vk.ffi.VkClearValue;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent2D;
import org.atriasoft.gale.render.vk.ffi.VkOffset2D;
import org.atriasoft.gale.render.vk.ffi.VkRect2D;
import org.atriasoft.gale.render.vk.ffi.VkViewport;

/**
 * A pass of a Vulkan frame (RENDER_VULKAN.md section 6, lot R6.5): the common {@link PassRules} check each call, then what a
 * draw needs is recorded by difference with what the command buffer has in this pass. The pipeline is specialised for the
 * disposition of the pass at its first draw in it; every dynamic state is set before the first draw, then the ones that change
 * (the front face inverted off screen); the viewport (flipped in the window), the scissor and the cleared rectangles (in the
 * rows of memory, inside the area of the pass); the vertex and index buffers that change; the descriptor sets from the first
 * one that changed or that the new pipeline layout disturbed (a set layout of another handle for that set or a lower one), with
 * the dynamic offset of the ring block of each (copied to the frame ring once per version, {@code RingBlockCache}); the push
 * constants once per change. The small arrays a command takes are in a native memory of the device, written in place. Render
 * thread only.
 */
final class VkPass implements RenderPassEncoder {
	/** The native memory of the small arrays of the draws, one per device (render thread). */
	static final class Scratch {
		private final MemorySegment viewport;
		private final MemorySegment rect;
		private final MemorySegment blend;
		private final MemorySegment sets;
		private final MemorySegment offsets;
		private final MemorySegment buffers;
		private final MemorySegment bufferOffsets;
		private final MemorySegment push;
		private final MemorySegment clearAttachment;
		private final MemorySegment clearRect;

		Scratch() {
			final Arena arena = Arena.ofAuto();
			this.viewport = VkViewport.allocate(arena);
			this.rect = VkRect2D.allocate(arena);
			this.blend = arena.allocate(ValueLayout.JAVA_FLOAT, 4);
			this.sets = arena.allocate(ValueLayout.JAVA_LONG, SetLayout.SET_COUNT);
			this.offsets = arena.allocate(ValueLayout.JAVA_INT, SetLayout.SET_COUNT);
			this.buffers = arena.allocate(ValueLayout.JAVA_LONG, PassRules.VERTEX_BINDINGS);
			this.bufferOffsets = arena.allocate(ValueLayout.JAVA_LONG, PassRules.VERTEX_BINDINGS);
			this.push = arena.allocate(VkCapabilities.PUSH_CONSTANT_BYTES, 16);
			this.clearAttachment = VkClearAttachment.allocate(arena);
			this.clearRect = VkClearRect.allocate(arena);
		}
	}

	/** No VkDescriptorSet: the program does not use the set, or nothing is bound there. */
	private static final long NO_SET = 0L;

	private final VkFrame frame;
	private final VkRenderDevice device;
	private final PassRules rules;
	private final MemorySegment commands;
	private final VkDeviceFunctions vk;
	private final Scratch scratch;
	private final List<BarrierPlanner.Use<VulkanTexture>> attached;
	private final boolean window;
	private final int targetHeight;
	private final PixelRect area;
	private final PassLayout layout;
	private final boolean wideLines;
	private final boolean biasClamp;
	/** The pipeline of the last draw and its VkPipeline in this pass: the draws of a run share them. */
	private VulkanPipeline lastPipeline;
	private long lastHandle;
	private boolean ended;
	// what the pass asked
	private PixelRect viewport;
	private PixelRect scissor;
	private float blendR;
	private float blendG;
	private float blendB;
	private float blendA;
	private boolean viewportDirty = true;
	private boolean scissorDirty = true;
	private boolean blendDirty = true;
	// what the command buffer has in this pass
	private long boundPipeline;
	private VkDynamicState dynamic;
	private final long[] vertexHandles = new long[PassRules.VERTEX_BINDINGS];
	private final long[] vertexOffsets = new long[PassRules.VERTEX_BINDINGS];
	private long indexHandle;
	private long indexOffset;
	private int indexType;
	private final long[] setHandles = new long[SetLayout.SET_COUNT];
	private final int[] setOffsets = new int[SetLayout.SET_COUNT];
	private final VkLayouts.ProgramLayout[] setBoundWith = new VkLayouts.ProgramLayout[SetLayout.SET_COUNT];
	// the set of the device of the last Draw block given alone (setDrawUniforms), and what it was made for: the VkDescriptorSetLayout
	// and the layout of set 2 of the program, the ring buffer
	private long drawSetVkLayout;
	private SetLayout drawSetLayout;
	private VulkanBuffer drawSetRing;
	private long drawSetHandle;
	// what the next draw binds (filled by bindSets)
	private final long[] wantedHandles = new long[SetLayout.SET_COUNT];
	private final int[] wantedOffsets = new int[SetLayout.SET_COUNT];

	/**
	 * A pass whose start is recorded already.
	 * @param frame the frame
	 * @param rules the rules of the pass
	 * @param attached the subresources it uses, for its end
	 * @param window whether it draws into the window
	 */
	VkPass(final VkFrame frame, final PassRules rules, final List<BarrierPlanner.Use<VulkanTexture>> attached, final boolean window) {
		this.frame = frame;
		this.device = frame.device();
		this.rules = rules;
		this.commands = frame.commands();
		this.vk = this.device.raw().functions();
		this.scratch = this.device.drawScratch();
		this.attached = attached;
		this.window = window;
		this.targetHeight = rules.height();
		this.area = rules.desc().area() != null ? rules.desc().area() : new PixelRect(0, 0, rules.width(), rules.height());
		this.layout = PassLayout.of(rules.desc());
		this.wideLines = this.device.capabilities().wideLines();
		this.biasClamp = this.device.capabilities().depthBiasClamp();
		this.viewport = this.area;
		this.scissor = this.area;
		// an interruptible pass is ended by the rules when a foreign pass or a copy is asked: the end is recorded as close() does
		rules.setCloser(this::close);
	}

	/** Record the end once (vkCmdEndRendering and the barriers back to rest). */
	void recordEnd() {
		if (!this.ended) {
			this.ended = true;
			// closed or abandoned during the frame: nothing more is recorded (the frame is not submitted)
			if (this.device.isLive()) {
				this.frame.recordEnd(this.attached);
			}
		}
	}

	/** The device was closed during the frame: nothing more is recorded. */
	void discard() {
		this.ended = true;
	}

	@Override
	public void setPipeline(final Pipeline pipeline) {
		this.device.requireFrameLive("setPipeline");
		this.device.owned(pipeline, "setPipeline");
		this.rules.setPipeline(pipeline);
	}

	@Override
	public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
		this.device.requireFrameLive("setVertexBuffer");
		this.device.owned(buffer, "setVertexBuffer");
		this.rules.setVertexBuffer(binding, buffer, offset);
	}

	@Override
	public void setVertexBuffer(final int binding, final TransientSlice slice) {
		this.device.requireFrameLive("setVertexBuffer");
		this.rules.setVertexBuffer(binding, slice);
	}

	@Override
	public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
		this.device.requireFrameLive("setIndexBuffer");
		this.device.owned(buffer, "setIndexBuffer");
		this.rules.setIndexBuffer(buffer, offset, type);
	}

	@Override
	public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
		this.device.requireFrameLive("setIndexBuffer");
		this.rules.setIndexBuffer(slice, type);
	}

	@Override
	public void bindSet(final int set, final ResourceSet resources) {
		this.device.requireFrameLive("bindSet");
		this.device.owned(resources, "bindSet");
		this.rules.bindSet(set, resources);
	}

	@Override
	public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
		this.device.requireFrameLive("bindSet");
		this.device.owned(resources, "bindSet");
		this.rules.bindSet(set, resources, ringBlock);
	}

	@Override
	public void setDrawUniforms(final UniformData block) {
		this.device.requireFrameLive("setDrawUniforms");
		this.rules.setDrawUniforms(block);
	}

	@Override
	public void pushConstants(final UniformData values) {
		this.device.requireFrameLive("pushConstants");
		this.rules.pushConstants(values);
	}

	@Override
	public void setViewport(final PixelRect rect) {
		this.device.requireFrameLive("setViewport");
		this.rules.setViewport(rect);
		this.viewport = rect;
		this.viewportDirty = true;
	}

	@Override
	public void setScissor(final PixelRect rect) {
		this.device.requireFrameLive("setScissor");
		this.rules.setScissor(rect);
		this.scissor = rect;
		this.scissorDirty = true;
	}

	@Override
	public void setBlendConstant(final float r, final float g, final float b, final float a) {
		this.device.requireFrameLive("setBlendConstant");
		this.rules.setBlendConstant();
		this.blendR = r;
		this.blendG = g;
		this.blendB = b;
		this.blendA = a;
		this.blendDirty = true;
	}

	/**
	 * A clear writes what the rectangle covers inside the area of the pass, whatever the pipeline (vkCmdClearAttachments ignores
	 * the masks and the scissor).
	 */
	@Override
	public void clearColor(final PixelRect rect, final int attachment, final Color color) {
		this.device.requireFrameLive("clearColor");
		this.rules.clearColor(rect, attachment, color);
		final MemorySegment one = this.scratch.clearAttachment;
		VkClearAttachment.aspectMask(one, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
		VkClearAttachment.colorAttachment(one, attachment);
		final MemorySegment value = VkClearValue.color(VkClearAttachment.clearValue(one));
		VkClearColorValue.float32(value, 0, color.r());
		VkClearColorValue.float32(value, 1, color.g());
		VkClearColorValue.float32(value, 2, color.b());
		VkClearColorValue.float32(value, 3, color.a());
		this.clear(rect);
	}

	/** Depth only: the API has no stencil clear. */
	@Override
	public void clearDepth(final PixelRect rect, final float depth) {
		this.device.requireFrameLive("clearDepth");
		this.rules.clearDepth(rect, depth);
		final MemorySegment one = this.scratch.clearAttachment;
		VkClearAttachment.aspectMask(one, Vk.VK_IMAGE_ASPECT_DEPTH_BIT);
		VkClearAttachment.colorAttachment(one, 0);
		final MemorySegment value = VkClearValue.depthStencil(VkClearAttachment.clearValue(one));
		VkClearDepthStencilValue.depth(value, depth);
		VkClearDepthStencilValue.stencil(value, 0);
		this.clear(rect);
	}

	private void clear(final PixelRect rect) {
		final VkRects.Rect kept = VkRects.inArea(rect, this.area, this.targetHeight, this.window);
		if (kept.isEmpty()) {
			return;
		}
		final MemorySegment clearRect = this.scratch.clearRect;
		VkPass.rect(VkClearRect.rect(clearRect), kept);
		VkClearRect.baseArrayLayer(clearRect, 0);
		VkClearRect.layerCount(clearRect, 1);
		this.vk.vkCmdClearAttachments(this.commands, 1, this.scratch.clearAttachment, 1, clearRect);
	}

	private static void rect(final MemorySegment rect, final VkRects.Rect value) {
		VkOffset2D.x(VkRect2D.offset(rect), value.x());
		VkOffset2D.y(VkRect2D.offset(rect), value.y());
		VkExtent2D.width(VkRect2D.extent(rect), value.width());
		VkExtent2D.height(VkRect2D.extent(rect), value.height());
	}

	@Override
	public void draw(final int vertexCount, final int firstVertex) {
		this.device.requireFrameLive("draw");
		this.rules.draw(vertexCount, firstVertex);
		this.applyDraw(false);
		this.vk.vkCmdDraw(this.commands, vertexCount, 1, firstVertex, 0);
	}

	@Override
	public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
		this.device.requireFrameLive("drawIndexed");
		this.rules.drawIndexed(indexCount, firstIndex, baseVertex);
		this.applyDraw(true);
		this.vk.vkCmdDrawIndexed(this.commands, indexCount, 1, firstIndex, baseVertex, 0);
	}

	/** Record, by difference with what this pass recorded, everything a draw needs. */
	private void applyDraw(final boolean indexed) {
		final VulkanPipeline pipeline = (VulkanPipeline) this.rules.pipeline();
		if (pipeline != this.lastPipeline) {
			this.lastHandle = this.device.pipelines().specialise(pipeline, this.layout);
			this.lastPipeline = pipeline;
		}
		final long handle = this.lastHandle;
		if (handle != this.boundPipeline) {
			this.vk.vkCmdBindPipeline(this.commands, Vk.VK_PIPELINE_BIND_POINT_GRAPHICS, handle);
			this.boundPipeline = handle;
		}
		this.applyDynamic(pipeline.dynamic());
		this.applyRectangles();
		this.applyVertices(pipeline);
		if (indexed) {
			this.applyIndices();
		}
		final VkLayouts.ProgramLayout programLayout = pipeline.program().layout();
		this.applySets(pipeline.program().reflection(), programLayout);
		final UniformData push = this.rules.takePendingPushConstants();
		if (push != null) {
			final int size = push.layout().size() + 3 & ~3;
			MemorySegment.copy(push.data(), 0, this.scratch.push, 0, push.layout().size());
			this.vk.vkCmdPushConstants(this.commands, programLayout.handle(), Vk.VK_SHADER_STAGE_ALL_GRAPHICS, 0, size, this.scratch.push);
		}
	}

	/** Every dynamic state before the first draw of the pass, then those that change. */
	private void applyDynamic(final VkDynamicState wanted) {
		final VkDynamicState had = this.dynamic;
		if (had == wanted) {
			return;
		}
		final boolean all = had == null;
		if (all || had.cullMode() != wanted.cullMode()) {
			this.vk.vkCmdSetCullMode(this.commands, wanted.cullMode());
		}
		if (all || had.frontFace() != wanted.frontFace()) {
			this.vk.vkCmdSetFrontFace(this.commands, wanted.frontFace(this.window));
		}
		if (all || had.depthTest() != wanted.depthTest()) {
			this.vk.vkCmdSetDepthTestEnable(this.commands, wanted.depthTest() ? 1 : 0);
		}
		if (all || had.depthWrite() != wanted.depthWrite()) {
			this.vk.vkCmdSetDepthWriteEnable(this.commands, wanted.depthWrite() ? 1 : 0);
		}
		if (all || had.depthCompareOp() != wanted.depthCompareOp()) {
			this.vk.vkCmdSetDepthCompareOp(this.commands, wanted.depthCompareOp());
		}
		if (all || had.depthBias() != wanted.depthBias()) {
			this.vk.vkCmdSetDepthBiasEnable(this.commands, wanted.depthBias() ? 1 : 0);
		}
		if (all || had.biasConstant() != wanted.biasConstant() || had.biasClamp() != wanted.biasClamp() || had.biasSlope() != wanted.biasSlope()) {
			this.vk.vkCmdSetDepthBias(this.commands, wanted.biasConstant(), this.biasClamp ? wanted.biasClamp() : 0.0f, wanted.biasSlope());
		}
		if (this.wideLines && (all || had.lineWidth() != wanted.lineWidth())) {
			this.vk.vkCmdSetLineWidth(this.commands, wanted.lineWidth());
		}
		this.dynamic = wanted;
	}

	/** The viewport, the scissor and the blend constants asked since the last draw. */
	private void applyRectangles() {
		if (this.viewportDirty) {
			final VkRects.Viewport value = VkRects.viewport(this.viewport, this.targetHeight, this.window);
			final MemorySegment one = this.scratch.viewport;
			VkViewport.x(one, value.x());
			VkViewport.y(one, value.y());
			VkViewport.width(one, value.width());
			VkViewport.height(one, value.height());
			VkViewport.minDepth(one, 0.0f);
			VkViewport.maxDepth(one, 1.0f);
			this.vk.vkCmdSetViewport(this.commands, 0, 1, one);
			this.viewportDirty = false;
		}
		if (this.scissorDirty) {
			// an empty scissor draws nothing, as in OpenGL
			VkPass.rect(this.scratch.rect, VkRects.inArea(this.scissor, this.area, this.targetHeight, this.window));
			this.vk.vkCmdSetScissor(this.commands, 0, 1, this.scratch.rect);
			this.scissorDirty = false;
		}
		if (this.blendDirty) {
			final MemorySegment blend = this.scratch.blend;
			blend.setAtIndex(ValueLayout.JAVA_FLOAT, 0, this.blendR);
			blend.setAtIndex(ValueLayout.JAVA_FLOAT, 1, this.blendG);
			blend.setAtIndex(ValueLayout.JAVA_FLOAT, 2, this.blendB);
			blend.setAtIndex(ValueLayout.JAVA_FLOAT, 3, this.blendA);
			this.vk.vkCmdSetBlendConstants(this.commands, blend);
			this.blendDirty = false;
		}
	}

	/** The vertex buffers of the slots of the layout that changed, a call per run of consecutive slots. */
	private void applyVertices(final VulkanPipeline pipeline) {
		int first = -1;
		int count = 0;
		for (final VertexBinding slot : pipeline.state().vertexLayout().bindings()) {
			final int binding = slot.binding();
			final long handle = ((VulkanBuffer) this.rules.vertexBuffer(binding)).handle();
			final long offset = this.rules.vertexOffset(binding);
			if (handle == this.vertexHandles[binding] && offset == this.vertexOffsets[binding]) {
				continue;
			}
			this.vertexHandles[binding] = handle;
			this.vertexOffsets[binding] = offset;
			if (count > 0 && binding != first + count) {
				this.bindVertices(first, count);
				count = 0;
			}
			if (count == 0) {
				first = binding;
			}
			this.scratch.buffers.setAtIndex(ValueLayout.JAVA_LONG, count, handle);
			this.scratch.bufferOffsets.setAtIndex(ValueLayout.JAVA_LONG, count, offset);
			count++;
		}
		if (count > 0) {
			this.bindVertices(first, count);
		}
	}

	private void bindVertices(final int first, final int count) {
		this.vk.vkCmdBindVertexBuffers(this.commands, first, count, this.scratch.buffers, this.scratch.bufferOffsets);
	}

	private void applyIndices() {
		final long handle = ((VulkanBuffer) this.rules.indexBuffer()).handle();
		final long offset = this.rules.indexOffset();
		final int type = this.rules.indexType() == IndexType.UINT16 ? Vk.VK_INDEX_TYPE_UINT16 : Vk.VK_INDEX_TYPE_UINT32;
		if (handle != this.indexHandle || offset != this.indexOffset || type != this.indexType) {
			this.vk.vkCmdBindIndexBuffer(this.commands, handle, offset, type);
			this.indexHandle = handle;
			this.indexOffset = offset;
			this.indexType = type;
		}
	}

	/**
	 * The descriptor sets of the program: what each set needs (the set, or its variant for the ring buffer its block was copied
	 * to, and the offset of that copy), then, from the lowest set that changed or that is no longer compatible (bound with a
	 * pipeline layout whose set layouts up to it differ), every set the program uses again, a call per run of consecutive sets.
	 */
	private void applySets(final ProgramReflection reflection, final VkLayouts.ProgramLayout programLayout) {
		for (int set = 0; set < SetLayout.SET_COUNT; set++) {
			final SetLayout setLayout = reflection.set(set);
			if (setLayout == null) {
				this.wantedHandles[set] = VkPass.NO_SET;
				continue;
			}
			this.want(set, setLayout, programLayout);
		}
		final int from = VkPass.firstToBind(this.wantedHandles, this.wantedOffsets, this.setHandles, this.setOffsets, this.setBoundWith, programLayout);
		if (from == SetLayout.SET_COUNT) {
			return;
		}
		// binding from set "from" disturbs the sets above it: they are bound again, or forgotten when unused
		int first = -1;
		int count = 0;
		int dynamicCount = 0;
		for (int set = from; set < SetLayout.SET_COUNT; set++) {
			final long handle = this.wantedHandles[set];
			if (handle == VkPass.NO_SET) {
				this.setHandles[set] = VkPass.NO_SET;
				this.setBoundWith[set] = null;
				if (count > 0) {
					this.bindSets(programLayout, first, count, dynamicCount);
					count = 0;
					dynamicCount = 0;
				}
				continue;
			}
			if (count == 0) {
				first = set;
			}
			this.scratch.sets.setAtIndex(ValueLayout.JAVA_LONG, count, handle);
			if (this.wantedOffsets[set] >= 0) {
				this.scratch.offsets.setAtIndex(ValueLayout.JAVA_INT, dynamicCount, this.wantedOffsets[set]);
				dynamicCount++;
			}
			count++;
			this.setHandles[set] = handle;
			this.setOffsets[set] = this.wantedOffsets[set];
			this.setBoundWith[set] = programLayout;
		}
		if (count > 0) {
			this.bindSets(programLayout, first, count, dynamicCount);
		}
		// binding with this pipeline layout also disturbs the lower sets, bound with a layout that differs from it for them
		VkPass.forgetDisturbed(this.setHandles, this.setBoundWith, programLayout);
	}

	/**
	 * Forget the sets that a binding made with {@code programLayout} disturbed: a set bound with another pipeline layout stays valid only
	 * while the set layouts up to its number are the same (the specification, "Pipeline Layout Compatibility"). The draw that bound
	 * them did not use them (a draw rebinds a set it uses that is not compatible), so they are met again by a later draw of the layout
	 * they were bound with, which must then bind them: a shape (no set 1) between two texts that share the set 1 of the atlas.
	 * @param handles the VkDescriptorSet bound at each set, {@link #NO_SET} once forgotten
	 * @param boundWith the pipeline layout each set was bound with
	 * @param programLayout the pipeline layout of the binding that was just made
	 */
	static void forgetDisturbed(final long[] handles, final VkLayouts.ProgramLayout[] boundWith, final VkLayouts.ProgramLayout programLayout) {
		for (int set = 0; set < handles.length; set++) {
			if (handles[set] != VkPass.NO_SET && !VkPass.compatible(boundWith[set], programLayout, set)) {
				handles[set] = VkPass.NO_SET;
				boundWith[set] = null;
			}
		}
	}

	/**
	 * The lowest set the next draw must bind again: one it uses whose handle or dynamic offset is not the bound one, or that is no
	 * longer compatible with the pipeline layout it was bound with. The sets above it are disturbed by binding it. Pure, no allocation.
	 * @param wantedHandles the VkDescriptorSet each set of the draw needs, {@link #NO_SET} for a set the program does not use
	 * @param wantedOffsets the dynamic offset each needs (-1 without a ring block)
	 * @param handles the VkDescriptorSet bound at each set
	 * @param offsets the dynamic offset bound at each set
	 * @param boundWith the pipeline layout each set was bound with, null for none
	 * @param programLayout the pipeline layout of the draw
	 * @return the set, {@link SetLayout#SET_COUNT} when everything the program uses is bound
	 */
	static int firstToBind(final long[] wantedHandles, final int[] wantedOffsets, final long[] handles, final int[] offsets,
			final VkLayouts.ProgramLayout[] boundWith, final VkLayouts.ProgramLayout programLayout) {
		for (int set = 0; set < SetLayout.SET_COUNT; set++) {
			if (wantedHandles[set] != VkPass.NO_SET && (wantedHandles[set] != handles[set] || wantedOffsets[set] != offsets[set]
					|| !VkPass.compatible(boundWith[set], programLayout, set))) {
				return set;
			}
		}
		return SetLayout.SET_COUNT;
	}

	private void bindSets(final VkLayouts.ProgramLayout programLayout, final int first, final int count, final int dynamicCount) {
		this.vk.vkCmdBindDescriptorSets(this.commands, Vk.VK_PIPELINE_BIND_POINT_GRAPHICS, programLayout.handle(), first, count, this.scratch.sets, dynamicCount,
				dynamicCount == 0 ? MemorySegment.NULL : this.scratch.offsets);
	}

	/** What set {@code set} of the draw binds: its VkDescriptorSet and the offset of its ring block in the frame ring (-1 without). */
	private void want(final int set, final SetLayout setLayout, final VkLayouts.ProgramLayout programLayout) {
		final ResourceSet bound = this.rules.boundSet(set);
		if (!setLayout.hasRingBlock()) {
			this.wantedHandles[set] = ((VulkanResourceSet) bound).handle(null);
			this.wantedOffsets[set] = -1;
			return;
		}
		final TransientSlice slice = this.frame.ringSlice(this.rules.ringBlock(set));
		final VulkanBuffer ring = (VulkanBuffer) slice.buffer();
		if (bound != null) {
			this.wantedHandles[set] = ((VulkanResourceSet) bound).handle(ring);
		} else {
			// the Draw block given alone (setDrawUniforms): a set of the device, the same for the draws of a set layout in a ring buffer; it
			// lives as long as the buffer, which the ring destroys two frames after leaving it, never during the pass
			final long vkLayout = programLayout.set(set);
			if (vkLayout != this.drawSetVkLayout || setLayout != this.drawSetLayout || ring != this.drawSetRing) {
				this.drawSetHandle = this.device.descriptors().drawSet(vkLayout, setLayout, ring);
				this.drawSetVkLayout = vkLayout;
				this.drawSetLayout = setLayout;
				this.drawSetRing = ring;
			}
			this.wantedHandles[set] = this.drawSetHandle;
		}
		this.wantedOffsets[set] = Math.toIntExact(slice.offset());
	}

	/**
	 * Whether a set bound with a pipeline layout is still usable by another (the specification, "Pipeline Layout
	 * Compatibility"): the same set layouts for that set and every lower one (the push constant range is the same in every
	 * layout).
	 */
	static boolean compatible(final VkLayouts.ProgramLayout boundWith, final VkLayouts.ProgramLayout now, final int set) {
		if (boundWith == null) {
			return false;
		}
		if (boundWith == now) {
			return true;
		}
		for (int i = 0; i <= set; i++) {
			if (boundWith.set(i) != now.set(i)) {
				return false;
			}
		}
		return true;
	}

	@Override
	public void close() {
		try {
			this.rules.end();
		} finally {
			// the rules refuse a close outside the frame; a second close records nothing
			this.frame.passClosed(this);
		}
	}
}
