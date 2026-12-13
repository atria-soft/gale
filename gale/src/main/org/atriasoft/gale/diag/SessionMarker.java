package org.atriasoft.gale.diag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A small file that says a session runs (doc/RUNTIME.md, "Diagnostics"): {@code session-<PID>.running} in the folder of the journal,
 * with the pid, the start time, the version of the application, then the backend, the device and the driver once the render device
 * is made. It is deleted when the JVM ends through Java (a normal exit, {@code System.exit}, SIGTERM), as late as Java allows:
 * {@link java.io.File#deleteOnExit}, which runs after every shutdown hook of the application has finished, so that a native crash in
 * the exit handlers (the window and the device closed by a hook) still leaves the marker and is told at the next start. A native
 * crash, a kill -9, the out of memory killer or a power loss leave it too, and {@link LastSession} finds it at the next start. One
 * file per process, so that two sessions side by side do not mix. Only a crash of the JVM's own last steps (after the hooks and
 * the deletion of the files) escapes, and {@code Runtime.halt}, which skips them all.
 */
public final class SessionMarker {
	static final String PREFIX = "session-";
	static final String SUFFIX = ".running";
	private static final Logger LOGGER = LoggerFactory.getLogger(SessionMarker.class);

	/** Whether a process of a marker still runs. */
	@FunctionalInterface
	public interface Liveness {
		/**
		 * @param pid the pid of the marker
		 * @param started when the session of the marker started, null when unknown
		 * @return true when that process still runs (a live process that started after the marker is another one with the same pid)
		 */
		boolean alive(long pid, Instant started);
	}

	/**
	 * A marker left by a session.
	 * @param file the file
	 * @param pid its pid
	 * @param values what it says ({@code started}, {@code backend}, {@code device}, {@code driver}...)
	 */
	public record Leftover(Path file, long pid, Map<String, String> values) {
		public Leftover {
			values = Map.copyOf(values);
		}

		/**
		 * A value of the marker.
		 * @param key the key
		 * @return the value, empty when absent
		 */
		public String value(final String key) {
			return this.values.getOrDefault(key, "");
		}
	}

	private final Path file;
	private final Map<String, String> values = new LinkedHashMap<>();
	private boolean closed;

	private SessionMarker(final Path file) {
		this.file = file;
	}

	/**
	 * Write the marker of this process and delete it when the JVM ends through Java. A marker that cannot be written is a DEBUG line:
	 * nothing more is lost than the report at the next start.
	 * @param directory the folder of the journal
	 * @param application the name of the application
	 * @param version its version
	 * @return the marker
	 */
	public static SessionMarker start(final Path directory, final String application, final String version) {
		final long pid = ProcessHandle.current().pid();
		final SessionMarker marker = new SessionMarker(directory.resolve(SessionMarker.PREFIX + pid + SessionMarker.SUFFIX));
		synchronized (marker) {
			marker.values.put("pid", Long.toString(pid));
			marker.values.put("started", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString());
			marker.values.put("application", SystemProbe.clean(application));
			marker.values.put("version", SystemProbe.clean(version));
			marker.write();
		}
		// the file goes at the very end of the exit (DeleteOnExitHook runs after all the shutdown hooks); the hook only stops the writes
		marker.file.toFile().deleteOnExit();
		Runtime.getRuntime().addShutdownHook(new Thread(marker::stopWriting, "session-marker"));
		return marker;
	}

	/**
	 * Add the render device to the marker (a listener of {@link Diagnostics#onRender}).
	 * @param report the device
	 */
	public void render(final RenderReport report) {
		this.put("backend", report.backend());
		this.put("device", report.deviceText());
		this.put("driver", report.driverText());
	}

	/**
	 * Set a value and write the marker again.
	 * @param key the key (a word)
	 * @param value the value (one line)
	 */
	public synchronized void put(final String key, final String value) {
		if (this.closed) {
			return;
		}
		this.values.put(key, SystemProbe.clean(value));
		this.write();
	}

	/** The JVM is exiting: nothing is written again (the file is deleted at the very end of the exit, {@code deleteOnExit}). */
	private synchronized void stopWriting() {
		this.closed = true;
	}

	/** The session ends cleanly: the marker is deleted. */
	public synchronized void close() {
		if (this.closed) {
			return;
		}
		this.closed = true;
		try {
			Files.deleteIfExists(this.file);
		} catch (final IOException | RuntimeException e) {
			SessionMarker.LOGGER.debug("The session marker {} could not be deleted: {}", this.file.getFileName(), e.toString());
		}
	}

	/**
	 * The file of the marker.
	 * @return the file
	 */
	public Path file() {
		return this.file;
	}

