package org.atriasoft.gale.render.gl;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrameRules;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PassRules;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.RingBlockCache;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.WindowTarget;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL45C;

/**
 * A frame of the OpenGL device (RENDER_API.md section 2.10): the common rules of the frame, its slices of the ring, its
 * encoder, the window captures served when it closes. GL runs each command at once: a copy, a blit or a readback is done
 * when it is called, a readback is ready at once. {@link #close()} reads the captures, gives the facade its state back,
 * then puts the fence of the frame after its commands. Render thread only.
 */
final class GlFrame implements Frame {
	/** Alignment of the vertex and index slices of the ring. */
	private static final long VERTEX_ALIGNMENT = 16L;

	private final GlDevice device;
	private final FrameRules rules;
	private final long index;
	private final GlWindowTarget window;
	private final long uniformAlignment;
	private final List<Consumer<PixelData>> captures = new ArrayList<>();
	private final RingBlockCache ringBlocks = new RingBlockCache();
	private final Encoder encoder = new Encoder();
	private GlRenderPass pass;

	GlFrame(final GlDevice device, final long index, final GlWindowTarget window) {
		this.device = device;
		this.index = index;
		this.window = window;
		this.rules = new FrameRules(device.capabilities(), index, device.uploads(), device.guard());
		this.uniformAlignment = Math.max(GlFrame.VERTEX_ALIGNMENT, device.capabilities().uniformOffsetAlignment());
	}

	FrameRules rules() {
		return this.rules;
	}

	@Override
	public long index() {
		return this.index;
	}

	@Override
	public WindowTarget window() {
		this.rules.requireOpen("window");
		return this.window;
	}

	@Override
	public CommandEncoder encoder() {
		this.rules.requireOpen("encoder");
		return this.encoder;
	}

	@Override
	public TransientSlice transientVertices(final long bytes) {
		this.rules.checkTransient(bytes, "Vertices");
		return this.device.ring().allocate(this.index, bytes, GlFrame.VERTEX_ALIGNMENT);
	}

	@Override
	public TransientSlice transientIndices(final long bytes) {
		this.rules.checkTransient(bytes, "Indices");
		return this.device.ring().allocate(this.index, bytes, GlFrame.VERTEX_ALIGNMENT);
	}

	@Override
	public TransientSlice transientUniforms(final long bytes) {
		this.rules.checkTransient(bytes, "Uniforms");
		return this.device.ring().allocate(this.index, bytes, this.uniformAlignment);
	}

	/**
	 * The ring slice that holds a block's values as they are now: copied once per version in the frame.
	 * @param data the block
	 * @return the slice
	 */
	TransientSlice ringSlice(final UniformData data) {
		return this.ringBlocks.slice(data, this::transientUniforms);
	}

	@Override
	public void captureWindow(final Consumer<PixelData> consumer) {
		this.rules.requireOpen("captureWindow");
		this.captures.add(Objects.requireNonNull(consumer, "consumer"));
	}

	void passClosed(final GlRenderPass closed) {
		if (this.pass == closed) {
			this.pass = null;
		}
	}

	@Override
	public void close() {
		if (this.rules.isClosed()) {
			this.rules.close();
			return;
		}
		try {
			this.rules.close();
		} finally {
			try {
				if (this.pass != null) {
					// closed with a pass open (the rules threw): the GL state is given back all the same
					this.pass.handBack();
				}
				if (!this.captures.isEmpty()) {
					final PixelData pixels = this.device.readWindow(this.window);
					for (final Consumer<PixelData> capture : this.captures) {
						capture.accept(pixels);
					}
				}
			} finally {
				// the facade draws what follows (the widgets, the next frame of a legacy caller): it gets its state back
				this.device.cache().restoreForFacade(GlWriter.INSTANCE);
				this.device.frameEnded(this);
			}
		}
	}

