package org.atriasoft.gale.backend3d;

import java.lang.foreign.MemorySegment;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;

/**
 * A vertex array with one interleaved vertex buffer (and optionally an index buffer) whose layout the caller
 * describes: for each attribute its location in the shader, the number of components, the type and the offset in
 * the vertex. It is what {@code ResourceVirtualArrayObject} cannot express (its four attributes are fixed and each
 * has its own buffer): a stride of 6, 7 or 10 floats, an attribute at location 3 without one at location 1...
 * <p>
 * Its buffers are buffers of the render device of the context and its layout a {@link VertexLayout} of the render API
 * (one binding, the attributes at their locations, see {@link #layout}): an attribute the API has no vertex format for
 * is refused. The facade draws it through a vertex array of the OpenGL device ({@code GlInterop.vertexArray}), so it
 * needs that device. A buffer is made for updates ({@code Usage.streamDraw} or {@code dynamicDraw}, or once it is
 * uploaded again) as a DYNAMIC buffer with headroom, which an {@link #upload} or {@link #setIndices} that fits is written into
 * in place ({@code glBufferSubData}), a new buffer being made only when the data grows past it; the buffer it replaces, and
 * everything at {@link #destroy()}, goes back to the device once the frames in flight are over.
 * <p>
 * It is not a managed resource: the owner gives it back with {@link #destroy()}, from any thread. Every other method
 * but {@link #validate}, {@link #layout} and the getters must be called on the render thread (the thread of the OpenGL
 * context); {@link #upload}, {@link #setIndices} and {@link #destroy()} hold the same lock, so a destroy from another
 * thread never runs in the middle of an upload.
 * <p>
 * {@link #drawArrays}, {@link #drawElements}, {@link #setIndices} and the creation leave the vertex array 0 bound,
 * whatever was bound before, and {@link #bind()} leaves this one bound until {@link #unbind()}. A caller that binds a
 * vertex array itself must bind it again after using this class.
 *
 * <pre>
 * final VertexArray array = VertexArray.create(7 * Float.BYTES,
 *         VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(3, 4, 3 * Float.BYTES));
 * array.upload(floats, Usage.dynamicDraw);
 * array.drawArrays(RenderMode.TRIANGLE, 0, vertexCount);
 * array.destroy();
 * </pre>
 */
@SuppressWarnings("deprecation")
public final class VertexArray {
	/** The type of the components of an attribute in the buffer. */
	public enum AttributeType {
		FLOAT(Float.BYTES),
		INT(Integer.BYTES),
		UNSIGNED_INT(Integer.BYTES),
		SHORT(Short.BYTES),
		UNSIGNED_SHORT(Short.BYTES),
		BYTE(Byte.BYTES),
		UNSIGNED_BYTE(Byte.BYTES);

		private final int size;

		AttributeType(final int size) {
			this.size = size;
		}

		/** @return size of one component in bytes */
		public int size() {
			return this.size;
		}
	}

	/**
	 * One attribute of the vertex.
	 * @param location the location in the shader ({@code layout(location = n)}, or the index bound by name)
	 * @param components number of components, 1 to 4
	 * @param type type of a component
	 * @param normalized whether integer components are mapped to [0..1] ([-1..1] when signed): the shader reads
	 *        them as floats. A {@link AttributeType#INT} or {@link AttributeType#UNSIGNED_INT} attribute that is not
	 *        normalized is an integer attribute (the shader declares {@code int}, {@code uint}, {@code ivec}...),
	 *        see {@link #isInteger()}
	 * @param offsetBytes offset of the attribute in the vertex, in bytes
	 */
	public record Attribute(int location, int components, AttributeType type, boolean normalized, int offsetBytes) {
		/**
		 * An attribute of floats.
		 * @param location the location in the shader
		 * @param components number of floats, 1 to 4
		 * @param offsetBytes offset of the attribute in the vertex, in bytes
		 * @return the attribute
		 */
		public static Attribute floats(final int location, final int components, final int offsetBytes) {
			return new Attribute(location, components, AttributeType.FLOAT, false, offsetBytes);
		}

		/**
		 * An attribute of integers that the shader reads as integers.
		 * @param location the location in the shader
		 * @param components number of integers, 1 to 4 (1 only for {@link AttributeType#UNSIGNED_INT}: the render API has
		 *        no format for two to four of them)
		 * @param type {@link AttributeType#INT} or {@link AttributeType#UNSIGNED_INT}
		 * @param offsetBytes offset of the attribute in the vertex, in bytes
		 * @return the attribute
		 */
		public static Attribute integers(final int location, final int components, final AttributeType type, final int offsetBytes) {
			if (type != AttributeType.INT && type != AttributeType.UNSIGNED_INT) {
				throw new IllegalArgumentException("an integer attribute is an INT or an UNSIGNED_INT: " + type);
			}
			if (type == AttributeType.UNSIGNED_INT && components != 1) {
				throw new IllegalArgumentException("the render API has only one unsigned integer per attribute (UINT), not " + components);
			}
			return new Attribute(location, components, type, false, offsetBytes);
		}

