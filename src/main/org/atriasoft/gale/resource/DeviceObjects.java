package org.atriasoft.gale.resource;

import java.lang.foreign.MemorySegment;

import org.atriasoft.gale.render.GpuObject;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;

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
	 * {@link GlInterop#uploadForFacade}), elsewhere through the device.
	 * @param device the device that made the texture
	 * @param texture the texture
	 * @param region the texels written
	 * @param pixels the pixels, rows tightly packed
	 */
	static void upload(final RenderDevice device, final GpuTexture texture, final TextureRegion region, final MemorySegment pixels) {
		if (device instanceof GlDevice) {
			GlInterop.uploadForFacade(texture, region, pixels);
		} else {
			device.upload(texture, region, pixels);
		}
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
