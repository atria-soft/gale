package org.atriasoft.gale.render;

import java.util.Objects;

import org.atriasoft.etk.Color;

/**
 * The validation of one frame and of its encoder, common to every backend: a backend makes one per frame and calls
 * the matching method before doing each command. Wrong use of the encoder: IllegalStateException (frame closed, pass
 * open, wrong thread, destroyed object) or IllegalArgumentException (bad value).
 */
public final class FrameRules {
	/** Colour attachments of a pass (the minimum of GL and Vulkan). */
	public static final int MAX_COLOR_ATTACHMENTS = 8;

	private final DeviceCapabilities caps;
	private final long index;
	private final UploadTracker uploads;
	private final RenderThreadGuard guard;
	private PassRules pass;
	private PassRules notifying;
	private int debugDepth;
	private boolean closed;

	/**
	 * Rules of one frame.
	 * @param caps limits of the device
	 * @param index number of the frame
	 * @param uploads the upload rule of the device
	 * @param guard the render thread
	 */
	public FrameRules(final DeviceCapabilities caps, final long index, final UploadTracker uploads, final RenderThreadGuard guard) {
		this.caps = Objects.requireNonNull(caps, "caps");
		this.index = index;
		this.uploads = Objects.requireNonNull(uploads, "uploads");
		this.guard = Objects.requireNonNull(guard, "guard");
	}

	/**
	 * Number of the frame.
	 * @return the index
	 */
	public long index() {
		return this.index;
	}

	/**
	 * Limits of the device.
	 * @return the capabilities
	 */
	DeviceCapabilities caps() {
		return this.caps;
	}

	/**
	 * Tell if the frame is closed.
	 * @return true after close()
	 */
	public boolean isClosed() {
		return this.closed;
	}

	/**
	 * Refuse a call from another thread or on a closed frame.
	 * @param operation name of the call, for the message
	 */
	public void requireOpen(final String operation) {
		this.guard.require(operation);
		if (this.closed) {
			throw new IllegalStateException(operation + ": frame " + this.index + " is closed");
		}
	}

	/**
	 * Refuse a call while a pass is open (copies, readbacks, debug groups and new passes are outside passes). For the operations an
	 * interruptible pass gives way to, {@link #requireNoPassInterrupting} is used instead.
	 * @param operation name of the call, for the message
	 */
	public void requireNoPass(final String operation) {
		requireOpen(operation);
		if (this.pass != null) {
			throw new IllegalStateException(operation + ": pass '" + this.pass.label() + "' is open (no nesting, no copy inside a pass)");
		}
	}

	/**
	 * Like {@link #requireNoPass}, except that an interruptible pass ({@link RenderPassDesc#onInterrupt()}) that is open is ended
	 * first, its owner told: the rule of the passes and copies (no nesting, no copy inside) stays for the other passes.
	 * @param operation name of the call, for the message
	 */
	private void requireNoPassInterrupting(final String operation) {
		requireOpen(operation);
		final PassRules open = this.pass;
		if (open != null && open.interruptible()) {
			open.interrupt();
		}
		requireNoPass(operation);
	}

	/** The pass whose owner is being told it was interrupted ({@link RenderPassDesc#onInterrupt()}), null when none. */
	void interruptNotifying(final PassRules interrupted) {
		this.notifying = interrupted;
	}

	/** The owner of the interrupted pass has been told. */
	void interruptNotified() {
		this.notifying = null;
	}

	/**
	 * Start a pass. An interruptible pass that is open is ended first.
	 * @param desc the pass
	 * @return the rules of the pass, to call before each draw command
	 * @throws IllegalStateException while the owner of an interrupted pass is being told ({@link RenderPassDesc#onInterrupt()}): the
	 *         callback only notes the interruption, the owner reopens its pass at its next draw
	 */
	public PassRules beginPass(final RenderPassDesc desc) {
		requireOpen("beginPass");
		if (this.notifying != null) {
			throw new IllegalStateException("beginPass: called from the interrupt callback of pass '" + this.notifying.label()
					+ "': the callback only notes that the pass was ended, reopen it at the next draw");
		}
		requireNoPassInterrupting("beginPass");
		Objects.requireNonNull(desc, "desc");
		final PassRules rules = new PassRules(this, desc);
		this.pass = rules;
		this.uploads.passBegan(rules);
		return rules;
	}

	void passEnded(final PassRules ended) {
		if (this.pass == ended) {
			this.pass = null;
			this.uploads.passEnded();
		}
	}

	void drawn(final GpuBuffer buffer) {
		this.uploads.onDraw(buffer);
	}

	void sampled(final GpuTexture texture) {
		this.uploads.onSample(texture);
	}

