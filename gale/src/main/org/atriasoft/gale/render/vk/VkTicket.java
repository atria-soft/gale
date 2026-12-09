package org.atriasoft.gale.render.vk;

import java.lang.foreign.ValueLayout;

import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;

/**
 * A readback of the Vulkan device (RENDER_VULKAN.md section 5): its frame copies the pixels into a buffer of host memory, ready
 * once the timeline reaches the frame. {@link #await()} waits for it after the frame closed (before, it throws: the copy is
 * not submitted yet), reads the buffer once, puts the rows top-down and gives the buffer back. The device reads the tickets left
 * when frame {@code n + framesInFlight} begins (the wait is done by then), so a ticket never awaited holds no buffer for long; a
 * closed device reads those of the frames submitted, an abandoned one drops them. Render thread.
 */
final class VkTicket implements ReadbackTicket {
	private final VkRenderDevice device;
	private final long frame;
	private final int width;
	private final int height;
	private final TextureFormat format;
	private final boolean flip;
	private HostBuffer buffer;
	private boolean submitted;
	private PixelData data;
	private String dropped;

	/**
	 * @param device the device
	 * @param frame the frame that copies
	 * @param width width of the rectangle
	 * @param height height of the rectangle
	 * @param format format of the texture read
	 * @param flip whether the rows are bottom-up in memory (an off-screen image)
	 * @param buffer the buffer the frame copies into
	 */
	VkTicket(final VkRenderDevice device, final long frame, final int width, final int height, final TextureFormat format, final boolean flip,
			final HostBuffer buffer) {
		this.device = device;
		this.frame = frame;
		this.width = width;
		this.height = height;
		this.format = format;
		this.flip = flip;
		this.buffer = buffer;
	}

	/**
	 * The frame that copies.
	 * @return its index
	 */
	long frame() {
		return this.frame;
	}

	/**
	 * Whether the buffer was read or dropped.
	 * @return true when the ticket holds no buffer any more
	 */
	boolean settled() {
		return this.buffer == null;
	}

	/**
	 * Whether the copy was submitted.
	 * @return true once its frame was
	 */
	boolean submitted() {
		return this.submitted;
	}

	/** The frame was submitted: the copy is on the timeline. */
	void markSubmitted() {
		this.submitted = true;
	}

	@Override
	public boolean isReady() {
		this.device.guard().require("ReadbackTicket.isReady");
		if (this.data != null) {
			return true;
		}
		return this.buffer != null && this.submitted && this.device.timelineReached(this.frame);
	}

	@Override
	public PixelData await() {
		this.device.guard().require("ReadbackTicket.await");
		if (this.data != null) {
			return this.data;
		}
		if (this.dropped != null) {
			throw new IllegalStateException("readback of frame " + this.frame + ": " + this.dropped);
		}
		if (!this.submitted) {
			throw new IllegalStateException("readback awaited before the end of its frame (" + this.frame + ")");
		}
		this.device.waitFrame(this.frame);
		this.read();
		return this.data;
	}

	/** Read the buffer and give it back; the caller waited for the timeline. */
	void read() {
		if (this.buffer == null) {
			return;
		}
		final int rowBytes = this.width * this.format.bytesPerPixel();
		final byte[] bytes = this.buffer.memory().asSlice(0, (long) rowBytes * this.height).toArray(ValueLayout.JAVA_BYTE);
		this.release();
		this.data = new PixelData(this.width, this.height, this.format, this.flip ? VkReadbacks.flipRows(bytes, rowBytes, this.height) : bytes);
	}

	/**
	 * Give the buffer back without reading it.
	 * @param why what {@link #await()} says from now on
	 */
	void drop(final String why) {
		if (this.buffer != null) {
			this.release();
			this.dropped = why;
		}
	}

	private void release() {
		final HostBuffer held = this.buffer;
		this.buffer = null;
		this.device.memory().destroyHostBuffer(held);
	}
}
