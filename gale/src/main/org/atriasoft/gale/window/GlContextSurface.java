package org.atriasoft.gale.window;

/**
 * The surface of a window that makes the OpenGL context itself and loads nothing of it (lot S1.4, doc/SDL_S1.md section 2.9): the
 * SDL3 window. The window knows no OpenGL binding; the OpenGL backend finds the functions of the context through
 * {@link #procAddress} (the loader of the window system, {@code SDL_GL_GetProcAddress}), makes the context current with
 * {@link #runWithContext} and never swaps the buffers: the window does when the frame drew ({@link FrameDriver#drawFrame()}).
 * The context is current on the thread that opened the window, the thread of its loop.
 */
public interface GlContextSurface extends RenderSurface {
	/**
	 * The address of an OpenGL function of the context, as the window system loads it.
	 * @param name the name of the function, e.g. {@code glClear}
	 * @return the address, 0 when the context has no such function
	 */
	long procAddress(final String name);

	/**
	 * Run something once, when the window closes: on the thread that closes it, after the device is gone and before the context is
	 * destroyed (the functions of the context are not valid after). Several can be added; they run in the order they were added, the
	 * failure of one does not stop the others.
	 * @param action what to run
	 */
	void onClose(final Runnable action);
}
