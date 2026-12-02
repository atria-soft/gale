package org.atriasoft.gale.backend3d;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

/**
 * A vertex array with one interleaved vertex buffer (and optionally an index buffer) whose layout the caller
 * describes: for each attribute its location in the shader, the number of components, the type and the offset in
 * the vertex. It is what {@code ResourceVirtualArrayObject} cannot express (its four attributes are fixed and each
 * has its own buffer): a stride of 6, 7 or 10 floats, an attribute at location 3 without one at location 1...
 * <p>
 * It is not a managed resource: the owner deletes it with {@link #destroy()} on the thread of the OpenGL context.
 * Every method but {@link #validate} must be called on that thread.
 * <p>
 * The vertex array bound is not tracked by gale (nor by {@code ResourceVirtualArrayObject}, which binds it
 * itself): {@link #drawArrays}, {@link #drawElements}, {@link #setIndices} and the creation leave the vertex
 * array 0 bound, whatever was bound before, and {@link #bind()} leaves this one bound until {@link #unbind()}.
 * A caller that binds a vertex array itself must bind it again after using this class.
 *
 * <pre>
 * final VertexArray array = VertexArray.create(7 * Float.BYTES,
 *         VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(3, 4, 3 * Float.BYTES));
 * array.upload(floats, Usage.dynamicDraw);
 * array.drawArrays(RenderMode.TRIANGLE, 0, vertexCount);
 * array.destroy();
 * </pre>
 */
public final class VertexArray {
	/** The type of the components of an attribute in the buffer. */
	public enum AttributeType {
		FLOAT(GL11.GL_FLOAT, Float.BYTES),
		INT(GL11.GL_INT, Integer.BYTES),
		UNSIGNED_INT(GL11.GL_UNSIGNED_INT, Integer.BYTES),
		SHORT(GL11.GL_SHORT, Short.BYTES),
		UNSIGNED_SHORT(GL11.GL_UNSIGNED_SHORT, Short.BYTES),
		BYTE(GL11.GL_BYTE, Byte.BYTES),
		UNSIGNED_BYTE(GL11.GL_UNSIGNED_BYTE, Byte.BYTES);

		private final int glValue;
		private final int size;

