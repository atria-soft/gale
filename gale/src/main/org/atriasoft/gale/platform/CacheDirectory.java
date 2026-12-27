package org.atriasoft.gale.platform;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Function;

/**
 * The folder of the platform for what a program may lose and make again: Linux {@code $XDG_CACHE_HOME} ({@code ~/.cache} without it),
 * Windows {@code %LOCALAPPDATA%}, macOS {@code ~/Library/Caches}. The libraries keep theirs under {@code atriasoft/<library>}.
 */
public final class CacheDirectory {
	private CacheDirectory() {
	}

	/**
	 * A folder under the cache folder of this user; it is not made.
	 * @param under the names of the folders, from the cache folder down
	 * @return the folder, null when there is no home to put it under
	 */
	public static Path of(final String... under) {
		final String folder = CacheDirectory.of(System.getProperty("os.name", ""), System::getenv, System.getProperty("user.home"), under);
		try {
			return folder == null ? null : Path.of(folder);
		} catch (final InvalidPathException _) {
			return null;
		}
	}

	/**
	 * Same, for a given platform.
	 * @param osName the {@code os.name}: Windows..., Mac OS X / Darwin, anything else is a Unix (XDG)
	 * @param env the environment ({@code XDG_CACHE_HOME}, {@code LOCALAPPDATA})
	 * @param userHome the {@code user.home}
	 * @param under the names of the folders, from the cache folder down
	 * @return the folder, written with the separator of that platform; null when there is no base for it (no home, and on Windows no
	 *         {@code LOCALAPPDATA})
	 */
	public static String of(final String osName, final Function<String, String> env, final String userHome, final String... under) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		final boolean home = userHome != null && !userHome.isBlank();
		if (os.startsWith("windows")) {
			final String local = env.apply("LOCALAPPDATA");
			if (local != null && !local.isBlank()) {
				return CacheDirectory.join(local, "\\", under);
			}
			return home ? CacheDirectory.join(userHome + "\\AppData\\Local", "\\", under) : null;
		}
		if (!home) {
			return null;
		}
		if (os.startsWith("mac") || os.startsWith("darwin")) {
			return CacheDirectory.join(userHome + "/Library/Caches", "/", under);
		}
		// the XDG base directory specification: a relative XDG_CACHE_HOME is invalid and ignored
		final String xdg = env.apply("XDG_CACHE_HOME");
		if (xdg != null && xdg.startsWith("/")) {
			return CacheDirectory.join(xdg, "/", under);
		}
		return CacheDirectory.join(userHome + "/.cache", "/", under);
	}

	private static String join(final String base, final String separator, final String... under) {
		final StringBuilder out = new StringBuilder(base);
		if (base.endsWith(separator)) {
			out.setLength(out.length() - 1);
		}
		for (final String one : under) {
			out.append(separator).append(one);
		}
		return out.toString();
	}
}
