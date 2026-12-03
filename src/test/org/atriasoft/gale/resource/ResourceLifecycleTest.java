package org.atriasoft.gale.resource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Uri;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.context.GaleContextTest;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Life cycle of the resources, without OpenGL: the test thread has no OpenGL
 * context, so without a render device every deletion waits for
 * {@link ResourceManager#updateContext()}; with one (a {@link NullDevice}, whose
 * render thread is the test thread) it waits for the frames in flight.
 */
class ResourceLifecycleTest {

	/** A resource that counts its clean-ups and its uploads, and touches no OpenGL. */
	private static class CountingResource extends Resource {
		volatile int cleanUps = 0;
		int updates = 0;
		/** Thread of the last clean-up. */
		volatile Thread cleanedOn = null;
		/** Frames begun before it was released, and the frame that began when it was cleaned up. */
		volatile long releasedAfterFrame = 0;
		volatile long cleanedAtFrame = -1;
		/** Whether it forgot its OpenGL names (lost context) before its clean-up. */
		volatile boolean forgotBeforeCleanUp = false;
		volatile boolean forgot = false;

		CountingResource(final String name) {
			super(name);
		}

		@Override
		public void cleanUp() {
			this.cleanUps++;
			this.cleanedOn = Thread.currentThread();
			this.cleanedAtFrame = ResourceLifecycleTest.frameBeginning;
			this.forgotBeforeCleanUp = this.forgot;
		}

		@Override
		public void removeContextToLate() {
			this.forgot = true;
		}

		@Override
		public boolean updateContext() {
			this.updates++;
			return true;
		}
	}

	/** A resource that gives back another one when it is cleaned up (a program its shaders). */
	private static class HolderResource extends CountingResource {
		private CountingResource held;

		HolderResource(final String name, final CountingResource held) {
			super(name);
			this.held = held;
		}

		@Override
		public void cleanUp() {
			super.cleanUp();
			if (this.held != null) {
				this.held.release();
				this.held = null;
			}
		}
	}

	/** The frame the render loop of a test is beginning (the clean-ups run while it begins). */
	private static volatile long frameBeginning = 0;
	private ResourceManager manager;
	private GaleContext context;

	@BeforeEach
	void setUp() {
		new GaleContextTest();
		this.context = GaleContext.getContext();
		this.manager = this.context.getResourcesManager();
		// First update done: the next ones only send what was flushed.
		this.manager.updateContext();
	}

	/** A null device given to the manager, the test thread being its render thread. */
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