		AttributeType(final int glValue, final int size) {
			this.glValue = glValue;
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
		 * @param components number of integers, 1 to 4
		 * @param type {@link AttributeType#INT} or {@link AttributeType#UNSIGNED_INT}
		 * @param offsetBytes offset of the attribute in the vertex, in bytes
		 * @return the attribute
		 */
		public static Attribute integers(final int location, final int components, final AttributeType type, final int offsetBytes) {
			if (type != AttributeType.INT && type != AttributeType.UNSIGNED_INT) {
				throw new IllegalArgumentException("an integer attribute is an INT or an UNSIGNED_INT: " + type);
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
	 * @throws IllegalArgumentException if an attribute is out of range, does not fit in the vertex, or two share a
	 *         location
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
	 * Create the vertex array and its (empty) vertex buffer.
	 * @param strideBytes size of a vertex in bytes
	 * @param attributes the attributes of the vertex
	 * @return the vertex array
	 */
	public static VertexArray create(final int strideBytes, final Attribute... attributes) {
		VertexArray.validate(strideBytes, attributes);
		return new VertexArray(strideBytes, attributes);
	}

	private final int strideBytes;
	private int vertexArray;
	private int vertexBuffer;
	private int indexBuffer = -1;

	private VertexArray(final int strideBytes, final Attribute[] attributes) {
		this.strideBytes = strideBytes;
		this.vertexBuffer = GL15.glGenBuffers();
		this.vertexArray = GL30.glGenVertexArrays();
		GL30.glBindVertexArray(this.vertexArray);
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.vertexBuffer);
		for (final Attribute attribute : attributes) {
			if (attribute.isInteger()) {
				GL30.glVertexAttribIPointer(attribute.location(), attribute.components(), attribute.type().glValue,
						strideBytes, attribute.offsetBytes());
			} else {
				GL20.glVertexAttribPointer(attribute.location(), attribute.components(), attribute.type().glValue,
						attribute.normalized(), strideBytes, attribute.offsetBytes());
			}
			GL20.glEnableVertexAttribArray(attribute.location());
		}
		GL30.glBindVertexArray(0);
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
		OpenGL.checkGlError("VertexArray.create");
	}

	/** A vertex array without any OpenGL object, as one after {@link #destroy()}: for the tests, which have no context. */
	static VertexArray destroyedInstance(final int strideBytes) {
		return new VertexArray(strideBytes);
	}

	private VertexArray(final int strideBytes) {
		this.strideBytes = strideBytes;
		this.vertexBuffer = -1;
		this.vertexArray = -1;
	}

	private void checkNotDestroyed() {
		if (this.vertexArray == -1) {
			throw new IllegalStateException("the vertex array was destroyed");
		}
	}

	/** @return size of a vertex in bytes */
	public int getStrideBytes() {
		return this.strideBytes;
	}

	/** @return the OpenGL name of the vertex array, -1 once destroyed */
	public int getVertexArrayId() {
		return this.vertexArray;
	}

	/** @return the OpenGL name of the vertex buffer, -1 once destroyed */
	public int getBufferId() {
		return this.vertexBuffer;
	}

	/** @return whether {@link #destroy()} was called */
	public boolean isDestroyed() {
		return this.vertexArray == -1;
	}

	/**
	 * Replace the content of the vertex buffer.
	 * @param data the vertices (from its position to its limit), a direct buffer in the native order
	 * @param usage how often the content changes
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public void upload(final FloatBuffer data, final Usage usage) {
		this.checkNotDestroyed();
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.vertexBuffer);
		GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, OpenGL.convertUsage.get(usage));
		GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
		OpenGL.checkGlError("VertexArray.upload");
	}

	/**
	 * Replace the content of the index buffer (created at the first call).
	 * @param data the indices, a direct buffer
	 * @param usage how often the content changes
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public void setIndices(final IntBuffer data, final Usage usage) {
		this.checkNotDestroyed();
		GL30.glBindVertexArray(this.vertexArray);
		if (this.indexBuffer == -1) {
			this.indexBuffer = GL15.glGenBuffers();
		}
		GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, this.indexBuffer);
		GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, OpenGL.convertUsage.get(usage));
		GL30.glBindVertexArray(0);
		OpenGL.checkGlError("VertexArray.setIndices");
	}

	/**
	 * Bind the vertex array (it stays bound until {@link #unbind()} or another bind).
	 * @throws IllegalStateException if the vertex array was destroyed
	 */
	public void bind() {
		this.checkNotDestroyed();
		GL30.glBindVertexArray(this.vertexArray);
	}

	/** Bind no vertex array. */
	public static void unbind() {
		GL30.glBindVertexArray(0);
	}

	/**
	 * Draw the vertices in order (the program in use is the one of {@link OpenGL#programUse}); nothing once
	 * destroyed. Leaves the vertex array 0 bound.
	 * @param mode what to draw
	 * @param first first vertex
	 * @param count number of vertices
	 */
	public void drawArrays(final RenderMode mode, final int first, final int count) {
		if (this.vertexArray == -1) {
			return;
		}
		GL30.glBindVertexArray(this.vertexArray);
		OpenGL.drawArrays(mode, first, count);
		GL30.glBindVertexArray(0);
	}

	/**
	 * Draw the vertices the indices give (see {@link #setIndices}); nothing once destroyed. Leaves the vertex array
	 * 0 bound.
	 * @param mode what to draw
	 * @param firstIndex index (not byte) of the first one
	 * @param count number of indices
	 */
	public void drawElements(final RenderMode mode, final int firstIndex, final int count) {
		if (this.vertexArray == -1) {
			return;
		}
		GL30.glBindVertexArray(this.vertexArray);
		OpenGL.drawElements(mode, count, firstIndex);
		GL30.glBindVertexArray(0);
	}

	/** Delete the vertex array and its buffers; nothing is drawn afterwards. Calling it again does nothing. */
	public void destroy() {
		if (this.vertexArray == -1) {
			return;
		}
		GL15.glDeleteBuffers(this.vertexBuffer);
		if (this.indexBuffer != -1) {
			GL15.glDeleteBuffers(this.indexBuffer);
		}
		GL30.glDeleteVertexArrays(this.vertexArray);
		this.vertexArray = -1;
		this.vertexBuffer = -1;
		this.indexBuffer = -1;
	}
}
