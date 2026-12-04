package org.atriasoft.gale.render.vk;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.atriasoft.gale.render.PixelData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The window captures of the frames submitted, waiting for the GPU (RENDER_VULKAN.md section 5, the contract of
 * {@code Frame.captureWindow} in RENDER_API.md section 2.10). A frame that asked one copies its window into a readback buffer
 * in its own submission; once the timeline reached the frame, the buffer is read once and the consumers run in the order they
 * were asked, the frames in their order. The device delivers those of the frames before {@code n} when frame {@code n} begins
 * (after the frame closed, no later than the next beginFrame), and every one left when the application ends
 * ({@code flushCaptures}) or the device closes; an abandoned device drops them (the GPU may be lost: nothing is read). A
 * consumer or a read that fails is logged and stops nothing else; the buffer is released whatever happens. Pure: the read and
 * the release are given by the device. Render thread.
 */
final class PendingCaptures {
	private static final Logger LOGGER = LoggerFactory.getLogger(PendingCaptures.class);

	/** The captures of one frame. */
	private record Pending(long frame, List<Consumer<PixelData>> consumers, Supplier<PixelData> read, Runnable release) {
	}

	private final Deque<Pending> pending = new ArrayDeque<>();

	/**
	 * The captures a frame asked, its copy submitted.
	 * @param frame the frame, above those already given
	 * @param consumers the consumers, in the order they were asked
	 * @param read reads the copy, rows top-down, RGBA8 (once the timeline reached the frame)
	 * @param release gives the readback buffer back
	 */
	void add(final long frame, final List<Consumer<PixelData>> consumers, final Supplier<PixelData> read, final Runnable release) {
		if (!this.pending.isEmpty() && this.pending.peekLast().frame() >= frame) {
			throw new IllegalArgumentException("captures of frame " + frame + " after those of frame " + this.pending.peekLast().frame());
		}
		this.pending.addLast(new Pending(frame, List.copyOf(consumers), read, release));
	}

	/**
	 * Whether no capture waits.
	 * @return true when none
	 */
	boolean isEmpty() {
		return this.pending.isEmpty();
	}

	/**
	 * The last frame whose captures wait: the timeline value to wait for before delivering them all.
	 * @return the frame, 0 when none waits
	 */
	long lastFrame() {
		return this.pending.isEmpty() ? 0L : this.pending.peekLast().frame();
	}

	/**
	 * The first frame whose captures wait.
	 * @return the frame, 0 when none waits
	 */
	long firstFrame() {
		return this.pending.isEmpty() ? 0L : this.pending.peekFirst().frame();
	}

	/**
	 * Deliver the captures of the frames up to one, in order; the caller waited for the timeline to reach it.
	 * @param frame the last frame delivered
	 * @return the number of consumers run
	 */
	int deliverUpTo(final long frame) {
		int delivered = 0;
		while (!this.pending.isEmpty() && this.pending.peekFirst().frame() <= frame) {
			delivered += PendingCaptures.deliver(this.pending.pollFirst());
		}
		return delivered;
	}

	/**
	 * Deliver every capture left, in order; the caller waited for the GPU.
	 * @return the number of consumers run
	 */
	int deliverAll() {
		return deliverUpTo(Long.MAX_VALUE);
	}

	/**
	 * Release the buffers without reading them nor running a consumer (the device is abandoned).
	 * @return the number of consumers dropped
	 */
	int dropAll() {
		int dropped = 0;
		while (!this.pending.isEmpty()) {
			final Pending one = this.pending.pollFirst();
			dropped += one.consumers().size();
			PendingCaptures.release(one);
		}
		return dropped;
	}

	private static int deliver(final Pending one) {
		int delivered = 0;
		try {
			final PixelData pixels = one.read().get();
			for (final Consumer<PixelData> consumer : one.consumers()) {
				try {
					consumer.accept(pixels);
					delivered++;
				} catch (final RuntimeException ex) {
					LOGGER.error("A window capture of frame {} failed in its consumer", one.frame(), ex);
				}
			}
		} catch (final RuntimeException ex) {
			LOGGER.error("The window of frame {} could not be read for its {} capture(s)", one.frame(), one.consumers().size(), ex);
		} finally {
			PendingCaptures.release(one);
		}
		return delivered;
	}

	private static void release(final Pending one) {
		try {
			one.release().run();
		} catch (final RuntimeException ex) {
			LOGGER.error("The readback buffer of the capture of frame {} could not be released", one.frame(), ex);
		}
	}
}
