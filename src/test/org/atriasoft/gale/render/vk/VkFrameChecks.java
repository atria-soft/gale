package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.WindowTarget;

/**
 * The checks of lot R6.3 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9): the frames of a {@link VkRenderDevice} on
 * lavapipe. Five frames on the timeline; destroyLater and deferDestruction run when frame n + 2 begins; the frame ring grows
 * (the old buffer destroyed two frames later, a stale slice throws); the window cleared by a pass and captured, to the byte;
 * uploads inside a frame (staging ring, a buffer of its own past its region, a texture made in the frame) read back; captures
 * delivered in order by the next beginFrame, by flushCaptures and by close; abandon from another thread, then the close of the
 * render thread: nothing left. Each on a device of its own, so that the counters start at 0.
 */
final class VkFrameChecks {
	private static final long MIB = 1L << 20;
	private static final int WIDTH = 64;
	private static final int HEIGHT = 48;
	/** Colours whose bytes are exact (k / 255). */
	private static final Color BLUE_GREY = new Color(51f / 255f, 102f / 255f, 204f / 255f, 1f);
	private static final Color ORANGE = new Color(1f, 153f / 255f, 0f, 1f);

	private VkFrameChecks() {
	}

	/** A check on a device of its own, closed after it. */
	@FunctionalInterface
	private interface OnDevice {
		void run(final VkRenderDevice render) throws Exception;
	}

	private static void onDevice(final VulkanInstance instance, final GpuInfo gpu, final OnDevice check) throws Exception {
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkFrameChecks.makeDevice(instance, gpu);
		try {
			check.run(render);
		} finally {
			render.close();
		}
		VkFrameChecks.requireGone(render, instance, devicesBefore);
	}

	private static VkRenderDevice makeDevice(final VulkanInstance instance, final GpuInfo gpu) {
		final VulkanDevice device = new VulkanDevice(instance, gpu, false);
		try {
			final VkRenderDevice render = new VkRenderDevice(device, false);
			render.setWindowSize(VkFrameChecks.WIDTH, VkFrameChecks.HEIGHT);
			return render;
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
	}

	private static void requireGone(final VkRenderDevice render, final VulkanInstance instance, final int devicesBefore) {
		VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects left");
		VkDeviceSmoke.require(render.memory().memoryObjects() == 0, render.memory().memoryObjects() + " VkDeviceMemory left");
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore, "open devices: " + instance.openDevices());
	}

