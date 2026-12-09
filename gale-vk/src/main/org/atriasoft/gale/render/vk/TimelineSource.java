package org.atriasoft.gale.render.vk;

import org.atriasoft.gale.render.FrameFences;

/**
 * The fences of the frames on the timeline semaphore (RENDER_VULKAN.md section 5, decision V3), for {@link FrameFences}: the
 * submission of frame {@code n} brings the timeline to {@code n}, so the fence of a frame is its number, waited for by
 * {@code vkWaitSemaphores}; nothing to delete. {@link FrameFences} keeps the rest of the GL rules: frame {@code n} waits for frame
 * {@code n - framesInFlight}, by steps, and a wait of more than 10 s is a lost device. Pure: the wait is given by the device.
 * Render thread.
 */
final class TimelineSource implements FrameFences.Source {
	/** Waits until the timeline reaches a value (vkWaitSemaphores). */
	@FunctionalInterface
	interface Waiter {
		/**
		 * Wait for a value of the timeline.
		 * @param value the value
		 * @param timeoutNanos the longest wait
		 * @return true once the timeline reached it, false when the time ran out
		 */
		boolean await(final long value, final long timeoutNanos);
	}

	private final Waiter waiter;
	private long submitted;

	/**
	 * @param waiter the wait on the timeline
	 */
	TimelineSource(final Waiter waiter) {
		this.waiter = waiter;
	}

	/**
	 * A frame was submitted: its submission signals the timeline with its number. Called before
	 * {@link FrameFences#frameEnded(long)}.
	 * @param frame the frame, above the last one submitted
	 */
	void submitted(final long frame) {
		if (frame <= this.submitted) {
			throw new IllegalStateException("frame " + frame + " submitted after frame " + this.submitted + ": the timeline only grows");
		}
		this.submitted = frame;
	}

	/**
	 * The last frame submitted.
	 * @return its number, 0 before the first one
	 */
	long lastSubmitted() {
		return this.submitted;
	}

	/** The fence of the frame just submitted: its value on the timeline. */
	@Override
	public long insert() {
		if (this.submitted == 0L) {
			throw new IllegalStateException("no frame was submitted: the timeline has no value to wait for");
		}
		return this.submitted;
	}

	@Override
	public boolean await(final long fence, final long timeoutNanos) {
		return this.waiter.await(fence, timeoutNanos);
	}

	/** A value of the timeline is nothing to free. */
	@Override
	public void delete(final long fence) {
	}
}
