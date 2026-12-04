package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.gale.render.BorderColor;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DeviceCapabilities;
import org.atriasoft.gale.render.Filter;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.MipFilter;
import org.atriasoft.gale.render.RenderException;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.Wrap;
import org.atriasoft.gale.render.vk.BlockAllocator.Stats;
import org.atriasoft.gale.render.vk.VkMemory.HostBuffer;
import org.atriasoft.gale.render.vk.ffi.Vk;
import org.atriasoft.gale.render.vk.ffi.VkBufferCopy;
import org.atriasoft.gale.render.vk.ffi.VkBufferImageCopy;
import org.atriasoft.gale.render.vk.ffi.VkClearDepthStencilValue;
import org.atriasoft.gale.render.vk.ffi.VkClearValue;
import org.atriasoft.gale.render.vk.ffi.VkDependencyInfo;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;
import org.atriasoft.gale.render.vk.ffi.VkExtent2D;
import org.atriasoft.gale.render.vk.ffi.VkExtent3D;
import org.atriasoft.gale.render.vk.ffi.VkImageMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceLayers;
import org.atriasoft.gale.render.vk.ffi.VkImageSubresourceRange;
import org.atriasoft.gale.render.vk.ffi.VkMemoryBarrier2;
import org.atriasoft.gale.render.vk.ffi.VkOffset3D;
import org.atriasoft.gale.render.vk.ffi.VkRect2D;
import org.atriasoft.gale.render.vk.ffi.VkRenderingAttachmentInfo;
import org.atriasoft.gale.render.vk.ffi.VkRenderingInfo;

/**
 * The checks of lot R6.2 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9): a {@link VkRenderDevice} on a device
 * of its own; its capabilities printed and checked; buffers and textures uploaded (several formats, a mip level, a cube
 * face, an array layer, odd sizes) then copied to host memory and compared to the byte; two depth formats cleared by a pass
 * on their attachment view and read back; the caches of views and samplers; a dedicated allocation and a load big enough to
 * be submitted at once; 1000 buffers and 1000 textures made and destroyed with the counters of the allocator back to 0; the
 * contract of destroyLater and of the closed device; 0 validation message from the first object to the closing.
 */
