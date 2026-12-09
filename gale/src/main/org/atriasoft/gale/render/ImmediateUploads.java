package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;

/**
 * The immediate uploads a device offers to gale's resources (lot R4.6h; an interface of the API since R5, so that the resources
 * do not name a backend): a {@code ResourceTexture2}, a cube map or a {@code ResourceVirtualArrayObject} that the resource manager
 * sends changes the texture or the buffer it made at once, any number of times in a frame, the way {@code glTexSubImage2D} and
 * {@code glBufferSubData} do, and not through the upload rule of the render API ({@link RenderDevice#upload}: once per frame,
 * never after a draw). The OpenGL device implements it; a device that does not (Vulkan, the null device) takes the uploads of the
 * resources through its own {@code upload}. Render thread only.
 */
public interface ImmediateUploads {
	/**
	 * Replace a region of a texture of the device: at once, seen by the next draw, any number of times in a frame. The upload rule
	 * of the API is not checked.
	 * @param texture a texture of this device (not a renderbuffer, not the window)
	 * @param region the texels written, rows tightly packed, row 0 first, in the format of the texture
	 * @param pixels the pixels, at least the size of the region
	 */
	void uploadTextureNow(GpuTexture texture, TextureRegion region, MemorySegment pixels);

	/**
	 * The size a buffer made to be updated in place gets for {@code bytes} of data, so that an update that grows a little still
	 * fits.
	 * @param bytes size of the data
	 * @return the size of the buffer, at least {@code bytes}
	 */
	long updatableBufferSize(long bytes);

	/**
	 * Tell if {@link #uploadBufferNow} can replace the content of a buffer with {@code bytes} bytes: a DYNAMIC buffer (made for
	 * updates), alive, and big enough.
	 * @param buffer the buffer, null for none
	 * @param bytes size of the new content
	 * @return true when the content can be updated in place
	 */
	boolean fitsInPlace(GpuBuffer buffer, long bytes);

	/**
	 * Replace the start of a DYNAMIC buffer of the device at once, any number of times in a frame. The upload rule of the API is
	 * not checked.
	 * @param buffer a DYNAMIC buffer of this device, made for updates
	 * @param data the new content, from the start of the buffer, at most its size
	 */
	void uploadBufferNow(GpuBuffer buffer, MemorySegment data);
}