	/**
	 * Check a slice of the ring: made in this frame, with the right usage.
	 * @param slice the slice
	 * @param usage VERTEX, INDEX or UNIFORM
	 */
	public void checkSlice(final TransientSlice slice, final BufferUsage usage) {
		Objects.requireNonNull(slice, "slice");
		if (slice.frame() != this.index) {
			throw new IllegalStateException("a transient slice of frame " + slice.frame() + " is used in frame " + this.index
					+ ": the ring is recycled, take a new slice each frame");
		}
		RenderRules.requireAlive(slice.buffer(), "transient slice");
		if (!slice.buffer().desc().usage().contains(usage)) {
			throw new IllegalArgumentException("a transient slice of '" + slice.buffer().label() + "' is not " + usage);
		}
	}

	/**
	 * Check a ring allocation.
	 * @param bytes size asked
	 * @param what vertices, indices or uniforms
	 */
	public void checkTransient(final long bytes, final String what) {
		requireOpen("transient" + what);
		if (bytes <= 0) {
			throw new IllegalArgumentException("transient" + what + ": " + bytes + " bytes");
		}
	}

	/**
	 * Check a copy between buffers.
	 * @param source the source
	 * @param sourceOffset offset in the source
	 * @param target the target
	 * @param targetOffset offset in the target
	 * @param size bytes to copy
	 */
	public void copyBuffer(final GpuBuffer source, final long sourceOffset, final GpuBuffer target, final long targetOffset, final long size) {
		requireNoPassInterrupting("copyBuffer");
		RenderRules.requireAlive(source, "copyBuffer source");
		RenderRules.requireAlive(target, "copyBuffer target");
		if (!source.desc().usage().contains(BufferUsage.TRANSFER_SRC)) {
			throw new IllegalArgumentException("copyBuffer: '" + source.label() + "' is not TRANSFER_SRC");
		}
		if (!target.desc().usage().contains(BufferUsage.TRANSFER_DST)) {
			throw new IllegalArgumentException("copyBuffer: '" + target.label() + "' is not TRANSFER_DST");
		}
		if (size <= 0 || sourceOffset < 0 || targetOffset < 0 || sourceOffset + size > source.desc().size()
				|| targetOffset + size > target.desc().size()) {
			throw new IllegalArgumentException("copyBuffer: " + size + " bytes from " + sourceOffset + " to " + targetOffset
					+ " do not fit the buffers");
		}
		if (source == target && sourceOffset < targetOffset + size && targetOffset < sourceOffset + size) {
			throw new IllegalArgumentException("copyBuffer: the two ranges of '" + source.label() + "' overlap");
		}
		this.uploads.onCopy(source, sourceOffset, size);
		this.uploads.onCopy(target, targetOffset, size);
	}

	/**
	 * Check a copy between textures.
	 * @param source the source view
	 * @param rect rectangle of the source
	 * @param target the target view
	 * @param x left edge in the target
	 * @param y bottom edge in the target
	 */
	public void copyTexture(final TextureView source, final PixelRect rect, final TextureView target, final int x, final int y) {
		requireNoPassInterrupting("copyTexture");
		checkTransferViews(source, target, "copyTexture");
		if (source.texture().desc().format() != target.texture().desc().format()) {
			throw new IllegalArgumentException("copyTexture: formats differ (" + source.texture().desc().format() + ", "
					+ target.texture().desc().format() + "); use blit or a pass");
		}
		checkViewRect(source, rect, "copyTexture source");
		final PixelRect targetRect = new PixelRect(x, y, rect.width(), rect.height());
		checkViewRect(target, targetRect, "copyTexture target");
		requireApart(source, rect, target, targetRect, "copyTexture");
		this.recordCopy(source, rect, target, targetRect);
	}

