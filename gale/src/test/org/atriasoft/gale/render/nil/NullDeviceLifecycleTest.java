package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.ProgramReflection;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.RenderTarget;
import org.atriasoft.gale.render.RenderTargetDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.TestLayouts;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.etk.Uri;
import org.junit.jupiter.api.Test;

/** Frames in flight and deferred destruction on the null device, as the resource lifecycle will use them (R2.5). */
class NullDeviceLifecycleTest {
	private final NullDevice device = new NullDevice();
	private final Thread renderThread = Thread.currentThread();

	private void frames(final int count) {
		for (int i = 0; i < count; i++) {
			this.device.beginFrame().close();
		}
	}

	@Test
	void anObjectIsDestroyedWhenTheFrameTwoAfterBegins() {
		final GpuBuffer buffer = this.device.createBuffer(
				new BufferDesc("b", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
		try (Frame frame = this.device.beginFrame()) {
			assertEquals(1, frame.index());
			this.device.destroyLater(buffer);
			assertTrue(buffer.isDestroyed(), "unusable at once");
			assertFalse(this.device.isReleased(buffer), "but frame 1 may still be using it");
		}
		assertEquals(1, this.device.pendingDestroyCount());
		try (Frame frame = this.device.beginFrame()) {
			assertEquals(2, frame.index());
			assertFalse(this.device.isReleased(buffer), "frame 2 begins: frame 1 may still be in flight");
		}
		try (Frame frame = this.device.beginFrame()) {
			assertEquals(3, frame.index());
			assertTrue(this.device.isReleased(buffer), "frame 3 = 1 + framesInFlight");
		}
		assertEquals(0, this.device.pendingDestroyCount());
		assertEquals(1, this.device.destroyedObjectCount());
	}

	@Test
	void destroyLaterBetweenFramesCountsFromTheLastFrame() {
		frames(1);
		final GpuTexture texture = new RenderFixture(this.device).color;
		this.device.destroyLater(texture);
		frames(1);
		assertFalse(this.device.isReleased(texture));
		frames(1);
		assertTrue(this.device.isReleased(texture));
	}

	@Test
	void destroyLaterIsSafeFromOtherThreads() throws InterruptedException {
		final RenderFixture fx = new RenderFixture(this.device);
		final List<GpuBuffer> buffers = List.of(fx.vertexBuffers);
		final Thread[] threads = new Thread[buffers.size()];
		for (int i = 0; i < threads.length; i++) {
			final GpuBuffer buffer = buffers.get(i);
			threads[i] = new Thread(() -> this.device.destroyLater(buffer));
			threads[i].start();
		}
		for (final Thread thread : threads) {
			thread.join();
		}
		assertEquals(4, this.device.pendingDestroyCount());
		frames(3);
		assertEquals(4, this.device.destroyedObjectCount());
		for (final GpuBuffer buffer : buffers) {
			assertTrue(this.device.isReleased(buffer));
		}
	}

	@Test
	void theWindowIsRemadeAtItsNewSize() {
		final GpuTexture before;
		try (Frame frame = this.device.beginFrame()) {
			before = frame.window().color().texture();
			assertEquals(NullDevice.DEFAULT_WIDTH, frame.window().width());
			assertSame(before, frame.window().color().texture());
		}
		this.device.setWindowSize(320, 200);
		assertTrue(before.isDestroyed());
		try (Frame frame = this.device.beginFrame()) {
			assertEquals(320, frame.window().width());
			assertEquals(200, frame.window().color().texture().desc().height());
			assertEquals(320, frame.window().depth().width());
			assertThrows(IllegalStateException.class, () -> this.device.setWindowSize(10, 10), "not during a frame");
		}
		assertThrows(IllegalArgumentException.class, () -> this.device.setWindowSize(0, 10));
	}

	@Test
	void aProgramLoadedFromUrisHasTheRegisteredReflection() {
		final Uri vertex = new Uri("DATA", "sky/sky.vert", "dementia");
		final Uri fragment = new Uri("DATA", "sky/sky.frag", "dementia");
		assertEquals(ProgramReflection.EMPTY, this.device.loadProgram(vertex, fragment).reflection());
		final ProgramReflection reflection = TestLayouts.program();
		this.device.registerProgram(vertex, fragment, reflection);
		final ShaderProgram program = this.device.loadProgram(vertex, fragment);
		assertEquals(reflection, program.reflection());
		assertFalse(program.uniform("in_lights[2].color").isAbsent());
		assertTrue(program.uniform("in_nothing").isAbsent());
		assertSame(program.uniform("in_sunCount"), program.uniform("in_sunCount") , "resolved once");
	}

	@Test
	void capabilitiesAreReadableFromAnyThread() throws InterruptedException {
		final Object[] seen = new Object[1];
		final Thread thread = new Thread(() -> seen[0] = this.device.capabilities());
		thread.start();
		thread.join();
		assertNotNull(seen[0]);
		assertEquals("null", this.device.capabilities().backend());
		assertEquals(2, this.device.capabilities().framesInFlight());
	}

	@Test
	void aRenderTargetIsRemadeAtANewSizeAndTellsItByItsGeneration() {
		final RenderTarget target = RenderTarget.create(this.device, new RenderTargetDesc("scene", 64, 32,
				List.of(TextureFormat.RGBA8), TextureFormat.DEPTH24, 1));
		assertEquals(1, target.generation());
		final GpuTexture color = target.color(0);
		final GpuTexture depth = target.depth();
		assertTrue(color.desc().usage().contains(TextureUsage.SAMPLED));
		assertFalse(target.ensureSize(64, 32), "same size, nothing to do");
		assertEquals(1, target.generation());
		assertTrue(target.ensureSize(128, 64));
		assertEquals(2, target.generation());
		assertTrue(color.isDestroyed());
		assertTrue(depth.isDestroyed());
		assertEquals(128, target.color(0).desc().width());
		assertEquals(64, target.depth().desc().height());
		frames(3);
		assertTrue(this.device.isReleased(color), "the old textures leave through destroyLater");
		assertFalse(target.color(0).isDestroyed());
	}

	@Test
	void aRenderTargetKeepsItsSizeWhenTheWindowIsMinimized() {
		final RenderTarget target = RenderTarget.create(this.device, new RenderTargetDesc("scene", 64, 32,
				List.of(TextureFormat.RGBA8), TextureFormat.DEPTH24, 1));
		final GpuTexture color = target.color(0);
		assertFalse(target.ensureSize(0, 0));
		assertFalse(target.ensureSize(0, 32));
		assertFalse(target.ensureSize(64, -1));
		assertEquals(1, target.generation());
		assertEquals(64, target.width());
		assertFalse(color.isDestroyed(), "the target stays valid");
		assertSame(color, target.color(0));
		assertTrue(target.ensureSize(32, 16), "and resizes normally afterwards");
	}

	@Test
	void aDestroyedPipelineLeavesTheCacheAndTheNextRequestBuildsANewOne() {
		final RenderFixture fx = new RenderFixture(this.device);
		assertEquals(1, this.device.pipelineCount());
		this.device.destroyLater(fx.pipeline);
		assertEquals(0, this.device.pipelineCount());
		final Pipeline again = this.device.pipeline(fx.pipeline.state(), "again");
		assertFalse(again == fx.pipeline);
		assertFalse(again.isDestroyed());
		assertSame(again, this.device.pipeline(fx.pipeline.state(), "same state, same pipeline"));
		assertEquals(1, this.device.pipelineCount());
	}

	@Test
	void destroyLaterAfterCloseDoesNothing() throws InterruptedException {
		final RenderFixture fx = new RenderFixture(this.device);
		this.device.close();
		this.device.destroyLater(fx.albedo);
		final Thread other = new Thread(() -> this.device.destroyLater(fx.pipeline));
		other.start();
		other.join();
		assertEquals(0, this.device.pendingDestroyCount());
	}

	@Test
	void aDeferredDeletionRunsWhenTheFrameTwoAfterBegins() {
		final List<Long> ranAt = new ArrayList<>();
		try (Frame frame = this.device.beginFrame()) {
			this.device.deferDestruction(() -> ranAt.add(this.device.frameCount() + 1));
		}
		assertEquals(1, this.device.pendingDeletionCount());
		frames(1);
		assertTrue(ranAt.isEmpty(), "frame 2 begins: frame 1 may still be in flight");
		frames(1);
		assertEquals(List.of(3L), ranAt, "frame 3 = 1 + framesInFlight");
		assertEquals(0, this.device.pendingDeletionCount());
		frames(2);
		assertEquals(1, ranAt.size(), "run once");
	}

	@Test
	void aDeferredDeletionGivenOnAnotherThreadRunsOnTheRenderThread() throws InterruptedException {
		frames(1);
		final AtomicReference<Thread> ranOn = new AtomicReference<>();
		final Thread other = new Thread(() -> this.device.deferDestruction(() -> ranOn.set(Thread.currentThread())));
		other.start();
		other.join();
		frames(1);
		assertNull(ranOn.get());
		frames(1);
		assertSame(Thread.currentThread(), ranOn.get());
	}

	@Test
	void aDeletionGivenByADeletionWaitsForItsOwnFrames() {
		final List<String> ran = new ArrayList<>();
		this.device.deferDestruction(() -> {
			ran.add("program");
			// the clean-up of a program releases its shaders
			this.device.deferDestruction(() -> ran.add("shader"));
		});
		frames(2);
		assertEquals(List.of("program"), ran);
		frames(1);
		assertEquals(List.of("program"), ran, "given while frame 2 began: due at frame 4");
		frames(1);
		assertEquals(List.of("program", "shader"), ran);
	}

	@Test
	void deferredDeletionsRunInOrderAndAFailureStopsNone() {
		final List<Integer> ran = new ArrayList<>();
		this.device.deferDestruction(() -> ran.add(1));
		this.device.deferDestruction(() -> {
			throw new IllegalStateException("test: a deletion that fails");
		});
		this.device.deferDestruction(() -> ran.add(3));
		frames(2);
		assertEquals(List.of(1, 3), ran);
	}

	@Test
	void closeRunsTheDeletionsLeftThenIgnoresTheNextOnes() throws InterruptedException {
		final AtomicInteger ran = new AtomicInteger();
		frames(1);
		this.device.deferDestruction(ran::incrementAndGet);
		this.device.close();
		assertEquals(1, ran.get(), "closed on the render thread: run at once");
		this.device.deferDestruction(ran::incrementAndGet);
		final Thread other = new Thread(() -> this.device.deferDestruction(ran::incrementAndGet));
		other.start();
		other.join();
		assertEquals(0, this.device.pendingDeletionCount());
		assertEquals(1, ran.get());
	}

	@Test
	void aClosedDeviceRefusesADeferredDeletionSoTheCallerDoesItItself() {
		final AtomicInteger ran = new AtomicInteger();
		assertTrue(this.device.deferDestruction(ran::incrementAndGet), "an open device takes it");
		this.device.close();
		assertEquals(1, ran.get());
		assertFalse(this.device.deferDestruction(ran::incrementAndGet), "closed: refused, and never run");
		assertEquals(1, ran.get());
		assertEquals(0, this.device.pendingDeletionCount());
	}

	@Test
	void anAbandonedDeviceRunsNothingEvenOnTheRenderThreadAndRefusesTheNextDeletions() {
		final AtomicInteger ran = new AtomicInteger();
		final GpuBuffer buffer = this.device.createBuffer(
				new BufferDesc("abandoned", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
		frames(1);
		assertTrue(this.device.deferDestruction(ran::incrementAndGet));
		this.device.abandon();
		assertEquals(0, ran.get(), "the context is lost: nothing is run, even on the render thread");
		assertEquals(0, this.device.pendingDeletionCount());
		assertTrue(buffer.isDestroyed());
		assertFalse(this.device.deferDestruction(ran::incrementAndGet));
		assertThrows(IllegalStateException.class, () -> this.device.beginFrame(), "an abandoned device is closed");
		this.device.close();
		assertEquals(0, ran.get());
	}

	@Test
	void closeOffTheRenderThreadDropsTheDeletionsLeft() throws InterruptedException {
		final AtomicInteger ran = new AtomicInteger();
		this.device.deferDestruction(ran::incrementAndGet);
		final Thread other = new Thread(this.device::close);
		other.start();
		other.join();
		assertEquals(0, ran.get(), "no context there: dropped");
		assertEquals(0, this.device.pendingDeletionCount());
	}

	@Test
	void manyThreadsGiveDeletionsWhileTheRenderThreadDrawsAndEachRunsOnceAndNeverEarly() throws InterruptedException {
		final int threadCount = 4;
		final int perThread = 500;
		final List<long[]> runs = Collections.synchronizedList(new ArrayList<>());
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final List<Thread> threads = new ArrayList<>();
		for (int t = 0; t < threadCount; t++) {
			final Thread thread = new Thread(() -> {
				try {
					for (int i = 0; i < perThread; i++) {
						// the last frame begun when the deletion is given: it runs two frames after it at the soonest
						final long given = this.device.frameCount();
						this.device.deferDestruction(() -> runs.add(new long[] { given, this.device.frameCount() + 1,
								Thread.currentThread() == this.renderThread ? 1 : 0 }));
					}
				} catch (final Throwable ex) {
					failure.compareAndSet(null, ex);
				}
			});
			threads.add(thread);
			thread.start();
		}
		while (threads.stream().anyMatch(Thread::isAlive)) {
			frames(1);
		}
		for (final Thread thread : threads) {
			thread.join();
		}
		frames(2);
		assertNull(failure.get());
		assertEquals(threadCount * perThread, runs.size(), "each deletion runs once");
		for (final long[] run : runs) {
			assertTrue(run[1] >= run[0] + 2, "given after frame " + run[0] + ", run when frame " + run[1] + " began");
			assertEquals(1, run[2], "on the render thread");
		}
	}

	@Test
	void aPipelineIsNeverCachedForAProgramDestroyedAtTheSameTime() throws InterruptedException {
		for (int round = 0; round < 300; round++) {
			final ShaderProgram program = this.device.createProgram("raced" + round, ProgramReflection.EMPTY);
			final PipelineState state = new PipelineState(program, VertexLayout.NONE, Topology.TRIANGLES, RasterState.DEFAULT,
					DepthState.OFF, BlendState.OPAQUE);
			final Thread other = new Thread(() -> this.device.destroyLater(program));
			other.start();
			try {
				this.device.pipeline(state, "raced");
			} catch (final IllegalStateException e) {
				// the program was destroyed first: the request is refused
			}
			other.join();
			assertEquals(0, this.device.pipelineCount(), "round " + round + ": no pipeline of a destroyed program stays in the cache");
		}
	}

	@Test
	void aMultisampleTargetIsAnAttachmentOnly() {
		final RenderTarget target = RenderTarget.create(this.device, new RenderTargetDesc("msaa", 64, 32,
				List.of(TextureFormat.RGBA8), TextureFormat.DEPTH24, 4));
		assertEquals(4, target.color(0).desc().samples());
		assertFalse(target.color(0).desc().usage().contains(TextureUsage.SAMPLED));
		target.destroy();
		assertTrue(target.depth() == null);
		assertThrows(IllegalArgumentException.class, () -> new RenderTargetDesc("none", 1, 1, List.of(), null, 1));
	}
}
