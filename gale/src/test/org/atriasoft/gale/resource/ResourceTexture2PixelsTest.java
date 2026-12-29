package org.atriasoft.gale.resource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.image.BufferedImage;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * The bytes sent to the graphic card and the images made larger: read by rows for the usual types of image, they are the ones a
 * {@code getRGB} per pixel gives, whatever the type.
 */
class ResourceTexture2PixelsTest {
	private static final int[] TYPES = { BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_4BYTE_ABGR,
			BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_ARGB_PRE, BufferedImage.TYPE_INT_BGR, BufferedImage.TYPE_BYTE_GRAY,
			BufferedImage.TYPE_4BYTE_ABGR_PRE, BufferedImage.TYPE_USHORT_565_RGB, BufferedImage.TYPE_BYTE_INDEXED };

	/** An image with colours everywhere, those of transparent pixels included (an atlas of letters has some). */
	private static BufferedImage noise(final int width, final int height, final int type) {
		final Random random = new Random(42 + type);
		final BufferedImage image = new BufferedImage(width, height, type);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				image.setRGB(x, y, x % 3 == 0 ? random.nextInt() & 0x00FFFFFF : random.nextInt());
			}
		}
		return image;
	}

	@Test
	void theBytesAreTheOnesOfEachPixel() {
		for (final int type : ResourceTexture2PixelsTest.TYPES) {
			final BufferedImage image = ResourceTexture2PixelsTest.noise(37, 11, type);
			final byte[] expected = new byte[37 * 11 * 4];
			for (int y = 0; y < 11; y++) {
				for (int x = 0; x < 37; x++) {
					final int argb = image.getRGB(x, y);
					final int offset = (y * 37 + x) * 4;
					expected[offset] = (byte) (argb >> 16);
					expected[offset + 1] = (byte) (argb >> 8);
					expected[offset + 2] = (byte) argb;
					expected[offset + 3] = (byte) (argb >> 24);
				}
			}
			assertArrayEquals(expected, ResourceTexture2.extractRawBytesRGBA(image), "type " + type);
		}
	}

	@Test
	void aPartOfAnImageGivesItsOwnPixels() {
		// a sub-image shares the pixels of the whole one: its rows do not follow each other in memory
		for (final int type : ResourceTexture2PixelsTest.TYPES) {
			final BufferedImage part = ResourceTexture2PixelsTest.noise(40, 30, type).getSubimage(5, 7, 16, 9);
			final BufferedImage alone = new BufferedImage(16, 9, BufferedImage.TYPE_INT_ARGB);
			for (int y = 0; y < 9; y++) {
				for (int x = 0; x < 16; x++) {
					alone.setRGB(x, y, part.getRGB(x, y));
				}
			}
			assertArrayEquals(ResourceTexture2.extractRawBytesRGBA(alone), ResourceTexture2.extractRawBytesRGBA(part), "type " + type);
		}
	}

	@Test
	void aLargerImageKeepsThePixelsAndIsEmptyBeyond() {
		for (final int type : new int[] { BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_4BYTE_ABGR,
				BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_INT_ARGB_PRE }) {
			final BufferedImage image = ResourceTexture2PixelsTest.noise(16, 8, type);
			final BufferedImage larger = ResourceTexture2.resizeImage(image, 16, 32);
			final int empty = new BufferedImage(1, 1, type).getRGB(0, 0);
			assertEquals(type, larger.getType());
			for (int y = 0; y < 32; y++) {
				for (int x = 0; x < 16; x++) {
					assertEquals(y < 8 ? image.getRGB(x, y) : empty, larger.getRGB(x, y), "type " + type + " at " + x + "," + y);
				}
			}
			final BufferedImage smaller = ResourceTexture2.resizeImage(image, 5, 3);
			for (int y = 0; y < 3; y++) {
				for (int x = 0; x < 5; x++) {
					assertEquals(image.getRGB(x, y), smaller.getRGB(x, y), "smaller, type " + type);
				}
			}
		}
	}
}
