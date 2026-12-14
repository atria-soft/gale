package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BindingLayout;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PassRules;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SetLayout;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.gl.ffi.Gl;

/**
 * A pass of the OpenGL device (RENDER_API.md sections 2.8, 3 and 4). Opening it binds its framebuffer (0 for the window,
 * an object of {@link GlFramebuffers} otherwise), sets the area as viewport and scissor box and runs the load operations
 * ({@code CLEAR}: glClearNamedFramebuffer with the scissor on the area and the masks forced; {@code DONT_CARE}:
 * invalidated). Each draw applies its state by difference with the cache: pipeline, depth range [0, 1], viewport,
 * scissor (the scissor test is always on for the API), blend constant, vertex buffers, sets, push constants. Closing it
 * resolves (glBlitNamedFramebuffer, NEAREST) and invalidates what is not stored. Render thread only.
 */
final class GlRenderPass implements RenderPassEncoder {
	private final GlFrame frame;
	private final GlDevice device;
	private final GlStateCache cache;
	private final GlWriter writer;
	private final PassRules rules;
	private final RenderPassDesc desc;
	private final int framebuffer;
	private final PixelRect area;
	private final float[] clearValue = new float[4];
	private PixelRect viewport;
	private PixelRect scissor;
	private float blendR;
	private float blendG;
	private float blendB;
	private float blendA;
	private boolean ended;

	GlRenderPass(final GlFrame frame, final GlDevice device, final PassRules rules) {
		this.frame = frame;
		this.device = device;
		this.cache = device.cache();
		this.writer = device.writer();
		this.rules = rules;
		this.desc = rules.desc();
		this.area = this.desc.area() != null ? this.desc.area() : new PixelRect(0, 0, rules.width(), rules.height());
		this.framebuffer = isWindow(this.desc) ? 0 : device.framebuffers().get(GlRenderPass.key(this.desc), this.desc.label());
		final GlWriter writer = this.writer;
		this.cache.bindDrawFramebuffer(this.framebuffer, writer);
		this.cache.bindReadFramebuffer(this.framebuffer, writer);
		this.viewport = this.area;
		this.scissor = this.area;
		this.cache.viewport(this.area.x(), this.area.y(), this.area.width(), this.area.height(), writer);
		this.cache.scissor(this.area.x(), this.area.y(), this.area.width(), this.area.height(), writer);
		load();
		// an interruptible pass is ended by the rules when a foreign pass or a copy is asked: it is closed as close() does
		rules.setCloser(this::close);
	}

	/** Whether the pass draws into the window, the one framebuffer the device does not own (its first attachment says it). */
	private static boolean isWindow(final RenderPassDesc desc) {
		return desc.colors().isEmpty() ? desc.depth().view().texture().isWindow() : desc.colors().get(0).view().texture().isWindow();
	}

	/**
	 * The framebuffer attachment of a view.
	 * @param view the view
	 * @return the attachment
	 */
	static FramebufferKey.Attachment attachment(final TextureView view) {
		final GlTexture texture = (GlTexture) view.texture();
		return new FramebufferKey.Attachment(texture.name(), texture.isRenderbuffer(), texture.desc().kind() != TextureKind.TEXTURE_2D,
				view.mipLevel(), view.layer(), texture.desc().format() == TextureFormat.DEPTH24_STENCIL8);
	}

	/**
	 * The framebuffer of a single view (a copy, a blit, a readback, a resolve target).
	 * @param view the view
	 * @return the key: the view as colour, or as depth for a depth format
	 */
	static FramebufferKey key(final TextureView view) {
		if (view.texture().desc().format().isDepth()) {
			return new FramebufferKey(List.of(), GlRenderPass.attachment(view));
		}
		return new FramebufferKey(List.of(GlRenderPass.attachment(view)), null);
	}

	private static FramebufferKey key(final RenderPassDesc desc) {
		final List<FramebufferKey.Attachment> colors = new ArrayList<>(desc.colors().size());
		for (final ColorAttachment color : desc.colors()) {
			colors.add(GlRenderPass.attachment(color.view()));
		}
		return new FramebufferKey(colors, desc.depth() == null ? null : GlRenderPass.attachment(desc.depth().view()));
	}

	private int colorPoint(final int index) {
		return this.framebuffer == 0 ? Gl.GL_COLOR : Gl.GL_COLOR_ATTACHMENT0 + index;
	}

	private int depthPoint() {
		final boolean stencil = this.desc.depth().view().texture().desc().format() == TextureFormat.DEPTH24_STENCIL8;
		if (this.framebuffer == 0) {
			return Gl.GL_DEPTH;
		}
		return stencil ? Gl.GL_DEPTH_STENCIL_ATTACHMENT : Gl.GL_DEPTH_ATTACHMENT;
	}

