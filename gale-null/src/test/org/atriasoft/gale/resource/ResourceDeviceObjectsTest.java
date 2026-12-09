package org.atriasoft.gale.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.TextureFilter;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.GaleContextTest;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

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

	@Test
	void aCubeMapIsMadeAtTheNextUpdateOffTheRenderThread() throws IOException {
		final NullDevice device = withDevice();
		final Uri[] faces = new Uri[6];
		for (int i = 0; i < faces.length; i++) {
			final Path file = this.folder.resolve("vkface" + i + ".png");
			ImageIO.write(image(8, 8, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
			faces[i] = new Uri("FILE", file.toString());
		}
		// off the render thread the cube is made at the next update of the manager, through the device
		{
			final ResourceTextureCubeMap cube = ResourceTextureCubeMap.create(faces[0], faces[1], faces[2], faces[3], faces[4], faces[5]);
			assertNull(cube.getTexture(), "not sent at its creation");
			this.manager.updateContext();
			final GpuTexture texture = cube.getTexture();
			assertNotNull(texture);
			assertEquals(TextureKind.CUBE, texture.desc().kind());
			assertEquals(6, texture.desc().layers());
			assertEquals(8, texture.desc().width());
			assertEquals(6 * 8 * 8 * 4, device.uploadedBytes(), "the six faces, through the device");
			cube.release();
			frames(device, 4);
			assertTrue(device.isReleased(texture));
		}
	}

	@Test
	void aCubeMapMadeOnTheRenderThreadIsSentAtOnce() throws IOException {
		final NullDevice device = withDevice();
		final Uri[] faces = new Uri[6];
		for (int i = 0; i < faces.length; i++) {
			final Path file = this.folder.resolve("rtface" + i + ".png");
			ImageIO.write(image(8, 8, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
			faces[i] = new Uri("FILE", file.toString());
		}
		assertFalse(this.manager.isOnRenderThread());
		this.manager.enterRenderThread();
		try {
			assertTrue(this.manager.isOnRenderThread());
			final ResourceTextureCubeMap cube = ResourceTextureCubeMap.create(faces[0], faces[1], faces[2], faces[3], faces[4], faces[5]);
			assertNotNull(cube.getTexture(), "sent when it was made, on the render thread");
			assertEquals(6 * 8 * 8 * 4, device.uploadedBytes());
			cube.release();
		} finally {
			this.manager.leaveRenderThread();
		}
		assertFalse(this.manager.isOnRenderThread());
	}

	/**
	 * The render thread is marked during a draw whatever the backend (under Vulkan too since R4.6h, where the facade used to say
	 * no): a work for the render thread and the cube map made there run at once, in the middle of an open frame, and what they
	 * release goes through the device, which destroys it after the frames in flight, so the open frame is never cut from an object.
	 */
	@Test
	void aWorkAskedInTheMiddleOfAFrameRunsAtOnceAndOnlyGivesObjectsBackToTheDevice() throws IOException {
		final NullDevice device = withDevice();
		final ResourceTexture2 resource = ResourceTexture2.createNamed("midframe");
		resource.flush();
		this.manager.updateContext();
		final GpuTexture texture = resource.getTexture();
		assertNotNull(texture);
		final Uri[] faces = new Uri[6];
		for (int i = 0; i < faces.length; i++) {
			final Path file = this.folder.resolve("mfface" + i + ".png");
			ImageIO.write(image(8, 8, BufferedImage.TYPE_INT_RGB), "png", file.toFile());
			faces[i] = new Uri("FILE", file.toString());
		}
		final long before = device.uploadedBytes();
		final AtomicInteger runs = new AtomicInteger();
		final Frame frame = device.beginFrame();
		this.manager.enterRenderThread();
		final ResourceTextureCubeMap cube;
		try {
			this.manager.runOnGlThread(() -> {
				runs.incrementAndGet();
				resource.release();
			});
			assertEquals(1, runs.get(), "run at once, not at the next update");
			assertFalse(texture.isDestroyed(), "the open frame may still draw with it: the device destroys it later");
			cube = ResourceTextureCubeMap.create(faces[0], faces[1], faces[2], faces[3], faces[4], faces[5]);
			assertNotNull(cube.getTexture(), "the cube is made inside the open frame, no frame rule is broken");
			assertEquals(before + 6 * 8 * 8 * 4, device.uploadedBytes());
		} finally {
			this.manager.leaveRenderThread();
		}
		frame.close();
		this.manager.updateContext();
		assertEquals(1, runs.get(), "nothing is run again at the next update");
		frames(device, 4);
		assertTrue(device.isReleased(texture), "destroyed once the frames in flight are over");
		cube.release();
	}

	@Test
	void aStaticVertexArrayHasOneBufferPerStreamAndOneForTheIndices() {
		final NullDevice device = withDevice();
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, new int[] { 0, 1, 2 });
		vao.flush();
		this.manager.updateContext();
		final GpuBuffer positions = vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
		assertEquals(9 * Float.BYTES, positions.desc().size());
		assertTrue(positions.desc().usage().contains(BufferUsage.VERTEX));
		assertEquals(BufferUpdate.STATIC, positions.desc().update());
		assertEquals(12 * Float.BYTES, vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_COLORS).desc().size());
		assertNull(vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_TEXTURE_COORDINATES), "no data, no buffer");
		assertNull(vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_NORMALS));
		final GpuBuffer indices = vao.getIndexBuffer();
		assertEquals(3 * Integer.BYTES, indices.desc().size());
		assertTrue(indices.desc().usage().contains(BufferUsage.INDEX));
		vao.release();
		frames(device, 2);
		assertTrue(positions.isDestroyed());
		assertTrue(indices.isDestroyed());
		assertNull(vao.getIndexBuffer());
		frames(device, 2);
		assertTrue(device.isReleased(positions));
		assertTrue(device.isReleased(indices));
	}

	@Test
	void theDrawInfoOfAVertexArrayIsTheBuffersAndTheCountOfItsLastUpdate() {
		final NullDevice device = withDevice();
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.createDynamic();
		assertNull(vao.drawInfo(), "nothing sent yet");
		vao.setPosition(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0 });
		vao.setIndices(new int[] { 0, 1, 2, 2, 1, 3 });
		vao.flush();
		assertNull(vao.drawInfo(), "flushed is not sent: the send is the next update");
		this.manager.updateContext();
		final ResourceVirtualArrayObject.DrawInfo info = vao.drawInfo();
		assertEquals(4, info.streams().size(), "one slot per attribute location");
		assertSame(vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS), info.streams().get(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS));
		assertNull(info.streams().get(ResourceVirtualArrayObject.INDICE_VBO_NORMALS), "a stream without data is not bound");
		assertSame(vao.getIndexBuffer(), info.indices());
		assertTrue(info.indexed());
		assertEquals(6, info.count(), "the indices, not the vertices");
		assertThrows(UnsupportedOperationException.class, () -> info.streams().set(0, null));
		frames(device, 1);
		// data set after the send, before the next update: the draw still describes the buffers it holds
		vao.setIndices(new int[] { 0, 1, 2 });
		assertEquals(6, vao.drawInfo().count());
		vao.flush();
		this.manager.updateContext();
		assertEquals(3, vao.drawInfo().count());
		vao.release();
		frames(device, 2);
		assertNull(vao.drawInfo(), "given back: no buffer to describe");
	}

	@Test
	void aVertexArrayWithoutIndicesDrawsItsVertices() {
		withDevice();
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0 }, 3);
		vao.flush();
		this.manager.updateContext();
		final ResourceVirtualArrayObject.DrawInfo info = vao.drawInfo();
		assertNull(info.indices());
		assertFalse(info.indexed());
		assertEquals(4, info.count());
		vao.release();
	}

	@Test
	void theSamplerOfATextureIsTheOneItsFilterAndRepeatSay() {
		final ResourceTexture2 resource = ResourceTexture2.createNamed("sampled");
		final SamplerDesc defaults = resource.samplerDesc();
		assertEquals(SamplerDesc.LINEAR_CLAMP.wrapU(), defaults.wrapU());
		assertEquals(MipFilter.NONE, defaults.mipFilter());
		resource.setRepeat(true);
		resource.setFilterMode(TextureFilter.NEAREST);
		final SamplerDesc repeated = resource.samplerDesc();
		assertEquals(SamplerDesc.LINEAR_REPEAT.wrapU(), repeated.wrapU());
		assertEquals(SamplerDesc.LINEAR_REPEAT.wrapU(), repeated.wrapV());
		assertEquals(Filter.NEAREST, repeated.magFilter());
		resource.release();
	}

	@Test
	void aDynamicVertexArraySendsNewBuffersAndGivesTheOldOnesBack() {
		final NullDevice device = withDevice();
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.createDynamic();
		vao.setPosition(new Vector3f[] { new Vector3f(0, 0, 0), new Vector3f(1, 0, 0) });
		vao.setTextureCoordinate(new Vector2f[] { new Vector2f(0, 0), new Vector2f(1, 0) });
		vao.setColors(new Color[] { new Color(1, 0, 0, 1), new Color(0, 1, 0, 1) });
		vao.setVertexCount(2);
		vao.flush();
		this.manager.updateContext();
		final GpuBuffer first = vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
		assertEquals(2 * 3 * Float.BYTES, first.desc().size());
		assertEquals(2 * 2 * Float.BYTES, vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_TEXTURE_COORDINATES).desc().size());
		assertEquals(2 * 4 * Float.BYTES, vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_COLORS).desc().size());
		frames(device, 1);
		vao.clear();
		vao.setPosition(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 });
		vao.setVertexCount(3);
		vao.flush();
		this.manager.updateContext();
		final GpuBuffer second = vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
		assertNotSame(first, second);
		assertEquals(9 * Float.BYTES, second.desc().size());
		assertTrue(first.isDestroyed(), "the replaced buffer goes back to the device");
		assertNull(vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_COLORS), "a stream without data any more has no buffer");
		frames(device, 2);
		assertTrue(device.isReleased(first));
		vao.release();
	}

	@Test
	void aFailedUpdateOfAVertexArrayKeepsItsBuffersAndGivesBackTheNewOnes() {
		final NullDevice device = withDevice();
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.createDynamic();
		vao.setPosition(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 });
		vao.setIndices(new int[] { 0, 1, 2 });
		vao.setVertexCount(3);
		vao.flush();
		this.manager.updateContext();
		final GpuBuffer positions = vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS);
		final GpuBuffer indices = vao.getIndexBuffer();
		frames(device, 1);
		final int live = device.liveObjectCount();
		// the positions and the indices are fine, the normals are not: nothing may change
		vao.setPosition(new float[] { 0, 0, 0, 2, 0, 0, 0, 2, 0, 5, 5, 5 });
		vao.setNormals(new Vector3f[] { null });
		assertThrows(RuntimeException.class, vao::loadAgainToVAO);
		assertSame(positions, vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_POSITIONS));
		assertSame(indices, vao.getIndexBuffer());
		assertFalse(positions.isDestroyed());
		assertFalse(indices.isDestroyed());
		frames(device, 4);
		assertEquals(live, device.liveObjectCount(), "the buffers made before the failure were given back");
		vao.release();
	}

	@Test
	void aNullStreamIsAnEmptyStreamWithoutAnyLog() {
		final Logger logger = (Logger) LoggerFactory.getLogger(Resource.class);
		final ListAppender<ILoggingEvent> appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
		try {
			final NullDevice device = withDevice();
			assertNull(DeviceObjects.content(null));
			assertNull(DeviceObjects.buffer(device, "none", null, BufferUsage.VERTEX, false), "no data, no buffer");
			final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 }, null, new int[] { 0, 1, 2 });
			vao.flush();
			this.manager.updateContext();
			assertNull(vao.getStreamBuffer(ResourceVirtualArrayObject.INDICE_VBO_NORMALS));
			assertEquals(0, appender.list.size(), "a null stream is silent: " + appender.list);
			final MemorySegment unsupported = DeviceObjects.content("not a stream");
			assertNull(unsupported);
			assertEquals(1, appender.list.size(), "a type that is not supported is still reported");
		} finally {
			logger.detachAppender(appender);
		}
	}
}
