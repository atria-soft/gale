package org.atriasoft.gale.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;

/**
 * The checks of lot R4.2b that only use the render API: the same code runs on the GL device ({@code GlDeviceSmoke}, under Xvfb) and on
 * the Vulkan device ({@code VkPassChecks}, lavapipe). An interruptible pass is ended by a foreign pass, a readback, a copy or a blit
 * asked while it is open, its owner is told, and the pass that reopens it with {@link LoadOp#LOAD} finds what it stored: the window and
 * an off-screen target are compared to a model computed here, to the byte (clears only, no edge). Each scenario throws an
 * {@link IllegalStateException} that names what differs.
 */
public final class InterruptScenarios {
	private static final Color BLUE = new Color(0f, 0f, 1f, 1f);
	private static final Color RED = new Color(1f, 0f, 0f, 1f);
	private static final Color GREEN = new Color(0f, 1f, 0f, 1f);
	private static final Color YELLOW = new Color(1f, 1f, 0f, 1f);
	private static final Color WHITE = new Color(1f, 1f, 1f, 1f);
	private static final Color BLACK = new Color(0f, 0f, 0f, 1f);

	private InterruptScenarios() {
	}

	/** An interruptible pass of the scenario: counts its interruptions. */
	private static final class Owner {
		private int interruptions;

		RenderPassDesc desc(final String label, final TextureView view, final LoadOp load) {
			return new RenderPassDesc(label, List.of(new ColorAttachment(view, load, StoreOp.STORE, InterruptScenarios.BLUE, null)), null, null,
					() -> this.interruptions++);
		}
	}

	private static void require(final boolean condition, final String message) {
		if (!condition) {
			throw new IllegalStateException(message);
		}
	}

	private static byte[] rgba(final Color color) {
		return new byte[] { (byte) Math.round(color.r() * 255f), (byte) Math.round(color.g() * 255f), (byte) Math.round(color.b() * 255f),
				(byte) Math.round(color.a() * 255f) };
	}

	/** A model of width x height texels, the rows from the bottom (the order of the API), all of one colour. */
	private static byte[] model(final int width, final int height, final Color color) {
		final byte[] model = new byte[width * height * 4];
		InterruptScenarios.fill(model, width, new PixelRect(0, 0, width, height), color);
		return model;
	}

	private static void fill(final byte[] model, final int width, final PixelRect rect, final Color color) {
		final byte[] texel = InterruptScenarios.rgba(color);
		for (int y = rect.y(); y < rect.y() + rect.height(); y++) {
			for (int x = rect.x(); x < rect.x() + rect.width(); x++) {
				System.arraycopy(texel, 0, model, (y * width + x) * 4, 4);
			}
		}
	}

	/** Rows top-down, as a ticket or a capture gives them, turned into the order of the API. */
	private static byte[] flip(final byte[] rows, final int width, final int height) {
		final byte[] flipped = new byte[rows.length];
		for (int y = 0; y < height; y++) {
			System.arraycopy(rows, y * width * 4, flipped, (height - 1 - y) * width * 4, width * 4);
		}
		return flipped;
	}

	private static void same(final String name, final byte[] rowsTopDown, final byte[] model, final int width, final int height) {
		final byte[] actual = InterruptScenarios.flip(rowsTopDown, width, height);
		if (!Arrays.equals(actual, model)) {
			for (int i = 0; i < model.length; i++) {
				if (actual[i] != model[i]) {
					throw new IllegalStateException(name + ": differs from byte " + i + " (texel " + i / 4 % width + "," + i / 4 / width + " from the bottom, channel "
							+ i % 4 + "): " + (actual[i] & 0xFF) + " instead of " + (model[i] & 0xFF));
				}
			}
		}
	}