		/**
		 * @return whether the shader reads the attribute as integers ({@code glVertexAttribIPointer}): an INT or
		 *         UNSIGNED_INT that is not normalized. The other types go through the float conversion.
		 */
		public boolean isInteger() {
			return !this.normalized && (this.type == AttributeType.INT || this.type == AttributeType.UNSIGNED_INT);
		}

		/** @return size of the attribute in bytes */
		public int sizeBytes() {
			return this.components * this.type.size();
		}
	}

	/**
	 * Check a layout without touching OpenGL.
	 * @param strideBytes size of a vertex in bytes
	 * @param attributes the attributes
	 * @throws IllegalArgumentException if an attribute is out of range, does not fit in the vertex, two share a
	 *         location, or the render API has no vertex format for one (the same as {@link #layout})
	 */
	static void validate(final int strideBytes, final Attribute... attributes) {
		if (strideBytes <= 0) {
			throw new IllegalArgumentException("stride must be positive: " + strideBytes);
		}
		if (attributes.length == 0) {
			throw new IllegalArgumentException("no attribute");
		}
		for (int i = 0; i < attributes.length; i++) {
			final Attribute attribute = attributes[i];
			// refused here what layout() refuses, so that one check says it all
			VertexArray.format(attribute);
			if (attribute.location() < 0) {
				throw new IllegalArgumentException("negative location: " + attribute);
			}
			if (attribute.components() < 1 || attribute.components() > 4) {
				throw new IllegalArgumentException("components must be 1 to 4: " + attribute);
			}
			if (attribute.offsetBytes() < 0 || attribute.offsetBytes() + attribute.sizeBytes() > strideBytes) {
				throw new IllegalArgumentException("attribute out of the " + strideBytes + " bytes vertex: " + attribute);
			}
			for (int j = 0; j < i; j++) {
				if (attributes[j].location() == attribute.location()) {
					throw new IllegalArgumentException("location " + attribute.location() + " used twice");
				}
			}
		}
	}

	/**
	 * The vertex layout of the render API for an interleaved vertex: one binding (0) of {@code strideBytes}, each
	 * attribute at its location and offset.
	 * @param strideBytes size of a vertex in bytes
	 * @param attributes the attributes of the vertex
	 * @return the layout
	 * @throws IllegalArgumentException if the layout is wrong (see {@link #validate}, which refuses the same attributes)
	 *         or an attribute has no {@link VertexFormat}: only floats 1 to 4, 4 normalized unsigned bytes, integers 1 to 4
	 *         and one unsigned integer are supported (not a short or a byte, not an integer read as a float)
	 */
	public static VertexLayout layout(final int strideBytes, final Attribute... attributes) {
		VertexArray.validate(strideBytes, attributes);
		final List<VertexAttribute> list = new ArrayList<>();
		for (final Attribute attribute : attributes) {
			list.add(new VertexAttribute(attribute.location(), 0, VertexArray.format(attribute), attribute.offsetBytes()));
		}
		return new VertexLayout(List.of(new VertexBinding(0, strideBytes, false)), list);
	}

	private static VertexFormat format(final Attribute attribute) {
		final int components = attribute.components();
		switch (attribute.type()) {
		case FLOAT:
			return switch (components) {
			case 1 -> VertexFormat.FLOAT;
			case 2 -> VertexFormat.FLOAT2;
			case 3 -> VertexFormat.FLOAT3;
			default -> VertexFormat.FLOAT4;
			};
		case UNSIGNED_BYTE:
			if (components == 4 && attribute.normalized()) {
				return VertexFormat.UNORM8X4;
			}
			break;
		case INT:
			if (attribute.isInteger()) {
				return switch (components) {
				case 1 -> VertexFormat.INT;
				case 2 -> VertexFormat.INT2;
				case 3 -> VertexFormat.INT3;
				default -> VertexFormat.INT4;
				};
			}
			break;
		case UNSIGNED_INT:
			if (attribute.isInteger() && components == 1) {
				return VertexFormat.UINT;
			}
			break;
		default:
			break;
		}
		throw new IllegalArgumentException("the render API has no vertex format for " + attribute
				+ ": it has floats (1 to 4), 4 normalized unsigned bytes, integers (1 to 4) and one unsigned integer;"
				+ " a short, a byte or an integer read as a float is not one of them");
	}

