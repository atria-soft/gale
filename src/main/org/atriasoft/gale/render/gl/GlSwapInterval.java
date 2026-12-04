package org.atriasoft.gale.render.gl;

import org.lwjgl.opengl.CGL;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLX;
import org.lwjgl.opengl.GLX12;
import org.lwjgl.opengl.GLXCapabilities;
import org.lwjgl.opengl.GLXEXTSwapControl;
import org.lwjgl.opengl.GLXSGISwapControl;
import org.lwjgl.opengl.WGLCapabilities;
import org.lwjgl.opengl.WGLEXTSwapControl;
import org.lwjgl.system.Platform;

/**
 * The swap interval of the current OpenGL context (the vertical sync of the window, RENDER_VULKAN.md decision V11), set by the
 * extension of the platform: {@code GLX_EXT_swap_control} (or {@code GLX_SGI_swap_control} for an interval above 0) on Linux,
 * {@code WGL_EXT_swap_control} on Windows, {@code kCGLCPSwapInterval} on macOS. lwjgl3-awt sets {@code GLData.swapInterval}
 * when it makes the context on Windows and macOS only: on Linux the window ran at the default of the driver until gale set it
 * itself. Render thread, the context current.
 */
final class GlSwapInterval {
	private GlSwapInterval() {
	}

	/**
	 * Set the swap interval of the current context.
	 * @param interval 0 (no wait) or 1 (the vertical blank)
	 * @return why it could not be set, null when it was
	 */
	static String apply(final int interval) {
		try {
			return switch (Platform.get()) {
				case LINUX -> GlSwapInterval.glx(interval);
				case WINDOWS -> GlSwapInterval.wgl(interval);
				case MACOSX -> GlSwapInterval.cgl(interval);
			};
		} catch (final RuntimeException | LinkageError e) {
			return e.toString();
		}
	}

	private static String glx(final int interval) {
		final long display = GLX12.glXGetCurrentDisplay();
		final long drawable = GLX.glXGetCurrentDrawable();
		if (display == 0 || drawable == 0) {
			return "no current GLX drawable";
		}
		final GLXCapabilities glx = GL.createCapabilitiesGLX(display);
		if (glx.GLX_EXT_swap_control) {
			GLXEXTSwapControl.glXSwapIntervalEXT(display, drawable, interval);
			return null;
		}
		if (glx.GLX_SGI_swap_control && interval > 0) {
			final int error = GLXSGISwapControl.glXSwapIntervalSGI(interval);
			return error == 0 ? null : "glXSwapIntervalSGI(" + interval + ") failed: " + error;
		}
		return "no GLX_EXT_swap_control" + (interval > 0 ? " nor GLX_SGI_swap_control" : " (GLX_SGI_swap_control cannot set 0)");
	}

	private static String wgl(final int interval) {
		final WGLCapabilities wgl = GL.createCapabilitiesWGL();
		if (!wgl.WGL_EXT_swap_control) {
			return "no WGL_EXT_swap_control";
		}
		return WGLEXTSwapControl.wglSwapIntervalEXT(interval) ? null : "wglSwapIntervalEXT(" + interval + ") failed";
	}

	private static String cgl(final int interval) {
		final long context = CGL.CGLGetCurrentContext();
		if (context == 0) {
			return "no current CGL context";
		}
		final int error = CGL.CGLSetParameter(context, CGL.kCGLCPSwapInterval, new int[] { interval });
		return error == 0 ? null : "CGLSetParameter(kCGLCPSwapInterval, " + interval + ") failed: " + error;
	}
}