	private static GpuTexture target(final RenderDevice device, final String label, final int width, final int height) {
		return device.createTexture(new TextureDesc(label, TextureKind.TEXTURE_2D, TextureFormat.RGBA8, width, height, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC, TextureUsage.TRANSFER_DST)));
	}

	/**
	 * The window pass of ewol in segments: one interruptible pass on the window cleared blue, interrupted by an off-screen pass, then by
	 * a readback, reopened with LOAD each time; the clears made before each interruption survive it, the owner is told three times
	 * (the last pass is closed by its owner, the fourth interruption is not counted).
	 * @param device the device, its window at least 48 x 32
	 * @param out where the result is written
	 */
	public static void windowInSegments(final RenderDevice device, final Consumer<String> out) {
		final Owner owner = new Owner();
		final GpuTexture side = InterruptScenarios.target(device, "interrupt side", 16, 8);
		final List<PixelData> captured = new ArrayList<>();
		ReadbackTicket sideTicket = null;
		int width;
		int height;
		final byte[] window;
		try (Frame frame = device.beginFrame()) {
			final WindowTarget target = frame.window();
			width = target.width();
			height = target.height();
			window = InterruptScenarios.model(width, height, InterruptScenarios.BLUE);
			// segment 1: the first one clears
			RenderPassEncoder segment = frame.encoder().beginPass(owner.desc("window #1", target.color(), LoadOp.CLEAR));
			segment.clearColor(new PixelRect(2, 2, 10, 6), 0, InterruptScenarios.RED);
			InterruptScenarios.fill(window, width, new PixelRect(2, 2, 10, 6), InterruptScenarios.RED);
			// a foreign pass interrupts it by itself
			try (RenderPassEncoder foreign = frame.encoder().beginPass(new RenderPassDesc("foreign",
					List.of(new ColorAttachment(TextureView.of(side), LoadOp.CLEAR, StoreOp.STORE, InterruptScenarios.GREEN, null)), null, null))) {
				InterruptScenarios.require(owner.interruptions == 1, "the foreign pass did not interrupt the window pass (" + owner.interruptions + ")");
				foreign.clearColor(new PixelRect(0, 0, 4, 4), 0, InterruptScenarios.YELLOW);
			}
			boolean refused = false;
			try {
				segment.clearColor(new PixelRect(0, 0, 2, 2), 0, InterruptScenarios.WHITE);
			} catch (final IllegalStateException e) {
				refused = true;
			}
			InterruptScenarios.require(refused, "the interrupted encoder still draws");
			// segment 2: loads
			segment = frame.encoder().beginPass(owner.desc("window #2", target.color(), LoadOp.LOAD));
			segment.clearColor(new PixelRect(20, 10, 8, 4), 0, InterruptScenarios.YELLOW);
			InterruptScenarios.fill(window, width, new PixelRect(20, 10, 8, 4), InterruptScenarios.YELLOW);
			// a readback of another texture is an interruption too
			sideTicket = frame.encoder().readback(TextureView.of(side), new PixelRect(0, 0, 16, 8));
			InterruptScenarios.require(owner.interruptions == 2, "the readback did not interrupt the window pass (" + owner.interruptions + ")");
			// segment 3: loads again, the owner closes it
			segment = frame.encoder().beginPass(owner.desc("window #3", target.color(), LoadOp.LOAD));
			segment.clearColor(new PixelRect(30, 0, 4, 4), 0, InterruptScenarios.WHITE);
			InterruptScenarios.fill(window, width, new PixelRect(30, 0, 4, 4), InterruptScenarios.WHITE);
			segment.close();
			InterruptScenarios.require(owner.interruptions == 2, "a pass closed by its owner is not an interruption (" + owner.interruptions + ")");
			frame.captureWindow(captured::add);
		}
		device.flushCaptures();
		InterruptScenarios.require(captured.size() == 1, captured.size() + " captures");
		InterruptScenarios.same("interrupted window pass", captured.get(0).data(), window, width, height);
		final byte[] sideModel = InterruptScenarios.model(16, 8, InterruptScenarios.GREEN);
		InterruptScenarios.fill(sideModel, 16, new PixelRect(0, 0, 4, 4), InterruptScenarios.YELLOW);
		InterruptScenarios.same("the foreign pass", sideTicket.await().data(), sideModel, 16, 8);
		device.destroyLater(side);
		out.accept("interruptible window pass: 3 segments, 2 interruptions, the window equal to the model");
	}

	/**
	 * An off-screen interruptible pass interrupted by a texture copy, then by a blit, and by a pass: what each had stored is in the
	 * target at the end; an ordinary pass is not interrupted (the rules keep refusing a copy inside it).
	 * @param device the device
	 * @param out where the result is written
	 */
	public static void copiesInterrupt(final RenderDevice device, final Consumer<String> out) {
		final Owner owner = new Owner();
		final GpuTexture ui = InterruptScenarios.target(device, "interrupt ui", 16, 16);
		final GpuTexture copy = InterruptScenarios.target(device, "interrupt copy", 16, 16);
		final GpuTexture scaled = InterruptScenarios.target(device, "interrupt scaled", 16, 16);
		final ReadbackTicket uiTicket;
		final ReadbackTicket copyTicket;
		final ReadbackTicket scaledTicket;
		try (Frame frame = device.beginFrame()) {
			RenderPassEncoder segment = frame.encoder().beginPass(owner.desc("ui #1", TextureView.of(ui), LoadOp.CLEAR));
			segment.clearColor(new PixelRect(0, 0, 8, 8), 0, InterruptScenarios.RED);
			// the copy reads what the pass wrote: the pass is ended first
			frame.encoder().copyTexture(TextureView.of(ui), new PixelRect(0, 0, 16, 16), TextureView.of(copy), 0, 0);
			InterruptScenarios.require(owner.interruptions == 1, "the copy did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(owner.desc("ui #2", TextureView.of(ui), LoadOp.LOAD));
			segment.clearColor(new PixelRect(8, 8, 8, 8), 0, InterruptScenarios.GREEN);
			frame.encoder().blit(TextureView.of(ui), new PixelRect(0, 0, 16, 16), TextureView.of(scaled), new PixelRect(0, 0, 16, 16), Filter.NEAREST);
			InterruptScenarios.require(owner.interruptions == 2, "the blit did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(owner.desc("ui #3", TextureView.of(ui), LoadOp.LOAD));
			segment.clearColor(new PixelRect(0, 8, 4, 4), 0, InterruptScenarios.WHITE);
			uiTicket = frame.encoder().readback(TextureView.of(ui), new PixelRect(0, 0, 16, 16));
			copyTicket = frame.encoder().readback(TextureView.of(copy), new PixelRect(0, 0, 16, 16));
			scaledTicket = frame.encoder().readback(TextureView.of(scaled), new PixelRect(0, 0, 16, 16));
			InterruptScenarios.require(owner.interruptions == 3, "the readback did not interrupt (" + owner.interruptions + ")");
			// an ordinary pass keeps the rule
			try (RenderPassEncoder plain = frame.encoder().beginPass(new RenderPassDesc("plain",
					List.of(new ColorAttachment(TextureView.of(scaled), LoadOp.LOAD, StoreOp.STORE, InterruptScenarios.BLACK, null)), null, null))) {
				boolean refused = false;
				try {
					frame.encoder().readback(TextureView.of(copy), new PixelRect(0, 0, 16, 16));
				} catch (final IllegalStateException e) {
					refused = true;
				}
				InterruptScenarios.require(refused, "a readback inside an ordinary pass was accepted");
				plain.clearColor(new PixelRect(0, 0, 1, 1), 0, InterruptScenarios.BLACK);
			}
		}
		final byte[] first = InterruptScenarios.model(16, 16, InterruptScenarios.BLUE);
		InterruptScenarios.fill(first, 16, new PixelRect(0, 0, 8, 8), InterruptScenarios.RED);
		final byte[] second = first.clone();
		InterruptScenarios.fill(second, 16, new PixelRect(8, 8, 8, 8), InterruptScenarios.GREEN);
		final byte[] third = second.clone();
		InterruptScenarios.fill(third, 16, new PixelRect(0, 8, 4, 4), InterruptScenarios.WHITE);
		InterruptScenarios.same("the target after three segments", uiTicket.await().data(), third, 16, 16);
		InterruptScenarios.same("the copy made at the first interruption", copyTicket.await().data(), first, 16, 16);
		InterruptScenarios.same("the blit made at the second interruption", scaledTicket.await().data(), second, 16, 16);
		device.destroyLater(ui);
		device.destroyLater(copy);
		device.destroyLater(scaled);
		out.accept("interruptible pass: a copy, a blit and a readback each saw what the earlier segments stored");
	}
}
