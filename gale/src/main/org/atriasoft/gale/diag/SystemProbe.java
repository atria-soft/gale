package org.atriasoft.gale.diag;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * The machine in a few lines for the journal (doc/RUNTIME.md, "Diagnostics"): the system, the processor, the memory, the Java
 * runtime and the session. Read from {@code /etc/os-release}, {@code /proc/cpuinfo}, {@code /proc/meminfo}, the system properties
 * and the environment, under a root that the tests replace. Never the name of the user nor of the host, never a path.
 */
public final class SystemProbe {
	private static final double GIB = 1024.0 * 1024.0 * 1024.0;
	/** The longest text kept from a file of the system (a name of distribution, of processor). */
	private static final int MAX_TEXT = 96;

	private SystemProbe() {}

	/**
	 * The {@code System:} lines of this machine and this JVM.
	 * @return two lines
	 */
	public static List<String> systemLines() {
		final Runtime runtime = Runtime.getRuntime();
		return SystemProbe.systemLines(Path.of("/"), System.getProperties(), runtime.availableProcessors(), runtime.maxMemory(),
				SystemProbe.collectors());
	}

	/** The names of the garbage collectors, none in a runtime without the module {@code java.management} (a jlink image). */
	private static List<String> collectors() {
		try {
			final List<String> gcs = new ArrayList<>();
			for (final GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
				gcs.add(bean.getName());
			}
			return gcs;
		} catch (final LinkageError e) {
			return List.of();
		}
	}

	/**
	 * The {@code System:} lines.
	 * @param root the root of the file system ({@code /}, a folder of the tests)
	 * @param properties the system properties ({@code os.version}, {@code os.arch}, {@code java.*})
	 * @param threads the processors the JVM sees
	 * @param maxHeap the largest heap, bytes ({@code Long.MAX_VALUE} when unbounded)
	 * @param collectors the names of the garbage collectors
	 * @return two lines: the system, then Java
	 */
	static List<String> systemLines(final Path root, final Properties properties, final int threads, final long maxHeap, final List<String> collectors) {
		List<String> osRelease = SystemProbe.readLines(root.resolve("etc/os-release"));
		if (osRelease.isEmpty()) {
			osRelease = SystemProbe.readLines(root.resolve("usr/lib/os-release"));
		}
		final String os = SystemProbe.osName(osRelease, properties.getProperty("os.name", "?"));
		final String cpu = SystemProbe.cpuModel(SystemProbe.readLines(root.resolve("proc/cpuinfo")));
		final long ram = SystemProbe.memTotalBytes(SystemProbe.readLines(root.resolve("proc/meminfo")));
		final String system = "System: " + os + ", kernel " + properties.getProperty("os.version", "?") + " (" + properties.getProperty("os.arch", "?")
				+ "), CPU " + (cpu.isEmpty() ? "unknown" : cpu) + ", " + threads + " threads, RAM " + (ram > 0 ? SystemProbe.gib(ram) : "unknown");
		final String java = "System: Java " + properties.getProperty("java.version", "?") + " (" + properties.getProperty("java.vendor", "?") + ", "
				+ properties.getProperty("java.vm.name", "?") + "), max heap " + (maxHeap == Long.MAX_VALUE ? "unbounded" : SystemProbe.gib(maxHeap)) + ", GC "
				+ (collectors.isEmpty() ? "unknown" : String.join(", ", collectors));
		return List.of(system, java);
	}

	/**
	 * The session of the desktop: {@code XDG_SESSION_TYPE} and {@code XDG_CURRENT_DESKTOP}, each as short words. A wayland session
	 * whose window is an X11 client ({@code XWayland}: the video driver of SDL is {@code x11}, or the toolkit of AWT is
	 * {@code XToolkit}) says so: it is not the native Wayland the word alone suggests, and it changes the input, the scale and the
	 * presentation.
	 * @param environment the environment
	 * @param window the window in words ({@code WindowBackend.describe()}), empty before it is open
	 * @return for example {@code x11, desktop KDE} or {@code wayland (XWayland), desktop KDE}
	 */
	static String session(final Map<String, String> environment, final String window) {
		String type = environment.get("XDG_SESSION_TYPE");
		if (type == null || type.isBlank()) {
			type = environment.containsKey("WAYLAND_DISPLAY") ? "wayland" : environment.containsKey("DISPLAY") ? "x11" : "none";
		}
		final String desktop = environment.get("XDG_CURRENT_DESKTOP");
		final String shown = SystemProbe.word(type) + (type.equals("wayland") && SystemProbe.x11Window(window) ? " (XWayland)" : "");
		return shown + ", desktop " + (desktop == null || desktop.isBlank() ? "none" : SystemProbe.word(desktop));
	}

	/**
	 * Whether a window is an X11 client: SDL's {@code video driver x11}, AWT's {@code XToolkit}.
	 * @param window the window in words, as {@code WindowBackend.describe()} gives it
	 * @return true for an X11 window
	 */
	static boolean x11Window(final String window) {
		return window.contains("video driver x11") || window.contains("XToolkit");
	}

