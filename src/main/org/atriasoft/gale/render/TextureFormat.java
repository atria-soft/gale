package org.atriasoft.gale.render;

/** No RGB8: an RGB image is widened to RGBA8 on upload (Vulkan rarely samples RGB8). Same simple name as backend3d.TextureFormat, which the facade keeps. */
public enum TextureFormat {
	/** 8 bits per channel, 4 channels. */
	RGBA8(4, false),
	/** 8 bits per channel, 4 channels, sRGB encoded. */
	RGBA8_SRGB(4, false),
	/** 8 bits per channel, blue first. */
	BGRA8(4, false),
	/** One 8 bit channel. */
	R8(1, false),
	/** Two 8 bit channels. */
	RG8(2, false),
	/** Four half floats. */
	RGBA16F(8, false),
	/** One 32 bit float. */
	R32F(4, false),
	/** 16 bit depth (a window with a small depth buffer; no stencil). */
	DEPTH16(2, true),
	/** 24 bit depth. */
	DEPTH24(4, true),
	/** 32 bit float depth. */
	DEPTH32F(4, true),
	/** 24 bit depth and 8 bit stencil. */
	DEPTH24_STENCIL8(4, true);

	private final int bytesPerPixel;
	private final boolean depth;

	TextureFormat(final int bytesPerPixel, final boolean depth) {
		this.bytesPerPixel = bytesPerPixel;
		this.depth = depth;
	}

	/**
	 * Size of one pixel in the API (upload and readback layout).
	 * @return bytes per pixel
	 */
	public int bytesPerPixel() {
		return this.bytesPerPixel;
	}

	/**
	 * Tell if this is a depth (or depth-stencil) format.
	 * @return true for DEPTH16, DEPTH24, DEPTH32F and DEPTH24_STENCIL8
	 */
	public boolean isDepth() {
		return this.depth;
	}
}