	/**
	 * Create the vertex array, without buffer until the first {@link #upload}.
	 * @param strideBytes size of a vertex in bytes
	 * @param attributes the attributes of the vertex
	 * @return the vertex array
	 * @throws IllegalArgumentException if the layout is wrong or an attribute has no vertex format (see {@link #layout})
	 * @throws IllegalStateException if the context has no OpenGL render device
	 */
	public static VertexArray create(final int strideBytes, final Attribute... attributes) {
		final GaleContext context = GaleContext.getContext();
		return VertexArray.create(context == null ? null : context.getRenderDevice(), strideBytes, attributes);
	}

	/**
	 * Create the vertex array on a given device (an application that makes its device itself, as the API check does),
	 * without buffer until the first {@link #upload}.
	 * @param device the OpenGL render device
	 * @param strideBytes size of a vertex in bytes
	 * @param attributes the attributes of the vertex
	 * @return the vertex array
	 * @throws IllegalArgumentException if the layout is wrong or an attribute has no vertex format (see {@link #layout})
	 * @throws IllegalStateException if the device is not an OpenGL render device
	 */
	public static VertexArray create(final RenderDevice device, final int strideBytes, final Attribute... attributes) {
		final VertexLayout layout = VertexArray.layout(strideBytes, attributes);
		if (!(device instanceof final GlDevice glDevice)) {
			throw new IllegalStateException("VertexArray: the facade draws it with an OpenGL render device, there is "
					+ (device == null ? "none" : "the device " + device.capabilities().backend()));
		}
		return new VertexArray(strideBytes, layout, glDevice);
	}

	private final int strideBytes;
	private final VertexLayout layout;
	private final GlDevice device;
	private GlInterop.FacadeVertexArray vertexArray;
	/** The OpenGL name of {@link #vertexArray}, -1 once destroyed. */
	private volatile int vertexArrayName;
	private GpuBuffer vertexBuffer = null;
	private GpuBuffer indexBuffer = null;
	/** The OpenGL name of {@link #vertexBuffer}, 0 without one, kept for {@link #getBufferId()}, which stays a plain getter (any thread). */
	private volatile int vertexBufferName = 0;

	private VertexArray(final int strideBytes, final VertexLayout layout, final GlDevice device) {
		this.strideBytes = strideBytes;
		this.layout = layout;
		this.device = device;
		this.vertexArray = GlInterop.vertexArray(device, layout, true, "VertexArray");
		this.vertexArrayName = this.vertexArray.glName();
		// the state the creation through the facade left: no vertex array and no array buffer bound
		OpenGL.bindVertexArray(0);
		OpenGL.unbindBuffer();
	}

	/** A vertex array without any OpenGL object, as one after {@link #destroy()}: for the tests, which have no context. */
	static VertexArray destroyedInstance(final int strideBytes) {
		return new VertexArray(strideBytes);
	}

	private VertexArray(final int strideBytes) {
		this.strideBytes = strideBytes;
		this.layout = null;
		this.device = null;
		this.vertexArray = null;
		this.vertexArrayName = -1;
	}

	private void checkNotDestroyed() {
		if (this.vertexArrayName == -1) {
			throw new IllegalStateException("the vertex array was destroyed");
		}
	}

	/** @return size of a vertex in bytes */
	public int getStrideBytes() {
		return this.strideBytes;
	}

	/** @return the vertex layout of the render API it follows (null for an instance made without a device) */
	public VertexLayout getLayout() {
		return this.layout;
	}

	/**
	 * @return the OpenGL name of the vertex array, -1 once destroyed
	 * @deprecated an OpenGL name, for the facade: it goes with {@code GlInterop} at the end of R4.
	 */
	@Deprecated
	public int getVertexArrayId() {
		return this.vertexArrayName;
	}

	/**
	 * @return the OpenGL name of the vertex buffer, 0 before the first upload (or after an empty one), -1 once destroyed
	 * @deprecated the buffer is an object of the render API ({@link #getVertexBuffer()}); its OpenGL name comes from
	 *             {@code GlInterop.glName(GpuBuffer)}, which goes with the facade at the end of R4.
	 */
	@Deprecated
	public int getBufferId() {
		return this.vertexArrayName == -1 ? -1 : this.vertexBufferName;
	}

	/** @return the vertex buffer of the device, null before the first upload, after an empty one or once destroyed */
	public GpuBuffer getVertexBuffer() {
		return this.vertexBuffer;
	}

	/** @return whether {@link #destroy()} was called */
	public boolean isDestroyed() {
		return this.vertexArrayName == -1;
	}

