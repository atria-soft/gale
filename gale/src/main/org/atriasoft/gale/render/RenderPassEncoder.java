package org.atriasoft.gale.render;

import org.atriasoft.etk.Color;

/** Draws inside one pass; close() ends the pass (store, resolve). */
public interface RenderPassEncoder extends AutoCloseable {
	/**
	 * Select the pipeline of the next draws.
	 * @param pipeline the pipeline
	 */
	void setPipeline(final Pipeline pipeline);

	/**
	 * Bind a vertex buffer.
	 * @param binding slot of the vertex layout
	 * @param buffer the buffer (VERTEX)
	 * @param offset byte offset
	 */
	void setVertexBuffer(final int binding, final GpuBuffer buffer, final long offset);

	/**
	 * Bind a piece of the ring as vertex buffer.
	 * @param binding slot of the vertex layout
	 * @param slice the slice, of this frame
	 */
	void setVertexBuffer(final int binding, final TransientSlice slice);

	/**
	 * Bind an index buffer.
	 * @param buffer the buffer (INDEX)
	 * @param offset byte offset, a multiple of the index size
	 * @param type index width
	 */
	void setIndexBuffer(final GpuBuffer buffer, final long offset, final IndexType type);

	/**
	 * Bind a piece of the ring as index buffer.
	 * @param slice the slice, of this frame
	 * @param type index width
	 */
	void setIndexBuffer(final TransientSlice slice, final IndexType type);

	/**
	 * Bind a set without ring block (set 1: material).
	 * @param set set index, 0 to 2
	 * @param resources the set, made for this index
	 */
	void bindSet(final int set, final ResourceSet resources);

	/**
	 * Bind a set whose binding 0 is a RING_BLOCK: the data goes to the ring (reused if version() is unchanged).
	 * @param set set index, 0 to 2
	 * @param resources the set, made for this index
	 * @param ringBlock the values of the block
	 */
	void bindSet(final int set, final ResourceSet resources, final UniformData ringBlock);

	/**
	 * Shortcut for set 2: the Draw block of the next draws.
	 * @param block the values of the Draw block
	 */
	void setDrawUniforms(final UniformData block);

	/**
	 * Set the push constants.
	 * @param values the values, at most maxPushConstantBytes
	 */
	void pushConstants(final UniformData values);

	/**
	 * Set the viewport.
	 * @param rect rectangle in pixels, bottom left origin
	 */
	void setViewport(final PixelRect rect);

	/**
	 * Set the scissor.
	 * @param rect rectangle in pixels, bottom left origin, inside the area of the pass (refused otherwise, on every backend)
	 */
	void setScissor(final PixelRect rect);

	/**
	 * Set the constant blend colour.
	 * @param r red
	 * @param g green
	 * @param b blue
	 * @param a alpha
	 */
	void setBlendConstant(final float r, final float g, final float b, final float a);

	/**
	 * Clear a rectangle of a colour attachment in the middle of the pass.
	 * @param rect the rectangle, inside the area of the pass (refused otherwise, on every backend)
	 * @param attachment index of the colour attachment
	 * @param color the colour
	 */
	void clearColor(final PixelRect rect, final int attachment, final Color color);

	/**
	 * Clear a rectangle of the depth attachment in the middle of the pass.
	 * @param rect the rectangle, inside the area of the pass (refused otherwise, on every backend)
	 * @param depth the value, in [0, 1]
	 */
	void clearDepth(final PixelRect rect, final float depth);

	/**
	 * Draw vertices.
	 * @param vertexCount number of vertices
	 * @param firstVertex first vertex
	 */
	void draw(final int vertexCount, final int firstVertex);

	/**
	 * Draw indexed vertices.
	 * @param indexCount number of indices
	 * @param firstIndex first index
	 * @param baseVertex added to each index
	 */
	void drawIndexed(final int indexCount, final int firstIndex, final int baseVertex);

	/** End the pass (store, resolve). */
	@Override
	void close();
}
