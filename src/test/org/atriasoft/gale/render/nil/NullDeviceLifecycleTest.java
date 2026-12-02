package org.atriasoft.gale.render.nil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;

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
