package org.atriasoft.gale.render.gl;

import java.awt.Component;

import org.atriasoft.gale.diag.Diagnostics;
import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.window.SurfaceListener;
import org.atriasoft.gale.window.awt.AwtSurface;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.awt.AWTGLCanvas;
import org.lwjgl.opengl.awt.GLData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The OpenGL surface of the AWT window (RENDER_API.md section 6, the OpenGL half of the former {@code ContextLWJGLAWT}): an
 * {@link AWTGLCanvas} with 4 samples, without vsync unless the window asks it ({@link #setVsync}). Its context is made at its
 * first render, on the GUI thread, and made again each time the canvas is added to a window anew (lwjgl3-awt disposes it when
 * the canvas is removed): each time the OpenGL capabilities are loaded, the swap interval is set ({@link GlSwapInterval}), the
 * listener makes the device. A render sets the swap interval
 * when the setting changed, draws one frame through the listener and swaps the buffers when it drew.
 */
final class GlAwtSurface implements AwtSurface {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlAwtSurface.class);
	/** Samples of the window: the window target of the device has them (WindowTarget). */
	static final int SAMPLES = 4;
	/** The interval of the context not set yet (a new context). */
	private static final int UNSET = -1;
	private final AWTGLCanvas canvas;
	/** The swap interval the window asks: 1 with vsync, 0 without (any thread). */
	private volatile int wantedInterval = 0;
	/** The swap interval set on the current context (GUI thread). */
	private int setInterval = GlAwtSurface.UNSET;
	/** Whether a failure to set the interval was logged (once per surface). */
	private boolean failureLogged = false;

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
				GlAwtSurface.this.setInterval = GlAwtSurface.UNSET;
				GlAwtSurface.this.applyInterval();
				listener.surfaceCreated();
			}

			@Override
			public void paintGL() {
				GlAwtSurface.this.applyInterval();
				if (listener.drawFrame()) {
					// the swap blocks on the vertical blank or on the GPU: the time of the frame spent waiting (Perf: lines)
					final long start = System.nanoTime();
					swapBuffers();
					Diagnostics.perf().gpuWait(System.nanoTime() - start);
				}
			}
		};
	}

	/** Set the swap interval asked on the current context when it is not set yet. Context current. */
	private void applyInterval() {
		final int wanted = this.wantedInterval;
		if (wanted == this.setInterval) {
			return;
		}
		// tried once per value: a context that cannot set it keeps the default of its driver
		this.setInterval = wanted;
		final String failure = GlSwapInterval.apply(wanted);
		if (failure == null) {
			LOGGER.debug("OpenGL swap interval {}", wanted);
		} else if (wanted == 0 && failure.equals(GlSwapInterval.SGI_CANNOT_ZERO)) {
			// the application asked for no vertical sync and the driver cannot give it: told once
			if (!this.failureLogged) {
				this.failureLogged = true;
				LOGGER.info("The OpenGL swap interval cannot be set to 0 ({}): the driver's default stays", failure);
			}
		} else if (wanted == 0) {
			// no vertical sync to remove (Xvfb, a driver without the extension): its default stays, as before gale set it
			LOGGER.debug("The OpenGL swap interval cannot be set to 0 ({}): the driver's default stays", failure);
		} else if (!this.failureLogged) {
			this.failureLogged = true;
			LOGGER.info("The OpenGL swap interval cannot be set to {} ({}): the driver's default stays", wanted, failure);
		}
	}

	@Override
	public void setVsync(final boolean status) {
		this.wantedInterval = status ? 1 : 0;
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
