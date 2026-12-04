package org.atriasoft.gale.resource;

import java.lang.foreign.MemorySegment;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.GlInterop;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL20;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A mesh of up to four separate streams (position, texture coordinate, normal, colour: {@link VertexLayout#SEPARATE_STREAMS})
 * and indices, in buffers of the render device of the context, drawn through the facade with a vertex array of the OpenGL
 * device ({@code GlInterop.vertexArray}). The first update sends STATIC buffers of the size of the data; the next ones (and
 * every one of a dynamic array) make DYNAMIC buffers with headroom (the next power of two), which an update that fits is
 * written into in place ({@code glBufferSubData}, the driver keeps what a submitted draw still reads) rather than
 * made again; one that does not fit makes a new buffer. The buffers an update replaces, and everything when the resource
 * is released, go back to the device once the frames in flight are over.
 */
@SuppressWarnings("deprecation")
public class ResourceVirtualArrayObject extends Resource {
	static final Logger LOGGER = LoggerFactory.getLogger(ResourceVirtualArrayObject.class);
	public static final int INDICE_VBO_POSITIONS = 0;
	public static final int INDICE_VBO_TEXTURE_COORDINATES = 1;
	public static final int INDICE_VBO_NORMALS = 2;
	public static final int INDICE_VBO_COLORS = 3;

	public static int[] convertIntegers(final List<Integer> integers) {
		final int[] ret = new int[integers.size()];
		final Iterator<Integer> iterator = integers.iterator();
		for (int i = 0; i < ret.length; i++) {
			ret[i] = iterator.next().intValue();
		}
		return ret;
	}

	public static ResourceVirtualArrayObject create(
			final float[] positions,
			final float[] colors,
			final float[] textureCoordinates,
			final float[] normals,
			final int[] indices) {
		return new ResourceVirtualArrayObject(positions, colors,
				textureCoordinates, normals, indices, indices.length);
	}

	public static ResourceVirtualArrayObject create(
			final float[] positions,
			final float[] textureCoordinates,
			final float[] normals,
			final int[] indices) {
		return new ResourceVirtualArrayObject(positions, null, textureCoordinates,
				normals, indices, indices.length);
	}

	public static ResourceVirtualArrayObject create(
			final float[] positions,
			final float[] colors,
			final int[] indices) {
		return new ResourceVirtualArrayObject(positions, colors, null, null,
				indices, indices.length);
	}

	public static ResourceVirtualArrayObject create(final float[] positions, final int dimentions) {
		return new ResourceVirtualArrayObject(positions, null, null, null, null,
				positions.length / dimentions);
	}

	public static ResourceVirtualArrayObject createDynamic() {
		return new ResourceVirtualArrayObject();
	}

	public static FloatBuffer storeDataInFloatBuffer(final float[] data) {
		final FloatBuffer buffer = BufferUtils.createFloatBuffer(data.length);
		buffer.put(data);
		buffer.flip();
		return buffer;
	}

	public static IntBuffer storeDataInIntBuffer(final int[] data) {
		final IntBuffer buffer = BufferUtils.createIntBuffer(data.length);
		buffer.put(data);
		buffer.flip();
		return buffer;
	}

	/** The labels of the streams, by attribute location. */
	private static final String[] STREAM_NAMES = { "position", "textureCoordinate", "normal", "colour" };

	private boolean dynamic = false;
	/** The OpenGL name of {@link #vertexArray}, -1 without one. */
	private int vaoID = -1;
	private boolean exist = false; //!< This data is availlable in the Graphic card
	/** The buffers of the streams, by attribute location; null for a stream without data. */
	private final GpuBuffer[] streams = new GpuBuffer[4];
	private GpuBuffer indexBuffer = null;
	/** The indices (or the vertices without indices) the buffers hold, as of the last update. */
	private int sentCount = 0;
	/** The vertex array the facade binds (OpenGL device only). */
	private GlInterop.FacadeVertexArray vertexArray = null;
	/** The device that made the buffers and the vertex array, the one they go back to. */
	private RenderDevice objectsDevice = null;

	Object positions = null;

	Object colors = null;

	Object textureCoordinates = null;

	Object normals = null;

	int[] indices = null;

	int vertexCount = -1;

	protected ResourceVirtualArrayObject() {
		this.resourceLevel = 3;
		this.dynamic = true;
		LOGGER.trace("OGL: load VBO count (dynamic)");
	}

	protected ResourceVirtualArrayObject(final float[] positions, final float[] colors,
			final float[] textureCoordinates, final float[] normals, final int[] indices, final int vertexCount) {
		this.resourceLevel = 3;
		this.positions = positions;
		this.colors = colors;
		this.textureCoordinates = textureCoordinates;
		this.normals = normals;
		this.indices = indices;
		this.vertexCount = vertexCount;
		LOGGER.debug("OGL: load VBO count");
	}

	public void bindForRendering() {
		if (!this.exist || this.vertexArray == null) {
			// no vertex array of the facade on a device other than OpenGL (null backend): nothing to bind, the draws do nothing
			return;
		}
		OpenGL.bindVertexArray(this.vaoID);
		if (this.positions != null) {
			GL20.glEnableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
			//LOGGER.info("unbind POSITION");
		}
		if (this.textureCoordinates != null) {
			GL20.glEnableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_TEXTURE_COORDINATES);
		}
		if (this.normals != null) {
			GL20.glEnableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_NORMALS);
		}
		if (this.colors != null) {
			GL20.glEnableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_COLORS);
		}
	}

	/**
	 * Give the vertex array and its buffers back to the device (called when the resource is released, see
	 * {@link Resource#release()}); deleted once the frames in flight are over.
	 */
	@Override
	public void cleanUp() {
		removeContext();
	}

	/**
	 * clear buffers
	 */
	public void clear() {
		//LOGGER.trace(" Clear: [" + getId() + "] '" + getName() + "' (size=" + buffer.get(0).length + ")");
		this.positions = null;
		this.colors = null;
		this.textureCoordinates = null;
		this.normals = null;
		this.indices = null;
		this.vertexCount = -1;
	}

	/**
	 * Send the data to the graphic card.
	 */
	public void flush() {
		// request to the manager to be call at the next update ...
		Resource.getManager().update(this);
		LOGGER.trace("Request flush of VAO: [{}] '{}'", getId(), getName());
	}

	/**
	 * get the real openGL ID.
	 * @return the OpenGL name of the vertex array the facade binds, -1 until the data was sent
	 * @deprecated an OpenGL name, for the facade: it goes with {@code GlInterop} at the end of R4; the data is in the
	 *             buffers of the render API ({@link #getStreamBuffer(int)}, {@link #getIndexBuffer()}).
	 */
	@Deprecated
	public int getGLID() {
		return this.vaoID;
	}

	/**
	 * The buffer of the device holding a stream.
	 * @param location {@link #INDICE_VBO_POSITIONS}, {@link #INDICE_VBO_TEXTURE_COORDINATES}, {@link #INDICE_VBO_NORMALS} or
	 *            {@link #INDICE_VBO_COLORS}
	 * @return the buffer, null when the stream has no data or nothing was sent yet
	 */
	public synchronized GpuBuffer getStreamBuffer(final int location) {
		return this.streams[location];
	}

	/**
	 * The buffer of the device holding the indices.
	 * @return the buffer, null without indices or before they were sent
	 */
	public synchronized GpuBuffer getIndexBuffer() {
		return this.indexBuffer;
	}

	/**
	 * What a drawer of the render API needs to draw this array: the buffers of the streams, the buffer of the indices, and how many
	 * indices (or vertices without indices) the last update sent. The count is the one of the buffers it describes, not of the
	 * data set since: a mesh being regenerated keeps its previous count until its next update.
	 * @param streams the buffers by attribute location ({@link #INDICE_VBO_POSITIONS}, {@link #INDICE_VBO_TEXTURE_COORDINATES},
	 *            {@link #INDICE_VBO_NORMALS}, {@link #INDICE_VBO_COLORS}); a stream without data is null and is not bound
	 * @param indices the buffer of the indices (32 bit unsigned), null for a draw without indices
	 * @param count indices to draw, or vertices without indices
	 * @param indexed whether the draw takes the indices ({@code indices != null})
	 */
	public record DrawInfo(List<GpuBuffer> streams, GpuBuffer indices, int count, boolean indexed) {
	}

	/**
	 * The buffers and the count of the last update, for a drawer of the render API (they stay valid until the next update of this
	 * array: a draw is recorded in the frame it is asked for, never kept).
	 * @return the description, null until the first update sent the data
	 */
	public synchronized DrawInfo drawInfo() {
		if (this.objectsDevice == null) {
			return null;
		}
		return new DrawInfo(Collections.unmodifiableList(Arrays.asList(this.streams.clone())), this.indexBuffer, this.sentCount,
				this.indexBuffer != null);
	}

	public int getVertexCount() {
		return this.vertexCount;
	}

	/** Send the data again to new buffers (the update of a dynamic array: {@link #updateContext()} calls it). */
	public synchronized void loadAgainToVAO() {
		sendTo(requireDevice());
	}

	/** Send the data (the first update: {@link #updateContext()} calls it). */
	public synchronized void loadToVAO() {
		sendTo(requireDevice());
	}

	private static RenderDevice requireDevice() {
		final RenderDevice device = DeviceObjects.device();
		if (device == null) {
			throw new IllegalStateException("no render device: the data of a vertex array goes to the buffers of the device");
		}
		return device;
	}

	/**
	 * Send the streams and the indices to new buffers of {@code device}, bind them into the vertex array of the facade
	 * (made the first time), then give the buffers they replace back. The replacement is all or nothing: if a buffer cannot
	 * be made, those already made go back to the device and the resource keeps the buffers it had. On OpenGL the state the facade's upload used to leave
	 * stays: no vertex array and no array buffer bound.
	 */
	private void sendTo(final RenderDevice device) {
		LOGGER.trace("push VAO: [{}] '{}'", getId(), getName());
		if (this.objectsDevice != null && this.objectsDevice != device) {
			removeContext();
		}
		// the streams by location, then the indices
		final MemorySegment[] content = { DeviceObjects.content(this.positions), DeviceObjects.content(this.textureCoordinates),
				DeviceObjects.content(this.normals), DeviceObjects.content(this.colors), DeviceObjects.content(this.indices) };
		final GpuBuffer[] held = { this.streams[0], this.streams[1], this.streams[2], this.streams[3], this.indexBuffer };
		final GpuBuffer[] next = new GpuBuffer[held.length];
		final boolean[] inPlace = new boolean[held.length];
		// every new buffer is made before anything is replaced: a failure gives the new ones back and keeps the old ones
		GlInterop.FacadeVertexArray nextVertexArray = this.vertexArray;
		try {
			for (int slot = 0; slot < held.length; slot++) {
				if (DeviceObjects.fitsInPlace(device, held[slot], content[slot])) {
					// a buffer that was updated once is made to be updated again: the new content goes in the old buffer
					inPlace[slot] = true;
					next[slot] = held[slot];
				} else {
					next[slot] = DeviceObjects.buffer(device, getName() + "." + (slot < STREAM_NAMES.length ? STREAM_NAMES[slot] : "indices"),
							content[slot], slot < STREAM_NAMES.length ? BufferUsage.VERTEX : BufferUsage.INDEX, this.dynamic || held[slot] != null);
				}
			}
			if (DeviceObjects.isGl(device) && nextVertexArray == null) {
				nextVertexArray = DeviceObjects.vertexArray(device, VertexLayout.SEPARATE_STREAMS, false, getName());
			}
			for (int slot = 0; slot < held.length; slot++) {
				if (inPlace[slot]) {
					DeviceObjects.update(held[slot], content[slot]);
				}
			}
		} catch (final RuntimeException | Error e) {
			for (int slot = 0; slot < held.length; slot++) {
				if (!inPlace[slot]) {
					DeviceObjects.destroy(device, next[slot]);
				}
			}
			if (nextVertexArray != this.vertexArray) {
				DeviceObjects.destroy(device, nextVertexArray);
			}
			throw e;
		}
		this.objectsDevice = device;
		this.sentCount = next[STREAM_NAMES.length] != null ? this.indices.length : Math.max(this.vertexCount, 0);
		System.arraycopy(next, 0, this.streams, 0, this.streams.length);
		this.indexBuffer = next[STREAM_NAMES.length];
		if (nextVertexArray != null) {
			this.vertexArray = nextVertexArray;
			this.vaoID = nextVertexArray.glName();
			for (int location = 0; location < this.streams.length; location++) {
				if (!inPlace[location]) {
					this.vertexArray.vertexBuffer(location, this.streams[location]);
				}
			}
			if (!inPlace[STREAM_NAMES.length]) {
				this.vertexArray.indexBuffer(this.indexBuffer);
			}
		}
		for (int slot = 0; slot < held.length; slot++) {
			if (!inPlace[slot]) {
				DeviceObjects.destroy(device, held[slot]);
			}
		}
		if (DeviceObjects.isGl(device)) {
			OpenGL.bindVertexArray(0);
			OpenGL.unbindBuffer();
		}
	}

	/**
	 * Relode the shader from the file. used when a request of resouces reload is done.
	 * @note this is really usefull when we tested the new themes or shader developpements.
	 */
	@Override
	public void reload() {
		removeContext();
		updateContext();
	}

	/**
	 * Remove the data from the graphic card: the buffers and the vertex array go back to the device (deleted once the
	 * frames in flight are over, whatever the thread) and the resource forgets them.
	 */
	@Override
	public synchronized void removeContext() {
		final RenderDevice device = this.objectsDevice;
		for (final GpuBuffer buffer : this.streams) {
			DeviceObjects.destroy(device, buffer);
		}
		DeviceObjects.destroy(device, this.indexBuffer);
		DeviceObjects.destroy(device, this.vertexArray);
		forgetObjects();
	}

	/**
	 * Special android spec! It inform us that all context is removed and after notify us...
	 */
	@Override
	public synchronized void removeContextToLate() {
		forgetObjects();
	}

	private void forgetObjects() {
		Arrays.fill(this.streams, null);
		this.indexBuffer = null;
		this.vertexArray = null;
		this.objectsDevice = null;
		this.sentCount = 0;
		this.vaoID = -1;
		this.exist = false;
	}

	public void render(final RenderMode mode) {
		LOGGER.trace("request rendering indices: {}", this.vertexCount);
		OpenGL.drawElements(mode, this.vertexCount);
	}

	public void render(final RenderMode mode, final int start, final int stop) {
		OpenGL.drawArrays(mode, start, stop);
	}

	public void renderArrays(final RenderMode mode) {
		LOGGER.trace("request rendering direct: {}", this.vertexCount);
		OpenGL.drawArrays(mode, 0, this.vertexCount);
	}

	public void setColors(final Color[] colors) {
		this.colors = colors;
	}

	public void setColors(final float[] colors) {
		this.colors = colors;
	}

	public void setColors(final List<Color> colors) {
		setColors(colors.toArray(Color[]::new));

	}

	public void setIndices(final int[] indices) {
		this.indices = indices;
	}

	public void setIndices(final List<Integer> indices) {
		this.indices = ResourceVirtualArrayObject.convertIntegers(indices);
		this.vertexCount = this.indices.length;
	}

	public void setNormals(final float[] normals) {
		this.normals = normals;
	}

	public void setNormals(final List<Vector3f> normals) {
		setNormals(normals.toArray(Vector3f[]::new));
	}

	public void setNormals(final Vector3f[] normals) {
		this.normals = normals;
	}

	public void setPosition(final float[] positions) {
		this.positions = positions;
	}

	public void setPosition(final List<Vector3f> outPosition) {
		setPosition(outPosition.toArray(Vector3f[]::new));

	}

	public void setPosition(final Vector3f[] positions) {
		this.positions = positions;
	}

	public void setTextureCoordinate(final float[] textureCoordinates) {
		this.textureCoordinates = textureCoordinates;
	}

	public void setTextureCoordinate(final List<Vector2f> outTexturePosition) {
		setTextureCoordinate(outTexturePosition.toArray(Vector2f[]::new));
	}

	public void setTextureCoordinate(final Vector2f[] textureCoordinates) {
		this.textureCoordinates = textureCoordinates;
	}

	public void setVertexCount(final int vertexCount) {
		this.vertexCount = vertexCount;
	}

	public void unBindForRendering() {
		if (!this.exist || this.vertexArray == null) {
			return;
		}
		if (this.positions != null) {
			GL20.glDisableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
		}
		if (this.textureCoordinates != null) {
			GL20.glDisableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_TEXTURE_COORDINATES);
		}
		if (this.normals != null) {
			GL20.glDisableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_NORMALS);
		}
		if (this.colors != null) {
			GL20.glDisableVertexAttribArray(ResourceVirtualArrayObject.INDICE_VBO_COLORS);
		}
		OpenGL.bindVertexArray(0);
	}

	/**
	 * This load/reload the data in the opengl context, needed when removed previously.
	 */
	@Override
	public synchronized boolean updateContext() {
		if (isReleased()) {
			// Given back: nothing is sent to the graphic card any more.
			return true;
		}
		final RenderDevice device = DeviceObjects.device();
		if (device == null) {
			LOGGER.trace("VAO [{}] waits for a render device", getId());
			return false;
		}
		LOGGER.trace(" Start: [{}] '{}' (size={}) ********************************", getId(), getName(), this.vertexCount);
		if (this.exist && !this.dynamic && this.objectsDevice == device) {
			// Update VAO (only for dynamic:
			LOGGER.error(" Request update a VAO with a static buffer !!! {}", this.name);
		}
		sendTo(device);
		this.exist = true;
		LOGGER.trace(" Stop: [{}] '{}'", getId(), getName());
		return true;
	}

}
