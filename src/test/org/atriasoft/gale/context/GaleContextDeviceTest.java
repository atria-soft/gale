package org.atriasoft.gale.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.gale.backend3d.FrameCapture;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.resource.Resource;
import org.atriasoft.gale.resource.ResourceManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The render device of a context (R2.5): given to the resource manager, a frame of it per frame drawn, detached by a lost
 * context, closed at the end of the application. What an application draws needs OpenGL (the facade): the reference scenes
 * check it; the draw loop runs here without an application, which makes no OpenGL call.
 */
class GaleContextDeviceTest {

	/** A resource that counts its clean-ups, and touches no OpenGL. */
	private static final class CountingResource extends Resource {
		private int cleanUps = 0;
		private boolean forgotBeforeCleanUp = false;
		private boolean forgot = false;

		CountingResource(final String name) {
			super(name);
		}

		@Override
		public void cleanUp() {
			this.cleanUps++;
			this.forgotBeforeCleanUp = this.forgot;
		}

		@Override
		public void removeContextToLate() {
			this.forgot = true;
		}
	}

	/** An application that draws nothing (no OpenGL call) and counts its draws; {@code failure} is thrown by its draw. */
	private static final class QuietApplication extends GaleApplicationTest {
		private final List<String> events;
		private final RuntimeException failure;

		QuietApplication(final List<String> events, final RuntimeException failure) {
			this.events = events;
			this.failure = failure;
		}

		@Override
		public void onDraw(final GaleContext context) {
			this.events.add("onDraw");
			if (this.failure != null) {
				throw this.failure;
			}
		}

		@Override
		public void onDestroy(final GaleContext context) {
			this.events.add("onDestroy");
		}
	}

