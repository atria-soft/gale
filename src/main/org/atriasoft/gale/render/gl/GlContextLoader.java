package org.atriasoft.gale.render.gl;

import java.nio.ByteBuffer;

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
 * <li>{@code -Dorg.lwjgl.opengl.explicitInit=true} is set here, and only here (nothing passes it on the command line: with the AWT
 * window it breaks LWJGL's own load), before any use of {@code GL} (its static initialiser would otherwise load the library and
 * {@code GL.create(FunctionProvider)} refuse with "already loaded"), then {@code GL.create(FunctionProvider)} once per window;</li>
 * <li>{@code GL.createCapabilities()} on the thread of the context, each time a device is made;</li>
 * <li>the defaults the AWT canvas gives the facade at its first render: the clear colour and the alpha blending;</li>
 * <li>when the window closes ({@link GlContextSurface#onClose}): the capabilities of that thread are dropped (a stray OpenGL call
 * then throws instead of jumping into a library SDL unloaded), the provider is destroyed, the property is put back as it was and
 * the library of the platform is loaded again, so that an AWT window opened later in the same JVM finds LWJGL as it would have
 * found it without the SDL window.</li>
 * </ul>
 * The AWT window needs none of this: its canvas loads the library and makes the capabilities itself. The state machine is tested
 * through {@link Lwjgl}, a seam, without a display.
 */
final class GlContextLoader {
	private static final Logger LOGGER = LoggerFactory.getLogger(GlContextLoader.class);
	private static final GlContextLoader INSTANCE = new GlContextLoader(new LwjglGl(), GlFacadeDefaults::apply);

	/** What the loader asks of LWJGL's OpenGL bindings and its configuration: a seam, so that its states are tested without a display. */
	interface Lwjgl {
		/**
		 * @return {@code org.lwjgl.opengl.explicitInit}, null when it is not set
		 */
		Boolean explicitInit();

		/**
		 * @param value the new value, null to leave it unset again
		 */
		void explicitInit(Boolean value);

		/**
		 * @return whether the bindings have a provider of functions (the library of the platform, or one given)
		 */
		boolean hasProvider();

		/**
		 * Give the bindings the functions of a window system.
		 * @param provider the provider
		 */
		void create(FunctionProvider provider);

		/** Load the library of the platform, as LWJGL does itself when it is not told to wait. */
		void createPlatform();

		/** Drop the provider. */
		void destroy();

		/** Load the functions of the context current on the calling thread. */
		void createCapabilities();

		/** Drop the capabilities of the calling thread. */
		void clearCapabilities();
	}

	/** LWJGL's own. */
	private static final class LwjglGl implements Lwjgl {
		@Override
		public Boolean explicitInit() {
			return Configuration.OPENGL_EXPLICIT_INIT.get();
		}

		@Override
		public void explicitInit(final Boolean value) {
			Configuration.OPENGL_EXPLICIT_INIT.set(value);
		}

		@Override
		public boolean hasProvider() {
			return GL.getFunctionProvider() != null;
		}

		@Override
		public void create(final FunctionProvider provider) {
			GL.create(provider);
		}

		@Override
		public void createPlatform() {
			GL.create();
		}

		@Override
		public void destroy() {
			GL.destroy();
		}

		@Override
		public void createCapabilities() {
			GL.createCapabilities();
		}

		@Override
		public void clearCapabilities() {
			GL.setCapabilities(null);
		}
	}

	private final Object lock = new Object();
	private final Lwjgl lwjgl;
	private final Runnable defaults;
	/** The surface the functions are asked of: the last one loaded (a second window of the process replaces the first); null when none. */
	private volatile GlContextSurface surface;
	private boolean created;
	/** The value of the property before this loader set it. */
	private Boolean explicitInitBefore;

	/**
	 * @param lwjgl LWJGL
	 * @param defaults sets the defaults of the facade on the current context
	 */
	GlContextLoader(final Lwjgl lwjgl, final Runnable defaults) {
		this.lwjgl = lwjgl;
		this.defaults = defaults;
	}

	/** The functions of the window system, as LWJGL asks for them. */
	final class Provider implements FunctionProvider {
		@Override
		public long getFunctionAddress(final CharSequence functionName) {
			final GlContextSurface current = GlContextLoader.this.surface;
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
		GlContextLoader.INSTANCE.loadOn(window);
	}

	void loadOn(final GlContextSurface window) {
		synchronized (this.lock) {
			if (this.surface != window) {
				this.surface = window;
				// the end of this window gives the bindings back (a surface that is not this one any more leaves them to the one that is)
				window.onClose(() -> this.unload(window));
			}
			if (!this.created) {
				this.explicitInitBefore = this.lwjgl.explicitInit();
				this.lwjgl.explicitInit(Boolean.TRUE);
				if (this.lwjgl.hasProvider()) {
					// something loaded the library of the platform before (a test, an AWT window): LWJGL takes the window system's functions instead
					this.lwjgl.destroy();
				}
				this.lwjgl.create(new Provider());
				this.created = true;
				GlContextLoader.LOGGER.debug("OpenGL functions of LWJGL loaded through the window");
			}
		}
		this.lwjgl.createCapabilities();
		// the same defaults as the first render of the AWT canvas
		this.defaults.run();
	}

	/**
	 * The window closes, on the thread of its context: give LWJGL back as it was before this window. Nothing when another window took
	 * the bindings over since (it gives them back when it closes) or when they were given back already.
	 * @param window the window that closes
	 */
	void unload(final GlContextSurface window) {
		synchronized (this.lock) {
			if (this.surface != window) {
				return;
			}
			// this thread's capabilities point into the library SDL is about to unload: gone before the first stray call
			this.lwjgl.clearCapabilities();
			this.lwjgl.destroy();
			this.surface = null;
			this.created = false;
			final Boolean before = this.explicitInitBefore;
			this.lwjgl.explicitInit(before);
			this.explicitInitBefore = null;
			GlContextLoader.LOGGER.debug("OpenGL functions of LWJGL given back");
			if (!Boolean.TRUE.equals(before)) {
				// as LWJGL's own initialisation would have left them: an AWT window made later in this JVM makes its capabilities from the library
				try {
					this.lwjgl.createPlatform();
				} catch (final RuntimeException | UnsatisfiedLinkError ex) {
					GlContextLoader.LOGGER.debug("The OpenGL library of the platform is not loaded again: {}", ex.toString());
				}
			}
		}
	}
}