	private void load() {
		final List<Integer> discarded = new ArrayList<>();
		for (int i = 0; i < this.desc.colors().size(); i++) {
			final ColorAttachment color = this.desc.colors().get(i);
			if (color.load() == LoadOp.CLEAR) {
				clearColorAttachment(this.area, i, color.clearColor());
			} else if (color.load() == LoadOp.DONT_CARE) {
				discarded.add(colorPoint(i));
			}
		}
		final DepthAttachment depth = this.desc.depth();
		if (depth != null) {
			if (depth.load() == LoadOp.CLEAR) {
				clearDepthAttachment(this.area, depth.clearDepth());
			} else if (depth.load() == LoadOp.DONT_CARE) {
				discarded.add(depthPoint());
			}
		}
		invalidate(discarded);
	}

	private void invalidate(final List<Integer> points) {
		if (points.isEmpty()) {
			return;
		}
		final int[] attachments = new int[points.size()];
		for (int i = 0; i < attachments.length; i++) {
			attachments[i] = points.get(i);
		}
		final GlApi api = this.device.api();
		try (GlScratch.Mark mark = api.scratch.mark()) {
			final MemorySegment list = api.scratch.allocate(4L * attachments.length, 4L);
			MemorySegment.copy(attachments, 0, list, ValueLayout.JAVA_INT, 0L, attachments.length);
			api.gl.glInvalidateNamedFramebufferSubData(this.framebuffer, attachments.length, list, this.area.x(), this.area.y(), this.area.width(),
					this.area.height());
		}
	}

	/**
	 * A clear writes what the rectangle covers, whatever the pipeline: scissor on the rectangle, every channel. The scissor
	 * test and the colour mask are set back to their value right after the clear (the box is the pass's).
	 */
	private void clearColorAttachment(final PixelRect rect, final int index, final Color color) {
		final GlWriter writer = this.writer;
		final boolean scissorTest = this.cache.isFlagApplied(GlFlag.flag_scissorTest);
		final int colorMask = this.cache.colorMaskBits();
		this.cache.flag(GlFlag.flag_scissorTest, true, writer);
		this.cache.scissor(rect.x(), rect.y(), rect.width(), rect.height(), writer);
		this.cache.colorMask(15, writer);
		this.clearValue[0] = color.r();
		this.clearValue[1] = color.g();
		this.clearValue[2] = color.b();
		this.clearValue[3] = color.a();
		clearFramebuffer(Gl.GL_COLOR, this.framebuffer == 0 ? 0 : index);
		this.cache.flag(GlFlag.flag_scissorTest, scissorTest, writer);
		// nothing set the mask: OpenGL has every channel, which the clear just wrote too
		this.cache.colorMask(colorMask < 0 ? 15 : colorMask, writer);
	}

	/** glClearNamedFramebufferfv with the values of the pass (4 floats for a colour, the first for a depth). */
	private void clearFramebuffer(final int buffer, final int drawBuffer) {
		final GlApi api = this.device.api();
		try (GlScratch.Mark mark = api.scratch.mark()) {
			final MemorySegment value = api.scratch.allocate(16L, 4L);
			MemorySegment.copy(this.clearValue, 0, value, ValueLayout.JAVA_FLOAT, 0L, this.clearValue.length);
			api.gl.glClearNamedFramebufferfv(this.framebuffer, buffer, drawBuffer, value);
		}
	}

	private void clearDepthAttachment(final PixelRect rect, final float depth) {
		final GlWriter writer = this.writer;
		final boolean scissorTest = this.cache.isFlagApplied(GlFlag.flag_scissorTest);
		final boolean depthMask = this.cache.tracker().isDepthMask();
		this.cache.flag(GlFlag.flag_scissorTest, true, writer);
		this.cache.scissor(rect.x(), rect.y(), rect.width(), rect.height(), writer);
		// GL skips a depth clear when the depth mask is off
		this.cache.depthMask(true, writer);
		// depth only, also on a depth-stencil attachment: a combined clear would clear the stencil too, under a write mask
		// the pass does not own (the API has no stencil clear)
		this.clearValue[0] = depth;
		clearFramebuffer(Gl.GL_DEPTH, 0);
		this.cache.flag(GlFlag.flag_scissorTest, scissorTest, writer);
		this.cache.depthMask(depthMask, writer);
	}

	@Override
	public void setPipeline(final Pipeline pipeline) {
		this.device.owned(pipeline, "setPipeline");
		this.rules.setPipeline(pipeline);
	}

