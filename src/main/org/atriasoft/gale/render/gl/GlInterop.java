package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;
import java.util.Objects;

import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.GlState;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.WindowTarget;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL45C;

/**
 * The only bridge between the objects of the facade ({@code backend3d.OpenGL}, the {@code Resource*} classes: OpenGL
 * names) and the objects of the render API on the OpenGL device (RENDER_API.md section 4), for the migration from R2 to
 * R4. Deprecated from the start and counted by a ratchet: it goes with the facade at the end of R4. Render thread only.
 * <ul>
 * <li>{@link #glName(GpuTexture, SamplerDesc)}: a legacy receiver samples a texture made by the API (a shadow map); the
 * texture gets the parameters of a sampler, since the facade has none;</li>
 * <li>{@link #wrap}: the API samples a texture made by the facade;</li>
 * <li>{@link #uploadForFacade}: a resource of the facade changes the texture it made on the device the facade's way;</li>
 * <li>{@link #uploadBufferForFacade}: a resource of the facade updates a buffer it made on the device in place;</li>
 * <li>{@link #vertexArray}: the facade draws buffers made by the API through a vertex array of its own;</li>
 * <li>{@link #adoptProgram}: a program the facade linked becomes an object of the device, which deletes it;</li>
 * <li>{@link #currentTarget}: a migrated caller called by legacy code draws into the framebuffer the facade bound.</li>
 * </ul>
 * It takes objects of the OpenGL device: under the null backend its callers do not reach it (gale's resources ask the device
 * first), and under any other API (Vulkan) every entry throws {@link IllegalStateException}, as the facade does ({@link FacadeMode}).
 */
@Deprecated
public final class GlInterop {
	/**
	 * The framebuffer the facade bound, as the API sees it.
	 * @param framebuffer the OpenGL framebuffer, 0 for the window
	 * @param width width of its attachments
	 * @param height height of its attachments
	 * @param samples samples of its attachments
	 * @param viewport the viewport the facade set, the whole framebuffer when it set none
	 * @param scissorTest whether the facade's next draw clips to its scissor box (the flag asked for, which its draws apply)
	 * @param scissor the scissor box the facade set, null when it set none (OpenGL's default box)
	 * @param color its colour attachment (a view for a pass in {@code LOAD}/{@code STORE}), null when none
	 * @param depth its depth attachment, null when none
	 */
	public record Target(int framebuffer, int width, int height, int samples, PixelRect viewport, boolean scissorTest, PixelRect scissor,
			TextureView color, TextureView depth) {
		/**
		 * The scissor box a pass of the API gives its draws to clip them as a draw of the facade would be: the facade's box
		 * when its scissor test is on, the whole framebuffer otherwise (or when the box was never set), kept inside the
		 * attachments, as the box of a pass must be.
		 * @return the box; its width or its height is 0 when the facade would draw no pixel
		 */
		public PixelRect clip() {
			final boolean boxed = this.scissorTest && this.scissor != null;
			final int x0 = boxed ? Math.max(0, this.scissor.x()) : 0;
			final int y0 = boxed ? Math.max(0, this.scissor.y()) : 0;
			final int x1 = boxed ? Math.min(this.width, this.scissor.x() + this.scissor.width()) : this.width;
			final int y1 = boxed ? Math.min(this.height, this.scissor.y() + this.scissor.height()) : this.height;
			return new PixelRect(x0, y0, Math.max(0, x1 - x0), Math.max(0, y1 - y0));
		}
	}

	/**
	 * A vertex array the facade binds by its name ({@code OpenGL.bindVertexArray}): the attribute formats of a vertex
	 * layout of the API, with buffers of the device bound into it. A {@link GpuObject} of the device: given back by
	 * {@code destroyLater}, deleted once the frames in flight are over. Render thread only.
	 */
	public interface FacadeVertexArray extends GpuObject {
		/**
		 * The layout its attributes follow.
		 * @return the layout
		 */
		VertexLayout layout();

