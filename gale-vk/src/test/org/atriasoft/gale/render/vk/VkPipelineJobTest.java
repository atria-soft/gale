package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.gale.render.RenderException;
import org.junit.jupiter.api.Test;

/**
 * A pipeline compiled ahead is made once, and its handle has one owner.
 */
class VkPipelineJobTest {
	@Test
	void aDrawCompilesTheOneNoThreadBegan() {
		final AtomicReference<Thread> by = new AtomicReference<>();
		final AtomicInteger count = new AtomicInteger();
		final VkPipelineJob job = new VkPipelineJob(() -> {
			by.set(Thread.currentThread());
			return new VkPipelineJob.Made(count.incrementAndGet(), 0, 0);
		});
		assertFalse(job.isDone());
		assertEquals(1, job.take().handle());
		assertSame(Thread.currentThread(), by.get());
		// the thread that comes after finds it done
		job.run();
		assertEquals(1, count.get());
		assertTrue(job.isDone());
	}

	@Test
	void aDrawWaitsForTheOneThatWasBegun() throws Exception {
		final CountDownLatch began = new CountDownLatch(1);
		final CountDownLatch go = new CountDownLatch(1);
		final VkPipelineJob job = new VkPipelineJob(() -> {
			began.countDown();
			try {
				go.await(10, TimeUnit.SECONDS);
			} catch (final InterruptedException _) {
				Thread.currentThread().interrupt();
			}
			return new VkPipelineJob.Made(42, 3, 7);
		});
		job.start();
		assertTrue(began.await(10, TimeUnit.SECONDS));
		assertFalse(job.isDone());
		go.countDown();
		assertEquals(new VkPipelineJob.Made(42, 3, 7), job.take());
	}

	@Test
	void theOneGivenUpIsNotCompiledOrGivesItsHandle() {
		final AtomicInteger count = new AtomicInteger();
		final VkPipelineJob waiting = new VkPipelineJob(() -> new VkPipelineJob.Made(count.incrementAndGet(), 0, 0));
		assertEquals(0, waiting.abandon());
		waiting.run();
		assertEquals(0, count.get(), "never compiled");
		final VkPipelineJob done = new VkPipelineJob(() -> new VkPipelineJob.Made(9, 0, 0));
		done.run();
		assertEquals(9, done.abandon());
	}

	@Test
	void aRefusalComesOutAtTheDraw() {
		final RenderException refusal = new RenderException("a pipeline", "refused", "");
		final VkPipelineJob job = new VkPipelineJob(() -> {
			throw refusal;
		});
		job.run();
		assertSame(refusal, assertThrows(RenderException.class, job::take));
		assertEquals(0, job.abandon());
	}
}
