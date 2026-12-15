package org.atriasoft.gale.diag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Why the last session crashed, said at the next start (doc/RUNTIME.md, "Diagnostics"): a {@link SessionMarker} left by a process that
 * is gone gives {@code Crash:} lines (WARN): the session (backend, device, driver), the summary of its fatal error file
 * {@code hs_err_pid<PID>.log} when one exists ({@link HsErrSummary}: the signal, the problematic frame and its library, the first Java
 * frames) and what to do (the OpenGL backend after a crash of a graphics driver under Vulkan, an update of the driver). The marker is
 * deleted once told.
 */
public final class LastSession {
	private static final Logger LOGGER = LoggerFactory.getLogger(LastSession.class);

	/**
	 * A session that did not end cleanly.
	 * @param marker its marker
	 * @param hsErr its fatal error file, null when none was found
	 * @param summary the summary of that file, null without one
	 * @param lines the {@code Crash:} lines
	 */
	public record Crash(SessionMarker.Leftover marker, Path hsErr, HsErrSummary summary, List<String> lines) {
		public Crash {
			lines = List.copyOf(lines);
		}

		/**
		 * Whether the JVM wrote a fatal error file: a native crash, not a kill.
		 * @return true with a fatal error file
		 */
		public boolean nativeCrash() {
			return this.summary != null;
		}

		/**
		 * When it crashed: the time of the fatal error file, else of the marker.
		 * @return the time, now when unknown
		 */
		public Instant when() {
			for (final Path file : new Path[] { this.hsErr, this.marker.file() }) {
				if (file != null) {
					try {
						return Files.getLastModifiedTime(file).toInstant();
					} catch (final IOException | RuntimeException e) {
						// the next one
					}
				}
			}
			return Instant.now();
		}
	}

	private LastSession() {}

	/**
	 * Look for the sessions that did not end cleanly, log their {@code Crash:} lines and delete their markers. The fatal error files
	 * are looked for in the folder of the journal, then in the current folder and the temporary one (where a JVM started without
	 * {@code -XX:ErrorFile} writes them). Never throws.
	 * @param directory the folder of the journal (and of the markers)
	 * @return the sessions, empty when the last one ended cleanly
	 */
	public static List<Crash> check(final Path directory) {
		try {
			final List<Path> folders = List.of(directory, Path.of(System.getProperty("user.dir", ".")), Path.of(System.getProperty("java.io.tmpdir", "/tmp")));
			final List<Crash> crashes = LastSession.find(directory, ProcessHandle.current().pid(), SessionMarker::processAlive, folders,
					Diagnostics.backendHint(), System.getProperty("user.home", ""));
			for (final Crash crash : crashes) {
				for (final String line : crash.lines()) {
					LastSession.LOGGER.warn(line);
				}
				try {
					Files.deleteIfExists(crash.marker().file());
				} catch (final IOException | RuntimeException e) {
					LastSession.LOGGER.debug("The session marker {} could not be deleted: {}", crash.marker().file().getFileName(), e.toString());
				}
			}
			return crashes;
		} catch (final RuntimeException e) {
			LastSession.LOGGER.debug("The last session could not be checked: {}", e.toString());
			return List.of();
		}
	}