	private void write() {
		final StringBuilder text = new StringBuilder();
		for (final Map.Entry<String, String> entry : this.values.entrySet()) {
			text.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
		}
		try {
			Files.createDirectories(this.file.getParent());
			final Path temporary = this.file.resolveSibling(this.file.getFileName() + ".tmp");
			Files.writeString(temporary, text, StandardCharsets.UTF_8);
			try {
				Files.move(temporary, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (final AtomicMoveNotSupportedException e) {
				Files.move(temporary, this.file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (final IOException | RuntimeException e) {
			SessionMarker.LOGGER.debug("The session marker {} could not be written: {}", this.file.getFileName(), e.toString());
		}
	}

	/**
	 * The markers of the sessions that did not end cleanly: every {@code session-<PID>.running} of the folder but this process's,
	 * whose process is gone. A marker with this process's pid is this process's own when it was written since this process
	 * started; one written before is a dead session's, whose pid this process took (a PID namespace: Flatpak, a container, where the
	 * pids start again), and it is a leftover.
	 * @param directory the folder of the journal
	 * @param ownPid the pid of this process
	 * @param liveness whether a process still runs
	 * @return the markers, oldest pid first
	 */
	public static List<Leftover> leftovers(final Path directory, final long ownPid, final Liveness liveness) {
		return SessionMarker.leftovers(directory, ownPid, ProcessHandle.current().info().startInstant().orElse(null), liveness);
	}

	/**
	 * {@link #leftovers(Path, long, Liveness)} with the start of this process given.
	 * @param directory the folder of the journal
	 * @param ownPid the pid of this process
	 * @param ownStart when this process started, null when unknown (a marker with its pid is then its own)
	 * @param liveness whether a process still runs
	 * @return the markers, oldest pid first
	 */
	static List<Leftover> leftovers(final Path directory, final long ownPid, final Instant ownStart, final Liveness liveness) {
		final List<Leftover> found = new ArrayList<>();
		final List<Path> files = new ArrayList<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, SessionMarker.PREFIX + "*" + SessionMarker.SUFFIX)) {
			for (final Path file : stream) {
				files.add(file);
			}
		} catch (final IOException | RuntimeException e) {
			return found;
		}
		files.sort(null);
		for (final Path file : files) {
			final String name = file.getFileName().toString();
			final long pid;
			try {
				pid = Long.parseLong(name.substring(SessionMarker.PREFIX.length(), name.length() - SessionMarker.SUFFIX.length()));
			} catch (final NumberFormatException e) {
				continue;
			}
			final Map<String, String> values = SessionMarker.parse(SystemProbe.readLines(file));
			final Instant started = SessionMarker.instant(values.get("started"));
			if (pid == ownPid && !SessionMarker.beforeProcess(started, ownStart)) {
				continue;
			}
			if (!liveness.alive(pid, started)) {
				found.add(new Leftover(file, pid, values));
			}
		}
		return found;
	}

	/**
	 * Whether a marker was written before a process started: not the process's own, the pid is another session's. Written at the
	 * start of its session, to the second, so a second of slack.
	 * @param started when the session of the marker started, null when unknown
	 * @param processStart when the process started, null when unknown
	 * @return true when the marker is older than the process
	 */
	static boolean beforeProcess(final Instant started, final Instant processStart) {
		return started != null && processStart != null && started.isBefore(processStart.minusSeconds(1));
	}

	/**
	 * Whether a process runs: it exists and did not start after the session of the marker (else its pid was taken again).
	 * @param pid the pid
	 * @param started when the session of the marker started, null when unknown
	 * @return true when it runs
	 */
	public static boolean processAlive(final long pid, final Instant started) {
		final Optional<ProcessHandle> handle = ProcessHandle.of(pid);
		if (handle.isEmpty() || !handle.get().isAlive()) {
			return false;
		}
		if (started == null) {
			return true;
		}
		final Optional<Instant> start = handle.get().info().startInstant();
		// a second of slack: the marker is written a moment after the process started
		return start.isEmpty() || !start.get().isAfter(started.plusSeconds(1));
	}

	/**
	 * The values of a marker ({@code key=value} lines).
	 * @param lines the lines
	 * @return the values in their order
	 */
	static Map<String, String> parse(final List<String> lines) {
		final Map<String, String> values = new LinkedHashMap<>();
		for (final String line : lines) {
			final int equal = line.indexOf('=');
			if (equal > 0) {
				values.put(line.substring(0, equal).strip(), line.substring(equal + 1).strip());
			}
		}
		return values;
	}

	private static Instant instant(final String text) {
		if (text == null) {
			return null;
		}
		try {
			return Instant.parse(text);
		} catch (final DateTimeParseException e) {
			return null;
		}
	}
}