final class VkRenderDeviceChecks {
	private static final long MIB = 1L << 20;
	/** What the copied textures are: uploaded, read back, sampled. */
	private static final Set<TextureUsage> COPIED = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST, TextureUsage.TRANSFER_SRC);
	private static final Set<BufferUsage> READ_BACK = EnumSet.of(BufferUsage.VERTEX, BufferUsage.TRANSFER_SRC);

	private VkRenderDeviceChecks() {
	}

	/**
	 * Run the checks; the device is closed when they return.
	 * @param instance the instance
	 * @param gpu the device chosen
	 */
	static void run(final VulkanInstance instance, final GpuInfo gpu) {
		final VkDebugMessenger messenger = instance.messenger();
		final int from = messenger == null ? 0 : VkDeviceSmoke.problemCount(messenger);
		final VulkanDevice device = new VulkanDevice(instance, gpu, false);
		final VkRenderDevice render;
		try {
			render = new VkRenderDevice(device, false);
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
		final int[] deferred = { 0 };
		final GpuBuffer[] kept = new GpuBuffer[1];
		try {
			VkDeviceSmoke.check("R6.2 the capabilities of the RenderDevice are printed and sane", () -> VkRenderDeviceChecks.capabilities(render));
			VkDeviceSmoke.check("R6.2 the calls of the later lots throw a RenderException that names the lot", () -> VkRenderDeviceChecks.later(render));
			VkDeviceSmoke.check("R6.2 a STATIC buffer (1000 bytes) and a DYNAMIC buffer uploaded at an offset, read back to the byte",
					() -> VkRenderDeviceChecks.buffers(render));
			VkDeviceSmoke.check("R6.2 textures uploaded then read back to the byte (8 formats, odd sizes, mip levels, a cube face, an array layer)",
					() -> VkRenderDeviceChecks.textures(render));
			VkDeviceSmoke.check("R6.2 DEPTH24 and DEPTH32F cleared by a pass on their attachment view, read back", () -> VkRenderDeviceChecks.depths(render));
			VkDeviceSmoke.check("R6.2 a multisample target, a depth and stencil target: made with their views", () -> VkRenderDeviceChecks.targets(render));
			VkDeviceSmoke.check("R6.2 the samplers are cached by description", () -> VkRenderDeviceChecks.samplers(render));
			VkDeviceSmoke.check("R6.2 a 40 MiB buffer has a VkDeviceMemory of its own, given back at its destruction", () -> VkRenderDeviceChecks.dedicated(render));
			VkDeviceSmoke.check("R6.2 objects the driver requires alone (VkMemoryDedicatedRequirements, forced) get a VkMemoryDedicatedAllocateInfo, valid and usable",
					() -> VkRenderDeviceChecks.dedicatedRequirements(render));
			VkDeviceSmoke.check("R6.2 more than 64 MiB of uploads waiting are submitted at once", () -> VkRenderDeviceChecks.bigLoad(render));
			VkDeviceSmoke.check("R6.2 20 uploads of 16 MiB (a level load of 2048 x 2048 textures) make at most 3 VkDeviceMemory for their staging",
					() -> VkRenderDeviceChecks.stagingPool(render));
			VkDeviceSmoke.check("R6.2 destroyLater: from another thread, twice refused, then the object is unusable; the render thread rule",
					() -> VkRenderDeviceChecks.contract(render, deferred));
			VkDeviceSmoke.check("R6.2 1000 buffers and 1000 textures made, filled and destroyed: the counters of the allocator back to 0",
					() -> VkRenderDeviceChecks.thousand(render));
			kept[0] = render.createBuffer(new BufferDesc("kept until close", 256, EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.DYNAMIC), null);
			render.deferDestruction(() -> deferred[0]++);
		} finally {
			render.close();
		}
		VkDeviceSmoke.check("R6.2 after close: the objects are destroyed, destroyLater does nothing, deferDestruction refuses, no memory left", () -> {
			VkDeviceSmoke.require(kept[0] != null && kept[0].isDestroyed(), "the buffer kept until close is not destroyed");
			render.destroyLater(kept[0]);
			VkDeviceSmoke.require(!render.deferDestruction(() -> deferred[0] += 10), "deferDestruction accepted a deletion after close");
			VkDeviceSmoke.require(deferred[0] == 2, "the deletions given by others ran " + deferred[0] + " times, not 2 (two frames later and at close)");
			try {
				render.createBuffer(new BufferDesc("after close", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
				throw new IllegalArgumentException("createBuffer worked after close");
			} catch (final IllegalStateException expected) {
				// refused
			}
			VkDeviceSmoke.require(render.memory().memoryObjects() == 0, render.memory().memoryObjects() + " VkDeviceMemory left");
			VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects left");
			VkDeviceSmoke.require(instance.openDevices().isEmpty(), "open devices: " + instance.openDevices());
		});
		VkDeviceSmoke.check("R6.2 abandon() on the render thread destroys everything, no device is left on the instance", () -> VkRenderDeviceChecks.abandonHere(instance, gpu));
		VkDeviceSmoke.check("R6.2 abandon() and close() from another thread touch nothing; the close() of the render thread destroys everything",
				() -> VkRenderDeviceChecks.abandonElsewhere(instance, gpu));
		VkDeviceSmoke.check("R6.2 abandon() from another thread while the render thread records uploads: no race, nothing left after its close()",
				() -> VkRenderDeviceChecks.abandonRace(instance, gpu));
		if (messenger != null) {
			VkDeviceSmoke.check("R6.2 0 validation message (synchronization included) from the RenderDevice, its destruction included", () -> {
				final List<String> found = VkDeviceSmoke.unexpected(messenger, from);
				VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
			});
		}
	}

	private static void capabilities(final VkRenderDevice render) {
		final DeviceCapabilities caps = render.capabilities();
		System.out.println("CAP RenderDevice " + caps.backend() + " " + caps.apiVersion() + " on " + caps.deviceName() + ": framesInFlight " + caps.framesInFlight()
				+ ", maxTextureSize " + caps.maxTextureSize() + ", maxSamples " + caps.maxSamples() + ", maxPushConstantBytes " + caps.maxPushConstantBytes()
				+ ", maxUniformBlockBytes " + caps.maxUniformBlockBytes() + ", uniformOffsetAlignment " + caps.uniformOffsetAlignment() + ", maxSamplersPerStage "
				+ caps.maxSamplersPerStage() + ", wireframe " + caps.wireframe() + ", wideLines " + caps.wideLines() + ", depthBiasClamp " + caps.depthBiasClamp()
				+ ", maxAnisotropy " + caps.maxAnisotropy());
		System.out.println("CAP colour targets " + new TreeSet<>(caps.colorTargetFormats()) + "; depth " + new TreeSet<>(caps.depthFormats())
				+ "; depth resolves " + new TreeSet<>(caps.depthResolves()));
		final StringBuilder formats = new StringBuilder("CAP VkFormats:");
		for (final TextureFormat format : TextureFormat.values()) {
			formats.append(' ').append(format).append('=').append(VkFormats.name(render.vkFormat(format)));
		}
		System.out.println(formats);
		VkDeviceSmoke.require("vulkan".equals(caps.backend()), "backend " + caps.backend());
		VkDeviceSmoke.require(caps.framesInFlight() == 2, "framesInFlight " + caps.framesInFlight());
		VkDeviceSmoke.require(caps.maxPushConstantBytes() == 128, "maxPushConstantBytes " + caps.maxPushConstantBytes());
		VkDeviceSmoke.require(caps.maxSamples() >= 1 && Integer.bitCount(caps.maxSamples()) == 1, "maxSamples " + caps.maxSamples());
		System.out.println("  sample counts " + caps.sampleCounts());
		VkDeviceSmoke.require(caps.sampleCounts().contains(1) && caps.sampleCounts().contains(4) && caps.sampleCounts().contains(caps.maxSamples()),
				"sample counts " + caps.sampleCounts());
		for (final int samples : new int[] { 2, 8, 16 }) {
			if (!caps.supportsSamples(samples)) {
				// a count the device lacks (lavapipe: 2): refused with the helper's answer, not left to the validation layer
				try {
					render.createTexture(new TextureDesc("unsupported " + samples, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, samples,
							EnumSet.of(TextureUsage.COLOR_TARGET)));
					throw new IllegalArgumentException(samples + " samples were accepted: the counts are " + caps.sampleCounts());
				} catch (final RenderException expected) {
					VkDeviceSmoke.require(expected.getMessage().contains("closestSupportedSamples(" + samples + ") = " + caps.closestSupportedSamples(samples)),
							expected.getMessage());
				}
			}
		}
		VkDeviceSmoke.require(caps.maxTextureSize() >= 4096, "maxTextureSize " + caps.maxTextureSize());
		VkDeviceSmoke.require(caps.maxUniformBlockBytes() >= 16384 && caps.maxUniformBlockBytes() <= 65536, "maxUniformBlockBytes " + caps.maxUniformBlockBytes());
		VkDeviceSmoke.require(caps.uniformOffsetAlignment() > 0 && Integer.bitCount(caps.uniformOffsetAlignment()) == 1,
				"uniformOffsetAlignment " + caps.uniformOffsetAlignment());
		VkDeviceSmoke.require(caps.maxSamplersPerStage() >= 16, "maxSamplersPerStage " + caps.maxSamplersPerStage());
		VkDeviceSmoke.require(caps.maxAnisotropy() >= 1f && caps.maxAnisotropy() <= 16f, "maxAnisotropy " + caps.maxAnisotropy());
		VkDeviceSmoke.require(caps.colorTargetFormats().containsAll(EnumSet.of(TextureFormat.RGBA8, TextureFormat.BGRA8, TextureFormat.RGBA8_SRGB)),
				"colour targets " + caps.colorTargetFormats());
		VkDeviceSmoke.require(caps.depthFormats().containsAll(EnumSet.of(TextureFormat.DEPTH24, TextureFormat.DEPTH32F)), "depth " + caps.depthFormats());
		VkDeviceSmoke.require(caps.depthResolves().contains(DepthResolve.ANY), "depth resolves " + caps.depthResolves());
	}

	private static void expectLot(final Runnable call, final String lot) {
		try {
			call.run();
		} catch (final RenderException e) {
			VkDeviceSmoke.require(e.getMessage().contains("lot " + lot), "the message does not name " + lot + ": " + e.getMessage());
			return;
		}
		throw new IllegalStateException("no RenderException (" + lot + ")");
	}

	private static void later(final VkRenderDevice render) {
		VkRenderDeviceChecks.expectLot(() -> render.loadProgram(null, null), "R6.4");
		VkRenderDeviceChecks.expectLot(() -> render.pipeline(null, "pipeline"), "R6.4");
		VkRenderDeviceChecks.expectLot(() -> render.createResourceSet(null, List.of()), "R6.5");
		final Frame frame = render.beginFrame();
		try {
			VkRenderDeviceChecks.expectLot(() -> frame.encoder().copyBuffer(null, 0, null, 0, 0), "R6.6");
			VkRenderDeviceChecks.expectLot(() -> frame.encoder().generateMipmaps(null), "R6.6");
		} finally {
			frame.close();
		}
	}

	/**
	 * What collectIdle did in R6.2, by the rule of the frames (RENDER_VULKAN.md section 4.5): three empty frames. The first
	 * records what waits, the second destroys what destroyLater gave before it (n + 2), the third gives back the staging of the
	 * first; each trims the memory.
	 * @param render the device, no frame open
	 */
	static void settle(final VkRenderDevice render) {
		for (int i = 0; i < 3; i++) {
			render.beginFrame().close();
		}
	}

	private static byte[] pattern(final int size, final long seed) {
		final byte[] bytes = new byte[size];
		new Random(seed).nextBytes(bytes);
		return bytes;
	}

	private static void buffers(final VkRenderDevice render) {
		final byte[] content = VkRenderDeviceChecks.pattern(1000, 7);
		final GpuBuffer still = render.createBuffer(new BufferDesc("static", 1000, VkRenderDeviceChecks.READ_BACK, BufferUpdate.STATIC), MemorySegment.ofArray(content));
		final byte[] part = VkRenderDeviceChecks.pattern(300, 11);
		final GpuBuffer dynamic = render.createBuffer(new BufferDesc("dynamic", 1024, EnumSet.of(BufferUsage.UNIFORM, BufferUsage.TRANSFER_SRC), BufferUpdate.DYNAMIC),
				null);
		render.upload(dynamic, 100, MemorySegment.ofArray(part));
		VkDeviceSmoke.require(render.pendingUploadCount() == 2, render.pendingUploadCount() + " uploads waiting, not 2");
		final byte[] readStill = VkRenderDeviceChecks.read(render, still);
		VkRenderDeviceChecks.same("static", content, readStill);
		final byte[] readDynamic = VkRenderDeviceChecks.read(render, dynamic);
		VkRenderDeviceChecks.same("dynamic", part, Arrays.copyOfRange(readDynamic, 100, 400));
		System.out.println("  static: " + readStill.length + " bytes equal; dynamic: 300 bytes at 100 equal; " + render.uploadSubmissions() + " submissions");
		try {
			render.upload(dynamic, 0, MemorySegment.ofArray(part));
			throw new IllegalArgumentException("a second upload before the next frame was accepted");
		} catch (final IllegalStateException expected) {
			// the rule of once per frame, as on GL
		}
		render.destroyLater(still);
		render.destroyLater(dynamic);
	}

	private static void same(final String what, final byte[] expected, final byte[] read) {
		if (!Arrays.equals(expected, read)) {
			final int at = Arrays.mismatch(expected, read);
			throw new IllegalStateException(what + ": byte " + at + " differs (" + expected.length + " expected, " + read.length + " read; expected "
					+ (at < expected.length ? expected[at] : -1) + ", read " + (at < read.length ? read[at] : -1) + ")");
		}
	}

	/** Upload texels to a region, then read the region back and compare. */
	private static void roundTrip(final VkRenderDevice render, final GpuTexture texture, final TextureRegion region, final byte[] texels) {
		render.upload(texture, region, MemorySegment.ofArray(texels));
		VkRenderDeviceChecks.same(texture.label() + " level " + region.mipLevel() + " layer " + region.layer(), texels,
				VkRenderDeviceChecks.read(render, texture, region));
	}

	private static GpuTexture texture(final VkRenderDevice render, final String label, final TextureKind kind, final TextureFormat format, final int width,
			final int height, final int layers, final int levels) {
		final GpuTexture texture = render.createTexture(new TextureDesc(label, kind, format, width, height, layers, levels, 1, VkRenderDeviceChecks.COPIED));
		VkDeviceSmoke.require(((VulkanTexture) texture).sampledView() != 0, label + " has no sampled view");
		return texture;
	}

	private static void textures(final VkRenderDevice render) {
		int checked = 0;
		final TextureFormat[] formats = { TextureFormat.RGBA8, TextureFormat.R8, TextureFormat.RG8, TextureFormat.BGRA8, TextureFormat.RGBA8_SRGB };
		final int[][] sizes = { { 13, 7 }, { 5, 3 }, { 7, 5 }, { 9, 9 }, { 6, 6 } };
		for (int i = 0; i < formats.length; i++) {
			final int width = sizes[i][0];
			final int height = sizes[i][1];
			final GpuTexture texture = VkRenderDeviceChecks.texture(render, formats[i] + " " + width + "x" + height, TextureKind.TEXTURE_2D, formats[i], width,
					height, 1, 1);
			VkRenderDeviceChecks.roundTrip(render, texture, new TextureRegion(0, 0, width, height, 0, 0),
					VkRenderDeviceChecks.pattern(width * height * formats[i].bytesPerPixel(), i));
			render.destroyLater(texture);
			checked++;
		}
		// float formats: values, not random bits (a NaN may come back with other bits)
		final GpuTexture half = VkRenderDeviceChecks.texture(render, "RGBA16F 4x2", TextureKind.TEXTURE_2D, TextureFormat.RGBA16F, 4, 2, 1, 1);
		final MemorySegment halves = MemorySegment.ofArray(new byte[4 * 2 * 8]);
		for (int i = 0; i < 4 * 2 * 4; i++) {
			halves.set(ValueLayout.JAVA_SHORT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), i * 2L, Float.floatToFloat16(i * 0.25f - 3f));
		}
		VkRenderDeviceChecks.roundTrip(render, half, new TextureRegion(0, 0, 4, 2, 0, 0), halves.toArray(ValueLayout.JAVA_BYTE));
		render.destroyLater(half);
		final GpuTexture single = VkRenderDeviceChecks.texture(render, "R32F 3x3", TextureKind.TEXTURE_2D, TextureFormat.R32F, 3, 3, 1, 1);
		final MemorySegment floats = MemorySegment.ofArray(new byte[3 * 3 * 4]);
		for (int i = 0; i < 9; i++) {
			floats.set(ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), i * 4L, i * 1.5f - 2f);
		}
		VkRenderDeviceChecks.roundTrip(render, single, new TextureRegion(0, 0, 3, 3, 0, 0), floats.toArray(ValueLayout.JAVA_BYTE));
		render.destroyLater(single);
		checked += 2;
		// a whole chain: level 0, level 1 and the last level (1x1)
		final GpuTexture mips = VkRenderDeviceChecks.texture(render, "RGBA8 32x16 mips", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 16, 1, 0);
		VkDeviceSmoke.require(mips.desc().levelCount() == 6, "levels " + mips.desc().levelCount());
		render.upload(mips, new TextureRegion(0, 0, 32, 16, 0, 0), MemorySegment.ofArray(VkRenderDeviceChecks.pattern(32 * 16 * 4, 20)));
		final byte[] level1 = VkRenderDeviceChecks.pattern(16 * 8 * 4, 21);
		VkRenderDeviceChecks.roundTrip(render, mips, new TextureRegion(0, 0, 16, 8, 1, 0), level1);
		VkRenderDeviceChecks.same("mips level 0", VkRenderDeviceChecks.pattern(32 * 16 * 4, 20),
				VkRenderDeviceChecks.read(render, mips, new TextureRegion(0, 0, 32, 16, 0, 0)));
		VkRenderDeviceChecks.roundTrip(render, mips, new TextureRegion(0, 0, 1, 1, 5, 0), VkRenderDeviceChecks.pattern(4, 22));
		final long view0 = ((VulkanTexture) mips).view(0, 0);
		final long view1 = ((VulkanTexture) mips).view(1, 0);
		VkDeviceSmoke.require(view0 != view1 && ((VulkanTexture) mips).view(0, 0) == view0, "the attachment views are not cached per level");
		VkDeviceSmoke.require(((VulkanTexture) mips).viewCount() == 2, ((VulkanTexture) mips).viewCount() + " views, not 2");
		try {
			((VulkanTexture) mips).view(6, 0);
			throw new IllegalStateException("a view of level 6 of 6 levels was made");
		} catch (final IllegalArgumentException expected) {
			// refused
		}
		render.destroyLater(mips);
		checked++;
		// a cube face and an array layer, the latter in a sub-region
		final GpuTexture cube = VkRenderDeviceChecks.texture(render, "cube 8x8", TextureKind.CUBE, TextureFormat.RGBA8, 8, 8, 6, 1);
		VkRenderDeviceChecks.roundTrip(render, cube, new TextureRegion(0, 0, 8, 8, 0, 3), VkRenderDeviceChecks.pattern(8 * 8 * 4, 30));
		render.destroyLater(cube);
		final GpuTexture array = VkRenderDeviceChecks.texture(render, "array 4x4x3", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 4, 4, 3, 1);
		VkRenderDeviceChecks.roundTrip(render, array, new TextureRegion(1, 1, 2, 3, 0, 2), VkRenderDeviceChecks.pattern(2 * 3 * 4, 31));
		render.destroyLater(array);
		checked += 2;
		System.out.println("  " + checked + " textures equal to the byte; " + render.uploadSubmissions() + " submissions so far");
	}

	private static void depths(final VkRenderDevice render) {
		final TextureFormat[] formats = { TextureFormat.DEPTH24, TextureFormat.DEPTH32F };
		final float[] values = { 1.0f, 0.25f };
		for (int i = 0; i < formats.length; i++) {
			final GpuTexture texture = render.createTexture(new TextureDesc(formats[i] + " 16x8", TextureKind.TEXTURE_2D, formats[i], 16, 8, 1, 1, 1,
					EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			final VulkanTexture own = (VulkanTexture) texture;
			VkRenderDeviceChecks.clearDepth(render, own, values[i]);
			final byte[] read = VkRenderDeviceChecks.read(render, texture, new TextureRegion(0, 0, 16, 8, 0, 0));
			final MemorySegment texels = MemorySegment.ofArray(read);
			final boolean unorm24 = own.vkFormat() == Vk.VK_FORMAT_X8_D24_UNORM_PACK32;
			for (int t = 0; t < 16 * 8; t++) {
				if (unorm24) {
					final int bits = texels.get(ValueLayout.JAVA_INT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), t * 4L) & 0xFFFFFF;
					VkDeviceSmoke.require(bits == 0xFFFFFF, formats[i] + " texel " + t + ": 0x" + Integer.toHexString(bits) + ", not 0xffffff");
				} else {
					final float depth = texels.get(ValueLayout.JAVA_FLOAT_UNALIGNED.withOrder(ByteOrder.LITTLE_ENDIAN), t * 4L);
					VkDeviceSmoke.require(depth == values[i], formats[i] + " texel " + t + ": " + depth + ", not " + values[i]);
				}
			}
			System.out.println("  " + formats[i] + " (" + VkFormats.name(own.vkFormat()) + "): 128 texels at " + values[i]);
			render.destroyLater(texture);
		}
	}

	private static void targets(final VkRenderDevice render) {
		final int samples = render.capabilities().maxSamples() >= 4 ? 4 : 1;
		final GpuTexture multi = render.createTexture(new TextureDesc("msaa " + samples, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1, 1, samples,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final GpuTexture stencil = render.createTexture(new TextureDesc("depth and stencil", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24_STENCIL8, 32, 32, 1, 1,
				1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
		VkDeviceSmoke.require(((VulkanTexture) multi).sampledView() == 0, "a target that is not sampled has a sampled view");
		VkDeviceSmoke.require(((VulkanTexture) multi).view(0, 0) != 0 && ((VulkanTexture) stencil).view(0, 0) != 0, "no attachment view");
		VkDeviceSmoke.require(((VulkanTexture) stencil).aspects() == (Vk.VK_IMAGE_ASPECT_DEPTH_BIT | Vk.VK_IMAGE_ASPECT_STENCIL_BIT), "aspects");
		render.flushUploads();
		try {
			render.createTexture(new TextureDesc("too many samples", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 8, 8, 1, 1, 64, EnumSet.of(TextureUsage.COLOR_TARGET)));
			throw new IllegalStateException("64 samples accepted");
		} catch (final RenderException expected) {
			// above the limit
		}
		render.destroyLater(multi);
		render.destroyLater(stencil);
	}

	private static void samplers(final VkRenderDevice render) {
		final int before = render.samplerCount();
		final Sampler linear = render.sampler(SamplerDesc.LINEAR_CLAMP);
		VkDeviceSmoke.require(render.sampler(SamplerDesc.LINEAR_CLAMP) == linear, "a second sampler for the same description");
		render.sampler(SamplerDesc.SHADOW);
		render.sampler(SamplerDesc.LINEAR_MIPMAP_REPEAT);
		render.sampler(new SamplerDesc(Filter.LINEAR, Filter.LINEAR, MipFilter.LINEAR, Wrap.MIRRORED_REPEAT, Wrap.REPEAT, Wrap.CLAMP_TO_BORDER,
				BorderColor.OPAQUE_BLACK, null, render.capabilities().maxAnisotropy()));
		VkDeviceSmoke.require(render.samplerCount() == before + 4, (render.samplerCount() - before) + " samplers made, not 4");
	}

	private static void dedicated(final VkRenderDevice render) {
		final int memories = render.memory().memoryObjects();
		final GpuBuffer big = render.createBuffer(new BufferDesc("40 MiB", 40 * VkRenderDeviceChecks.MIB, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC),
				null);
		VkDeviceSmoke.require(((VulkanBuffer) big).allocation().dedicated(), "not dedicated: " + ((VulkanBuffer) big).allocation());
		VkDeviceSmoke.require(render.memory().memoryObjects() == memories + 1, (render.memory().memoryObjects() - memories) + " VkDeviceMemory more, not 1");
		render.destroyLater(big);
		VkRenderDeviceChecks.settle(render);
		VkDeviceSmoke.require(render.memory().memoryObjects() == memories, (render.memory().memoryObjects() - memories) + " VkDeviceMemory left");
	}

	private static void dedicatedRequirements(final VkRenderDevice render) {
		final int memories = render.memory().memoryObjects();
		final byte[] content = VkRenderDeviceChecks.pattern(1000, 11);
		final GpuBuffer buffer;
		final GpuTexture texture;
		final GpuTexture target;
		render.memory().forceDedicated(true);
		try {
			buffer = render.createBuffer(new BufferDesc("dedicated buffer", 1000, VkRenderDeviceChecks.READ_BACK, BufferUpdate.STATIC), MemorySegment.ofArray(content));
			texture = render.createTexture(new TextureDesc("dedicated texture", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1, VkRenderDeviceChecks.COPIED));
			target = render.createTexture(new TextureDesc("dedicated target", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32, 32, 1, 1, 4,
					EnumSet.of(TextureUsage.COLOR_TARGET)));
		} finally {
			render.memory().forceDedicated(false);
		}
		VkDeviceSmoke.require(((VulkanBuffer) buffer).allocation().dedicated(), "the buffer is not dedicated: " + ((VulkanBuffer) buffer).allocation());
		VkDeviceSmoke.require(((VulkanTexture) texture).allocation().dedicated(), "the texture is not dedicated");
		VkDeviceSmoke.require(((VulkanTexture) target).allocation().dedicated(), "the target is not dedicated");
		// the staging of the buffer is one more memory, a block or already there: at least the three objects have their own
		VkDeviceSmoke.require(render.memory().memoryObjects() >= memories + 3, (render.memory().memoryObjects() - memories) + " VkDeviceMemory more, not 3 at least");
		VkRenderDeviceChecks.same("dedicated buffer", content, VkRenderDeviceChecks.read(render, buffer));
		final byte[] pixels = VkRenderDeviceChecks.pattern(16 * 16 * 4, 12);
		render.upload(texture, new TextureRegion(0, 0, 16, 16, 0, 0), MemorySegment.ofArray(pixels));
		VkRenderDeviceChecks.same("dedicated texture", pixels, VkRenderDeviceChecks.read(render, texture, new TextureRegion(0, 0, 16, 16, 0, 0)));
		render.destroyLater(buffer);
		render.destroyLater(texture);
		render.destroyLater(target);
		VkRenderDeviceChecks.settle(render);
		VkDeviceSmoke.require(render.memory().memoryObjects() <= memories + 1, (render.memory().memoryObjects() - memories) + " VkDeviceMemory left");
		System.out.println("  maxMemoryAllocationCount " + render.raw().gpu().limits().maxMemoryAllocationCount());
	}

	private static void bigLoad(final VkRenderDevice render) {
		final int submissions = render.uploadSubmissions();
		final GpuBuffer first;
		try (Arena data = Arena.ofConfined()) {
			// copied at once: the arena may close as soon as createBuffer returns
			first = render.createBuffer(new BufferDesc("48 MiB", 48 * VkRenderDeviceChecks.MIB, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					data.allocate(48 * VkRenderDeviceChecks.MIB));
		}
		VkDeviceSmoke.require(render.uploadSubmissions() == submissions && render.pendingUploadCount() == 1, "48 MiB were submitted at once");
		final byte[] content = VkRenderDeviceChecks.pattern((int) (24 * VkRenderDeviceChecks.MIB), 40);
		final GpuBuffer second = render.createBuffer(new BufferDesc("24 MiB", 24 * VkRenderDeviceChecks.MIB, VkRenderDeviceChecks.READ_BACK, BufferUpdate.STATIC),
				MemorySegment.ofArray(content));
		VkDeviceSmoke.require(render.uploadSubmissions() == submissions + 1, (render.uploadSubmissions() - submissions) + " submissions, not 1");
		VkDeviceSmoke.require(render.pendingUploadCount() == 0, render.pendingUploadCount() + " uploads still waiting");
		VkRenderDeviceChecks.same("24 MiB", content, VkRenderDeviceChecks.read(render, second));
		render.destroyLater(first);
		render.destroyLater(second);
		VkRenderDeviceChecks.settle(render);
	}

	private static void stagingPool(final VkRenderDevice render) {
		final int count = 20;
		final int side = 2048;
		final List<GpuTexture> textures = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			textures.add(render.createTexture(new TextureDesc("level texture " + i, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, side, side, 1, 1, 1,
					EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST))));
		}
		// the images and their move out of UNDEFINED are done: what follows is the staging alone
		VkRenderDeviceChecks.settle(render);
		final long calls = render.memory().allocateCalls();
		final int submissions = render.uploadSubmissions();
		final long bytes = 4L * side * side;
		try (Arena data = Arena.ofConfined()) {
			final MemorySegment pixels = data.allocate(bytes);
			for (final GpuTexture texture : textures) {
				render.upload(texture, new TextureRegion(0, 0, side, side, 0, 0), pixels);
			}
		}
		VkRenderDeviceChecks.settle(render);
		final long made = render.memory().allocateCalls() - calls;
		System.out.println("  " + count + " uploads of " + (bytes >> 20) + " MiB: " + made + " vkAllocateMemory for the staging, " + (render.uploadSubmissions() - submissions)
				+ " submissions");
		VkDeviceSmoke.require(made <= 3, made + " vkAllocateMemory for the staging of " + count + " uploads, not 3 at most");
		for (final GpuTexture texture : textures) {
			render.destroyLater(texture);
		}
		VkRenderDeviceChecks.settle(render);
	}

	/** A render device on a device of the instance. */
	private static VkRenderDevice makeDevice(final VulkanInstance instance, final GpuInfo gpu, final boolean closesInstance) {
		final VulkanDevice device = new VulkanDevice(instance, gpu, false);
		try {
			return new VkRenderDevice(device, closesInstance);
		} catch (final RuntimeException | Error e) {
			device.close();
			throw e;
		}
	}

	/** Objects, an upload and a new texture that wait for a submission, one object waiting for its destruction, and a deletion of others. */
	private static GpuBuffer populate(final VkRenderDevice render, final int[] deletions) {
		final GpuBuffer buffer = render.createBuffer(new BufferDesc("abandoned buffer", 4096, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
				MemorySegment.ofArray(new byte[4096]));
		final GpuTexture texture = render.createTexture(new TextureDesc("abandoned texture", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 1,
				VkRenderDeviceChecks.COPIED));
		render.upload(texture, new TextureRegion(0, 0, 64, 64, 0, 0), MemorySegment.ofArray(new byte[64 * 64 * 4]));
		render.sampler(SamplerDesc.LINEAR_CLAMP);
		render.destroyLater(render.createBuffer(new BufferDesc("retired", 64, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null));
		VkDeviceSmoke.require(render.deferDestruction(() -> deletions[0]++), "deferDestruction refused");
		VkDeviceSmoke.require(render.pendingUploadCount() > 0 && render.memory().memoryObjects() > 0, "nothing waits");
		return buffer;
	}

	private static void requireRefused(final VkRenderDevice render, final int[] deletions) {
		try {
			render.createBuffer(new BufferDesc("after", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
			throw new IllegalArgumentException("createBuffer worked on a closed device");
		} catch (final IllegalStateException expected) {
			// refused
		}
		VkDeviceSmoke.require(!render.deferDestruction(() -> deletions[0] += 100), "deferDestruction accepted a deletion on a closed device");
	}

	private static void requireGone(final VkRenderDevice render, final VulkanInstance instance, final int devicesBefore) {
		VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects left");
		VkDeviceSmoke.require(render.memory().memoryObjects() == 0, render.memory().memoryObjects() + " VkDeviceMemory left");
		VkDeviceSmoke.require(render.pendingUploadCount() == 0 && render.pendingDestroyCount() == 0, "uploads or destructions still waiting");
		VkDeviceSmoke.require(instance.openDevices().size() == devicesBefore, "open devices: " + instance.openDevices());
	}

	/** abandon() on the render thread: the device is gone at once, and the instance can be closed (no device left on it). */
	private static void abandonHere(final VulkanInstance instance, final GpuInfo gpu) {
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkRenderDeviceChecks.makeDevice(instance, gpu, false);
		final int[] deletions = { 0 };
		final GpuBuffer buffer = VkRenderDeviceChecks.populate(render, deletions);
		render.abandon();
		VkDeviceSmoke.require(buffer.isDestroyed(), "the buffer is not marked destroyed");
		VkRenderDeviceChecks.requireGone(render, instance, devicesBefore);
		VkRenderDeviceChecks.requireRefused(render, deletions);
		VkDeviceSmoke.require(deletions[0] == 0, "an abandoned device ran the deletions of others: " + deletions[0]);
		render.abandon();
		render.close();
	}

	/** abandon() or close() from another thread: refused calls, nothing destroyed there; then close() on the render thread. */
	private static void abandonElsewhere(final VulkanInstance instance, final GpuInfo gpu) throws InterruptedException {
		for (final boolean abandon : new boolean[] { true, false }) {
			final int devicesBefore = instance.openDevices().size();
			final VkRenderDevice render = VkRenderDeviceChecks.makeDevice(instance, gpu, false);
			final int[] deletions = { 0 };
			final GpuBuffer buffer = VkRenderDeviceChecks.populate(render, deletions);
			final int memories = render.memory().memoryObjects();
			final int waiting = render.pendingUploadCount();
			final AtomicReference<Throwable> failure = new AtomicReference<>();
			final Thread other = new Thread(() -> {
				try {
					if (abandon) {
						render.abandon();
					} else {
						render.close();
					}
				} catch (final Throwable t) {
					failure.set(t);
				}
			}, "another thread");
			other.start();
			other.join();
			if (failure.get() != null) {
				throw new IllegalStateException("on another thread: " + failure.get(), failure.get());
			}
			final String what = abandon ? "abandon" : "close";
			VkDeviceSmoke.require(buffer.isDestroyed(), what + ": the buffer is not marked destroyed");
			VkDeviceSmoke.require(render.memory().memoryObjects() == memories && render.pendingUploadCount() == waiting
					&& instance.openDevices().size() == devicesBefore + 1, what + " off the render thread destroyed or touched something");
			VkRenderDeviceChecks.requireRefused(render, deletions);
			// the render thread finishes it
			render.close();
			VkRenderDeviceChecks.requireGone(render, instance, devicesBefore);
			VkDeviceSmoke.require(deletions[0] == (abandon ? 0 : 1), what + ": the deletion of others ran " + deletions[0] + " times");
			render.close();
			render.abandon();
		}
		// without a close(): the next call on the render thread finishes it
		final int devicesBefore = instance.openDevices().size();
		final VkRenderDevice render = VkRenderDeviceChecks.makeDevice(instance, gpu, false);
		VkRenderDeviceChecks.populate(render, new int[1]);
		final Thread other = new Thread(render::abandon, "another thread");
		other.start();
		other.join();
		try {
			render.createBuffer(new BufferDesc("next call", 16, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
			throw new IllegalArgumentException("createBuffer worked on an abandoned device");
		} catch (final IllegalStateException expected) {
			// refused, and the device is destroyed
		}
		VkRenderDeviceChecks.requireGone(render, instance, devicesBefore);
	}

	/** The render thread records uploads while another thread abandons the device, at various moments. */
	private static void abandonRace(final VulkanInstance instance, final GpuInfo gpu) throws InterruptedException {
		final Random random = new Random(7);
		int refusals = 0;
		for (int round = 0; round < 24; round++) {
			final int devicesBefore = instance.openDevices().size();
			final VkRenderDevice[] holder = new VkRenderDevice[1];
			final CountDownLatch made = new CountDownLatch(1);
			final AtomicReference<Throwable> failure = new AtomicReference<>();
			final int[] iterations = { 0 };
			final Thread renderThread = new Thread(() -> {
				try {
					final VkRenderDevice render = VkRenderDeviceChecks.makeDevice(instance, gpu, false);
					holder[0] = render;
					made.countDown();
					try {
						for (int i = 0; i < 400; i++) {
							iterations[0] = i;
							final GpuBuffer buffer = render.createBuffer(new BufferDesc("race " + i, 2048, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
									MemorySegment.ofArray(new byte[2048]));
							final GpuTexture texture = render.createTexture(new TextureDesc("race texture " + i, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 32,
									32, 1, 1, 1, VkRenderDeviceChecks.COPIED));
							render.upload(texture, new TextureRegion(0, 0, 32, 32, 0, 0), MemorySegment.ofArray(new byte[32 * 32 * 4]));
							if (i % 7 == 6) {
								render.beginFrame().close();
							}
							render.destroyLater(buffer);
						}
					} catch (final IllegalStateException refused) {
						// the other thread abandoned the device: calls are refused from now on
					}
					render.close();
				} catch (final Throwable t) {
					failure.set(t);
					made.countDown();
				}
			}, "render thread");
			renderThread.start();
			made.await();
			final int nanos = 1 + random.nextInt(2_000_000);
			Thread.sleep(nanos / 1_000_000, nanos % 1_000_000);
			if (holder[0] != null) {
				holder[0].abandon();
			}
			renderThread.join();
			if (failure.get() != null) {
				throw new IllegalStateException("round " + round + ": on the render thread: " + failure.get(), failure.get());
			}
			if (iterations[0] < 399) {
				refusals++;
			}
			VkRenderDeviceChecks.requireGone(holder[0], instance, devicesBefore);
		}
		System.out.println("  24 rounds, " + refusals + " of them cut short by the abandon");
		VkDeviceSmoke.require(refusals > 0, "the abandon never came while the render thread worked: the race is not exercised");
	}

	private static void contract(final VkRenderDevice render, final int[] deferred) throws InterruptedException {
		final GpuBuffer buffer = render.createBuffer(new BufferDesc("destroyed elsewhere", 64, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
		final AtomicReference<Throwable> failure = new AtomicReference<>();
		final Thread other = new Thread(() -> {
			try {
				render.destroyLater(buffer);
				VkDeviceSmoke.require(render.deferDestruction(() -> deferred[0]++), "deferDestruction refused");
				try {
					render.createBuffer(new BufferDesc("elsewhere", 64, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.DYNAMIC), null);
					throw new IllegalArgumentException("createBuffer worked off the render thread");
				} catch (final IllegalStateException expected) {
					// the render thread rule
				}
				VkDeviceSmoke.require(render.capabilities() != null, "no capabilities off the render thread");
			} catch (final Throwable t) {
				failure.set(t);
			}
		}, "another thread");
		other.start();
		other.join();
		if (failure.get() != null) {
			throw new IllegalStateException("on another thread: " + failure.get(), failure.get());
		}
		VkDeviceSmoke.require(buffer.isDestroyed() && render.pendingDestroyCount() == 1, "the buffer is not waiting for its destruction");
		try {
			render.destroyLater(buffer);
			throw new IllegalArgumentException("a second destroyLater was accepted");
		} catch (final IllegalStateException expected) {
			// refused
		}
		try {
			render.upload(buffer, 0, MemorySegment.ofArray(new byte[4]));
			throw new IllegalArgumentException("an upload to a destroyed buffer was accepted");
		} catch (final IllegalStateException expected) {
			// refused
		}
		final int live = render.liveObjectCount();
		VkRenderDeviceChecks.settle(render);
		VkDeviceSmoke.require(render.liveObjectCount() == live - 1 && render.pendingDestroyCount() == 0, "the buffer was not destroyed two frames later");
		VkDeviceSmoke.require(deferred[0] == 1, "the deletion given by the other thread ran " + deferred[0] + " times two frames later");
	}

	private static void thousand(final VkRenderDevice render) {
		VkRenderDeviceChecks.settle(render);
		VkDeviceSmoke.require(render.liveObjectCount() == 0, render.liveObjectCount() + " objects of the earlier checks still alive");
		final long calls = render.memory().allocateCalls();
		final int submissions = render.uploadSubmissions();
		final Random random = new Random(42);
		int peak = 0;
		for (int i = 0; i < 1000; i++) {
			final int size = 64 + random.nextInt(64 * 1024);
			final GpuBuffer buffer = render.createBuffer(new BufferDesc("loop buffer " + i, size, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
					MemorySegment.ofArray(new byte[size]));
			final int width = 1 + random.nextInt(64);
			final int height = 1 + random.nextInt(64);
			final GpuTexture texture = render.createTexture(new TextureDesc("loop texture " + i, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, width, height, 1, 1,
					1, EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
			render.upload(texture, new TextureRegion(0, 0, width, height, 0, 0), MemorySegment.ofArray(new byte[width * height * 4]));
			peak = Math.max(peak, render.memory().allocator().stats().allocations());
			render.destroyLater(buffer);
			render.destroyLater(texture);
			if (i % 100 == 99) {
				VkRenderDeviceChecks.settle(render);
			}
		}
		VkRenderDeviceChecks.settle(render);
		final Stats stats = render.memory().allocator().stats();
		System.out.println("  peak " + peak + " allocations; " + (render.memory().allocateCalls() - calls) + " vkAllocateMemory for 2000 objects and their staging, "
				+ (render.uploadSubmissions() - submissions) + " submissions; after: " + stats + ", " + render.memory().memoryObjects() + " VkDeviceMemory");
		VkDeviceSmoke.require(stats.allocations() == 0 && stats.bytesInUse() == 0 && stats.dedicated() == 0, "allocations left: " + stats);
		VkDeviceSmoke.require(stats.blocks() == stats.emptyBlocks(), "blocks not empty: " + stats);
		VkDeviceSmoke.require(render.memory().memoryObjects() == stats.memoryObjects(), "the allocator holds " + stats.memoryObjects() + " VkDeviceMemory, Vulkan "
				+ render.memory().memoryObjects());
		VkDeviceSmoke.require(render.liveObjectCount() == 0 && render.pendingDestroyCount() == 0 && render.pendingUploadCount() == 0, "objects left: live "
				+ render.liveObjectCount() + ", waiting " + render.pendingDestroyCount() + ", uploads " + render.pendingUploadCount());
	}

	// --- reading back --------------------------------------------------------------------------------------------------

	/** A global barrier, or one of a whole texture when {@code texture} is not null. */
	private static void barrier(final VkDeviceFunctions vk, final MemorySegment commandBuffer, final Arena arena, final VulkanTexture texture, final long srcStage,
			final long srcAccess, final int oldLayout, final long dstStage, final long dstAccess, final int newLayout) {
		final MemorySegment dependency = VkDependencyInfo.allocate(arena);
		if (texture == null) {
			final MemorySegment global = VkMemoryBarrier2.allocate(arena);
			VkMemoryBarrier2.srcStageMask(global, srcStage);
			VkMemoryBarrier2.srcAccessMask(global, srcAccess);
			VkMemoryBarrier2.dstStageMask(global, dstStage);
			VkMemoryBarrier2.dstAccessMask(global, dstAccess);
			VkDependencyInfo.memoryBarrierCount(dependency, 1);
			VkDependencyInfo.pMemoryBarriers(dependency, global);
		} else {
			final MemorySegment barrier = VkImageMemoryBarrier2.allocate(arena);
			VkImageMemoryBarrier2.srcStageMask(barrier, srcStage);
			VkImageMemoryBarrier2.srcAccessMask(barrier, srcAccess);
			VkImageMemoryBarrier2.dstStageMask(barrier, dstStage);
			VkImageMemoryBarrier2.dstAccessMask(barrier, dstAccess);
			VkImageMemoryBarrier2.oldLayout(barrier, oldLayout);
			VkImageMemoryBarrier2.newLayout(barrier, newLayout);
			VkImageMemoryBarrier2.srcQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
			VkImageMemoryBarrier2.dstQueueFamilyIndex(barrier, Vk.VK_QUEUE_FAMILY_IGNORED);
			VkImageMemoryBarrier2.image(barrier, texture.image());
			final MemorySegment range = VkImageMemoryBarrier2.subresourceRange(barrier);
			VkImageSubresourceRange.aspectMask(range, texture.aspects());
			VkImageSubresourceRange.levelCount(range, Vk.VK_REMAINING_MIP_LEVELS);
			VkImageSubresourceRange.layerCount(range, Vk.VK_REMAINING_ARRAY_LAYERS);
			VkDependencyInfo.imageMemoryBarrierCount(dependency, 1);
			VkDependencyInfo.pImageMemoryBarriers(dependency, barrier);
		}
		vk.vkCmdPipelineBarrier2(commandBuffer, dependency);
	}

	/** Submit a recorded command buffer and wait. */
	private static void submit(final VkRenderDevice render, final MemorySegment commandBuffer) {
		VkErrors.check(render.raw().functions().vkEndCommandBuffer(commandBuffer), "smoke", "vkEndCommandBuffer");
		render.raw().submitAndWaitIdle(new MemorySegment[] { commandBuffer });
	}

	/** The bytes of a buffer, after the uploads waiting. */
	private static byte[] read(final VkRenderDevice render, final GpuBuffer buffer) {
		render.flushUploads();
		final long size = buffer.desc().size();
		final HostBuffer host = render.memory().createHostBuffer(size, Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT, MemoryUse.READBACK, "readback");
		try (Arena arena = Arena.ofConfined()) {
			final VkDeviceFunctions vk = render.raw().functions();
			final MemorySegment commandBuffer = VkDeviceSmoke.begin(render.raw(), arena);
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, null, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, 0,
					Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_READ_BIT, 0);
			final MemorySegment region = VkBufferCopy.allocate(arena);
			VkBufferCopy.size(region, size);
			vk.vkCmdCopyBuffer(commandBuffer, ((VulkanBuffer) buffer).handle(), host.buffer(), 1, region);
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, null, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, 0,
					Vk.VK_PIPELINE_STAGE_2_HOST_BIT, Vk.VK_ACCESS_2_HOST_READ_BIT, 0);
			VkRenderDeviceChecks.submit(render, commandBuffer);
			return host.memory().asSlice(0, size).toArray(ValueLayout.JAVA_BYTE);
		} finally {
			render.memory().destroyHostBuffer(host);
		}
	}

	/** The texels of a region of a texture (the depth aspect of a depth format), after the uploads waiting. */
	private static byte[] read(final VkRenderDevice render, final GpuTexture texture, final TextureRegion area) {
		render.flushUploads();
		final VulkanTexture own = (VulkanTexture) texture;
		final long size = (long) area.width() * area.height() * VkFormats.copyBytes(own.vkFormat());
		final HostBuffer host = render.memory().createHostBuffer(size, Vk.VK_BUFFER_USAGE_TRANSFER_DST_BIT, MemoryUse.READBACK, "readback");
		try (Arena arena = Arena.ofConfined()) {
			final VkDeviceFunctions vk = render.raw().functions();
			final MemorySegment commandBuffer = VkDeviceSmoke.begin(render.raw(), arena);
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, own, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, own.restLayout(),
					Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_READ_BIT, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
			final MemorySegment region = VkBufferImageCopy.allocate(arena);
			final MemorySegment layers = VkBufferImageCopy.imageSubresource(region);
			VkImageSubresourceLayers.aspectMask(layers, VkFormats.readAspect(own.vkFormat()));
			VkImageSubresourceLayers.mipLevel(layers, area.mipLevel());
			VkImageSubresourceLayers.baseArrayLayer(layers, area.layer());
			VkImageSubresourceLayers.layerCount(layers, 1);
			VkOffset3D.x(VkBufferImageCopy.imageOffset(region), area.x());
			VkOffset3D.y(VkBufferImageCopy.imageOffset(region), area.y());
			VkExtent3D.width(VkBufferImageCopy.imageExtent(region), area.width());
			VkExtent3D.height(VkBufferImageCopy.imageExtent(region), area.height());
			VkExtent3D.depth(VkBufferImageCopy.imageExtent(region), 1);
			vk.vkCmdCopyImageToBuffer(commandBuffer, own.image(), Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, host.buffer(), 1, region);
			// back to the resting layout: the copy read, nothing to make visible
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, own, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_NONE, Vk.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
					Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT, own.restLayout());
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, null, Vk.VK_PIPELINE_STAGE_2_COPY_BIT, Vk.VK_ACCESS_2_TRANSFER_WRITE_BIT, 0,
					Vk.VK_PIPELINE_STAGE_2_HOST_BIT, Vk.VK_ACCESS_2_HOST_READ_BIT, 0);
			VkRenderDeviceChecks.submit(render, commandBuffer);
			return host.memory().asSlice(0, size).toArray(ValueLayout.JAVA_BYTE);
		} finally {
			render.memory().destroyHostBuffer(host);
		}
	}

	/** Clear level 0 of a depth texture by a pass on its attachment view, from and back to its resting layout. */
	private static void clearDepth(final VkRenderDevice render, final VulkanTexture texture, final float value) {
		render.flushUploads();
		try (Arena arena = Arena.ofConfined()) {
			final VkDeviceFunctions vk = render.raw().functions();
			final MemorySegment commandBuffer = VkDeviceSmoke.begin(render.raw(), arena);
			final long tests = Vk.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT | Vk.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, texture, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
					texture.restLayout(), tests, Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT | Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
					Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			final MemorySegment depth = VkRenderingAttachmentInfo.allocate(arena);
			VkRenderingAttachmentInfo.imageView(depth, texture.view(0, 0));
			VkRenderingAttachmentInfo.imageLayout(depth, Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL);
			VkRenderingAttachmentInfo.loadOp(depth, Vk.VK_ATTACHMENT_LOAD_OP_CLEAR);
			VkRenderingAttachmentInfo.storeOp(depth, Vk.VK_ATTACHMENT_STORE_OP_STORE);
			VkClearDepthStencilValue.depth(VkClearValue.depthStencil(VkRenderingAttachmentInfo.clearValue(depth)), value);
			final MemorySegment info = VkRenderingInfo.allocate(arena);
			VkExtent2D.width(VkRect2D.extent(VkRenderingInfo.renderArea(info)), texture.desc().width());
			VkExtent2D.height(VkRect2D.extent(VkRenderingInfo.renderArea(info)), texture.desc().height());
			VkRenderingInfo.layerCount(info, 1);
			VkRenderingInfo.pDepthAttachment(info, depth);
			vk.vkCmdBeginRendering(commandBuffer, info);
			vk.vkCmdEndRendering(commandBuffer);
			VkRenderDeviceChecks.barrier(vk, commandBuffer, arena, texture, tests, Vk.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
					Vk.VK_IMAGE_LAYOUT_ATTACHMENT_OPTIMAL, Vk.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, Vk.VK_ACCESS_2_MEMORY_READ_BIT | Vk.VK_ACCESS_2_MEMORY_WRITE_BIT,
					texture.restLayout());
			VkRenderDeviceChecks.submit(render, commandBuffer);
		}
	}
}
