package org.atriasoft.gale.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicIntegerArray;

import org.junit.jupiter.api.Test;

/** The queue of deferred deletions: the render thread runs it while another thread may clear it (a device closing). */
class DeferredDeletionsTest {

	@Test
	void aDeletionRunsOnceItsFramesInFlightAreOver() {
		final DeferredDeletions deletions = new DeferredDeletions();
		final AtomicIntegerArray ran = new AtomicIntegerArray(2);
		deletions.add(() -> ran.incrementAndGet(0), 1);
		deletions.add(() -> ran.incrementAndGet(1), 2);
		deletions.runDue(2, 2);
		assertEquals(0, ran.get(0));
		deletions.runDue(3, 2);
		assertEquals(1, ran.get(0));
		assertEquals(0, ran.get(1));
		deletions.runDue(4, 2);
		assertEquals(1, ran.get(1));
		assertEquals(0, deletions.size());
	}

	@Test
	void aClearWhileTheRenderThreadRunsNeverRunsADeletionTwiceNorLosesTheOnesNotCleared() throws InterruptedException {
		final int count = 20_000;
		final DeferredDeletions deletions = new DeferredDeletions();
		final AtomicIntegerArray ran = new AtomicIntegerArray(count);
		for (int i = 0; i < count; i++) {
			final int index = i;
			deletions.add(() -> ran.incrementAndGet(index), 0);
		}
		final AtomicBoolean stop = new AtomicBoolean();
		final Thread clearer = new Thread(() -> {
			while (!stop.get()) {
				deletions.clear();
				Thread.yield();
			}
		});
		clearer.start();
		try {
			deletions.runDue(2, 2);
		} finally {
			stop.set(true);
			clearer.join();
		}
		for (int i = 0; i < count; i++) {
			assertTrue(ran.get(i) <= 1, "deletion " + i + " ran " + ran.get(i) + " times");
		}
		assertEquals(0, deletions.size());
	}
}