	private GaleContextTest context;
	private ResourceManager manager;
	private NullDevice device;
	/** What the recording device saw, in order: setWindowSize(WxH), beginFrame, captureWindow, close. */
	private final List<String> events = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.context = new GaleContextTest();
		this.manager = this.context.getResourcesManager();
		this.manager.updateContext();
		this.device = new NullDevice();
		this.context.setRenderDevice(this.device);
	}

	/** A capture left pending by a test that failed would be served by the next one. */
	@AfterEach
	void drainCaptures() {
		try (Frame frame = new NullDevice().beginFrame()) {
			FrameCapture.processPending(frame);
		}
	}

	/**
	 * The null device seen through a recorder: every setWindowSize, beginFrame, captureWindow and close of a frame is noted
	 * in {@link #events}. When {@code windowPixels} is given, a frame serves its window captures with it (top row first)
	 * when it closes, in place of the black the null device reads.
	 */
	private RenderDevice recording(final PixelData windowPixels) {
		final Class<?>[] deviceType = {RenderDevice.class};
		final Class<?>[] frameType = {Frame.class};
		return (RenderDevice) Proxy.newProxyInstance(RenderDevice.class.getClassLoader(), deviceType, (proxy, method, args) -> {
			if (method.getName().equals("setWindowSize")) {
				this.events.add("setWindowSize(" + args[0] + "x" + args[1] + ")");
			}
			final Object result = invoke(this.device, method, args);
			if (!method.getName().equals("beginFrame")) {
				return result;
			}
			this.events.add("beginFrame");
			final Frame frame = (Frame) result;
			final List<Consumer<PixelData>> captures = new ArrayList<>();
			return Proxy.newProxyInstance(Frame.class.getClassLoader(), frameType, (framed, call, callArgs) -> {
				if (call.getName().equals("captureWindow") && windowPixels != null) {
					this.events.add("captureWindow");
					captures.add(castConsumer(callArgs[0]));
					return null;
				}
				if (call.getName().equals("close")) {
					this.events.add("close");
					invoke(frame, call, callArgs);
					captures.forEach(capture -> capture.accept(windowPixels));
					return null;
				}
				if (call.getName().equals("captureWindow")) {
					this.events.add("captureWindow");
				}
				return invoke(frame, call, callArgs);
			});
		});
	}

	/**
	 * The null device seen as a backend that delivers the window captures late (Vulkan): a frame keeps its consumers when it
	 * closes, {@code flushCaptures} (noted in {@link #events}) serves them with {@code windowPixels}; abandon and close are noted.
	 */
	private RenderDevice lateCaptures(final PixelData windowPixels) {
		final List<Consumer<PixelData>> pending = new ArrayList<>();
		return (RenderDevice) Proxy.newProxyInstance(RenderDevice.class.getClassLoader(), new Class<?>[] { RenderDevice.class }, (proxy, method, args) -> {
			switch (method.getName()) {
			case "flushCaptures" -> {
				this.events.add("flushCaptures");
				pending.forEach(capture -> capture.accept(windowPixels));
				pending.clear();
				return null;
			}
			case "abandon", "close" -> this.events.add(method.getName());
			default -> {
				// the others go to the null device as they are
			}
			}
			final Object result = invoke(this.device, method, args);
			if (!method.getName().equals("beginFrame")) {
				return result;
			}
			final Frame frame = (Frame) result;
			return Proxy.newProxyInstance(Frame.class.getClassLoader(), new Class<?>[] { Frame.class }, (framed, call, callArgs) -> {
				if (call.getName().equals("captureWindow")) {
					pending.add(castConsumer(callArgs[0]));
					return null;
				}
				return invoke(frame, call, callArgs);
			});
		});
	}

	@SuppressWarnings("unchecked")
	private static Consumer<PixelData> castConsumer(final Object consumer) {
		return (Consumer<PixelData>) consumer;
	}

	private static Object invoke(final Object target, final java.lang.reflect.Method method, final Object[] args) throws Throwable {
		try {
			return method.invoke(target, args);
		} catch (final InvocationTargetException ex) {
			throw ex.getCause();
		}
	}

	private void frames(final int count) {
		for (int i = 0; i < count; i++) {
			this.device.beginFrame().close();
		}
	}

	@Test
	void theContextGivesItsDeviceToTheResourceManager() {
		assertSame(this.device, this.context.getRenderDevice());
		assertNull(this.context.getFrame(), "no frame between two frames");
		final CountingResource resource = new CountingResource("context.framed");
		resource.release();
		this.manager.updateContext();
		assertEquals(0, resource.cleanUps, "it waits for the frames of the device");
		frames(2);
		assertEquals(1, resource.cleanUps);
	}

	/** The window texture of the next frame of the device, from a frame begun by hand. */
	private GpuTexture windowOfTheNextFrame() {
		try (Frame frame = this.device.beginFrame()) {
			return frame.window().color().texture();
		}
	}

	@Test
	void eachFrameDrawnIsAFrameOfTheDeviceAndAFrameSkippedIsNone() {
		// the loop alone: no application, so nothing draws through the facade
		this.context.application = null;
		this.context.windowsSize = new Vector2f(640, 480);
		final CountingResource resource = new CountingResource("context.drawn");
		resource.release();
		assertFalse(this.context.operatingSystemDraw(false), "nothing to redraw");
		assertEquals(0, this.device.frameCount(), "a frame skipped opens no frame of the device");
		this.context.operatingSystemDraw(true);
		assertEquals(1, this.device.frameCount());
		assertNull(this.context.getFrame(), "closed after the draw");
		final GpuTexture window = windowOfTheNextFrame();
		assertEquals(640, window.desc().width(), "the device learnt the window size before the frame");
		assertEquals(480, window.desc().height());
		assertEquals(1, resource.cleanUps, "frame 2 began: what was released before frame 1 is cleaned up");
		this.context.operatingSystemDraw(true);
		assertEquals(3, this.device.frameCount());
		assertSame(window, windowOfTheNextFrame(), "the same size is not given again");
		// a window not sized yet: the device keeps the size it had
		this.context.windowsSize = Vector2f.ZERO;
		this.context.operatingSystemDraw(true);
		assertSame(window, windowOfTheNextFrame());
		this.context.windowsSize = new Vector2f(320, 200);
		this.context.operatingSystemDraw(true);
		assertEquals(320, windowOfTheNextFrame().desc().width());
		assertEquals(1, resource.cleanUps);
	}

	@Test
	void aLostContextDetachesTheDeviceAndCleansUpWhatWaited() {
		final CountingResource waiting = new CountingResource("context.waiting");
		frames(1);
		waiting.release();
		this.context.operatingSystemOpenGlContextDestroy();
		assertNull(this.context.getRenderDevice(), "the device went with its context");
		assertEquals(1, waiting.cleanUps);
		assertTrue(waiting.forgotBeforeCleanUp, "its OpenGL names forgotten first: they are gone with the context");
		assertThrows(IllegalStateException.class, () -> frames(1), "the device was abandoned: it finds nothing to clean up");
		assertEquals(1, waiting.cleanUps);
		// no device any more: the next update cleans up (the test thread has no OpenGL context)
		final CountingResource later = new CountingResource("context.later");
		later.release();
		this.manager.updateContext();
		assertEquals(1, later.cleanUps);
	}

	@Test
	void theEndOfTheApplicationCleansUpWhatWaitedThenClosesTheDevice() {
		final CountingResource waiting = new CountingResource("context.closing");
		frames(1);
		waiting.release();
		this.context.operatingSystemShutdown(true);
		assertEquals(1, waiting.cleanUps, "no frame comes any more: cleaned up with the context current");
		assertNull(this.context.getRenderDevice());
		assertThrows(IllegalStateException.class, () -> this.device.beginFrame(), "the device is closed");
	}

	@Test
	void theEndOfTheApplicationWithoutItsContextDropsTheDevice() {
		final CountingResource waiting = new CountingResource("context.lost.closing");
		frames(1);
		waiting.release();
		this.context.operatingSystemShutdown(false);
		assertEquals(1, waiting.cleanUps);
		assertTrue(waiting.forgotBeforeCleanUp, "no context: its OpenGL names are forgotten, not deleted");
		assertNull(this.context.getRenderDevice());
		assertThrows(IllegalStateException.class, () -> this.device.beginFrame(), "abandoned: no frame comes, no call was made");
		assertEquals(1, waiting.cleanUps, "nothing left for it");
	}

	@Test
	void aLostContextAbandonsTheDeviceWithoutRunningWhatItHeld() {
		final CountingResource waiting = new CountingResource("context.abandoned");
		frames(1);
		waiting.release();
		this.context.operatingSystemOpenGlContextDestroy();
		assertEquals(1, waiting.cleanUps, "forgotten and cleaned up once, by the manager");
		assertEquals(0, this.device.pendingDeletionCount(), "what the device held was dropped, not run");
		assertThrows(IllegalStateException.class, () -> this.device.beginFrame(), "abandoned, so closed");
		final NullDevice next = new NullDevice();
		this.context.setRenderDevice(next);
		final CountingResource later = new CountingResource("context.after");
		later.release();
		next.beginFrame().close();
		next.beginFrame().close();
		assertEquals(1, later.cleanUps, "the new device times the clean-ups");
		assertEquals(1, waiting.cleanUps);
	}

	@Test
	void theWindowSizeIsGivenBeforeTheFrameOfTheSameDrawBegins() {
		this.context.setRenderDevice(recording(null));
		this.context.application = null;
		this.context.windowsSize = new Vector2f(640, 480);
		this.context.operatingSystemDraw(true);
		assertEquals(List.of("setWindowSize(640x480)", "beginFrame", "close"), this.events);
		this.events.clear();
		this.context.operatingSystemDraw(true);
		assertEquals(List.of("beginFrame", "close"), this.events, "the same size is not given again");
		this.events.clear();
		this.context.windowsSize = new Vector2f(320, 200);
		this.context.operatingSystemDraw(true);
		assertEquals(List.of("setWindowSize(320x200)", "beginFrame", "close"), this.events,
				"a new size goes before the frame, never between its begin and its close");
	}

	@Test
	void aDrawThatThrowsClosesTheFrameAndLeavesNoneOpen() {
		final IllegalStateException failure = new IllegalStateException("test: onDraw fails");
		this.context.setRenderDevice(recording(null));
		this.context.application = new QuietApplication(this.events, failure);
		this.context.applicationState = ApplicationState.RUNNING;
		this.context.windowsSize = new Vector2f(64, 32);
		final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> this.context.operatingSystemDraw(true));
		assertSame(failure, thrown);
		assertEquals(List.of("setWindowSize(64x32)", "beginFrame", "onDraw", "close"), this.events,
				"the frame closed after the draw that failed");
		assertNull(this.context.getFrame(), "no frame left open on the context");
		assertEquals(1, this.device.frameCount());
		frames(1);
		assertEquals(2, this.device.frameCount(), "the device accepts a next frame");
	}

	@Test
	void aCaptureRequestIsServedThroughTheFrameOfTheDeviceTopRowFirst() {
		// 2x2 window, rows from the top: red red / blue blue
		final byte[] rgba = {
				(byte) 255, 0, 0, (byte) 255, (byte) 255, 0, 0, (byte) 255,
				0, 0, (byte) 255, (byte) 255, 0, 0, (byte) 255, (byte) 255};
		this.context.setRenderDevice(recording(new PixelData(2, 2, TextureFormat.RGBA8, rgba)));
		this.context.application = new QuietApplication(this.events, null);
		this.context.applicationState = ApplicationState.RUNNING;
		this.context.windowsSize = new Vector2f(2, 2);
		final List<BufferedImage> got = new ArrayList<>();
		FrameCapture.request(got::add);
		this.context.operatingSystemDraw(true);
		assertEquals(List.of("setWindowSize(2x2)", "beginFrame", "onDraw", "captureWindow", "close"), this.events,
				"asked through the frame, read when it closes");
		assertEquals(1, got.size());
		final BufferedImage image = got.get(0);
		assertEquals(2, image.getWidth());
		assertEquals(0xFFFF0000, image.getRGB(0, 0), "the top row of the frame is the top row of the image");
		assertEquals(0xFFFF0000, image.getRGB(1, 0));
		assertEquals(0xFF0000FF, image.getRGB(0, 1), "the bottom row stays at the bottom");
		assertEquals(0xFF0000FF, image.getRGB(1, 1));
		this.events.clear();
		this.context.operatingSystemDraw(true);
		assertEquals(1, got.size(), "served once");
		assertFalse(this.events.contains("captureWindow"), "nothing asked: nothing read");
	}
	@Test
	void theCapturesADeviceDeliversLateAreFlushedBeforeOnDestroy() {
		final byte[] rgba = { 1, 2, 3, (byte) 255 };
		this.context.setRenderDevice(lateCaptures(new PixelData(1, 1, TextureFormat.RGBA8, rgba)));
		this.context.application = new QuietApplication(this.events, null);
		this.context.applicationState = ApplicationState.RUNNING;
		this.context.windowsSize = new Vector2f(1, 1);
		final List<BufferedImage> got = new ArrayList<>();
		FrameCapture.request(image -> {
			this.events.add("captured");
			got.add(image);
		});
		this.context.operatingSystemDraw(true);
		assertTrue(got.isEmpty(), "not delivered when the frame closes: the device delivers late");
		this.context.operatingSystemShutdown(true);
		assertEquals(List.of("onDraw", "flushCaptures", "captured", "onDestroy", "close"), this.events,
				"the pending capture is delivered before onDestroy, the device closed after");
		assertEquals(0xFF010203, got.get(0).getRGB(0, 0));
	}

	@Test
	void aDeviceALostContextAbandonedIsClosedLaterOnTheRenderThread() {
		this.context.setRenderDevice(lateCaptures(null));
		this.context.operatingSystemOpenGlContextDestroy();
		assertEquals(List.of("abandon"), this.events);
		// the next device of the window (render thread): the abandoned one gets its close first
		this.context.setRenderDevice(new NullDevice());
		assertEquals(List.of("abandon", "close"), this.events, "closed on the render thread, once");
		this.events.clear();
		this.context.setRenderDevice(lateCaptures(null));
		this.context.operatingSystemOpenGlContextDestroy();
		this.context.operatingSystemShutdown(true);
		assertEquals(List.of("abandon", "close"), this.events, "or at the end of the application, on the render thread");
	}
}
