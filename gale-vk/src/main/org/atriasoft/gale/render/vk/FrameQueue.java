package org.atriasoft.gale.render.vk;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * What waits for the frames in flight of the frame it is tagged with (RENDER_VULKAN.md sections 4.5 and 5): an object given to
 * destroyLater while frame {@code k} was the last begun, the staging of the uploads frame {@code k} recorded, a readback buffer
 * of frame {@code k}. Each one is due when frame {@code k + framesInFlight} begins, the rule of the GL frames: by then
 * beginFrame waited for the timeline to reach {@code k}, so the GPU is done with it. Any thread adds (a release of a
 * resource), the render thread takes. Pure: no Vulkan call, the items are the device's.
 * @param <T> what waits
 */
final class FrameQueue<T> {
	/** An item and its frame; compared by identity, so that a removal takes exactly this entry. */
	private static final class Entry<T> {
		private final T item;
		private final long frame;

		Entry(final T item, final long frame) {
			this.item = item;
			this.frame = frame;
		}
	}

	private final ConcurrentLinkedQueue<Entry<T>> queue = new ConcurrentLinkedQueue<>();
	private final int framesInFlight;

	/**
	 * @param framesInFlight frames recorded while the GPU works (2)
	 */
	FrameQueue(final int framesInFlight) {
		if (framesInFlight <= 0) {
			throw new IllegalArgumentException("frames in flight: " + framesInFlight);
		}
		this.framesInFlight = framesInFlight;
	}

	/**
	 * Queue an item. Any thread.
	 * @param item what waits
	 * @param frame the frame it waits for: the last one begun when it is given (0 before the first one)
	 */
	void add(final T item, final long frame) {
		this.queue.add(new Entry<>(item, frame));
	}

	/**
	 * Take the items whose frames in flight are over: frame {@code beginning} begins. Every due item is taken, in the order
	 * they were added, even behind one that is not due yet (a thread may queue with the number of the frame before the one just
	 * begun). Render thread.
	 * @param beginning the frame that begins
	 * @return the items, to release now
	 */
	List<T> takeDue(final long beginning) {
		final List<T> due = new ArrayList<>();
		this.queue.removeIf(entry -> {
			if (entry.frame + this.framesInFlight <= beginning) {
				due.add(entry.item);
				return true;
			}
			return false;
		});
		return due;
	}

	/**
	 * Take every item, due or not (the device closes, the GPU idle). Render thread.
	 * @return the items, in the order they were added
	 */
	List<T> takeAll() {
		final List<T> all = new ArrayList<>();
		Entry<T> entry = this.queue.poll();
		while (entry != null) {
			all.add(entry.item);
			entry = this.queue.poll();
		}
		return all;
	}

	/** Forget every item (the device is abandoned: nothing of it is touched any more). Any thread. */
	void clear() {
		this.queue.clear();
	}

	/**
	 * Number of items waiting.
	 * @return the count
	 */
	int size() {
		return this.queue.size();
	}
}