	/**
	 * Run the checks.
	 * @param instance the instance
	 * @param gpu the device chosen
	 */
	static void run(final VulkanInstance instance, final GpuInfo gpu) {
		final VkDebugMessenger messenger = instance.messenger();
		final int from = messenger == null ? 0 : VkDeviceSmoke.problemCount(messenger);
		VkDeviceSmoke.check("R6.3 five frames: the timeline reaches each index, frame n waits for n - 2, nothing made for an empty frame",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::fiveFrames));
		VkDeviceSmoke.check("R6.3 destroyLater and deferDestruction in frame n: kept while frame n + 1 begins, run when frame n + 2 begins",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::destroyedAtNPlusTwo));
		VkDeviceSmoke.check("R6.3 the frame ring grows (4 MiB, then 8 MiB), the old buffer destroyed two frames later, a stale slice throws",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::ringGrows));
		VkDeviceSmoke.check("R6.3 the window (MSAA 4) cleared by a pass, resolved and captured: every byte, RGBA8, delivered by the next beginFrame",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::windowCaptured));
		VkDeviceSmoke.check("R6.3 captures in order: two in a frame, two frames in flight, flushCaptures, the close; two passes in a row on the window",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::captureOrder));
		VkDeviceSmoke.check("R6.3 uploads inside a frame (staging ring, a buffer of its own past 8 MiB, a texture made in the frame) read back to the byte",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::uploadsInFrame));
		VkDeviceSmoke.check("R6.3 a target made in the frame, cleared by a pass and read back in the same frame; a ticket never awaited is read at n + 2",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::targetInFrame));
		VkDeviceSmoke.check("R6.3 a window without a size: captureWindow and window() refused, the frame is submitted all the same",
				() -> VkFrameChecks.noWindowSize(instance, gpu));
		VkDeviceSmoke.check("R6.3 a frame whose end fails before its uploads are taken: the copies in its staging slice are dropped, the next frames upload right",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::failedEndFrame));
		VkDeviceSmoke.check("R6.3 a capture consumer that begins a frame is refused (the next index is not taken while it runs), the frames go on",
				() -> VkFrameChecks.onDevice(instance, gpu, VkFrameChecks::consumerBeginsFrame));
		VkDeviceSmoke.check("R6.3 abandon() from another thread with a frame in flight, then close() on the render thread: captures dropped, nothing left",
				() -> VkFrameChecks.abandonElsewhere(instance, gpu));
		VkDeviceSmoke.check("R6.3 abandon() from another thread while a pass is open: every call refused, the pass and the frame close without a crash, nothing left",
				() -> VkFrameChecks.closedDuringFrame(instance, gpu, true));
		VkDeviceSmoke.check("R6.3 close() on the render thread mid-frame: the teardown waits for the end of the frame, every call refused, nothing left",
				() -> VkFrameChecks.closedDuringFrame(instance, gpu, false));
		if (messenger != null) {
			VkDeviceSmoke.check("R6.3 0 validation message (synchronization included) from the frames", () -> {
				final List<String> found = VkDeviceSmoke.unexpected(messenger, from);
				VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
			});
		}
	}

	private static void fiveFrames(final VkRenderDevice render) {
		for (long index = 1; index <= 5; index++) {
			final Frame frame = render.beginFrame();
			VkDeviceSmoke.require(frame.index() == index, "frame " + frame.index() + ", " + index + " expected");
			// beginFrame(n) waited for n - 2
			VkDeviceSmoke.require(render.timelineValue() >= index - 2, "frame " + index + " began with the timeline at " + render.timelineValue());
			frame.close();
			VkDeviceSmoke.require(render.framesSubmitted() == index, render.framesSubmitted() + " frames submitted after frame " + index);
		}
		render.waitFrame(5);
		VkDeviceSmoke.require(render.timelineValue() == 5, "the timeline is at " + render.timelineValue() + " after five frames");
		VkDeviceSmoke.require(render.liveObjectCount() == 0 && render.frameRing() == null && render.stagingRing() == null,
				"an empty frame made objects: " + render.liveObjectCount() + " alive");
		try {
			render.setWindowSize(0, 10);
			throw new IllegalArgumentException("a window of width 0 was accepted");
		} catch (final IllegalArgumentException expected) {
			// refused
		}
		final Frame open = render.beginFrame();
		try {
			render.beginFrame();
			throw new IllegalArgumentException("a second frame began while one is open");
		} catch (final IllegalStateException expected) {
			// refused
		}
		try {
			render.setWindowSize(32, 32);
			throw new IllegalArgumentException("setWindowSize inside a frame was accepted");
		} catch (final IllegalStateException expected) {
			// refused
		}
		open.close();
		open.close();
		VkDeviceSmoke.require(render.framesSubmitted() == 6, "the second close submitted again");
		System.out.println("  6 frames, timeline at " + render.timelineValue() + " before the close");
	}

	private static void destroyedAtNPlusTwo(final VkRenderDevice render) {
		final GpuBuffer buffer = render.createBuffer(new BufferDesc("destroyed in frame", 256, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new byte[256]));
		final int[] deleted = { 0 };
		final Frame frame = render.beginFrame();
		final long n = frame.index();
		render.destroyLater(buffer);
		VkDeviceSmoke.require(render.deferDestruction(() -> deleted[0]++), "deferDestruction refused");
		frame.close();
		final int live = render.liveObjectCount();
		VkDeviceSmoke.require(render.pendingDestroyCount() == 1 && live == 1, "pending " + render.pendingDestroyCount() + ", live " + live);
		render.beginFrame().close();
		VkDeviceSmoke.require(render.pendingDestroyCount() == 1 && render.liveObjectCount() == 1 && deleted[0] == 0,
				"destroyed when frame " + (n + 1) + " began: the GPU may still run frame " + n);
		final Frame third = render.beginFrame();
		VkDeviceSmoke.require(third.index() == n + 2, "frame " + third.index());
		VkDeviceSmoke.require(render.pendingDestroyCount() == 0 && render.liveObjectCount() == 0 && deleted[0] == 1,
				"not destroyed when frame " + (n + 2) + " began: pending " + render.pendingDestroyCount() + ", deletions " + deleted[0]);
		third.close();
		// the window is the device's own
		final Frame fourth = render.beginFrame();
		try {
			render.destroyLater(fourth.window().color().texture());
			throw new IllegalStateException("destroyLater of the window was accepted");
		} catch (final IllegalArgumentException expected) {
			// refused
		} finally {
			fourth.close();
		}
	}

	private static void ringGrows(final VkRenderDevice render) {
		final Frame first = render.beginFrame();
		final TransientSlice small = first.transientVertices(1024);
		small.memory().fill((byte) 7);
		final VkRing ring = render.frameRing();
		VkDeviceSmoke.require(ring != null && ring.generation() == 1 && ring.regionBytes() == 4 * VkFrameChecks.MIB, "frame ring " + ring);
		final TransientSlice three = first.transientUniforms(3 * VkFrameChecks.MIB);
		VkDeviceSmoke.require(three.buffer() == small.buffer() && ring.generation() == 1, "3 MiB more did not fit in the first region");
		final int pending = render.pendingDestroyCount();
		final TransientSlice more = first.transientIndices(2 * VkFrameChecks.MIB);
		more.memory().fill((byte) 9);
		VkDeviceSmoke.require(ring.generation() == 2 && ring.regionBytes() == 8 * VkFrameChecks.MIB, "the ring did not grow: generation " + ring.generation()
				+ ", region " + ring.regionBytes());
		VkDeviceSmoke.require(more.buffer() != small.buffer() && more.offset() == 8 * VkFrameChecks.MIB, "the slice after the growth is at " + more.offset()
				+ " of " + more.buffer());
		VkDeviceSmoke.require(render.pendingDestroyCount() == pending + 1, "the old buffer does not wait for its destruction");
		VkDeviceSmoke.require(small.memory().get(ValueLayout.JAVA_BYTE, 0) == 7 && !small.buffer().isDestroyed(),
				"the slice of the old buffer is not usable any more in the frame");
		first.close();
		render.beginFrame().close();
		VkDeviceSmoke.require(render.pendingDestroyCount() == pending + 1, "the old buffer was destroyed one frame later");
		final Frame third = render.beginFrame();
		VkDeviceSmoke.require(render.pendingDestroyCount() == pending && small.buffer().isDestroyed(), "the old buffer was not destroyed two frames later");
		try {
			small.memory().get(ValueLayout.JAVA_BYTE, 0);
			throw new IllegalArgumentException("a slice of the destroyed buffer was still readable");
		} catch (final IllegalStateException expected) {
			// its arena is closed
		}
		final TransientSlice next = third.transientVertices(6 * VkFrameChecks.MIB);
		VkDeviceSmoke.require(ring.generation() == 2 && next.offset() == 8 * VkFrameChecks.MIB, "the grown region does not hold 6 MiB: " + next.offset());
		third.close();
		System.out.println("  frame ring: 2 buffers, region " + (ring.regionBytes() >> 20) + " MiB");
	}

	/** A pass that clears the window, its depth too. */
	private static void clearWindow(final Frame frame, final Color color) {
		final WindowTarget window = frame.window();
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
				StoreOp.STORE, color, null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null))) {
			// nothing drawn before R6.5
		}
	}

	private static byte[] filled(final Color color, final int pixels) {
		final byte[] bytes = new byte[pixels * 4];
		for (int i = 0; i < pixels; i++) {
			bytes[i * 4] = (byte) Math.round(color.r() * 255f);
			bytes[i * 4 + 1] = (byte) Math.round(color.g() * 255f);
			bytes[i * 4 + 2] = (byte) Math.round(color.b() * 255f);
			bytes[i * 4 + 3] = (byte) Math.round(color.a() * 255f);
		}
		return bytes;
	}

	private static void requireWindow(final String what, final PixelData pixels, final Color color) {
		VkDeviceSmoke.require(pixels != null, what + ": not delivered");
		VkDeviceSmoke.require(pixels.width() == VkFrameChecks.WIDTH && pixels.height() == VkFrameChecks.HEIGHT && pixels.format() == TextureFormat.RGBA8,
				what + ": " + pixels.width() + "x" + pixels.height() + " " + pixels.format());
		final byte[] expected = VkFrameChecks.filled(color, VkFrameChecks.WIDTH * VkFrameChecks.HEIGHT);
		if (!Arrays.equals(expected, pixels.data())) {
			final int at = Arrays.mismatch(expected, pixels.data());
			throw new IllegalStateException(what + ": byte " + at + " is " + (pixels.data()[at] & 0xFF) + ", " + (expected[at] & 0xFF) + " expected");
		}
	}

	private static void windowCaptured(final VkRenderDevice render) {
		final AtomicReference<PixelData> captured = new AtomicReference<>();
		final Frame frame = render.beginFrame();
		final WindowTarget window = frame.window();
		VkDeviceSmoke.require(window.samples() == render.capabilities().closestSupportedSamples(4) && window.width() == VkFrameChecks.WIDTH
				&& window.height() == VkFrameChecks.HEIGHT, "window " + window.width() + "x" + window.height() + ", " + window.samples() + " samples");
		VkDeviceSmoke.require(window.color().texture().isWindow() && window.depth().texture().isWindow(), "the images of the window are not marked");
		VkFrameChecks.clearWindow(frame, VkFrameChecks.BLUE_GREY);
		frame.captureWindow(captured::set);
		frame.close();
		VkDeviceSmoke.require(captured.get() == null, "delivered when the frame closed: the GPU had not run it (it is late by contract)");
		final Frame next = render.beginFrame();
		VkFrameChecks.requireWindow("the capture", captured.get(), VkFrameChecks.BLUE_GREY);
		next.close();
		System.out.println("  window " + window.width() + "x" + window.height() + " x" + window.samples() + " " + VkRenderDevice.WINDOW_FORMAT
				+ ", capture RGBA8 to the byte");
		// a new size: new images, the old ones destroyed two frames later
		final int pending = render.pendingDestroyCount();
		render.setWindowSize(VkFrameChecks.WIDTH / 2, VkFrameChecks.HEIGHT / 2);
		VkDeviceSmoke.require(render.pendingDestroyCount() == pending + 3, "the colour, depth and capture images do not wait for their destruction");
		final Frame resized = render.beginFrame();
		VkDeviceSmoke.require(resized.window().width() == VkFrameChecks.WIDTH / 2, "the window was not made again");
		resized.close();
		render.setWindowSize(VkFrameChecks.WIDTH, VkFrameChecks.HEIGHT);
	}

	private static void captureOrder(final VkRenderDevice render) {
		final List<String> order = new ArrayList<>();
		final AtomicReference<PixelData> last = new AtomicReference<>();
		final Frame first = render.beginFrame();
		// two passes in a row on the window: the second loads what the first cleared
		VkFrameChecks.clearWindow(first, VkFrameChecks.ORANGE);
		try (RenderPassEncoder pass = first.encoder().beginPass(new RenderPassDesc("load", List.of(new ColorAttachment(first.window().color(), LoadOp.LOAD,
				StoreOp.STORE, null, null)), null, null))) {
			// nothing drawn
		}
		first.captureWindow(pixels -> {
			order.add("first a");
			VkFrameChecks.requireWindow("frame 1, first consumer", pixels, VkFrameChecks.ORANGE);
		});
		first.captureWindow(pixels -> order.add("first b"));
		first.close();
		final Frame second = render.beginFrame();
		VkDeviceSmoke.require(order.equals(List.of("first a", "first b")), "the captures of the frame before were not delivered by beginFrame: " + order);
		VkFrameChecks.clearWindow(second, VkFrameChecks.BLUE_GREY);
		second.captureWindow(pixels -> order.add("second"));
		second.close();
		VkDeviceSmoke.require(render.capturesWaiting(), "the capture of the second frame is not waiting");
		render.flushCaptures();
		VkDeviceSmoke.require(order.equals(List.of("first a", "first b", "second")) && !render.capturesWaiting(), "flushCaptures: " + order);
		final Frame third = render.beginFrame();
		third.captureWindow(last::set);
		third.close();
		final Frame fourth = render.beginFrame();
		fourth.window();
		fourth.captureWindow(pixels -> order.add("fourth"));
		fourth.close();
		// the third was delivered by the fourth beginFrame, the fourth by the close of the device
		VkDeviceSmoke.require(last.get() != null, "the third capture was not delivered");
		VkFrameChecks.requireWindow("frame 3 (nothing drawn: the window kept frame 2)", last.get(), VkFrameChecks.BLUE_GREY);
		render.close();
		VkDeviceSmoke.require(order.equals(List.of("first a", "first b", "second", "fourth")), "the close did not deliver the last capture: " + order);
	}

	private static byte[] pattern(final int size, final long seed) {
		final byte[] bytes = new byte[size];
		new Random(seed).nextBytes(bytes);
		return bytes;
	}

	/** The rows of an upload (the bottom one first, as GL) read back top-down: the rows of the rectangle, from its top. */
	private static byte[] expectedReadback(final byte[] uploaded, final int width, final PixelRect rect, final int bytesPerPixel) {
		final int row = rect.width() * bytesPerPixel;
		final byte[] out = new byte[row * rect.height()];
		for (int r = 0; r < rect.height(); r++) {
			final int y = rect.y() + rect.height() - 1 - r;
			System.arraycopy(uploaded, (y * width + rect.x()) * bytesPerPixel, out, r * row, row);
		}
		return out;
	}

	private static void requireSame(final String what, final byte[] expected, final PixelData read) {
		if (!Arrays.equals(expected, read.data())) {
			final int at = Arrays.mismatch(expected, read.data());
			throw new IllegalStateException(what + ": byte " + at + " of " + expected.length + " differs (" + read.data().length + " read)");
		}
	}

	private static void uploadsInFrame(final VkRenderDevice render) {
		final EnumSet<TextureUsage> copied = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC);
		final GpuTexture before = render.createTexture(new TextureDesc("made before", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 8, 1, 1, 1, copied));
		final byte[] small = VkFrameChecks.pattern(16 * 8 * 4, 1);
		final byte[] big = VkFrameChecks.pattern(1024 * 1024 * 4, 2);
		final byte[] fresh = VkFrameChecks.pattern(13 * 7 * 4, 3);
		final Frame frame = render.beginFrame();
		render.upload(before, new TextureRegion(0, 0, 16, 8, 0, 0), MemorySegment.ofArray(small));
		final GpuTexture inFrame = render.createTexture(new TextureDesc("made in the frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 13, 7, 1, 1, 1, copied));
		render.upload(inFrame, new TextureRegion(0, 0, 13, 7, 0, 0), MemorySegment.ofArray(fresh));
		// 4 MiB, then 4 MiB more: the second is past the 8 MiB of the region with the others
		final GpuTexture bigOne = render.createTexture(new TextureDesc("4 MiB", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 1024, 1024, 1, 1, 1, copied));
		final GpuTexture bigTwo = render.createTexture(new TextureDesc("4 MiB more", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 1024, 1024, 1, 1, 1, copied));
		try (Arena data = Arena.ofConfined()) {
			final MemorySegment segment = data.allocateFrom(ValueLayout.JAVA_BYTE, big);
			render.upload(bigOne, new TextureRegion(0, 0, 1024, 1024, 0, 0), segment);
			render.upload(bigTwo, new TextureRegion(0, 0, 1024, 1024, 0, 0), segment);
		}
		final PixelRect part = new PixelRect(2, 1, 3, 5);
		final ReadbackTicket whole = frame.encoder().readback(TextureView.of(before), new PixelRect(0, 0, 16, 8));
		final ReadbackTicket corner = frame.encoder().readback(TextureView.of(before), part);
		final ReadbackTicket made = frame.encoder().readback(TextureView.of(inFrame), new PixelRect(0, 0, 13, 7));
		final ReadbackTicket second = frame.encoder().readback(TextureView.of(bigTwo), new PixelRect(1000, 1000, 24, 24));
		VkDeviceSmoke.require(!whole.isReady(), "a readback is ready before its frame closed");
		try {
			whole.await();
			throw new IllegalArgumentException("a readback was awaited in its own frame");
		} catch (final IllegalStateException expected) {
			// ready once the frame closed
		}
		VkDeviceSmoke.require(render.stagingRing() != null && render.stagingRing().generation() == 1, "no staging ring");
		frame.close();
		VkDeviceSmoke.require(render.stagingInFlight() == 1, render.stagingInFlight() + " staging buffers of their own in flight, 1 expected (the second 4 MiB)");
		VkFrameChecks.requireSame("the texture made before the frame", VkFrameChecks.expectedReadback(small, 16, new PixelRect(0, 0, 16, 8), 4), whole.await());
		VkFrameChecks.requireSame("a rectangle of it", VkFrameChecks.expectedReadback(small, 16, part, 4), corner.await());
		VkFrameChecks.requireSame("the texture made in the frame", VkFrameChecks.expectedReadback(fresh, 13, new PixelRect(0, 0, 13, 7), 4), made.await());
		VkFrameChecks.requireSame("the upload past the ring", VkFrameChecks.expectedReadback(big, 1024, new PixelRect(1000, 1000, 24, 24), 4), second.await());
		VkDeviceSmoke.require(whole.isReady(), "a readback read is not ready");
		render.beginFrame().close();
		VkDeviceSmoke.require(render.stagingInFlight() == 1, "the staging was given back one frame later");
		render.beginFrame().close();
		VkDeviceSmoke.require(render.stagingInFlight() == 0, "the staging was not given back two frames later");
		VkDeviceSmoke.require(render.uploadSubmissions() == 0, render.uploadSubmissions() + " submissions outside the frames");
		System.out.println("  staging ring " + (render.stagingRing().regionBytes() >> 20) + " MiB a frame; 4 readbacks to the byte");
	}

	private static void targetInFrame(final VkRenderDevice render) {
		final Frame frame = render.beginFrame();
		final GpuTexture target = render.createTexture(new TextureDesc("target in frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC)));
		final GpuTexture multisample = render.createTexture(new TextureDesc("multisample in frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 4,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final GpuTexture resolved = render.createTexture(new TextureDesc("resolved in frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC, TextureUsage.SAMPLED)));
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("target", List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR,
				StoreOp.STORE, VkFrameChecks.ORANGE, null)), null, null))) {
			// nothing drawn
		}
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("resolve", List.of(new ColorAttachment(TextureView.of(multisample),
				LoadOp.CLEAR, StoreOp.DONT_CARE, VkFrameChecks.BLUE_GREY, TextureView.of(resolved))), null, null))) {
			// nothing drawn
		}
		final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 8, 8));
		final ReadbackTicket resolveTicket = frame.encoder().readback(TextureView.of(resolved), new PixelRect(0, 0, 8, 8));
		final ReadbackTicket forgotten = frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 2, 2));
		frame.close();
		VkFrameChecks.requireSame("the target cleared in the frame it was made", VkFrameChecks.filled(VkFrameChecks.ORANGE, 64), ticket.await());
		VkFrameChecks.requireSame("the multisample target resolved", VkFrameChecks.filled(VkFrameChecks.BLUE_GREY, 64), resolveTicket.await());
		VkDeviceSmoke.require(render.ticketCount() == 1, render.ticketCount() + " readbacks waiting, 1 expected (the forgotten one)");
		render.beginFrame().close();
		final Frame third = render.beginFrame();
		VkDeviceSmoke.require(render.ticketCount() == 0, "the forgotten readback was not read when frame n + 2 began");
		VkFrameChecks.requireSame("the forgotten readback", VkFrameChecks.filled(VkFrameChecks.ORANGE, 4), forgotten.await());
		third.close();
		render.destroyLater(target);
		render.destroyLater(multisample);
		render.destroyLater(resolved);
	}

	private static void noWindowSize(final VulkanInstance instance, final GpuInfo gpu) {
		final int devicesBefore = instance.openDevices().size();
		final VulkanDevice device = new VulkanDevice(instance, gpu, false);
		final VkRenderDevice render;
		try {
			render = new VkRenderDevice(device, false);
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
		try {
			final GpuTexture texture = render.createTexture(new TextureDesc("read without a window", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 2, 2, 1, 1, 1,
					EnumSet.of(TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC)));
			final byte[] pixels = VkFrameChecks.pattern(16, 5);
			render.upload(texture, new TextureRegion(0, 0, 2, 2, 0, 0), MemorySegment.ofArray(pixels));
			final Frame frame = render.beginFrame();
			final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(texture), new PixelRect(0, 0, 2, 2));
			for (final Runnable refused : List.<Runnable> of(() -> frame.captureWindow(captured -> {
				throw new IllegalStateException("a capture of a window without a size was delivered");
			}), frame::window)) {
				try {
					refused.run();
					throw new IllegalArgumentException("a window without a size was accepted");
				} catch (final IllegalStateException expected) {
					// setWindowSize first
				}
			}
			frame.close();
			VkDeviceSmoke.require(render.framesSubmitted() == 1, "the frame was not submitted");
			VkFrameChecks.requireSame("the readback of the frame", VkFrameChecks.expectedReadback(pixels, 2, new PixelRect(0, 0, 2, 2), 4), ticket.await());
			render.beginFrame().close();
		} finally {
			render.close();
		}
		VkFrameChecks.requireGone(render, instance, devicesBefore);
	}

	private static void abandonElsewhere(final VulkanInstance instance, final GpuInfo gpu) throws InterruptedException {
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkFrameChecks.makeDevice(instance, gpu);
		final List<String> delivered = new ArrayList<>();
		final GpuTexture texture = render.createTexture(new TextureDesc("abandoned", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 4, 4, 1, 1, 1,
				EnumSet.of(TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC)));
		final Frame frame = render.beginFrame();
		VkFrameChecks.clearWindow(frame, VkFrameChecks.ORANGE);
		frame.captureWindow(pixels -> delivered.add("capture"));
		render.upload(texture, new TextureRegion(0, 0, 4, 4, 0, 0), MemorySegment.ofArray(new byte[64]));
		final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(texture), new PixelRect(0, 0, 4, 4));
		frame.transientUniforms(256);
		frame.close();
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final Thread other = new Thread(() -> {
			try {
				render.abandon();
				render.close();
			} catch (final Throwable t) {
				failure.set(t);
			}
		}, "another thread");
		other.start();
		other.join();
		if (failure.get() != null) {
			throw new IllegalStateException("on another thread: " + failure.get(), failure.get());
		}
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore + 1, "the other thread destroyed the device");
		// what GaleContext does on the render thread after an abandon
		render.close();
		VkDeviceSmoke.require(delivered.isEmpty(), "an abandoned device delivered a capture");
		try {
			ticket.await();
			throw new IllegalArgumentException("the readback of an abandoned device was read");
		} catch (final IllegalStateException expected) {
			// dropped
		}
		VkFrameChecks.requireGone(render, instance, devicesBefore);
	}

	/** A call that the closed device must refuse with an IllegalStateException. */
	private static void requireRefused(final String what, final Runnable call) {
		try {
			call.run();
		} catch (final IllegalStateException expected) {
			return;
		}
		throw new IllegalArgumentException(what + " was accepted by a closed device");
	}

	/**
	 * The device closed (close on the render thread) or abandoned (another thread) while a frame is open with a pass, a debug
	 * group, a capture and a ring: the Vulkan objects must not be destroyed under the frame. Every later call is refused, the pass
	 * and the frame close, and the frame's close does the teardown; the frame is not submitted, its capture dropped.
	 */
	private static void closedDuringFrame(final VulkanInstance instance, final GpuInfo gpu, final boolean elsewhere) throws InterruptedException {
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkFrameChecks.makeDevice(instance, gpu);
		final List<String> delivered = new ArrayList<>();
		final GpuTexture texture = render.createTexture(new TextureDesc("closed in a frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 4, 4, 1, 1, 1,
				EnumSet.of(TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC)));
		final Frame frame = render.beginFrame();
		final WindowTarget window = frame.window();
		frame.captureWindow(pixels -> delivered.add("capture"));
		frame.transientUniforms(256);
		final CommandEncoder encoder = frame.encoder();
		encoder.pushDebugGroup("closed in a frame");
		final RenderPassEncoder pass = encoder.beginPass(new RenderPassDesc("open", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
				StoreOp.STORE, VkFrameChecks.ORANGE, null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null));
		if (elsewhere) {
			final AtomicReference<Throwable> failure = new AtomicReference<>();
			final Thread other = new Thread(() -> {
				try {
					render.abandon();
				} catch (final Throwable t) {
					failure.set(t);
				}
			}, "another thread");
			other.start();
			other.join();
			if (failure.get() != null) {
				throw new IllegalStateException("on another thread: " + failure.get(), failure.get());
			}
		} else {
			render.close();
		}
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore + 1, "the device was destroyed under an open frame");
		VkFrameChecks.requireRefused("upload", () -> render.upload(texture, new TextureRegion(0, 0, 4, 4, 0, 0), MemorySegment.ofArray(new byte[64])));
		VkFrameChecks.requireRefused("createBuffer", () -> render.createBuffer(new BufferDesc("late", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC), null));
		VkFrameChecks.requireRefused("setPipeline", () -> pass.setPipeline(null));
		VkFrameChecks.requireRefused("transientUniforms", () -> frame.transientUniforms(256));
		VkFrameChecks.requireRefused("captureWindow", () -> frame.captureWindow(pixels -> delivered.add("late capture")));
		VkFrameChecks.requireRefused("window", frame::window);
		VkFrameChecks.requireRefused("encoder", frame::encoder);
		VkFrameChecks.requireRefused("beginPass", () -> encoder.beginPass(new RenderPassDesc("late", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR,
				StoreOp.STORE, VkFrameChecks.ORANGE, null)), null, null)));
		VkFrameChecks.requireRefused("readback", () -> encoder.readback(TextureView.of(texture), new PixelRect(0, 0, 4, 4)));
		VkFrameChecks.requireRefused("beginFrame", render::beginFrame);
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore + 1, "a refused call destroyed the device under the open frame");
		// the close paths do not throw and record nothing
		pass.close();
		encoder.popDebugGroup();
		frame.close();
		VkDeviceSmoke.require(delivered.isEmpty(), "the capture of a frame that was never submitted was delivered: " + delivered);
		VkDeviceSmoke.require(render.framesSubmitted() == 0, "a frame of a closed device was submitted");
		render.close();
		VkFrameChecks.requireGone(render, instance, devicesBefore);
	}

	private static void failedEndFrame(final VkRenderDevice render) {
		final EnumSet<TextureUsage> copied = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC);
		final GpuTexture texture = render.createTexture(new TextureDesc("after a failed frame", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 8, 1, 1, 1, copied));
		// the new texture leaves UNDEFINED with the first frame
		render.beginFrame().close();
		final byte[] lost = VkFrameChecks.pattern(16 * 8 * 4, 7);
		final Frame failing = render.beginFrame();
		render.upload(texture, new TextureRegion(0, 0, 16, 8, 0, 0), MemorySegment.ofArray(lost));
		VkDeviceSmoke.require(render.pendingUploadCount() == 1, render.pendingUploadCount() + " uploads waiting, 1 expected");
		render.failNextEndFrame(new IllegalStateException("forced failure of the end of the frame"));
		try {
			failing.close();
			throw new IllegalArgumentException("the forced failure of the end of the frame was swallowed");
		} catch (final IllegalStateException expected) {
			VkDeviceSmoke.require("forced failure of the end of the frame".equals(expected.getMessage()), "another failure: " + expected);
		}
		VkDeviceSmoke.require(render.pendingUploadCount() == 0, render.pendingUploadCount()
				+ " uploads still wait after the failure: their slice of the staging ring would be reused by frame n + 2");
		VkDeviceSmoke.require(render.framesSubmitted() == 1, "the failed frame was submitted");
		// the next frames: an upload of known bytes, read back, then two empty frames (the region of the failed frame is reused)
		final byte[] kept = VkFrameChecks.pattern(16 * 8 * 4, 8);
		final Frame next = render.beginFrame();
		render.upload(texture, new TextureRegion(0, 0, 16, 8, 0, 0), MemorySegment.ofArray(kept));
		final ReadbackTicket ticket = next.encoder().readback(TextureView.of(texture), new PixelRect(0, 0, 16, 8));
		next.close();
		VkFrameChecks.requireSame("the upload after the failed frame", VkFrameChecks.expectedReadback(kept, 16, new PixelRect(0, 0, 16, 8), 4), ticket.await());
		render.beginFrame().close();
		render.beginFrame().close();
		VkDeviceSmoke.require(render.pendingUploadCount() == 0, "uploads wait after empty frames");
		render.destroyLater(texture);
	}

	private static void consumerBeginsFrame(final VkRenderDevice render) {
		final Frame first = render.beginFrame();
		VkFrameChecks.clearWindow(first, VkFrameChecks.ORANGE);
		final List<String> seen = new ArrayList<>();
		first.captureWindow(pixels -> {
			try {
				render.beginFrame();
				seen.add("accepted");
			} catch (final IllegalStateException expected) {
				seen.add("refused");
			}
		});
		first.close();
		// the consumer runs when the next frame begins: its own beginFrame is refused, the outer one gives frame 2
		final Frame second = render.beginFrame();
		VkDeviceSmoke.require(seen.equals(List.of("refused")), "the consumer's beginFrame: " + seen);
		VkDeviceSmoke.require(second.index() == 2, "frame " + second.index() + " after the consumer, 2 expected");
		second.close();
		render.beginFrame().close();
	}
}
