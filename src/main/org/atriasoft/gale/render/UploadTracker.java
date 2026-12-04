package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The upload rule of §2.2, the same for every backend: a DYNAMIC buffer changes at most once per frame, byte by byte (two
 * uploads to ranges that do not overlap are fine), and never after a draw of the frame used it (Vulkan applies the upload before
 * the passes, GL at the next draw: only the rule keeps both backends drawing the same). A texture follows the same rule texel by texel: a level and layer
 * region is uploaded at most once per frame (two uploads to different regions, such as the six faces of a cube or
 * two glyphs of an atlas, are fine), and never once a draw of the frame sampled the texture. A draw samples what the
 * sets it uses hold; a DYNAMIC buffer bound as a block counts as drawn. Uploads made between two frames count for
 * the next one. A copy, a blit or a mip chain of the frame (commands recorded after the uploads on Vulkan, run at once on GL)
 * leaves the same rule: nothing it read or wrote is uploaded afterwards in the frame (an upload would come before it on Vulkan,
 * after it on GL), the buffer byte by byte and the texture texel by texel.
 */
public final class UploadTracker {
	private final Map<GpuBuffer, List<long[]>> uploadedRanges = new IdentityHashMap<>();
	private final Set<GpuBuffer> drawn = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<GpuTexture, List<TextureRegion>> uploadedRegions = new IdentityHashMap<>();
	private final Set<GpuTexture> sampled = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<GpuBuffer, List<long[]>> copiedBufferRanges = new IdentityHashMap<>();
	private final Map<GpuTexture, List<TextureRegion>> copiedRegions = new IdentityHashMap<>();

	/**
	 * Record an upload to a range of a buffer.
	 * @param buffer the buffer
	 * @param offset first byte written
	 * @param size bytes written
	 * @throws IllegalStateException when the buffer was already drawn in this frame, or the range overlaps an upload of the frame
	 *         or a range a copy of the frame read or wrote
	 */
	public void onUpload(final GpuBuffer buffer, final long offset, final long size) {
		if (this.drawn.contains(buffer)) {
			throw new IllegalStateException("buffer " + buffer.label()
					+ " was already drawn in this frame: a DYNAMIC buffer changes between frames, use the ring for what changes between draws");
		}
		for (final long[] copied : this.copiedBufferRanges.getOrDefault(buffer, List.of())) {
			if (UploadTracker.overlap(copied, offset, size)) {
				throw new IllegalStateException("buffer " + buffer.label() + ": the bytes " + offset + ".." + (offset + size)
						+ " were already copied from or to in this frame: upload before the first copy that uses them");
			}
		}
		final List<long[]> ranges = this.uploadedRanges.computeIfAbsent(buffer, key -> new ArrayList<>());
		for (final long[] done : ranges) {
			if (UploadTracker.overlap(done, offset, size)) {
				throw new IllegalStateException("buffer " + buffer.label() + ": the bytes " + offset + ".." + (offset + size)
						+ " overlap an upload already made in this frame: at most one upload per frame");
			}
		}
		ranges.add(new long[] { offset, size });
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
		for (final TextureRegion copied : this.copiedRegions.getOrDefault(texture, List.of())) {
			if (UploadTracker.overlap(copied, region)) {
				throw new IllegalStateException("texture " + texture.label() + ": the region " + region.x() + "," + region.y() + " "
						+ region.width() + "x" + region.height() + " was already copied from or to in this frame (a blit, a copy or the mip chain):"
						+ " upload before the first copy that uses it");
			}
		}
		final List<TextureRegion> regions = this.uploadedRegions.computeIfAbsent(texture, key -> new ArrayList<>());
		for (final TextureRegion done : regions) {
			if (UploadTracker.overlap(done, region)) {
				throw new IllegalStateException("texture " + texture.label() + ": the region " + region.x() + "," + region.y() + " "
						+ region.width() + "x" + region.height() + " overlaps an upload already made in this frame: at most one upload per frame");
			}
		}
		regions.add(region);
	}

	/**
	 * Record that a copy reads or writes a range of a buffer.
	 * @param buffer the buffer
	 * @param offset first byte
	 * @param size bytes
	 */
	public void onCopy(final GpuBuffer buffer, final long offset, final long size) {
		this.copiedBufferRanges.computeIfAbsent(buffer, key -> new ArrayList<>()).add(new long[] { offset, size });
	}

	/**
	 * Record that a copy, a blit or a mip chain reads or writes texels of a texture.
	 * @param texture the texture
	 * @param region the texels
	 */
	public void onCopy(final GpuTexture texture, final TextureRegion region) {
		this.copiedRegions.computeIfAbsent(texture, key -> new ArrayList<>()).add(region);
	}

	private static boolean overlap(final long[] range, final long offset, final long size) {
		return size > 0 && range[1] > 0 && range[0] < offset + size && offset < range[0] + range[1];
	}

	private static boolean overlap(final TextureRegion a, final TextureRegion b) {
		return a.mipLevel() == b.mipLevel() && a.layer() == b.layer() && a.x() < b.x() + b.width() && b.x() < a.x() + a.width()
				&& a.y() < b.y() + b.height() && b.y() < a.y() + a.height();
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
		this.uploadedRanges.clear();
		this.drawn.clear();
		this.uploadedRegions.clear();
		this.sampled.clear();
		this.copiedBufferRanges.clear();
		this.copiedRegions.clear();
	}
}
