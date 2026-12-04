package org.atriasoft.gale.test.apicheck;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2i;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.backend3d.BlendFactor;
import org.atriasoft.gale.backend3d.CompareFunc;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.OpenGL.ClearFlag;
import org.atriasoft.gale.backend3d.OpenGL.Flag;
import org.atriasoft.gale.backend3d.OpenGL.RenderMode;
import org.atriasoft.gale.backend3d.OpenGL.Usage;
import org.atriasoft.gale.backend3d.VertexArray;
import org.atriasoft.gale.render.BlendState;
import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.ColorAttachment;
import org.atriasoft.gale.render.CommandEncoder;
import org.atriasoft.gale.render.CullMode;
import org.atriasoft.gale.render.DepthAttachment;
import org.atriasoft.gale.render.DepthBias;
import org.atriasoft.gale.render.DepthResolve;
import org.atriasoft.gale.render.DepthState;
import org.atriasoft.gale.render.Frame;
import org.atriasoft.gale.render.FrontFace;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.IndexType;
import org.atriasoft.gale.render.LoadOp;
import org.atriasoft.gale.render.Pipeline;
import org.atriasoft.gale.render.PipelineState;
import org.atriasoft.gale.render.PixelData;
import org.atriasoft.gale.render.PixelRect;
import org.atriasoft.gale.render.PolygonMode;
import org.atriasoft.gale.render.RasterState;
import org.atriasoft.gale.render.ReadbackTicket;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.RenderPassDesc;
import org.atriasoft.gale.render.RenderPassEncoder;
import org.atriasoft.gale.render.ResourceBinding;
import org.atriasoft.gale.render.ResourceSet;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.SetLayout;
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
import org.atriasoft.gale.render.UniformRef;
import org.atriasoft.gale.render.VertexAttribute;
import org.atriasoft.gale.render.VertexBinding;
import org.atriasoft.gale.render.VertexFormat;
import org.atriasoft.gale.render.VertexLayout;
import org.atriasoft.gale.render.WindowTarget;
import org.atriasoft.gale.render.gl.GlDevice;
import org.atriasoft.gale.render.gl.GlInterop;
import org.atriasoft.gale.render.gl.GlStateCache;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;

/**
 * Not a unit test: draws the same grid of features twice in one window, once through the facade
 * ({@code backend3d.OpenGL}) and once through the render API on the OpenGL device, and requires the two pictures to be
 * equal to the pixel (run it under Xvfb with the software OpenGL of Mesa, see {@code tools/render-api-check.sh}). It drives
 * its own frames: the facade grid, two frames of the API, the facade grid again (the state the API left must have been
 * handed back). Ten cells of 64x64 pixels, bottom row first:
 * <ol start="0">
 * <li>ring and depth: vertices and indices of the frame ring, an indexed draw with a base vertex, depth LESS;</li>
 * <li>constant blending: CONSTANT_ALPHA with a blend constant; the API draws this cell last, its background with a pipeline
 * that draws as an opaque one but leaves in OpenGL a depth function, mask, bias and line width the facade set otherwise;</li>
 * <li>depth bias: a coplanar rectangle pulled in front;</li>
 * <li>wireframe: PolygonMode.LINE;</li>
 * <li>scissor and the clear of a rectangle, then alpha blending;</li>
 * <li>MSAA: an offscreen 4-sample pass resolved (colour and depth), the colour shown;</li>
 * <li>a depth-only pass sampled through a sampler2DShadow;</li>
 * <li>a facade draw inside a pass of the API, then a draw of the API behind it (the facade's rectangle shows only with its
 * own clip convention and depth mask);</li>
 * <li>the native sample shader litShadow: View and Draw blocks from the ring, a Material buffer, push constants, a 2D, a
 * cube and an array texture, twelve shadow samplers (the facade compiles its GL output and binds the same by hand);</li>
 * <li>the resolved depth of cell 5, in grey.</li>
 * </ol>
 * The facade sets its depth function, polygon offset and line width once, before its first grid: its second grid
 * shows them only if the API gave them back. The readback of the resolved colour must equal cell 5 of the window. Writes {@code facade.png}, {@code api.png} and
 * {@code api.rgba} (raw RGBA, rows top-down) in the folder given as argument; prints one line per check and exits with 0
 * when all passed.
 */
public final class RenderApiCheck {
	static final int CELL = 64;
	static final int COLUMNS = 5;
	static final int WIDTH = RenderApiCheck.CELL * RenderApiCheck.COLUMNS;
	/** A transient request above the 4 MiB region of the ring of a frame: the frame that asks makes it grow. */
	static final long RING_GROWTH_BYTES = 5L << 20;
	static final int HEIGHT = RenderApiCheck.CELL * 2;
	private static final AtomicInteger FAILURES = new AtomicInteger();
	private static final float[] RED = { 1f, 0f, 0f, 1f };
	private static final float[] GREEN = { 0f, 1f, 0f, 1f };
	private static final float[] BLUE = { 0f, 0f, 1f, 1f };
	private static final float[] YELLOW = { 1f, 1f, 0f, 1f };
	private static final float[] MAGENTA_HALF = { 1f, 0f, 1f, 0.5f };
	private static final float[] GRAY = { 0.5f, 0.5f, 0.5f, 1f };
	private static final float[] WHITE = { 1f, 1f, 1f, 1f };
	private static final float[] ORANGE = { 1f, 0.5f, 0f, 1f };
	private static final float[] PURPLE = { 0.5f, 0f, 1f, 1f };
	private static final Color CLEAR = new Color(0f, 0f, 0f, 1f);
	private static final Color MSAA_CLEAR = new Color(0f, 0f, 0.25f, 1f);
	private static final Color CYAN = new Color(0f, 1f, 1f, 1f);
	/**
	 * The alpha of the window in cell 4 where the half transparent rectangle is blended (ALPHA: source alpha over one minus source
	 * alpha, on alpha too) onto the window's cleared alpha of 1: 0.5 * 0.5 + 1 * (1 - 0.5) = 0.75, as a byte.
	 */
	static final int C4_BLENDED_ALPHA = Math.round((RenderApiCheck.MAGENTA_HALF[3] * RenderApiCheck.MAGENTA_HALF[3]
			+ (1f - RenderApiCheck.MAGENTA_HALF[3])) * 255f);
	/** The blend constant of cell 1: only its alpha is used. */
	private static final float CONSTANT_ALPHA = 0.5f;
	/** Depth bias of cell 2, in units of the depth buffer: towards the viewer. */
	private static final float BIAS_UNITS = -4f;
	private static final float SHADOW_REFERENCE = 0.5f;

	private RenderApiCheck() {
	}

	public static void main(final String[] args) throws Exception {
		final Path out = Path.of(args.length > 0 ? args[0] : "target/render-api-check");
		Files.createDirectories(out);
		final JFrame frame = new JFrame("render api check");
		final GLData data = new GLData();
		// the window of the game: 4 samples (as render.gl.GlAwtSurface)
		data.samples = 4;
		final AWTGLCanvas canvas = new AWTGLCanvas(data) {
			private boolean done;

			@Override
			public void initGL() {
				GL.createCapabilities();
			}

			@Override
			public void paintGL() {
				if (this.done) {
					return;
				}
				this.done = true;
				try {
					if (getWidth() != RenderApiCheck.WIDTH || getHeight() != RenderApiCheck.HEIGHT) {
						throw new IllegalStateException("the window is " + getWidth() + "x" + getHeight());
					}
					run(out);
				} catch (final Throwable t) {
					FAILURES.incrementAndGet();
					t.printStackTrace(System.out);
				}
				System.out.println(FAILURES.get() == 0 ? "render-api-check: PASS" : "render-api-check: FAIL");
				System.out.flush();
				Runtime.getRuntime().halt(FAILURES.get() == 0 ? 0 : 1);
			}
		};
		SwingUtilities.invokeAndWait(() -> {
			frame.setLayout(new BorderLayout());
			canvas.setPreferredSize(new Dimension(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT));
			frame.add(canvas, BorderLayout.CENTER);
			frame.setResizable(false);
			frame.pack();
			frame.setVisible(true);
		});
		SwingUtilities.invokeLater(canvas::render);
		Thread.sleep(120000);
		System.out.println("FAIL timeout");
		Runtime.getRuntime().halt(1);
	}