	/**
	 * Check a scaled copy between textures. The window may be the target (its rows in the order of the API, bottom row first), when it has
	 * a single sample, never the source.
	 * @param source the source view
	 * @param sourceRect rectangle of the source
	 * @param target the target view
	 * @param targetRect rectangle of the target
	 * @param filter filter of the scaling
	 */
	public void blit(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
			final Filter filter) {
		requireNoPassInterrupting("blit");
		Objects.requireNonNull(filter, "filter");
		checkTransferViews(source, target, "blit");
		final TextureFormat from = source.texture().desc().format();
		final TextureFormat to = target.texture().desc().format();
		if (from.isDepth() != to.isDepth()) {
			throw new IllegalArgumentException("blit: " + from + " to " + to + " mixes colour and depth");
		}
		if (from.isDepth() && (from != to || filter != Filter.NEAREST)) {
			throw new IllegalArgumentException("blit: depth is copied between equal formats with NEAREST");
		}
		// what Vulkan can blit (FORMAT_FEATURE_BLIT_SRC, BLIT_DST, SAMPLED_IMAGE_FILTER_LINEAR); GL and the null backend say yes to all
		if (!this.caps.blitSourceFormats().contains(from)) {
			throw new IllegalArgumentException("blit: " + from + " ('" + source.texture().label() + "') cannot be the source of a blit on this device ("
					+ this.caps.backend() + "); draw it in a pass instead");
		}
		if (!this.caps.blitTargetFormats().contains(to)) {
			throw new IllegalArgumentException("blit: " + to + " ('" + target.texture().label() + "') cannot be the target of a blit on this device ("
					+ this.caps.backend() + "); draw into it in a pass instead");
		}
		if (filter == Filter.LINEAR && !this.caps.supportsBlit(from, to, filter)) {
			throw new IllegalArgumentException("blit: " + from + " ('" + source.texture().label() + "') cannot be read with LINEAR on this device ("
					+ this.caps.backend() + "); use NEAREST");
		}
		checkViewRect(source, sourceRect, "blit source");
		checkViewRect(target, targetRect, "blit target");
		requireApart(source, sourceRect, target, targetRect, "blit");
		if (filter == Filter.LINEAR && source.texture() == target.texture() && source.mipLevel() == target.mipLevel() && source.layer() == target.layer()) {
			// the filter reads the texels around the edge of the source rectangle: with two rectangles that share an edge, those the blit
			// writes; what it reads there is not defined by one order of work on both backends
			throw new IllegalArgumentException("blit: LINEAR within one level and layer of '" + source.texture().label() + "' (level " + source.mipLevel()
					+ ", layer " + source.layer() + ") reads texels the rectangles may share an edge on: use NEAREST, or blit into another texture");
		}
		this.recordCopy(source, sourceRect, target, targetRect);
	}

	/**
	 * Check a mip chain generation.
	 * @param texture the texture
	 */
	public void generateMipmaps(final GpuTexture texture) {
		requireNoPassInterrupting("generateMipmaps");
		RenderRules.requireAlive(texture, "generateMipmaps");
		final TextureDesc desc = texture.desc();
		if (desc.levelCount() == 1) {
			throw new IllegalArgumentException("generateMipmaps: '" + desc.label() + "' has one level (mipLevels 0 asks for the chain)");
		}
		if (desc.samples() > 1 || desc.format().isDepth()) {
			throw new IllegalArgumentException("generateMipmaps: '" + desc.label() + "' is a depth or multisample texture");
		}
		if (!desc.usage().contains(TextureUsage.TRANSFER_SRC) || !desc.usage().contains(TextureUsage.TRANSFER_DST)) {
			// Vulkan blits each level from the previous one: the image is a transfer source and target
			throw new IllegalArgumentException("generateMipmaps: '" + desc.label() + "' must be TRANSFER_SRC and TRANSFER_DST");
		}
		if (!this.caps.supportsMipmaps(desc.format())) {
			// Vulkan blits level n - 1 into level n with LINEAR: the format needs BLIT_SRC, BLIT_DST and a linear filter
			throw new IllegalArgumentException("generateMipmaps: " + desc.format() + " ('" + desc.label() + "') cannot be filtered by a blit on this device ("
					+ this.caps.backend() + "): make its levels yourself");
		}
		for (int level = 0; level < desc.levelCount(); level++) {
			for (int layer = 0; layer < desc.layers(); layer++) {
				this.uploads.onCopy(texture, new TextureRegion(0, 0, desc.levelWidth(level), desc.levelHeight(level), level, layer));
			}
		}
	}

	/** A copy or blit read and wrote these texels: no upload of the frame may follow (UploadTracker). */
	private void recordCopy(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect) {
		this.uploads.onCopy(source.texture(), new TextureRegion(sourceRect.x(), sourceRect.y(), sourceRect.width(), sourceRect.height(),
				source.mipLevel(), source.layer()));
		this.uploads.onCopy(target.texture(), new TextureRegion(targetRect.x(), targetRect.y(), targetRect.width(), targetRect.height(),
				target.mipLevel(), target.layer()));
	}

	/**
	 * Refuse a copy or a blit whose two rectangles are in the same level and layer of one texture and overlap: Vulkan does not define
	 * it (the layout of one subresource cannot be both a source and a target), OpenGL accepts some of it. Rectangles that share an edge
	 * are apart; a LINEAR blit between them is refused by {@link #blit}.
	 */
	private static void requireApart(final TextureView source, final PixelRect sourceRect, final TextureView target, final PixelRect targetRect,
			final String operation) {
		if (source.texture() == target.texture() && source.mipLevel() == target.mipLevel() && source.layer() == target.layer()
				&& sourceRect.x() < targetRect.x() + targetRect.width() && targetRect.x() < sourceRect.x() + sourceRect.width()
				&& sourceRect.y() < targetRect.y() + targetRect.height() && targetRect.y() < sourceRect.y() + sourceRect.height()) {
			throw new IllegalArgumentException(operation + ": the two rectangles of '" + source.texture().label() + "' (level " + source.mipLevel()
					+ ", layer " + source.layer() + ") overlap");
		}
	}

