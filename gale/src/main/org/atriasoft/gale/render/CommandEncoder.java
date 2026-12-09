package org.atriasoft.gale.render;

/** Records the work of a frame: passes, copies, readbacks. GL runs each call at once. */
public interface CommandEncoder {
	/**
	 * Open a pass; no other pass or copy until it is closed.
	 * @param desc attachments and load/store
	 * @return the encoder of the pass
	 */
	RenderPassEncoder beginPass(final RenderPassDesc desc);

	/**
	 * The pass that is open now, whoever opened it: for a drawer that must record into the pass of another owner (an ordinary pass
	 * cannot be interrupted, and none can be nested). The owner of the pass stays responsible for it: its viewport, its scissor, its end.
	 * A guest draws into it as it finds it, and leaves it to its owner: the owner rebinds its pipeline, its sets and its Draw block after a
	 * guest draw (the guest changed them), and a guest never calls {@code close()} on the encoder.
	 * @return the encoder of the open pass, null when no pass is open (a pass ended by an interruption included)
	 */
	RenderPassEncoder openPass();

	/**
	 * Copy bytes between two buffers.
	 * @param source source buffer (TRANSFER_SRC)
	 * @param sourceOffset offset in the source
	 * @param target target buffer (TRANSFER_DST)
	 * @param targetOffset offset in the target
	 * @param size bytes to copy
	 */
	void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset,
			final long size);

	/**
	 * Copy texels between two textures of the same format.
	 * @param source source view (TRANSFER_SRC)
	 * @param rect rectangle of the source
	 * @param target target view (TRANSFER_DST)
	 * @param x left edge in the target
	 * @param y bottom edge in the target
	 */
	void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y);

	/**
	 * Scaled copy between two single-sample textures (a multisample source goes through a pass resolve).
	 * @param source source view (TRANSFER_SRC)
	 * @param sourceRect rectangle of the source
	 * @param target target view (TRANSFER_DST)
	 * @param targetRect rectangle of the target
	 * @param filter filter of the scaling (NEAREST for depth)
	 */
	void blit(final TextureView source, final PixelRect sourceRect, final TextureView target,
			final PixelRect targetRect, final Filter filter);

	/**
	 * Make the whole mip chain from level 0 (the texture has more than one level).
	 * @param texture the texture
	 */
	void generateMipmaps(final GpuTexture texture);

	/**
	 * Read pixels back, rows top-down; ready at the end of the frame (at once in GL).
	 * @param source the view (TRANSFER_SRC, single sample, colour)
	 * @param rect the rectangle
	 * @return a ticket
	 */
	ReadbackTicket readback(final TextureView source, final PixelRect rect);

	/**
	 * Open a debug group (KHR_debug, VK_EXT_debug_utils); outside a pass.
	 * @param label name of the group
	 */
	void pushDebugGroup(final String label);

	/** Close the last debug group. */
	void popDebugGroup();
}
