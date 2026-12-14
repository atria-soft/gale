package org.atriasoft.gale.render.gl;

import java.lang.foreign.MemorySegment;
import java.util.Objects;

import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.gl.ffi.GlFunctions;

/**
 * The immediate uploads of gale's resources on the OpenGL device (lot R4.6h): a {@code ResourceTexture2}, a cube map or a
 * {@code ResourceVirtualArrayObject} that the resource manager sends at its update changes the texture or the buffer it made
 * on the device at once, any number of times in a frame, the way {@code glTexSubImage2D} and {@code glBufferSubData} do, and
 * not through the upload rule of the render API ({@link org.atriasoft.gale.render.RenderDevice#upload}: once per frame, never
 * after a draw). The resources are updated by the manager between the frames and at the start of one, from the images and the
 * arrays their callers set whenever they like; the rule belongs to the callers that draw through the API and know their frame.
 * Render thread only. Under another backend the resources use the upload of the device.
 */
public final class GlUploads {
	private GlUploads() {
	}

	/**
	 * Replace a region of a texture of the device: at once, seen by the next draw, any number of times in a frame. The upload rule
	 * of the API is not checked.
	 * @param texture a texture of a {@link GlDevice} (not a renderbuffer, not the window)
	 * @param region the texels written, rows tightly packed, row 0 first, in the format of the texture
	 * @param pixels the pixels, at least the size of the region
	 */
	public static void uploadTexture(final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		Objects.requireNonNull(region, "region");
		Objects.requireNonNull(pixels, "pixels");
		final GlTexture own = GlUploads.live(texture);
		final TextureDesc desc = own.desc();
		if (region.mipLevel() < 0 || region.mipLevel() >= desc.levelCount() || region.layer() < 0 || region.layer() >= desc.layers()
				|| region.x() < 0 || region.y() < 0 || region.width() <= 0 || region.height() <= 0
				|| region.x() + region.width() > desc.levelWidth(region.mipLevel())
				|| region.y() + region.height() > desc.levelHeight(region.mipLevel())) {
			throw new IllegalArgumentException("GlUploads.uploadTexture: the region " + region + " is out of '" + desc.label() + "'");
		}
		final long rowBytes = (long) region.width() * desc.format().bytesPerPixel();
		if (pixels.byteSize() < rowBytes * region.height()) {
			throw new IllegalArgumentException("GlUploads.uploadTexture: " + pixels.byteSize() + " bytes for a region of " + rowBytes * region.height());
		}
		final GlFormats.PixelFormat format = GlFormats.pixelFormat(desc.format());
		// the rows are tightly packed: the alignment is 1, written only when the cache does not know it already
		own.owner().cache().unpackAlignment(1, own.owner().writer());
		final int name = own.name();
		final GlFunctions gl = own.owner().api().gl;
		GlDevice.withNative(pixels, data -> {
			switch (desc.kind()) {
			case TEXTURE_2D -> gl.glTextureSubImage2D(name, region.mipLevel(), region.x(), region.y(), region.width(), region.height(),
					format.format(), format.type(), data);
			case TEXTURE_2D_ARRAY, CUBE -> gl.glTextureSubImage3D(name, region.mipLevel(), region.x(), region.y(), region.layer(),
					region.width(), region.height(), 1, format.format(), format.type(), data);
			}
		});
	}

	/**
	 * The size a buffer made to be updated in place gets for {@code bytes} of data: the next power of two (at least 64), so that
	 * an update that grows a little still fits.
	 * @param bytes size of the data
	 * @return the size of the buffer, at least {@code bytes}
	 */
	public static long capacityFor(final long bytes) {
		if (bytes <= 64) {
			return 64;
		}
		final long power = Long.highestOneBit(bytes - 1) << 1;
		return power > 0 ? power : bytes;
	}

	/**
	 * Tell if {@link #uploadBuffer} can replace the content of a buffer with {@code bytes} bytes: it is a DYNAMIC buffer (made for
	 * updates), alive, and big enough.
	 * @param buffer the buffer, null for none
	 * @param bytes size of the new content
	 * @return true when the content can be updated in place
	 */
	public static boolean fitsInPlace(final GpuBuffer buffer, final long bytes) {
		return buffer != null && !buffer.isDestroyed() && buffer.desc().update() == BufferUpdate.DYNAMIC && bytes <= buffer.desc().size();
	}

	/**
	 * Replace the start of a DYNAMIC buffer of the device the way {@code glBufferSubData} does: at once, any number of times in a
	 * frame, the driver keeps what a draw already submitted reading the old content. The upload rule of the API (once per frame,
	 * never after a draw) is not checked.
	 * @param buffer a DYNAMIC buffer of a {@link GlDevice}, not the ring
	 * @param data the new content, from the start of the buffer, at most its size
	 */
	public static void uploadBuffer(final GpuBuffer buffer, final MemorySegment data) {
		Objects.requireNonNull(data, "data");
		if (!(buffer instanceof final GlBuffer own)) {
			throw new IllegalArgumentException(buffer + " is not a buffer of an OpenGL device");
		}
		own.owner().guard().require("GlUploads.uploadBuffer");
		if (own.isDestroyed()) {
			throw new IllegalStateException("GlUploads.uploadBuffer: '" + buffer.label() + "' is destroyed");
		}
		if (buffer.desc().update() != BufferUpdate.DYNAMIC || own.isRing()) {
			throw new IllegalArgumentException("GlUploads.uploadBuffer: '" + buffer.label() + "' is not a DYNAMIC buffer made for updates");
		}
		if (data.byteSize() > buffer.desc().size()) {
			throw new IllegalArgumentException("GlUploads.uploadBuffer: " + data.byteSize() + " bytes go past '" + buffer.label() + "' ("
					+ buffer.desc().size() + ")");
		}
		if (data.byteSize() > 0) {
			final int name = own.name();
			final GlFunctions gl = own.owner().api().gl;
			GlDevice.withNative(data, segment -> gl.glNamedBufferSubData(name, 0L, data.byteSize(), segment));
		}
	}

	private static GlTexture live(final GpuTexture texture) {
		Objects.requireNonNull(texture, "texture");
		if (!(texture instanceof final GlTexture own)) {
			throw new IllegalArgumentException(texture + " is not a texture of an OpenGL device");
		}
		own.owner().guard().require("GlUploads.uploadTexture");
		if (own.isWindow() || own.isRenderbuffer()) {
			throw new IllegalArgumentException("GlUploads.uploadTexture: '" + texture.label() + "' is not a texture object");
		}
		if (own.isDestroyed()) {
			throw new IllegalStateException("GlUploads.uploadTexture: '" + texture.label() + "' is destroyed");
		}
		return own;
	}
}
