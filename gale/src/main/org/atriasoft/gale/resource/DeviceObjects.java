package org.atriasoft.gale.resource;

import java.lang.foreign.MemorySegment;
import java.util.EnumSet;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.ImmediateUploads;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.TextureRegion;

/**
 * What the resources of gale need from the render device, in one place (RENDER_API.md section 8, lot R2.6): they make
 * their objects with the device of the context and give them back through its deferred destruction. On a device that offers
 * {@link ImmediateUploads} (the OpenGL one, lot R4.6h) their uploads are immediate; a device of another backend (Vulkan, the null
 * one of the tests) takes them through its own {@code upload}.
 */
final class DeviceObjects {
	private DeviceObjects() {
	}

	/**
	 * The device of the context.
	 * @return the device, null when there is none (no OpenGL context yet, the application closing, a test)
	 */
	static RenderDevice device() {
		return Resource.getManager().getRenderDevice();
	}

	/**
	 * Replace a region of a texture: at once, any number of times in a frame, on a device that offers it
	 * ({@link ImmediateUploads#uploadTextureNow}, OpenGL), elsewhere through the device.
	 * @param device the device that made the texture
	 * @param texture the texture
	 * @param region the texels written
	 * @param pixels the pixels, rows tightly packed
	 */
	static void upload(final RenderDevice device, final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		if (device instanceof final ImmediateUploads immediate) {
			immediate.uploadTextureNow(texture, region, pixels);
		} else {
			device.upload(texture, region, pixels);
		}
	}

	/**
	 * A buffer of the device holding the data of a resource: floats (a
	 * {@code Vector2f} gives x, y; a {@code Vector3f} x, y, z; a {@code Color} r, g, b, a) or the bits of integers. STATIC,
	 * of the size of the data; with {@code updatable}, on a device of {@link ImmediateUploads} (OpenGL), a DYNAMIC buffer with
	 * headroom that {@link #update} fills again in place.
	 * @param device the device
	 * @param label name for the debug tools
	 * @param data a float[], int[], Vector2f[], Vector3f[] or Color[]
	 * @param usage what the buffer is for
	 * @param updatable true when the content is going to change: the buffer is made to be updated in place (a device of
	 *        {@link ImmediateUploads} only)
	 * @return the buffer, null when the data is empty or of another type (journaled)
	 */
	static GpuBuffer buffer(final RenderDevice device, final String label, final Object data, final BufferUsage usage, final boolean updatable) {
		return DeviceObjects.buffer(device, label, DeviceObjects.content(data), usage, updatable);
	}

	/**
	 * A buffer of the device holding {@code content} (see {@link #buffer(RenderDevice, String, Object, BufferUsage, boolean)}).
	 * @param device the device
	 * @param label name for the debug tools
	 * @param content the bytes, null for none
	 * @param usage what the buffer is for
	 * @param updatable true when the content is going to change (a device of {@link ImmediateUploads} only)
	 * @return the buffer, null when the content is empty
	 */
	static GpuBuffer buffer(final RenderDevice device, final String label, final MemorySegment content, final BufferUsage usage,
			final boolean updatable) {
		if (content == null || content.byteSize() == 0) {
			return null;
		}
		if (updatable && device instanceof final ImmediateUploads immediate) {
			return device.createBuffer(
					new BufferDesc(label, immediate.updatableBufferSize(content.byteSize()), EnumSet.of(usage), BufferUpdate.DYNAMIC), content);
		}
		return device.createBuffer(new BufferDesc(label, content.byteSize(), EnumSet.of(usage), BufferUpdate.STATIC), content);
	}

	/**
	 * Tell if {@code content} can replace the content of {@code current} in place: on a device of {@link ImmediateUploads}
	 * (OpenGL), a buffer made updatable and big enough (then {@link #update}: no new buffer, as {@code glBufferSubData}).
	 * @param device the device
	 * @param current the buffer held, null for none
	 * @param content the new content, null for none
	 * @return true when {@link #update} can be used
	 */
	static boolean fitsInPlace(final RenderDevice device, final GpuBuffer current, final MemorySegment content) {
		return content != null && content.byteSize() > 0 && device instanceof final ImmediateUploads immediate
				&& immediate.fitsInPlace(current, content.byteSize());
	}

	/**
	 * Replace the content of a buffer that {@link #fitsInPlace}.
	 * @param device the device that made the buffer, one of {@link ImmediateUploads}
	 * @param buffer the buffer
	 * @param content the new content
	 */
	static void update(final RenderDevice device, final GpuBuffer buffer, final MemorySegment content) {
		((ImmediateUploads) device).uploadBufferNow(buffer, content);
	}

	/**
	 * The bytes sent to the device for the data of a resource.
	 * @param data a float[], int[], Vector2f[], Vector3f[] or Color[]; null is an empty stream
	 * @return the content, null for no data (silently) or another type (journaled)
	 */
	static MemorySegment content(final Object data) {
		if (data instanceof final float[] floats) {
			return MemorySegment.ofArray(floats);
		}
		if (data instanceof final int[] ints) {
			return MemorySegment.ofArray(ints);
		}
		if (data instanceof final Vector2f[] vectors) {
			final float[] out = new float[vectors.length * 2];
			for (int iii = 0; iii < vectors.length; iii++) {
				out[iii * 2] = vectors[iii].x();
				out[iii * 2 + 1] = vectors[iii].y();
			}
			return MemorySegment.ofArray(out);
		}
		if (data instanceof final Vector3f[] vectors) {
			final float[] out = new float[vectors.length * 3];
			for (int iii = 0; iii < vectors.length; iii++) {
				out[iii * 3] = vectors[iii].x();
				out[iii * 3 + 1] = vectors[iii].y();
				out[iii * 3 + 2] = vectors[iii].z();
			}
			return MemorySegment.ofArray(out);
		}
		if (data instanceof final Color[] colors) {
			final float[] out = new float[colors.length * 4];
			for (int iii = 0; iii < colors.length; iii++) {
				out[iii * 4] = colors[iii].r();
				out[iii * 4 + 1] = colors[iii].g();
				out[iii * 4 + 2] = colors[iii].b();
				out[iii * 4 + 3] = colors[iii].a();
			}
			return MemorySegment.ofArray(out);
		}
		if (data != null) {
			Resource.LOGGER.error("Not managed VBO model: {}", data.getClass().getCanonicalName());
		}
		return null;
	}

	/**
	 * Give an object back to the device that made it: destroyed once the frames in flight are over. Any thread. Nothing for
	 * null, nor for an object the device destroyed already (a lost context abandons them all).
	 * @param owner the device that made it, null for none
	 * @param object the object, null for none
	 */
	static void destroy(final RenderDevice owner, final GpuObject object) {
		if (owner != null && object != null && !object.isDestroyed()) {
			owner.destroyLater(object);
		}
	}
}
