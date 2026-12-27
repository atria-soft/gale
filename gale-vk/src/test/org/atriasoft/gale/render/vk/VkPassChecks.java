package org.atriasoft.gale.render.vk;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.InterruptScenarios;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PassFormats;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.StoreOp;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.atriasoft.gale.render.TextureView;
import org.atriasoft.gale.render.Topology;
import org.atriasoft.gale.render.TransientSlice;
import org.atriasoft.gale.render.UniformData;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions;

/**
 * The checks of lot R6.5 in tools/vk-device-check.sh (RENDER_VULKAN.md section 9): what draws in a pass of a
 * {@link VkRenderDevice} on lavapipe, read back to the byte. The same draws in an off-screen target and in the window (Y and
 * winding: a quad drawn clockwise is culled in both; viewport, scissor, cleared rectangle, UINT16 and UINT32 indices with a
 * base vertex); the sets (a ring-block set whose variants follow the frame ring when it grows in the frame, the Draw block given
 * alone, a durable texture set, set 2 bound again after a pipeline of another layout) and what the device keeps of them; the limit
 * case of R6.3 (a texture made, attached and destroyed in one frame); the cost of a draw, the vkCmd* functions linked critical
 * then normal (without debug only). Each on a device of its own.
 */
final class VkPassChecks {
	private static final int WIDTH = 64;
	private static final int HEIGHT = 48;
	static final int BLACK = VkPassChecks.rgba(0, 0, 0, 255);
	static final int RED = VkPassChecks.rgba(255, 0, 0, 255);
	static final int GREEN = VkPassChecks.rgba(0, 255, 0, 255);
	private static final int BLUE = VkPassChecks.rgba(0, 0, 255, 255);
	private static final int WHITE = VkPassChecks.rgba(255, 255, 255, 255);
	private static final int YELLOW = VkPassChecks.rgba(255, 255, 0, 255);
	private static final int MAGENTA = VkPassChecks.rgba(255, 0, 255, 255);
	private static final int CYAN = VkPassChecks.rgba(0, 255, 255, 255);
	private static final long MIB = 1L << 20;
	/** Draws of a measure. */
	private static final int DRAWS = 20_000;
	/** A position and an 8-bit colour per instance (the layout of apicheck's color program). */
	private static final VertexLayout COLOR = new VertexLayout(List.of(new VertexBinding(0, 12, false), new VertexBinding(1, 4, true)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 1, VertexFormat.UNORM8X4, 0)));
	/** Positions (12 bytes) and texture coordinates (8) interleaved. */
	private static final VertexLayout TEXTURED = new VertexLayout(List.of(new VertexBinding(0, 20, false)),
			List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12)));
	/** The quad of the whole viewport, counter-clockwise, as 4 vertices of a strip-free indexed quad (0 1 2, 0 2 3). */
	private static final float[] QUAD = { -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0 };

	/** The programs of the checks. */
	record Programs(ShaderProgram color, ShaderProgram textured, Pipeline colorPipeline, Pipeline texturedPipeline, UniformData push,
			UniformData texturedPush) {
	}

	private VkPassChecks() {
	}

	/** A check on a device of its own, closed after it. */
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
			render.setWindowSize(VkPassChecks.WIDTH, VkPassChecks.HEIGHT);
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
		VkDeviceSmoke.require(render.descriptors().liveSets() == 0 && render.descriptors().poolCount() == 0, render.descriptors().liveSets() + " sets left");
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
		VkDeviceSmoke.check("R6.5 the same draws in an off-screen target and in the window (MSAA): Y, winding, viewport, scissor, clear, UINT16 and UINT32 indices",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> VkPassChecks.drawsReadBack(render, false)));
		VkDeviceSmoke.check("the same draws with their pipelines compiled ahead by other threads: every pixel the same, no pipeline made by a draw",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> VkPassChecks.drawsReadBack(render, true)));
		VkDeviceSmoke.check("R6.5 the sets: ring-block variants that follow the ring grown in the frame, the Draw block alone, a durable set, set 2 bound again",
				() -> VkPassChecks.onDevice(instance, gpu, critical, VkPassChecks::sets));
		VkDeviceSmoke.check("R4.2f a textured draw, a draw of another layout, the textured draw again: its set 1 is bound again (without the fix the validation layer reports VUID-vkCmdDrawIndexed-None-08600, counted by the last check)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, VkPassChecks::aSetDisturbedByAnotherLayoutIsBoundAgain));
		VkDeviceSmoke.check("R6.5 the limit case of R6.3: textures made, attached (cleared, loaded) and destroyed in one frame",
				() -> VkPassChecks.onDevice(instance, gpu, critical, VkPassChecks::madeAndDestroyedInFrame));
		VkDeviceSmoke.check("R4.2b the interruptible pass: the window (MSAA) in three segments, interrupted by a pass and by a readback, reopened with load (the GL check runs the same)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> InterruptScenarios.windowInSegments(render, System.out::println)));
		VkDeviceSmoke.check("R4.2b the interruptible pass: interrupted by a copy, a blit and a readback of an off-screen target (the GL check runs the same)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> InterruptScenarios.copiesInterrupt(render, System.out::println)));
		VkDeviceSmoke.check("R4.2b the interruptible pass: an upload after a copy and a debug group end it, the upload lands after the copy (the GL check runs the same)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> InterruptScenarios.uploadsAndGroupsInterrupt(render, System.out::println)));
		VkDeviceSmoke.check("R4.2b the interruptible pass: a depth stored and loaded across segments, off screen and in the window (the GL check runs the same)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> InterruptScenarios.depthAcrossSegments(render, System.out::println)));
		VkDeviceSmoke.check("R4.2b the interruptible pass: a multisample target resolved at each segment (the GL check runs the same)",
				() -> VkPassChecks.onDevice(instance, gpu, critical, render -> InterruptScenarios.multisampleResolvesAcrossSegments(render, System.out::println)));
		if (messenger == null) {
			VkDeviceSmoke.check("R6.5 the cost of a draw, the vkCmd* functions critical then normal", () -> VkPassChecks.drawCost(instance, gpu));
		} else {
			VkDeviceSmoke.check("R6.5 0 validation message (synchronization included) from the draws", () -> {
				final List<String> found = VkDeviceSmoke.unexpected(messenger, from);
				VkDeviceSmoke.require(found.isEmpty(), found.size() + " messages: " + found);
			});
		}
	}

	static int rgba(final int r, final int g, final int b, final int a) {
		return r << 24 | g << 16 | b << 8 | a;
	}

	private static Uri data(final String path) {
		return new Uri("DATA", path, "gale");
	}

	static Programs programs(final VkRenderDevice render) {
		final ShaderProgram color = render.loadProgram(VkPassChecks.data("apicheck/native/color.vert"), VkPassChecks.data("apicheck/native/color.frag"));
		final ShaderProgram textured = render.loadProgram(VkPassChecks.data("apicheck/native/textured.vert"),
				VkPassChecks.data("apicheck/native/textured.frag"));
		final RasterState backCulled = new RasterState(CullMode.BACK, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f);
		final Pipeline colorPipeline = render.pipeline(new PipelineState(color, VkPassChecks.COLOR, Topology.TRIANGLES, backCulled, DepthState.OFF,
				BlendState.OPAQUE), "color");
		final Pipeline texturedPipeline = render.pipeline(new PipelineState(textured, VkPassChecks.TEXTURED, Topology.TRIANGLES, backCulled, DepthState.OFF,
				BlendState.OPAQUE), "textured");
		final UniformData push = UniformData.forPushConstants(color.reflection().pushConstants());
		push.set(color.uniform("in_depthMap"), 1f, 0f);
		final UniformData texturedPush = UniformData.forPushConstants(textured.reflection().pushConstants());
		texturedPush.set(textured.uniform("in_depthMap"), 1f, 0f);
		return new Programs(color, textured, colorPipeline, texturedPipeline, push, texturedPush);
	}

	static UniformData tint(final ShaderProgram color, final float r, final float g, final float b) {
		final UniformData tint = UniformData.forBinding(2, color.reflection().set(2).binding(0));
		tint.set(color.uniform("in_tint"), r, g, b, 1f);
		return tint;
	}

	static TransientSlice floats(final Frame frame, final float... values) {
		final TransientSlice slice = frame.transientVertices((long) values.length * Float.BYTES);
		for (int i = 0; i < values.length; i++) {
			slice.memory().setAtIndex(ValueLayout.JAVA_FLOAT, i, values[i]);
		}
		return slice;
	}

	static TransientSlice colour(final Frame frame, final int rgba) {
		final TransientSlice slice = frame.transientVertices(4);
		slice.memory().set(ValueLayout.JAVA_BYTE, 0, (byte) (rgba >>> 24));
		slice.memory().set(ValueLayout.JAVA_BYTE, 1, (byte) (rgba >>> 16));
		slice.memory().set(ValueLayout.JAVA_BYTE, 2, (byte) (rgba >>> 8));
		slice.memory().set(ValueLayout.JAVA_BYTE, 3, (byte) rgba);
		return slice;
	}

	/**
	 * The draws of the first check, in a pass of {@code width} x {@code height}: red, the bottom-left quarter (two triangles,
	 * counter-clockwise); green, the top-right quarter drawn clockwise (culled); blue, the whole viewport indexed in UINT16 into
	 * the bottom-right quarter, scissored to its left half; yellow, the cleared top-right 16 x 16 corner; white, the top-left
	 * quarter, UINT32 indices with a base vertex of 4.
	 */
	private static void drawScene(final Frame frame, final RenderPassEncoder pass, final Programs programs, final int width, final int height) {
		pass.setPipeline(programs.colorPipeline());
		pass.setDrawUniforms(VkPassChecks.tint(programs.color(), 1f, 1f, 1f));
		pass.pushConstants(programs.push());
		pass.setVertexBuffer(0, VkPassChecks.floats(frame, -1, -1, 0, 0, -1, 0, 0, 0, 0, -1, -1, 0, 0, 0, 0, -1, 0, 0));
		pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.RED));
		pass.draw(6, 0);
		pass.setVertexBuffer(0, VkPassChecks.floats(frame, 0, 0, 0, 0, 1, 0, 1, 1, 0, 0, 0, 0, 1, 1, 0, 1, 0, 0));
		pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.GREEN));
		pass.draw(6, 0);
		pass.setViewport(new PixelRect(width / 2, 0, width / 2, height / 2));
		pass.setScissor(new PixelRect(width / 2, 0, width / 4, height / 2));
		pass.setVertexBuffer(0, VkPassChecks.floats(frame, VkPassChecks.QUAD));
		pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.BLUE));
		final TransientSlice shorts = frame.transientIndices(12);
		final short[] quad = { 0, 1, 2, 0, 2, 3 };
		for (int i = 0; i < quad.length; i++) {
			shorts.memory().setAtIndex(ValueLayout.JAVA_SHORT, i, quad[i]);
		}
		pass.setIndexBuffer(shorts, IndexType.UINT16);
		pass.drawIndexed(6, 0, 0);
		pass.setViewport(new PixelRect(0, 0, width, height));
		pass.setScissor(new PixelRect(0, 0, width, height));
		pass.clearColor(new PixelRect(width - 16, height - 16, 16, 16), 0, new Color(1f, 1f, 0f, 1f));
		pass.setViewport(new PixelRect(0, height / 2, width / 2, height / 2));
		final float[] shifted = new float[24];
		for (int i = 0; i < 12; i++) {
			shifted[i] = 5f; // four vertices the base vertex skips
		}
		System.arraycopy(VkPassChecks.QUAD, 0, shifted, 12, 12);
		pass.setVertexBuffer(0, VkPassChecks.floats(frame, shifted));
		pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.WHITE));
		final TransientSlice ints = frame.transientIndices(24);
		for (int i = 0; i < quad.length; i++) {
			ints.memory().setAtIndex(ValueLayout.JAVA_INT, i, quad[i]);
		}
		pass.setIndexBuffer(ints, IndexType.UINT32);
		pass.drawIndexed(6, 0, 4);
	}

	/** The colour of a pixel of the first check, x and y from the bottom-left corner. */
	private static int expectedScene(final int x, final int y, final int width, final int height) {
		if (x < width / 2 && y < height / 2) {
			return VkPassChecks.RED;
		}
		if (x < width / 2) {
			return VkPassChecks.WHITE;
		}
		if (y < height / 2) {
			return x < width / 2 + width / 4 ? VkPassChecks.BLUE : VkPassChecks.BLACK;
		}
		return x >= width - 16 && y >= height - 16 ? VkPassChecks.YELLOW : VkPassChecks.BLACK;
	}

	@FunctionalInterface
	interface Expected {
		int at(final int x, final int y);
	}

	/** Compare pixels read back (RGBA8, rows top-down) to what is expected at (x, y) from the bottom-left corner. */
	static void requirePixels(final String what, final PixelData pixels, final int width, final int height, final Expected expected) {
		VkDeviceSmoke.require(pixels != null, what + ": not delivered");
		VkDeviceSmoke.require(pixels.width() == width && pixels.height() == height && pixels.format() == TextureFormat.RGBA8,
				what + ": " + pixels.width() + "x" + pixels.height() + " " + pixels.format());
		int wrong = 0;
		String first = null;
		for (int row = 0; row < height; row++) {
			final int y = height - 1 - row;
			for (int x = 0; x < width; x++) {
				final int at = (row * width + x) * 4;
				final int read = (pixels.data()[at] & 0xFF) << 24 | (pixels.data()[at + 1] & 0xFF) << 16 | (pixels.data()[at + 2] & 0xFF) << 8
						| pixels.data()[at + 3] & 0xFF;
				final int wanted = expected.at(x, y);
				if (read != wanted) {
					if (first == null) {
						first = String.format("(%d, %d) is %08x, %08x expected", x, y, read, wanted);
					}
					wrong++;
				}
			}
		}
		VkDeviceSmoke.require(wrong == 0, what + ": " + wrong + " pixels differ, first " + first);
	}

	private static void drawsReadBack(final VkRenderDevice render, final boolean ahead) {
		final Programs programs = VkPassChecks.programs(render);
		final PassFormats onWindow = new PassFormats(List.of(VkRenderDevice.WINDOW_FORMAT), TextureFormat.DEPTH24,
				render.capabilities().closestSupportedSamples(VkRenderDevice.WINDOW_SAMPLES));
		if (ahead) {
			for (final Pipeline pipeline : List.of(programs.colorPipeline(), programs.texturedPipeline())) {
				render.prepare(pipeline, new PassFormats(List.of(TextureFormat.RGBA8), null, 1));
				render.prepare(pipeline, onWindow);
			}
		}
		final GpuTexture target = render.createTexture(new TextureDesc("draws", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
		final AtomicReference<PixelData> captured = new AtomicReference<>();
		final Frame frame = render.beginFrame();
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("off screen", List.of(new ColorAttachment(TextureView.of(target),
				LoadOp.CLEAR, StoreOp.STORE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
			VkPassChecks.drawScene(frame, pass, programs, 64, 64);
		}
		final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 64, 64));
		final WindowTarget window = frame.window();
		final RenderPassDesc windowPass = new RenderPassDesc("window", List.of(new ColorAttachment(window.color(), LoadOp.CLEAR, StoreOp.STORE,
				new Color(0f, 0f, 0f, 1f), null)), new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, null, null), null);
		VkDeviceSmoke.require(onWindow.equals(PassFormats.of(window)) && onWindow.equals(PassFormats.of(windowPass)),
				"the formats of the window: " + PassFormats.of(window) + ", of a pass on it: " + PassFormats.of(windowPass));
		try (RenderPassEncoder pass = frame.encoder().beginPass(windowPass)) {
			VkPassChecks.drawScene(frame, pass, programs, VkPassChecks.WIDTH, VkPassChecks.HEIGHT);
		}
		frame.captureWindow(captured::set);
		frame.close();
		VkPassChecks.requirePixels("the off-screen target", ticket.await(), 64, 64, (x, y) -> VkPassChecks.expectedScene(x, y, 64, 64));
		render.beginFrame().close();
		VkPassChecks.requirePixels("the window", captured.get(), VkPassChecks.WIDTH, VkPassChecks.HEIGHT,
				(x, y) -> VkPassChecks.expectedScene(x, y, VkPassChecks.WIDTH, VkPassChecks.HEIGHT));
		System.out.println("  off-screen 64x64 and window " + VkPassChecks.WIDTH + "x" + VkPassChecks.HEIGHT + " x" + window.samples()
				+ ": every pixel; " + ((VkFrame) frame).ringBlocks().copies() + " block copies to the ring, " + ((VkFrame) frame).ringBlocks().reuses() + " reuses");
		// the scene draws with one pipeline, in two layouts
		VkDeviceSmoke.require(render.pipelines().compiled() == 2 && render.pipelines().ahead() == (ahead ? 2 : 0),
				render.pipelines().compiled() + " pipelines, " + render.pipelines().ahead() + " of them made ahead");
		render.destroyLater(target);
		render.destroyLater(programs.colorPipeline());
		render.destroyLater(programs.texturedPipeline());
		render.destroyLater(programs.color());
		render.destroyLater(programs.textured());
	}

	private static void sets(final VkRenderDevice render) {
		final Programs programs = VkPassChecks.programs(render);
		final ResourceSet ringSet = render.createResourceSet(programs.color().reflection().set(2), List.of(new ResourceBinding.Ring(0)));
		final GpuTexture texture = render.createTexture(new TextureDesc("cyan", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 2, 2, 1, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment pixels = arena.allocate(16);
			for (int i = 0; i < 4; i++) {
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L, (byte) 0);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 1, (byte) 255);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 2, (byte) 255);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 3, (byte) 255);
			}
			render.upload(texture, new TextureRegion(0, 0, 2, 2, 0, 0), pixels);
		}
		final ResourceSet textureSet = render.createResourceSet(programs.textured().reflection().set(1),
				List.of(new ResourceBinding.Textures(0, List.of(texture), render.sampler(SamplerDesc.NEAREST_CLAMP))));
		final VulkanResourceSet ring = (VulkanResourceSet) ringSet;
		VkDeviceSmoke.require(ring.hasRingBlock() && ring.variantCount() == 0 && !((VulkanResourceSet) textureSet).hasRingBlock(),
				"a ring-block set has its sets at its first draw, a texture set at once");
		final GpuTexture target = render.createTexture(new TextureDesc("sets", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 80, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC)));
		final UniformData setTint = VkPassChecks.tint(programs.color(), 1f, 0f, 0f);
		final UniformData drawTint = VkPassChecks.tint(programs.color(), 1f, 0f, 1f);
		final Frame frame = render.beginFrame();
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("sets", List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR,
				StoreOp.STORE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
			final TransientSlice quad = VkPassChecks.floats(frame, VkPassChecks.QUAD);
			final VkRing frameRing = render.frameRing();
			final long generation = frameRing.generation();
			final TransientSlice white = VkPassChecks.colour(frame, VkPassChecks.WHITE);
			final TransientSlice indices = frame.transientIndices(12);
			final short[] order = { 0, 1, 2, 0, 2, 3 };
			for (int i = 0; i < order.length; i++) {
				indices.memory().setAtIndex(ValueLayout.JAVA_SHORT, i, order[i]);
			}
			// column 0: the ring-block set, red
			pass.setViewport(new PixelRect(0, 0, 16, 16));
			pass.setPipeline(programs.colorPipeline());
			pass.bindSet(2, ringSet, setTint);
			pass.pushConstants(programs.push());
			pass.setVertexBuffer(0, quad);
			pass.setVertexBuffer(1, white);
			pass.setIndexBuffer(indices, IndexType.UINT16);
			pass.drawIndexed(6, 0, 0);
			// column 1: the Draw block alone, magenta
			pass.setViewport(new PixelRect(16, 0, 16, 16));
			pass.setDrawUniforms(drawTint);
			pass.drawIndexed(6, 0, 0);
			// the ring grows in the frame: the blocks copied from now on are in a new buffer
			frame.transientUniforms(3 * VkPassChecks.MIB);
			frame.transientUniforms(3 * VkPassChecks.MIB);
			VkDeviceSmoke.require(frameRing.generation() == generation + 1, "the frame ring did not grow");
			// column 2: the ring-block set again, green: its variant for the new buffer
			setTint.set(programs.color().uniform("in_tint"), 0f, 1f, 0f, 1f);
			pass.setViewport(new PixelRect(32, 0, 16, 16));
			pass.bindSet(2, ringSet, setTint);
			pass.drawIndexed(6, 0, 0);
			VkDeviceSmoke.require(ring.variantCount() == 2, ring.variantCount() + " variants, 2 expected (one per ring buffer)");
			// column 3: a pipeline of another layout (set 1, no set 2), the durable texture set, cyan
			pass.setViewport(new PixelRect(48, 0, 16, 16));
			pass.setPipeline(programs.texturedPipeline());
			pass.bindSet(1, textureSet);
			pass.pushConstants(programs.texturedPush());
			pass.setVertexBuffer(0, VkPassChecks.floats(frame, -1, -1, 0, 0, 0, 1, -1, 0, 1, 0, 1, 1, 0, 1, 1, -1, 1, 0, 0, 1));
			pass.drawIndexed(6, 0, 0);
			// column 4: back to the colour program, the Draw block alone in the new buffer, blue (set 2 bound again)
			drawTint.set(programs.color().uniform("in_tint"), 0f, 0f, 1f, 1f);
			pass.setViewport(new PixelRect(64, 0, 16, 16));
			pass.setPipeline(programs.colorPipeline());
			pass.setDrawUniforms(drawTint);
			pass.pushConstants(programs.push());
			pass.setVertexBuffer(0, quad);
			pass.drawIndexed(6, 0, 0);
		}
		final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 80, 16));
		frame.close();
		final int[] columns = { VkPassChecks.RED, VkPassChecks.MAGENTA, VkPassChecks.GREEN, VkPassChecks.CYAN, VkPassChecks.BLUE };
		VkPassChecks.requirePixels("five columns", ticket.await(), 80, 16, (x, y) -> columns[x / 16]);
		final VkDescriptors descriptors = render.descriptors();
		VkDeviceSmoke.require(descriptors.drawSetCount() == 2 && descriptors.liveSets() == 5,
				descriptors.drawSetCount() + " Draw sets and " + descriptors.liveSets() + " sets, 2 and 5 expected (1 durable, 2 variants, 2 Draw)");
		// the ring set is still alive: the beginFrame that destroys the old ring buffer frees its variant for it (not the next draw)
		render.beginFrame().close();
		render.beginFrame().close();
		VkDeviceSmoke.require(ring.variantCount() == 1 && descriptors.drawSetCount() == 1 && descriptors.liveSets() == 3,
				ring.variantCount() + " variants, " + descriptors.drawSetCount() + " Draw sets and " + descriptors.liveSets()
						+ " sets once the old ring buffer is destroyed, 1, 1 and 3 expected (1 durable, 1 variant, 1 Draw)");
		render.destroyLater(ringSet);
		render.destroyLater(textureSet);
		render.beginFrame().close();
		VkDeviceSmoke.require(descriptors.liveSets() == 3 && descriptors.ringSetCount() == 1, "sets freed one frame after their destroyLater");
		render.beginFrame().close();
		VkDeviceSmoke.require(descriptors.drawSetCount() == 1 && descriptors.liveSets() == 1, descriptors.drawSetCount() + " Draw sets and "
				+ descriptors.liveSets() + " sets two frames later, 1 and 1 expected (the Draw set of the old ring buffer freed with it)");
		VkDeviceSmoke.require(descriptors.ringSetCount() == 0, "the released ring set is still held by the descriptors");
		System.out.println("  " + descriptors.poolCount() + " descriptor pool, sets per ring buffer freed with it");
		render.destroyLater(texture);
		render.destroyLater(target);
	}

	/**
	 * What ewol's text, shape, text does (lot R4.2f): the text binds its atlas in set 1, the shape (set 1 empty, set 2 the Draw block)
	 * binds a set 2 with a layout whose set 1 differs, which disturbs the atlas, and the text that follows binds the same set 1 again,
	 * which the pass must not take for already bound. Cyan, red, cyan; without the fix of the pass the validation layer reports
	 * VUID-vkCmdDrawIndexed-None-08600 on the third draw (the check of the validation messages at the end of the run fails), which the check of validation messages of the run turns into a failure.
	 */
	private static void aSetDisturbedByAnotherLayoutIsBoundAgain(final VkRenderDevice render) {
		final Programs programs = VkPassChecks.programs(render);
		final GpuTexture texture = render.createTexture(new TextureDesc("cyan", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 2, 2, 1, 1, 1,
				EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST)));
		try (Arena arena = Arena.ofConfined()) {
			final MemorySegment pixels = arena.allocate(16);
			for (int i = 0; i < 4; i++) {
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L, (byte) 0);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 1, (byte) 255);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 2, (byte) 255);
				pixels.set(ValueLayout.JAVA_BYTE, i * 4L + 3, (byte) 255);
			}
			render.upload(texture, new TextureRegion(0, 0, 2, 2, 0, 0), pixels);
		}
		final ResourceSet textureSet = render.createResourceSet(programs.textured().reflection().set(1),
				List.of(new ResourceBinding.Textures(0, List.of(texture), render.sampler(SamplerDesc.NEAREST_CLAMP))));
		final GpuTexture target = render.createTexture(new TextureDesc("disturbed", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 48, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.TRANSFER_SRC)));
		final UniformData drawTint = VkPassChecks.tint(programs.color(), 1f, 0f, 0f);
		final Frame frame = render.beginFrame();
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("disturbed", List.of(new ColorAttachment(TextureView.of(target),
				LoadOp.CLEAR, StoreOp.STORE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
			final TransientSlice quad = VkPassChecks.floats(frame, VkPassChecks.QUAD);
			final TransientSlice white = VkPassChecks.colour(frame, VkPassChecks.WHITE);
			final TransientSlice indices = frame.transientIndices(12);
			final short[] order = { 0, 1, 2, 0, 2, 3 };
			for (int i = 0; i < order.length; i++) {
				indices.memory().setAtIndex(ValueLayout.JAVA_SHORT, i, order[i]);
			}
			final TransientSlice uv = VkPassChecks.floats(frame, -1, -1, 0, 0, 0, 1, -1, 0, 1, 0, 1, 1, 0, 1, 1, -1, 1, 0, 0, 1);
			pass.setIndexBuffer(indices, IndexType.UINT16);
			for (int column = 0; column < 3; column++) {
				pass.setViewport(new PixelRect(column * 16, 0, 16, 16));
				if (column == 1) {
					// the shape: set 1 empty, set 2 the Draw block
					pass.setPipeline(programs.colorPipeline());
					pass.setDrawUniforms(drawTint);
					pass.pushConstants(programs.push());
					pass.setVertexBuffer(0, quad);
					pass.setVertexBuffer(1, white);
				} else {
					// the text: the atlas in set 1, bound at each draw
					pass.setPipeline(programs.texturedPipeline());
					pass.bindSet(1, textureSet);
					pass.pushConstants(programs.texturedPush());
					pass.setVertexBuffer(0, uv);
				}
				pass.drawIndexed(6, 0, 0);
			}
		}
		final ReadbackTicket ticket = frame.encoder().readback(TextureView.of(target), new PixelRect(0, 0, 48, 16));
		frame.close();
		final int[] columns = { VkPassChecks.CYAN, VkPassChecks.RED, VkPassChecks.CYAN };
		VkPassChecks.requirePixels("cyan, red, cyan", ticket.await(), 48, 16, (x, y) -> columns[x / 16]);
		render.destroyLater(textureSet);
		render.destroyLater(texture);
		render.destroyLater(target);
	}

	private static void madeAndDestroyedInFrame(final VkRenderDevice render) {
		final Frame frame = render.beginFrame();
		final GpuTexture cleared = render.createTexture(new TextureDesc("cleared and destroyed", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED)));
		final GpuTexture loaded = render.createTexture(new TextureDesc("loaded and destroyed", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 16, 16, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED)));
		final GpuTexture depth = render.createTexture(new TextureDesc("depth loaded and destroyed", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 16, 16, 1, 1,
				1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("clear", List.of(new ColorAttachment(TextureView.of(cleared), LoadOp.CLEAR,
				StoreOp.STORE, new Color(1f, 0f, 0f, 1f), null)), null, null))) {
			// nothing drawn
		}
		try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("load", List.of(new ColorAttachment(TextureView.of(loaded), LoadOp.LOAD,
				StoreOp.STORE, null, null)), new DepthAttachment(TextureView.of(depth), LoadOp.LOAD, StoreOp.STORE, 1f, null, null), null))) {
			// the pass relies on the resting layout the uploads of the frame give the new textures
		}
		render.destroyLater(cleared);
		render.destroyLater(loaded);
		render.destroyLater(depth);
		frame.close();
		render.beginFrame().close();
		render.beginFrame().close();
		VkDeviceSmoke.require(cleared.isDestroyed() && render.pendingDestroyCount() == 0, "the textures are not destroyed two frames later");
	}

	/** Nanoseconds per draw of three loops: push constants changed then a draw, a draw alone, vkCmdDraw alone. */
	private static long[] measure(final VkRenderDevice render) {
		final Programs programs = VkPassChecks.programs(render);
		final GpuTexture target = render.createTexture(new TextureDesc("cost", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 1,
				EnumSet.of(TextureUsage.COLOR_TARGET)));
		final long[] best = { Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE };
		for (int round = 0; round < 3; round++) {
			final Frame frame = render.beginFrame();
			try (RenderPassEncoder pass = frame.encoder().beginPass(new RenderPassDesc("cost", List.of(new ColorAttachment(TextureView.of(target), LoadOp.CLEAR,
					StoreOp.DONT_CARE, new Color(0f, 0f, 0f, 1f), null)), null, null))) {
				pass.setPipeline(programs.colorPipeline());
				pass.setDrawUniforms(VkPassChecks.tint(programs.color(), 1f, 1f, 1f));
				pass.pushConstants(programs.push());
				pass.setVertexBuffer(0, VkPassChecks.floats(frame, -1, -1, 0, -0.9f, -1, 0, -0.9f, -0.9f, 0));
				pass.setVertexBuffer(1, VkPassChecks.colour(frame, VkPassChecks.WHITE));
				pass.draw(3, 0);
				long start = System.nanoTime();
				for (int i = 0; i < VkPassChecks.DRAWS; i++) {
					programs.push().set(programs.color().uniform("in_depthMap"), 1f, i * 1e-9f);
					pass.pushConstants(programs.push());
					pass.draw(3, 0);
				}
				best[0] = Math.min(best[0], (System.nanoTime() - start) / VkPassChecks.DRAWS);
				start = System.nanoTime();
				for (int i = 0; i < VkPassChecks.DRAWS; i++) {
					pass.draw(3, 0);
				}
				best[1] = Math.min(best[1], (System.nanoTime() - start) / VkPassChecks.DRAWS);
				final VkDeviceFunctions vk = render.raw().functions();
				final MemorySegment commands = ((VkFrame) frame).commands();
				start = System.nanoTime();
				for (int i = 0; i < VkPassChecks.DRAWS; i++) {
					vk.vkCmdDraw(commands, 3, 1, 0, 0);
				}
				best[2] = Math.min(best[2], (System.nanoTime() - start) / VkPassChecks.DRAWS);
			}
			frame.close();
		}
		render.destroyLater(target);
		return best;
	}

	private static void drawCost(final VulkanInstance instance, final GpuInfo gpu) throws Exception {
		final long[][] costs = { { Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE }, { Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE } };
		// alternated, twice each: the first runs warm the JIT up
		for (int round = 0; round < 4; round++) {
			final int kind = round % 2;
			VkPassChecks.onDevice(instance, gpu, kind == 0, render -> {
				final long[] measured = VkPassChecks.measure(render);
				for (int i = 0; i < measured.length; i++) {
					costs[kind][i] = Math.min(costs[kind][i], measured[i]);
				}
			});
		}
		System.out.println("  ns per draw (" + VkPassChecks.DRAWS + " draws, best of 6; lavapipe records into its own list): push constants + draw "
				+ costs[0][0] + " critical / " + costs[1][0] + " normal; draw alone " + costs[0][1] + " / " + costs[1][1] + "; vkCmdDraw alone " + costs[0][2] + " / "
				+ costs[1][2]);
	}
}
