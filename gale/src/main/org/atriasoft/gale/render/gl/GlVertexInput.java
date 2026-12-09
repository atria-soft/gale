package org.atriasoft.gale.render.gl;

import java.util.Arrays;

import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexLayout;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL45C;

/**
 * The vertex array object of one {@link VertexLayout} (RENDER_API.md section 3): its attribute formats are set once, at
 * creation; the buffers of a draw are bound into it by difference with what it holds (glVertexArrayVertexBuffer,
 * glVertexArrayElementBuffer), so a ring slice at a new offset each draw costs one call, not a new vertex array. A
 * buffer being deleted is forgotten (its name may come back for another buffer). Render thread only.
 */
final class GlVertexInput {
	private final VertexLayout layout;
	private final int name;
	private final int[] buffers;
	private final long[] offsets;
	private final int[] strides;
	private int index = -1;

	GlVertexInput(final VertexLayout layout) {
		this.layout = layout;
		this.name = GL45C.glCreateVertexArrays();
		int slots = 0;
		for (final VertexBinding binding : layout.bindings()) {
			slots = Math.max(slots, binding.binding() + 1);
		}
		this.buffers = new int[slots];
		this.offsets = new long[slots];
		this.strides = new int[slots];
		Arrays.fill(this.buffers, -1);
		for (final VertexBinding binding : layout.bindings()) {
			this.strides[binding.binding()] = binding.stride();
			GL45C.glVertexArrayBindingDivisor(this.name, binding.binding(), binding.perInstance() ? 1 : 0);
		}
		for (final VertexAttribute attribute : layout.attributes()) {
			final GlFormats.AttributeFormat format = GlFormats.attribute(attribute.format());
			GL45C.glEnableVertexArrayAttrib(this.name, attribute.location());
			if (format.integer()) {
				GL45C.glVertexArrayAttribIFormat(this.name, attribute.location(), format.size(), format.type(), attribute.offset());
			} else {
				GL45C.glVertexArrayAttribFormat(this.name, attribute.location(), format.size(), format.type(), format.normalized(),
						attribute.offset());
			}
			GL45C.glVertexArrayAttribBinding(this.name, attribute.location(), attribute.binding());
		}
	}

	/**
	 * The OpenGL vertex array name.
	 * @return the name
	 */
	int name() {
		return this.name;
	}

	/**
	 * The layout it was made for.
	 * @return the layout
	 */
	VertexLayout layout() {
		return this.layout;
	}

	/**
	 * Bind a buffer to a slot of the layout, when it is not bound there already.
	 * @param slot the binding of the layout
	 * @param buffer the buffer name
	 * @param offset byte offset of the first vertex
	 * @return true when OpenGL was called
	 */
	boolean bindVertexBuffer(final int slot, final int buffer, final long offset) {
		if (this.buffers[slot] == buffer && this.offsets[slot] == offset) {
			return false;
		}
		GL45C.glVertexArrayVertexBuffer(this.name, slot, buffer, offset, this.strides[slot]);
		this.buffers[slot] = buffer;
		this.offsets[slot] = offset;
		return true;
	}

	/**
	 * Bind the index buffer, when it is not bound already.
	 * @param buffer the buffer name
	 */
	void bindIndexBuffer(final int buffer) {
		if (this.index != buffer) {
			GL45C.glVertexArrayElementBuffer(this.name, buffer);
			this.index = buffer;
		}
	}

	/**
	 * Forget a buffer being deleted: the next draw that needs a buffer there binds it again.
	 * @param buffer the buffer name
	 */
	void bufferDeleted(final int buffer) {
		for (int slot = 0; slot < this.buffers.length; slot++) {
			if (this.buffers[slot] == buffer) {
				this.buffers[slot] = -1;
			}
		}
		if (this.index == buffer) {
			this.index = -1;
		}
	}

	/**
	 * Delete the vertex array (the device closes).
	 * @param cache the state cache, told the vertex array is gone
	 */
	void delete(final GlStateCache cache) {
		cache.vertexArrayDeleted(this.name);
		GL30C.glDeleteVertexArrays(this.name);
	}
}
