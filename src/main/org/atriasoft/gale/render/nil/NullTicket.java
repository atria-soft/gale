package org.atriasoft.gale.render.nil;

import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.TextureFormat;

/** A readback of the null device: black pixels, ready when the frame ends. */
final class NullTicket implements ReadbackTicket {
	private final int width;
	private final int height;
	private final TextureFormat format;
	private volatile PixelData data;

	NullTicket(final int width, final int height, final TextureFormat format) {
		this.width = width;
		this.height = height;
		this.format = format;
	}

	/**
	 * Black pixels of a size and a format: zeros, opaque for the 8 bit RGBA formats.
	 * @param width width
	 * @param height height
	 * @param format format
	 * @return the pixels
	 */
	static PixelData black(final int width, final int height, final TextureFormat format) {
		final byte[] bytes = new byte[width * height * format.bytesPerPixel()];
		if (format == TextureFormat.RGBA8 || format == TextureFormat.RGBA8_SRGB || format == TextureFormat.BGRA8) {
			for (int i = 3; i < bytes.length; i += 4) {
				bytes[i] = (byte) 0xFF;
			}
		}
		return new PixelData(width, height, format, bytes);
	}

	void complete() {
		this.data = black(this.width, this.height, this.format);
	}

	@Override
	public boolean isReady() {
		return this.data != null;
	}

	@Override
	public PixelData await() {
		final PixelData ready = this.data;
		if (ready == null) {
			throw new IllegalStateException("readback awaited before the end of its frame");
		}
		return ready;
	}
}