		/**
		 * The OpenGL name the facade binds.
		 * @return the name
		 */
		int glName();

		/**
		 * Read a binding of the layout from a buffer of the device, from its start.
		 * @param binding a binding of the layout
		 * @param buffer the buffer, null for none
		 */
		void vertexBuffer(int binding, GpuBuffer buffer);

		/**
		 * Take the indices from a buffer of the device ({@code glDrawElements} of the facade).
		 * @param buffer the buffer, null for none
		 */
		void indexBuffer(GpuBuffer buffer);
	}

	private GlInterop() {
	}

	/**
	 * A program the facade linked (ResourceProgram: its shaders, the four attributes bound by name, linked and validated)
	 * as a {@link ShaderProgram} of the device: its reflection is read from it, nothing of it is changed, and it is deleted
	 * by {@code destroyLater} once the frames in flight are over. Its samplers keep the units the facade gives them
	 * (glUniform1i), not the ones of the slots of the API: a pipeline of the API refuses it (load the program with
	 * {@code RenderDevice.loadProgram} for that).
	 * @param device the device
	 * @param program the linked OpenGL program, the device's from now on
	 * @param label name for the debug tools
	 * @return the program
	 */
	public static ShaderProgram adoptProgram(final GlDevice device, final int program, final String label) {
		GlInterop.requireOpenGl();
		Objects.requireNonNull(label, "label");
		device.guard().require("GlInterop.adoptProgram");
		if (program <= 0 || !GL20C.glIsProgram(program)) {
			throw new IllegalArgumentException("GlInterop.adoptProgram: " + program + " is not a program");
		}
		return device.adoptProgram(program, label);
	}

	/**
	 * The OpenGL name of a program of the API, for the facade ({@code OpenGL.programUse}).
	 * @param program a program of a {@link GlDevice}
	 * @return its name
	 */
	public static int glName(final ShaderProgram program) {
		FacadeMode.check();
		Objects.requireNonNull(program, "program");
		deviceOf(program).guard().require("GlInterop.glName");
		if (program.isDestroyed()) {
			throw new IllegalStateException("GlInterop.glName: '" + program.label() + "' is destroyed");
		}
		return ((GlProgram) program).name();
	}

	/**
	 * A vertex array for the facade, whose attributes follow a layout of the API: the facade binds it and draws the
	 * buffers of the device bound into it ({@link FacadeVertexArray#vertexBuffer}).
	 * @param device the device
	 * @param layout the attributes and the bindings they read
	 * @param enableAttributes true to enable the attributes now; false leaves them to the facade, which enables those it
	 *            draws on the bound vertex array (glEnableVertexAttribArray), as ResourceVirtualArrayObject does
	 * @param label name for the debug tools
	 * @return the vertex array, an object of the device
	 */
	public static FacadeVertexArray vertexArray(final GlDevice device, final VertexLayout layout, final boolean enableAttributes,
			final String label) {
		GlInterop.requireOpenGl();
		Objects.requireNonNull(layout, "layout");
		Objects.requireNonNull(label, "label");
		device.guard().require("GlInterop.vertexArray");
		return device.facadeVertexArray(layout, enableAttributes, label);
	}

	/**
	 * The check at the top of an entry that calls OpenGL: the objects of the device exist under OpenGL only.
	 * @throws IllegalStateException under the null backend (no OpenGL device, nothing to call), and under an API the facade
	 *             cannot run on
	 */
	private static void requireOpenGl() {
		if (!FacadeMode.callsGl()) {
			throw new IllegalStateException("GlInterop: the null backend has no OpenGL device, no OpenGL object to reach");
		}
	}

	private static GlDevice deviceOf(final Object object) {
		if (!(object instanceof final GlObject own)) {
			throw new IllegalArgumentException(object + " is not an object of an OpenGL device");
		}
		return own.owner();
	}

