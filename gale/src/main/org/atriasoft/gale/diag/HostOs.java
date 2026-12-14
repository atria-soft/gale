package org.atriasoft.gale.diag;

import java.util.Locale;

/**
 * The operating system the diagnostics speak about: the advice of a crash or of a software device names Mesa packages and
 * {@code /sys/class/drm} on Linux, the graphics driver of the vendor and {@code SDL3.dll} on Windows (lot S4W.1). Pure: the name of the
 * system is a parameter, so the tests give the advice of a system they do not run on.
 */
public final class HostOs {
	private HostOs() {}

	/**
	 * Whether this machine runs Windows.
	 * @return true for Windows
	 */
	public static boolean isWindows() {
		return HostOs.isWindows(System.getProperty("os.name"));
	}

	/**
	 * Whether a system name is the one of Windows.
	 * @param osName the value of {@code os.name}, may be null
	 * @return true for Windows
	 */
	public static boolean isWindows(final String osName) {
		return osName != null && osName.toLowerCase(Locale.ROOT).contains("win") && !osName.toLowerCase(Locale.ROOT).contains("darwin");
	}

	/**
	 * Whether a system name is the one of macOS.
	 * @param osName the value of {@code os.name}, may be null
	 * @return true for macOS
	 */
	public static boolean isMac(final String osName) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		return os.contains("mac") || os.contains("darwin");
	}
}
