package org.atriasoft.gale.render;

import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The deletions a device runs for what it does not own ({@link RenderDevice#deferDestruction(Runnable)}), the same for every
 * backend: each one waits for the frames in flight of the frame that was the last begun when it was given. Any thread adds,
 * the render thread runs; nothing is locked. {@link #clear()} may come from another thread while the render thread runs.
 */
public final class DeferredDeletions {
	private static final Logger LOGGER = LoggerFactory.getLogger(DeferredDeletions.class);

	/** A queued deletion; compared by identity, so that {@link ConcurrentLinkedQueue#remove(Object)} takes exactly this entry. */
	private static final class Deferred {
		private final Runnable deletion;
		private final long frame;

		Deferred(final Runnable deletion, final long frame) {
			this.deletion = deletion;
			this.frame = frame;
		}

		Runnable deletion() {
			return this.deletion;
		}

		long frame() {
			return this.frame;
		}
	}

	private final ConcurrentLinkedQueue<Deferred> queue = new ConcurrentLinkedQueue<>();

	/**
	 * Queue a deletion. Any thread.
	 * @param deletion the work
	 * @param frame the last frame begun when it is given (0 before the first one)
	 */
	public void add(final Runnable deletion, final long frame) {
		this.queue.add(new Deferred(Objects.requireNonNull(deletion, "deletion"), frame));
	}

	/**
	 * Run, in order, the deletions whose frames in flight are over: the frame {@code frameIndex} begins. It stops at the first
	 * one not due yet and the ones behind it wait with it (later than due, never sooner: a thread may queue with the number of
	 * the frame before the one just begun, behind a deletion of the new one); what a deletion queues while they run carries the
	 * frame that begins, so it waits for its own frames. Render thread.
	 * @param frameIndex the frame that begins
	 * @param framesInFlight frames in flight of the device
	 */
	public void runDue(final long frameIndex, final int framesInFlight) {
		Deferred head = this.queue.peek();
		while (head != null && head.frame() + framesInFlight <= frameIndex) {
			// a clear() from another thread (the device closes off the render thread) may have taken the head since the peek:
			// the entry is run only by whoever removes it, so it never runs twice and no other entry is taken in its place
			if (this.queue.remove(head)) {
				DeferredDeletions.run(head.deletion());
			}
			head = this.queue.peek();
		}
	}

	/** Run every deletion left, in order, now (the device closes on the render thread). Render thread. */
	public void runAll() {
		Deferred head = this.queue.poll();
		while (head != null) {
			DeferredDeletions.run(head.deletion());
			head = this.queue.poll();
		}
	}

	/** Forget the deletions left (the device closes off the render thread: the context is going away). */
	public void clear() {
		this.queue.clear();
	}

	/**
	 * Number of deletions waiting.
	 * @return the count
	 */
	public int size() {
		return this.queue.size();
	}

	private static void run(final Runnable deletion) {
		try {
			deletion.run();
		} catch (final RuntimeException ex) {
			// one failing deletion does not keep the others, nor the frame, from going on
			LOGGER.error("A deferred deletion failed", ex);
		}
	}
}
