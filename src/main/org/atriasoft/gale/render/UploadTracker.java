package org.atriasoft.gale.render;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * The upload rule of §2.2, the same for every backend: a DYNAMIC buffer changes at most once per frame, and never
 * after a draw of the frame used it (Vulkan applies the upload before the passes, GL at the next draw: only the
 * rule keeps both backends drawing the same). Uploads made between two frames count for the next one.
 */
public final class UploadTracker {
	private final Set<GpuBuffer> uploaded = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Set<GpuBuffer> drawn = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * Record an upload to a buffer.
	 * @param buffer the buffer
	 * @throws IllegalStateException when the buffer was already uploaded or drawn in this frame
	 */
	public void onUpload(final GpuBuffer buffer) {
		if (this.drawn.contains(buffer)) {
			throw new IllegalStateException("buffer " + buffer.label()
					+ " was already drawn in this frame: a DYNAMIC buffer changes between frames, use the ring for what changes between draws");
		}
		if (!this.uploaded.add(buffer)) {
			throw new IllegalStateException("buffer " + buffer.label()
					+ " was already uploaded in this frame: at most one upload per frame");
		}
	}

	/**
	 * Record that a draw reads a buffer.
	 * @param buffer the buffer
	 */
	public void onDraw(final GpuBuffer buffer) {
		this.drawn.add(buffer);
	}

	/** The frame is over: the next uploads and draws start from scratch. */
	public void frameEnded() {
		this.uploaded.clear();
		this.drawn.clear();
	}
}
