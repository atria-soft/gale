package org.atriasoft.gale.test.apicheck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.gale.Gale;
import org.atriasoft.gale.context.Backends;
import org.atriasoft.gale.context.WindowContext;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.test.FacadeModeGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * A gale application runs without a screen (RENDER_API.md R2.7): {@code Gale.run} with {@code -Dgale.backend=null} opens the
 * headless window (the default window of the null backend), makes a {@link NullDevice} on its thread, and the API mode of
 * the render API check draws three frames of its grid in the frames gale opens, then stops itself; {@code Gale.run} returns
 * its exit code once the application is closed.
 */
@ExtendWith(FacadeModeGuard.class)
class HeadlessApiCheckTest {
	private static final int FRAMES = 3;

	@Test
	void threeFramesOfTheApiCheckOnTheNullBackendInAHeadlessWindow() {
		final AtomicReference<NullDevice> device = new AtomicReference<>();
		final ApiCheckApplication application = new ApiCheckApplication(HeadlessApiCheckTest.FRAMES, given -> {
			final NullDevice nullDevice = assertInstanceOf(NullDevice.class, given);
			ApiCheckReflections.register(nullDevice);
			device.set(nullDevice);
		});
		final String backend = System.getProperty(Backends.BACKEND_PROPERTY);
		final String window = System.getProperty(Backends.WINDOW_PROPERTY);
		final int code;
		try {
			System.setProperty(Backends.BACKEND_PROPERTY, "null");
			System.clearProperty(Backends.WINDOW_PROPERTY);
			code = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> Gale.run(application, new String[0]));
		} finally {
			HeadlessApiCheckTest.restore(Backends.BACKEND_PROPERTY, backend);
			HeadlessApiCheckTest.restore(Backends.WINDOW_PROPERTY, window);
		}
		assertNull(application.failure(), "a frame of the grid failed");
		assertEquals(0, code, "exit code of Gale.run");
		final WindowContext context = assertInstanceOf(WindowContext.class, application.context());
		assertEquals("null", context.getRenderBackend().name());
		assertEquals("headless", context.getWindow().name());
		assertEquals(List.of("onCreate", "onDestroy"), application.lifecycle());
		assertEquals(HeadlessApiCheckTest.FRAMES, application.framesDrawn());
		assertEquals(HeadlessApiCheckTest.FRAMES, application.readbacks(), "one readback read per frame");
		final NullDevice nullDevice = device.get();
		assertEquals(HeadlessApiCheckTest.FRAMES, nullDevice.frameCount(), "one frame of the device per frame drawn");
		assertEquals((long) HeadlessApiCheckTest.FRAMES * RenderApiCheck.ApiGrid.PASSES_PER_FRAME, nullDevice.passCount());
		assertEquals((long) HeadlessApiCheckTest.FRAMES * RenderApiCheck.ApiGrid.API_DRAWS_PER_FRAME, nullDevice.drawCalls());
		assertNull(context.getRenderDevice(), "the device is detached at the end");
		assertEquals(0, nullDevice.liveObjectCount(), "the device is closed at the end");
	}

	private static void restore(final String key, final String value) {
		if (value == null) {
			System.clearProperty(key);
		} else {
			System.setProperty(key, value);
		}
	}
}
