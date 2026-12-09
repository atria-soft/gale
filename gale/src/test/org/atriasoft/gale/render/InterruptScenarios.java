package org.atriasoft.gale.render;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;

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

	/**
	 * An upload that follows a copy of the same texels ends an interruptible pass as the copy did, and the upload lands after the copy
	 * (the copy holds the old texels, the texture the new ones); a debug group, which stays outside the passes, ends it too, and the owner
	 * reopens its pass inside the group.
	 * @param device the device
	 * @param out where the result is written
	 */
	public static void uploadsAndGroupsInterrupt(final RenderDevice device, final Consumer<String> out) {
		final Owner owner = new Owner();
		final GpuTexture ui = InterruptScenarios.target(device, "interrupt ui", 16, 16);
		final GpuTexture source = InterruptScenarios.target(device, "interrupt source", 16, 16);
		final GpuTexture copy = InterruptScenarios.target(device, "interrupt copied", 16, 16);
		final byte[] before = InterruptScenarios.model(16, 16, InterruptScenarios.YELLOW);
		final byte[] after = InterruptScenarios.model(16, 16, InterruptScenarios.WHITE);
		InterruptScenarios.fill(after, 16, new PixelRect(0, 0, 4, 16), InterruptScenarios.RED);
		try (Frame initial = device.beginFrame()) {
			// the texels the copy will read: made in a frame of their own (an upload counts for the frame it is made in)
			device.upload(source, new TextureRegion(0, 0, 16, 16, 0, 0), MemorySegment.ofArray(before));
		}
		final ReadbackTicket sourceTicket;
		final ReadbackTicket copyTicket;
		final ReadbackTicket uiTicket;
		try (Frame frame = device.beginFrame()) {
			frame.encoder().copyTexture(TextureView.of(source), new PixelRect(0, 0, 16, 16), TextureView.of(copy), 0, 0);
			RenderPassEncoder segment = frame.encoder().beginPass(owner.desc("ui #1", TextureView.of(ui), LoadOp.CLEAR));
			segment.clearColor(new PixelRect(0, 0, 8, 8), 0, InterruptScenarios.RED);
			// the upload follows the copy of the same texels: the pass is ended, as the copy ended it
			device.upload(source, new TextureRegion(0, 0, 16, 16, 0, 0), MemorySegment.ofArray(after));
			InterruptScenarios.require(owner.interruptions == 1, "the upload after a copy did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(owner.desc("ui #2", TextureView.of(ui), LoadOp.LOAD));
			segment.clearColor(new PixelRect(8, 8, 8, 8), 0, InterruptScenarios.GREEN);
			// a debug group is outside the passes: it ends the pass, the next one opens inside the group and the end of the group ends it
			frame.encoder().pushDebugGroup("interrupt group");
			InterruptScenarios.require(owner.interruptions == 2, "the debug group did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(owner.desc("ui #3", TextureView.of(ui), LoadOp.LOAD));
			segment.clearColor(new PixelRect(0, 8, 4, 4), 0, InterruptScenarios.WHITE);
			frame.encoder().popDebugGroup();
			InterruptScenarios.require(owner.interruptions == 3, "the end of the debug group did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(owner.desc("ui #4", TextureView.of(ui), LoadOp.LOAD));
			segment.clearColor(new PixelRect(12, 0, 4, 4), 0, InterruptScenarios.YELLOW);
			segment.close();
			sourceTicket = frame.encoder().readback(TextureView.of(source), new PixelRect(0, 0, 16, 16));
			copyTicket = frame.encoder().readback(TextureView.of(copy), new PixelRect(0, 0, 16, 16));
			uiTicket = frame.encoder().readback(TextureView.of(ui), new PixelRect(0, 0, 16, 16));
		}
		InterruptScenarios.same("the texture after the upload", sourceTicket.await().data(), after, 16, 16);
		InterruptScenarios.same("the copy made before the upload", copyTicket.await().data(), before, 16, 16);
		final byte[] segments = InterruptScenarios.model(16, 16, InterruptScenarios.BLUE);
		InterruptScenarios.fill(segments, 16, new PixelRect(0, 0, 8, 8), InterruptScenarios.RED);
		InterruptScenarios.fill(segments, 16, new PixelRect(8, 8, 8, 8), InterruptScenarios.GREEN);
		InterruptScenarios.fill(segments, 16, new PixelRect(0, 8, 4, 4), InterruptScenarios.WHITE);
		InterruptScenarios.fill(segments, 16, new PixelRect(12, 0, 4, 4), InterruptScenarios.YELLOW);
		InterruptScenarios.same("the target after the four segments", uiTicket.await().data(), segments, 16, 16);
		device.destroyLater(ui);
		device.destroyLater(source);
		device.destroyLater(copy);
		out.accept("interruptible pass: an upload after a copy and a debug group each ended it, the upload landed after the copy");
	}

	/**
	 * An MSAA target resolved into a single-sample texture at the end of each segment (the window of Vulkan, with 4 samples, is such a
	 * pass): each segment stores the samples and resolves, the next one loads them, so what the resolved image holds after each
	 * interruption is what the segments before it drew. Clears only, so the resolved colours are exact.
	 * @param device the device
	 * @param out where the result is written
	 */
	public static void multisampleResolvesAcrossSegments(final RenderDevice device, final Consumer<String> out) {
		final Owner owner = new Owner();
		final GpuTexture samples = device.createTexture(new TextureDesc("interrupt samples", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 4,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final GpuTexture resolved = InterruptScenarios.target(device, "interrupt resolved", 16, 16);
		final ReadbackTicket first;
		final ReadbackTicket second;
		final ReadbackTicket third;
		try (Frame frame = device.beginFrame()) {
			RenderPassEncoder segment = frame.encoder().beginPass(InterruptScenarios.resolving(owner, "msaa #1", samples, resolved, LoadOp.CLEAR));
			segment.clearColor(new PixelRect(0, 0, 8, 8), 0, InterruptScenarios.RED);
			first = frame.encoder().readback(TextureView.of(resolved), new PixelRect(0, 0, 16, 16));
			InterruptScenarios.require(owner.interruptions == 1, "the readback did not interrupt the multisample pass (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(InterruptScenarios.resolving(owner, "msaa #2", samples, resolved, LoadOp.LOAD));
			segment.clearColor(new PixelRect(8, 8, 8, 8), 0, InterruptScenarios.GREEN);
			second = frame.encoder().readback(TextureView.of(resolved), new PixelRect(0, 0, 16, 16));
			InterruptScenarios.require(owner.interruptions == 2, "the second readback did not interrupt (" + owner.interruptions + ")");
			segment = frame.encoder().beginPass(InterruptScenarios.resolving(owner, "msaa #3", samples, resolved, LoadOp.LOAD));
			segment.clearColor(new PixelRect(0, 8, 4, 4), 0, InterruptScenarios.WHITE);
			segment.close();
			third = frame.encoder().readback(TextureView.of(resolved), new PixelRect(0, 0, 16, 16));
		}
		final byte[] one = InterruptScenarios.model(16, 16, InterruptScenarios.BLUE);
		InterruptScenarios.fill(one, 16, new PixelRect(0, 0, 8, 8), InterruptScenarios.RED);
		final byte[] two = one.clone();
		InterruptScenarios.fill(two, 16, new PixelRect(8, 8, 8, 8), InterruptScenarios.GREEN);
		final byte[] three = two.clone();
		InterruptScenarios.fill(three, 16, new PixelRect(0, 8, 4, 4), InterruptScenarios.WHITE);
		InterruptScenarios.same("resolved after the first segment", first.await().data(), one, 16, 16);
		InterruptScenarios.same("resolved after the second segment", second.await().data(), two, 16, 16);
		InterruptScenarios.same("resolved after the third segment", third.await().data(), three, 16, 16);
		device.destroyLater(samples);
		device.destroyLater(resolved);
		out.accept("interruptible pass: a multisample target resolved at each of three segments, the samples loaded back each time");
	}

	private static RenderPassDesc resolving(final Owner owner, final String label, final GpuTexture samples, final GpuTexture resolved, final LoadOp load) {
		return new RenderPassDesc(label, List.of(new ColorAttachment(TextureView.of(samples), load, StoreOp.STORE, InterruptScenarios.BLUE,
				TextureView.of(resolved))), null, null, () -> owner.interruptions++);
	}

	/** The draws of the depth scenario: flat colour quads at a depth, tested LESS and written. */
	private record Draws(ShaderProgram program, Pipeline pipeline, UniformData push) {
	}

	private static Draws draws(final RenderDevice device) {
		final ShaderProgram program = device.loadProgram(new Uri("DATA", "apicheck/native/color.vert", "gale"),
				new Uri("DATA", "apicheck/native/color.frag", "gale"));
		final VertexLayout layout = new VertexLayout(List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 4, true)),
				List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 1, VertexFormat.UNORM8X4, 0)));
		final Pipeline pipeline = device.pipeline(new PipelineState(program, layout, Topology.TRIANGLES,
				new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f), DepthState.LESS_WRITE, BlendState.OPAQUE),
				"interrupt depth");
		final UniformData push = UniformData.forPushConstants(program.reflection().pushConstants());
		push.set(program.uniform("in_depthMap"), 1f, 0f);
		return new Draws(program, pipeline, push);
	}

	/** A quad of two triangles from (x0, y0) to (x1, y1) in normalised coordinates, at depth z, of one colour. */
	private static void quad(final Frame frame, final RenderPassEncoder pass, final Draws draws, final float x0, final float y0, final float x1,
			final float y1, final float z, final Color color) {
		pass.setPipeline(draws.pipeline());
		final UniformData tint = UniformData.forBinding(2, draws.program().reflection().set(2).binding(0));
		tint.set(draws.program().uniform("in_tint"), 1f, 1f, 1f, 1f);
		pass.setDrawUniforms(tint);
		pass.pushConstants(draws.push());
		final float[] positions = { x0, y0, z, x1, y0, z, x1, y1, z, x0, y0, z, x1, y1, z, x0, y1, z };
		final TransientSlice vertices = frame.transientVertices((long) positions.length * Float.BYTES);
		for (int i = 0; i < positions.length; i++) {
			vertices.memory().setAtIndex(ValueLayout.JAVA_FLOAT, i, positions[i]);
		}
		final TransientSlice colour = frame.transientVertices(4);
		final byte[] texel = InterruptScenarios.rgba(color);
		for (int i = 0; i < 4; i++) {
			colour.memory().set(ValueLayout.JAVA_BYTE, i, texel[i]);
		}
		pass.setVertexBuffer(0, vertices);
		pass.setVertexBuffer(1, colour);
		pass.draw(6, 0);
	}

	private static RenderPassDesc withDepth(final Owner owner, final String label, final TextureView color, final TextureView depth, final LoadOp load) {
		return new RenderPassDesc(label, List.of(new ColorAttachment(color, load, StoreOp.STORE, InterruptScenarios.BLACK, null)),
				new DepthAttachment(depth, load, StoreOp.STORE, 1f, null, null), null, () -> owner.interruptions++);
	}

	/**
	 * Three segments of a pass with a depth, interrupted by a readback and by a foreign pass: the first draws the left half at depth
	 * 0.5, the second a full quad at 0.75, the third the top half at 0.6, all tested LESS against what the segments before stored. A depth
	 * that was not stored and loaded back would let the second quad cover the left half and the third the top left.
	 */
	private static void depthSegments(final Frame frame, final Owner owner, final Draws draws, final TextureView color, final TextureView depth,
			final GpuTexture side) {
		final PixelRect area = new PixelRect(0, 0, 16, 16);
		RenderPassEncoder segment = frame.encoder().beginPass(InterruptScenarios.withDepth(owner, "depth #1", color, depth, LoadOp.CLEAR));
		segment.setViewport(area);
		segment.setScissor(area);
		InterruptScenarios.quad(frame, segment, draws, -1f, -1f, 0f, 1f, 0.5f, InterruptScenarios.RED);
		frame.encoder().readback(TextureView.of(side), new PixelRect(0, 0, 4, 4));
		InterruptScenarios.require(owner.interruptions == 1, "the readback did not interrupt the pass with a depth (" + owner.interruptions + ")");
		segment = frame.encoder().beginPass(InterruptScenarios.withDepth(owner, "depth #2", color, depth, LoadOp.LOAD));
		segment.setViewport(area);
		segment.setScissor(area);
		InterruptScenarios.quad(frame, segment, draws, -1f, -1f, 1f, 1f, 0.75f, InterruptScenarios.GREEN);
		try (RenderPassEncoder foreign = frame.encoder().beginPass(new RenderPassDesc("foreign",
				List.of(new ColorAttachment(TextureView.of(side), LoadOp.CLEAR, StoreOp.STORE, InterruptScenarios.GREEN, null)), null, null))) {
			InterruptScenarios.require(owner.interruptions == 2, "the foreign pass did not interrupt the pass with a depth (" + owner.interruptions + ")");
		}
		segment = frame.encoder().beginPass(InterruptScenarios.withDepth(owner, "depth #3", color, depth, LoadOp.LOAD));
		segment.setViewport(area);
		segment.setScissor(area);
		InterruptScenarios.quad(frame, segment, draws, -1f, 0f, 1f, 1f, 0.6f, InterruptScenarios.BLUE);
		segment.close();
	}

	/** What {@link #depthSegments} draws, 16 x 16, the rows from the bottom. */
	private static byte[] depthModel() {
		final byte[] model = InterruptScenarios.model(16, 16, InterruptScenarios.BLACK);
		InterruptScenarios.fill(model, 16, new PixelRect(0, 0, 8, 16), InterruptScenarios.RED);
		InterruptScenarios.fill(model, 16, new PixelRect(8, 0, 8, 8), InterruptScenarios.GREEN);
		InterruptScenarios.fill(model, 16, new PixelRect(8, 8, 8, 8), InterruptScenarios.BLUE);
		return model;
	}

	/**
	 * A depth attachment kept across interruptions (stored at the end of a segment, loaded by the next), on an off-screen target and on
	 * the window (the 16 x 16 pixels at its bottom left are compared; the window of Vulkan has several samples).
	 * @param device the device, its window at least 48 x 32
	 * @param out where the result is written
	 */
	public static void depthAcrossSegments(final RenderDevice device, final Consumer<String> out) {
		final Draws draws = InterruptScenarios.draws(device);
		final GpuTexture side = InterruptScenarios.target(device, "interrupt depth side", 16, 16);
		final GpuTexture color = InterruptScenarios.target(device, "interrupt depth color", 16, 16);
		final GpuTexture depth = device.createTexture(new TextureDesc("interrupt depth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 16, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.DEPTH_TARGET)));
		final Owner owner = new Owner();
		final ReadbackTicket ticket;
		try (Frame frame = device.beginFrame()) {
			InterruptScenarios.depthSegments(frame, owner, draws, TextureView.of(color), TextureView.of(depth), side);
			ticket = frame.encoder().readback(TextureView.of(color), new PixelRect(0, 0, 16, 16));
		}
		InterruptScenarios.require(owner.interruptions == 2, "off screen: " + owner.interruptions + " interruptions");
		InterruptScenarios.same("depth kept across segments, off screen", ticket.await().data(), InterruptScenarios.depthModel(), 16, 16);
		device.destroyLater(color);
		device.destroyLater(depth);
		final Owner windowOwner = new Owner();
		final List<PixelData> captured = new ArrayList<>();
		int height;
		try (Frame frame = device.beginFrame()) {
			final WindowTarget window = frame.window();
			height = window.height();
			InterruptScenarios.depthSegments(frame, windowOwner, draws, window.color(), window.depth(), side);
			frame.captureWindow(captured::add);
		}
		device.flushCaptures();
		InterruptScenarios.require(windowOwner.interruptions == 2, "window: " + windowOwner.interruptions + " interruptions");
		InterruptScenarios.require(captured.size() == 1, captured.size() + " captures");
		final PixelData data = captured.get(0);
		final byte[] corner = new byte[16 * 16 * 4];
		for (int row = 0; row < 16; row++) {
			System.arraycopy(data.data(), ((height - 16 + row) * data.width()) * 4, corner, row * 16 * 4, 16 * 4);
		}
		InterruptScenarios.same("depth kept across segments, window", corner, InterruptScenarios.depthModel(), 16, 16);
		device.destroyLater(side);
		out.accept("interruptible pass: a depth stored and loaded across three segments, off screen and in the window, as the model says");
	}
}
