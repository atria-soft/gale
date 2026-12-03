package org.atriasoft.gale.backend3d;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

import org.atriasoft.gale.render.RenderApi;

/**
 * The render API the facade ({@link OpenGL}) and {@code render.gl.GlInterop} run under (RENDER_API.md section 4, lot R2.8): the
 * API of the render backend of the window that runs ({@code context.WindowContext} sets it when it opens and gives the previous
 * one back when its loop ends on the caller), {@link RenderApi#OPENGL} before any window (the tests that drive a context by hand).
 * <ul>
 * <li>{@link RenderApi#OPENGL}: the facade calls OpenGL;</li>
 * <li>{@link RenderApi#NONE} (the null backend): the facade calls nothing. It still tracks what it is told (its accessors give
 * the tracked state back) and its queries give sane defaults (names that are never 0, a complete framebuffer, a linked program,
 * active locations, a blank image): an application built on the facade runs headless, its draws do nothing;</li>
 * <li>any other API (Vulkan, lot R6): every entry of the facade and of {@code GlInterop} throws {@link IllegalStateException},
 * no wrong draw in silence; gale itself makes no facade call there ({@link #isUsable()}).</li>
 * </ul>
 * It goes with the facade at the end of lot R4.
 */
public final class FacadeMode {
	/** The classes whose frames are the facade: the entry named in the refusal is the outermost of them. */
	private static final List<String> FACADE_CLASSES = List.of("org.atriasoft.gale.backend3d.OpenGL", "org.atriasoft.gale.render.gl.GlInterop");
	private static volatile RenderApi api = RenderApi.OPENGL;

	private FacadeMode() {}

	/**
	 * The API the facade runs under.
	 * @return the API of the render backend of the window, {@link RenderApi#OPENGL} before any window
	 */
	public static RenderApi api() {
		return FacadeMode.api;
	}

	/**
	 * Follow the render backend chosen: called by the window context when it opens, and with the value returned when it ends.
	 * @param api the API of the render backend
	 * @return the API it replaces, to give back
	 */
	public static RenderApi set(final RenderApi api) {
		final RenderApi previous = FacadeMode.api;
		FacadeMode.api = Objects.requireNonNull(api, "api");
		return previous;
	}

	/**
	 * Tell if the facade may be called: under OpenGL (it draws) and under the null backend (it does nothing).
	 * @return false under an API the facade cannot run on (Vulkan): gale then makes no facade call
	 */
	public static boolean isUsable() {
		final RenderApi current = FacadeMode.api;
		return current == RenderApi.OPENGL || current == RenderApi.NONE;
	}

	/**
	 * The check at the top of an entry of the facade that calls OpenGL.
	 * @return true when OpenGL is to be called, false under the null backend (the entry only tracks)
	 * @throws IllegalStateException under an API the facade cannot run on
	 */
	public static boolean callsGl() {
		final RenderApi current = FacadeMode.api;
		if (current == RenderApi.OPENGL) {
			return true;
		}
		if (current == RenderApi.NONE) {
			return false;
		}
		throw FacadeMode.refusal(current);
	}

	/**
	 * The check at the top of an entry of the facade that calls no OpenGL (tracking, matrices, helpers).
	 * @throws IllegalStateException under an API the facade cannot run on
	 */
	public static void check() {
		final RenderApi current = FacadeMode.api;
		if (current != RenderApi.OPENGL && current != RenderApi.NONE) {
			throw FacadeMode.refusal(current);
		}
	}

	private static IllegalStateException refusal(final RenderApi current) {
		// only the error path walks the stack: the entry the caller used is the outermost frame of the facade
		final String entry = StackWalker.getInstance().walk(frames -> {
			String outermost = "?";
			boolean inFacade = false;
			for (final StackWalker.StackFrame frame : (Iterable<StackWalker.StackFrame>) frames::iterator) {
				if (frame.getClassName().equals(FacadeMode.class.getName())) {
					continue;
				}
				if (!FacadeMode.isFacade(frame.getClassName())) {
					if (inFacade) {
						break;
					}
					continue;
				}
				inFacade = true;
				final String name = frame.getClassName();
				outermost = name.substring(name.lastIndexOf('.') + 1) + "." + frame.getMethodName();
			}
			return outermost;
		});
		return new IllegalStateException("OpenGL facade used under backend " + current.name().toLowerCase(Locale.ROOT) + " (" + entry
				+ "): draw through the render API (org.atriasoft.gale.render.RenderDevice), the facade runs on OpenGL and null only");
	}

	private static boolean isFacade(final String className) {
		for (final String facade : FacadeMode.FACADE_CLASSES) {
			if (className.equals(facade) || className.startsWith(facade + "$")) {
				return true;
			}
		}
		return false;
	}
}
