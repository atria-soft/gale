package org.atriasoft.gale.window.pick;

import java.util.Map;

/**
 * The kind of graphical session the program runs in, read from the environment. A {@code Robot} reads the screen on X11,
 * Windows and macOS; under Wayland it gets a black image (or nothing), so only the portal can pick there.
 */
public enum SessionKind {
	/** A Wayland session (a native window or XWayland: the screen is not readable by a client either way). */
	WAYLAND,
	/** An X11 session. */
	X11,
	/** Anything else: Windows, macOS, or a unix with neither variable (a console). */
	OTHER;

	/**
	 * Read the session kind.
	 * @param environment the environment variables ({@code System.getenv()})
	 * @param osName the {@code os.name} property
	 * @return the kind
	 */
	public static SessionKind detect(final Map<String, String> environment, final String osName) {
		final String os = osName == null ? "" : osName.toLowerCase();
		if (os.contains("win") || os.contains("mac")) {
			return OTHER;
		}
		final String type = environment.get("XDG_SESSION_TYPE");
		if ("wayland".equalsIgnoreCase(type) || notEmpty(environment.get("WAYLAND_DISPLAY"))) {
			return WAYLAND;
		}
		if ("x11".equalsIgnoreCase(type) || notEmpty(environment.get("DISPLAY"))) {
			return X11;
		}
		return OTHER;
	}

	private static boolean notEmpty(final String value) {
		return value != null && !value.isEmpty();
	}
}
