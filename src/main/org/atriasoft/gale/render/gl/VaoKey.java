package org.atriasoft.gale.render.gl;

import java.util.Arrays;
import java.util.Objects;

import org.atriasoft.gale.render.VertexLayout;

/**
 * What a vertex array object is made of, hence the key of the cache of vertex arrays (RENDER_API.md section 3: one VAO
 * per vertex layout and set of bound buffers): the layout, the OpenGL buffer bound on each of its bindings with its
 * byte offset, and the index buffer. Two draws with the same key use the same vertex array.
 */
final class VaoKey {
	private final VertexLayout layout;
	private final int[] buffers;
	private final long[] offsets;
	private final int indexBuffer;
	private final int hash;

	/**
	 * @param layout the vertex layout
	 * @param buffers the OpenGL buffer name bound on each binding of the layout, in the order of {@code layout.bindings()} (0 for none)
	 * @param offsets the byte offset on each binding, same order
	 * @param indexBuffer the OpenGL name of the index buffer, 0 for none
	 */
	VaoKey(final VertexLayout layout, final int[] buffers, final long[] offsets, final int indexBuffer) {
		this.layout = Objects.requireNonNull(layout, "layout");
		if (buffers.length != layout.bindings().size() || offsets.length != buffers.length) {
			throw new IllegalArgumentException("a buffer and an offset per binding: " + layout.bindings().size() + " bindings, " + buffers.length
					+ " buffers, " + offsets.length + " offsets");
		}
		this.buffers = buffers.clone();
		this.offsets = offsets.clone();
		this.indexBuffer = indexBuffer;
		this.hash = Objects.hash(layout, Arrays.hashCode(this.buffers), Arrays.hashCode(this.offsets), indexBuffer);
	}

	VertexLayout layout() {
		return this.layout;
	}

	int[] buffers() {
		return this.buffers;
	}

	long[] offsets() {
		return this.offsets;
	}

	int indexBuffer() {
		return this.indexBuffer;
	}

	/**
	 * Tell if the key uses a buffer.
	 * @param buffer an OpenGL buffer name
	 * @return true when it is the index buffer or bound on a binding
	 */
	boolean uses(final int buffer) {
		if (this.indexBuffer == buffer) {
			return true;
		}
		for (final int bound : this.buffers) {
			if (bound == buffer) {
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean equals(final Object other) {
		return other instanceof final VaoKey key && key.hash == this.hash && key.indexBuffer == this.indexBuffer && key.layout.equals(this.layout)
				&& Arrays.equals(key.buffers, this.buffers) && Arrays.equals(key.offsets, this.offsets);
	}

	@Override
	public int hashCode() {
		return this.hash;
	}
}