	/**
	 * The name of the distribution: {@code PRETTY_NAME} of os-release, else {@code NAME} and {@code VERSION_ID}.
	 * @param lines the lines of os-release, empty when it cannot be read
	 * @param fallback what to give without them ({@code os.name})
	 * @return the name
	 */
	static String osName(final List<String> lines, final String fallback) {
		final String pretty = SystemProbe.osValue(lines, "PRETTY_NAME");
		if (!pretty.isEmpty()) {
			return pretty;
		}
		final String name = SystemProbe.osValue(lines, "NAME");
		if (name.isEmpty()) {
			return fallback;
		}
		final String version = SystemProbe.osValue(lines, "VERSION_ID");
		return version.isEmpty() ? name : name + " " + version;
	}

	/**
	 * A value of os-release: the quotes and the escapes of its shell syntax removed.
	 * @param lines the lines
	 * @param key the key
	 * @return the value, empty when absent
	 */
	static String osValue(final List<String> lines, final String key) {
		final String prefix = key + "=";
		for (final String line : lines) {
			if (!line.startsWith(prefix)) {
				continue;
			}
			String value = line.substring(prefix.length()).strip();
			if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'') && value.charAt(value.length() - 1) == value.charAt(0)) {
				value = value.substring(1, value.length() - 1);
			}
			return SystemProbe.clean(value.replace("\\\"", "\"").replace("\\$", "$").replace("\\`", "`").replace("\\\\", "\\"));
		}
		return "";
	}

	/**
	 * The model of the processor: {@code model name} of /proc/cpuinfo (x86), else {@code Hardware} or {@code Model} (ARM).
	 * @param lines the lines of /proc/cpuinfo
	 * @return the model, empty when unknown
	 */
	static String cpuModel(final List<String> lines) {
		for (final String key : List.of("model name", "Hardware", "Model", "cpu model")) {
			for (final String line : lines) {
				final int colon = line.indexOf(':');
				if (colon > 0 && line.substring(0, colon).strip().equals(key)) {
					final String value = SystemProbe.clean(line.substring(colon + 1).replaceAll("\\s+", " "));
					if (!value.isEmpty()) {
						return value;
					}
				}
			}
		}
		return "";
	}

	/**
	 * The memory of the machine: {@code MemTotal} of /proc/meminfo.
	 * @param lines the lines of /proc/meminfo
	 * @return bytes, 0 when unknown
	 */
	static long memTotalBytes(final List<String> lines) {
		for (final String line : lines) {
			if (line.startsWith("MemTotal:")) {
				final String[] parts = line.substring("MemTotal:".length()).strip().split("\\s+");
				try {
					final long value = Long.parseLong(parts[0]);
					return parts.length > 1 && parts[1].equalsIgnoreCase("kB") ? value * 1024L : value;
				} catch (final NumberFormatException e) {
					return 0L;
				}
			}
		}
		return 0L;
	}

	/**
	 * Bytes in gibibytes, one decimal.
	 * @param bytes the bytes
	 * @return for example {@code 30.6 GiB}
	 */
	static String gib(final long bytes) {
		return String.format(Locale.ROOT, "%.1f GiB", bytes / SystemProbe.GIB);
	}

	/**
	 * A value of the environment as short words: letters, digits, dots, dashes, colons (a path or a name never goes through).
	 * @param value the value
	 * @return the value, or {@code other}
	 */
	static String word(final String value) {
		return value.matches("[A-Za-z0-9._:-]{1,48}") ? value : "other";
	}

	/**
	 * Text of a file of the system for one line of the journal: no control character, at most {@value #MAX_TEXT} characters.
	 * @param value the text
	 * @return the text cleaned
	 */
	static String clean(final String value) {
		return SystemProbe.clean(value, SystemProbe.MAX_TEXT);
	}

	/**
	 * Text for one line of the journal: no control character, at most {@code max} characters.
	 * @param value the text
	 * @param max the longest text kept
	 * @return the text cleaned
	 */
	static String clean(final String value, final int max) {
		final String flat = value.replaceAll("\\p{Cntrl}", " ").strip();
		return flat.length() > max ? flat.substring(0, max) : flat;
	}

	/**
	 * The lines of a small file of the system.
	 * @param file the file
	 * @return its lines, empty when it cannot be read
	 */
	static List<String> readLines(final Path file) {
		try {
			return Files.readAllLines(file, StandardCharsets.UTF_8);
		} catch (final IOException | RuntimeException e) {
			return List.of();
		}
	}

	/**
	 * The first line of a small file of the system (sysfs).
	 * @param file the file
	 * @return the line stripped, empty when it cannot be read
	 */
	static String readFirst(final Path file) {
		final List<String> lines = SystemProbe.readLines(file);
		return lines.isEmpty() ? "" : SystemProbe.clean(lines.get(0));
	}
}
