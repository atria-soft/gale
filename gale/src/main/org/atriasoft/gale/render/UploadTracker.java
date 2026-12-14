package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.Arrays;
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
 * is ordered with the uploads that follow it: an upload to bytes or texels it read or wrote (the buffer byte by byte, the texture
 * texel by texel) is told so ({@code onUpload} returns true) and the backend that defers its uploads (Vulkan) records it at its
 * place among the commands, as GL does by running it at the call. That needs no pass open: a pass is a stretch of commands that
 * nothing can be copied into, so an upload that follows a copy ends an interruptible pass that is open (as the copy did) and is refused
 * inside any other.
 */
public final class UploadTracker {
	private final Map<GpuBuffer, List<long[]>> uploadedRanges = new IdentityHashMap<>();
	private final Set<GpuBuffer> drawn = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<GpuTexture, List<TextureRegion>> uploadedRegions = new IdentityHashMap<>();
	private final Set<GpuTexture> sampled = Collections.newSetFromMap(new IdentityHashMap<>());
	private final Map<GpuBuffer, List<long[]>> copiedBufferRanges = new IdentityHashMap<>();
	private final Map<GpuTexture, List<TextureRegion>> copiedRegions = new IdentityHashMap<>();
	/**
	 * The last few textures and buffers noted by {@link #onSample} and {@link #onDraw}: consecutive draws use the same ones, which are in
	 * the sets already, so the hash of the identity set is not paid again for them. The sets stay the truth ({@link #onUpload} reads them).
	 */
	private static final int RECENT = 4;
	private final GpuTexture[] recentSampled = new GpuTexture[UploadTracker.RECENT];
	private final GpuBuffer[] recentDrawn = new GpuBuffer[UploadTracker.RECENT];
	private int nextSampled;
	private int nextDrawn;
	private PassRules pass;

	/**
	 * Record an upload to a range of a buffer.
	 * @param buffer the buffer
	 * @param offset first byte written
	 * @param size bytes written
	 * @return true when a copy of the frame read or wrote some of these bytes: the upload comes after it, in the order of the calls
	 * @throws FrameRuleException when the buffer was already drawn in this frame, or the range overlaps an upload of the frame
	 * @throws IllegalStateException when the upload follows a copy while a pass that cannot be interrupted is open
	 */
	public boolean onUpload(final GpuBuffer buffer, final long offset, final long size) {
		if (this.drawn.contains(buffer)) {
			throw new FrameRuleException("buffer " + buffer.label()
					+ " was already drawn in this frame: a DYNAMIC buffer changes between frames, use the ring for what changes between draws");
		}
		boolean afterCopy = false;
		for (final long[] copied : this.copiedBufferRanges.getOrDefault(buffer, List.of())) {
			if (UploadTracker.overlap(copied, offset, size)) {
				afterCopy = true;
			}
		}
		if (afterCopy) {
			this.endPassForUpload("buffer " + buffer.label() + ": the bytes " + offset + ".." + (offset + size)
					+ " were copied from or to earlier in this frame");
		}
		final List<long[]> ranges = this.uploadedRanges.computeIfAbsent(buffer, key -> new ArrayList<>());
		for (final long[] done : ranges) {
			if (UploadTracker.overlap(done, offset, size)) {
				throw new FrameRuleException("buffer " + buffer.label() + ": the bytes " + offset + ".." + (offset + size)
						+ " overlap an upload already made in this frame: at most one upload per frame");
			}
		}
		ranges.add(new long[] { offset, size });
		return afterCopy;
	}

	/**
	 * Record an upload to a texture.
	 * @param texture the texture
	 * @param region the texels written
	 * @return true when a copy, a blit or a mip chain of the frame read or wrote some of these texels: the upload comes after it, in the
	 *         order of the calls
	 * @throws FrameRuleException when a draw of the frame sampled the texture, or the region overlaps an upload of the frame
	 * @throws IllegalStateException when the upload follows a copy while a pass that cannot be interrupted is open
	 */
	public boolean onUpload(final GpuTexture texture, final TextureRegion region) {
		if (this.sampled.contains(texture)) {
			throw new FrameRuleException("texture " + texture.label()
					+ " was already sampled in this frame: upload before the first draw that samples it (an atlas grows before drawing)");
		}
		boolean afterCopy = false;
		for (final TextureRegion copied : this.copiedRegions.getOrDefault(texture, List.of())) {
			if (UploadTracker.overlap(copied, region)) {
				afterCopy = true;
			}
		}
		if (afterCopy) {
			this.endPassForUpload("texture " + texture.label() + ": the region " + region.x() + "," + region.y() + " " + region.width() + "x"
					+ region.height() + " was copied from or to earlier in this frame (a blit, a copy or the mip chain)");
		}
		final List<TextureRegion> regions = this.uploadedRegions.computeIfAbsent(texture, key -> new ArrayList<>());
		for (final TextureRegion done : regions) {
			if (UploadTracker.overlap(done, region)) {
				throw new FrameRuleException("texture " + texture.label() + ": the region " + region.x() + "," + region.y() + " "
						+ region.width() + "x" + region.height() + " overlaps an upload already made in this frame: at most one upload per frame");
			}
		}
		regions.add(region);
		return afterCopy;
	}

	/**
	 * An upload that follows a copy is recorded between the passes, as the copy is: an interruptible pass that is open is ended first
	 * (as the copy itself ended it), any other pass refuses it.
	 */
	private void endPassForUpload(final String what) {
		final PassRules open = this.pass;
		if (open == null) {
			return;
		}
		if (!open.interruptible()) {
			throw new IllegalStateException(what + " and a pass is open: the upload follows the copy, close the pass '" + open.label() + "' first");
		}
		open.interrupt();
	}

	/**
	 * A pass of the frame opens: nothing can be copied inside it.
	 * @param opened its rules
	 */
	void passBegan(final PassRules opened) {
		this.pass = opened;
	}

	/** The pass of the frame is over. */
	void passEnded() {
		this.pass = null;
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
		for (final GpuTexture recent : this.recentSampled) {
			if (recent == texture) {
				return;
			}
		}
		this.sampled.add(texture);
		this.recentSampled[this.nextSampled] = texture;
		this.nextSampled = (this.nextSampled + 1) % UploadTracker.RECENT;
	}

	/**
	 * Record that a draw reads a buffer.
	 * @param buffer the buffer
	 */
	public void onDraw(final GpuBuffer buffer) {
		for (final GpuBuffer recent : this.recentDrawn) {
			if (recent == buffer) {
				return;
			}
		}
		this.drawn.add(buffer);
		this.recentDrawn[this.nextDrawn] = buffer;
		this.nextDrawn = (this.nextDrawn + 1) % UploadTracker.RECENT;
	}

	/** The frame is over: the next uploads and draws start from scratch. */
	public void frameEnded() {
		this.uploadedRanges.clear();
		this.drawn.clear();
		this.uploadedRegions.clear();
		this.sampled.clear();
		Arrays.fill(this.recentSampled, null);
		Arrays.fill(this.recentDrawn, null);
		this.copiedBufferRanges.clear();
		this.copiedRegions.clear();
		this.pass = null;
	}
}
