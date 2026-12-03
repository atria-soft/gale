package org.atriasoft.gale.render.gl;

import java.awt.Component;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.SurfaceListener;
import org.atriasoft.gale.window.awt.AwtSurface;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;

/**
 * The OpenGL surface of the AWT window (RENDER_API.md section 6, the OpenGL half of the former {@code ContextLWJGLAWT}): an
 * {@link AWTGLCanvas} with 4 samples and no vsync. Its context is made at its first render, on the GUI thread, and made again
 * each time the canvas is added to a window anew (lwjgl3-awt disposes it when the canvas is removed): each time the OpenGL
 * capabilities are loaded, the facade gets its defaults (clear colour, alpha blending), then the listener makes the device. A
 * render draws one frame through the listener and swaps the buffers when it drew.
 */
final class GlAwtSurface implements AwtSurface {
	/** Samples of the window: the window target of the device has them (WindowTarget). */
	static final int SAMPLES = 4;
	private final AWTGLCanvas canvas;

	/**
	 * A canvas, not shown yet.
	 * @param listener called back on the GUI thread, context current
	 */
	GlAwtSurface(final SurfaceListener listener) {
		final GLData data = new GLData();
		data.samples = GlAwtSurface.SAMPLES;
		data.swapInterval = 0;
		this.canvas = new AWTGLCanvas(data) {
			@Override
			public void initGL() {
				System.out.println("OpenGL version: " + this.effective.majorVersion + "." + this.effective.minorVersion
						+ " (Profile: " + this.effective.profile + ")");
				GL.createCapabilities();
				OpenGL.clearColor(new Color(0.3f, 0.4f, 0.5f, 1.0f));
				OpenGL.blendFuncAuto();
				listener.surfaceCreated();
			}

			@Override
			public void paintGL() {
				if (listener.drawFrame()) {
					swapBuffers();
				}
			}
		};
	}

	@Override
	public RenderApi api() {
		return RenderApi.OPENGL;
	}

	@Override
	public Component component() {
		return this.canvas;
	}

	@Override
	public void render() {
		this.canvas.render();
	}

	@Override
	public boolean isValid() {
		return this.canvas.isValid();
	}

	@Override
	public void runWithContext(final Runnable work) {
		this.canvas.runInContext(work);
	}
}
