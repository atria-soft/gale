package org.atriasoft.gale.render.gl;

import java.util.HashSet;
import java.util.Set;

import org.atriasoft.gale.render.gl.ffi.Gl;

/**
 * What a context says it is (doc/SDL_S5.md section 3.3): its version, its profile and its extensions, read once with the base
 * functions of {@link org.atriasoft.gale.render.gl.ffi.GlFunctions} before the functions of a later version or an extension are linked
 * (LWJGL's {@code GLCapabilities} did this with a class of flags). The reading is pure over a {@link Source}, tested without a context.
 *
 * @param major the major version ({@code GL_MAJOR_VERSION}, or read from {@code GL_VERSION} for a context older than 3.0)
 * @param minor the minor version
 * @param core whether the context is a core profile (a compatibility profile and a context before 3.2 are not)
 * @param extensions the extensions, such as {@code GL_KHR_debug}
 * @param version {@code GL_VERSION}, for the messages
 * @param renderer {@code GL_RENDERER}, for the messages
 */
record GlCaps(int major, int minor, boolean core, Set<String> extensions, String version, String renderer) {
	/** Where the values come from: the functions of a context, or a recorded one in a test. */
	interface Source {
		/**
		 * @param pname a parameter of {@code glGetIntegerv}
		 * @return its value (0 when the context does not know it)
		 */
		int integer(int pname);

		/**
		 * @param name a parameter of {@code glGetString}
		 * @return the string, null when there is none
		 */
		String string(int name);

		/**
		 * @param name a parameter of {@code glGetStringi}
		 * @param index the index
		 * @return the string, null when there is none
		 */
		String string(int name, int index);
	}

	/**
	 * The capabilities of a context.
	 * @param source the context
	 * @return what it says it is
	 */
	static GlCaps read(final Source source) {
		final String version = nonNull(source.string(Gl.GL_VERSION));
		final String renderer = nonNull(source.string(Gl.GL_RENDERER));
		int major = source.integer(Gl.GL_MAJOR_VERSION);
		int minor = source.integer(Gl.GL_MINOR_VERSION);
		if (major <= 0) {
			// before OpenGL 3.0 the two parameters are errors: the string is all there is
			final int parsed = parseVersion(version);
			major = parsed / 10;
			minor = parsed % 10;
		}
		final boolean core = major * 10 + minor >= 32 && (source.integer(Gl.GL_CONTEXT_PROFILE_MASK) & Gl.GL_CONTEXT_CORE_PROFILE_BIT) != 0;
		final Set<String> found = new HashSet<>();
		if (major >= 3) {
			final int count = source.integer(Gl.GL_NUM_EXTENSIONS);
			for (int i = 0; i < count; i++) {
				final String name = source.string(Gl.GL_EXTENSIONS, i);
				if (name != null && !name.isEmpty()) {
					found.add(name);
				}
			}
		}
		return new GlCaps(major, minor, core, Set.copyOf(found), version, renderer);
	}

	private static String nonNull(final String text) {
		return text == null ? "" : text;
	}

	/**
	 * The version of a {@code GL_VERSION} string.
	 * @param version the string, such as {@code 4.6 (Core Profile) Mesa 26.3.1} or {@code 2.1 Mesa 26.3.1}
	 * @return major * 10 + minor, 0 when the string does not start with a version
	 */
	static int parseVersion(final String version) {
		int i = 0;
		final String text = version == null ? "" : version.strip();
		// "OpenGL ES 3.2" is not an OpenGL this backend takes; the digits are read from the start of the string, as the spec says they come first
		int major = 0;
		int digits = 0;
		while (i < text.length() && Character.isDigit(text.charAt(i)) && digits < 3) {
			major = major * 10 + (text.charAt(i) - '0');
			i++;
			digits++;
		}
		if (digits == 0 || i >= text.length() || text.charAt(i) != '.') {
			return 0;
		}
		i++;
		int minor = 0;
		digits = 0;
		while (i < text.length() && Character.isDigit(text.charAt(i)) && digits < 1) {
			minor = text.charAt(i) - '0';
			i++;
			digits++;
		}
		return digits == 0 ? 0 : major * 10 + minor;
	}

	/**
	 * The context, for a message.
	 * @return the version and the renderer, such as {@code 'OpenGL version '4.6 (Core Profile) Mesa 26.3.1' on 'llvmpipe''}
	 */
	String describe() {
		return "OpenGL version '" + this.version + "' on '" + this.renderer + "'";
	}

	/**
	 * The version as one number.
	 * @return major * 10 + minor (46 for OpenGL 4.6)
	 */
	int versionNumber() {
		return this.major * 10 + this.minor;
	}

	/**
	 * Tell whether the context has a version of OpenGL.
	 * @param number major * 10 + minor
	 * @return true when the context is at least this version
	 */
	boolean atLeast(final int number) {
		return versionNumber() >= number;
	}

	/**
	 * Tell whether the context has an extension.
	 * @param name its name
	 * @return true when the context lists it
	 */
	boolean has(final String name) {
		return this.extensions.contains(name);
	}
}