	/**
	 * Check a readback.
	 * @param source the view
	 * @param rect the rectangle
	 */
	public void readback(final TextureView source, final PixelRect rect) {
		requireNoPassInterrupting("readback");
		RenderRules.requireAlive(source.texture(), "readback");
		final TextureDesc desc = source.texture().desc();
		if (!desc.usage().contains(TextureUsage.TRANSFER_SRC)) {
			throw new IllegalArgumentException("readback: '" + desc.label() + "' is not TRANSFER_SRC");
		}
		if (desc.samples() > 1 || desc.format().isDepth()) {
			throw new IllegalArgumentException("readback: '" + desc.label() + "' is a depth or multisample texture (resolve it first)");
		}
		checkViewRect(source, rect, "readback");
	}

	private static void checkTransferViews(final TextureView source, final TextureView target, final String operation) {
		RenderRules.requireAlive(source.texture(), operation + " source");
		RenderRules.requireAlive(target.texture(), operation + " target");
		final TextureDesc from = source.texture().desc();
		final TextureDesc to = target.texture().desc();
		if (source.texture().isWindow()) {
			// the window is upside down in memory on Vulkan, and a source only without multisampling
			throw new IllegalArgumentException(operation + ": the window is not a source of a copy or a blit (captureWindow or readback reads it)");
		}
		if (target.texture().isWindow()) {
			if (!"blit".equals(operation)) {
				// a blit knows where the rows of the window are (the API's convention, bottom row first); a copy would put them where the memory is
				throw new IllegalArgumentException(operation + ": the window is the target of a blit, not of a copy (use blit with NEAREST at the same size)");
			}
			if (to.samples() > 1) {
				throw new IllegalArgumentException(operation + ": the window has " + to.samples() + " samples and a blit writes a single-sample image: draw a full-window pass"
						+ " (or ask for a window without multisampling)");
			}
		}
		if (!from.usage().contains(TextureUsage.TRANSFER_SRC)) {
			throw new IllegalArgumentException(operation + ": '" + from.label() + "' is not TRANSFER_SRC");
		}
		if (!to.usage().contains(TextureUsage.TRANSFER_DST)) {
			throw new IllegalArgumentException(operation + ": '" + to.label() + "' is not TRANSFER_DST");
		}
		if (from.samples() > 1 || to.samples() > 1) {
			throw new IllegalArgumentException(operation + ": a multisample texture goes through a pass resolve");
		}
	}

	private static void checkViewRect(final TextureView view, final PixelRect rect, final String operation) {
		Objects.requireNonNull(rect, "rect");
		RenderRules.checkRegion(view.texture().desc(), view.mipLevel(), view.layer(), rect.x(), rect.y(), rect.width(), rect.height(),
				operation);
	}

	/**
	 * Check the opening of a debug group. A group stays outside the passes (a pass interrupted inside it would split it), so an
	 * interruptible pass that is open is ended first, as a copy does: the group wraps the passes that follow.
	 * @param label name of the group
	 */
	public void pushDebugGroup(final String label) {
		requireNoPassInterrupting("pushDebugGroup");
		Objects.requireNonNull(label, "label");
		this.debugDepth++;
	}

	/** Check the closing of a debug group (an interruptible pass that is open is ended first, as for the opening). */
	public void popDebugGroup() {
		requireNoPassInterrupting("popDebugGroup");
		if (this.debugDepth == 0) {
			throw new IllegalStateException("popDebugGroup without pushDebugGroup");
		}
		this.debugDepth--;
	}

	/**
	 * Check a colour in a clear (not null).
	 * @param color the colour
	 */
	static void requireColor(final Color color) {
		if (color == null) {
			throw new IllegalArgumentException("a clear needs a colour");
		}
	}

	/**
	 * End the frame. The frame is closed even when this throws: a pass or a debug group left open is a bug of the caller.
	 * Closing twice does nothing.
	 */
	public void close() {
		this.guard.require("Frame.close");
		if (this.closed) {
			return;
		}
		this.closed = true;
		this.uploads.frameEnded();
		final PassRules open = this.pass;
		this.pass = null;
		if (open != null) {
			open.abandon();
			throw new IllegalStateException("frame " + this.index + " closed with pass '" + open.label() + "' still open");
		}
		if (this.debugDepth != 0) {
			throw new IllegalStateException("frame " + this.index + " closed with " + this.debugDepth + " debug group(s) still open");
		}
	}
}
