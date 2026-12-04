package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The queue of what waits for the frames in flight: due when frame {@code k + framesInFlight} begins (RENDER_VULKAN.md 4.5). */
class FrameQueueTest {
	@Test
	void anItemGivenWhileFrameKIsTheLastBegunGoesWhenFrameKPlusTwoBegins() {
		final FrameQueue<String> queue = new FrameQueue<>(2);
		queue.add("in frame 3", 3);
		assertTrue(queue.takeDue(3).isEmpty());
		assertTrue(queue.takeDue(4).isEmpty(), "frame 4 waited for frame 2 only: frame 3 may still use it");
		assertEquals(List.of("in frame 3"), queue.takeDue(5), "frame 5 waited for frame 3");
		assertEquals(0, queue.size());
	}

	@Test
	void beforeTheFirstFrameAnItemGoesWhenFrameTwoBegins() {
		final FrameQueue<String> queue = new FrameQueue<>(2);
		queue.add("loaded", 0);
		assertTrue(queue.takeDue(1).isEmpty());
		assertEquals(List.of("loaded"), queue.takeDue(2));
	}

	@Test
	void everyDueItemIsTakenInOrderEvenBehindOneThatIsNot() {
		final FrameQueue<String> queue = new FrameQueue<>(2);
		queue.add("a", 5);
		queue.add("b", 4);
		queue.add("c", 3);
		queue.add("d", 4);
		assertEquals(List.of("b", "c", "d"), queue.takeDue(6));
		assertEquals(List.of("a"), queue.takeAll());
	}

	@Test
	void takeAllAndClearEmptyIt() {
		final FrameQueue<Integer> queue = new FrameQueue<>(3);
		queue.add(1, 10);
		queue.add(2, 11);
		assertTrue(queue.takeDue(12).isEmpty(), "three frames in flight: frame 10 goes when 13 begins");
		assertEquals(List.of(1, 2), queue.takeAll());
		queue.add(3, 1);
		queue.clear();
		assertEquals(0, queue.size());
		assertThrows(IllegalArgumentException.class, () -> new FrameQueue<String>(0));
	}
}