	/**
	 * The sessions that did not end cleanly and their lines (nothing deleted).
	 * @param directory the folder of the markers
	 * @param ownPid the pid of this process
	 * @param liveness whether a process still runs
	 * @param folders where to look for the fatal error files, in order
	 * @param backendHint how the user picks the OpenGL backend
	 * @param home the home folder, written {@code ~} in the lines
	 * @return the sessions
	 */
	static List<Crash> find(final Path directory, final long ownPid, final SessionMarker.Liveness liveness, final List<Path> folders, final String backendHint,
			final String home) {
		final List<Crash> crashes = new ArrayList<>();
		for (final SessionMarker.Leftover marker : SessionMarker.leftovers(directory, ownPid, liveness)) {
			Path hsErr = null;
			final Set<Path> seen = new LinkedHashSet<>();
			for (final Path folder : folders) {
				final Path candidate = folder.resolve("hs_err_pid" + marker.pid() + ".log");
				if (seen.add(candidate.toAbsolutePath().normalize()) && Files.isRegularFile(candidate) && LastSession.writtenSince(candidate, marker.value("started"))) {
					hsErr = candidate;
					break;
				}
			}
			final HsErrSummary summary = hsErr == null ? null : HsErrSummary.read(hsErr);
			crashes.add(new Crash(marker, summary == null ? null : hsErr, summary, LastSession.lines(marker, hsErr, summary, backendHint, home)));
		}
		return crashes;
	}

	/**
	 * Whether a fatal error file may be the one of a session: written at or after its start. The pid alone is not enough, a pid is
	 * taken again, and the file of an older process (in the temporary folder, the current folder) has the same name. A start that is
	 * unknown or cannot be read, or a time of the file that cannot be read, gives the benefit of the doubt.
	 * @param file the fatal error file
	 * @param started when the session started ({@code started} of its marker), may be empty
	 * @return false when the file is older than the session
	 */
	static boolean writtenSince(final Path file, final String started) {
		try {
			final Instant start = Instant.parse(started);
			// the start is written to the second and a file system may round the time of a file: two seconds of slack
			return !Files.getLastModifiedTime(file).toInstant().isBefore(start.minusSeconds(2));
		} catch (final IOException | RuntimeException e) {
			return true;
		}
	}

	/**
	 * The {@code Crash:} lines of a session.
	 * @param marker its marker
	 * @param hsErr its fatal error file, null without one
	 * @param summary the summary of that file, null without one
	 * @param backendHint how the user picks the OpenGL backend
	 * @param home the home folder
	 * @return the lines
	 */
	static List<String> lines(final SessionMarker.Leftover marker, final Path hsErr, final HsErrSummary summary, final String backendHint, final String home) {
		final List<String> lines = new ArrayList<>();
		final String backend = marker.value("backend");
		final String render = backend.isEmpty() ? "before its render device was made"
				: backend + " on " + marker.value("device") + ", driver " + marker.value("driver");
		final String version = marker.value("version");
		lines.add("Crash: the last session did not end cleanly (pid " + marker.pid() + ", started " + (marker.value("started").isEmpty() ? "?" : marker.value("started"))
				+ (version.isEmpty() ? "" : ", version " + version) + ", " + render + ")");
		if (summary == null) {
			lines.add("Crash: no fatal error file hs_err_pid" + marker.pid()
					+ ".log: the process was killed (kill -9, the out of memory killer, a power loss) or froze and was stopped;"
					+ " the end of the journal before this start shows what it did last");
			return lines;
		}
		lines.add("Crash: " + (summary.signal().isEmpty() ? "native crash" : summary.signal()) + "; problematic frame "
				+ (summary.problematicFrame().isEmpty() ? "unknown" : summary.problematicFrame()) + (summary.thread().isEmpty() ? "" : "; thread " + summary.thread())
				+ "; fatal error file " + LastSession.tilde(hsErr, home));
		if (!summary.javaFrames().isEmpty()) {
			lines.add("Crash: Java frames: " + String.join(" | ", summary.javaFrames()));
		}
		lines.add("Crash: advice: " + summary.advice(backend, backendHint));
		return lines;
	}

	/**
	 * A path for the journal, never more than the journal may say: under the home folder it is written {@code ~} (the name of the user
	 * never shows), anywhere else only its file name (a path such as {@code /run/media/<user>/...} or a mount under a user's name
	 * tells who and what the machine is). The home folder and the path are compared as the real paths they lead to, so a home reached
	 * through a symbolic link ({@code /home} that links to {@code /var/home}) still gives {@code ~}.
	 * @param path the path
	 * @param home the home folder
	 * @return the text
	 */
	static String tilde(final Path path, final String home) {
		return LastSession.tilde(path, home, HostOs.isWindows(), System.getenv());
	}