	/**
	 * The OpenGL name of a texture of the API, for the facade.
	 * @param texture a texture of a {@link GlDevice}, a texture object (not a renderbuffer: a target alone)
	 * @return its name
	 */
	public static int glName(final GpuTexture texture) {
		FacadeMode.check();
		Objects.requireNonNull(texture, "texture");
		deviceOf(texture).guard().require("GlInterop.glName");
		final GlTexture own = (GlTexture) texture;
		if (own.isWindow() || own.isRenderbuffer()) {
			throw new IllegalArgumentException("GlInterop.glName: '" + texture.label() + "' is not a texture object the facade can sample");
		}
		if (own.isDestroyed()) {
			throw new IllegalStateException("GlInterop.glName: '" + texture.label() + "' is destroyed");
		}
		return own.name();
	}

	/**
	 * The OpenGL name of a texture of the API, for the facade, which samples it without a sampler: the texture gets the
	 * parameters of {@code sampler} (filters, wraps, comparison).
	 * @param texture a texture of a {@link GlDevice}
	 * @param sampler how the facade samples it
	 * @return its name
	 */
	public static int glName(final GpuTexture texture, final SamplerDesc sampler) {
		GlInterop.requireOpenGl();
		final int name = GlInterop.glName(texture);
		final GlDevice device = deviceOf(texture);
		device.samplerParameters(sampler, new GlDevice.SamplerParameters() {
			@Override
			public void set(final int parameter, final int value) {
				GL45C.glTextureParameteri(name, parameter, value);
			}

			@Override
			public void set(final int parameter, final float value) {
				GL45C.glTextureParameterf(name, parameter, value);
			}

			@Override
			public void set(final int parameter, final float[] value) {
				GL45C.glTextureParameterfv(name, parameter, value);
			}
		});
		return name;
	}

