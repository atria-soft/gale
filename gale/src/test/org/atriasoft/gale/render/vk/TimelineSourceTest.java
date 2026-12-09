package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.atriasoft.gale.render.DeviceLostException;
import org.atriasoft.gale.render.FrameFences;
import org.junit.jupiter.api.Test;

/** The fences of the frames on the timeline: the value of frame n is n, frame n waits for n - 2 (RENDER_VULKAN.md section 5). */
class TimelineSourceTest {
	/** A timeline the test moves; the waits are noted. */
	private long reached;
	private final List<Long> waits = new ArrayList<>();

	private boolean await(final long value, final long timeoutNanos) {
		this.waits.add(value);
		return this.reached >= value;
	}

	@Test
	void frameNWaitsForTheValueOfFrameNMinusTwo() {
		final TimelineSource source = new TimelineSource(this::await);
		final FrameFences fences = new FrameFences(source, 2);
		for (long frame = 1; frame <= 5; frame++) {
			this.reached = frame - 2;
			assertEquals(Math.max(0, frame - 2), fences.awaitSlot(frame));
			source.submitted(frame);
			fences.frameEnded(frame);
		}
		assertEquals(List.of(1L, 2L, 3L), this.waits, "frames 1 and 2 wait for nothing, 3 for 1, 4 for 2, 5 for 3");
		assertEquals(5, source.lastSubmitted());
		assertEquals(2, fences.inFlight());
	}

	@Test
	void theTimelineOnlyGrowsAndHasNoValueBeforeTheFirstFrame() {
		final TimelineSource source = new TimelineSource(this::await);
		assertThrows(IllegalStateException.class, source::insert);
		source.submitted(3);
		assertEquals(3, source.insert());
		assertThrows(IllegalStateException.class, () -> source.submitted(3));
		source.delete(3);
	}

	@Test
	void aFrameThatNeverEndsIsALostDevice() {
		final TimelineSource source = new TimelineSource((value, timeout) -> false);
		final FrameFences fences = new FrameFences(source, 2);
		source.submitted(1);
		fences.frameEnded(1);
		assertThrows(DeviceLostException.class, () -> fences.awaitSlot(3));
	}
}
