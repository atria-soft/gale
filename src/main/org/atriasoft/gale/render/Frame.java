package org.atriasoft.gale.render;

import java.util.function.Consumer;

/** One frame: its window, its encoder, its ring. close() submits (and presents in Vulkan). */
public interface Frame extends AutoCloseable {
	/**
	 * Number of the frame, from 1.
	 * @return the index
	 */
	long index();

	/**
	 * The window target of the frame.
	 * @return the window
	 */
	WindowTarget window();

	/**
	 * Where the commands are recorded.
	 * @return the encoder of the frame
	 */
	CommandEncoder encoder();

	/**
	 * A piece of the ring for vertices, valid in this frame only.
	 * @param bytes size
	 * @return the slice
	 */
	TransientSlice transientVertices(final long bytes);

	/**
	 * A piece of the ring for indices, valid in this frame only.
	 * @param bytes size
	 * @return the slice
	 */
	TransientSlice transientIndices(final long bytes);

	/**
	 * A piece of the ring for uniform blocks, aligned for dynamic offsets, valid in this frame only.
	 * @param bytes size
	 * @return the slice
	 */
	TransientSlice transientUniforms(final long bytes);

	/**
	 * FrameCapture: the window is read before it is presented, the consumer runs on the render thread.
	 * @param consumer receives the pixels, rows top-down
	 */
	void captureWindow(final Consumer<PixelData> consumer);

	/** End of the frame: submit (and present in Vulkan). */
	@Override
	void close();
}
