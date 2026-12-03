package org.atriasoft.gale.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.GaleContextTest;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The resources of gale make their objects with the render device of the context (lot R2.6), here a {@link NullDevice}
 * whose render thread is the test thread: what they make, when it is made again, and how it goes back to the device.
 */
class ResourceDeviceObjectsTest {
	@TempDir
	Path folder;
	private ResourceManager manager;

	@BeforeEach
	void setUp() {
		new GaleContextTest();
		this.manager = GaleContext.getContext().getResourcesManager();
		// First update done: the next ones only send what was flushed.
		this.manager.updateContext();
	}

	private NullDevice withDevice() {
		final NullDevice device = new NullDevice();
		this.manager.setRenderDevice(device);
		return device;
	}

	private static void frames(final NullDevice device, final int count) {
		for (int i = 0; i < count; i++) {
			device.beginFrame().close();
		}
	}

	private static BufferedImage image(final int width, final int height, final int type) {
		final BufferedImage image = new BufferedImage(width, height, type);
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				image.setRGB(x, y, 0xFF000000 | x * 16 << 16 | y * 16 << 8);
			}
		}
		return image;
	}

	@Test
	void aTextureWaitsForADeviceThenBecomesAnRgba8TextureOfIt() {
		final ResourceTexture2 resource = ResourceTexture2.createNamed("waiting");
		resource.set(image(8, 4, BufferedImage.TYPE_INT_RGB));
		this.manager.updateContext();
		assertNull(resource.getTexture(), "no device: nothing made");
		final NullDevice device = withDevice();
		this.manager.updateContext();
		final GpuTexture texture = resource.getTexture();
		assertNotNull(texture, "made at the next update once there is a device");
		assertEquals(TextureKind.TEXTURE_2D, texture.desc().kind());
		assertEquals(TextureFormat.RGBA8, texture.desc().format(), "an image without alpha is widened");
		assertEquals(8, texture.desc().width());
		assertEquals(4, texture.desc().height());
		assertEquals(1, texture.desc().mipLevels());
		assertTrue(texture.desc().usage().contains(TextureUsage.SAMPLED));
		assertEquals("waiting", texture.label());
		assertEquals(8 * 4 * 4, device.uploadedBytes());
		assertEquals(1, device.liveObjectCount());
		resource.release();
	}

	@Test
	void aNewImageOfTheSameSizeKeepsTheTextureAndANewSizeMakesAnother() {
		final NullDevice device = withDevice();
		final ResourceTexture2 resource = ResourceTexture2.createNamed("resized");
		resource.set(image(16, 16, BufferedImage.TYPE_INT_ARGB));
		this.manager.updateContext();
		final GpuTexture first = resource.getTexture();
		frames(device, 1);
		resource.set(image(16, 16, BufferedImage.TYPE_INT_ARGB));
		this.manager.updateContext();
		assertSame(first, resource.getTexture(), "the same size: the same texture, uploaded again");
		assertEquals(2 * 16 * 16 * 4, device.uploadedBytes());
		frames(device, 1);
		resource.set(image(32, 16, BufferedImage.TYPE_INT_ARGB));
		this.manager.updateContext();
		final GpuTexture second = resource.getTexture();
		assertNotSame(first, second);
		assertEquals(32, second.desc().width());
		assertTrue(first.isDestroyed(), "the old one goes back to the device");
		assertFalse(device.isReleased(first), "after the frames in flight");
		frames(device, 2);
		assertTrue(device.isReleased(first));
		assertFalse(second.isDestroyed());
		resource.release();
	}

	@Test
	void aReleasedTextureGoesBackToTheDeviceThroughTheFrames() {
		final NullDevice device = withDevice();
		final ResourceTexture2 resource = ResourceTexture2.createNamed("released");
		resource.flush();
		this.manager.updateContext();
		final GpuTexture texture = resource.getTexture();
		resource.release();
		assertFalse(texture.isDestroyed(), "the clean-up waits for the frames in flight");
		frames(device, 2);
		assertTrue(texture.isDestroyed(), "cleaned up: given back to the device");
		assertNull(resource.getTexture());
		assertEquals(-1, resource.getRendererId());
		assertEquals(1, resource.get().getWidth(), "the image is dropped");
		frames(device, 2);
		assertTrue(device.isReleased(texture));
	}

	@Test
	void aLostContextForgetsTheTextureAndTheNextDeviceMakesItAgain() {
		final NullDevice lost = withDevice();
		final ResourceTexture2 resource = ResourceTexture2.createNamed("lost");
		resource.flush();
		this.manager.updateContext();
		final GpuTexture before = resource.getTexture();
		this.manager.setRenderDevice(null);
		lost.abandon();
		this.manager.contextHasBeenDestroyed();
		assertNull(resource.getTexture(), "the abandoned device took it");
		final NullDevice next = withDevice();
		this.manager.updateContext();
		final GpuTexture after = resource.getTexture();
		assertNotNull(after, "every resource is sent again after a lost context");
		assertNotSame(before, after);
		assertEquals(1, next.liveObjectCount());
		resource.release();
	}

	@Test
	void aCubeMapIsACubeOfTheDevice() throws IOException {
		final NullDevice device = withDevice();
		final Uri[] faces = new Uri[6];
		for (int i = 0; i < faces.length; i++) {
			final Path file = this.folder.resolve("face" + i + ".png");
			ImageIO.write(image(4, 4, i % 2 == 0 ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB), "png", file.toFile());
			faces[i] = new Uri("FILE", file.toString());
		}
		final ResourceTextureCubeMap cube = ResourceTextureCubeMap.create(faces[0], faces[1], faces[2], faces[3], faces[4], faces[5]);
		this.manager.updateContext();
		final GpuTexture texture = cube.getTexture();
		assertNotNull(texture);
		assertEquals(TextureKind.CUBE, texture.desc().kind());
		assertEquals(TextureFormat.RGBA8, texture.desc().format());
		assertEquals(6, texture.desc().layers());
		assertEquals(4, texture.desc().width());
		assertEquals(6 * 4 * 4 * 4, device.uploadedBytes(), "the six faces");
		cube.release();
		frames(device, 2);
		assertTrue(texture.isDestroyed());
		frames(device, 2);
		assertTrue(device.isReleased(texture));
	}
}
