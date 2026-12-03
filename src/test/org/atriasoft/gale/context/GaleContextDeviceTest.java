package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.resource.Resource;
import org.atriasoft.gale.resource.ResourceManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The render device of a context (R2.5): given to the resource manager, a frame of it per frame drawn, detached by a lost
 * context, closed at the end of the application. What an application draws needs OpenGL (the facade): the reference scenes
 * check it; the draw loop runs here without an application, which makes no OpenGL call.
 */
class GaleContextDeviceTest {

	/** A resource that counts its clean-ups, and touches no OpenGL. */
	private static final class CountingResource extends Resource {
		private int cleanUps = 0;
		private boolean forgotBeforeCleanUp = false;
		private boolean forgot = false;

		CountingResource(final String name) {
			super(name);
		}

		@Override
		public void cleanUp() {
			this.cleanUps++;
			this.forgotBeforeCleanUp = this.forgot;
		}

		@Override
		public void removeContextToLate() {
			this.forgot = true;
		}
	}

	private GaleContextTest context;
	private ResourceManager manager;
	private NullDevice device;

	@BeforeEach
	void setUp() {
		this.context = new GaleContextTest();
		this.manager = this.context.getResourcesManager();
		this.manager.updateContext();
		this.device = new NullDevice();
		this.context.setRenderDevice(this.device);
	}

	private void frames(final int count) {
		for (int i = 0; i < count; i++) {
			this.device.beginFrame().close();
		}
	}

	@Test
	void theContextGivesItsDeviceToTheResourceManager() {
		assertSame(this.device, this.context.getRenderDevice());
		assertNull(this.context.getFrame(), "no frame between two frames");
		final CountingResource resource = new CountingResource("context.framed");
		resource.release();
		this.manager.updateContext();
		assertEquals(0, resource.cleanUps, "it waits for the frames of the device");
		frames(2);
		assertEquals(1, resource.cleanUps);
	}

	/** The window texture of the next frame of the device, from a frame begun by hand. */
	private GpuTexture windowOfTheNextFrame() {
		try (Frame frame = this.device.beginFrame()) {
			return frame.window().color().texture();
		}
	}

	@Test
	void eachFrameDrawnIsAFrameOfTheDeviceAndAFrameSkippedIsNone() {
		// the loop alone: no application, so nothing draws through the facade
		this.context.application = null;
		this.context.windowsSize = new Vector2f(640, 480);
		final CountingResource resource = new CountingResource("context.drawn");
		resource.release();
		assertFalse(this.context.operatingSystemDraw(false), "nothing to redraw");
		assertEquals(0, this.device.frameCount(), "a frame skipped opens no frame of the device");
		this.context.operatingSystemDraw(true);
		assertEquals(1, this.device.frameCount());
		assertNull(this.context.getFrame(), "closed after the draw");
		final GpuTexture window = windowOfTheNextFrame();
		assertEquals(640, window.desc().width(), "the device learnt the window size before the frame");
		assertEquals(480, window.desc().height());
		assertEquals(1, resource.cleanUps, "frame 2 began: what was released before frame 1 is cleaned up");
		this.context.operatingSystemDraw(true);
		assertEquals(3, this.device.frameCount());
		assertSame(window, windowOfTheNextFrame(), "the same size is not given again");
		// a window not sized yet: the device keeps the size it had
		this.context.windowsSize = Vector2f.ZERO;
		this.context.operatingSystemDraw(true);
		assertSame(window, windowOfTheNextFrame());
		this.context.windowsSize = new Vector2f(320, 200);
		this.context.operatingSystemDraw(true);
		assertEquals(320, windowOfTheNextFrame().desc().width());
		assertEquals(1, resource.cleanUps);
	}

	@Test
	void aLostContextDetachesTheDeviceAndCleansUpWhatWaited() {
		final CountingResource waiting = new CountingResource("context.waiting");
		frames(1);
		waiting.release();
		this.context.operatingSystemOpenGlContextDestroy();
		assertNull(this.context.getRenderDevice(), "the device went with its context");
		assertEquals(1, waiting.cleanUps);
		assertTrue(waiting.forgotBeforeCleanUp, "its OpenGL names forgotten first: they are gone with the context");
		frames(3);
		assertEquals(1, waiting.cleanUps, "the device found nothing left to clean up");
		// no device any more: the next update cleans up (the test thread has no OpenGL context)
		final CountingResource later = new CountingResource("context.later");
		later.release();
		this.manager.updateContext();
		assertEquals(1, later.cleanUps);
	}

	@Test
	void theEndOfTheApplicationCleansUpWhatWaitedThenClosesTheDevice() {
		final CountingResource waiting = new CountingResource("context.closing");
		frames(1);
		waiting.release();
		this.context.operatingSystemShutdown(true);
		assertEquals(1, waiting.cleanUps, "no frame comes any more: cleaned up with the context current");
		assertNull(this.context.getRenderDevice());
		assertThrows(IllegalStateException.class, () -> this.device.beginFrame(), "the device is closed");
	}

	@Test
	void theEndOfTheApplicationWithoutItsContextDropsTheDevice() {
		final CountingResource waiting = new CountingResource("context.lost.closing");
		frames(1);
		waiting.release();
		this.context.operatingSystemShutdown(false);
		assertEquals(1, waiting.cleanUps);
		assertTrue(waiting.forgotBeforeCleanUp, "no context: its OpenGL names are forgotten, not deleted");
		assertNull(this.context.getRenderDevice());
		frames(1);
		assertEquals(1, waiting.cleanUps, "not closed (no OpenGL call without the context), and nothing left for it");
	}
}
