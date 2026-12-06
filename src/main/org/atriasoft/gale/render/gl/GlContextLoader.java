package org.atriasoft.gale.render.gl;

import java.nio.ByteBuffer;

import org.atriasoft.etk.Color;
import org.atriasoft.gale.backend3d.OpenGL;
import org.atriasoft.gale.window.GlContextSurface;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.Configuration;
import org.lwjgl.system.FunctionProvider;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gives LWJGL's OpenGL bindings the context a window made itself (lot S1.4, doc/SDL_S1.md section 2.9): the SDL3 window. LWJGL
 * loads the library of the platform by itself unless told not to; here the functions come from the window system
 * ({@link GlContextSurface#procAddress}, {@code SDL_GL_GetProcAddress}), which on Wayland is EGL where LWJGL would load GLX.
 * <ul>
 * <li>{@code -Dorg.lwjgl.opengl.explicitInit=true} (set here when it is not, before any use of {@code GL}: its static initialiser
 * would otherwise load the library and {@code GL.create(FunctionProvider)} refuse with "already loaded"), then
 * {@code GL.create(FunctionProvider)} once per process;</li>
 * <li>{@code GL.createCapabilities()} on the thread of the context, each time a device is made;</li>
 * <li>the defaults the AWT canvas gives the facade at its first render: the clear colour and the alpha blending.</li>
 * </ul>
 * The AWT window needs none of this: its canvas loads the library and makes the capabilities itself, and must not run with
 * explicit initialisation (the launch scripts set it for the SDL window only).
 */
final class GlContextLoader {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlContextLoader.class);
	private static final Object LOCK = new Object();
	/** The surface the functions are asked of: the last one loaded (a second window of the process replaces the first). */
	private static volatile GlContextSurface surface;
	private static boolean created;

	private GlContextLoader() {
	}

	/** The functions of the window system, as LWJGL asks for them. */
	private static final class Provider implements FunctionProvider {
		@Override
		public long getFunctionAddress(final CharSequence functionName) {
			final GlContextSurface current = GlContextLoader.surface;
			return current == null ? 0L : current.procAddress(functionName.toString());
		}

		@Override
		public long getFunctionAddress(final ByteBuffer functionName) {
			return this.getFunctionAddress(MemoryUtil.memASCII(functionName));
		}
	}

	/**
	 * Load LWJGL on the current context of a surface: its capabilities are made for the calling thread.
	 * @param window the surface, its context current on this thread
	 */
	static void load(final GlContextSurface window) {
		synchronized (GlContextLoader.LOCK) {
			GlContextLoader.surface = window;
			if (!GlContextLoader.created) {
				Configuration.OPENGL_EXPLICIT_INIT.set(true);
				if (GL.getFunctionProvider() != null) {
					// something loaded the library of the platform before (a test): LWJGL takes the window system's functions instead
					GL.destroy();
				}
				GL.create(new Provider());
				GlContextLoader.created = true;
				GlContextLoader.LOGGER.debug("OpenGL functions of LWJGL loaded through the window");
			}
		}
		GL.createCapabilities();
		// the same defaults as the first render of the AWT canvas
		OpenGL.clearColor(new Color(0.3f, 0.4f, 0.5f, 1.0f));
		OpenGL.blendFuncAuto();
	}
}
