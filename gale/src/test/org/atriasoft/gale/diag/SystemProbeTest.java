package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The System: and Session: lines: os-release, cpuinfo, meminfo, the session; never a name nor a path. */
class SystemProbeTest {
	@TempDir
	Path root;

	@Test
	void osReleaseGivesThePrettyNameWithoutItsQuotes() {
		assertEquals("Arch Linux", SystemProbe.osName(List.of("NAME=\"Arch Linux\"", "PRETTY_NAME=\"Arch Linux\"", "ID=arch"), "Linux"));
		assertEquals("Ubuntu 24.04.1 LTS", SystemProbe.osName(List.of("PRETTY_NAME='Ubuntu 24.04.1 LTS'"), "Linux"));
		assertEquals("Fedora Linux 41", SystemProbe.osName(List.of("NAME=Fedora Linux", "VERSION_ID=41"), "Linux"), "NAME and VERSION_ID without PRETTY_NAME");
		assertEquals("Linux", SystemProbe.osName(List.of(), "Linux"), "os.name without the file");
		assertEquals("A \"quoted\" $name", SystemProbe.osValue(List.of("PRETTY_NAME=\"A \\\"quoted\\\" \\$name\""), "PRETTY_NAME"));
	}

	@Test
	void cpuinfoGivesTheModelOfTheFirstProcessor() {
		assertEquals("AMD Ryzen 7 7840HS w/ Radeon 780M Graphics", SystemProbe.cpuModel(List.of("processor\t: 0", "vendor_id\t: AuthenticAMD",
				"model name\t: AMD Ryzen 7 7840HS w/ Radeon 780M Graphics", "processor\t: 1", "model name\t: something else")));
		assertEquals("Raspberry Pi 4 Model B Rev 1.4", SystemProbe.cpuModel(List.of("processor\t: 0", "Model\t\t: Raspberry Pi 4 Model B Rev 1.4")));
		assertEquals("", SystemProbe.cpuModel(List.of()));
	}

	@Test
	void meminfoGivesTheTotalInBytes() {
		assertEquals(31_984_440L * 1024L, SystemProbe.memTotalBytes(List.of("MemTotal:       31984440 kB", "MemFree:         1234 kB")));
		assertEquals(0L, SystemProbe.memTotalBytes(List.of("MemFree: 12 kB")));
		assertEquals("30.5 GiB", SystemProbe.gib(31_984_440L * 1024L));
	}

	@Test
	void theSystemLinesReadTheFilesUnderTheRoot() throws IOException {
		Files.createDirectories(this.root.resolve("etc"));
		Files.createDirectories(this.root.resolve("proc"));
		Files.writeString(this.root.resolve("etc/os-release"), "PRETTY_NAME=\"Test OS 1\"\n");
		Files.writeString(this.root.resolve("proc/cpuinfo"), "model name\t: Test CPU\n");
		Files.writeString(this.root.resolve("proc/meminfo"), "MemTotal: 2097152 kB\n");
		final Properties properties = new Properties();
		properties.setProperty("os.version", "6.17.1-test");
		properties.setProperty("os.arch", "amd64");
		properties.setProperty("java.version", "25.0.1");
		properties.setProperty("java.vendor", "Vendor");
		properties.setProperty("java.vm.name", "OpenJDK 64-Bit Server VM");
		properties.setProperty("user.name", "secret-user");
		properties.setProperty("user.home", "/home/secret-user");
		final List<String> lines = SystemProbe.systemLines(this.root, properties, 16, 2L << 30, List.of("G1 Young Generation", "G1 Old Generation"));
		assertEquals("System: Test OS 1, kernel 6.17.1-test (amd64), CPU Test CPU, 16 threads, RAM 2.0 GiB", lines.get(0));
		assertEquals("System: Java 25.0.1 (Vendor, OpenJDK 64-Bit Server VM), max heap 2.0 GiB, GC G1 Young Generation, G1 Old Generation", lines.get(1));
		for (final String line : lines) {
			assertFalse(line.contains("secret-user"), "never the name of the user: " + line);
		}
	}

	@Test
	void unreadableFilesSayUnknown() {
		final List<String> lines = SystemProbe.systemLines(this.root.resolve("missing"), new Properties(), 4, Long.MAX_VALUE, List.of());
		assertTrue(lines.get(0).contains("CPU unknown") && lines.get(0).contains("RAM unknown"), lines.get(0));
		assertTrue(lines.get(1).contains("max heap unbounded") && lines.get(1).endsWith("GC unknown"), lines.get(1));
	}

	@Test
	void theSessionIsShortWordsOnly() {
		assertEquals("x11, desktop KDE", SystemProbe.session(Map.of("XDG_SESSION_TYPE", "x11", "XDG_CURRENT_DESKTOP", "KDE"), ""));
		assertEquals("wayland, desktop ubuntu:GNOME",
				SystemProbe.session(Map.of("XDG_SESSION_TYPE", "wayland", "XDG_CURRENT_DESKTOP", "ubuntu:GNOME"), "sdl (SDL 3.2.24, video driver wayland), display 60.0 Hz"));
		assertEquals("x11, desktop none", SystemProbe.session(Map.of("DISPLAY", ":0"), ""), "a DISPLAY without XDG_SESSION_TYPE");
		assertEquals("other, desktop other", SystemProbe.session(Map.of("XDG_SESSION_TYPE", "/home/someone/x", "XDG_CURRENT_DESKTOP", "a b"), ""),
				"a path or spaces never go through");
	}

	@Test
	void aWaylandSessionWithAnX11WindowIsXWayland() {
		final Map<String, String> wayland = Map.of("XDG_SESSION_TYPE", "wayland", "XDG_CURRENT_DESKTOP", "KDE");
		assertEquals("wayland (XWayland), desktop KDE", SystemProbe.session(wayland, "sdl (SDL 3.2.24, video driver x11), display 60.0 Hz, pixel density 1.00"));
		assertEquals("wayland (XWayland), desktop KDE", SystemProbe.session(wayland, "awt (XToolkit), display 60 Hz, scale 1.00"));
		assertEquals("wayland, desktop KDE", SystemProbe.session(wayland, "awt (WLToolkit), display 60 Hz, scale 1.00"));
		assertEquals("wayland, desktop KDE", SystemProbe.session(wayland, ""), "no window yet: not known");
		assertEquals("x11, desktop KDE", SystemProbe.session(Map.of("XDG_SESSION_TYPE", "x11", "XDG_CURRENT_DESKTOP", "KDE"), "sdl (SDL 3.2.24, video driver x11)"),
				"an x11 session is x11");
	}
}