	/**
	 * {@link #tilde(Path, String)} for a given system: on Windows the path is written as the player knows the folders, one separator
	 * all through ({@link #windowsLabel}).
	 * @param path the path
	 * @param home the home folder
	 * @param windows whether the path is a path of Windows
	 * @param environment the environment ({@code APPDATA}, {@code LOCALAPPDATA}), read on Windows only
	 * @return the text
	 */
	static String tilde(final Path path, final String home, final boolean windows, final Map<String, String> environment) {
		if (windows) {
			return LastSession.windowsLabel(path.toAbsolutePath().normalize().toString(), home, environment);
		}
		final Path absolute = path.toAbsolutePath().normalize();
		if (!home.isEmpty()) {
			final Path root = Path.of(home).toAbsolutePath().normalize();
			final String written = LastSession.under(absolute, root);
			if (written != null) {
				return written;
			}
			final String resolved = LastSession.under(LastSession.real(absolute), LastSession.real(root));
			if (resolved != null) {
				return resolved;
			}
		}
		final Path name = absolute.getFileName();
		return name == null ? "(a path outside the home folder)" : name.toString();
	}

	/**
	 * A path of Windows for the journal: {@code %LOCALAPPDATA%\...} or {@code %APPDATA%\...} under those folders (the name of the user
	 * never shows), {@code ~\...} under the profile, only the file name anywhere else; every separator is a backslash, the case of the
	 * folders is ignored. A string, not a {@link Path}: the folders are compared as the text Windows gives them.
	 * @param path the absolute path
	 * @param home the profile folder ({@code user.home})
	 * @param environment the environment
	 * @return the text
	 */
	static String windowsLabel(final String path, final String home, final Map<String, String> environment) {
		final String[][] roots = { { "%LOCALAPPDATA%", environment.get("LOCALAPPDATA") }, { "%APPDATA%", environment.get("APPDATA") }, { "~", home } };
		for (final String[] root : roots) {
			final String rest = LastSession.windowsRest(path, root[1]);
			if (rest != null) {
				return root[0] + rest;
			}
		}
		final int cut = Math.max(path.lastIndexOf('\\'), path.lastIndexOf('/'));
		return cut < 0 || cut == path.length() - 1 ? "(a path outside the home folder)" : path.substring(cut + 1);
	}

	/** What {@code path} adds to {@code root} with backslashes ({@code ""} for the folder itself), null when it is not under it or {@code root} is no folder (a bare drive). */
	private static String windowsRest(final String path, final String root) {
		if (root == null) {
			return null;
		}
		final String folder = root.strip();
		int end = folder.length();
		while (end > 0 && (folder.charAt(end - 1) == '\\' || folder.charAt(end - 1) == '/')) {
			end--;
		}
		if (end < 3 || !path.regionMatches(true, 0, folder, 0, end) || path.length() > end && path.charAt(end) != '\\' && path.charAt(end) != '/') {
			return null;
		}
		return path.substring(end).replace('/', '\\');
	}

	/** {@code ~} followed by what {@code path} adds to {@code root}, null when it is not under it. */
	private static String under(final Path path, final Path root) {
		if (!path.startsWith(root)) {
			return null;
		}
		final String rest = root.relativize(path).toString();
		return rest.isEmpty() ? "~" : "~/" + rest;
	}

	/** The path with its symbolic links resolved as far as it exists, then the rest of it as written. */
	private static Path real(final Path path) {
		Path existing = path;
		while (existing != null && !Files.exists(existing)) {
			existing = existing.getParent();
		}
		if (existing == null) {
			return path;
		}
		try {
			return existing.toRealPath().resolve(existing.relativize(path)).normalize();
		} catch (final IOException | RuntimeException e) {
			return path;
		}
	}
}
