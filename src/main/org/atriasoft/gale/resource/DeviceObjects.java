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
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.render.gl.GlUploads;

/**
 * What the resources of gale need from the render device, in one place (RENDER_API.md section 8, lot R2.6): they make
 * their objects with the device of the context and give them back through its deferred destruction. Their callers still
 * draw through the facade (until R4): on the OpenGL device the facade gets the names of these objects and changes them its
 * own way ({@link GlInterop}); a device of another backend (the null one of the tests) makes the same objects, and nothing
 * is asked of the facade.
 */
@SuppressWarnings("deprecation")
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
	 * Tell if the facade draws with the objects of the device: the OpenGL device.
	 * @param device the device
	 * @return true for the OpenGL device
	 */
	static boolean isGl(final RenderDevice device) {
		return device instanceof GlDevice;
	}

	/**
	 * The OpenGL name of a texture the facade samples, which gets the parameters of {@code sampler} (the facade has no sampler).
	 * @param device the device that made the texture
	 * @param texture the texture
	 * @param sampler how the facade samples it
	 * @return the name, -1 on a device without OpenGL (no facade there)
	 */
	static int glName(final RenderDevice device, final GpuTexture texture, final SamplerDesc sampler) {
		if (device instanceof GlDevice) {
			return GlInterop.glName(texture, sampler);
		}
		return -1;
	}

	/**
	 * Replace a region of a texture: on OpenGL the facade's way (at once, any number of times in a frame:
	 * {@link GlUploads#uploadTexture}), elsewhere through the device.
	 * @param device the device that made the texture
	 * @param texture the texture
	 * @param region the texels written
	 * @param pixels the pixels, rows tightly packed
	 */
	static void upload(final RenderDevice device, final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		if (device instanceof GlDevice) {
			GlUploads.uploadTexture(texture, region, pixels);
		} else {
			device.upload(texture, region, pixels);
		}
	}

	/**
	 * The OpenGL name of a buffer, for the facade.
	 * @param device the device that made the buffer
	 * @param buffer the buffer, null for none
	 * @return the name, 0 for none or on a device without OpenGL
	 */
	static int glName(final RenderDevice device, final GpuBuffer buffer) {
		if (buffer != null && device instanceof GlDevice) {
			return GlInterop.glName(buffer);
		}
		return 0;
	}

	/**
	 * A vertex array the facade binds, on the OpenGL device.
	 * @param device the device
	 * @param layout the attributes and their bindings
	 * @param enableAttributes true to enable the attributes now, false to leave it to the facade
	 * @param label name for the debug tools
	 * @return the vertex array, null on a device without OpenGL (no facade there)
	 */
	static GlInterop.FacadeVertexArray vertexArray(final RenderDevice device, final VertexLayout layout, final boolean enableAttributes,
			final String label) {
		if (device instanceof final GlDevice glDevice) {
			return GlInterop.vertexArray(glDevice, layout, enableAttributes, label);
		}
		return null;
	}

	/**
	 * A buffer of the device holding the data of a facade resource, as {@code OpenGL.bufferData} sent it: floats (a
	 * {@code Vector2f} gives x, y; a {@code Vector3f} x, y, z; a {@code Color} r, g, b, a) or the bits of integers. STATIC,
	 * of the size of the data; on the OpenGL device with {@code updatable}, a DYNAMIC buffer with headroom that
	 * {@link #update} fills again in place.
	 * @param device the device
	 * @param label name for the debug tools
	 * @param data a float[], int[], Vector2f[], Vector3f[] or Color[]
	 * @param usage what the buffer is for
	 * @param updatable true when the content is going to change: the buffer is made to be updated in place (OpenGL device only)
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
	 * @param updatable true when the content is going to change (OpenGL device only)
	 * @return the buffer, null when the content is empty
	 */
	static GpuBuffer buffer(final RenderDevice device, final String label, final MemorySegment content, final BufferUsage usage,
			final boolean updatable) {
		if (content == null || content.byteSize() == 0) {
			return null;
		}
		if (updatable && isGl(device)) {
			return device.createBuffer(new BufferDesc(label, GlUploads.capacityFor(content.byteSize()), EnumSet.of(usage), BufferUpdate.DYNAMIC),
					content);
		}
		return device.createBuffer(new BufferDesc(label, content.byteSize(), EnumSet.of(usage), BufferUpdate.STATIC), content);
	}

	/**
	 * Tell if {@code content} can replace the content of {@code current} in place: on the OpenGL device, a buffer made
	 * updatable and big enough (then {@link #update}: no new buffer, as {@code glBufferSubData}).
	 * @param device the device
	 * @param current the buffer held, null for none
	 * @param content the new content, null for none
	 * @return true when {@link #update} can be used
	 */
	static boolean fitsInPlace(final RenderDevice device, final GpuBuffer current, final MemorySegment content) {
		return content != null && content.byteSize() > 0 && isGl(device) && GlUploads.fitsInPlace(current, content.byteSize());
	}

	/**
	 * Replace the content of a buffer that {@link #fitsInPlace}.
	 * @param buffer the buffer
	 * @param content the new content
	 */
	static void update(final GpuBuffer buffer, final MemorySegment content) {
		GlUploads.uploadBuffer(buffer, content);
	}

	/**
	 * The bytes {@code OpenGL.bufferData} sends for the data of a facade resource.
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
	 * A program the facade linked, as a program of the OpenGL device, which deletes it from now on.
	 * @param device the device
	 * @param program the linked OpenGL program
	 * @param label name for the debug tools
	 * @return the program of the device
	 */
	static ShaderProgram adoptProgram(final GlDevice device, final int program, final String label) {
		return GlInterop.adoptProgram(device, program, label);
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
