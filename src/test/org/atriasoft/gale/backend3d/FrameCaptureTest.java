package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;

import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.TextureFormat;
import org.junit.jupiter.api.Test;

/** The pure part of the frame capture: what glReadPixels returns becomes a top-down ARGB image. */
class FrameCaptureTest {

	@Test
	void rowsAreFlippedAndBytesRepacked() {
		// 2x2 as OpenGL returns it: the bottom row first.
		final byte[] rgba = {
				// bottom-left red, bottom-right green (half transparent)
				(byte) 255, 0, 0, (byte) 255, 0, (byte) 255, 0, (byte) 128,
				// top-left blue, top-right white
				0, 0, (byte) 255, (byte) 255, (byte) 255, (byte) 255, (byte) 255, (byte) 255 };
		final BufferedImage image = FrameCapture.toImage(rgba, 2, 2);
		assertEquals(BufferedImage.TYPE_INT_ARGB, image.getType());
		assertEquals(0xFF0000FF, image.getRGB(0, 0));
		assertEquals(0xFFFFFFFF, image.getRGB(1, 0));
		assertEquals(0xFFFF0000, image.getRGB(0, 1));
		assertEquals(0x8000FF00, image.getRGB(1, 1));
	}

	@Test
	void pixelsOfTheDeviceAreTopDownAlready() {
		// 2x2 as Frame.captureWindow gives it: the top row first.
		final byte[] rgba = {
				// top-left blue, top-right white
				0, 0, (byte) 255, (byte) 255, (byte) 255, (byte) 255, (byte) 255, (byte) 255,
				// bottom-left red, bottom-right green (half transparent)
				(byte) 255, 0, 0, (byte) 255, 0, (byte) 255, 0, (byte) 128 };
		final BufferedImage image = FrameCapture.toImage(new PixelData(2, 2, TextureFormat.RGBA8, rgba));
		assertEquals(BufferedImage.TYPE_INT_ARGB, image.getType());
		assertEquals(0xFF0000FF, image.getRGB(0, 0));
		assertEquals(0xFFFFFFFF, image.getRGB(1, 0));
		assertEquals(0xFFFF0000, image.getRGB(0, 1));
		assertEquals(0x8000FF00, image.getRGB(1, 1));
	}

	@Test
	void pixelsOfTheDeviceMustBeRgba8() {
		assertThrows(IllegalArgumentException.class,
				() -> FrameCapture.toImage(new PixelData(1, 1, TextureFormat.BGRA8, new byte[] { 0, 0, 0, 0 })));
	}

	@Test
	void oddWidthAndOneRow() {
		final byte[] rgba = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12 };
		final BufferedImage image = FrameCapture.toImage(rgba, 3, 1);
		assertEquals(0x04010203, image.getRGB(0, 0));
		assertEquals(0x08050607, image.getRGB(1, 0));
		assertEquals(0x0C090A0B, image.getRGB(2, 0));
	}

	@Test
	void wrongLengthIsRefused() {
		assertThrows(IllegalArgumentException.class, () -> FrameCapture.toImage(new byte[7], 2, 1));
	}
}
