package org.atriasoft.gale.render.gl;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.backend3d.GlState;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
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
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL45C;

/**
 * A pass of the OpenGL device (RENDER_API.md sections 2.8, 3 and 4). Opening it binds its framebuffer (0 for the window,
 * an object of {@link GlFramebuffers} otherwise), sets the area as viewport and scissor box and runs the load operations
 * ({@code CLEAR}: glClearNamedFramebuffer with the scissor on the area and the masks forced; {@code DONT_CARE}:
 * invalidated). Each draw applies its state by difference with the cache: pipeline, depth range [0, 1], viewport,
 * scissor (the scissor test is always on for the API), blend constant, vertex buffers, sets, push constants. Closing it
 * resolves (glBlitNamedFramebuffer, NEAREST), invalidates what is not stored, binds again the framebuffers, viewport,
 * scissor box and program the facade had, then gives the facade the rest of its state back. Render thread only.
 */
final class GlRenderPass implements RenderPassEncoder {
	private final GlFrame frame;
	private final GlDevice device;
	private final GlStateCache cache;
	private final PassRules rules;
	private final RenderPassDesc desc;
	private final int framebuffer;
	private final PixelRect area;
	private final float[] clearValue = new float[4];
	/* What the facade had bound: given back when the pass closes. */
	private final int savedDraw;
	private final int savedRead;
	private final org.atriasoft.gale.backend3d.PixelRect savedViewport;
	private final org.atriasoft.gale.backend3d.PixelRect savedScissor;
	private final int savedProgram;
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
		this.rules = rules;
		this.desc = rules.desc();
		this.area = this.desc.area() != null ? this.desc.area() : new PixelRect(0, 0, rules.width(), rules.height());
		final int foreign = foreignFramebuffer(this.desc);
		this.framebuffer = foreign >= 0 ? foreign : device.framebuffers().get(GlRenderPass.key(this.desc), this.desc.label());
		final GlState tracker = this.cache.tracker();
		GlRenderPass.learnBoxes(tracker);
		this.savedDraw = tracker.getDrawFramebuffer();
		this.savedRead = tracker.getReadFramebuffer();
		this.savedViewport = tracker.getViewport();
		this.savedScissor = tracker.getScissor();
		this.savedProgram = tracker.getProgram();
		this.cache.beginPass();
		final GlWriter writer = GlWriter.INSTANCE;
		// what the opening writes is the pass's own, given back when it closes: the facade is not handed anything back for it
		this.cache.beginOwnWrites();
		try {
			this.cache.bindDrawFramebuffer(this.framebuffer, writer);
			this.cache.bindReadFramebuffer(this.framebuffer, writer);
			this.viewport = this.area;
			this.scissor = this.area;
			this.cache.viewport(this.area.x(), this.area.y(), this.area.width(), this.area.height(), writer);
			this.cache.scissor(this.area.x(), this.area.y(), this.area.width(), this.area.height(), writer);
			load();
		} finally {
			this.cache.endOwnWrites();
		}
		// an interruptible pass is ended by the rules when a foreign pass or a copy is asked: it is closed as close() does
		rules.setCloser(this::close);
	}

	/**
	 * A tracker that never saw the viewport or the scissor box learns what OpenGL has (the size of the window it made the
	 * context for), once: the pass gives that back when it closes, not the area of a shadow map.
	 */
	private static void learnBoxes(final GlState tracker) {
		if (tracker.getViewport() == null) {
			final int[] box = new int[4];
			GL11C.glGetIntegerv(GL11C.GL_VIEWPORT, box);
			tracker.setViewport(box[0], box[1], box[2], box[3]);
		}
		if (tracker.getScissor() == null) {
			final int[] box = new int[4];
			GL11C.glGetIntegerv(GL11C.GL_SCISSOR_BOX, box);
			tracker.setScissor(box[0], box[1], box[2], box[3]);
		}
	}

	/** The framebuffer the device does not own a pass draws into (the window, GlInterop.currentTarget), -1 for none. */
	private static int foreignFramebuffer(final RenderPassDesc desc) {
		final GlTexture first = (GlTexture) (desc.colors().isEmpty() ? desc.depth().view().texture() : desc.colors().get(0).view().texture());
		final int framebuffer = first.framebuffer();
		if (framebuffer > 0) {
			for (final ColorAttachment color : desc.colors()) {
				GlRenderPass.sameFramebuffer(desc, color.view(), framebuffer);
			}
			if (desc.depth() != null) {
				GlRenderPass.sameFramebuffer(desc, desc.depth().view(), framebuffer);
			}
		}
		return framebuffer;
	}

	private static void sameFramebuffer(final RenderPassDesc desc, final TextureView view, final int framebuffer) {
		if (((GlTexture) view.texture()).framebuffer() != framebuffer) {
			throw new IllegalArgumentException(desc.label() + ": the views of a framebuffer the device does not own come from framebuffer "
					+ framebuffer + " only, not '" + view.texture().label() + "'");
		}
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
		return this.framebuffer == 0 ? GL11C.GL_COLOR : GL30C.GL_COLOR_ATTACHMENT0 + index;
	}

	private int depthPoint() {
		final boolean stencil = this.desc.depth().view().texture().desc().format() == TextureFormat.DEPTH24_STENCIL8;
		if (this.framebuffer == 0) {
			return GL11C.GL_DEPTH;
		}
		return stencil ? GL30C.GL_DEPTH_STENCIL_ATTACHMENT : GL30C.GL_DEPTH_ATTACHMENT;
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
		GL45C.glInvalidateNamedFramebufferSubData(this.framebuffer, attachments, this.area.x(), this.area.y(), this.area.width(),
				this.area.height());
	}

	/**
	 * A clear writes what the rectangle covers, whatever the pipeline: scissor on the rectangle, every channel. The scissor
	 * test and the colour mask are the facade's: they are set back to their value right after the clear (the box is the
	 * pass's).
	 */
	private void clearColorAttachment(final PixelRect rect, final int index, final Color color) {
		final GlWriter writer = GlWriter.INSTANCE;
		final boolean scissorTest = this.cache.isFlagApplied(Flag.flag_scissorTest);
		final int colorMask = this.cache.colorMaskBits();
		this.cache.beginOwnWrites();
		try {
			this.cache.flag(Flag.flag_scissorTest, true, writer);
			this.cache.scissor(rect.x(), rect.y(), rect.width(), rect.height(), writer);
			this.cache.colorMask(15, writer);
			this.clearValue[0] = color.r();
			this.clearValue[1] = color.g();
			this.clearValue[2] = color.b();
			this.clearValue[3] = color.a();
			GL45C.glClearNamedFramebufferfv(this.framebuffer, GL11C.GL_COLOR, this.framebuffer == 0 ? 0 : index, this.clearValue);
			this.cache.flag(Flag.flag_scissorTest, scissorTest, writer);
			// nothing set the mask: OpenGL has every channel, which the clear just wrote too
			this.cache.colorMask(colorMask < 0 ? 15 : colorMask, writer);
		} finally {
			this.cache.endOwnWrites();
		}
	}

	private void clearDepthAttachment(final PixelRect rect, final float depth) {
		final GlWriter writer = GlWriter.INSTANCE;
		final boolean scissorTest = this.cache.isFlagApplied(Flag.flag_scissorTest);
		final boolean depthMask = this.cache.tracker().isDepthMask();
		this.cache.beginOwnWrites();
		try {
			this.cache.flag(Flag.flag_scissorTest, true, writer);
			this.cache.scissor(rect.x(), rect.y(), rect.width(), rect.height(), writer);
			// GL skips a depth clear when the depth mask is off
			this.cache.depthMask(true, writer);
			// depth only, also on a depth-stencil attachment: a combined clear would clear the stencil too, under a write mask
			// the pass does not own (the API has no stencil clear)
			this.clearValue[0] = depth;
			GL45C.glClearNamedFramebufferfv(this.framebuffer, GL11C.GL_DEPTH, 0, this.clearValue);
			this.cache.flag(Flag.flag_scissorTest, scissorTest, writer);
			this.cache.depthMask(depthMask, writer);
		} finally {
			this.cache.endOwnWrites();
		}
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
		// set now: a facade draw inside the pass draws with it too; the pass's own, given back when it closes
		this.cache.beginOwnWrites();
		try {
			this.cache.viewport(rect.x(), rect.y(), rect.width(), rect.height(), GlWriter.INSTANCE);
		} finally {
			this.cache.endOwnWrites();
		}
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
		this.cache.blendColor(r, g, b, a, GlWriter.INSTANCE);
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
		this.cache.beginOwnWrites();
		try {
			this.cache.scissor(this.scissor.x(), this.scissor.y(), this.scissor.width(), this.scissor.height(), GlWriter.INSTANCE);
		} finally {
			this.cache.endOwnWrites();
		}
	}

	@Override
	public void draw(final int vertexCount, final int firstVertex) {
		this.rules.draw(vertexCount, firstVertex);
		final GlPipeline pipeline = applyDraw(false);
		GL11C.glDrawArrays(pipeline.glState().primitive(), firstVertex, vertexCount);
	}

	@Override
	public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
		this.rules.drawIndexed(indexCount, firstIndex, baseVertex);
		final GlPipeline pipeline = applyDraw(true);
		final IndexType type = this.rules.indexType();
		final long offset = this.rules.indexOffset() + (long) firstIndex * type.size();
		if (baseVertex == 0) {
			GL11C.glDrawElements(pipeline.glState().primitive(), indexCount, GlFormats.indexType(type), offset);
		} else {
			GL32C.glDrawElementsBaseVertex(pipeline.glState().primitive(), indexCount, GlFormats.indexType(type), offset, baseVertex);
		}
	}

	/** Write, by difference with the cache, everything a draw needs. */
	private GlPipeline applyDraw(final boolean indexed) {
		final GlWriter writer = GlWriter.INSTANCE;
		final GlPipeline pipeline = (GlPipeline) this.rules.pipeline();
		this.cache.apply(pipeline.glState(), writer);
		this.cache.clipControl(true, writer);
		this.cache.viewport(this.viewport.x(), this.viewport.y(), this.viewport.width(), this.viewport.height(), writer);
		this.cache.flag(Flag.flag_scissorTest, true, writer);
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
	 * back to its value right after, as the clears do, so a resolve is the pass's own write: a pass whose last draw is the
	 * facade's (after its hand-back) is not handed back a second time for it.
	 */
	private void resolveAndStore() {
		final GlWriter writer = GlWriter.INSTANCE;
		final List<Integer> discarded = new ArrayList<>();
		final boolean scissorTest = this.cache.isFlagApplied(Flag.flag_scissorTest);
		this.cache.beginOwnWrites();
		try {
			for (int i = 0; i < this.desc.colors().size(); i++) {
				final ColorAttachment color = this.desc.colors().get(i);
				if (color.resolveTo() != null) {
					this.cache.flag(Flag.flag_scissorTest, false, writer);
					final int target = this.device.framebuffers().get(GlRenderPass.key(color.resolveTo()), this.desc.label() + " resolve");
					GL45C.glNamedFramebufferReadBuffer(this.framebuffer, GL30C.GL_COLOR_ATTACHMENT0 + i);
					blit(target, GL11C.GL_COLOR_BUFFER_BIT);
					if (i != 0) {
						GL45C.glNamedFramebufferReadBuffer(this.framebuffer, GL30C.GL_COLOR_ATTACHMENT0);
					}
				}
				if (color.store() == StoreOp.DONT_CARE) {
					discarded.add(colorPoint(i));
				}
			}
			final DepthAttachment depth = this.desc.depth();
			if (depth != null) {
				if (depth.resolveTo() != null) {
					this.cache.flag(Flag.flag_scissorTest, false, writer);
					final int target = this.device.framebuffers().get(GlRenderPass.key(depth.resolveTo()), this.desc.label() + " depth resolve");
					// DepthResolve.ANY: a blit of the depth gives one value between the min and the max of the samples
					blit(target, GL11C.GL_DEPTH_BUFFER_BIT);
				}
				if (depth.store() == StoreOp.DONT_CARE) {
					discarded.add(depthPoint());
				}
			}
			this.cache.flag(Flag.flag_scissorTest, scissorTest, writer);
		} finally {
			this.cache.endOwnWrites();
		}
		invalidate(discarded);
	}

	private void blit(final int target, final int mask) {
		final int x1 = this.area.x() + this.area.width();
		final int y1 = this.area.y() + this.area.height();
		GL45C.glBlitNamedFramebuffer(this.framebuffer, target, this.area.x(), this.area.y(), x1, y1, this.area.x(), this.area.y(), x1, y1, mask,
				GL11C.GL_NEAREST);
	}

	/**
	 * The pass is over (or abandoned by a frame closed with it open): bind again the framebuffers, the viewport, the
	 * scissor box and the program the facade had, then give it the rest of its state back.
	 */
	void handBack() {
		if (this.ended) {
			return;
		}
		this.ended = true;
		final GlWriter writer = GlWriter.INSTANCE;
		try {
			// the framebuffers, viewport, scissor box and program are the pass's: the facade has them back, not handed back
			this.cache.beginOwnWrites();
			try {
				this.cache.bindDrawFramebuffer(this.savedDraw, writer);
				this.cache.bindReadFramebuffer(this.savedRead, writer);
				if (this.savedViewport != null) {
					this.cache.viewport(this.savedViewport.x(), this.savedViewport.y(), this.savedViewport.width(), this.savedViewport.height(),
							writer);
				}
				if (this.savedScissor != null) {
					this.cache.scissor(this.savedScissor.x(), this.savedScissor.y(), this.savedScissor.width(), this.savedScissor.height(),
							writer);
				}
				if (this.savedProgram > 0) {
					this.cache.useProgram(this.savedProgram, writer);
				}
			} finally {
				this.cache.endOwnWrites();
			}
			this.cache.restoreForFacade(writer);
		} finally {
			this.cache.endPass();
			this.frame.passClosed(this);
		}
	}
}
