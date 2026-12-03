package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.resource.Resource;
import org.atriasoft.gale.resource.ResourceManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The render device of a context (R2.5): given to the resource manager, detached by a lost context, closed at the end of
 * the application. The drawing itself needs OpenGL (the facade): the reference scenes check it.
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
