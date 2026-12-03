/** @file
 * @author Edouard DUPIN
 * @copyright 2011, Edouard DUPIN, all right reserved
 * @license MPL v2.0 (see license file)
 */
package org.atriasoft.gale.resource;

import java.lang.foreign.MemorySegment;
import java.util.Arrays;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ResourceVirtualBufferObject is a specific resources for opengl, this load the data directly in the graphic card ad keep these inside:
 * one buffer of the render device per slot: STATIC at the first update, then (OpenGL device) DYNAMIC with headroom, written
 * in place by the updates that fit ({@code glBufferSubData}) and made again by those that do not; the buffers replaced,
 * and all of them when the resource is released, go back to the device once the frames in flight are over. The facade reads them by their OpenGL names ({@link #getOpenGlId(int)}).
 */
public class ResourceVirtualBufferObject extends Resource {
	static final Logger LOGGER = LoggerFactory.getLogger(ResourceVirtualBufferObject.class);

	public static ResourceVirtualBufferObject create(final int count) {
		return new ResourceVirtualBufferObject(count);
	}

	private boolean exist = false; //!< This data is available in the Graphic card
	private final int[] vbo; //!< openGl ID of this VBO
	/** The buffers of the device, by slot; null for a slot never sent. */
	private final GpuBuffer[] buffers;
	/** The device that made {@link #buffers}, the one they go back to. */
	private RenderDevice objectsDevice = null;
	private final Object[] buffer; //!< data that is available in the VBO system ...

	/**
	 * Constructor of this VBO.
	 * @param accesMode Access mode : ???
	 */
	protected ResourceVirtualBufferObject(final int number) {
		this.vbo = new int[number]; // 0
		this.buffers = new GpuBuffer[number];
		this.buffer = new Object[number];
		LOGGER.debug("OGL: load VBO count=\"{}\"", number);
		this.resourceLevel = 3;
	}

	public int bufferSize(final int vboidcoord) {
		if (this.buffer[vboidcoord] != null) {
			// select the buffer to set data inside it ...
			if (this.buffer[vboidcoord] instanceof float[]) {
				return ((float[]) (this.buffer[vboidcoord])).length;
			}
			if (this.buffer[vboidcoord] instanceof int[]) {
				return ((int[]) (this.buffer[vboidcoord])).length;
			} else if (this.buffer[vboidcoord] instanceof Vector2f[]) {
				return ((Vector2f[]) (this.buffer[vboidcoord])).length;
			} else if (this.buffer[vboidcoord] instanceof Vector3f[]) {
				return ((Vector3f[]) (this.buffer[vboidcoord])).length;
			} else if (this.buffer[vboidcoord] instanceof Color[]) {
				return ((Color[]) (this.buffer[vboidcoord])).length;
			} else {
				LOGGER.error("Not managed VBO model: {}", this.buffer[vboidcoord].getClass().getCanonicalName());
			}
		}
		return 0;
	}

	/**
	 * Delete the buffers of the graphic card (called when the resource is released).
	 */
	@Override
	public void cleanUp() {
		removeContext();
	}

	/**
	 * clear buffers
	 */
	public void clear() {
		LOGGER.trace(" Clear: [{}] '{}' (size={})", getId(), getName(), this.buffer.length);
		// DO not clear the this.vbo indexed in the graphic cards ...
		Arrays.fill(this.buffer, null);
	}

	/**
	 * Send the data to the graphic card.
	 */
	public synchronized void flush() {
		// request to the manager to be call at the next update ...
		Resource.getManager().update(this);
		LOGGER.trace("Request flush of VBO: [{}] '{}'", getId(), getName());
	}

	public int getElementSize(final int index) {
		if (this.buffer[index] != null) {
			// select the buffer to set data inside it ...
			if (this.buffer[index] instanceof float[]) {
				return 1;
			}
			if (this.buffer[index] instanceof int[]) {
				return 1;
			} else if (this.buffer[index] instanceof Vector2f[]) {
				return 2;
			} else if (this.buffer[index] instanceof Vector3f[]) {
				return 3;
			} else if (this.buffer[index] instanceof Color[]) {
				return 4;
			} else {
				LOGGER.error("Not managed VBO model: {}", this.buffer[index].getClass().getCanonicalName());
			}
		}
		return 1;
	}

	/**
	 * get the real openGL ID.
	 * @return the Ogl id reference of this VBO, 0 before it was sent
	 * @deprecated an OpenGL name, for the facade: the buffer is an object of the render API ({@link #getBuffer(int)}), its
	 *             name comes from {@code GlInterop.glName(GpuBuffer)}, which goes with the facade at the end of R4.
	 */
	@Deprecated
	public int getOpenGlId(final int id) {
		return this.vbo[id];
	}

	/**
	 * The buffer of the device holding a slot.
	 * @param id the slot
	 * @return the buffer, null before the slot was sent
	 */
	public synchronized GpuBuffer getBuffer(final int id) {
		return this.buffers[id];
	}

	/**
	 * Relode the shader from the file. used when a request of resouces reload is done.
	 * @note this is really usefull when we tested the new themes or shader developpements.
	 */
	@Override
	public synchronized void reload() {
		removeContext();
		updateContext();
	}

	/**
	 * remove the data from the opengl context.
	 */
	@Override
	public synchronized void removeContext() {
		for (final GpuBuffer it : this.buffers) {
			DeviceObjects.destroy(this.objectsDevice, it);
		}
		removeContextToLate();
	}

	/**
	 * Special android spec! It inform us that all context is removed and after notify us...
	 */
	@Override
	public synchronized void removeContextToLate() {
		this.exist = false;
		Arrays.fill(this.vbo, 0);
		Arrays.fill(this.buffers, null);
		this.objectsDevice = null;
	}

	/**
	 * get the data from the graphic card.
	 */
	public void retreiveData() {
		LOGGER.error("TODO ... ");
	}

	public void setVboData(final int vboId, final Color[] data) {
		this.buffer[vboId] = data;
	}

	public void setVboData(final int vboId, final float[] data) {
		this.buffer[vboId] = data;
	}

	public void setVboData(final int vboId, final int[] data) {
		this.buffer[vboId] = data;
	}

	public void setVboData(final int vboId, final Vector2f[] data) {
		this.buffer[vboId] = data;
	}

	public void setVboData(final int vboId, final Vector3f[] data) {
		this.buffer[vboId] = data;
	}

	/**
	 * This load/reload the data in the opengl context, needed when removed previously: a new buffer for each slot that has
	 * data (the one it replaces goes back to the device), the others keep theirs. On OpenGL the state the facade's upload
	 * used to leave stays: no array buffer bound.
	 * @return false when there is no device yet: sent at a later update
	 */
	@Override
	public synchronized boolean updateContext() {
		if (isReleased()) {
			return true;
		}
		final RenderDevice device = DeviceObjects.device();
		if (device == null) {
			LOGGER.trace("VBO [{}] waits for a render device", getId());
			return false;
		}
		LOGGER.trace("updateContext (VBO Start: [{}] '{}' (size={})", getId(), getName(), this.buffer.length);
		if (this.objectsDevice != null && this.objectsDevice != device) {
			removeContext();
		}
		// every new buffer is made before any slot is replaced: a failure gives the new ones back and keeps the old ones
		final MemorySegment[] content = new MemorySegment[this.buffers.length];
		final GpuBuffer[] next = new GpuBuffer[this.buffers.length];
		final boolean[] inPlace = new boolean[this.buffers.length];
		try {
			for (int iii = 0; iii < this.buffers.length; iii++) {
				if (this.buffer[iii] == null) {
					continue;
				}
				content[iii] = DeviceObjects.content(this.buffer[iii]);
				if (DeviceObjects.fitsInPlace(device, this.buffers[iii], content[iii])) {
					// a slot that was updated once is made to be updated again: the new content goes in the old buffer
					inPlace[iii] = true;
					next[iii] = this.buffers[iii];
				} else {
					next[iii] = DeviceObjects.buffer(device, getName() + "." + iii, content[iii], BufferUsage.VERTEX, this.buffers[iii] != null);
				}
			}
			for (int iii = 0; iii < this.buffers.length; iii++) {
				if (inPlace[iii]) {
					DeviceObjects.update(this.buffers[iii], content[iii]);
				}
			}
		} catch (final RuntimeException | Error e) {
			for (int iii = 0; iii < this.buffers.length; iii++) {
				if (!inPlace[iii]) {
					DeviceObjects.destroy(device, next[iii]);
				}
			}
			throw e;
		}
		this.objectsDevice = device;
		this.exist = true;
		for (int iii = 0; iii < this.buffers.length; iii++) {
			if (this.buffer[iii] == null) {
				continue;
			}
			final GpuBuffer previous = this.buffers[iii];
			this.buffers[iii] = next[iii];
			this.vbo[iii] = DeviceObjects.glName(device, this.buffers[iii]);
			LOGGER.trace("VBO    : add [{}]={} OGl_Id={}", getId(), this.buffer[iii].getClass().getCanonicalName(), this.vbo[iii]);
			if (!inPlace[iii]) {
				DeviceObjects.destroy(device, previous);
			}
		}
		if (DeviceObjects.isGl(device)) {
			OpenGL.unbindBuffer();
		}
		LOGGER.trace(" Stop: [{}] '{}'", getId(), getName());
		return true;
	}
}
