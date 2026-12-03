package org.atriasoft.gale.test.facade;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import org.atriasoft.etk.Color;
import org.atriasoft.etk.Uri;
import org.atriasoft.etk.math.Matrix4f;
import org.atriasoft.etk.math.Vector2f;
import org.atriasoft.etk.math.Vector3f;
import org.atriasoft.gale.GaleApplication;
import org.atriasoft.gale.backend3d.FacadeMode;
import org.atriasoft.gale.backend3d.FramebufferAttachment;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.backend3d.TextureFormat;
import org.atriasoft.gale.backend3d.VertexArray;
import org.atriasoft.gale.context.GaleContext;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderDevice;
import org.atriasoft.gale.render.nil.NullDevice;
import org.atriasoft.gale.resource.Resource;
import org.atriasoft.gale.resource.ResourceColored3DObject;
import org.atriasoft.gale.resource.ResourceProgram;
import org.atriasoft.gale.resource.ResourceTexture;
import org.atriasoft.gale.resource.ResourceTexture2;
import org.atriasoft.gale.resource.ResourceTextureCubeMap;
import org.atriasoft.gale.resource.ResourceVirtualArrayObject;

/**
 * An application built on the facade alone, as the game and the editors are today: a legacy program, a vertex array object, a
 * texture of each kind (2D, the deprecated one, a cube map), the coloured shapes, a {@link VertexArray}, an off-screen
 * framebuffer made and drawn to through the facade, the matrix stack, the flags and a state scope. It draws {@code frames}
 * frames, then stops itself; what a frame saw is kept for the test. A failure stops it with -1 and is kept too.
 */
final class FacadeApplication extends GaleApplication {
	/** The size it asks for its window. */
	static final Vector2f SIZE = new Vector2f(96, 64);
	private static final Uri IMAGE = new Uri("DATA", "facade/checker.png", "gale");

	private final int frames;
	private final List<String> lifecycle = new ArrayList<>();
	private int drawn = 0;
	private Throwable failure = null;
	private RenderApi apiSeen = null;
	private boolean contextSeen = false;
	private Vector2f viewportSeen = null;
	private int programSeen = -2;
	private boolean framebufferComplete = false;
	private int liveObjectsSeen = -1;

	private ResourceProgram program;
	private int uniformDepth;
	private int uniformTexture;
	private ResourceVirtualArrayObject mesh;
	private ResourceTexture2 texture;
	private ResourceTexture legacyTexture;
	private ResourceTextureCubeMap cube;
	private ResourceColored3DObject shapes;
	private VertexArray lines;
	private int framebuffer = 0;

	FacadeApplication(final int frames) {
		this.frames = frames;
		setSize(FacadeApplication.SIZE);
	}

	@Override
	public void onCreate(final GaleContext context) {
		this.lifecycle.add("onCreate");
		try {
			this.program = ResourceProgram.create(new Uri("DATA", "apicheck/textured.vert", "gale"), new Uri("DATA", "apicheck/textured.frag", "gale"));
			this.uniformDepth = this.program.getUniform("in_depthMap");
			this.uniformTexture = this.program.getUniform("in_texture");
			final float[] positions = { -1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0 };
			final float[] coordinates = { 0, 0, 1, 0, 1, 1, 0, 1 };
			this.mesh = ResourceVirtualArrayObject.create(positions, coordinates, null, new int[] { 0, 1, 2, 0, 2, 3 });
			this.mesh.setName("[VAO] facade quad");
			this.mesh.flush();
			this.texture = ResourceTexture2.create(FacadeApplication.IMAGE);
			this.legacyTexture = ResourceTexture.createFromPng(FacadeApplication.IMAGE);
			this.cube = ResourceTextureCubeMap.create(FacadeApplication.IMAGE, FacadeApplication.IMAGE, FacadeApplication.IMAGE,
					FacadeApplication.IMAGE, FacadeApplication.IMAGE, FacadeApplication.IMAGE);
			this.shapes = ResourceColored3DObject.create();
		} catch (final RuntimeException | Error ex) {
			fail(context, ex);
		}
	}

	@Override
	public void onDraw(final GaleContext context) {
		if (this.failure != null) {
			return;
		}
		try {
			if (this.drawn == 0) {
				makeTargets();
			}
			drawFrame(context);
		} catch (final RuntimeException | Error ex) {
			fail(context, ex);
			return;
		}
		this.drawn++;
		if (this.drawn == this.frames) {
			context.stop(0);
			return;
		}
		markDrawingIsNeeded();
	}