	/**
	 * Replace the content of the vertex buffer. A buffer made for updates ({@code Usage.streamDraw} or {@code dynamicDraw}, or
	 * an upload after the first) that the data fits in is written in place ({@code glBufferSubData}: the driver keeps what a
	 * submitted draw still reads); otherwise a new buffer of the device is made, with headroom (the next power of two) when
	 * it is made for updates, and the old one goes back to the device.
	 * @param data the vertices (from its position to its limit), a direct buffer in the native order
	 * @param usage how often the content changes: {@code staticDraw} makes a buffer of the size of the data
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public synchronized void upload(final FloatBuffer data, final Usage usage) {
		this.checkNotDestroyed();
		final GpuBuffer next = buffer(this.vertexBuffer, "VertexArray.vertices", MemorySegment.ofBuffer(data), BufferUsage.VERTEX, usage);
		if (next != this.vertexBuffer) {
			this.vertexArray.vertexBuffer(0, next);
			giveBack(this.vertexBuffer);
			this.vertexBuffer = next;
			this.vertexBufferName = next == null ? 0 : GlInterop.glName(next);
		}
		// the state the upload through the facade left: no array buffer bound
		OpenGL.unbindBuffer();
	}

	/**
	 * Replace the content of the index buffer, as {@link #upload} does for the vertices.
	 * @param data the indices, a direct buffer
	 * @param usage how often the content changes: {@code staticDraw} makes a buffer of the size of the data
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public synchronized void setIndices(final IntBuffer data, final Usage usage) {
		this.checkNotDestroyed();
		final GpuBuffer next = buffer(this.indexBuffer, "VertexArray.indices", MemorySegment.ofBuffer(data), BufferUsage.INDEX, usage);
		if (next != this.indexBuffer) {
			this.vertexArray.indexBuffer(next);
			giveBack(this.indexBuffer);
			this.indexBuffer = next;
		}
		OpenGL.bindVertexArray(0);
	}

	/**
	 * The buffer holding {@code content}: {@code current} written in place when it is made for updates and big enough, else a new
	 * buffer (null when the content is empty).
	 */
	private GpuBuffer buffer(final GpuBuffer current, final String label, final MemorySegment content, final BufferUsage bufferUsage,
			final Usage usage) {
		final long bytes = content.byteSize();
		if (bytes == 0) {
			return null;
		}
		if (GlInterop.fitsInPlace(current, bytes)) {
			GlInterop.uploadBufferForFacade(current, content);
			return current;
		}
		if (usage != Usage.staticDraw || current != null) {
			return this.device.createBuffer(new BufferDesc(label, GlInterop.capacityFor(bytes), EnumSet.of(bufferUsage), BufferUpdate.DYNAMIC), content);
		}
		return this.device.createBuffer(new BufferDesc(label, bytes, EnumSet.of(bufferUsage), BufferUpdate.STATIC), content);
	}

	private void giveBack(final GpuBuffer buffer) {
		if (buffer != null && !buffer.isDestroyed()) {
			this.device.destroyLater(buffer);
		}
	}

	/**
	 * Bind the vertex array (it stays bound until {@link #unbind()} or another bind).
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public void bind() {
		this.checkNotDestroyed();
		OpenGL.bindVertexArray(this.vertexArrayName);
	}

	/** Bind no vertex array. */
	public static void unbind() {
		OpenGL.bindVertexArray(0);
	}

	/**
	 * Draw the vertices in order (the program in use is the one of {@link OpenGL#programUse}); nothing once
	 * destroyed. Leaves the vertex array 0 bound.
	 * @param mode what to draw
	 * @param first first vertex
	 * @param count number of vertices
	 */
	public void drawArrays(final RenderMode mode, final int first, final int count) {
		final int name = this.vertexArrayName;
		if (name == -1) {
			return;
		}
		OpenGL.bindVertexArray(name);
		OpenGL.drawArrays(mode, first, count);
		OpenGL.bindVertexArray(0);
	}

	/**
	 * Draw the vertices the indices give (see {@link #setIndices}); nothing once destroyed. Leaves the vertex array
	 * 0 bound.
	 * @param mode what to draw
	 * @param firstIndex index (not byte) of the first one
	 * @param count number of indices
	 */
	public void drawElements(final RenderMode mode, final int firstIndex, final int count) {
		final int name = this.vertexArrayName;
		if (name == -1) {
			return;
		}
		OpenGL.bindVertexArray(name);
		OpenGL.drawElements(mode, count, firstIndex);
		OpenGL.bindVertexArray(0);
	}

	/**
	 * Give the vertex array and its buffers back to the device (deleted once the frames in flight are over); nothing is
	 * drawn afterwards. Any thread. Calling it again does nothing.
	 */
	public synchronized void destroy() {
		if (this.vertexArrayName == -1) {
			return;
		}
		this.vertexArrayName = -1;
		giveBack(this.vertexBuffer);
		giveBack(this.indexBuffer);
		if (!this.vertexArray.isDestroyed()) {
			this.device.destroyLater(this.vertexArray);
		}
		this.vertexArray = null;
		this.vertexBuffer = null;
		this.vertexBufferName = 0;
		this.indexBuffer = null;
	}
}
