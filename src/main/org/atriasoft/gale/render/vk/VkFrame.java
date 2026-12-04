package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameRules;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PassRules;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkClearColorValue;
import org.atriasoft.gale.render.vk.ffi.VkClearDepthStencilValue;
import org.atriasoft.gale.render.vk.ffi.VkClearValue;
import org.atriasoft.gale.render.vk.ffi.VkDebugUtilsLabelEXT;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent2D;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkOffset2D;
import org.atriasoft.gale.render.vk.ffi.VkOffset3D;
import org.atriasoft.gale.render.vk.ffi.VkRect2D;
import org.atriasoft.gale.render.vk.ffi.VkRenderingAttachmentInfo;
import org.atriasoft.gale.render.vk.ffi.VkRenderingInfo;

/**
 * A frame of the Vulkan device (RENDER_VULKAN.md section 5), as far as lot R6.3: the common rules, the command buffer of its
 * passes (begun by beginFrame, ended by {@link #close()}), the transient slices of the frame ring, the window, its captures and
 * readbacks, the debug groups. A pass begins and ends (its attachments loaded, cleared, stored and resolved, with wide barriers
 * to and from their resting layouts); what draws in it comes with R6.4 and R6.5, the copies and mips with R6.6: those calls
 * throw a {@link org.atriasoft.gale.render.RenderException} that names the lot. The device submits the frame when it closes:
 * the waiting uploads first (their own command buffer), then the passes, with the timeline brought to the index of the frame.
 * Render thread only.
 */
final class VkFrame implements Frame {
	/** Every stage: the barriers of R6.3 are wide (R6.5 narrows them with its planner). */
	private static final long ALL = Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT;

	private final VkRenderDevice device;
	private final FrameRules rules;
	private final long index;
	private final MemorySegment commands;
	private final List<Consumer<PixelData>> captures = new ArrayList<>();
	private final List<VkTicket> tickets = new ArrayList<>();
	private final Encoder encoder = new Encoder();
	private Pass pass;

	/**
	 * @param device the device
	 * @param index the index of the frame
	 * @param commands the command buffer of the passes, recording
	 */
	VkFrame(final VkRenderDevice device, final long index, final MemorySegment commands) {
		this.device = device;
		this.index = index;
		this.commands = commands;
		this.rules = new FrameRules(device.capabilities(), index, device.uploads(), device.guard());
	}

	/**
	 * The rules of the frame.
	 * @return them
	 */
	FrameRules rules() {
		return this.rules;
	}

	/**
	 * The command buffer of the passes.
	 * @return it, recording until the frame closes
	 */
	MemorySegment commands() {
		return this.commands;
	}

	/**
	 * The consumers of the captures asked, in order.
	 * @return them
	 */
	List<Consumer<PixelData>> captures() {
		return this.captures;
	}

	/**
	 * The readbacks of the frame.
	 * @return them
	 */
	List<VkTicket> tickets() {
		return this.tickets;
	}

	@Override
	public long index() {
		return this.index;
	}

	@Override
	public WindowTarget window() {
		this.rules.requireOpen("window");
		this.device.requireFrameLive("window");
		return this.device.window();
	}

	@Override
	public CommandEncoder encoder() {
		this.rules.requireOpen("encoder");
		this.device.requireFrameLive("encoder");
		return this.encoder;
	}

	@Override
	public TransientSlice transientVertices(final long bytes) {
		this.rules.checkTransient(bytes, "Vertices");
		this.device.requireFrameLive("transientVertices");
		return this.device.transientSlice(this.index, bytes, VkRenderDevice.TRANSIENT_ALIGNMENT);
	}

	@Override
	public TransientSlice transientIndices(final long bytes) {
		this.rules.checkTransient(bytes, "Indices");
		this.device.requireFrameLive("transientIndices");
		return this.device.transientSlice(this.index, bytes, VkRenderDevice.TRANSIENT_ALIGNMENT);
	}

	@Override
	public TransientSlice transientUniforms(final long bytes) {
		this.rules.checkTransient(bytes, "Uniforms");
		this.device.requireFrameLive("transientUniforms");
		return this.device.transientSlice(this.index, bytes, Math.max(VkRenderDevice.TRANSIENT_ALIGNMENT, this.device.capabilities().uniformOffsetAlignment()));
	}

