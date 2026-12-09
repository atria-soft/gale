package org.atriasoft.gale.render.vk;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Filter;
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
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.TransferScenarios;
import org.atriasoft.gale.render.vk.ffi.VkBufferCopy;

/**
 * The checks of lot R6.6 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9): the copies, blits and mip chains of a
 * {@link VkRenderDevice} on lavapipe. The scenarios of {@link TransferScenarios} (the same code runs on GL in
 * {@code GlDeviceSmoke}): the mips of a checkerboard read back level by level, of an array and of an odd size, texture copies in the
 * three resting layouts, nearest and linear blits, all compared to numbers computed in Java; then what only Vulkan can show: buffers
 * copied byte for byte, in a chain, and read by draws of the same frame and of the next; depth copies and blits (a clean
 * synchronization validation is all there is to see: a depth cannot be read back); and the names of objects and of debug groups in a
 * validation message the check provokes (two raw copies into a named buffer without a barrier, inside two groups of a frame), which
 * ends the run since it adds messages the others must not see. Each on a device of its own.
 */
final class VkTransferChecks {
	private static final int SIZE = 64;

	private VkTransferChecks() {
	}

	@FunctionalInterface
	private interface OnDevice {
		void run(final VkRenderDevice render) throws Exception;
	}

	private static void onDevice(final VulkanInstance instance, final GpuInfo gpu, final boolean critical, final OnDevice check) throws Exception {
		final int devicesBefore = instance.openDevices().size();
		final VulkanDevice device = new VulkanDevice(instance, gpu, false, null, critical);
		final VkRenderDevice render;
		try {
			render = new VkRenderDevice(device, false, null);
			render.setWindowSize(VkTransferChecks.SIZE, VkTransferChecks.SIZE);
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
		try {
			check.run(render);
		} finally {
			render.close();
		}
		VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects left");
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore, "open devices: " + instance.openDevices());
	}