	private static void check(final String name, final boolean passed, final String detail) {
		if (passed) {
			System.out.println("PASS " + name);
		} else {
			FAILURES.incrementAndGet();
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	private static void run(final Path out) throws IOException {
		Uri.addLibrary("gale", Gale.class, "/resources/gale/");
		OpenGL.threadHasContext();
		try (GlDevice device = new GlDevice()) {
			device.setWindowSize(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT);
			final Scene scene = new Scene(device);
			final FacadeGrid facade = new FacadeGrid(scene);
			final ApiGrid api = new ApiGrid(scene, device, true, false);
			// the facade sets these once and relies on them afterwards, as legacy code does
			OpenGL.lock();
			OpenGL.depthFunc(CompareFunc.LESS);
			OpenGL.blendFunc(BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA);
			OpenGL.lineWidth(1f);
			OpenGL.polygonOffset(0f, RenderApiCheck.BIAS_UNITS);
			facade.draw();
			final int[] facadeFirst = RenderApiCheck.readWindow();
			final int[] apiFirst = api.frame();
			final int[] apiSecond = api.frame();
			// frames 3 and 4 wait for the fence of the frame two before and write its region of the ring again; frame 5 asks for
			// more than a region holds, so the ring grows (a new buffer, the old one retired); frame 6 runs on the new buffer
			final int[] apiThird = api.frame();
			final int[] apiFourth = api.frame();
			final String ringBefore = api.ringBuffer;
			final int[] apiFifth = api.frame(RenderApiCheck.RING_GROWTH_BYTES);
			final String ringAfter = api.ringBuffer;
			final int[] apiSixth = api.frame();
			facade.draw();
			final int[] facadeAgain = RenderApiCheck.readWindow();
			RenderApiCheck.write(out.resolve("facade.png"), facadeFirst);
			RenderApiCheck.write(out.resolve("api.png"), apiFirst);
			Files.write(out.resolve("api.rgba"), RenderApiCheck.rgba(apiFirst));
			RenderApiCheck.compare("the API draws the grid of the facade", facadeFirst, apiFirst, out.resolve("diff-facade-api.png"));
			RenderApiCheck.compare("a second frame of the API draws the same", apiFirst, apiSecond, out.resolve("diff-api-api.png"));
			RenderApiCheck.compare("a third frame of the API (fence of frame 1 waited for, its ring region reused) draws the same", apiFirst,
					apiThird, out.resolve("diff-api-3.png"));
			RenderApiCheck.compare("a fourth frame of the API (fence of frame 2 waited for, its ring region reused) draws the same", apiFirst,
					apiFourth, out.resolve("diff-api-4.png"));
			RenderApiCheck.compare("the frame that grows the ring draws the same", apiFirst, apiFifth, out.resolve("diff-api-5.png"));
			RenderApiCheck.compare("a frame on the grown ring draws the same", apiFirst, apiSixth, out.resolve("diff-api-6.png"));
			check("the ring grew on the fifth frame", !ringBefore.equals(ringAfter) && ringAfter.equals(api.ringBuffer),
					ringBefore + " then " + ringAfter + " then " + api.ringBuffer);
			check("no more than two frames in flight", device.framesInFlight() <= 2, "framesInFlight " + device.framesInFlight());
			RenderApiCheck.compare("the facade draws the same after the API (its state was handed back)", facadeFirst, facadeAgain,
					out.resolve("diff-facade-facade.png"));
			check("the readback of the resolved colour is cell 5 of the window", api.readbackMatches, api.readbackDetail);
			check("no OpenGL error", GL11.glGetError() == GL11.GL_NO_ERROR, "glGetError");
			for (int cell = 0; cell < 10; cell++) {
				check("cell " + cell + " is not empty", RenderApiCheck.drawn(apiFirst, cell), "only the clear colour");
			}
		}
	}

	/** The window as the facade reads it: ARGB, rows top-down. */
	private static int[] readWindow() {
		final BufferedImage image = OpenGL.readPixels(0, 0, RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT);
		return image.getRGB(0, 0, RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT, null, 0, RenderApiCheck.WIDTH);
	}

	/**
	 * Pixels of the API (RGBA8, rows top-down) as ARGB.
	 * @param pixels the pixels
	 * @return one int per pixel
	 */
	static int[] argb(final PixelData pixels) {
		if (pixels.format() != TextureFormat.RGBA8) {
			throw new IllegalArgumentException("RGBA8 expected, got " + pixels.format());
		}
		final byte[] rgba = pixels.data();
		final int[] argb = new int[pixels.width() * pixels.height()];
		for (int i = 0; i < argb.length; i++) {
			argb[i] = (rgba[i * 4 + 3] & 0xFF) << 24 | (rgba[i * 4] & 0xFF) << 16 | (rgba[i * 4 + 1] & 0xFF) << 8 | rgba[i * 4 + 2] & 0xFF;
		}
		return argb;
	}

	private static byte[] rgba(final int[] argb) {
		final byte[] bytes = new byte[argb.length * 4];
		for (int i = 0; i < argb.length; i++) {
			bytes[i * 4] = (byte) (argb[i] >> 16);
			bytes[i * 4 + 1] = (byte) (argb[i] >> 8);
			bytes[i * 4 + 2] = (byte) argb[i];
			bytes[i * 4 + 3] = (byte) (argb[i] >>> 24);
		}
		return bytes;
	}

	private static void write(final Path file, final int[] argb) throws IOException {
		final BufferedImage image = new BufferedImage(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT, argb, 0, RenderApiCheck.WIDTH);
		ImageIO.write(image, "png", file.toFile());
	}

	private static void compare(final String name, final int[] expected, final int[] actual, final Path diffFile) throws IOException {
		final int[] diff = new int[expected.length];
		int count = 0;
		final List<String> cells = new ArrayList<>();
		for (int i = 0; i < expected.length; i++) {
			if (expected[i] != actual[i]) {
				count++;
				diff[i] = 0xFFFF0000;
				final int x = i % RenderApiCheck.WIDTH;
				final int y = RenderApiCheck.HEIGHT - 1 - i / RenderApiCheck.WIDTH;
				final String cell = "c" + (x / RenderApiCheck.CELL + y / RenderApiCheck.CELL * RenderApiCheck.COLUMNS);
				if (!cells.contains(cell)) {
					cells.add(cell);
				}
			} else {
				diff[i] = 0xFF000000 | (expected[i] & 0xFFFFFF) >> 2 & 0x3F3F3F;
			}
		}
		if (count != 0) {
			RenderApiCheck.write(diffFile, diff);
		}
		Collections.sort(cells);
		check(name + " (" + count + " px differ)", count == 0, count + " px differ in " + cells + ", see " + diffFile);
	}

	private static boolean drawn(final int[] argb, final int cell) {
		final int x0 = cell % RenderApiCheck.COLUMNS * RenderApiCheck.CELL;
		final int y0 = cell / RenderApiCheck.COLUMNS * RenderApiCheck.CELL;
		for (int y = y0; y < y0 + RenderApiCheck.CELL; y++) {
			for (int x = x0; x < x0 + RenderApiCheck.CELL; x++) {
				if ((argb[(RenderApiCheck.HEIGHT - 1 - y) * RenderApiCheck.WIDTH + x] & 0xFFFFFF) != 0) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The rectangle of a cell in the window, bottom-left origin.
	 * @param cell 0 to 9
	 * @return the rectangle
	 */
	static PixelRect cell(final int cell) {
		return new PixelRect(cell % RenderApiCheck.COLUMNS * RenderApiCheck.CELL, cell / RenderApiCheck.COLUMNS * RenderApiCheck.CELL,
				RenderApiCheck.CELL, RenderApiCheck.CELL);
	}

	/** Position (x, y, z) and colour (r, g, b, a) of the six vertices of a rectangle, in the coordinates of a cell. */
	static float[] rect(final float x0, final float y0, final float x1, final float y1, final float z, final float[] color) {
		final float[][] corners = { { x0, y0 }, { x1, y0 }, { x1, y1 }, { x0, y0 }, { x1, y1 }, { x0, y1 } };
		final float[] vertices = new float[6 * 7];
		for (int i = 0; i < 6; i++) {
			vertices[i * 7] = corners[i][0];
			vertices[i * 7 + 1] = corners[i][1];
			vertices[i * 7 + 2] = z;
			System.arraycopy(color, 0, vertices, i * 7 + 3, 4);
		}
		return vertices;
	}

	/** Position (x, y, z) and colour of the four corners of a quad, for an indexed draw (indices 0 1 2 0 2 3). */
	static float[] quad(final float x0, final float y0, final float x1, final float y1, final float z, final float[] color) {
		final float[][] corners = { { x0, y0 }, { x1, y0 }, { x1, y1 }, { x0, y1 } };
		final float[] vertices = new float[4 * 7];
		for (int i = 0; i < 4; i++) {
			vertices[i * 7] = corners[i][0];
			vertices[i * 7 + 1] = corners[i][1];
			vertices[i * 7 + 2] = z;
			System.arraycopy(color, 0, vertices, i * 7 + 3, 4);
		}
		return vertices;
	}

	/** A triangle of one colour. */
	static float[] triangle(final float[] xy, final float z, final float[] color) {
		final float[] vertices = new float[3 * 7];
		for (int i = 0; i < 3; i++) {
			vertices[i * 7] = xy[i * 2];
			vertices[i * 7 + 1] = xy[i * 2 + 1];
			vertices[i * 7 + 2] = z;
			System.arraycopy(color, 0, vertices, i * 7 + 3, 4);
		}
		return vertices;
	}

	/** Position (x, y, z) and texture coordinates of a rectangle covering a cell, texels on pixels. */
	static float[] texturedRect() {
		final float[][] corners = { { -1, -1, 0, 0 }, { 1, -1, 1, 0 }, { 1, 1, 1, 1 }, { -1, -1, 0, 0 }, { 1, 1, 1, 1 }, { -1, 1, 0, 1 } };
		final float[] vertices = new float[6 * 5];
		for (int i = 0; i < 6; i++) {
			vertices[i * 5] = corners[i][0];
			vertices[i * 5 + 1] = corners[i][1];
			vertices[i * 5 + 2] = 0.5f;
			vertices[i * 5 + 3] = corners[i][2];
			vertices[i * 5 + 4] = corners[i][3];
		}
		return vertices;
	}

	/** Position, texture coordinates and normal (towards the viewer) of a rectangle covering a cell, for litShadow. */
	static float[] litRect() {
		final float[][] corners = { { -1, -1, 0, 0 }, { 1, -1, 1, 0 }, { 1, 1, 1, 1 }, { -1, -1, 0, 0 }, { 1, 1, 1, 1 }, { -1, 1, 0, 1 } };
		final float[] vertices = new float[6 * 8];
		for (int i = 0; i < 6; i++) {
			vertices[i * 8] = corners[i][0];
			vertices[i * 8 + 1] = corners[i][1];
			vertices[i * 8 + 2] = RenderApiCheck.SHADOW_REFERENCE;
			vertices[i * 8 + 3] = corners[i][2];
			vertices[i * 8 + 4] = corners[i][3];
			vertices[i * 8 + 5] = 0f;
			vertices[i * 8 + 6] = 0f;
			vertices[i * 8 + 7] = 1f;
		}
		return vertices;
	}

	static float[] concat(final float[]... parts) {
		int length = 0;
		for (final float[] part : parts) {
			length += part.length;
		}
		final float[] all = new float[length];
		int at = 0;
		for (final float[] part : parts) {
			System.arraycopy(part, 0, all, at, part.length);
			at += part.length;
		}
		return all;
	}

	static UniformRef require(final ShaderProgram program, final String name) {
		final UniformRef ref = program.uniform(name);
		if (ref.isAbsent()) {
			throw new IllegalStateException("program '" + program.label() + "' has no uniform " + name);
		}
		return ref;
	}

	/**
	 * What both grids draw: the meshes, the uniform values, and the textures of the device both sides use (the facade
	 * through {@link GlInterop}).
	 */
	static final class Scene {
		static final float[] C0_NEAR = RenderApiCheck.rect(-0.75f, -0.75f, 0.25f, 0.25f, 0.25f, RenderApiCheck.BLUE);
		static final float[] C0_FAR = RenderApiCheck.quad(-0.25f, -0.25f, 0.75f, 0.75f, 0.75f, RenderApiCheck.RED);
		static final float[] C1_BACK = RenderApiCheck.rect(-1f, -1f, 1f, 1f, 0.5f, RenderApiCheck.GRAY);
		static final float[] C1_FRONT = RenderApiCheck.rect(-0.5f, -0.5f, 0.5f, 0.5f, 0.5f, RenderApiCheck.RED);
		static final float[] C2_UNDER = RenderApiCheck.rect(-0.75f, -0.75f, 0.75f, 0.75f, 0.5f, RenderApiCheck.GREEN);
		static final float[] C2_OVER = RenderApiCheck.rect(-0.5f, -1f, 0.5f, 1f, 0.5f, RenderApiCheck.RED);
		// its base is 0.32 px above a pixel boundary (not on it, -0.75): a line exactly between two rows goes to one or the other
		// by the rule of the rasterizer (llvmpipe's GL and lavapipe differ), which the grids are not there to compare
		static final float[] C3_WIRE = RenderApiCheck.triangle(new float[] { -0.75f, -0.74f, 0.75f, -0.74f, 0f, 0.75f }, 0.5f,
				RenderApiCheck.YELLOW);
		static final float[] C4_RECT = RenderApiCheck.rect(-1f, -1f, 1f, 1f, 0.5f, RenderApiCheck.MAGENTA_HALF);
		static final float[] C5_TRIANGLE = RenderApiCheck.triangle(new float[] { -0.8f, -0.7f, 0.9f, -0.3f, -0.2f, 0.85f }, 0.25f,
				RenderApiCheck.WHITE);
		static final float[] C6_CASTERS = RenderApiCheck.concat(RenderApiCheck.rect(-1f, -1f, 0f, 1f, 0.25f, RenderApiCheck.WHITE),
				RenderApiCheck.rect(0f, -1f, 1f, 0f, 0.75f, RenderApiCheck.WHITE));
		// the facade's rectangle is in front and must write its depth: under the clip convention of the API ([0, 1]) its
		// depth (0.25 * 2 - 1) would be clipped away, without its depth mask the API's would cover it
		static final float[] C7_FACADE = RenderApiCheck.rect(-0.75f, -0.75f, 0.25f, 0.25f, 0.25f, RenderApiCheck.ORANGE);
		static final float[] C7_API = RenderApiCheck.rect(-0.25f, -0.25f, 0.75f, 0.75f, 0.5f, RenderApiCheck.PURPLE);
		static final float[] TEXTURED = RenderApiCheck.texturedRect();
		static final float[] LIT = RenderApiCheck.litRect();
		/** Indices of {@link #C0_FAR}, drawn with a base vertex of 6 after {@link #C0_NEAR} in the same buffer. */
		static final short[] C0_INDICES = { 0, 1, 2, 0, 2, 3 };
		static final PixelRect C4_CLEAR = new PixelRect(4 * RenderApiCheck.CELL + 8, 8, 24, 40);
		static final PixelRect C4_SCISSOR = new PixelRect(4 * RenderApiCheck.CELL + 16, 0, 32, RenderApiCheck.CELL);

		final RenderDevice device;
		final Arena arena = Arena.ofAuto();
		final GpuTexture base;
		final GpuTexture environment;
		final GpuTexture atlas;
		final GpuTexture facadeResolvedColor;
		final GpuTexture facadeResolvedDepth;
		final GpuTexture facadeShadow;
		/** The values of the View, Material and Draw blocks of litShadow and its push constants. */
		final ShaderProgram lit;
		final UniformData view;
		final UniformData material;
		final UniformData draw;
		final UniformData push;

		Scene(final RenderDevice device) {
			this.device = device;
			final EnumSet<TextureUsage> sampled = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);
			this.base = device.createTexture(new TextureDesc("base", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 2, 2, 1, 1, 1, sampled));
			device.upload(this.base, new TextureRegion(0, 0, 2, 2, 0, 0), bytes(64, 0, 0, 255, 0, 64, 0, 255, 0, 0, 64, 255, 64, 64, 0, 255));
			this.environment = device.createTexture(new TextureDesc("environment", TextureKind.CUBE, TextureFormat.RGBA8, 1, 1, 6, 1, 1,
					sampled));
			for (int face = 0; face < 6; face++) {
				device.upload(this.environment, new TextureRegion(0, 0, 1, 1, 0, face), bytes(32 * face, 128, 255 - 32 * face, 255));
			}
			this.atlas = device.createTexture(new TextureDesc("atlas", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 1, 1, 3, 1, 1,
					sampled));
			for (int layer = 0; layer < 3; layer++) {
				device.upload(this.atlas, new TextureRegion(0, 0, 1, 1, 0, layer), bytes(0, 32 * layer, 64, 255));
			}
			// the facade's own targets: textures of the device it renders into and samples through GlInterop
			this.facadeResolvedColor = device.createTexture(new TextureDesc("facade.resolved", TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
					RenderApiCheck.CELL, RenderApiCheck.CELL, 1, 1, 1, EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED)));
			this.facadeResolvedDepth = device.createTexture(new TextureDesc("facade.resolvedDepth", TextureKind.TEXTURE_2D,
					TextureFormat.DEPTH24, RenderApiCheck.CELL, RenderApiCheck.CELL, 1, 1, 1,
					EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
			this.facadeShadow = device.createTexture(new TextureDesc("facade.shadow", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24,
					RenderApiCheck.CELL, RenderApiCheck.CELL, 1, 1, 1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
			this.lit = device.loadProgram(new Uri("DATA", "sample/litShadow.vert", "gale"), new Uri("DATA", "sample/litShadow.frag", "gale"));
			this.view = UniformData.forBinding(0, this.lit.reflection().set(0).binding(0));
			this.view.set(RenderApiCheck.require(this.lit, "in_matrixProjection"), Matrix4f.IDENTITY);
			this.view.set(RenderApiCheck.require(this.lit, "in_matrixView"), Matrix4f.IDENTITY);
			this.view.set(RenderApiCheck.require(this.lit, "in_lightSpaceMatrix[0]"), Matrix4f.IDENTITY);
			this.view.set(RenderApiCheck.require(this.lit, "in_cascadeSplits"), 0.25f, 0f, 0f, 0f);
			this.view.set(RenderApiCheck.require(this.lit, "in_cascadeCount"), 1);
			this.material = UniformData.forBinding(1, this.lit.reflection().set(1).binding(3));
			this.material.set(RenderApiCheck.require(this.lit, "in_ambient"), 0.25f, 0.25f, 0.25f, 1f);
			this.material.set(RenderApiCheck.require(this.lit, "in_diffuse"), 1f, 1f, 1f, 1f);
			this.draw = UniformData.forBinding(2, this.lit.reflection().set(2).binding(0));
			this.draw.set(RenderApiCheck.require(this.lit, "in_lights[0].color"), 0.5f, 0.5f, 0.5f);
			this.draw.set(RenderApiCheck.require(this.lit, "in_lights[0].direction"), 0f, 0f, -1f);
			this.draw.set(RenderApiCheck.require(this.lit, "in_lights[0].range"), 1f);
			this.draw.set(RenderApiCheck.require(this.lit, "in_sunCount"), 1);
			this.draw.set(RenderApiCheck.require(this.lit, "in_lightCount"), 0);
			this.push = UniformData.forPushConstants(this.lit.reflection().pushConstants());
			this.push.set(RenderApiCheck.require(this.lit, "in_matrixTransformation"), Matrix4f.IDENTITY);
			this.push.set(RenderApiCheck.require(this.lit, "in_colors"), 1f, 1f, 1f, 1f);
			this.push.set(RenderApiCheck.require(this.lit, "in_weights"), 1f, 0f, 0f, 0f);
		}

		MemorySegment bytes(final int... values) {
			final MemorySegment segment = this.arena.allocate(values.length);
			for (int i = 0; i < values.length; i++) {
				segment.set(ValueLayout.JAVA_BYTE, i, (byte) values[i]);
			}
			return segment;
		}

		MemorySegment floats(final float[] values) {
			final MemorySegment segment = this.arena.allocate((long) values.length * Float.BYTES, 16);
			for (int i = 0; i < values.length; i++) {
				segment.setAtIndex(ValueLayout.JAVA_FLOAT, i, values[i]);
			}
			return segment;
		}

		/** A uniform buffer holding the values of a block as they are now (the facade binds it by hand). */
		GpuBuffer uniformBuffer(final String label, final UniformData data) {
			final MemorySegment bytes = data.data();
			return this.device.createBuffer(new BufferDesc(label, bytes.byteSize(), EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.STATIC),
					bytes);
		}
	}

	/** The grid drawn through the facade: what legacy code does. */
	static final class FacadeGrid {
		private final Scene scene;
		private final FacadeProgram color;
		private final FacadeProgram textured;
		private final FacadeProgram depthView;
		private final FacadeProgram shadowView;
		private final int lit;
		private final VertexArray c0;
		private final VertexArray c1Back;
		private final VertexArray c1Front;
		private final VertexArray c2Under;
		private final VertexArray c2Over;
		private final VertexArray c3;
		private final VertexArray c4;
		private final VertexArray c5;
		private final VertexArray c6;
		private final VertexArray c7Facade;
		private final VertexArray c7Api;
		private final VertexArray texturedRect;
		private final VertexArray litRect;
		private final int msaaFramebuffer;
		private final int resolveFramebuffer;
		private final int shadowFramebuffer;
		private final GpuBuffer viewBuffer;
		private final GpuBuffer materialBuffer;
		private final GpuBuffer drawBuffer;

		FacadeGrid(final Scene scene) {
			this.scene = scene;
			this.color = new FacadeProgram("apicheck/color.vert", "apicheck/color.frag");
			this.textured = new FacadeProgram("apicheck/textured.vert", "apicheck/textured.frag");
			this.depthView = new FacadeProgram("apicheck/textured.vert", "apicheck/depth.frag");
			this.shadowView = new FacadeProgram("apicheck/textured.vert", "apicheck/shadow.frag");
			this.lit = FacadeProgram.link(Uri.getAllDataString(new Uri("DATA", "sample/litShadow.vert.gl", "gale")),
					Uri.getAllDataString(new Uri("DATA", "sample/litShadow.frag.gl", "gale")), "litShadow (facade)");
			this.c0 = colored(RenderApiCheck.concat(Scene.C0_NEAR, Scene.C0_FAR));
			this.c0.setIndices(ints(6, 7, 8, 6, 8, 9), Usage.staticDraw);
			this.c1Back = colored(Scene.C1_BACK);
			this.c1Front = colored(Scene.C1_FRONT);
			this.c2Under = colored(Scene.C2_UNDER);
			this.c2Over = colored(Scene.C2_OVER);
			this.c3 = colored(Scene.C3_WIRE);
			this.c4 = colored(Scene.C4_RECT);
			this.c5 = colored(Scene.C5_TRIANGLE);
			this.c6 = colored(Scene.C6_CASTERS);
			this.c7Facade = colored(Scene.C7_FACADE);
			this.c7Api = colored(Scene.C7_API);
			this.texturedRect = VertexArray.create(this.scene.device, 20, VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(1, 2, 12));
			this.texturedRect.upload(FacadeGrid.floats(Scene.TEXTURED), Usage.staticDraw);
			this.litRect = VertexArray.create(this.scene.device, 32, VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(1, 2, 12),
					VertexArray.Attribute.floats(2, 3, 20));
			this.litRect.upload(FacadeGrid.floats(Scene.LIT), Usage.staticDraw);
			// MSAA colour and depth renderbuffers, resolved by a blit into two textures of the device
			this.msaaFramebuffer = OpenGL.glGenFramebuffers();
			OpenGL.bindFramebuffer(this.msaaFramebuffer);
			final int msaaColor = OpenGL.glGenRenderbuffers();
			OpenGL.glBindRenderbuffer(msaaColor);
			GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, 4, GL11.GL_RGBA8, RenderApiCheck.CELL, RenderApiCheck.CELL);
			OpenGL.glFramebufferRenderbuffer(GL30.GL_COLOR_ATTACHMENT0, msaaColor);
			final int msaaDepth = OpenGL.glGenRenderbuffers();
			OpenGL.glBindRenderbuffer(msaaDepth);
			GL30.glRenderbufferStorageMultisample(GL30.GL_RENDERBUFFER, 4, GL30.GL_DEPTH_COMPONENT24, RenderApiCheck.CELL, RenderApiCheck.CELL);
			OpenGL.glFramebufferRenderbuffer(GL30.GL_DEPTH_ATTACHMENT, msaaDepth);
			FacadeGrid.complete("msaa");
			this.resolveFramebuffer = OpenGL.glGenFramebuffers();
			OpenGL.bindFramebuffer(this.resolveFramebuffer);
			OpenGL.glFramebufferTexture2D(GL30.GL_COLOR_ATTACHMENT0, GlInterop.glName(scene.facadeResolvedColor, SamplerDesc.NEAREST_CLAMP));
			OpenGL.glFramebufferTexture2D(GL30.GL_DEPTH_ATTACHMENT, GlInterop.glName(scene.facadeResolvedDepth, SamplerDesc.NEAREST_CLAMP));
			FacadeGrid.complete("resolve");
			this.shadowFramebuffer = OpenGL.glGenFramebuffers();
			OpenGL.bindFramebuffer(this.shadowFramebuffer);
			OpenGL.glFramebufferTexture2D(GL30.GL_DEPTH_ATTACHMENT, GlInterop.glName(scene.facadeShadow, SamplerDesc.SHADOW));
			OpenGL.glDrawBuffer(GL11.GL_NONE);
			OpenGL.glReadBuffer(GL11.GL_NONE);
			FacadeGrid.complete("shadow");
			OpenGL.bindFramebuffer(0);
			this.viewBuffer = scene.uniformBuffer("facade.view", scene.view);
			this.materialBuffer = scene.uniformBuffer("facade.material", scene.material);
			this.drawBuffer = scene.uniformBuffer("facade.draw", scene.draw);
		}

		private static void complete(final String what) {
			if (!OpenGL.checkFramebufferStatus()) {
				throw new IllegalStateException("the framebuffer '" + what + "' of the facade is not complete");
			}
		}

		private static FloatBuffer floats(final float[] values) {
			final FloatBuffer buffer = BufferUtils.createFloatBuffer(values.length);
			buffer.put(values).flip();
			return buffer;
		}

		private static IntBuffer ints(final int... values) {
			final IntBuffer buffer = BufferUtils.createIntBuffer(values.length);
			buffer.put(values).flip();
			return buffer;
		}

		private VertexArray colored(final float[] vertices) {
			final VertexArray array = VertexArray.create(this.scene.device, 28, VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(3, 4, 12));
			array.upload(FacadeGrid.floats(vertices), Usage.staticDraw);
			return array;
		}

		private static void viewport(final PixelRect rect) {
			OpenGL.setViewPort(new Vector2i(rect.x(), rect.y()), new Vector2i(rect.width(), rect.height()));
		}

		private static void cell(final int cell) {
			FacadeGrid.viewport(RenderApiCheck.cell(cell));
		}

		private void useColor(final float[] tint) {
			this.color.use();
			this.color.uniform("in_depthMap", 2f, -1f);
			this.color.uniform("in_tint", tint);
		}

		void draw() {
			OpenGL.lock();
			offscreen();
			OpenGL.bindFramebuffer(0);
			OpenGL.setViewPort(new Vector2i(0, 0), new Vector2i(RenderApiCheck.WIDTH, RenderApiCheck.HEIGHT));
			OpenGL.disable(Flag.flag_scissorTest);
			OpenGL.updateAllFlags();
			OpenGL.colorMask(true, true, true, true);
			OpenGL.depthMask(true);
			OpenGL.clearColor(RenderApiCheck.CLEAR);
			OpenGL.clearDepth(1f);
			OpenGL.clear(ClearFlag.clearFlag_colorBuffer);
			OpenGL.clear(ClearFlag.clearFlag_depthBuffer);
			// c0: depth LESS (set once at the start), the far quad indexed
			FacadeGrid.cell(0);
			useColor(RenderApiCheck.WHITE);
			OpenGL.enable(Flag.flag_depthTest);
			this.c0.drawArrays(RenderMode.TRIANGLE, 0, 6);
			this.c0.drawElements(RenderMode.TRIANGLE, 0, 6);
			OpenGL.disable(Flag.flag_depthTest);
			// c1: constant alpha
			FacadeGrid.cell(1);
			this.c1Back.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.enable(Flag.flag_blend);
			OpenGL.blendFunc(BlendFactor.CONSTANT_ALPHA, BlendFactor.ONE_MINUS_CONSTANT_ALPHA);
			OpenGL.blendColor(0f, 0f, 0f, RenderApiCheck.CONSTANT_ALPHA);
			this.c1Front.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.blendFuncAuto();
			OpenGL.disable(Flag.flag_blend);
			// c2: depth bias (the offset set once at the start)
			FacadeGrid.cell(2);
			OpenGL.enable(Flag.flag_depthTest);
			this.c2Under.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.enable(Flag.flag_polygonOffsetFill);
			this.c2Over.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.disable(Flag.flag_polygonOffsetFill);
			OpenGL.disable(Flag.flag_depthTest);
			// c3: wireframe
			FacadeGrid.cell(3);
			OpenGL.polygonMode(org.atriasoft.gale.backend3d.PolygonMode.LINE);
			this.c3.drawArrays(RenderMode.TRIANGLE, 0, 3);
			OpenGL.polygonMode(org.atriasoft.gale.backend3d.PolygonMode.FILL);
			// c4: the clear of a rectangle, then a draw scissored and blended with the blend function set at the start
			FacadeGrid.cell(4);
			OpenGL.enable(Flag.flag_scissorTest);
			OpenGL.updateAllFlags();
			final PixelRect clear = Scene.C4_CLEAR;
			OpenGL.setScissor(clear.x(), clear.y(), clear.width(), clear.height());
			OpenGL.clearColor(RenderApiCheck.CYAN);
			OpenGL.clear(ClearFlag.clearFlag_colorBuffer);
			OpenGL.clearColor(RenderApiCheck.CLEAR);
			final PixelRect scissor = Scene.C4_SCISSOR;
			OpenGL.setScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
			OpenGL.enable(Flag.flag_blend);
			this.c4.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.disable(Flag.flag_blend);
			OpenGL.disable(Flag.flag_scissorTest);
			// c5 and c9: the resolved colour and depth
			FacadeGrid.cell(5);
			this.textured.use();
			this.textured.uniform("in_depthMap", 2f, -1f);
			this.textured.sampler("in_texture", 0);
			OpenGL.activeTexture(0);
			OpenGL.bindTexture2D(GlInterop.glName(this.scene.facadeResolvedColor));
			this.texturedRect.drawArrays(RenderMode.TRIANGLE, 0, 6);
			FacadeGrid.cell(9);
			this.depthView.use();
			this.depthView.uniform("in_depthMap", 2f, -1f);
			this.depthView.sampler("in_texture", 0);
			OpenGL.activeTexture(0);
			OpenGL.bindTexture2D(GlInterop.glName(this.scene.facadeResolvedDepth));
			this.texturedRect.drawArrays(RenderMode.TRIANGLE, 0, 6);
			// c6: the shadow map compared
			FacadeGrid.cell(6);
			this.shadowView.use();
			this.shadowView.uniform("in_depthMap", 2f, -1f);
			this.shadowView.uniform("in_reference", RenderApiCheck.SHADOW_REFERENCE);
			this.shadowView.sampler("in_shadow", 0);
			OpenGL.activeTexture(0);
			OpenGL.bindTexture2D(GlInterop.glName(this.scene.facadeShadow));
			this.texturedRect.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.bindTexture2D(0);
			// c7: two rectangles, depth LESS
			FacadeGrid.cell(7);
			useColor(RenderApiCheck.WHITE);
			OpenGL.enable(Flag.flag_depthTest);
			this.c7Facade.drawArrays(RenderMode.TRIANGLE, 0, 6);
			this.c7Api.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.disable(Flag.flag_depthTest);
			// c8: litShadow, compiled from its GL output, bound by hand
			FacadeGrid.cell(8);
			litShadow();
			OpenGL.updateAllFlags();
		}

		/** The offscreen work of the frame: the MSAA pass resolved, the shadow map. */
		private void offscreen() {
			OpenGL.bindFramebuffer(this.msaaFramebuffer);
			OpenGL.setViewPort(new Vector2i(0, 0), new Vector2i(RenderApiCheck.CELL, RenderApiCheck.CELL));
			OpenGL.disable(Flag.flag_scissorTest);
			OpenGL.updateAllFlags();
			OpenGL.colorMask(true, true, true, true);
			OpenGL.depthMask(true);
			OpenGL.clearColor(RenderApiCheck.MSAA_CLEAR);
			OpenGL.clearDepth(1f);
			OpenGL.clear(ClearFlag.clearFlag_colorBuffer);
			OpenGL.clear(ClearFlag.clearFlag_depthBuffer);
			OpenGL.clearColor(RenderApiCheck.CLEAR);
			useColor(RenderApiCheck.WHITE);
			OpenGL.enable(Flag.flag_depthTest);
			this.c5.drawArrays(RenderMode.TRIANGLE, 0, 3);
			OpenGL.bindReadFramebuffer(this.msaaFramebuffer);
			OpenGL.bindDrawFramebuffer(this.resolveFramebuffer);
			OpenGL.blitFramebuffer(0, 0, RenderApiCheck.CELL, RenderApiCheck.CELL, 0, 0, RenderApiCheck.CELL, RenderApiCheck.CELL, false,
					ClearFlag.clearFlag_colorBuffer);
			OpenGL.blitFramebuffer(0, 0, RenderApiCheck.CELL, RenderApiCheck.CELL, 0, 0, RenderApiCheck.CELL, RenderApiCheck.CELL, false,
					ClearFlag.clearFlag_depthBuffer);
			OpenGL.bindFramebuffer(this.shadowFramebuffer);
			OpenGL.clear(ClearFlag.clearFlag_depthBuffer);
			this.c6.drawArrays(RenderMode.TRIANGLE, 0, 12);
			OpenGL.disable(Flag.flag_depthTest);
		}

		private void litShadow() {
			OpenGL.programUse(this.lit);
			GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(this.lit, "gale_push.in_matrixTransformation"), false, identity());
			GL20.glUniform4f(GL20.glGetUniformLocation(this.lit, "gale_push.in_colors"), 1f, 1f, 1f, 1f);
			GL20.glUniform1fv(GL20.glGetUniformLocation(this.lit, "gale_push.in_weights[0]"), new float[] { 1f, 0f, 0f, 0f });
			// the facade has no call for uniform buffers nor array textures: bound by hand, then the cache of the API
			// forgets what it knew of them (glSlot: 8 * set + binding for a block, 16 * set + binding for a texture)
			GL30.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 0, GlInterop.glName(this.viewBuffer), 0, this.viewBuffer.desc().size());
			GL30.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 8 + 3, GlInterop.glName(this.materialBuffer), 0, this.materialBuffer.desc().size());
			GL30.glBindBufferRange(GL31.GL_UNIFORM_BUFFER, 16, GlInterop.glName(this.drawBuffer), 0, this.drawBuffer.desc().size());
			GL45.glBindTextureUnit(18, GlInterop.glName(this.scene.atlas, SamplerDesc.NEAREST_CLAMP));
			GlStateCache.shared().forgetApiState();
			final int shadow = GlInterop.glName(this.scene.facadeShadow, SamplerDesc.SHADOW);
			for (int unit = 1; unit <= 12; unit++) {
				OpenGL.activeTexture(unit);
				OpenGL.bindTexture2D(shadow);
			}
			OpenGL.activeTexture(16);
			OpenGL.bindTexture2D(GlInterop.glName(this.scene.base, SamplerDesc.NEAREST_CLAMP));
			OpenGL.activeTexture(17);
			OpenGL.bindTextureCubeMap(GlInterop.glName(this.scene.environment, SamplerDesc.NEAREST_CLAMP));
			OpenGL.activeTexture(0);
			this.litRect.drawArrays(RenderMode.TRIANGLE, 0, 6);
		}

		private static float[] identity() {
			return new float[] { 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 };
		}
	}

	/** A legacy program of the facade, compiled from the sources the API loads. */
	static final class FacadeProgram {
		final int program;

		FacadeProgram(final String vertex, final String fragment) {
			this.program = FacadeProgram.link(Uri.getAllDataString(new Uri("DATA", vertex, "gale")),
					Uri.getAllDataString(new Uri("DATA", fragment, "gale")), vertex + " + " + fragment);
		}

		static int link(final String vertexSource, final String fragmentSource, final String label) {
			final int program = GL20.glCreateProgram();
			final int vertex = FacadeProgram.compile(GL20.GL_VERTEX_SHADER, vertexSource, label);
			final int fragment = FacadeProgram.compile(GL20.GL_FRAGMENT_SHADER, fragmentSource, label);
			GL20.glAttachShader(program, vertex);
			GL20.glAttachShader(program, fragment);
			GL20.glLinkProgram(program);
			if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
				throw new IllegalStateException(label + ": " + GL20.glGetProgramInfoLog(program));
			}
			GL20.glDeleteShader(vertex);
			GL20.glDeleteShader(fragment);
			return program;
		}

		private static int compile(final int type, final String source, final String label) {
			final int shader = GL20.glCreateShader(type);
			GL20.glShaderSource(shader, source);
			GL20.glCompileShader(shader);
			if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
				throw new IllegalStateException(label + ": " + GL20.glGetShaderInfoLog(shader));
			}
			return shader;
		}

		void use() {
			OpenGL.programUse(this.program);
		}

		private int location(final String name) {
			final int location = GL20.glGetUniformLocation(this.program, name);
			if (location < 0) {
				throw new IllegalStateException("no uniform " + name);
			}
			return location;
		}

		void uniform(final String name, final float... values) {
			final int location = location(name);
			switch (values.length) {
				case 1 -> GL20.glUniform1f(location, values[0]);
				case 2 -> GL20.glUniform2f(location, values[0], values[1]);
				case 4 -> GL20.glUniform4f(location, values[0], values[1], values[2], values[3]);
				default -> throw new IllegalArgumentException(name + ": " + values.length + " values");
			}
		}

		void sampler(final String name, final int unit) {
			GL20.glUniform1i(location(name), unit);
		}
	}

	/**
	 * The grid drawn through the render API, on any device: on OpenGL with a draw of the facade inside its window pass (cell
	 * 7), without it elsewhere (the API mode of {@link ApiCheckApplication}). With the legacy programs of {@code data/apicheck}
	 * (OpenGL only, the reference of the facade) or with their native twins of {@code data/apicheck/native} (any backend:
	 * {@code in_depthMap} is a push constant, {@code in_tint} and {@code in_reference} the Draw block of set 2).
	 */
	static final class ApiGrid {
		/** Draws of the device in a frame: 1 in each offscreen pass, 13 in the window pass (the draw of the facade in cell 7 is not one). */
		static final int API_DRAWS_PER_FRAME = 15;
		/** Passes of a frame: MSAA, shadow, window. */
		static final int PASSES_PER_FRAME = 3;
		private final Scene scene;
		private final RenderDevice device;
		/** Cell 7 has a draw of the facade (OpenGL only). */
		private final boolean facadeInPass;
		private final ShaderProgram color;
		private final Pipeline poison;
		private final Pipeline depthLess;
		/** {@code depthLess} for a pass with no colour attachment: a program with no colour output. */
		private final Pipeline depthOnly;
		private final Pipeline constantBlend;
		private final Pipeline bias;
		private final Pipeline wire;
		private final Pipeline alpha;
		private final Pipeline textured;
		private final Pipeline depthView;
		private final Pipeline shadowView;
		private final Pipeline lit;
		private final ProgramData colorDraw;
		private final ProgramData depthOnlyDraw;
		private final ProgramData texturedDraw;
		private final ProgramData depthViewDraw;
		private final ProgramData shadowViewDraw;
		private final GpuBuffer c1Back;
		private final GpuBuffer c1Front;
		private final GpuBuffer c2Under;
		private final GpuBuffer c2Over;
		private final GpuBuffer c3;
		private final GpuBuffer c4;
		private final GpuBuffer c5;
		private final GpuBuffer c6;
		private final GpuBuffer c7;
		private final GpuBuffer texturedRect;
		private final GpuBuffer litRect;
		private final GpuTexture msaaColor;
		private final GpuTexture msaaDepth;
		private final GpuTexture resolvedColor;
		private final GpuTexture resolvedDepth;
		private final GpuTexture shadow;
		private final ResourceSet texturedSet;
		private final ResourceSet depthViewSet;
		private final ResourceSet shadowViewSet;
		private final ResourceSet litView;
		private final ResourceSet litMaterial;
		boolean readbackMatches = true;
		String readbackDetail = "";
		/** The label of the ring buffer the last frame took its slices from. */
		String ringBuffer = "";

		/**
		 * The grid.
		 * @param scene what both grids draw
		 * @param device the device
		 * @param facadeInPass cell 7 holds a draw of the facade (OpenGL only)
		 * @param nativeShaders the native twins of the programs of {@code data/apicheck/native} instead of the legacy ones
		 */
		ApiGrid(final Scene scene, final RenderDevice device, final boolean facadeInPass, final boolean nativeShaders) {
			this.scene = scene;
			this.device = device;
			this.facadeInPass = facadeInPass;
			final String folder = nativeShaders ? "apicheck/native/" : "apicheck/";
			this.color = device.loadProgram(new Uri("DATA", folder + "color.vert", "gale"), new Uri("DATA", folder + "color.frag", "gale"));
			final ShaderProgram texturedProgram = device.loadProgram(new Uri("DATA", folder + "textured.vert", "gale"),
					new Uri("DATA", folder + "textured.frag", "gale"));
			final ShaderProgram depthProgram = device.loadProgram(new Uri("DATA", folder + "textured.vert", "gale"),
					new Uri("DATA", folder + "depth.frag", "gale"));
			final ShaderProgram depthOnlyProgram = device.loadProgram(new Uri("DATA", folder + "color.vert", "gale"),
					new Uri("DATA", folder + "depthOnly.frag", "gale"));
			final ShaderProgram shadowProgram = device.loadProgram(new Uri("DATA", folder + "textured.vert", "gale"),
					new Uri("DATA", folder + "shadow.frag", "gale"));
			final VertexLayout colored = new VertexLayout(List.of(new VertexBinding(0, 28, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(3, 0, VertexFormat.FLOAT4, 12)));
			final VertexLayout texturedLayout = new VertexLayout(List.of(new VertexBinding(0, 20, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12)));
			final VertexLayout litLayout = new VertexLayout(List.of(new VertexBinding(0, 32, false)),
					List.of(new VertexAttribute(0, 0, VertexFormat.FLOAT3, 0), new VertexAttribute(1, 0, VertexFormat.FLOAT2, 12),
							new VertexAttribute(2, 0, VertexFormat.FLOAT3, 20)));
			final RasterState fill = new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, DepthBias.NONE, 1f);
			// draws as DepthState.OFF and BlendState.OPAQUE would, but leaves in OpenGL what the facade set otherwise (depth
			// func and mask, depth bias, line width): the facade draws the same after the API only if it gets its state back
			final float poisonWidth = device.capabilities().wideLines() ? 3f : 1f;
			this.poison = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, new DepthBias(64f, 0f, 0f), poisonWidth),
					new DepthState(true, false, org.atriasoft.gale.render.CompareFunc.ALWAYS), BlendState.OPAQUE), "poison");
			this.depthLess = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES, fill, DepthState.LESS_WRITE,
					BlendState.OPAQUE), "depthLess");
			this.depthOnly = device.pipeline(new PipelineState(depthOnlyProgram, colored, Topology.TRIANGLES, fill, DepthState.LESS_WRITE,
					BlendState.OPAQUE), "depthOnly");
			// no depth test, but the function ALWAYS stays in OpenGL after the frame (the poison of the facade's LESS)
			this.constantBlend = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES, fill,
					new DepthState(false, false, org.atriasoft.gale.render.CompareFunc.ALWAYS), BlendState.CONSTANT_ALPHA), "constantBlend");
			this.bias = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.FILL, new DepthBias(RenderApiCheck.BIAS_UNITS, 0f, 0f), 1f),
					DepthState.LESS_WRITE, BlendState.OPAQUE), "bias");
			this.wire = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES,
					new RasterState(CullMode.NONE, FrontFace.CCW, PolygonMode.LINE, DepthBias.NONE, 1f), DepthState.OFF, BlendState.OPAQUE),
					"wire");
			this.alpha = device.pipeline(new PipelineState(this.color, colored, Topology.TRIANGLES, fill, DepthState.OFF, BlendState.ALPHA),
					"alpha");
			this.textured = device.pipeline(new PipelineState(texturedProgram, texturedLayout, Topology.TRIANGLES, fill, DepthState.OFF,
					BlendState.OPAQUE), "textured");
			this.depthView = device.pipeline(new PipelineState(depthProgram, texturedLayout, Topology.TRIANGLES, fill, DepthState.OFF,
					BlendState.OPAQUE), "depthView");
			this.shadowView = device.pipeline(new PipelineState(shadowProgram, texturedLayout, Topology.TRIANGLES, fill, DepthState.OFF,
					BlendState.OPAQUE), "shadowView");
			this.lit = device.pipeline(new PipelineState(scene.lit, litLayout, Topology.TRIANGLES, fill, DepthState.OFF, BlendState.OPAQUE),
					"lit");
			this.colorDraw = new ProgramData(this.color, nativeShaders);
			this.colorDraw.set("in_tint", RenderApiCheck.WHITE);
			this.depthOnlyDraw = new ProgramData(depthOnlyProgram, nativeShaders);
			// no in_tint: the colour is never read, so the legacy link drops it
			this.texturedDraw = new ProgramData(texturedProgram, nativeShaders);
			this.depthViewDraw = new ProgramData(depthProgram, nativeShaders);
			this.shadowViewDraw = new ProgramData(shadowProgram, nativeShaders);
			this.shadowViewDraw.set("in_reference", RenderApiCheck.SHADOW_REFERENCE);
			this.c1Back = vertices("c1Back", Scene.C1_BACK);
			this.c1Front = vertices("c1Front", Scene.C1_FRONT);
			this.c2Under = vertices("c2Under", Scene.C2_UNDER);
			this.c2Over = vertices("c2Over", Scene.C2_OVER);
			this.c3 = vertices("c3", Scene.C3_WIRE);
			this.c4 = vertices("c4", Scene.C4_RECT);
			this.c5 = vertices("c5", Scene.C5_TRIANGLE);
			this.c6 = vertices("c6", Scene.C6_CASTERS);
			this.c7 = vertices("c7", Scene.C7_API);
			this.texturedRect = vertices("textured", Scene.TEXTURED);
			this.litRect = vertices("lit", Scene.LIT);
			this.msaaColor = device.createTexture(new TextureDesc("msaa.color", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, RenderApiCheck.CELL,
					RenderApiCheck.CELL, 1, 1, 4, EnumSet.of(TextureUsage.COLOR_TARGET)));
			this.msaaDepth = device.createTexture(new TextureDesc("msaa.depth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, RenderApiCheck.CELL,
					RenderApiCheck.CELL, 1, 1, 4, EnumSet.of(TextureUsage.DEPTH_TARGET)));
			this.resolvedColor = device.createTexture(new TextureDesc("resolved.color", TextureKind.TEXTURE_2D, TextureFormat.RGBA8,
					RenderApiCheck.CELL, RenderApiCheck.CELL, 1, 1, 1,
					EnumSet.of(TextureUsage.COLOR_TARGET, TextureUsage.SAMPLED, TextureUsage.TRANSFER_SRC)));
			this.resolvedDepth = device.createTexture(new TextureDesc("resolved.depth", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24,
					RenderApiCheck.CELL, RenderApiCheck.CELL, 1, 1, 1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
			this.shadow = device.createTexture(new TextureDesc("shadow", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, RenderApiCheck.CELL,
					RenderApiCheck.CELL, 1, 1, 1, EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
			final Sampler nearest = device.sampler(SamplerDesc.NEAREST_CLAMP);
			final Sampler compare = device.sampler(SamplerDesc.SHADOW);
			this.texturedSet = device.createResourceSet(texturedProgram.reflection().set(1),
					List.of(new ResourceBinding.Textures(0, List.of(this.resolvedColor), nearest)));
			this.depthViewSet = device.createResourceSet(depthProgram.reflection().set(1),
					List.of(new ResourceBinding.Textures(0, List.of(this.resolvedDepth), nearest)));
			this.shadowViewSet = device.createResourceSet(shadowProgram.reflection().set(1),
					List.of(new ResourceBinding.Textures(0, List.of(this.shadow), compare)));
			this.litView = device.createResourceSet(scene.lit.reflection().set(0),
					List.of(new ResourceBinding.Ring(0), new ResourceBinding.Textures(1, Collections.nCopies(12, this.shadow), compare)));
			this.litMaterial = device.createResourceSet(scene.lit.reflection().set(1),
					List.of(new ResourceBinding.Textures(0, List.of(scene.base), nearest),
							new ResourceBinding.Textures(1, List.of(scene.environment), nearest),
							new ResourceBinding.Textures(2, List.of(scene.atlas), nearest),
							new ResourceBinding.Block(3, scene.uniformBuffer("material", scene.material), 0)));
		}

		/**
		 * What a program of the grid is given before its draws: legacy, one Draw block with every loose uniform; native, the Draw
		 * block of what is per draw (absent when the program has none) and the push constants of {@code in_depthMap}. Both
		 * give {@code in_depthMap} the value (1, 0): the render API takes a depth in [0, 1] as it is.
		 */
		private static final class ProgramData {
			private final ShaderProgram program;
			private final UniformData draw;
			private final UniformData push;

			ProgramData(final ShaderProgram program, final boolean nativeShaders) {
				this.program = program;
				final SetLayout drawSet = program.reflection().set(2);
				this.draw = drawSet == null ? null : UniformData.forBinding(2, drawSet.binding(0));
				if (nativeShaders) {
					this.push = UniformData.forPushConstants(program.reflection().pushConstants());
					this.push.set(RenderApiCheck.require(program, "in_depthMap"), 1f, 0f);
				} else {
					this.push = null;
					this.draw.set(RenderApiCheck.require(program, "in_depthMap"), 1f, 0f);
				}
			}

			void set(final String name, final float... values) {
				if (this.draw == null) {
					throw new IllegalStateException("the program has no Draw block (set 2), so it has no uniform " + name);
				}
				this.draw.set(RenderApiCheck.require(this.program, name), values);
			}

			/** Bind them after the pipeline of the program is set (a program of another layout unbinds them). */
			void bind(final RenderPassEncoder pass) {
				if (this.draw != null) {
					pass.setDrawUniforms(this.draw);
				}
				if (this.push != null) {
					pass.pushConstants(this.push);
				}
			}
		}

		private GpuBuffer vertices(final String label, final float[] values) {
			return this.device.createBuffer(new BufferDesc(label, (long) values.length * Float.BYTES, EnumSet.of(BufferUsage.VERTEX),
					BufferUpdate.STATIC), this.scene.floats(values));
		}

		private static void cell(final RenderPassEncoder pass, final int cell) {
			pass.setViewport(RenderApiCheck.cell(cell));
			pass.setScissor(RenderApiCheck.cell(cell));
		}

		/**
		 * One frame of the API: the offscreen passes, the window pass, the readback, the capture.
		 * @return the window, ARGB rows top-down
		 */
		int[] frame() {
			return frame(0L);
		}

		/**
		 * One frame of the API.
		 * @param extraRingBytes size of a transient slice taken (and left unwritten) before the passes, 0 for none
		 * @return the window, ARGB rows top-down
		 */
		int[] frame(final long extraRingBytes) {
			final List<PixelData> captured = new ArrayList<>();
			try (Frame frame = this.device.beginFrame()) {
				final PixelData readback = record(frame, extraRingBytes).await();
				frame.captureWindow(captured::add);
				frame.close();
				compareReadback(readback, captured.get(0));
			}
			return RenderApiCheck.argb(captured.get(0));
		}

		/**
		 * Record the grid in a frame: the offscreen passes, the window pass, the readback of the resolved colour.
		 * @param frame the frame, open
		 * @param extraRingBytes size of a transient slice taken (and left unwritten) before the passes, 0 for none
		 * @return the readback of the resolved colour (cell 5), ready once the frame is closed
		 */
		ReadbackTicket record(final Frame frame, final long extraRingBytes) {
			if (extraRingBytes > 0) {
				frame.transientVertices(extraRingBytes);
			}
			final CommandEncoder encoder = frame.encoder();
			offscreen(encoder);
			final WindowTarget window = frame.window();
			try (RenderPassEncoder pass = encoder.beginPass(new RenderPassDesc("window",
					List.of(new ColorAttachment(window.color(), LoadOp.CLEAR, StoreOp.STORE, RenderApiCheck.CLEAR, null)),
					new DepthAttachment(window.depth(), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null))) {
				cells(frame, pass);
			}
			return encoder.readback(TextureView.of(this.resolvedColor), new PixelRect(0, 0, RenderApiCheck.CELL, RenderApiCheck.CELL));
		}

		private void compareReadback(final PixelData readback, final PixelData window) {
			final int[] read = RenderApiCheck.argb(readback);
			final int[] all = RenderApiCheck.argb(window);
			final PixelRect c5 = RenderApiCheck.cell(5);
			int differ = 0;
			for (int y = 0; y < RenderApiCheck.CELL; y++) {
				for (int x = 0; x < RenderApiCheck.CELL; x++) {
					// both top-down: row y of the readback is row (HEIGHT - (c5.y + CELL) + y) of the window
					final int windowRow = RenderApiCheck.HEIGHT - (c5.y() + RenderApiCheck.CELL) + y;
					if (read[y * RenderApiCheck.CELL + x] != all[windowRow * RenderApiCheck.WIDTH + c5.x() + x]) {
						differ++;
					}
				}
			}
			if (differ != 0) {
				this.readbackMatches = false;
				this.readbackDetail = differ + " px differ";
			}
		}

		private void offscreen(final CommandEncoder encoder) {
			try (RenderPassEncoder pass = encoder.beginPass(new RenderPassDesc("msaa",
					List.of(new ColorAttachment(TextureView.of(this.msaaColor), LoadOp.CLEAR, StoreOp.DONT_CARE, RenderApiCheck.MSAA_CLEAR,
							TextureView.of(this.resolvedColor))),
					new DepthAttachment(TextureView.of(this.msaaDepth), LoadOp.CLEAR, StoreOp.DONT_CARE, 1f, TextureView.of(this.resolvedDepth),
							DepthResolve.ANY),
					null))) {
				pass.setPipeline(this.depthLess);
				this.colorDraw.bind(pass);
				pass.setVertexBuffer(0, this.c5, 0);
				pass.draw(3, 0);
			}
			try (RenderPassEncoder pass = encoder.beginPass(new RenderPassDesc("shadow", List.of(),
					new DepthAttachment(TextureView.of(this.shadow), LoadOp.CLEAR, StoreOp.STORE, 1f, null, null), null))) {
				pass.setPipeline(this.depthOnly);
				this.depthOnlyDraw.bind(pass);
				pass.setVertexBuffer(0, this.c6, 0);
				pass.draw(12, 0);
			}
		}

		private void cells(final Frame frame, final RenderPassEncoder pass) {
			// c0: vertices and indices from the ring, the far quad indexed with a base vertex
			ApiGrid.cell(pass, 0);
			final float[] c0 = RenderApiCheck.concat(Scene.C0_NEAR, Scene.C0_FAR);
			final TransientSlice vertices = frame.transientVertices((long) c0.length * Float.BYTES);
			this.ringBuffer = vertices.buffer().label();
			MemorySegment.copy(c0, 0, vertices.memory(), ValueLayout.JAVA_FLOAT, 0, c0.length);
			final TransientSlice indices = frame.transientIndices((long) Scene.C0_INDICES.length * Short.BYTES);
			MemorySegment.copy(Scene.C0_INDICES, 0, indices.memory(), ValueLayout.JAVA_SHORT, 0, Scene.C0_INDICES.length);
			pass.setPipeline(this.depthLess);
			this.colorDraw.bind(pass);
			pass.setVertexBuffer(0, vertices);
			pass.setIndexBuffer(indices, IndexType.UINT16);
			pass.draw(6, 0);
			pass.drawIndexed(6, 0, 6);
			// c2: depth bias
			ApiGrid.cell(pass, 2);
			pass.setPipeline(this.depthLess);
			pass.setVertexBuffer(0, this.c2Under, 0);
			pass.draw(6, 0);
			pass.setPipeline(this.bias);
			pass.setVertexBuffer(0, this.c2Over, 0);
			pass.draw(6, 0);
			// c3: wireframe
			ApiGrid.cell(pass, 3);
			pass.setPipeline(this.wire);
			pass.setVertexBuffer(0, this.c3, 0);
			pass.draw(3, 0);
			// c4: the clear of a rectangle, a draw scissored and blended
			ApiGrid.cell(pass, 4);
			pass.clearColor(Scene.C4_CLEAR, 0, RenderApiCheck.CYAN);
			pass.setScissor(Scene.C4_SCISSOR);
			pass.setPipeline(this.alpha);
			pass.setVertexBuffer(0, this.c4, 0);
			pass.draw(6, 0);
			// c5 and c9: the resolved colour and depth
			ApiGrid.cell(pass, 5);
			pass.setPipeline(this.textured);
			pass.bindSet(1, this.texturedSet);
			this.texturedDraw.bind(pass);
			pass.setVertexBuffer(0, this.texturedRect, 0);
			pass.draw(6, 0);
			ApiGrid.cell(pass, 9);
			pass.setPipeline(this.depthView);
			pass.bindSet(1, this.depthViewSet);
			this.depthViewDraw.bind(pass);
			pass.draw(6, 0);
			// c6: the shadow map compared
			ApiGrid.cell(pass, 6);
			pass.setPipeline(this.shadowView);
			pass.bindSet(1, this.shadowViewSet);
			this.shadowViewDraw.bind(pass);
			pass.draw(6, 0);
			// c7: a draw of the facade inside the pass, then one of the API
			ApiGrid.cell(pass, 7);
			if (this.facadeInPass) {
				FacadeInsideAPass.draw(this.scene);
			}
			pass.setPipeline(this.depthLess);
			this.colorDraw.bind(pass);
			pass.setVertexBuffer(0, this.c7, 0);
			pass.draw(6, 0);
			// c8: litShadow
			ApiGrid.cell(pass, 8);
			pass.setPipeline(this.lit);
			pass.bindSet(0, this.litView, this.scene.view);
			pass.bindSet(1, this.litMaterial);
			pass.setDrawUniforms(this.scene.draw);
			pass.pushConstants(this.scene.push);
			pass.setVertexBuffer(0, this.litRect, 0);
			pass.draw(6, 0);
			// c1, last so that the state it leaves stays: constant alpha over the poison pipeline
			ApiGrid.cell(pass, 1);
			pass.setPipeline(this.poison);
			this.colorDraw.bind(pass);
			pass.setVertexBuffer(0, this.c1Back, 0);
			pass.draw(6, 0);
			pass.setPipeline(this.constantBlend);
			pass.setBlendConstant(0f, 0f, 0f, RenderApiCheck.CONSTANT_ALPHA);
			pass.setVertexBuffer(0, this.c1Front, 0);
			pass.draw(6, 0);
		}
	}

	/** Cell 7: legacy code that draws inside a pass of the API, as the shadow casters of a migrated shadow pass would. */
	static final class FacadeInsideAPass {
		private static FacadeProgram program;
		private static VertexArray rect;

		private FacadeInsideAPass() {
		}

		static void draw(final Scene scene) {
			if (FacadeInsideAPass.program == null) {
				FacadeInsideAPass.program = new FacadeProgram("apicheck/color.vert", "apicheck/color.frag");
				FacadeInsideAPass.rect = VertexArray.create(scene.device, 28, VertexArray.Attribute.floats(0, 3, 0), VertexArray.Attribute.floats(3, 4, 12));
				FacadeInsideAPass.rect.upload(FacadeGrid.floats(Scene.C7_FACADE), Usage.staticDraw);
			}
			FacadeInsideAPass.program.use();
			FacadeInsideAPass.program.uniform("in_depthMap", 2f, -1f);
			FacadeInsideAPass.program.uniform("in_tint", RenderApiCheck.WHITE);
			OpenGL.enable(Flag.flag_depthTest);
			FacadeInsideAPass.rect.drawArrays(RenderMode.TRIANGLE, 0, 6);
			OpenGL.disable(Flag.flag_depthTest);
		}
	}
}
