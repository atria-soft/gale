package org.atriasoft.gale.render;

/**
 * Where the transient slices of a frame go in the ring buffer (RENDER_API.md section 2.2): the buffer holds one region per
 * frame in flight, a frame takes its slices one after the other in its own region (a bump allocator, aligned), and the
 * region of a frame is recycled when that frame begins again, once its fence said the GPU is done with it.
 * <p>
 * <b>Exhaustion</b>: a frame that asks for more than its region holds makes the ring grow; the region doubles until the
 * request fits, up to {@link #MAX_REGION_BYTES} (past it: a {@link RenderException} that says so, never a silent cut).
 * The backend then makes a new buffer of the new size; the current frame goes on at the start of its region in the new
 * buffer, the slices taken before stay in the old one, which is deleted once the frames in flight are over. Pure: no
 * OpenGL call, the buffers are the backend's.
 */
public final class RingAllocator {
	/** Largest region of one frame. */
	public static final long MAX_REGION_BYTES = 256L << 20;
	/** A region is a multiple of this, so that each region starts aligned for any block offset (at most 256 in GL and Vulkan). */
	public static final long REGION_GRANULARITY = 4096L;

	private final int slots;
	private long regionBytes;
	private long frame = -1L;
	private long base;
	private long cursor;

	/**
	 * @param regionBytes size of the region of one frame, rounded up to {@link #REGION_GRANULARITY}
	 * @param slots number of frames in flight
	 */
	public RingAllocator(final long regionBytes, final int slots) {
		if (regionBytes <= 0 || regionBytes > RingAllocator.MAX_REGION_BYTES || slots <= 0) {
			throw new IllegalArgumentException("ring of " + slots + " regions of " + regionBytes + " bytes");
		}
		this.regionBytes = RingAllocator.roundUp(regionBytes, RingAllocator.REGION_GRANULARITY);
		this.slots = slots;
	}

	private static long roundUp(final long value, final long alignment) {
		return (value + alignment - 1) / alignment * alignment;
	}

	/**
	 * Size of the region of one frame.
	 * @return bytes
	 */
	public long regionBytes() {
		return this.regionBytes;
	}

	/**
	 * Size of the buffer that holds the regions of all the frames in flight.
	 * @return bytes
	 */
	public long bufferBytes() {
		return this.regionBytes * this.slots;
	}

	/**
	 * Size of the buffer that would hold the regions of all the frames in flight once the ring grew.
	 * @param newRegionBytes the size returned by {@link #grownRegion}
	 * @return bytes
	 */
	public long bufferBytesFor(final long newRegionBytes) {
		return newRegionBytes * this.slots;
	}

	/**
	 * Bytes taken by the current frame in its region.
	 * @return bytes
	 */
	public long used() {
		return this.cursor;
	}

	/**
	 * A frame begins: its region is recycled (the caller waited for the fence of the frame that used it before).
	 * @param frameIndex number of the frame
	 */
	public void beginFrame(final long frameIndex) {
		this.frame = frameIndex;
		this.base = Math.floorMod(frameIndex, (long) this.slots) * this.regionBytes;
		this.cursor = 0L;
	}

	/**
	 * Take a slice in the region of the current frame.
	 * @param bytes size, above 0
	 * @param alignment alignment of the offset, a power of two up to {@link #REGION_GRANULARITY}
	 * @return the offset in the buffer, or -1 when the region of this frame has no room left (see {@link #grownRegion})
	 */
	public long allocate(final long bytes, final long alignment) {
		if (this.frame < 0) {
			throw new IllegalStateException("no frame has begun");
		}
		if (bytes <= 0 || alignment <= 0 || Long.bitCount(alignment) != 1 || alignment > RingAllocator.REGION_GRANULARITY) {
			throw new IllegalArgumentException(bytes + " bytes aligned on " + alignment);
		}
		final long start = RingAllocator.roundUp(this.cursor, alignment);
		if (start + bytes > this.regionBytes) {
			return -1L;
		}
		this.cursor = start + bytes;
		return this.base + start;
	}

	/**
	 * The size the region must grow to so that a request that did not fit fits at the start of a new region.
	 * @param bytes size of the request
	 * @return the new region size: the current one doubled until it holds the request
	 * @throws RenderException when that is above {@link #MAX_REGION_BYTES}
	 */
	public long grownRegion(final long bytes) {
		long region = this.regionBytes * 2;
		while (region < bytes && region <= RingAllocator.MAX_REGION_BYTES) {
			region *= 2;
		}
		if (region > RingAllocator.MAX_REGION_BYTES) {
			throw new RenderException("ring", "exhausted: frame " + this.frame + " asks for " + bytes + " bytes after " + this.cursor
					+ ", a frame holds at most " + RingAllocator.MAX_REGION_BYTES + " bytes of transient data", "");
		}
		return region;
	}

	/**
	 * The backend made a new buffer with regions of a new size: the current frame goes on at the start of its region in it.
	 * @param newRegionBytes the size returned by {@link #grownRegion}
	 */
	public void grow(final long newRegionBytes) {
		if (newRegionBytes <= this.regionBytes || newRegionBytes % RingAllocator.REGION_GRANULARITY != 0) {
			throw new IllegalArgumentException("a ring grows to a larger multiple of " + RingAllocator.REGION_GRANULARITY + ": " + newRegionBytes);
		}
		this.regionBytes = newRegionBytes;
		this.base = this.frame < 0 ? 0L : Math.floorMod(this.frame, (long) this.slots) * this.regionBytes;
		this.cursor = 0L;
	}
}