	@Override
	public void captureWindow(final Consumer<PixelData> consumer) {
		this.rules.requireOpen("captureWindow");
		this.device.requireFrameLive("captureWindow");
		Objects.requireNonNull(consumer, "consumer");
		// the images of the window now (a new one leaves UNDEFINED with the uploads of this frame); a window without a size
		// throws here, before the capture is kept: the close of the frame must not fail on it
		this.device.window();
		this.captures.add(consumer);
	}

	/**
	 * End the frame: the rules first (a pass or a debug group left open throws), then, whatever they said, the pass left open is
	 * ended and the device submits what is recorded (the timeline must reach the frame). Closing twice does nothing.
	 */
	@Override
	public void close() {
		if (this.rules.isClosed()) {
			this.rules.close();
			return;
		}
		try {
			this.rules.close();
		} finally {
			this.device.endFrame(this);
		}
	}

	/** End the recording of the pass left open (the rules threw already). */
	void endOpenPass() {
		if (this.pass != null) {
			this.pass.recordEnd();
			this.pass = null;
		}
	}

	/** The device was closed during the frame: nothing more is recorded (the pass left open is forgotten, not ended). */
	void discard() {
		if (this.pass != null) {
			this.pass.ended = true;
			this.pass = null;
		}
	}

	private VkDeviceFunctions vk() {
		return this.device.raw().functions();
	}

	private VkScratch scratch() {
		return this.device.raw().scratch();
	}

	/** An attachment of a pass and what its barriers need. */
	private record Attached(VulkanTexture texture, int level, int layer) {
		static Attached of(final TextureView view) {
			return new Attached((VulkanTexture) view.texture(), view.mipLevel(), view.layer());
		}
	}

	private static int loadOp(final LoadOp load) {
		return switch (load) {
			case LOAD -> Vk.VK_ATTACHMENT_LOAD_OP_LOAD;
			case CLEAR -> Vk.VK_ATTACHMENT_LOAD_OP_CLEAR;
			case DONT_CARE -> Vk.VK_ATTACHMENT_LOAD_OP_DONT_CARE;
		};
	}

	private static int storeOp(final StoreOp store) {
		return switch (store) {
			case STORE -> Vk.VK_ATTACHMENT_STORE_OP_STORE;
			case DONT_CARE -> Vk.VK_ATTACHMENT_STORE_OP_DONT_CARE;
		};
	}

	/**
	 * The resolve of a depth attachment.
	 * @param mode the mode asked (ANY is SAMPLE_ZERO, see VkCapabilities)
	 * @return the VkResolveModeFlagBits
	 */
	static int depthResolve(final DepthResolve mode) {
		if (mode == null) {
			return Vk.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT;
		}
		return switch (mode) {
			case ANY, SAMPLE_ZERO -> Vk.VK_RESOLVE_MODE_SAMPLE_ZERO_BIT;
			case MIN -> Vk.VK_RESOLVE_MODE_MIN_BIT;
			case MAX -> Vk.VK_RESOLVE_MODE_MAX_BIT;
		};
	}

