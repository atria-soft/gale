package org.atriasoft.gale.render.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.atriasoft.gale.render.DeviceLostException;
import org.junit.jupiter.api.Test;

/** The frames in flight and their fences, with fences that a test signals. */
class FrameFencesTest {
	/** Fences numbered from 1, signalled when the test says so. */
	private static class FakeFences implements FrameFences.Source {
		final List<String> calls = new ArrayList<>();
		final Set<Long> signalled = new HashSet<>();
		long next = 1;
		int waits;

		@Override
		public long insert() {
			this.calls.add("insert " + this.next);
			return this.next++;
		}

		@Override
		public boolean await(final long fence, final long timeoutNanos) {
			this.waits++;
			this.calls.add("await " + fence);
			return this.signalled.contains(fence);
		}

		@Override
		public void delete(final long fence) {
			this.calls.add("delete " + fence);
		}
	}

	@Test
	void aFrameWaitsForTheFrameThatUsedItsSlot() {
		final FakeFences source = new FakeFences();
		final FrameFences fences = new FrameFences(source, 2);
		assertEquals(0, fences.awaitSlot(1), "nothing in flight before frame 1");
		fences.frameEnded(1);
		assertEquals(0, fences.awaitSlot(2));
		fences.frameEnded(2);
		assertEquals(2, fences.inFlight());
		source.signalled.add(1L);
		assertEquals(1, fences.awaitSlot(3), "frame 3 reuses the slot of frame 1");
		assertEquals(List.of("insert 1", "insert 2", "await 1", "delete 1"), source.calls);
		assertEquals(1, fences.inFlight());
		fences.frameEnded(3);
		source.signalled.add(2L);
		assertEquals(2, fences.awaitSlot(4));
	}

	@Test
	void aSlowFrameIsWaitedForStepByStep() {
		final FakeFences source = new FakeFences() {
			@Override
			public boolean await(final long fence, final long timeoutNanos) {
				super.await(fence, timeoutNanos);
				return this.waits >= 3;
			}
		};
		final FrameFences fences = new FrameFences(source, 2);
		fences.frameEnded(1);
		fences.frameEnded(2);
		assertEquals(1, fences.awaitSlot(3));
		assertEquals(3, source.waits);
	}

	@Test
	void aFrameThatNeverEndsIsALostDevice() {
		final FakeFences source = new FakeFences();
		final FrameFences fences = new FrameFences(source, 2);
		fences.frameEnded(1);
		fences.frameEnded(2);
		assertThrows(DeviceLostException.class, () -> fences.awaitSlot(3));
		assertEquals(FrameFences.LOST_AFTER_NANOS / FrameFences.WAIT_STEP_NANOS, source.waits);
	}

	@Test
	void aSlotIsNotReusedWithoutItsWaitAndCloseForgetsEverything() {
		final FakeFences source = new FakeFences();
		final FrameFences fences = new FrameFences(source, 2);
		fences.frameEnded(1);
		assertThrows(IllegalStateException.class, () -> fences.frameEnded(3), "frame 3 must wait for frame 1 first");
		fences.frameEnded(2);
		fences.close();
		assertEquals(0, fences.inFlight());
		assertEquals(Set.of("delete 1", "delete 2"), Set.copyOf(source.calls.subList(2, 4)));
	}
}