	/**
	 * Read pixels of a view, rows top-down: glGetTextureSubImage for a texture, glReadPixels through its framebuffer for a
	 * renderbuffer.
	 * @param view the view (single sample, colour)
	 * @param rect the rectangle, bottom-left origin
	 * @return the pixels in the format of the texture
	 */
	PixelData read(final TextureView view, final PixelRect rect) {
		final GlTexture texture = (GlTexture) view.texture();
		final TextureFormat format = texture.desc().format();
		final GlFormats.PixelFormat pixel = GlFormats.pixelFormat(format);
		final int rowBytes = rect.width() * format.bytesPerPixel();
		final long size = (long) rowBytes * rect.height();
		final byte[] data = new byte[(int) size];
		final GlStateCache cache = this.device.cache();
		cache.packAlignment(1, GlWriter.INSTANCE);
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment read = arena.allocate(Math.max(1L, size));
			if (texture.isRenderbuffer()) {
				final int framebuffer = this.device.framebuffers().get(GlRenderPass.key(view), "readback");
				final int previous = cache.tracker().getReadFramebuffer();
				cache.bindReadFramebuffer(framebuffer, GlWriter.INSTANCE);
				try {
					GL11C.nglReadPixels(rect.x(), rect.y(), rect.width(), rect.height(), pixel.format(), pixel.type(), read.address());
				} finally {
					cache.bindReadFramebuffer(previous, GlWriter.INSTANCE);
				}
			} else {
				GL45C.nglGetTextureSubImage(texture.name(), view.mipLevel(), rect.x(), rect.y(), view.layer(), rect.width(), rect.height(), 1,
						pixel.format(), pixel.type(), (int) size, read.address());
			}
			for (int row = 0; row < rect.height(); row++) {
				// OpenGL gives the bottom row first, PixelData starts at the top
				MemorySegment.copy(read, ValueLayout.JAVA_BYTE, (long) (rect.height() - 1 - row) * rowBytes, data, row * rowBytes, rowBytes);
			}
		}
		return new PixelData(rect.width(), rect.height(), format, data);
	}

	/** A readback of GL: done when asked for. */
	private record Ticket(PixelData data) implements ReadbackTicket {
		@Override
		public boolean isReady() {
			return true;
		}

		@Override
		public PixelData await() {
			return this.data;
		}
	}

	/** The encoder of the frame: each call runs at once. */
	private final class Encoder implements CommandEncoder {
		@Override
		public RenderPassEncoder openPass() {
			return GlFrame.this.pass;
		}

		@Override
		public RenderPassEncoder beginPass(final RenderPassDesc desc) {
			final GlDevice device = GlFrame.this.device;
			for (final ColorAttachment color : desc.colors()) {
				device.owned(color.view().texture(), "beginPass");
				if (color.resolveTo() != null) {
					device.owned(color.resolveTo().texture(), "beginPass");
				}
			}
			if (desc.depth() != null) {
				device.owned(desc.depth().view().texture(), "beginPass");
				if (desc.depth().resolveTo() != null) {
					device.owned(desc.depth().resolveTo().texture(), "beginPass");
				}
			}
			final PassRules passRules = GlFrame.this.rules.beginPass(desc);
			try {
				GlFrame.this.pass = new GlRenderPass(GlFrame.this, device, passRules);
			} catch (final RuntimeException e) {
				passRules.end();
				device.cache().endPass();
				throw e;
			}
			return GlFrame.this.pass;
		}

		@Override
		public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset,
				final long size) {
			GlFrame.this.device.owned(source, "copyBuffer");
			GlFrame.this.device.owned(target, "copyBuffer");
			GlFrame.this.rules.copyBuffer(source, sourceOffset, target, targetOffset, size);
			GL45C.glCopyNamedBufferSubData(((GlBuffer) source).name(), ((GlBuffer) target).name(), sourceOffset, targetOffset, size);
		}

		@Override
		public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
			GlFrame.this.device.owned(source.texture(), "copyTexture");
			GlFrame.this.device.owned(target.texture(), "copyTexture");
			GlFrame.this.rules.copyTexture(source, rect, target, x, y);
			final GlTexture from = (GlTexture) source.texture();
			final GlTexture to = (GlTexture) target.texture();
			GL43C.glCopyImageSubData(from.name(), from.isRenderbuffer() ? GL30C.GL_RENDERBUFFER : from.target(), source.mipLevel(), rect.x(),
					rect.y(), source.layer(), to.name(), to.isRenderbuffer() ? GL30C.GL_RENDERBUFFER : to.target(), target.mipLevel(), x, y,
					target.layer(), rect.width(), rect.height(), 1);
		}

		@Override
		public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
				final Filter filter) {
			final GlDevice device = GlFrame.this.device;
			device.owned(source.texture(), "blit");
			device.owned(target.texture(), "blit");
			GlFrame.this.rules.blit(source, sourceRect, target, targetRect, filter);
			final int from = device.framebuffers().get(GlRenderPass.key(source), "blit source");
			// the window (or the facade's framebuffer) is a framebuffer the device does not own: its rows are the API's, bottom row first
			final GlTexture targetTexture = (GlTexture) target.texture();
			final int to = targetTexture.isWindow() ? targetTexture.framebuffer() : device.framebuffers().get(GlRenderPass.key(target), "blit target");
			// a blit is clipped by the scissor test
			device.cache().flag(Flag.flag_scissorTest, false, GlWriter.INSTANCE);
			final int mask = source.texture().desc().format().isDepth() ? GL11C.GL_DEPTH_BUFFER_BIT : GL11C.GL_COLOR_BUFFER_BIT;
			final boolean srgb = source.texture().desc().format() == TextureFormat.RGBA8_SRGB || target.texture().desc().format() == TextureFormat.RGBA8_SRGB;
			final boolean srgbBefore = device.cache().isFlagApplied(Flag.flag_framebufferSRGB);
			if (srgb) {
				device.cache().flag(Flag.flag_framebufferSRGB, true, GlWriter.INSTANCE);
			}
			GL45C.glBlitNamedFramebuffer(from, to, sourceRect.x(), sourceRect.y(), sourceRect.x() + sourceRect.width(),
					sourceRect.y() + sourceRect.height(), targetRect.x(), targetRect.y(), targetRect.x() + targetRect.width(),
					targetRect.y() + targetRect.height(), mask, filter == Filter.LINEAR ? GL11C.GL_LINEAR : GL11C.GL_NEAREST);
			if (srgb) {
				device.cache().flag(Flag.flag_framebufferSRGB, srgbBefore, GlWriter.INSTANCE);
			}
		}

		@Override
		public void generateMipmaps(final GpuTexture texture) {
			GlFrame.this.device.owned(texture, "generateMipmaps");
			GlFrame.this.rules.generateMipmaps(texture);
			GL45C.glGenerateTextureMipmap(((GlTexture) texture).name());
		}

		@Override
		public ReadbackTicket readback(final TextureView source, final PixelRect rect) {
			GlFrame.this.device.owned(source.texture(), "readback");
			GlFrame.this.rules.readback(source, rect);
			return new Ticket(read(source, rect));
		}

		@Override
		public void pushDebugGroup(final String label) {
			GlFrame.this.rules.pushDebugGroup(label);
			GL43C.glPushDebugGroup(GL43C.GL_DEBUG_SOURCE_APPLICATION, 0, label);
		}

		@Override
		public void popDebugGroup() {
			GlFrame.this.rules.popDebugGroup();
			GL43C.glPopDebugGroup();
		}
	}
}
