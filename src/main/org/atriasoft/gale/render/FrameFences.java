package org.atriasoft.gale.render;

import java.util.Objects;

/**
 * The frames in flight (RENDER_API.md section 2.10): when a frame ends, a fence goes after its commands; before frame
 * {@code n} begins, the fence of frame {@code n - framesInFlight}, which used the same region of the ring, is waited for.
 * Two frames in flight in GL too: the persistent ring needs it, and GL then behaves like Vulkan. Pure: the fences come
 * from a {@link Source} (glFenceSync on the device, a fake one in the tests).
 * <p>
 * A wait that lasts more than {@link #LOST_AFTER_NANOS} is a lost device: {@link DeviceLostException}.
 */
public final class FrameFences {
	/** Where the fences come from: a fence marks the commands sent so far (on GL, glFenceSync, glClientWaitSync, glDeleteSync). */
	public interface Source {
		/**
		 * Put a fence after the commands sent so far (GL: glFenceSync).
		 * @return the fence, not 0
		 */
		long insert();

		/**
		 * Wait for a fence, the commands submitted (GL: glClientWaitSync with the flush).
		 * @param fence the fence
		 * @param timeoutNanos the longest wait
		 * @return true once the fence is signalled, false when the time ran out
		 */
		boolean await(long fence, long timeoutNanos);

		/**
		 * Forget a fence (GL: glDeleteSync).
		 * @param fence the fence
		 */
		void delete(long fence);
	}

	/** Each wait lasts at most this long, then it is tried again until {@link #LOST_AFTER_NANOS}. */
	public static final long WAIT_STEP_NANOS = 1_000_000_000L;
	/** A frame the GPU has not finished after this long is a lost device. */
	public static final long LOST_AFTER_NANOS = 10_000_000_000L;

	private final Source source;
	private final long[] fences;
	private final long[] frames;

	/**
	 * @param source where the fences come from
	 * @param framesInFlight number of frames recorded while the GPU works
	 */
	public FrameFences(final Source source, final int framesInFlight) {
		this.source = Objects.requireNonNull(source, "source");
		if (framesInFlight <= 0) {
			throw new IllegalArgumentException("frames in flight: " + framesInFlight);
		}
		this.fences = new long[framesInFlight];
		this.frames = new long[framesInFlight];
	}

	private int slot(final long frameIndex) {
		return (int) Math.floorMod(frameIndex, (long) this.fences.length);
	}

	/**
	 * A frame is about to begin: wait until the GPU is done with the frame that used its slot.
	 * @param frameIndex the frame that begins
	 * @return the frame waited for, 0 when none was in flight in this slot
	 * @throws DeviceLostException when the GPU does not finish that frame in time
	 */
	public long awaitSlot(final long frameIndex) {
		final int slot = slot(frameIndex);
		final long fence = this.fences[slot];
		if (fence == 0L) {
			return 0L;
		}
		final long waited = this.frames[slot];
		long spent = 0L;
		while (!this.source.await(fence, FrameFences.WAIT_STEP_NANOS)) {
			spent += FrameFences.WAIT_STEP_NANOS;
			if (spent >= FrameFences.LOST_AFTER_NANOS) {
				throw new DeviceLostException("frame " + waited + " is not finished after " + spent / 1_000_000_000L + " s (frame "
						+ frameIndex + " waits for it)", "");
			}
		}
		this.source.delete(fence);
		this.fences[slot] = 0L;
		this.frames[slot] = 0L;
		return waited;
	}

	/**
	 * A frame ended: its fence goes after its commands.
	 * @param frameIndex the frame
	 */
	public void frameEnded(final long frameIndex) {
		final int slot = slot(frameIndex);
		if (this.fences[slot] != 0L) {
			throw new IllegalStateException("frame " + frameIndex + " ends while the fence of frame " + this.frames[slot]
					+ " in its slot was never waited for");
		}
		this.fences[slot] = this.source.insert();
		this.frames[slot] = frameIndex;
	}

	/**
	 * Number of frames whose fence is not waited for yet.
	 * @return the count
	 */
	public int inFlight() {
		int count = 0;
		for (final long fence : this.fences) {
			if (fence != 0L) {
				count++;
			}
		}
		return count;
	}

	/** Forget every fence (the device closes: the context finishes its work or goes away). */
	public void close() {
		for (int slot = 0; slot < this.fences.length; slot++) {
			if (this.fences[slot] != 0L) {
				this.source.delete(this.fences[slot]);
				this.fences[slot] = 0L;
				this.frames[slot] = 0L;
			}
		}
	}
}