	/**
	 * Run the checks.
	 * @param instance the instance
	 * @param gpu the device chosen
	 */
	static void run(final VulkanInstance instance, final GpuInfo gpu) {
		Gale.init();
		final VkDebugMessenger messenger = instance.messenger();
		final boolean critical = messenger == null;
		final int from = messenger == null ? 0 : VkDeviceSmoke.problemCount(messenger);
		final Consumer<String> out = System.out::println;
		VkDeviceSmoke.check("R6.6 the capabilities for blits and mips are printed", () -> VkTransferChecks.onDevice(instance, gpu, critical, render -> {
			final DeviceCapabilities caps = render.capabilities();
			System.out.println("  blit sources " + caps.blitSourceFormats() + "\n  blit targets " + caps.blitTargetFormats() + "\n  linear " + caps.linearFilterFormats());
			VkDeviceSmoke.require(caps.supportsMipmaps(TextureFormat.RGBA8) && caps.supportsBlit(TextureFormat.RGBA8, TextureFormat.RGBA8, Filter.LINEAR),
					"RGBA8 must blit and filter");
		}));
		VkDeviceSmoke.check("R6.6 the mips of a 64x64 checkerboard read back level by level against the box filter (the GL check runs the same)",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> TransferScenarios.mips(render, out)));
		VkDeviceSmoke.check("R6.6 the mips of an array, layer by layer, and of a chain of odd sizes",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> {
					TransferScenarios.mipsOfAnArray(render, out);
					TransferScenarios.mipsOfAnOddSize(render, out);
				}));
		VkDeviceSmoke.check("R6.6 an upload after a mip chain of the same frame, then another chain, in the order of the calls (the GL check runs the same)",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> TransferScenarios.uploadsBetweenChains(render, out)));
		VkDeviceSmoke.check("R6.6 texture to texture copies, byte for byte, in the three resting layouts, inside one texture, between layers and levels",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> TransferScenarios.textureCopies(render, out)));
		VkDeviceSmoke.check("R6.6 blits: nearest equal to the byte, linear within a unit, a rectangle into a rectangle",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> TransferScenarios.blits(render, out)));
		VkDeviceSmoke.check("R6.6 a blit into the window (a single sample), the captured window equal to the byte to the model (the GL check runs the same)",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> {
					render.windowSamples(1);
					TransferScenarios.blitIntoTheWindow(render, out);
				}));
		VkDeviceSmoke.check("R6.6 a blit into a multisample window is refused with the count of samples, a copy into the window too",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, VkTransferChecks::multisampleWindow));
		VkDeviceSmoke.check("R6.6 sRGB blits decode and encode, the mips of an sRGB texture in linear light (the GL check runs the same)",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> {
					TransferScenarios.srgbBlits(render, out);
					TransferScenarios.srgbMips(render, out);
				}));
		VkDeviceSmoke.check("R6.6 buffer to buffer copies byte for byte, chained in a frame and across frames, then read as vertices",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, VkTransferChecks::buffers));
		VkDeviceSmoke.check("R6.6 an upload to bytes a copy of the frame read, between two copies, recorded in the order of the calls",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, VkTransferChecks::uploadsBetweenCopies));
		VkDeviceSmoke.check("R6.6 depth textures copied and blitted (validation only: a depth is not read back)",
				() -> VkTransferChecks.onDevice(instance, gpu, critical, VkTransferChecks::depths));
		if (messenger != null) {
			VkDeviceSmoke.check("R6.6 0 validation message (synchronization included) from the copies, blits and mips", () -> {
				final List<String> found = VkDeviceSmoke.unexpected(messenger, from);
				VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
			});
			VkDeviceSmoke.check("R6.6 the names of objects and of debug groups are in a provoked validation message",
					() -> VkTransferChecks.onDevice(instance, gpu, critical, render -> VkTransferChecks.names(render, messenger)));
		}
	}

	private static byte[] random(final int size, final long seed) {
		final byte[] bytes = new byte[size];
		new Random(seed).nextBytes(bytes);
		return bytes;
	}

	private static GpuBuffer buffer(final VkRenderDevice render, final String label, final byte[] content, final BufferUsage... usage) {
		final EnumSet<BufferUsage> usages = EnumSet.of(BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST);
		for (final BufferUsage one : usage) {
			usages.add(one);
		}
		return render.createBuffer(new BufferDesc(label, content.length, usages, BufferUpdate.STATIC), MemorySegment.ofArray(content));
	}

	private static void buffers(final VkRenderDevice render) {
		final byte[] a = VkTransferChecks.random(1000, 1);
		final byte[] b = VkTransferChecks.random(1000, 2);
		final byte[] c = VkTransferChecks.random(1000, 3);
		final GpuBuffer bufferA = VkTransferChecks.buffer(render, "copy a", a);
		final GpuBuffer bufferB = VkTransferChecks.buffer(render, "copy b", b);
		final GpuBuffer bufferC = VkTransferChecks.buffer(render, "copy c", c);
		// a -> b, then b -> c over a part of what a wrote, then c -> a within the same buffer's far end: each copy reads what the one before wrote
		final Frame frame = render.beginFrame();
		try {
			frame.encoder().copyBuffer(bufferA, 100, bufferB, 50, 500);
			frame.encoder().copyBuffer(bufferB, 200, bufferC, 0, 300);
			frame.encoder().copyBuffer(bufferC, 0, bufferA, 700, 300);
		} finally {
			frame.close();
		}
		final byte[] expectedB = b.clone();
		System.arraycopy(a, 100, expectedB, 50, 500);
		final byte[] expectedC = c.clone();
		System.arraycopy(expectedB, 200, expectedC, 0, 300);
		final byte[] expectedA = a.clone();
		System.arraycopy(expectedC, 0, expectedA, 700, 300);
		VkRenderDeviceChecks.same("buffer b", expectedB, VkRenderDeviceChecks.read(render, bufferB));
		VkRenderDeviceChecks.same("buffer c", expectedC, VkRenderDeviceChecks.read(render, bufferC));
		VkRenderDeviceChecks.same("buffer a", expectedA, VkRenderDeviceChecks.read(render, bufferA));
		// the same buffer, two ranges that do not touch
		final Frame second = render.beginFrame();
		try {
			second.encoder().copyBuffer(bufferA, 0, bufferA, 500, 200);
		} finally {
			second.close();
		}
		final byte[] again = expectedA.clone();
		System.arraycopy(expectedA, 0, again, 500, 200);
		VkRenderDeviceChecks.same("buffer a, inside itself", again, VkRenderDeviceChecks.read(render, bufferA));
		VkTransferChecks.copiedThenDrawn(render);
		render.destroyLater(bufferA);
		render.destroyLater(bufferB);
		render.destroyLater(bufferC);
	}

	/** The window of the default count (4 samples where the device has them) is no blit target: the rule says why. */
	private static void multisampleWindow(final VkRenderDevice render) {
		final GpuTexture source = render.createTexture(new TextureDesc("blit source", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
		final Frame frame = render.beginFrame();
		try {
			VkDeviceSmoke.require(frame.window().samples() > 1, "the default window has " + frame.window().samples() + " sample(s)");
			final PixelRect rect = new PixelRect(0, 0, 16, 16);
			try {
				frame.encoder().blit(TextureView.of(source), rect, frame.window().color(), rect, Filter.NEAREST);
				throw new IllegalStateException("a blit into a multisample window was accepted");
			} catch (final IllegalArgumentException e) {
				VkDeviceSmoke.require(e.getMessage().contains("samples") && e.getMessage().contains("window"), e.getMessage());
			}
			try {
				frame.encoder().copyTexture(TextureView.of(source), rect, frame.window().color(), 0, 0);
				throw new IllegalStateException("a copy into the window was accepted");
			} catch (final IllegalArgumentException e) {
				VkDeviceSmoke.require(e.getMessage().contains("window") && e.getMessage().contains("blit"), e.getMessage());
			}
		} finally {
			frame.close();
		}
		render.destroyLater(source);
	}

	/**
	 * A DYNAMIC buffer uploaded between two copies of one frame: the first copy reads the bytes the buffer held, the second those the upload
	 * wrote after it (a deferred upload applied before both would give the second content to both).
	 */
	private static void uploadsBetweenCopies(final VkRenderDevice render) {
		final byte[] old = VkTransferChecks.random(256, 11);
		final byte[] fresh = VkTransferChecks.random(128, 12);
		final GpuBuffer dynamic = render.createBuffer(new BufferDesc("dynamic", 256, EnumSet.of(BufferUsage.TRANSFER_SRC, BufferUsage.TRANSFER_DST, BufferUsage.VERTEX),
				BufferUpdate.DYNAMIC), null);
		final GpuBuffer first = VkTransferChecks.buffer(render, "first copy", new byte[128]);
		final GpuBuffer second = VkTransferChecks.buffer(render, "second copy", new byte[128]);
		render.upload(dynamic, 0, MemorySegment.ofArray(old));
		// the uploads between frames count for the next one: a frame closes on them
		render.beginFrame().close();
		final Frame frame = render.beginFrame();
		try {
			frame.encoder().copyBuffer(dynamic, 128, first, 0, 128);
			render.upload(dynamic, 128, MemorySegment.ofArray(fresh));
			frame.encoder().copyBuffer(dynamic, 128, second, 0, 128);
		} finally {
			frame.close();
		}
		VkRenderDeviceChecks.same("the first copy (before the upload)", Arrays.copyOfRange(old, 128, 256), VkRenderDeviceChecks.read(render, first));
		VkRenderDeviceChecks.same("the second copy (after the upload)", fresh, VkRenderDeviceChecks.read(render, second));
		VkRenderDeviceChecks.same("the buffer", VkTransferChecks.concat(Arrays.copyOfRange(old, 0, 128), fresh), VkRenderDeviceChecks.read(render, dynamic));
		render.destroyLater(dynamic);
		render.destroyLater(first);
		render.destroyLater(second);
	}

	private static byte[] concat(final byte[] a, final byte[] b) {
		final byte[] both = new byte[a.length + b.length];
		System.arraycopy(a, 0, both, 0, a.length);
		System.arraycopy(b, 0, both, a.length, b.length);
		return both;
	}

	/**
	 * A vertex buffer drawn in a frame, then overwritten by a copy and drawn again in the next one (the draw of a frame in flight is
	 * read before the copy writes), then overwritten again: the copy comes before the draw in the same frame, each time the quadrant the copied positions say.
	 */
	private static void copiedThenDrawn(final VkRenderDevice render) {
		final VkPassChecks.Programs programs = VkPassChecks.programs(render);
		final float[] bottomLeft = { -1, -1, 0, 0, -1, 0, 0, 0, 0, -1, -1, 0, 0, 0, 0, -1, 0, 0 };
		final float[] topRight = { 0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 0, 0, 1, 1, 0, 0, 1, 0 };
		final GpuBuffer vertices = VkTransferChecks.buffer(render, "copied vertices", VkTransferChecks.bytes(bottomLeft), BufferUsage.VERTEX);
		final GpuBuffer other = VkTransferChecks.buffer(render, "other vertices", VkTransferChecks.bytes(topRight));
		final GpuBuffer back = VkTransferChecks.buffer(render, "first vertices", VkTransferChecks.bytes(bottomLeft));
		final GpuTexture target = render.createTexture(new TextureDesc("copied draws", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
		final List<ReadbackTicket> tickets = new ArrayList<>();
		for (int round = 0; round < 3; round++) {
			final Frame frame = render.beginFrame();
			try {
				if (round > 0) {
					frame.encoder().copyBuffer(round == 1 ? other : back, 0, vertices, 0, bottomLeft.length * Float.BYTES);
				}
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("copied vertices", List.of(new ColorAttachment(
						TextureView.of(target), LoadOp.CLEAR, StoreOp.STORE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
					pass.setPipeline(programs.colorPipeline());
					pass.setDrawUniforms(VkPassChecks.tint(programs.color(), 1f, 1f, 1f));
					pass.pushConstants(programs.push());
					pass.setVertexBuffer(0, vertices, 0);
					pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.RED));
					pass.draw(6, 0);
				}
				tickets.add(frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 64, 64)));
			} finally {
				frame.close();
			}
		}
		// rounds 0 and 2 draw the bottom-left quadrant (round 2 copies it back); round 1 the top-right one
		final int[] quadrant = { 0, 1, 0 };
		for (int round = 0; round < 3; round++) {
			final int top = quadrant[round];
			final PixelData pixels = tickets.get(round).await();
			VkPassChecks.requirePixels("copied vertices, round " + round, pixels, 64, 64,
					(x, y) -> top == 0 ? (x < 32 && y < 32 ? VkPassChecks.RED : VkPassChecks.BLACK) : (x >= 32 && y >= 32 ? VkPassChecks.RED : VkPassChecks.BLACK));
		}
		render.destroyLater(vertices);
		render.destroyLater(other);
		render.destroyLater(back);
		render.destroyLater(target);
	}

	private static byte[] bytes(final float[] floats) {
		final MemorySegment segment = MemorySegment.ofArray(new byte[floats.length * Float.BYTES]);
		for (int i = 0; i < floats.length; i++) {
			segment.setAtIndex(ValueLayout.JAVA_FLOAT_UNALIGNED, i, floats[i]);
		}
		return segment.toArray(ValueLayout.JAVA_BYTE);
	}

	/**
	 * Depth copies and blits: cleared by a pass, copied (every aspect), blitted at the same size and scaled, then cleared again by a
	 * pass (the layouts came back to rest).
	 */
	private static void depths(final VkRenderDevice render) {
		final DeviceCapabilities caps = render.capabilities();
		for (final TextureFormat format : new TextureFormat[] { TextureFormat.DEPTH32F, TextureFormat.DEPTH24, TextureFormat.DEPTH16, TextureFormat.DEPTH24_STENCIL8 }) {
			final EnumSet<TextureUsage> usage = EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
			final GpuTexture source = render.createTexture(new TextureDesc(format + " source", TextureKind.TEXTURE_2D, format, 32, 32, 1, 1, 1, usage));
			final GpuTexture copy = render.createTexture(new TextureDesc(format + " copy", TextureKind.TEXTURE_2D, format, 32, 32, 1, 1, 1, usage));
			final GpuTexture small = render.createTexture(new TextureDesc(format + " small", TextureKind.TEXTURE_2D, format, 16, 16, 1, 1, 1, usage));
			final Frame frame = render.beginFrame();
			try {
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear depth", List.of(),
						new DepthAttachment(TextureView.of(source), LoadOp.CLEAR, StoreOp.STORE, 0.25f, null, null), null))) {
					pass.clearDepth(new PixelRect(0, 0, 16, 16), 0.75f);
				}
				frame.encoder().copyTexture(TextureView.of(source), new PixelRect(0, 0, 32, 32), TextureView.of(copy), 0, 0);
				if (caps.supportsBlit(format, format, Filter.NEAREST)) {
					frame.encoder().blit(TextureView.of(source), new PixelRect(0, 0, 32, 32), TextureView.of(small), new PixelRect(0, 0, 16, 16), Filter.NEAREST);
					frame.encoder().blit(TextureView.of(source), new PixelRect(0, 0, 32, 32), TextureView.of(copy), new PixelRect(0, 0, 32, 32), Filter.NEAREST);
				} else {
					System.out.println("  " + format + " does not blit on this device: the rules refuse it, only the copy ran");
				}
				try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear copy", List.of(),
						new DepthAttachment(TextureView.of(copy), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null))) {
					pass.clearDepth(new PixelRect(0, 0, 8, 8), 0.5f);
				}
			} finally {
				frame.close();
			}
			render.destroyLater(source);
			render.destroyLater(copy);
			render.destroyLater(small);
		}
		VkRenderDeviceChecks.settle(render);
	}

	/**
	 * Provoke a synchronization hazard with raw commands in the command buffer of an API frame, inside two debug groups: two copies
	 * into one buffer without a barrier. The message must carry the label the API gave the buffer, and the groups the frame was in.
	 */
	private static void names(final VkRenderDevice render, final VkDebugMessenger messenger) {
		final GpuBuffer source = VkTransferChecks.buffer(render, "r66 named source", new byte[64]);
		final GpuBuffer target = VkTransferChecks.buffer(render, "r66 named target", new byte[64]);
		final int before = VkDeviceSmoke.problemCount(messenger);
		final Frame frame = render.beginFrame();
		try {
			frame.encoder().pushDebugGroup("r66 outer group");
			frame.encoder().pushDebugGroup("r66 inner group");
			final VkFrame own = (VkFrame) frame;
			try (VkScratch.Mark mark = render.raw().scratch().mark()) {
				final MemorySegment region = VkBufferCopy.allocate(render.raw().scratch());
				VkBufferCopy.size(region, 64);
				render.raw().functions().vkCmdCopyBuffer(own.commands(), ((VulkanBuffer) source).handle(), ((VulkanBuffer) target).handle(), 1, region);
				render.raw().functions().vkCmdCopyBuffer(own.commands(), ((VulkanBuffer) source).handle(), ((VulkanBuffer) target).handle(), 1, region);
			}
			frame.encoder().popDebugGroup();
			frame.encoder().popDebugGroup();
		} finally {
			frame.close();
		}
		final List<String> found = VkDeviceSmoke.unexpected(messenger, before);
		VkDeviceSmoke.require(!found.isEmpty(), "the missing barrier was not reported");
		final String text = String.join("\n", found);
		System.out.println("  reported (" + found.size() + "): " + found.get(0).replace('\n', ' ').substring(0, Math.min(700, found.get(0).length())));
		VkDeviceSmoke.require(text.contains("r66 named target"), "the buffer's label is not in the message");
		VkDeviceSmoke.require(text.contains("r66 outer group > r66 inner group"), "the debug groups are not in the message");
		render.destroyLater(source);
		render.destroyLater(target);
	}
}
