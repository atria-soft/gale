package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The upload rule of §2.2, the same for every backend: a DYNAMIC buffer changes at most once per frame, and never
 * after a draw of the frame used it (Vulkan applies the upload before the passes, GL at the next draw: only the
 * rule keeps both backends drawing the same). A texture follows the same rule texel by texel: a level and layer
 * region is uploaded at most once per frame (two uploads to different regions, such as the six faces of a cube or
 * two glyphs of an atlas, are fine), and never once a draw of the frame sampled the texture. A draw samples what the
 * sets it uses hold; a DYNAMIC buffer bound as a block counts as drawn. Uploads made between two frames count for
 * the next one.
 */
public final class UploadTracker {
	private final Set<GpuBuffer> uploaded = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Set<GpuBuffer> drawn = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<GpuTexture, List<TextureRegion>> uploadedRegions = new IdentityHashMap<>();
	private final Set<GpuTexture> sampled = Collections.newSetFromMap(new IdentityHashMap<>());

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
	 * Record an upload to a texture.
	 * @param texture the texture
	 * @param region the texels written
	 * @throws IllegalStateException when a draw of the frame sampled the texture, or the region overlaps an upload of the frame
	 */
	public void onUpload(final GpuTexture texture, final TextureRegion region) {
		if (this.sampled.contains(texture)) {
			throw new IllegalStateException("texture " + texture.label()
					+ " was already sampled in this frame: upload before the first draw that samples it (an atlas grows before drawing)");
		}
		final List<TextureRegion> regions = this.uploadedRegions.computeIfAbsent(texture, key -> new ArrayList<>());
		for (final TextureRegion done : regions) {
			if (done.mipLevel() == region.mipLevel() && done.layer() == region.layer() && done.x() < region.x() + region.width()
					&& region.x() < done.x() + done.width() && done.y() < region.y() + region.height()
					&& region.y() < done.y() + done.height()) {
				throw new IllegalStateException("texture " + texture.label() + ": the region " + region.x() + "," + region.y() + " "
						+ region.width() + "x" + region.height() + " overlaps an upload already made in this frame: at most one upload per frame");
			}
		}
		regions.add(region);
	}

	/**
	 * Record that a draw samples a texture.
	 * @param texture the texture
	 */
	public void onSample(final GpuTexture texture) {
		this.sampled.add(texture);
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
		this.uploadedRegions.clear();
		this.sampled.clear();
	}
}