	/**
	 * Replace a region of a texture of the API the way the facade does ({@code glTexSubImage2D}): at once, seen by the
	 * next draw, any number of times in a frame. The upload rule of the API (RENDER_API.md section 2.2, which keeps GL and
	 * Vulkan drawing the same) is not checked: it is for the textures the facade's resources ({@code ResourceTexture2}...)
	 * make on the device and change between their facade draws, until their callers move to the API (R4). The state of
	 * the facade is left as it was (the unpack alignment is put back when a row needs another one).
	 * @param texture a texture of a {@link GlDevice} (not a renderbuffer, not the window)
	 * @param region the texels written, rows tightly packed, row 0 first, in the format of the texture
	 * @param pixels the pixels, at least the size of the region
	 */
	public static void uploadForFacade(final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		GlInterop.requireOpenGl();
		Objects.requireNonNull(region, "region");
		Objects.requireNonNull(pixels, "pixels");
		final int name = GlInterop.glName(texture);
		final GlTexture own = (GlTexture) texture;
		final TextureDesc desc = own.desc();
		if (region.mipLevel() < 0 || region.mipLevel() >= desc.levelCount() || region.layer() < 0 || region.layer() >= desc.layers()
				|| region.x() < 0 || region.y() < 0 || region.width() <= 0 || region.height() <= 0
				|| region.x() + region.width() > desc.levelWidth(region.mipLevel())
				|| region.y() + region.height() > desc.levelHeight(region.mipLevel())) {
			throw new IllegalArgumentException("GlInterop.uploadForFacade: the region " + region + " is out of '" + desc.label() + "'");
		}
		final long rowBytes = (long) region.width() * desc.format().bytesPerPixel();
		if (pixels.byteSize() < rowBytes * region.height()) {
			throw new IllegalArgumentException("GlInterop.uploadForFacade: " + pixels.byteSize() + " bytes for a region of "
					+ rowBytes * region.height());
		}
		final GlFormats.PixelFormat format = GlFormats.pixelFormat(desc.format());
		final GlStateCache cache = own.owner().cache();
		// the alignment in force (OpenGL's 4 when nobody set one) fits a row of 4-byte pixels; another row gets 1, then it goes back
		final int alignment = cache.unpackAlignment() < 0 ? 4 : cache.unpackAlignment();
		final boolean realign = rowBytes % alignment != 0;
		if (realign) {
			GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, 1);
		}
		try {
			GlDevice.withAddress(pixels, address -> {
				switch (desc.kind()) {
				case TEXTURE_2D -> GL45C.nglTextureSubImage2D(name, region.mipLevel(), region.x(), region.y(), region.width(), region.height(),
						format.format(), format.type(), address);
				case TEXTURE_2D_ARRAY, CUBE -> GL45C.nglTextureSubImage3D(name, region.mipLevel(), region.x(), region.y(), region.layer(),
						region.width(), region.height(), 1, format.format(), format.type(), address);
				}
			});
		} finally {
			if (realign) {
				GL11C.glPixelStorei(GL11C.GL_UNPACK_ALIGNMENT, alignment);
			}
		}
	}

	/**
	 * The size a buffer made to be updated in place gets for {@code bytes} of data: the next power of two (at least 64), so
	 * that an update that grows a little still fits.
	 * @param bytes size of the data
	 * @return the size of the buffer, at least {@code bytes}
	 */
	public static long capacityFor(final long bytes) {
		FacadeMode.check();
		if (bytes <= 64) {
			return 64;
		}
		final long power = Long.highestOneBit(bytes - 1) << 1;
		return power > 0 ? power : bytes;
	}

	/**
	 * Tell if {@link #uploadBufferForFacade} can replace the content of a buffer with {@code bytes} bytes: it is a DYNAMIC
	 * buffer (made for updates), alive, and big enough.
	 * @param buffer the buffer, null for none
	 * @param bytes size of the new content
	 * @return true when the content can be updated in place
	 */
	public static boolean fitsInPlace(final GpuBuffer buffer, final long bytes) {
		FacadeMode.check();
		return buffer != null && !buffer.isDestroyed() && buffer.desc().update() == BufferUpdate.DYNAMIC && bytes <= buffer.desc().size();
	}

	/**
	 * Replace the start of a DYNAMIC buffer the way the facade does ({@code glBufferSubData}): at once, any number of times
	 * in a frame, the driver keeps what a draw already submitted reading the old content. The upload rule of the API (once
	 * per frame, never after a draw, RENDER_API.md section 2.2) is not checked: it is for the buffers the facade's resources
	 * ({@code VertexArray}, {@code ResourceVirtualArrayObject}...) make on the device and update between their facade draws,
	 * until their callers move to the API (R4). The array buffer binding of the facade is left as it was.
	 * @param buffer a DYNAMIC buffer of a {@link GlDevice}, not the ring
	 * @param data the new content, from the start of the buffer, at most its size
	 */
	public static void uploadBufferForFacade(final GpuBuffer buffer, final MemorySegment data) {
		GlInterop.requireOpenGl();
		Objects.requireNonNull(data, "data");
		final int name = GlInterop.glName(buffer);
		if (buffer.desc().update() != BufferUpdate.DYNAMIC || ((GlBuffer) buffer).isRing()) {
			throw new IllegalArgumentException("GlInterop.uploadBufferForFacade: '" + buffer.label() + "' is not a DYNAMIC buffer made for updates");
		}
		if (data.byteSize() > buffer.desc().size()) {
			throw new IllegalArgumentException("GlInterop.uploadBufferForFacade: " + data.byteSize() + " bytes go past '" + buffer.label() + "' ("
					+ buffer.desc().size() + ")");
		}
		if (data.byteSize() > 0) {
			GlDevice.withAddress(data, address -> GL45C.nglNamedBufferSubData(name, 0L, data.byteSize(), address));
		}
	}

	/**
	 * The OpenGL name of a buffer of the API, for the facade.
	 * @param buffer a buffer of a {@link GlDevice}
	 * @return its name
	 */
	public static int glName(final GpuBuffer buffer) {
		FacadeMode.check();
		Objects.requireNonNull(buffer, "buffer");
		deviceOf(buffer).guard().require("GlInterop.glName");
		if (buffer.isDestroyed()) {
			throw new IllegalStateException("GlInterop.glName: '" + buffer.label() + "' is destroyed");
		}
		return ((GlBuffer) buffer).name();
	}

	/**
	 * A texture made by the facade, for the API to sample: the facade keeps it (destroyLater does not delete it, the
	 * facade does, after the frames that sample it).
	 * @param device the device
	 * @param name the OpenGL texture name
	 * @param desc what it is: kind, format, size, levels (checked against OpenGL)
	 * @return the texture of the API
	 */
	public static GpuTexture wrap(final GlDevice device, final int name, final TextureDesc desc) {
		GlInterop.requireOpenGl();
		Objects.requireNonNull(desc, "desc");
		device.guard().require("GlInterop.wrap");
		if (name <= 0 || !GL11C.glIsTexture(name)) {
			throw new IllegalArgumentException("GlInterop.wrap: " + name + " is not a texture");
		}
		final int width = GL45C.glGetTextureLevelParameteri(name, 0, GL11C.GL_TEXTURE_WIDTH);
		final int height = GL45C.glGetTextureLevelParameteri(name, 0, GL11C.GL_TEXTURE_HEIGHT);
		if (width != desc.width() || height != desc.height()) {
			throw new IllegalArgumentException("GlInterop.wrap: texture " + name + " is " + width + "x" + height + ", not " + desc.width() + "x"
					+ desc.height());
		}
		return device.adopt(new GlTexture(device, desc, name, GlFormats.target(desc.kind()), false, true));
	}

	/**
	 * The framebuffer the facade bound, for a pass of the API in {@code LOAD}/{@code STORE} (a migrated caller, the sky,
	 * draws into the framebuffer the scene bound). Its views belong to that framebuffer: a pass binds it, and refuses to mix
	 * them with textures of the device. The framebuffer, the viewport and the scissor come from the state tracker.
	 * @param device the device
	 * @return the framebuffer, its size, samples, viewport, scissor and views
	 */
	public static Target currentTarget(final GlDevice device) {
		GlInterop.requireOpenGl();
		device.guard().require("GlInterop.currentTarget");
		final GlState tracker = device.cache().tracker();
		final int framebuffer = tracker.getDrawFramebuffer();
		final org.atriasoft.gale.backend3d.PixelRect set = tracker.getViewport();
		final org.atriasoft.gale.backend3d.PixelRect box = tracker.getScissor();
		final boolean scissorTest = tracker.isEnabled(Flag.flag_scissorTest);
		final PixelRect scissor = box == null ? null : new PixelRect(box.x(), box.y(), box.width(), box.height());
		if (framebuffer == 0) {
			final WindowTarget window = device.window();
			final PixelRect viewport = set == null ? new PixelRect(0, 0, window.width(), window.height())
					: new PixelRect(set.x(), set.y(), set.width(), set.height());
			return new Target(0, window.width(), window.height(), window.samples(), viewport, scissorTest, scissor, window.color(), window.depth());
		}
		// read from OpenGL once, then kept until the facade changes the framebuffer or what it holds (checked at each call in debug)
		final ForeignTargets.Attachments attachments = device.foreignTargets().get(framebuffer, name -> GlInterop.attachments(device, name),
				device.checksCreations());
		final TextureView any = attachments.color() != null ? attachments.color() : attachments.depth();
		if (any == null) {
			throw new IllegalStateException("GlInterop.currentTarget: framebuffer " + framebuffer + " has no colour nor depth");
		}
		final TextureDesc desc = any.texture().desc();
		final PixelRect viewport = set == null ? new PixelRect(0, 0, desc.width(), desc.height())
				: new PixelRect(set.x(), set.y(), set.width(), set.height());
		return new Target(framebuffer, desc.width(), desc.height(), desc.samples(), viewport, scissorTest, scissor, attachments.color(),
				attachments.depth());
	}

	/** The colour 0 and the depth of a framebuffer the device does not own, read from OpenGL. */
	private static ForeignTargets.Attachments attachments(final GlDevice device, final int framebuffer) {
		final int colorType = GlInterop.attached(framebuffer, GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
		final int depthType = GlInterop.attached(framebuffer, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
		final int colorName = colorType == GL11C.GL_NONE ? 0
				: GlInterop.attached(framebuffer, GL30C.GL_COLOR_ATTACHMENT0, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
		final int depthName = depthType == GL11C.GL_NONE ? 0
				: GlInterop.attached(framebuffer, GL30C.GL_DEPTH_ATTACHMENT, GL30C.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
		final TextureView color = colorType == GL11C.GL_NONE ? null
				: attachment(device, framebuffer, GL30C.GL_COLOR_ATTACHMENT0, colorName, colorType == GL30C.GL_RENDERBUFFER, TextureUsage.COLOR_TARGET);
		final TextureView depth = depthType == GL11C.GL_NONE ? null
				: attachment(device, framebuffer, GL30C.GL_DEPTH_ATTACHMENT, depthName, depthType == GL30C.GL_RENDERBUFFER, TextureUsage.DEPTH_TARGET);
		return new ForeignTargets.Attachments(colorName, colorType == GL30C.GL_RENDERBUFFER, color, depthName, depthType == GL30C.GL_RENDERBUFFER,
				depth);
	}

	private static int attached(final int framebuffer, final int point, final int parameter) {
		return GL45C.glGetNamedFramebufferAttachmentParameteri(framebuffer, point, parameter);
	}

	private static TextureView attachment(final GlDevice device, final int framebuffer, final int point, final int name,
			final boolean renderbuffer, final TextureUsage usage) {
		final int width;
		final int height;
		final int samples;
		final int internalFormat;
		if (renderbuffer) {
			width = GL45C.glGetNamedRenderbufferParameteri(name, GL30C.GL_RENDERBUFFER_WIDTH);
			height = GL45C.glGetNamedRenderbufferParameteri(name, GL30C.GL_RENDERBUFFER_HEIGHT);
			samples = GL45C.glGetNamedRenderbufferParameteri(name, GL30C.GL_RENDERBUFFER_SAMPLES);
			internalFormat = GL45C.glGetNamedRenderbufferParameteri(name, GL30C.GL_RENDERBUFFER_INTERNAL_FORMAT);
		} else {
			final int level = GL45C.glGetNamedFramebufferAttachmentParameteri(framebuffer, point, GL30C.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
			width = GL45C.glGetTextureLevelParameteri(name, level, GL11C.GL_TEXTURE_WIDTH);
			height = GL45C.glGetTextureLevelParameteri(name, level, GL11C.GL_TEXTURE_HEIGHT);
			samples = GL45C.glGetTextureLevelParameteri(name, level, GL32C.GL_TEXTURE_SAMPLES);
			internalFormat = GL45C.glGetTextureLevelParameteri(name, level, GL11C.GL_TEXTURE_INTERNAL_FORMAT);
		}
		final TextureFormat format = GlFormats.fromInternalFormat(internalFormat);
		if (format == null) {
			throw new RenderException("GlInterop.currentTarget", "framebuffer " + framebuffer + ": the internal format 0x"
					+ Integer.toHexString(internalFormat) + " of its attachment has no format in the API", "");
		}
		final TextureDesc desc = new TextureDesc("facade." + framebuffer + (usage == TextureUsage.COLOR_TARGET ? ".color" : ".depth"),
				TextureKind.TEXTURE_2D, format, width, height, 1, 1, Math.max(1, samples), EnumSet.of(usage));
		return TextureView.of(new GlTexture(device, desc, framebuffer));
	}
}
