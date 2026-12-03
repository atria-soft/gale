package org.atriasoft.gale.backend3d;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The queue of requests of the frame capture, served by the render loop (the reading of the pixels is faked). */
class FrameCapturePendingTest {

	private final AtomicInteger readings = new AtomicInteger();
	private final BufferedImage frame = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);

	private BufferedImage read() {
		this.readings.incrementAndGet();
		return this.frame;
	}

	/** The queue is static: whatever a test left in it is served, so that the next one starts empty. */
	@AfterEach
	void drain() {
		FrameCapture.processPending(this::read);
		assertFalse(FrameCapture.isPending());
	}

	@Test
	void nothingAskedReadsNothing() {
		FrameCapture.processPending(this::read);
		assertEquals(0, this.readings.get());
		assertFalse(FrameCapture.isPending());
	}

	@Test
	void aRequestIsServedOnceByOneReading() {
		final List<BufferedImage> got = new ArrayList<>();
		FrameCapture.request(got::add);
		FrameCapture.request(got::add);
		assertTrue(FrameCapture.isPending());
		FrameCapture.processPending(this::read);
		assertEquals(1, this.readings.get());
		assertEquals(2, got.size());
		assertSame(this.frame, got.get(0));
		assertSame(this.frame, got.get(1));
		assertFalse(FrameCapture.isPending());
		// The next frame serves nothing more.
		FrameCapture.processPending(this::read);
		assertEquals(1, this.readings.get());
		assertEquals(2, got.size());
	}

	@Test
	void aFrameOfTheDeviceServesTheRequestWhenItCloses() {
		final NullDevice device = new NullDevice();
		final List<BufferedImage> got = new ArrayList<>();
		FrameCapture.request(got::add);
		try (Frame frame = device.beginFrame()) {
			FrameCapture.processPending(frame);
			assertTrue(got.isEmpty(), "read when the frame closes, after its last draw");
		}
		assertEquals(1, got.size());
		assertEquals(NullDevice.DEFAULT_WIDTH, got.get(0).getWidth());
		assertEquals(NullDevice.DEFAULT_HEIGHT, got.get(0).getHeight());
		assertEquals(0xFF000000, got.get(0).getRGB(0, 0), "the null device reads back opaque black");
		assertFalse(FrameCapture.isPending());
		// The next frame serves nothing more.
		try (Frame frame = device.beginFrame()) {
			FrameCapture.processPending(frame);
		}
		assertEquals(1, got.size());
	}

	@Test
	void aFailingConsumerDoesNotStopTheOthers() {
		final List<String> served = new ArrayList<>();
		FrameCapture.request(image -> served.add("before"));
		FrameCapture.request(image -> {
			throw new IllegalStateException("boom");
		});
		FrameCapture.request(image -> served.add("after"));
		FrameCapture.processPending(this::read);
		assertEquals(List.of("before", "after"), served);
		assertFalse(FrameCapture.isPending());
	}

	@Test
	void aFileRequestWritesThePng(@TempDir final Path folder) throws IOException {
		final Path file = folder.resolve("deep/capture.png");
		FrameCapture.request(file);
		FrameCapture.processPending(this::read);
		assertTrue(Files.size(file) > 0);
	}
}
