package org.atriasoft.gale.render.vk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.TextureFormat;
import org.junit.jupiter.api.Test;

/** The order of delivery of the window captures of a late backend (RENDER_API.md section 2.10). */
class PendingCapturesTest {
	private final List<String> events = new ArrayList<>();

	private Supplier<PixelData> read(final long frame) {
		return () -> {
			this.events.add("read " + frame);
			return new PixelData(1, 1, TextureFormat.RGBA8, new byte[] { (byte) frame, 0, 0, 0 });
		};
	}

	private Runnable release(final long frame) {
		return () -> this.events.add("release " + frame);
	}

	private Consumer<PixelData> consumer(final String name) {
		return pixels -> this.events.add(name + " sees " + pixels.data()[0]);
	}

	@Test
	void theFramesAreDeliveredInOrderEachReadOnceItsConsumersInTheOrderAsked() {
		final PendingCaptures captures = new PendingCaptures();
		captures.add(3, List.of(this.consumer("a"), this.consumer("b")), this.read(3), this.release(3));
		captures.add(4, List.of(this.consumer("c")), this.read(4), this.release(4));
		assertEquals(3, captures.firstFrame());
		assertEquals(4, captures.lastFrame());
		assertEquals(2, captures.deliverUpTo(3));
		assertEquals(List.of("read 3", "a sees 3", "b sees 3", "release 3"), this.events);
		assertEquals(1, captures.deliverAll());
		assertEquals(List.of("read 3", "a sees 3", "b sees 3", "release 3", "read 4", "c sees 4", "release 4"), this.events);
		assertTrue(captures.isEmpty());
		assertEquals(0, captures.lastFrame());
	}

	@Test
	void aConsumerThatFailsStopsNeitherTheOthersNorTheRelease() {
		final PendingCaptures captures = new PendingCaptures();
		final Consumer<PixelData> failing = pixels -> {
			throw new IllegalStateException("consumer failure (expected by the test)");
		};
		captures.add(1, List.of(failing, this.consumer("after")), this.read(1), this.release(1));
		assertEquals(1, captures.deliverAll());
		assertEquals(List.of("read 1", "after sees 1", "release 1"), this.events);
	}

	@Test
	void aReadThatFailsReleasesTheBufferAndTheNextFrameIsDelivered() {
		final PendingCaptures captures = new PendingCaptures();
		captures.add(1, List.of(this.consumer("lost")), () -> {
			throw new IllegalStateException("read failure (expected by the test)");
		}, this.release(1));
		captures.add(2, List.of(this.consumer("next")), this.read(2), this.release(2));
		assertEquals(1, captures.deliverAll());
		assertEquals(List.of("release 1", "read 2", "next sees 2", "release 2"), this.events);
	}

	@Test
	void anAbandonedDeviceDropsThemWithoutReadingAndFramesOnlyGrow() {
		final PendingCaptures captures = new PendingCaptures();
		captures.add(5, List.of(this.consumer("x"), this.consumer("y")), this.read(5), this.release(5));
		assertThrows(IllegalArgumentException.class, () -> captures.add(5, List.of(), this.read(5), this.release(5)));
		assertEquals(2, captures.dropAll());
		assertEquals(List.of("release 5"), this.events);
		assertTrue(captures.isEmpty());
	}
}