	/** An off-screen target through the facade (colour texture, depth renderbuffer), and a vertex array of lines. */
	private void makeTargets() {
		this.framebuffer = OpenGL.glGenFramebuffers();
		OpenGL.bindFramebuffer(this.framebuffer);
		final int color = OpenGL.glGenTextures();
		OpenGL.bindTexture2D(color);
		OpenGL.texImage2D(TextureFormat.RGBA8, 32, 32);
		OpenGL.setTexture2DFilterLinear();
		OpenGL.setTexture2DWrapClampToEdge();
		OpenGL.glFramebufferTexture2D(FramebufferAttachment.COLOR0, color);
		final int depth = OpenGL.glGenRenderbuffers();
		OpenGL.glBindRenderbuffer(depth);
		OpenGL.glRenderbufferStorage(TextureFormat.DEPTH24, 32, 32);
		OpenGL.glFramebufferRenderbuffer(FramebufferAttachment.DEPTH, depth);
		this.framebufferComplete = OpenGL.checkFramebufferStatus();
		OpenGL.bindFramebuffer(0);
		this.lines = VertexArray.create(3 * Float.BYTES, VertexArray.Attribute.floats(0, 3, 0));
		final FloatBuffer vertices = OpenGL.createFloatBuffer(6);
		vertices.put(new float[] { 0, 0, 0, 1, 1, 1 }).flip();
		this.lines.upload(vertices, OpenGL.Usage.staticDraw);
	}

	private void drawFrame(final GaleContext context) {
		final Vector2f size = getSize();
		// the off-screen target, given back by the scope
		try (OpenGL.StateScope scope = OpenGL.saveState()) {
			OpenGL.bindFramebuffer(this.framebuffer);
			OpenGL.setViewPort(new Vector2f(0, 0), new Vector2f(32, 32));
			OpenGL.clearColor(Color.BLACK);
			OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
		}
		OpenGL.setViewPort(new Vector2f(0, 0), size);
		OpenGL.setBasicMatrix(Matrix4f.IDENTITY);
		OpenGL.enable(OpenGL.Flag.flag_depthTest);
		OpenGL.clearColor(new Color(0.1f, 0.2f, 0.3f, 1f));
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_colorBuffer);
		OpenGL.clear(OpenGL.ClearFlag.clearFlag_depthBuffer);
		OpenGL.push();
		OpenGL.setMatrix(Matrix4f.createMatrixPerspective(1.3f, size.x() / size.y(), 1, 50));
		this.program.use();
		this.mesh.bindForRendering();
		this.program.uniformVector(this.uniformDepth, new Vector2f(0, 0));
		this.program.uniformInt(this.uniformTexture, 0);
		this.texture.bindForRendering(0);
		this.legacyTexture.bindForRendering(1);
		this.cube.bindForRendering(2);
		OpenGL.updateAllFlags();
		this.mesh.render(OpenGL.RenderMode.TRIANGLE);
		this.mesh.unBindForRendering();
		this.texture.unBindForRendering();
		this.legacyTexture.unBindForRendering();
		this.program.unUse();
		this.shapes.drawSquare(new Vector3f(0.5f, 0.5f, 0.5f), Matrix4f.IDENTITY, Color.BLACK);
		this.lines.drawArrays(OpenGL.RenderMode.LINE, 0, 2);
		OpenGL.disable(OpenGL.Flag.flag_depthTest);
		OpenGL.pop();
		// what the frame saw
		this.apiSeen = FacadeMode.api();
		this.contextSeen = OpenGL.hasContext();
		this.viewportSeen = OpenGL.getViewportSize();
		this.programSeen = OpenGL.currentProgram();
		final RenderDevice device = context.getRenderDevice();
		if (device instanceof final NullDevice nullDevice) {
			this.liveObjectsSeen = nullDevice.liveObjectCount();
		}
	}

	@Override
	public void onDestroy(final GaleContext context) {
		this.lifecycle.add("onDestroy");
		if (this.lines != null) {
			this.lines.destroy();
		}
		if (this.framebuffer != 0) {
			OpenGL.glDeleteFramebuffers(this.framebuffer);
		}
		for (final Resource resource : new Resource[] { this.program, this.mesh, this.texture, this.legacyTexture, this.cube, this.shapes }) {
			if (resource != null) {
				resource.release();
			}
		}
	}

	private void fail(final GaleContext context, final Throwable ex) {
		if (this.failure == null) {
			this.failure = ex;
		}
		context.stop(-1);
	}

	List<String> lifecycle() {
		return this.lifecycle;
	}

	int framesDrawn() {
		return this.drawn;
	}

	Throwable failure() {
		return this.failure;
	}

	RenderApi apiSeen() {
		return this.apiSeen;
	}

	boolean contextSeen() {
		return this.contextSeen;
	}

	Vector2f viewportSeen() {
		return this.viewportSeen;
	}

	int programSeen() {
		return this.programSeen;
	}

	boolean framebufferComplete() {
		return this.framebufferComplete;
	}

	int liveObjectsSeen() {
		return this.liveObjectsSeen;
	}
}
