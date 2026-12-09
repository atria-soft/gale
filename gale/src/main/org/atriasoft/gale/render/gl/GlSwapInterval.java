package org.atriasoft.gale.render.gl;

import org.lwjgl.opengl.CGL;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLX;
import org.lwjgl.opengl.GLX11;
import org.lwjgl.opengl.GLX12;
import org.lwjgl.opengl.GLX13;
import org.lwjgl.opengl.GLX14;
import org.lwjgl.opengl.GLXCapabilities;
import org.lwjgl.opengl.GLXEXTSwapControl;
import org.lwjgl.opengl.GLXSGISwapControl;
import org.lwjgl.opengl.WGLCapabilities;
import org.lwjgl.opengl.WGLEXTSwapControl;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Platform;

/**
 * The swap interval of the current OpenGL context (the vertical sync of the window, RENDER_VULKAN.md decision V11), set by the
 * extension of the platform: {@code GLX_EXT_swap_control}, else {@code GLX_MESA_swap_control} (LWJGL has no binding for it:
 * {@code glXSwapIntervalMESA} is called by its address), else {@code GLX_SGI_swap_control} for an interval above 0 (it refuses 0:
 * the driver's default stays, {@link #SGI_CANNOT_ZERO}) on Linux,
 * {@code WGL_EXT_swap_control} on Windows, {@code kCGLCPSwapInterval} on macOS. lwjgl3-awt sets {@code GLData.swapInterval}
 * when it makes the context on Windows and macOS only: on Linux the window ran at the default of the driver until gale set it
 * itself. Render thread, the context current.
 */
final class GlSwapInterval {
	/** The answer of {@link #apply} for 0 when only {@code GLX_SGI_swap_control} exists: it cannot set 0, the application is told once. */
	static final String SGI_CANNOT_ZERO = "only GLX_SGI_swap_control is available, which cannot set an interval of 0";

	/** The GLX extension that sets the interval. */
	enum GlxPlan {
		/** {@code glXSwapIntervalEXT}: 0 and 1. */
		EXT,
		/** {@code glXSwapIntervalMESA}: 0 and 1. */
		MESA,
		/** {@code glXSwapIntervalSGI}: 1 and above. */
		SGI,
		/** Only SGI, which refuses 0. */
		SGI_CANNOT_ZERO,
		/** Nothing to set it with. */
		NONE
	}

	private GlSwapInterval() {
	}

	/**
	 * What sets the interval, from the extensions the display offers: EXT, else MESA, else SGI (an interval above 0 only).
	 * @param ext {@code GLX_EXT_swap_control}
	 * @param mesa {@code GLX_MESA_swap_control} (and its function)
	 * @param sgi {@code GLX_SGI_swap_control}
	 * @param interval the interval asked, 0 or 1
	 * @return the plan
	 */
	static GlxPlan plan(final boolean ext, final boolean mesa, final boolean sgi, final int interval) {
		if (ext) {
			return GlxPlan.EXT;
		}
		if (mesa) {
			return GlxPlan.MESA;
		}
		if (sgi) {
			return interval > 0 ? GlxPlan.SGI : GlxPlan.SGI_CANNOT_ZERO;
		}
		return GlxPlan.NONE;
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
		final long mesaFunction = GlSwapInterval.mesaFunction(display);
		switch (GlSwapInterval.plan(glx.GLX_EXT_swap_control, mesaFunction != 0, glx.GLX_SGI_swap_control, interval)) {
			case EXT:
				GLXEXTSwapControl.glXSwapIntervalEXT(display, drawable, interval);
				return null;
			case MESA:
				final int refused = JNI.invokeI(interval, mesaFunction);
				return refused == 0 ? null : "glXSwapIntervalMESA(" + interval + ") failed: " + refused;
			case SGI:
				final int error = GLXSGISwapControl.glXSwapIntervalSGI(interval);
				return error == 0 ? null : "glXSwapIntervalSGI(" + interval + ") failed: " + error;
			case SGI_CANNOT_ZERO:
				return GlSwapInterval.SGI_CANNOT_ZERO;
			case NONE:
			default:
				return "no GLX_EXT_swap_control, GLX_MESA_swap_control nor GLX_SGI_swap_control";
		}
	}

	/** The address of {@code glXSwapIntervalMESA} when the screen of the context offers {@code GLX_MESA_swap_control}, else 0. */
	private static long mesaFunction(final long display) {
		final int[] screen = new int[1];
		if (GLX13.glXQueryContext(display, GLX.glXGetCurrentContext(), GLX13.GLX_SCREEN, screen) != 0) {
			return 0;
		}
		final String extensions = GLX11.glXQueryExtensionsString(display, screen[0]);
		if (extensions == null || !(" " + extensions + " ").contains(" GLX_MESA_swap_control ")) {
			return 0;
		}
		return GLX14.glXGetProcAddress("glXSwapIntervalMESA");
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
