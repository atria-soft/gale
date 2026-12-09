package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;

/**
 * The checks of lot R6.6 that only use the render API: the same code runs on the GL device ({@code GlDeviceSmoke}, under Xvfb) and
 * on the Vulkan device ({@code VkTransferChecks}, lavapipe), and what each reads back is compared to numbers computed here
 * ({@link MipReference} for the mip chains and the linear blits, a model of the texels for the copies and the nearest blits): GL and
 * Vulkan are so compared to one another. Texels in the texture's order, row 0 (y = 0) first, as uploaded; a readback comes top-down
 * and is turned back. Each scenario throws an {@link IllegalStateException} that names what differs.
 */
public final class TransferScenarios {
	private static final int[] RED = { 255, 64, 0, 255 };
	private static final int[] BLUE = { 0, 192, 255, 0 };
	private static final Set<TextureUsage> SAMPLED = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
	/** A texture that is only drawn into and copied: its resting layout is the attachment's. */
	private static final Set<TextureUsage> TARGET = EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);
	/** A texture that is only copied: its resting layout is GENERAL. */
	private static final Set<TextureUsage> COPIED = EnumSet.of(TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST);

	private TransferScenarios() {
	}

	/** A readback to compare after the frame. */
	private record Pending(String name, ReadbackTicket ticket, int width, int height) {
	}

	private static GpuTexture texture(final RenderDevice device, final String label, final TextureKind kind, final int width, final int height, final int layers,
			final int levels, final Set<TextureUsage> usage) {
		return device.createTexture(new TextureDesc(label, kind, TextureFormat.RGBA8, width, height, layers, levels, 1, usage));
	}

	private static void upload(final RenderDevice device, final GpuTexture texture, final int level, final int layer, final int width, final int height,
			final byte[] texels) {
		device.upload(texture, new TextureRegion(0, 0, width, height, level, layer), MemorySegment.ofArray(texels));
	}

	private static byte[] random(final int bytes, final long seed) {
		final byte[] data = new byte[bytes];
		new Random(seed).nextBytes(data);
		return data;
	}

	/** Rows top-down, as a ticket gives them, turned into the texture's order. */
	private static byte[] flip(final byte[] rows, final int width, final int height) {
		final byte[] flipped = new byte[rows.length];
		for (int y = 0; y < height; y++) {
			System.arraycopy(rows, y * width * 4, flipped, (height - 1 - y) * width * 4, width * 4);
		}
		return flipped;
	}

	private static Pending read(final Frame frame, final String name, final GpuTexture texture, final int level, final int layer, final int width,
			final int height) {
		return new Pending(name, frame.encoder().readback(new TextureView(texture, level, layer), new PixelRect(0, 0, width, height)), width, height);
	}

	private static void same(final Pending pending, final byte[] expected) {
		final PixelData data = pending.ticket().await();
		final byte[] actual = TransferScenarios.flip(data.data(), pending.width(), pending.height());
		if (!Arrays.equals(actual, expected)) {
			for (int i = 0; i < expected.length; i++) {
				if (actual[i] != expected[i]) {
					throw new IllegalStateException(pending.name() + ": differs from byte " + i + " (texel " + i / 4 % pending.width() + "," + i / 4 / pending.width()
							+ ", channel " + i % 4 + "): " + (actual[i] & 0xFF) + " instead of " + (expected[i] & 0xFF));
				}
			}
		}
	}

	private static void close(final RenderDevice device, final GpuObject... objects) {
		for (final GpuObject object : objects) {
			device.destroyLater(object);
		}
	}

	/** The texels of a rectangle of a model. */
	private static byte[] crop(final byte[] texels, final int width, final int x, final int y, final int w, final int h) {
		final byte[] part = new byte[w * h * 4];
		for (int row = 0; row < h; row++) {
			System.arraycopy(texels, ((y + row) * width + x) * 4, part, row * w * 4, w * 4);
		}
		return part;
	}

	private static void paste(final byte[] texels, final int width, final byte[] part, final int w, final int h, final int x, final int y) {
		for (int row = 0; row < h; row++) {
			System.arraycopy(part, row * w * 4, texels, ((y + row) * width + x) * 4, w * 4);
		}
	}

	/**
	 * Compare the levels of a chain with the box filter.
	 * @param pendings the readbacks, level 0 first
	 * @param levels the expected levels
	 * @param width width of level 0
	 * @param height height of level 0
	 * @param label what is checked
	 * @param out where the differences are written
	 */
	private static void compareChain(final List<Pending> pendings, final List<float[]> levels, final int width, final int height, final String label,
			final Consumer<String> out) {
		final StringBuilder worst = new StringBuilder();
		for (int level = 0; level < pendings.size(); level++) {
			final int w = Math.max(1, width >> level);
			final int h = Math.max(1, height >> level);
			final PixelData data = pendings.get(level).ticket().await();
			final double difference = MipReference.maxDifference(data.data(), w, h, levels.get(level));
			// per value: exact where that channel's mean is an integer, a unit away at most where it is not (level 0 is the upload: exact)
			final double excess = level == 0 ? difference : MipReference.maxExcess(data.data(), w, h, levels.get(level));
			worst.append(" L").append(level).append('=').append(String.format("%.1f", difference));
			if (excess > 0) {
				throw new IllegalStateException(label + " level " + level + " (" + w + "x" + h + "): the largest difference is " + difference
						+ ", and a value is " + excess + " beyond its tolerance (0 where its mean is an integer, " + MipReference.ROUNDING + " otherwise): "
						+ MipReference.describeExcess(data.data(), w, h, levels.get(level)));
			}
		}
		out.accept("  " + label + ": largest difference per level (8 bits):" + worst);
	}

	/**
	 * A 64 x 64 checkerboard of 8-texel cells, its whole chain: the levels where the cells are still wider than a texel are the pure
	 * colours exactly, the others the mean of the two within one unit.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void mips(final RenderDevice device, final Consumer<String> out) {
		final GpuTexture texture = TransferScenarios.texture(device, "mips 64", TextureKind.TEXTURE_2D, 64, 64, 1, 0, TransferScenarios.SAMPLED);
		final byte[] level0 = MipReference.checker(64, 64, 8, TransferScenarios.RED, TransferScenarios.BLUE);
		TransferScenarios.upload(device, texture, 0, 0, 64, 64, level0);
		final List<Pending> pendings = new ArrayList<>();
		try (Frame frame = device.beginFrame()) {
			frame.encoder().generateMipmaps(texture);
			for (int level = 0; level < texture.desc().levelCount(); level++) {
				pendings.add(TransferScenarios.read(frame, "mips level " + level, texture, level, 0, Math.max(1, 64 >> level), Math.max(1, 64 >> level)));
			}
		}
		if (pendings.size() != 7) {
			throw new IllegalStateException(pendings.size() + " levels for 64x64");
		}
		TransferScenarios.compareChain(pendings, MipReference.levels(level0, 64, 64), 64, 64, "64x64 checkerboard", out);
		TransferScenarios.close(device, texture);
	}

	/**
	 * An array of three 32 x 16 layers, each its own chain (two colours a layer, cells of 2 texels): every layer, every level.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void mipsOfAnArray(final RenderDevice device, final Consumer<String> out) {
		final GpuTexture texture = TransferScenarios.texture(device, "mips array", TextureKind.TEXTURE_2D_ARRAY, 32, 16, 3, 0, TransferScenarios.SAMPLED);
		final int[][] colours = { { 255, 0, 0, 255 }, { 0, 255, 0, 255 }, { 10, 20, 30, 40 }, { 200, 100, 50, 255 }, { 0, 0, 255, 0 }, { 255, 255, 255, 255 } };
		final List<byte[]> level0 = new ArrayList<>();
		for (int layer = 0; layer < 3; layer++) {
			level0.add(MipReference.checker(32, 16, 2, colours[2 * layer], colours[2 * layer + 1]));
			TransferScenarios.upload(device, texture, 0, layer, 32, 16, level0.get(layer));
		}
		final List<List<Pending>> pendings = new ArrayList<>();
		try (Frame frame = device.beginFrame()) {
			frame.encoder().generateMipmaps(texture);
			for (int layer = 0; layer < 3; layer++) {
				final List<Pending> chain = new ArrayList<>();
				for (int level = 0; level < texture.desc().levelCount(); level++) {
					chain.add(TransferScenarios.read(frame, "array layer " + layer + " level " + level, texture, level, layer, Math.max(1, 32 >> level),
							Math.max(1, 16 >> level)));
				}
				pendings.add(chain);
			}
		}
		for (int layer = 0; layer < 3; layer++) {
			TransferScenarios.compareChain(pendings.get(layer), MipReference.levels(level0.get(layer), 32, 16), 32, 16, "32x16 array, layer " + layer, out);
		}
		TransferScenarios.close(device, texture);
	}

	/**
	 * A chain of a size that does not halve exactly (40 x 24: 20 x 12, 10 x 6, 5 x 3, 2 x 1, 1 x 1) of one colour: every level is that
	 * colour, whatever the filter does at the odd edges.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void mipsOfAnOddSize(final RenderDevice device, final Consumer<String> out) {
		final GpuTexture texture = TransferScenarios.texture(device, "mips 40x24", TextureKind.TEXTURE_2D, 40, 24, 1, 0, TransferScenarios.SAMPLED);
		final int[] colour = { 200, 100, 50, 255 };
		final byte[] level0 = MipReference.checker(40, 24, 64, colour, colour);
		TransferScenarios.upload(device, texture, 0, 0, 40, 24, level0);
		final List<Pending> pendings = new ArrayList<>();
		final int[][] sizes = { { 40, 24 }, { 20, 12 }, { 10, 6 }, { 5, 3 }, { 2, 1 }, { 1, 1 } };
		if (texture.desc().levelCount() != sizes.length) {
			throw new IllegalStateException(texture.desc().levelCount() + " levels for 40x24");
		}
		try (Frame frame = device.beginFrame()) {
			frame.encoder().generateMipmaps(texture);
			for (int level = 0; level < sizes.length; level++) {
				pendings.add(TransferScenarios.read(frame, "40x24 level " + level, texture, level, 0, sizes[level][0], sizes[level][1]));
			}
		}
		final StringBuilder worst = new StringBuilder();
		for (int level = 0; level < sizes.length; level++) {
			final byte[] data = pendings.get(level).ticket().await().data();
			int difference = 0;
			for (int i = 0; i < data.length; i++) {
				difference = Math.max(difference, Math.abs((data[i] & 0xFF) - colour[i % 4]));
			}
			worst.append(" L").append(level).append('=').append(difference);
			if (difference > MipReference.ROUNDING) {
				throw new IllegalStateException("40x24 level " + level + " is not the colour: difference " + difference);
			}
		}
		out.accept("  40x24 one colour: largest difference per level (8 bits):" + worst);
		TransferScenarios.close(device, texture);
	}

	/**
	 * The order of the calls is the order of the work (what an atlas of glyphs does in one frame): upload the left half of level 0,
	 * make the chain, upload the right half, make the chain again, and read every level back. The second half is uploaded after a
	 * chain that read it (a backend that applied all the uploads of the frame first would have made the first chain from the whole
	 * level 0, and the result would not tell); the last chain must hold both halves at every level. Then an upload of a part of level 2
	 * after the chain, read back with the others.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void uploadsBetweenChains(final RenderDevice device, final Consumer<String> out) {
		final int size = 32;
		final GpuTexture texture = TransferScenarios.texture(device, "glyph atlas", TextureKind.TEXTURE_2D, size, size, 1, 0, TransferScenarios.SAMPLED);
		final byte[] level0 = MipReference.checker(size, size, 4, TransferScenarios.RED, TransferScenarios.BLUE);
		final byte[] left = TransferScenarios.crop(level0, size, 0, 0, size / 2, size);
		final byte[] right = TransferScenarios.crop(level0, size, size / 2, 0, size / 2, size);
		final List<Pending> pendings = new ArrayList<>();
		final Pending[] between = new Pending[2];
		try (Frame frame = device.beginFrame()) {
			device.upload(texture, new TextureRegion(0, 0, size / 2, size, 0, 0), MemorySegment.ofArray(left));
			frame.encoder().generateMipmaps(texture);
			// after the first chain, which read the whole of level 0 (the right half is whatever the texture was made with: zeros)
			between[0] = TransferScenarios.read(frame, "level 1 after the first chain", texture, 1, 0, size / 2, size / 2);
			device.upload(texture, new TextureRegion(size / 2, 0, size / 2, size, 0, 0), MemorySegment.ofArray(right));
			frame.encoder().generateMipmaps(texture);
			for (int level = 0; level < texture.desc().levelCount(); level++) {
				pendings.add(TransferScenarios.read(frame, "atlas level " + level, texture, level, 0, Math.max(1, size >> level), Math.max(1, size >> level)));
			}
		}
		if (pendings.size() != 6) {
			throw new IllegalStateException(pendings.size() + " levels for 32x32");
		}
		// the first chain saw the left half only: what the right half of level 1 holds then is not promised (the texture was made without
		// content), but it is not the right half of the checkerboard, which an upload applied before the chain would have given
		final byte[] seen = between[0].ticket().await().data();
		final float[] whole = MipReference.levels(level0, size, size).get(1);
		final int half = size / 2;
		boolean differs = false;
		for (int y = 0; y < half && !differs; y++) {
			for (int x = half / 2; x < half && !differs; x++) {
				final int memoryRow = half - 1 - y;
				for (int c = 0; c < 4; c++) {
					if (Math.abs((seen[(memoryRow * half + x) * 4 + c] & 0xFF) - whole[(y * half + x) * 4 + c]) > 1) {
						differs = true;
					}
				}
			}
		}
		if (!differs) {
			throw new IllegalStateException("level 1 after the first chain holds the right half of the checkerboard: the upload of the right half came before the chain");
		}
		TransferScenarios.compareChain(pendings, MipReference.levels(level0, size, size), size, size, "32x32 atlas, two uploads and two chains", out);
		TransferScenarios.close(device, texture);
	}

	/**
	 * A blit into the window, the path of "render at a lower scale, then blit": a texture of distinct texels (alpha 255) blitted NEAREST at
	 * the same size and doubled into rectangles of a black window, then the window captured. The captured rows are compared to a model of the
	 * window in the API's convention (bottom row first, the rectangles' y counted from the bottom): GL and Vulkan, which keep their window
	 * in opposite orders in memory, must both give it, to the byte. Needs a window with a single sample (a blit writes a single-sample image).
	 * @param device the device, its window sized (at least 48 x 32)
	 * @param out where the result is written
	 */
	public static void blitIntoTheWindow(final RenderDevice device, final Consumer<String> out) {
		final int width = 16;
		final int height = 8;
		final byte[] texels = new byte[width * height * 4];
		for (int y = 0; y < height; y++) {
			for (int x = 0; x < width; x++) {
				final int at = (y * width + x) * 4;
				texels[at] = (byte) (x * 16 + 7);
				texels[at + 1] = (byte) (y * 32 + 5);
				texels[at + 2] = (byte) ((x + y) * 9 + 1);
				texels[at + 3] = (byte) 255;
			}
		}
		final GpuTexture source = TransferScenarios.texture(device, "window blit source", TextureKind.TEXTURE_2D, width, height, 1, 1, TransferScenarios.SAMPLED);
		TransferScenarios.upload(device, source, 0, 0, width, height, texels);
		final List<PixelData> captured = new ArrayList<>();
		final int windowWidth;
		final int windowHeight;
		try (Frame frame = device.beginFrame()) {
			final WindowTarget window = frame.window();
			if (window.samples() > 1) {
				throw new IllegalStateException("the window has " + window.samples() + " samples: a blit into it needs a single-sample window");
			}
			windowWidth = window.width();
			windowHeight = window.height();
			try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear the window", List.of(new ColorAttachment(window.color(),
					LoadOp.CLEAR, StoreOp.STORE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
				// cleared
			}
			frame.encoder().blit(TextureView.of(source), new PixelRect(0, 0, width, height), window.color(), new PixelRect(5, 3, width, height), Filter.NEAREST);
			frame.encoder().blit(TextureView.of(source), new PixelRect(0, 0, 8, 4), window.color(), new PixelRect(30, 20, 16, 8), Filter.NEAREST);
			frame.captureWindow(captured::add);
		}
		// a capture is delivered when its frame is done: at once on GL, by the next frame or this call on Vulkan
		device.flushCaptures();
		if (captured.size() != 1) {
			throw new IllegalStateException(captured.size() + " captures");
		}
		// the model, bottom row first
		final byte[] model = new byte[windowWidth * windowHeight * 4];
		for (int i = 0; i < windowWidth * windowHeight; i++) {
			model[i * 4 + 3] = (byte) 255;
		}
		TransferScenarios.paste(model, windowWidth, texels, width, height, 5, 3);
		for (int y = 0; y < 8; y++) {
			for (int x = 0; x < 16; x++) {
				System.arraycopy(texels, ((y / 2) * width + x / 2) * 4, model, ((20 + y) * windowWidth + 30 + x) * 4, 4);
			}
		}
		final PixelData data = captured.get(0);
		if (data.width() != windowWidth || data.height() != windowHeight) {
			throw new IllegalStateException("captured " + data.width() + "x" + data.height() + " for a window of " + windowWidth + "x" + windowHeight);
		}
		final byte[] actual = TransferScenarios.flip(data.data(), windowWidth, windowHeight);
		for (int i = 0; i < model.length; i++) {
			if (actual[i] != model[i]) {
				throw new IllegalStateException("blit into the window: differs from byte " + i + " (texel " + i / 4 % windowWidth + "," + i / 4 / windowWidth
						+ " from the bottom, channel " + i % 4 + "): " + (actual[i] & 0xFF) + " instead of " + (model[i] & 0xFF));
			}
		}
		TransferScenarios.close(device, source);
		out.accept("  blit into the window: " + windowWidth + "x" + windowHeight + ", the captured window equal to the byte to the model (same size at 5,3; doubled at 30,20)");
	}

	private static GpuTexture srgbTexture(final RenderDevice device, final String label, final TextureFormat format, final int width, final int height,
			final int levels) {
		return device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D, format, width, height, 1, levels, 1, TransferScenarios.SAMPLED));
	}

	/** The worst difference of a readback to the expected values, and what is beyond the tolerance of each value (0 where a value is an integer, a unit otherwise). */
	private static void compareValues(final Pending pending, final float[] expected, final String what, final StringBuilder worst) {
		final byte[] data = pending.ticket().await().data();
		final double difference = MipReference.maxDifference(data, pending.width(), pending.height(), expected);
		final double excess = MipReference.maxExcess(data, pending.width(), pending.height(), expected);
		worst.append(" [").append(what).append(": ").append(String.format("%.2f", difference)).append(']');
		if (excess > 0) {
			throw new IllegalStateException(pending.name() + " (" + what + "): the largest difference is " + difference + ", and a value is " + excess
					+ " beyond its tolerance (0 where the expected value is an integer, " + MipReference.ROUNDING + " otherwise)");
		}
	}

	/**
	 * Blits that cross the sRGB encoding, the same on every backend: the API's blit is colour-correct (what vkCmdBlitImage does, and what
	 * GL does with GL_FRAMEBUFFER_SRGB enabled around the blit): an sRGB source is decoded to linear light, an sRGB target is encoded;
	 * the alpha is never encoded. A ramp of 16 texels is blitted sRGB to UNORM (decoded), UNORM to sRGB (encoded), sRGB to sRGB at the same
	 * size (the round trip: the same bytes), and a checkerboard of 1-texel cells (RED and BLUE, alpha 255 and 0) sRGB to sRGB LINEAR 2:1
	 * (the mean taken in linear light: 187 or 188 for a pure 0 and 255, not the 127 of the bytes). Each is compared to a model in Java; a
	 * value that is an integer in the model is exact, any other is within a unit (the backends round a decoded value to a byte).
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void srgbBlits(final RenderDevice device, final Consumer<String> out) {
		final byte[] ramp = new byte[16 * 16 * 4];
		for (int y = 0; y < 16; y++) {
			for (int x = 0; x < 16; x++) {
				final int at = (y * 16 + x) * 4;
				ramp[at] = (byte) (x * 17);
				ramp[at + 1] = (byte) (y * 17);
				ramp[at + 2] = (byte) (128 + x - y);
				ramp[at + 3] = (byte) (255 - 8 * x - y);
			}
		}
		final byte[] checker = MipReference.checker(16, 16, 1, TransferScenarios.RED, TransferScenarios.BLUE);
		final GpuTexture srgbSource = TransferScenarios.srgbTexture(device, "srgb source", TextureFormat.RGBA8_SRGB, 16, 16, 1);
		final GpuTexture unormSource = TransferScenarios.srgbTexture(device, "unorm source", TextureFormat.RGBA8, 16, 16, 1);
		final GpuTexture checkerSource = TransferScenarios.srgbTexture(device, "srgb checker", TextureFormat.RGBA8_SRGB, 16, 16, 1);
		final GpuTexture toUnorm = TransferScenarios.srgbTexture(device, "srgb to unorm", TextureFormat.RGBA8, 16, 16, 1);
		final GpuTexture toSrgb = TransferScenarios.srgbTexture(device, "unorm to srgb", TextureFormat.RGBA8_SRGB, 16, 16, 1);
		final GpuTexture roundTrip = TransferScenarios.srgbTexture(device, "srgb to srgb", TextureFormat.RGBA8_SRGB, 16, 16, 1);
		final GpuTexture halved = TransferScenarios.srgbTexture(device, "srgb halved", TextureFormat.RGBA8_SRGB, 8, 8, 1);
		TransferScenarios.upload(device, srgbSource, 0, 0, 16, 16, ramp);
		TransferScenarios.upload(device, unormSource, 0, 0, 16, 16, ramp);
		TransferScenarios.upload(device, checkerSource, 0, 0, 16, 16, checker);
		final Pending[] pendings = new Pending[4];
		try (Frame frame = device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final PixelRect whole = new PixelRect(0, 0, 16, 16);
			encoder.blit(TextureView.of(srgbSource), whole, TextureView.of(toUnorm), whole, Filter.NEAREST);
			encoder.blit(TextureView.of(unormSource), whole, TextureView.of(toSrgb), whole, Filter.NEAREST);
			encoder.blit(TextureView.of(srgbSource), whole, TextureView.of(roundTrip), whole, Filter.NEAREST);
			encoder.blit(TextureView.of(checkerSource), whole, TextureView.of(halved), new PixelRect(0, 0, 8, 8), Filter.LINEAR);
			pendings[0] = TransferScenarios.read(frame, "sRGB to UNORM", toUnorm, 0, 0, 16, 16);
			pendings[1] = TransferScenarios.read(frame, "UNORM to sRGB", toSrgb, 0, 0, 16, 16);
			pendings[2] = TransferScenarios.read(frame, "sRGB to sRGB", roundTrip, 0, 0, 16, 16);
			pendings[3] = TransferScenarios.read(frame, "sRGB to sRGB, LINEAR 2:1", halved, 0, 0, 8, 8);
		}
		final StringBuilder worst = new StringBuilder();
		TransferScenarios.compareValues(pendings[0], MipReference.decoded(ramp), "decoded", worst);
		TransferScenarios.compareValues(pendings[1], MipReference.encoded(ramp), "encoded", worst);
		final float[] same = new float[ramp.length];
		for (int i = 0; i < ramp.length; i++) {
			same[i] = ramp[i] & 0xFF;
		}
		TransferScenarios.compareValues(pendings[2], same, "round trip", worst);
		TransferScenarios.compareValues(pendings[3], MipReference.levelsSrgb(checker, 16, 16).get(1), "linear light", worst);
		out.accept("  sRGB blits, largest difference to the model (8 bits):" + worst);
		TransferScenarios.close(device, srgbSource, unormSource, checkerSource, toUnorm, toSrgb, roundTrip, halved);
	}

	/**
	 * The mip chain of an sRGB texture, the same on every backend: each level is the mean of 2 x 2 texels in linear light (a 32 x 32
	 * checkerboard of 2-texel cells of RED and BLUE: levels 0 and 1 are the colours exactly, the next ones their means), compared to
	 * {@link MipReference#levelsSrgb}.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void srgbMips(final RenderDevice device, final Consumer<String> out) {
		final GpuTexture texture = TransferScenarios.srgbTexture(device, "srgb mips", TextureFormat.RGBA8_SRGB, 32, 32, 0);
		final byte[] level0 = MipReference.checker(32, 32, 2, TransferScenarios.RED, TransferScenarios.BLUE);
		TransferScenarios.upload(device, texture, 0, 0, 32, 32, level0);
		final List<Pending> pendings = new ArrayList<>();
		try (Frame frame = device.beginFrame()) {
			frame.encoder().generateMipmaps(texture);
			for (int level = 0; level < texture.desc().levelCount(); level++) {
				pendings.add(TransferScenarios.read(frame, "sRGB mips level " + level, texture, level, 0, Math.max(1, 32 >> level), Math.max(1, 32 >> level)));
			}
		}
		TransferScenarios.compareChain(pendings, MipReference.levelsSrgb(level0, 32, 32), 32, 32, "32x32 sRGB checkerboard", out);
		TransferScenarios.close(device, texture);
	}
	/**
	 * Copies between textures, byte for byte, in each of the three resting layouts (sampled, target, copied only): a rectangle to
	 * another position, a rectangle inside the same texture (apart from the other), a layer to another layer and a level to
	 * another level of an array.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void textureCopies(final RenderDevice device, final Consumer<String> out) {
		final String[] names = { "sampled", "target", "copied only" };
		final List<Set<TextureUsage>> usages = List.of(TransferScenarios.SAMPLED, TransferScenarios.TARGET, TransferScenarios.COPIED);
		for (int variant = 0; variant < usages.size(); variant++) {
			final GpuTexture source = TransferScenarios.texture(device, "copy source " + names[variant], TextureKind.TEXTURE_2D, 16, 16, 1, 1,
					usages.get(variant));
			final GpuTexture target = TransferScenarios.texture(device, "copy target " + names[variant], TextureKind.TEXTURE_2D, 16, 16, 1, 1,
					usages.get(variant));
			final byte[] sourceTexels = TransferScenarios.random(16 * 16 * 4, 100 + variant);
			final byte[] targetTexels = TransferScenarios.random(16 * 16 * 4, 200 + variant);
			TransferScenarios.upload(device, source, 0, 0, 16, 16, sourceTexels);
			TransferScenarios.upload(device, target, 0, 0, 16, 16, targetTexels);
			final byte[] expected = targetTexels.clone();
			TransferScenarios.paste(expected, 16, TransferScenarios.crop(sourceTexels, 16, 2, 3, 8, 6), 8, 6, 5, 4);
			// inside the target: from its top-left corner (never touched by the first copy) to its bottom-right corner
			TransferScenarios.paste(expected, 16, TransferScenarios.crop(expected, 16, 0, 0, 4, 4), 4, 4, 12, 12);
			final Pending[] pendings = new Pending[2];
			try (Frame frame = device.beginFrame()) {
				frame.encoder().copyTexture(TextureView.of(source), new PixelRect(2, 3, 8, 6), TextureView.of(target), 5, 4);
				frame.encoder().copyTexture(TextureView.of(target), new PixelRect(0, 0, 4, 4), TextureView.of(target), 12, 12);
				pendings[0] = TransferScenarios.read(frame, "copy target (" + names[variant] + ")", target, 0, 0, 16, 16);
				pendings[1] = TransferScenarios.read(frame, "copy source (" + names[variant] + ") is unchanged", source, 0, 0, 16, 16);
			}
			TransferScenarios.same(pendings[0], expected);
			TransferScenarios.same(pendings[1], sourceTexels);
			TransferScenarios.close(device, source, target);
		}
		// layers and levels: 4 layers of 8 x 8 and 2 levels
		final GpuTexture array = TransferScenarios.texture(device, "copy array", TextureKind.TEXTURE_2D_ARRAY, 8, 8, 4, 2, TransferScenarios.SAMPLED);
		final byte[][][] texels = new byte[4][2][];
		for (int layer = 0; layer < 4; layer++) {
			for (int level = 0; level < 2; level++) {
				final int size = 8 >> level;
				texels[layer][level] = TransferScenarios.random(size * size * 4, 300 + 10 * layer + level);
				TransferScenarios.upload(device, array, level, layer, size, size, texels[layer][level]);
			}
		}
		final Pending[] pendings = new Pending[2];
		try (Frame frame = device.beginFrame()) {
			frame.encoder().copyTexture(new TextureView(array, 0, 2), new PixelRect(0, 0, 8, 8), new TextureView(array, 0, 0), 0, 0);
			frame.encoder().copyTexture(new TextureView(array, 1, 3), new PixelRect(1, 1, 2, 2), new TextureView(array, 1, 1), 0, 2);
			pendings[0] = TransferScenarios.read(frame, "array layer 0 level 0 (a copy of layer 2)", array, 0, 0, 8, 8);
			pendings[1] = TransferScenarios.read(frame, "array layer 1 level 1 (a part of layer 3 level 1)", array, 1, 1, 4, 4);
		}
		TransferScenarios.same(pendings[0], texels[2][0]);
		final byte[] level1 = texels[1][1].clone();
		TransferScenarios.paste(level1, 4, TransferScenarios.crop(texels[3][1], 4, 1, 1, 2, 2), 2, 2, 0, 2);
		TransferScenarios.same(pendings[1], level1);
		TransferScenarios.close(device, array);
		out.accept("  texture copies equal to the byte: 3 resting layouts, inside one texture, a layer, a level");
	}

	/**
	 * Blits: NEAREST at the same size, doubled and 4 to 1 on blocks of equal texels (equal whichever texel a backend picks), into a
	 * rectangle of a target that keeps the rest; LINEAR 2 to 1 on cells of 2 texels (pure colours, equal) and of 1 texel (the mean,
	 * within a unit), and LINEAR of a rectangle of the source.
	 * @param device the device
	 * @param out where the differences are written
	 */
	public static void blits(final RenderDevice device, final Consumer<String> out) {
		final GpuTexture two = TransferScenarios.texture(device, "blit cells of 2", TextureKind.TEXTURE_2D, 32, 32, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture one = TransferScenarios.texture(device, "blit cells of 1", TextureKind.TEXTURE_2D, 32, 32, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture four = TransferScenarios.texture(device, "blit cells of 4", TextureKind.TEXTURE_2D, 32, 32, 1, 1, TransferScenarios.SAMPLED);
		final byte[] cellsOf2 = MipReference.checker(32, 32, 2, TransferScenarios.RED, TransferScenarios.BLUE);
		final byte[] cellsOf1 = MipReference.checker(32, 32, 1, TransferScenarios.RED, TransferScenarios.BLUE);
		final byte[] cellsOf4 = MipReference.checker(32, 32, 4, TransferScenarios.RED, TransferScenarios.BLUE);
		TransferScenarios.upload(device, two, 0, 0, 32, 32, cellsOf2);
		TransferScenarios.upload(device, one, 0, 0, 32, 32, cellsOf1);
		TransferScenarios.upload(device, four, 0, 0, 32, 32, cellsOf4);
		final GpuTexture same = TransferScenarios.texture(device, "blit same size", TextureKind.TEXTURE_2D, 32, 32, 1, 1, TransferScenarios.TARGET);
		final GpuTexture doubled = TransferScenarios.texture(device, "blit doubled", TextureKind.TEXTURE_2D, 64, 64, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture halvedNearest = TransferScenarios.texture(device, "blit halved nearest", TextureKind.TEXTURE_2D, 16, 16, 1, 1, TransferScenarios.COPIED);
		final GpuTexture halvedLinear = TransferScenarios.texture(device, "blit halved linear", TextureKind.TEXTURE_2D, 16, 16, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture halvedMean = TransferScenarios.texture(device, "blit halved mean", TextureKind.TEXTURE_2D, 16, 16, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture part = TransferScenarios.texture(device, "blit a part", TextureKind.TEXTURE_2D, 8, 8, 1, 1, TransferScenarios.SAMPLED);
		final GpuTexture into = TransferScenarios.texture(device, "blit into a rectangle", TextureKind.TEXTURE_2D, 16, 16, 1, 1, TransferScenarios.SAMPLED);
		final byte[] filled = TransferScenarios.random(16 * 16 * 4, 400);
		TransferScenarios.upload(device, into, 0, 0, 16, 16, filled);
		final List<Pending> pendings = new ArrayList<>();
		try (Frame frame = device.beginFrame()) {
			final CommandEncoder encoder = frame.encoder();
			final PixelRect whole = new PixelRect(0, 0, 32, 32);
			encoder.blit(TextureView.of(two), whole, TextureView.of(same), whole, Filter.NEAREST);
			encoder.blit(TextureView.of(two), whole, TextureView.of(doubled), new PixelRect(0, 0, 64, 64), Filter.NEAREST);
			encoder.blit(TextureView.of(two), whole, TextureView.of(halvedNearest), new PixelRect(0, 0, 16, 16), Filter.NEAREST);
			encoder.blit(TextureView.of(two), whole, TextureView.of(halvedLinear), new PixelRect(0, 0, 16, 16), Filter.LINEAR);
			encoder.blit(TextureView.of(one), whole, TextureView.of(halvedMean), new PixelRect(0, 0, 16, 16), Filter.LINEAR);
			encoder.blit(TextureView.of(two), new PixelRect(8, 8, 16, 16), TextureView.of(part), new PixelRect(0, 0, 8, 8), Filter.LINEAR);
			encoder.blit(TextureView.of(four), whole, TextureView.of(into), new PixelRect(4, 4, 8, 8), Filter.NEAREST);
			pendings.add(TransferScenarios.read(frame, "nearest, same size", same, 0, 0, 32, 32));
			pendings.add(TransferScenarios.read(frame, "nearest, doubled", doubled, 0, 0, 64, 64));
			pendings.add(TransferScenarios.read(frame, "nearest, halved", halvedNearest, 0, 0, 16, 16));
			pendings.add(TransferScenarios.read(frame, "linear, halved, cells of 2", halvedLinear, 0, 0, 16, 16));
			pendings.add(TransferScenarios.read(frame, "linear, halved, cells of 1", halvedMean, 0, 0, 16, 16));
			pendings.add(TransferScenarios.read(frame, "linear, a rectangle", part, 0, 0, 8, 8));
			pendings.add(TransferScenarios.read(frame, "nearest, 4 to 1 into a rectangle", into, 0, 0, 16, 16));
		}
		TransferScenarios.same(pendings.get(0), cellsOf2);
		final byte[] bigger = new byte[64 * 64 * 4];
		for (int y = 0; y < 64; y++) {
			for (int x = 0; x < 64; x++) {
				System.arraycopy(cellsOf2, ((y / 2) * 32 + x / 2) * 4, bigger, (y * 64 + x) * 4, 4);
			}
		}
		TransferScenarios.same(pendings.get(1), bigger);
		final byte[] halfCells = MipReference.checker(16, 16, 1, TransferScenarios.RED, TransferScenarios.BLUE);
		TransferScenarios.same(pendings.get(2), halfCells);
		final StringBuilder worst = new StringBuilder();
		final List<float[]> halvedTwo = MipReference.levels(cellsOf2, 32, 32);
		final List<float[]> halvedOne = MipReference.levels(cellsOf1, 32, 32);
		final byte[] crop = TransferScenarios.crop(cellsOf2, 32, 8, 8, 16, 16);
		final float[][] expectedLinear = { halvedTwo.get(1), halvedOne.get(1), MipReference.levels(crop, 16, 16).get(1) };
		final int[] sizes = { 16, 16, 8 };
		for (int i = 0; i < 3; i++) {
			final Pending pending = pendings.get(3 + i);
			final double difference = MipReference.maxDifference(pending.ticket().await().data(), sizes[i], sizes[i], expectedLinear[i]);
			final double excess = MipReference.maxExcess(pending.ticket().await().data(), sizes[i], sizes[i], expectedLinear[i]);
			worst.append(" [").append(pending.name()).append(": ").append(String.format("%.1f", difference)).append(']');
			if (excess > 0) {
				throw new IllegalStateException(pending.name() + ": the largest difference is " + difference + ", and a value is " + excess
						+ " beyond its tolerance (0 where its mean is an integer, " + MipReference.ROUNDING + " otherwise)");
			}
		}
		final byte[] expectedInto = filled.clone();
		TransferScenarios.paste(expectedInto, 16, MipReference.checker(8, 8, 1, TransferScenarios.RED, TransferScenarios.BLUE), 8, 8, 4, 4);
		TransferScenarios.same(pendings.get(6), expectedInto);
		out.accept("  nearest blits equal to the byte; linear blits, largest difference (8 bits):" + worst);
		TransferScenarios.close(device, two, one, four, same, doubled, halvedNearest, halvedLinear, halvedMean, part, into);
	}
}