	@Test
	void withADeviceAReleasedResourceIsCleanedUpWhenTheFrameTwoAfterBegins() {
		final NullDevice device = withDevice();
		final CountingResource resource = new CountingResource("framed");
		frames(device, 1);
		try (Frame frame = device.beginFrame()) {
			assertEquals(2, frame.index());
			resource.release();
		}
		assertTrue(resource.isReleased(), "it leaves the manager at once");
		assertNull(this.manager.localKeep("framed"));
		assertEquals(1, this.manager.getPendingCleanUpCount());
		this.manager.updateContext();
		assertEquals(0, resource.cleanUps, "an update does not clean up what the frames in flight may still use");
		frames(device, 1);
		assertEquals(0, resource.cleanUps, "frame 3 begins: frame 2 may still be in flight");
		frames(device, 1);
		assertEquals(1, resource.cleanUps, "frame 4 = 2 + framesInFlight");
		assertSame(Thread.currentThread(), resource.cleanedOn);
		assertEquals(0, this.manager.getPendingCleanUpCount());
		frames(device, 3);
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps, "cleaned up once");
	}

	@Test
	void withADeviceAReleaseFromAnotherThreadIsCleanedUpOnTheRenderThread() throws InterruptedException {
		final NullDevice device = withDevice();
		final CountingResource resource = new CountingResource("elsewhere");
		frames(device, 1);
		final Thread other = new Thread(resource::release, "loader");
		other.start();
		other.join();
		assertTrue(resource.isReleased());
		assertEquals(0, resource.cleanUps);
		frames(device, 1);
		assertEquals(0, resource.cleanUps);
		frames(device, 1);
		assertEquals(1, resource.cleanUps);
		assertSame(Thread.currentThread(), resource.cleanedOn, "on the render thread, not on the loader");
	}

	@Test
	void withADeviceWhatACleanUpReleasesWaitsForItsOwnFrames() {
		final NullDevice device = withDevice();
		final CountingResource shader = new CountingResource("shader");
		final HolderResource program = new HolderResource("program", shader);
		program.release();
		frames(device, 2);
		assertEquals(1, program.cleanUps);
		assertTrue(shader.isReleased(), "the clean-up of the program gave the shader back");
		assertEquals(0, shader.cleanUps, "released when frame 2 began: due at frame 4");
		frames(device, 1);
		assertEquals(0, shader.cleanUps);
		frames(device, 1);
		assertEquals(1, shader.cleanUps);
		assertEquals(0, this.manager.getResourceCount());
	}

	@Test
	void withADeviceAProgramGivesBackItsShadersThroughTheFrames() {
		final NullDevice device = withDevice();
		final Uri vertex = new Uri("DATA", "framed.vert");
		final Uri fragment = new Uri("DATA", "framed.frag");
		final ResourceProgram program = ResourceProgram.create(vertex, fragment);
		final Resource shader = this.manager.localKeep(vertex.getValue());
		assertEquals(3, this.manager.getResourceCount());
		program.release();
		assertEquals(2, this.manager.getResourceCount(), "the program leaves at once, its shaders with its clean-up");
		frames(device, 2);
		assertTrue(shader.isReleased());
		assertEquals(0, this.manager.getResourceCount());
		frames(device, 2);
		assertEquals(0, this.manager.getPendingCleanUpCount());
	}

	@Test
	void whenTheDeviceGoesTheWaitingResourcesAreCleanedUpByTheNextUpdate() {
		final NullDevice device = withDevice();
		final CountingResource shader = new CountingResource("closing.shader");
		final HolderResource program = new HolderResource("closing.program", shader);
		frames(device, 1);
		program.release();
		// what the application does when it closes: no frame comes any more
		this.manager.setRenderDevice(null);
		this.manager.updateContext();
		assertEquals(1, program.cleanUps);
		this.manager.updateContext();
		assertEquals(1, shader.cleanUps, "what its clean-up released goes with the next update");
		assertEquals(0, this.manager.getPendingCleanUpCount());
		device.close();
		assertEquals(1, program.cleanUps, "the device found nothing left to clean up");
		assertEquals(1, shader.cleanUps);
	}

	@Test
	void aNewDeviceTakesOverWhatWaitedForTheFramesOfTheOldOne() {
		final NullDevice first = withDevice();
		final CountingResource resource = new CountingResource("handed");
		frames(first, 1);
		resource.release();
		final NullDevice second = withDevice();
		this.manager.updateContext();
		assertEquals(0, resource.cleanUps, "it waits for the frames of the new device");
		frames(second, 2);
		assertEquals(1, resource.cleanUps);
		frames(first, 3);
		assertEquals(1, resource.cleanUps, "the old device found nothing left to clean up");
	}

	@Test
	void closingTheOldDeviceAfterTheSwitchDoesNotSkipTheFramesOfTheNewOne() {
		final NullDevice first = withDevice();
		final CountingResource resource = new CountingResource("switched");
		frames(first, 1);
		resource.release();
		final NullDevice second = withDevice();
		// the context closes the device it replaced: its queue holds the old closure, which runs now
		first.close();
		assertEquals(0, resource.cleanUps, "the new device's queue owns it");
		assertEquals(1, this.manager.getPendingCleanUpCount());
		frames(second, 1);
		assertEquals(0, resource.cleanUps, "the first frame of the new device is not its two frames");
		frames(second, 1);
		assertEquals(1, resource.cleanUps, "cleaned up once its own two frames are over");
		assertEquals(0, this.manager.getPendingCleanUpCount());
	}

	@Test
	void closingTheDeviceTheManagerForgotStillCleansUpWhatWaitedOnIt() {
		final NullDevice device = withDevice();
		final CountingResource resource = new CountingResource("forgotten.device");
		frames(device, 1);
		resource.release();
		this.manager.setRenderDevice(null);
		device.close();
		assertEquals(1, resource.cleanUps, "no device holds it any more: nobody else would clean it up");
		assertEquals(0, this.manager.getPendingCleanUpCount());
	}

	@Test
	void aClosedDeviceStillHeldTakesTheOldWayAndDoesNotLeakTheResource() {
		final NullDevice device = withDevice();
		device.close();
		final CountingResource resource = new CountingResource("closed.device");
		resource.release();
		assertEquals(1, this.manager.getPendingCleanUpCount(), "not left in the queue of a device that never runs it");
		assertEquals(0, resource.cleanUps);
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps, "cleaned up by the next update, as without a device");
		assertEquals(0, this.manager.getPendingCleanUpCount());
	}

	@Test
	void aClosedDeviceGivenToTheManagerLetsWhatWaitedTakeTheOldWay() {
		final NullDevice first = withDevice();
		final CountingResource resource = new CountingResource("closed.replacement");
		frames(first, 1);
		resource.release();
		final NullDevice closed = new NullDevice();
		closed.close();
		this.manager.setRenderDevice(closed);
		assertEquals(0, resource.cleanUps);
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps);
		assertEquals(0, this.manager.getPendingCleanUpCount());
	}

	@Test
	void aLostContextCleansUpWhatWaitedForFramesAfterItForgotItsNames() {
		final NullDevice device = withDevice();
		final CountingResource waiting = new CountingResource("waiting");
		final CountingResource living = new CountingResource("still.living");
		frames(device, 1);
		waiting.release();
		this.manager.contextHasBeenDestroyed();
		assertEquals(1, waiting.cleanUps);
		assertTrue(waiting.forgotBeforeCleanUp, "its OpenGL names are gone with the context: forgotten before its clean-up");
		assertTrue(living.forgot);
		assertEquals(0, living.cleanUps);
		frames(device, 3);
		assertEquals(1, waiting.cleanUps, "the device found nothing left to clean up");
	}

	@Test
	void withADeviceConcurrentReleasesAreEachCleanedUpOnceOnTheRenderThreadAndNeverEarly() throws InterruptedException {
		final NullDevice device = withDevice();
		final int threadCount = 4;
		final int perThread = 300;
		final List<CountingResource> resources = Collections.synchronizedList(new ArrayList<>());
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final List<Thread> threads = new ArrayList<>();
		final CountDownLatch start = new CountDownLatch(1);
		for (int t = 0; t < threadCount; t++) {
			final int index = t;
			final Thread thread = new Thread(() -> {
				try {
					start.await();
					for (int i = 0; i < perThread; i++) {
						final CountingResource resource = new CountingResource("raced-" + index + "-" + i);
						// the frames already begun when it is released: its clean-up comes two frames later at the soonest
						resource.releasedAfterFrame = device.frameCount();
						resources.add(resource);
						resource.release();
					}
				} catch (final Throwable ex) {
					failure.compareAndSet(null, ex);
				}
			});
			threads.add(thread);
			thread.start();
		}
		start.countDown();
		while (threads.stream().anyMatch(Thread::isAlive)) {
			ResourceLifecycleTest.frameBeginning = device.frameCount() + 1;
			device.beginFrame().close();
		}
		for (final Thread thread : threads) {
			thread.join();
		}
		for (int i = 0; i < 2; i++) {
			ResourceLifecycleTest.frameBeginning = device.frameCount() + 1;
			device.beginFrame().close();
		}
		assertNull(failure.get());
		assertEquals(threadCount * perThread, resources.size());
		for (final CountingResource resource : resources) {
			assertEquals(1, resource.cleanUps, resource.getName() + " cleaned up once");
			assertSame(Thread.currentThread(), resource.cleanedOn, resource.getName() + " on the render thread");
			assertTrue(resource.cleanedAtFrame >= resource.releasedAfterFrame + 2, resource.getName() + " released after frame "
					+ resource.releasedAfterFrame + ", cleaned up when frame " + resource.cleanedAtFrame + " began");
		}
		assertEquals(0, this.manager.getResourceCount());
		assertEquals(0, this.manager.getPendingCleanUpCount());
		assertEquals(0, device.pendingDeletionCount());
	}

	@Test
	void releaseToZeroLeavesTheManagerAndCleansUpAtTheNextUpdate() {
		final CountingResource resource = new CountingResource("one");
		assertEquals(1, this.manager.getResourceCount());
		resource.release();
		assertTrue(resource.isReleased());
		assertEquals(0, this.manager.getResourceCount());
		assertNull(this.manager.localKeep("one"));
		assertEquals(0, resource.cleanUps, "no OpenGL context: the clean-up waits for the OpenGL thread");
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps);
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps);
	}

	@Test
	void aKeptResourceLivesUntilItsLastRelease() {
		final CountingResource resource = new CountingResource("shared");
		resource.keep();
		assertEquals(2, resource.getCount());
		resource.release();
		assertFalse(resource.isReleased());
		assertSame(resource, this.manager.localKeep("shared"));
		resource.release();
		assertTrue(resource.isReleased());
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps);
	}

	@Test
	void aSecondReleaseIsIgnored() {
		final CountingResource resource = new CountingResource("twice");
		resource.release();
		resource.release();
		assertEquals(0, resource.getCount());
		this.manager.updateContext();
		assertEquals(1, resource.cleanUps);
	}

	@Test
	void aResourceIsRegisteredOnce() {
		final CountingResource resource = new CountingResource("once");
		this.manager.localAdd(resource);
		this.manager.localAdd(resource);
		assertEquals(1, this.manager.getResourceCount());
		resource.release();
		assertEquals(0, this.manager.getResourceCount());
		// A released resource does not come back.
		this.manager.localAdd(resource);
		assertEquals(0, this.manager.getResourceCount());
	}

	@Test
	void aReleasedResourceIsNotUpdated() {
		final CountingResource queued = new CountingResource("queued");
		this.manager.update(queued);
		queued.release();
		this.manager.update(queued);
		this.manager.updateContext();
		assertEquals(0, queued.updates);
		final CountingResource living = new CountingResource("living");
		this.manager.update(living);
		this.manager.updateContext();
		assertEquals(1, living.updates);
	}

	@Test
	void aFaultyResourceDoesNotStopTheUpdateOfTheOthers() {
		final Resource faulty = new CountingResource("faulty") {
			@Override
			public boolean updateContext() {
				throw new IllegalStateException("test: cannot be sent");
			}
		};
		final CountingResource sound = new CountingResource("sound");
		this.manager.update(faulty);
		this.manager.update(sound);
		this.manager.updateContext();
		assertEquals(1, sound.updates);
	}

	@Test
	void aWorkForTheOpenGlThreadWaitsForTheNextUpdate() {
		final AtomicInteger runs = new AtomicInteger();
		this.manager.runOnGlThread(runs::incrementAndGet);
		assertEquals(0, runs.get());
		this.manager.updateContext();
		assertEquals(1, runs.get());
		this.manager.updateContext();
		assertEquals(1, runs.get());
	}

	@Test
	void aCachedTextureIsKeptOnEachHit() {
		final ResourceTexture2 first = ResourceTexture2.createNamed("texture");
		final ResourceTexture2 second = ResourceTexture2.createNamed("texture");
		assertSame(first, second);
		assertEquals(2, first.getCount());
		assertEquals(1, this.manager.getResourceCount());
		first.release();
		assertFalse(first.isReleased(), "the other user still has it");
		second.release();
		assertTrue(first.isReleased());
		final ResourceTexture2 again = ResourceTexture2.createNamed("texture");
		assertNotSame(first, again);
		assertEquals(1, again.getCount());
	}

	@Test
	void aReleasedTextureDropsItsImage() {
		final ResourceTexture2 texture = ResourceTexture2.createNamed("image");
		assertEquals(32, texture.get().getWidth());
		texture.release();
		this.manager.updateContext();
		assertEquals(1, texture.get().getWidth());
	}

	@Test
	void aCachedCubeMapIsKeptOnEachHit() {
		// Faces that do not exist: journaled, nothing decoded, the cache works all the same.
		final Uri face = new Uri("DATA", "missing_face.png");
		final ResourceTextureCubeMap first = ResourceTextureCubeMap.create(face, face, face, face, face, face);
		final ResourceTextureCubeMap second = ResourceTextureCubeMap.create(face, face, face, face, face, face);
		assertSame(first, second);
		assertEquals(2, first.getCount());
		assertEquals(1, this.manager.getResourceCount());
		first.release();
		assertFalse(first.isReleased(), "the other user still has it");
		second.release();
		assertTrue(first.isReleased());
		assertEquals(0, this.manager.getResourceCount());
		final ResourceTextureCubeMap again = ResourceTextureCubeMap.create(face, face, face, face, face, face);
		assertNotSame(first, again);
		assertEquals(1, again.getCount());
	}

	@Test
	void concurrentKeepsReleasesAndCreationsLoseNoReference() throws InterruptedException {
		final CountingResource shared = new CountingResource("concurrent");
		final int threadCount = 8;
		final int rounds = 2000;
		final CountDownLatch start = new CountDownLatch(1);
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final List<Thread> threads = new ArrayList<>();
		for (int iii = 0; iii < threadCount; iii++) {
			final int index = iii;
			final Thread thread = new Thread(() -> {
				try {
					start.await();
					for (int jjj = 0; jjj < rounds; jjj++) {
						shared.keep();
						final CountingResource own = new CountingResource("own-" + index + "-" + jjj);
						this.manager.update(own);
						this.manager.update(shared);
						assertSame(shared, this.manager.localKeep("concurrent"));
						own.release();
						shared.release();
					}
				} catch (final Throwable ex) {
					failure.compareAndSet(null, ex);
				}
			});
			threads.add(thread);
			thread.start();
		}
		start.countDown();
		for (final Thread thread : threads) {
			thread.join();
		}
		assertNull(failure.get());
		// Every keep was matched by a release: only the creation reference is left.
		assertEquals(1, shared.getCount());
		assertFalse(shared.isReleased());
		assertEquals(1, this.manager.getResourceCount());
		this.manager.updateContext();
		assertEquals(0, shared.cleanUps);
		shared.release();
		this.manager.updateContext();
		assertEquals(1, shared.cleanUps);
	}

	@Test
	void aCachedResourceOfAnotherTypeThrows() {
		final CountingResource resource = new CountingResource("taken");
		assertThrows(IllegalStateException.class, () -> ResourceTexture2.createNamed("taken"));
		assertEquals(1, resource.getCount());
		assertEquals(1, this.manager.getResourceCount());
	}

	@Test
	void aVertexArrayIsRegisteredOnceAndForgottenWhenReleased() {
		final ResourceVirtualArrayObject vao = ResourceVirtualArrayObject.create(new float[] { 0, 0, 0, 1, 0, 0, 0, 1, 0 },
				new float[] { 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1 }, new int[] { 0, 1, 2 });
		final ResourceVirtualArrayObject dynamic = ResourceVirtualArrayObject.createDynamic();
		assertEquals(2, this.manager.getResourceCount());
		vao.flush();
		vao.release();
		dynamic.release();
		assertEquals(0, this.manager.getResourceCount());
		// Never sent to the graphic card: nothing to delete, and a released array is not sent any more.
		this.manager.updateContext();
		assertTrue(vao.updateContext());
		assertEquals(-1, vao.getGLID());
	}

	@Test
	void releasingAProgramReleasesItsShaders() {
		final Uri vertex = new Uri("DATA", "test.vert");
		final Uri fragment = new Uri("DATA", "test.frag");
		final ResourceProgram program = ResourceProgram.create(vertex, fragment);
		assertSame(program, ResourceProgram.create(vertex, fragment));
		assertEquals(2, program.getCount());
		// Looked up without keeping it: the program is its only user.
		final Resource shader = this.manager.localKeep(vertex.getValue());
		assertEquals(1, shader.getCount());
		assertEquals(3, this.manager.getResourceCount());
		program.release();
		assertFalse(program.isReleased());
		program.release();
		// The clean-up of the program releases the shaders, deleted in the same update.
		this.manager.updateContext();
		assertTrue(shader.isReleased());
		assertEquals(0, this.manager.getResourceCount());
	}

	@Test
	void aProgramThatFailsToBuildLeavesNothingInTheCache() {
		final Uri vertex = new Uri("DATA", "test.vert");
		final Uri fragment = new Uri("DATA", "taken.frag");
		// The name of the fragment shader is taken by another type: its creation throws inside the program.
		final CountingResource squatter = new CountingResource(fragment.getValue());
		assertThrows(IllegalStateException.class, () -> ResourceProgram.create(vertex, fragment));
		final String programName = vertex.getValue() + "<-->" + fragment.getValue();
		assertNull(this.manager.localKeep(programName), "no half-built program in the cache");
		// The clean-up of the abandoned program gives back the vertex shader it took.
		this.manager.updateContext();
		assertNull(this.manager.localKeep(vertex.getValue()));
		assertEquals(1, this.manager.getResourceCount(), "only the squatter");
		squatter.release();
		final ResourceProgram program = ResourceProgram.create(vertex, fragment);
		assertEquals(1, program.getCount());
		assertSame(program, this.manager.localKeep(programName));
	}

	@Test
	void aLostContextStillCleansUpTheReleasedResources() {
		final Uri vertex = new Uri("DATA", "lost.vert");
		final Uri fragment = new Uri("DATA", "lost.frag");
		final ResourceProgram program = ResourceProgram.create(vertex, fragment);
		final CountingResource living = new CountingResource("living");
		program.release();
		this.manager.contextHasBeenDestroyed();
		// The shaders the program held are given back with it.
		assertEquals(1, this.manager.getResourceCount());
		assertEquals(0, living.cleanUps);
	}

	@Test
	void releasingAColoredObjectGivesBackItsProgram() {
		final ResourceColored3DObject object = ResourceColored3DObject.create();
		// The object, its program and the two shaders of the program.
		assertEquals(4, this.manager.getResourceCount());
		object.release();
		this.manager.updateContext();
		assertEquals(0, this.manager.getResourceCount());
	}
}