	@Override
	public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
		this.device.owned(buffer, "setVertexBuffer");
		this.rules.setVertexBuffer(binding, buffer, offset);
	}

	@Override
	public void setVertexBuffer(final int binding, final TransientSlice slice) {
		this.rules.setVertexBuffer(binding, slice);
	}

	@Override
	public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
		this.device.owned(buffer, "setIndexBuffer");
		this.rules.setIndexBuffer(buffer, offset, type);
	}

	@Override
	public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
		this.rules.setIndexBuffer(slice, type);
	}

	@Override
	public void bindSet(final int set, final ResourceSet resources) {
		this.device.owned(resources, "bindSet");
		this.rules.bindSet(set, resources);
	}

	@Override
	public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
		this.device.owned(resources, "bindSet");
		this.rules.bindSet(set, resources, ringBlock);
	}

	@Override
	public void setDrawUniforms(final UniformData block) {
		this.rules.setDrawUniforms(block);
	}

	@Override
	public void pushConstants(final UniformData values) {
		this.rules.pushConstants(values);
	}

	@Override
	public void setViewport(final PixelRect rect) {
		this.rules.setViewport(rect);
		this.viewport = rect;
		this.cache.viewport(rect.x(), rect.y(), rect.width(), rect.height(), this.writer);
	}

	@Override
	public void setScissor(final PixelRect rect) {
		this.rules.setScissor(rect);
		this.scissor = rect;
		restoreScissor();
	}

	@Override
	public void setBlendConstant(final float r, final float g, final float b, final float a) {
		this.rules.setBlendConstant();
		this.blendR = r;
		this.blendG = g;
		this.blendB = b;
		this.blendA = a;
		this.cache.blendColor(r, g, b, a, this.writer);
	}

	@Override
	public void clearColor(final PixelRect rect, final int attachment, final Color color) {
		this.rules.clearColor(rect, attachment, color);
		clearColorAttachment(rect, attachment, color);
		restoreScissor();
	}

	@Override
	public void clearDepth(final PixelRect rect, final float depth) {
		this.rules.clearDepth(rect, depth);
		clearDepthAttachment(rect, depth);
		restoreScissor();
	}

	/** The scissor box of the pass again, after a clear of a rectangle. */
	private void restoreScissor() {
		this.cache.scissor(this.scissor.x(), this.scissor.y(), this.scissor.width(), this.scissor.height(), this.writer);
	}

	@Override
	public void draw(final int vertexCount, final int firstVertex) {
		this.rules.draw(vertexCount, firstVertex);
		final GlPipeline pipeline = applyDraw(false);
		this.device.api().gl.glDrawArrays(pipeline.glState().primitive(), firstVertex, vertexCount);
	}

	@Override
	public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
		this.rules.drawIndexed(indexCount, firstIndex, baseVertex);
		final GlPipeline pipeline = applyDraw(true);
		final IndexType type = this.rules.indexType();
		final long offset = this.rules.indexOffset() + (long) firstIndex * type.size();
		if (baseVertex == 0) {
			this.device.api().gl.glDrawElements(pipeline.glState().primitive(), indexCount, GlFormats.indexType(type), MemorySegment.ofAddress(offset));
		} else {
			this.device.api().gl.glDrawElementsBaseVertex(pipeline.glState().primitive(), indexCount, GlFormats.indexType(type), MemorySegment.ofAddress(offset), baseVertex);
		}
	}

	/** Write, by difference with the cache, everything a draw needs. */
	private GlPipeline applyDraw(final boolean indexed) {
		final GlWriter writer = this.writer;
		final GlPipeline pipeline = (GlPipeline) this.rules.pipeline();
		this.cache.apply(pipeline.glState(), writer);
		this.cache.clipControl(true, writer);
		this.cache.viewport(this.viewport.x(), this.viewport.y(), this.viewport.width(), this.viewport.height(), writer);
		this.cache.flag(GlFlag.flag_scissorTest, true, writer);
		this.cache.scissor(this.scissor.x(), this.scissor.y(), this.scissor.width(), this.scissor.height(), writer);
		this.cache.blendColor(this.blendR, this.blendG, this.blendB, this.blendA, writer);
		final GlVertexInput input = pipeline.vertexInput();
		for (final VertexBinding binding : input.layout().bindings()) {
			final GlBuffer buffer = (GlBuffer) this.rules.vertexBuffer(binding.binding());
			input.bindVertexBuffer(binding.binding(), buffer.name(), this.rules.vertexOffset(binding.binding()));
		}
		if (indexed) {
			input.bindIndexBuffer(((GlBuffer) this.rules.indexBuffer()).name());
		}
		this.cache.bindVertexArray(input.name(), writer);
		final GlProgram program = (GlProgram) pipeline.state().program();
		for (final SetLayout layout : program.reflection().sets()) {
			bindSet(program, layout, writer);
		}
		final UniformData push = this.rules.takePendingPushConstants();
		if (push != null) {
			program.writePushConstants(push);
		}
		return pipeline;
	}

	private void bindSet(final GlProgram program, final SetLayout layout, final GlWriter writer) {
		final int set = layout.set();
		final ResourceSet resources = this.rules.boundSet(set);
		for (final BindingLayout binding : layout.bindings()) {
			switch (binding.kind()) {
				case RING_BLOCK -> {
					final UniformData data = this.rules.ringBlock(set);
					if (program.dialect() == ShaderDialect.LEGACY && set == 2) {
						// the Draw block of a legacy program is its loose uniforms
						program.writeDrawUniforms(data);
					} else {
						final TransientSlice slice = this.frame.ringSlice(data);
						this.cache.bindUniformRange(binding.glSlot(), ((GlBuffer) slice.buffer()).name(), slice.offset(), slice.size(), writer);
					}
				}
				case BUFFER_BLOCK -> {
					final ResourceBinding.Block block = (ResourceBinding.Block) GlRenderPass.find(resources, binding.binding());
					this.cache.bindUniformRange(binding.glSlot(), ((GlBuffer) block.buffer()).name(), block.offset(), binding.block().size(),
							writer);
				}
				case TEXTURE -> {
					final ResourceBinding.Textures textures = (ResourceBinding.Textures) GlRenderPass.find(resources, binding.binding());
					final int sampler = ((GlSampler) textures.sampler()).name();
					for (int i = 0; i < textures.textures().size(); i++) {
						final GlTexture texture = (GlTexture) textures.textures().get(i);
						final int unit = binding.glSlot() + i;
						this.cache.bindTexture(unit, texture.target(), texture.name(), writer);
						this.cache.bindSampler(unit, sampler, writer);
					}
				}
			}
		}
	}

	private static ResourceBinding find(final ResourceSet resources, final int binding) {
		for (final ResourceBinding candidate : resources.bindings()) {
			if (candidate.binding() == binding) {
				return candidate;
			}
		}
		throw new IllegalStateException("set " + resources.layout().set() + " has no binding " + binding);
	}

	@Override
	public void close() {
		if (!this.rules.end()) {
			return;
		}
		try {
			resolveAndStore();
		} finally {
			handBack();
		}
	}

	/**
	 * Resolve and invalidate what is not stored. A blit is clipped by the scissor test: the resolves turn it off and set it
	 * back to its value right after, as the clears do.
	 */
	private void resolveAndStore() {
		final GlWriter writer = this.writer;
		final List<Integer> discarded = new ArrayList<>();
		final boolean scissorTest = this.cache.isFlagApplied(GlFlag.flag_scissorTest);
		for (int i = 0; i < this.desc.colors().size(); i++) {
			final ColorAttachment color = this.desc.colors().get(i);
			if (color.resolveTo() != null) {
				this.cache.flag(GlFlag.flag_scissorTest, false, writer);
				final int target = this.device.framebuffers().get(GlRenderPass.key(color.resolveTo()), this.desc.label() + " resolve");
				this.device.api().gl.glNamedFramebufferReadBuffer(this.framebuffer, Gl.GL_COLOR_ATTACHMENT0 + i);
				blit(target, Gl.GL_COLOR_BUFFER_BIT);
				if (i != 0) {
					this.device.api().gl.glNamedFramebufferReadBuffer(this.framebuffer, Gl.GL_COLOR_ATTACHMENT0);
				}
			}
			if (color.store() == StoreOp.DONT_CARE) {
				discarded.add(colorPoint(i));
			}
		}
		final DepthAttachment depth = this.desc.depth();
		if (depth != null) {
			if (depth.resolveTo() != null) {
				this.cache.flag(GlFlag.flag_scissorTest, false, writer);
				final int target = this.device.framebuffers().get(GlRenderPass.key(depth.resolveTo()), this.desc.label() + " depth resolve");
				// DepthResolve.ANY: a blit of the depth gives one value between the min and the max of the samples
				blit(target, Gl.GL_DEPTH_BUFFER_BIT);
			}
			if (depth.store() == StoreOp.DONT_CARE) {
				discarded.add(depthPoint());
			}
		}
		this.cache.flag(GlFlag.flag_scissorTest, scissorTest, writer);
		invalidate(discarded);
	}

	private void blit(final int target, final int mask) {
		final int x1 = this.area.x() + this.area.width();
		final int y1 = this.area.y() + this.area.height();
		this.device.api().gl.glBlitNamedFramebuffer(this.framebuffer, target, this.area.x(), this.area.y(), x1, y1, this.area.x(), this.area.y(), x1, y1, mask,
				Gl.GL_NEAREST);
	}

	/** The pass is over (or abandoned by a frame closed with it open): the frame is told. */
	void handBack() {
		if (this.ended) {
			return;
		}
		this.ended = true;
		this.frame.passClosed(this);
	}
}
