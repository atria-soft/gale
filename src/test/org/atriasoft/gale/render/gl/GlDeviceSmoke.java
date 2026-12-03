package org.atriasoft.gale.render.gl;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.EnumSet;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;

import org.atriasoft.gale.render.BufferDesc;
import org.atriasoft.gale.render.BufferUpdate;
import org.atriasoft.gale.render.BufferUsage;
import org.atriasoft.gale.render.GpuBuffer;
import org.atriasoft.gale.render.GpuTexture;
import org.atriasoft.gale.render.Sampler;
import org.atriasoft.gale.render.SamplerDesc;
import org.atriasoft.gale.render.TextureDesc;
import org.atriasoft.gale.render.TextureFormat;
import org.atriasoft.gale.render.TextureKind;
import org.atriasoft.gale.render.TextureRegion;
import org.atriasoft.gale.render.TextureUsage;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;

/**
 * Not a unit test: makes a {@link GlDevice} on a real context (a window of an X server, run it under Xvfb with the
 * software OpenGL of Mesa, see {@code tools/gl-device-check.sh}) and makes one object of each kind. Prints one line per
 * check and exits with 0 when all passed, 1 when one failed.
 */
public final class GlDeviceSmoke {
	private static final AtomicInteger FAILURES = new AtomicInteger();

	private GlDeviceSmoke() {
	}

	private interface Check {
		void run() throws Exception;
	}

	private static void check(final String name, final Check check) {
		try {
			check.run();
			System.out.println("PASS " + name);
		} catch (final Throwable t) {
			FAILURES.incrementAndGet();
			System.out.println("FAIL " + name + ": " + t);
			t.printStackTrace(System.out);
		}
	}

	public static void main(final String[] args) throws Exception {
		final JFrame frame = new JFrame("gl device check");
		final GLData data = new GLData();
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
					runChecks();
				} catch (final Throwable t) {
					FAILURES.incrementAndGet();
					t.printStackTrace(System.out);
				}
				System.out.flush();
				Runtime.getRuntime().halt(FAILURES.get() == 0 ? 0 : 1);
			}
		};
		SwingUtilities.invokeAndWait(() -> {
			frame.setLayout(new BorderLayout());
			frame.setPreferredSize(new Dimension(320, 240));
			frame.add(canvas, BorderLayout.CENTER);
			frame.pack();
			frame.setVisible(true);
		});
		SwingUtilities.invokeLater(canvas::render);
		Thread.sleep(60000);
		System.out.println("FAIL timeout");
		Runtime.getRuntime().halt(1);
	}

	private static MemorySegment floats(final Arena arena, final float... values) {
		final MemorySegment segment = arena.allocate((long) values.length * Float.BYTES);
		for (int i = 0; i < values.length; i++) {
			segment.setAtIndex(ValueLayout.JAVA_FLOAT, i, values[i]);
		}
		return segment;
	}

	private static void runChecks() {
		try (GlDevice device = new GlDevice(new GlStateCache()); Arena arena = Arena.ofConfined()) {
			check("no OpenGL error so far", () -> {
				final int error = org.lwjgl.opengl.GL11C.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			check("capabilities", () -> {
				System.out.println("     " + device.capabilities());
				if (!"gl".equals(device.capabilities().backend()) || device.capabilities().maxTextureSize() < 1024) {
					throw new IllegalStateException("bad capabilities");
				}
			});
			check("static and dynamic buffers", () -> {
				final GpuBuffer staticBuffer = device.createBuffer(new BufferDesc("verts", 48, EnumSet.of(BufferUsage.VERTEX), BufferUpdate.STATIC),
						floats(arena, 0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0));
				final GpuBuffer dynamic = device.createBuffer(new BufferDesc("block", 256, EnumSet.of(BufferUsage.UNIFORM), BufferUpdate.DYNAMIC), null);
				device.upload(dynamic, 16, floats(arena, 1, 2, 3, 4));
				final GpuBuffer heap = device.createBuffer(new BufferDesc("heap", 16, EnumSet.of(BufferUsage.INDEX), BufferUpdate.STATIC),
						MemorySegment.ofArray(new int[] { 0, 1, 2, 3 }));
				device.destroyLater(staticBuffer);
				device.destroyLater(heap);
			});
			check("textures: 2D with mips, array, cube, R32F, depth, renderbuffer", () -> {
				final EnumSet<TextureUsage> sampled = EnumSet.of(TextureUsage.SAMPLED, TextureUsage.TRANSFER_DST);
				final GpuTexture twoD = device.createTexture(new TextureDesc("2d", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 0, 1, sampled));
				device.upload(twoD, new TextureRegion(0, 0, 4, 4, 0, 0), arena.allocate(4 * 4 * 4));
				final GpuTexture array = device.createTexture(new TextureDesc("array", TextureKind.TEXTURE_2D_ARRAY, TextureFormat.RGBA8, 16, 16, 3, 1, 1, sampled));
				device.upload(array, new TextureRegion(0, 0, 16, 16, 0, 2), arena.allocate(16 * 16 * 4));
				final GpuTexture cube = device.createTexture(new TextureDesc("cube", TextureKind.CUBE, TextureFormat.BGRA8, 8, 8, 6, 1, 1, sampled));
				for (int face = 0; face < 6; face++) {
					device.upload(cube, new TextureRegion(0, 0, 8, 8, 0, face), arena.allocate(8 * 8 * 4));
				}
				final GpuTexture r32 = device.createTexture(new TextureDesc("r32f", TextureKind.TEXTURE_2D, TextureFormat.R32F, 8, 8, 1, 1, 1, sampled));
				device.upload(r32, new TextureRegion(0, 0, 8, 8, 0, 0), arena.allocate(8 * 8 * 4));
				device.createTexture(new TextureDesc("shadow", TextureKind.TEXTURE_2D, TextureFormat.DEPTH24, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				device.createTexture(new TextureDesc("depth32", TextureKind.TEXTURE_2D, TextureFormat.DEPTH32F, 64, 64, 1, 1, 1,
						EnumSet.of(TextureUsage.DEPTH_TARGET, TextureUsage.SAMPLED)));
				final GpuTexture msaa = device.createTexture(new TextureDesc("msaa", TextureKind.TEXTURE_2D, TextureFormat.RGBA8, 64, 64, 1, 1, 4,
						EnumSet.of(TextureUsage.COLOR_TARGET)));
				device.destroyLater(msaa);
				device.destroyLater(twoD);
			});
			check("samplers (cached) and the shadow sampler", () -> {
				final Sampler shadow = device.sampler(SamplerDesc.SHADOW);
				if (shadow != device.sampler(SamplerDesc.SHADOW)) {
					throw new IllegalStateException("not cached");
				}
				device.sampler(SamplerDesc.LINEAR_MIPMAP_REPEAT);
				device.sampler(SamplerDesc.NEAREST_CLAMP);
			});
			check("no OpenGL error after the objects", () -> {
				final int error = org.lwjgl.opengl.GL11C.glGetError();
				if (error != 0) {
					throw new IllegalStateException("glGetError 0x" + Integer.toHexString(error));
				}
			});
			check("retired objects are deleted", () -> {
				final int before = device.liveObjectCount();
				device.collectRetired(10);
				if (device.liveObjectCount() >= before || device.pendingDestroyCount() != 0) {
					throw new IllegalStateException("nothing deleted: " + before + " -> " + device.liveObjectCount());
				}
			});
		}
	}
}