	/**
	 * Record the start of a pass: every attachment (resolve targets included) from its resting layout to ATTACHMENT_OPTIMAL,
	 * even when it is there already (two passes on the window in a row need the dependency), then vkCmdBeginRendering. The
	 * images are at their resting layout here: the uploads of the frame, the new textures included, run before its passes.
	 * @return the attachments, for the end
	 */
	private List<Attached> recordBegin(final RenderPassDesc desc, final PassRules passRules) {
		final List<Attached> attached = new ArrayList<>();
		boolean window = false;
		// the views first: making one uses the scratch memory
		final long[] colorViews = new long[desc.colors().size()];
		final long[] resolveViews = new long[desc.colors().size()];
		for (int i = 0; i < desc.colors().size(); i++) {
			final ColorAttachment color = desc.colors().get(i);
			final Attached main = Attached.of(color.view());
			window |= main.texture().isWindow();
			attached.add(main);
			colorViews[i] = main.texture().view(main.level(), main.layer());
			if (color.resolveTo() != null) {
				final Attached resolve = Attached.of(color.resolveTo());
				attached.add(resolve);
				resolveViews[i] = resolve.texture().view(resolve.level(), resolve.layer());
			}
		}
		long depthView = 0;
		long depthResolveView = 0;
		final DepthAttachment depth = desc.depth();
		if (depth != null) {
			final Attached main = Attached.of(depth.view());
			window |= main.texture().isWindow();
			attached.add(main);
			depthView = main.texture().view(main.level(), main.layer());
			if (depth.resolveTo() != null) {
				final Attached resolve = Attached.of(depth.resolveTo());
				attached.add(resolve);
				depthResolveView = resolve.texture().view(resolve.level(), resolve.layer());
			}
		}
		final List<Attached> unique = attached.stream().distinct().toList();
		final PixelRect area = desc.area() != null ? desc.area() : new PixelRect(0, 0, passRules.width(), passRules.height());
		try (VkScratch.Mark mark = this.scratch().mark()) {
			final VkBarriers barriers = new VkBarriers(this.scratch(), unique.size());
			for (final Attached one : unique) {
				barriers.image(one.texture(), one.level(), one.layer(), VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, one.texture().restLayout(), VkFrame.ALL,
						VkBarriers.ANY_ACCESS, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			}
			barriers.record(this.vk(), this.commands);
			final MemorySegment info = VkRenderingInfo.allocate(this.scratch());
			final MemorySegment renderArea = VkRenderingInfo.renderArea(info);
			VkOffset2D.x(VkRect2D.offset(renderArea), area.x());
			VkOffset2D.y(VkRect2D.offset(renderArea), VkReadbacks.memoryY(area, passRules.height(), window));
			VkExtent2D.width(VkRect2D.extent(renderArea), area.width());
			VkExtent2D.height(VkRect2D.extent(renderArea), area.height());
			VkRenderingInfo.layerCount(info, 1);
			if (!desc.colors().isEmpty()) {
				final MemorySegment colors = VkRenderingAttachmentInfo.allocateArray(this.scratch(), desc.colors().size());
				for (int i = 0; i < desc.colors().size(); i++) {
					final ColorAttachment color = desc.colors().get(i);
					final MemorySegment one = VkRenderingAttachmentInfo.at(colors, i);
					VkRenderingAttachmentInfo.imageView(one, colorViews[i]);
					VkRenderingAttachmentInfo.imageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
					VkRenderingAttachmentInfo.loadOp(one, VkFrame.loadOp(color.load()));
					VkRenderingAttachmentInfo.storeOp(one, VkFrame.storeOp(color.store()));
					if (color.load() == LoadOp.CLEAR) {
						final Color value = color.clearColor();
						final MemorySegment clear = VkClearValue.color(VkRenderingAttachmentInfo.clearValue(one));
						VkClearColorValue.float32(clear, 0, value.r());
						VkClearColorValue.float32(clear, 1, value.g());
						VkClearColorValue.float32(clear, 2, value.b());
						VkClearColorValue.float32(clear, 3, value.a());
					}
					if (color.resolveTo() != null) {
						VkRenderingAttachmentInfo.resolveMode(one, Vk.VK_RESOLVE_MODE_AVERAGE_BIT);
						VkRenderingAttachmentInfo.resolveImageView(one, resolveViews[i]);
						VkRenderingAttachmentInfo.resolveImageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
					}
				}
				VkRenderingInfo.colorAttachmentCount(info, desc.colors().size());
				VkRenderingInfo.pColorAttachments(info, colors);
			}
			if (depth != null) {
				final MemorySegment one = VkRenderingAttachmentInfo.allocate(this.scratch());
				VkRenderingAttachmentInfo.imageView(one, depthView);
				VkRenderingAttachmentInfo.imageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
				VkRenderingAttachmentInfo.loadOp(one, VkFrame.loadOp(depth.load()));
				VkRenderingAttachmentInfo.storeOp(one, VkFrame.storeOp(depth.store()));
				if (depth.load() == LoadOp.CLEAR) {
					VkClearDepthStencilValue.depth(VkClearValue.depthStencil(VkRenderingAttachmentInfo.clearValue(one)), depth.clearDepth());
				}
				if (depth.resolveTo() != null) {
					VkRenderingAttachmentInfo.resolveMode(one, VkFrame.depthResolve(depth.resolveMode()));
					VkRenderingAttachmentInfo.resolveImageView(one, depthResolveView);
					VkRenderingAttachmentInfo.resolveImageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
				}
				VkRenderingInfo.pDepthAttachment(info, one);
			}
			this.vk().vkCmdBeginRendering(this.commands, info);
		}
		return unique;
	}

	/** Record the end of a pass: vkCmdEndRendering, then every attachment back to its resting layout. */
	private void recordEnd(final List<Attached> attached) {
		this.vk().vkCmdEndRendering(this.commands);
		try (VkScratch.Mark mark = this.scratch().mark()) {
			final VkBarriers barriers = new VkBarriers(this.scratch(), attached.size());
			for (final Attached one : attached) {
				barriers.image(one.texture(), one.level(), one.layer(), VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL,
						VkFrame.ALL, VkBarriers.ANY_ACCESS, one.texture().restLayout());
			}
			barriers.record(this.vk(), this.commands);
		}
	}

	/**
	 * Record the copy of a rectangle of one level and one layer into a host buffer, rows as in memory, then the dependency
	 * that lets the host read it once the timeline reaches the frame.
	 * @param texture the texture (single sample, colour)
	 * @param level its level
	 * @param layer its layer
	 * @param x left edge in memory
	 * @param y first row in memory
	 * @param width width
	 * @param height height
	 * @param buffer the host buffer
	 */
	void recordCopyOut(final VulkanTexture texture, final int level, final int layer, final int x, final int y, final int width, final int height,
			final HostBuffer buffer) {
		try (VkScratch.Mark mark = this.scratch().mark()) {
			final VkBarriers before = new VkBarriers(this.scratch(), 1);
			before.image(texture, level, layer, VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, texture.restLayout(), Vk.VK_PIPELINE_STAGE_2_COPY_BIT,
					Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
			before.record(this.vk(), this.commands);
			final MemorySegment region = VkBufferImageCopy.allocate(this.scratch());
			final MemorySegment layers = VkBufferImageCopy.imageSubresource(region);
			VkImageSubresourceLayers.aspectMask(layers, Vk.VK_IMAGE_ASPECT_COLOR_BIT);
			VkImageSubresourceLayers.mipLevel(layers, level);
			VkImageSubresourceLayers.baseArrayLayer(layers, layer);
			VkImageSubresourceLayers.layerCount(layers, 1);
			final MemorySegment offset = VkBufferImageCopy.imageOffset(region);
			VkOffset3D.x(offset, x);
			VkOffset3D.y(offset, y);
			final MemorySegment extent = VkBufferImageCopy.imageExtent(region);
			VkExtent3D.width(extent, width);
			VkExtent3D.height(extent, height);
			VkExtent3D.depth(extent, 1);
			this.vk().vkCmdCopyImageToBuffer(this.commands, texture.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer.buffer(), 1, region);
			final VkBarriers after = new VkBarriers(this.scratch(), 1);
			after.image(texture, level, layer, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, 0L, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VkFrame.ALL, VkBarriers.ANY_ACCESS,
					texture.restLayout());
			after.memory(Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, Vk.VK_PIPELINE_STAGE_2_HOST_BIT, Vk.VK_ACCESS_2_HOST_READ_BIT);
			after.record(this.vk(), this.commands);
		}
	}

	/**
	 * Record the resolve of the multisample colour of the window into the single-sample image of the captures: a pass without a
	 * draw (the colour loaded and stored, AVERAGE into the image, which is overwritten: it leaves UNDEFINED).
	 * @param window the window
	 * @param target the image of the captures
	 */
	void recordResolve(final VkWindow window, final VulkanTexture target) {
		final VulkanTexture color = window.colorTexture();
		final long colorView = color.view(0, 0);
		final long targetView = target.view(0, 0);
		try (VkScratch.Mark mark = this.scratch().mark()) {
			final VkBarriers before = new VkBarriers(this.scratch(), 2);
			before.image(color, 0, 0, VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, color.restLayout(), VkFrame.ALL, VkBarriers.ANY_ACCESS,
					Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			before.image(target, 0, 0, VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_UNDEFINED, VkFrame.ALL, VkBarriers.ANY_ACCESS,
					Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			before.record(this.vk(), this.commands);
			final MemorySegment info = VkRenderingInfo.allocate(this.scratch());
			final MemorySegment renderArea = VkRenderingInfo.renderArea(info);
			VkExtent2D.width(VkRect2D.extent(renderArea), window.width());
			VkExtent2D.height(VkRect2D.extent(renderArea), window.height());
			VkRenderingInfo.layerCount(info, 1);
			final MemorySegment one = VkRenderingAttachmentInfo.allocate(this.scratch());
			VkRenderingAttachmentInfo.imageView(one, colorView);
			VkRenderingAttachmentInfo.imageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			VkRenderingAttachmentInfo.loadOp(one, Vk.VK_ATTACHMENT_LOAD_OP_LOAD);
			VkRenderingAttachmentInfo.storeOp(one, Vk.VK_ATTACHMENT_STORE_OP_STORE);
			VkRenderingAttachmentInfo.resolveMode(one, Vk.VK_RESOLVE_MODE_AVERAGE_BIT);
			VkRenderingAttachmentInfo.resolveImageView(one, targetView);
			VkRenderingAttachmentInfo.resolveImageLayout(one, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			VkRenderingInfo.colorAttachmentCount(info, 1);
			VkRenderingInfo.pColorAttachments(info, one);
			this.vk().vkCmdBeginRendering(this.commands, info);
			this.vk().vkCmdEndRendering(this.commands);
			final VkBarriers after = new VkBarriers(this.scratch(), 2);
			after.image(color, 0, 0, VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, VkFrame.ALL, VkBarriers.ANY_ACCESS,
					color.restLayout());
			after.image(target, 0, 0, VkFrame.ALL, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, VkFrame.ALL, VkBarriers.ANY_ACCESS,
					target.restLayout());
			after.record(this.vk(), this.commands);
		}
	}

	/** The encoder of the frame. */
	private final class Encoder implements CommandEncoder {
		@Override
		public RenderPassEncoder beginPass(final RenderPassDesc desc) {
			for (final ColorAttachment color : desc.colors()) {
				VkFrame.this.device.owned(color.view().texture(), "beginPass");
				if (color.resolveTo() != null) {
					VkFrame.this.device.owned(color.resolveTo().texture(), "beginPass");
				}
			}
			if (desc.depth() != null) {
				VkFrame.this.device.owned(desc.depth().view().texture(), "beginPass");
				if (desc.depth().resolveTo() != null) {
					VkFrame.this.device.owned(desc.depth().resolveTo().texture(), "beginPass");
				}
			}
			final PassRules passRules = VkFrame.this.rules.beginPass(desc);
			final Pass opened = new Pass(passRules);
			opened.attached = VkFrame.this.recordBegin(desc, passRules);
			VkFrame.this.pass = opened;
			return opened;
		}

		@Override
		public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset, final long size) {
			throw VkFrame.this.device.notYet("copyBuffer", "R6.6");
		}

		@Override
		public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
			throw VkFrame.this.device.notYet("copyTexture", "R6.6");
		}

		@Override
		public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect, final Filter filter) {
			throw VkFrame.this.device.notYet("blit", "R6.6");
		}

		@Override
		public void generateMipmaps(final GpuTexture texture) {
			throw VkFrame.this.device.notYet("generateMipmaps", "R6.6");
		}

		/**
		 * A readback is in the format of the texture read, which its {@link PixelData#format()} tells: the window of a device without
		 * multisampling gives BGRA8 (its colour is copied as it is, the window being BGRA8 as a swapchain), where
		 * {@code captureWindow} (which swaps the channels) and OpenGL give RGBA8. The caller that reads the window through a ticket
		 * swaps the channels itself.
		 */
		@Override
		public ReadbackTicket readback(final TextureView source, final PixelRect rect) {
			VkFrame.this.device.owned(source.texture(), "readback");
			VkFrame.this.rules.readback(source, rect);
			VkFrame.this.device.requireFrameLive("readback");
			final VulkanTexture texture = (VulkanTexture) source.texture();
			final HostBuffer buffer = VkFrame.this.device.readbackBuffer((long) rect.width() * rect.height() * texture.desc().format().bytesPerPixel(),
					texture.label() + " readback");
			final VkTicket ticket = new VkTicket(VkFrame.this.device, VkFrame.this.index, rect.width(), rect.height(), texture.desc().format(), !texture.isWindow(),
					buffer);
			VkFrame.this.tickets.add(ticket);
			VkFrame.this.recordCopyOut(texture, source.mipLevel(), source.layer(), rect.x(), VkReadbacks.memoryY(rect, source.height(), texture.isWindow()),
					rect.width(), rect.height(), buffer);
			return ticket;
		}

		@Override
		public void pushDebugGroup(final String label) {
			VkFrame.this.rules.pushDebugGroup(label);
			VkFrame.this.device.requireFrameLive("pushDebugGroup");
			final VkDeviceFunctions vk = VkFrame.this.vk();
			if (vk.hasVkCmdBeginDebugUtilsLabelEXT()) {
				try (VkScratch.Mark mark = VkFrame.this.scratch().mark()) {
					final MemorySegment info = VkDebugUtilsLabelEXT.allocate(VkFrame.this.scratch());
					VkDebugUtilsLabelEXT.pLabelName(info, VkFrame.this.scratch().allocateFrom(label));
					vk.vkCmdBeginDebugUtilsLabelEXT(VkFrame.this.commands, info);
				}
			}
		}

		@Override
		public void popDebugGroup() {
			VkFrame.this.rules.popDebugGroup();
			final VkDeviceFunctions vk = VkFrame.this.vk();
			// a close path: nothing is recorded once the device is closed
			if (VkFrame.this.device.isLive() && vk.hasVkCmdEndDebugUtilsLabelEXT()) {
				vk.vkCmdEndDebugUtilsLabelEXT(VkFrame.this.commands);
			}
		}
	}

	/** A pass of the frame: it begins and ends; what draws in it comes with R6.4 and R6.5. */
	private final class Pass implements RenderPassEncoder {
		private final PassRules rules;
		private List<Attached> attached;
		private boolean ended;

		Pass(final PassRules rules) {
			this.rules = rules;
		}

		/** Record the end once. */
		void recordEnd() {
			if (!this.ended) {
				this.ended = true;
				// closed or abandoned during the frame: nothing more is recorded (the frame is not submitted)
				if (VkFrame.this.device.isLive()) {
					VkFrame.this.recordEnd(this.attached);
				}
			}
		}

		private RuntimeException later(final String operation) {
			return VkFrame.this.device.notYet(operation, "R6.5");
		}

		@Override
		public void setPipeline(final Pipeline pipeline) {
			throw this.later("setPipeline");
		}

		@Override
		public void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset) {
			throw this.later("setVertexBuffer");
		}

		@Override
		public void setVertexBuffer(final int binding, final TransientSlice slice) {
			throw this.later("setVertexBuffer");
		}

		@Override
		public void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type) {
			throw this.later("setIndexBuffer");
		}

		@Override
		public void setIndexBuffer(final TransientSlice slice, final IndexType type) {
			throw this.later("setIndexBuffer");
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources) {
			throw this.later("bindSet");
		}

		@Override
		public void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock) {
			throw this.later("bindSet");
		}

		@Override
		public void setDrawUniforms(final UniformData block) {
			throw this.later("setDrawUniforms");
		}

		@Override
		public void pushConstants(final UniformData values) {
			throw this.later("pushConstants");
		}

		@Override
		public void setViewport(final PixelRect rect) {
			throw this.later("setViewport");
		}

		@Override
		public void setScissor(final PixelRect rect) {
			throw this.later("setScissor");
		}

		@Override
		public void setBlendConstant(final float r, final float g, final float b, final float a) {
			throw this.later("setBlendConstant");
		}

		@Override
		public void clearColor(final PixelRect rect, final int attachment, final Color color) {
			throw this.later("clearColor");
		}

		@Override
		public void clearDepth(final PixelRect rect, final float depth) {
			throw this.later("clearDepth");
		}

		@Override
		public void draw(final int vertexCount, final int firstVertex) {
			throw this.later("draw");
		}

		@Override
		public void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex) {
			throw this.later("drawIndexed");
		}

		@Override
		public void close() {
			try {
				this.rules.end();
			} finally {
				// the rules refuse a close outside the frame; a second close records nothing
				if (VkFrame.this.pass == this) {
					this.recordEnd();
					VkFrame.this.pass = null;
				}
			}
		}
	}
}
