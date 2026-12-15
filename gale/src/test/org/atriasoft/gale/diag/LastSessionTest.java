package org.atriasoft.gale.diag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The session marker, the summary of a fatal error file of the JVM and the Crash: lines at the next start. */
class LastSessionTest {
	/** The top of a fatal error file of a crash in RADV (Mesa issue 16948), shortened. */
	static final List<String> RADV_CRASH = List.of("#", "# A fatal error has been detected by the Java Runtime Environment:", "#",
			"#  SIGSEGV (0xb) at pc=0x00007f2b4c5f2b1c, pid=48213, tid=48240", "#",
			"# JRE version: OpenJDK Runtime Environment (25.0.1+8) (build 25.0.1+8)",
			"# Java VM: OpenJDK 64-Bit Server VM (25.0.1+8, mixed mode, sharing, tiered, compressed oops, g1 gc, linux-amd64)", "# Problematic frame:",
			"# C  [libvulkan_radeon.so+0x5f2b1c]  radv_shader_part_cache_get+0x1c", "#",
			"# Core dump will be written. Default location: Core dumps may be processed with \"/usr/lib/systemd/systemd-coredump\"", "#", "",
			"---------------  S U M M A R Y ------------", "", "Command Line: -Xmx2g org.atriasoft.dementia.Dementia --backend=vulkan", "",
			"---------------  T H R E A D  ---------------", "",
			"Current thread (0x00007f2b9c0b2a30):  JavaThread \"galeThread\"        [_thread_in_native, id=48240, stack(0x00007f2b5c3fe000,0x00007f2b5c4fe000) (1024K)]",
			"", "Stack: [0x00007f2b5c3fe000,0x00007f2b5c4fe000],  sp=0x00007f2b5c4fa1c0,  free space=1008k",
			"Native frames: (J=compiled Java code, A=aot compiled Java code, j=interpreted, Vv=VM code, C=native code)",
			"C  [libvulkan_radeon.so+0x5f2b1c]  radv_shader_part_cache_get+0x1c", "C  [libvulkan_radeon.so+0x5a1e02]", "",
			"Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)",
			"j  org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions.vkCmdDrawIndexed(Ljava/lang/foreign/MemorySegment;IIIII)V+17",
			"J 4321 c2 org.atriasoft.gale.render.vk.VkPass.draw(Lorg/atriasoft/gale/render/Pipeline;I)V (412 bytes) @ 0x00007f2b8d1e2f34 [0x00007f2b8d1e2c00+0x334]",
			"j  org.atriasoft.dementia.render.FogComposite.draw()V+88", "j  org.atriasoft.dementia.scene.SceneFrame.draw()V+120",
			"j  org.atriasoft.ege.Something.more()V+1", "");

	@TempDir
	Path logs;

	@Test
	void theFatalErrorFileGivesTheSignalTheFrameTheLibraryTheThreadAndTheJavaFrames() {
		final HsErrSummary summary = HsErrSummary.parse(LastSessionTest.RADV_CRASH);
		assertEquals("SIGSEGV (0xb) at pc=0x00007f2b4c5f2b1c, pid=48213, tid=48240", summary.signal());
		assertEquals("C [libvulkan_radeon.so+0x5f2b1c] radv_shader_part_cache_get+0x1c", summary.problematicFrame());
		assertEquals("libvulkan_radeon.so", summary.library());
		assertEquals("galeThread", summary.thread());
		assertEquals("OpenJDK Runtime Environment (25.0.1+8) (build 25.0.1+8)", summary.jre());
		assertEquals(List.of("j org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions.vkCmdDrawIndexed(Ljava/lang/foreign/MemorySegment;IIIII)V+17",
				"J 4321 c2 org.atriasoft.gale.render.vk.VkPass.draw(Lorg/atriasoft/gale/render/Pipeline;I)V (412 bytes)", "j org.atriasoft.dementia.render.FogComposite.draw()V+88",
				"j org.atriasoft.dementia.scene.SceneFrame.draw()V+120"), summary.javaFrames(), "the first four, without the addresses");
		assertTrue(summary.inGraphicsDriver());
	}

	@Test
	void theAdviceDependsOnTheLibraryAndTheBackend() {
		final HsErrSummary radv = HsErrSummary.parse(LastSessionTest.RADV_CRASH);
		assertEquals("a native crash in the graphics driver (libvulkan_radeon.so) under Vulkan: play with the OpenGL backend (--backend=gl), and update the driver",
				radv.advice("vulkan", "--backend=gl"));
		final HsErrSummary radeonsi = new HsErrSummary("SIGSEGV", "C [radeonsi_dri.so+0x12]", "radeonsi_dri.so", "main", List.of(), "");
		assertEquals("a native crash in the graphics driver (radeonsi_dri.so) under OpenGL: update the driver", radeonsi.advice("gl", "--backend=gl"));
		assertTrue(new HsErrSummary("SIGSEGV", "C [libnvidia-glcore.so.580+0x1]", "libnvidia-glcore.so.580", "", List.of(), "").inGraphicsDriver());
		final HsErrSummary jvm = HsErrSummary.parse(List.of("#  SIGSEGV (0xb) at pc=0x1, pid=1, tid=2", "# Problematic frame:", "# V  [libjvm.so+0xabc]  G1Something"));
		assertFalse(jvm.inGraphicsDriver());
		assertTrue(jvm.advice("vulkan", "x").contains("Java virtual machine itself"), jvm.advice("vulkan", "x"));
		final HsErrSummary java = HsErrSummary.parse(List.of("#  SIGSEGV (0xb)", "# Problematic frame:", "# J 123 c2 org.Foo.bar()V (10 bytes) @ 0x1 [0x2+0x3]"));
		assertEquals("", java.library(), "compiled Java code has no library");
	}

	@Test
	void aCrashInTheVulkanLoaderOrAnIcdBeforeTheBackendIsKnownAdvisesOpenGlLikeUnderVulkan() {
		// the probe of the default choice creates a Vulkan instance before any render device: the marker has no backend yet
		for (final String library : List.of("libvulkan.so.1", "libvulkan_radeon.so", "libvulkan_lvp.so", "libvk_swiftshader.so")) {
			final HsErrSummary crash = new HsErrSummary("SIGSEGV", "C [" + library + "+0x1]", library, "main", List.of(), "");
			assertEquals("a native crash in the graphics driver (" + library + ") under Vulkan: play with the OpenGL backend (--backend=gl), and update the driver",
					crash.advice("", "--backend=gl"));
			assertTrue(crash.inVulkanDriver());
		}
		// another driver library, backend unknown: the hint stays, as a try
		final HsErrSummary glx = new HsErrSummary("SIGSEGV", "C [libGLX_mesa.so.0+0x1]", "libGLX_mesa.so.0", "main", List.of(), "");
		assertFalse(glx.inVulkanDriver());
		assertTrue(glx.advice("", "--backend=gl").contains("try the OpenGL backend (--backend=gl)"), glx.advice("", "--backend=gl"));
		// the session that knew OpenGL keeps its own advice
		assertFalse(new HsErrSummary("SIGSEGV", "C [libvulkan.so.1+0x1]", "libvulkan.so.1", "", List.of(), "").advice("gl", "--backend=gl").contains("play with"));
	}

	@Test
	void aMarkerIsWrittenUpdatedAndDeletedAtACleanEnd() {
		final SessionMarker marker = SessionMarker.start(this.logs, "test", "1.2.3");
		assertTrue(Files.isRegularFile(marker.file()));
		assertEquals("session-" + ProcessHandle.current().pid() + ".running", marker.file().getFileName().toString());
		marker.render(new RenderReport("vulkan", "AMD Radeon 780M (RADV PHOENIX)", "integrated GPU", "", "radv", "Mesa 26.3.1", "Vulkan 1.4", false, null, Set.of()));
		final Map<String, String> values = SessionMarker.parse(SystemProbe.readLines(marker.file()));
		assertEquals("1.2.3", values.get("version"));
		assertEquals("vulkan", values.get("backend"));
		assertEquals("AMD Radeon 780M (RADV PHOENIX) (integrated GPU)", values.get("device"));
		assertEquals("radv Mesa 26.3.1", values.get("driver"));
		assertTrue(SessionMarker.leftovers(this.logs, ProcessHandle.current().pid(), (pid, started) -> false).isEmpty(), "this process's own marker is not a leftover");
		marker.close();
		assertFalse(Files.exists(marker.file()));
		marker.put("late", "value");
		assertFalse(Files.exists(marker.file()), "nothing written once closed");
	}

	/** A JVM that writes a marker, then runs a slow shutdown hook that looks at it: what the exit handlers of an application see. */
	public static final class ExitChild {
		public static void main(final String[] args) {
			final SessionMarker marker = SessionMarker.start(Path.of(args[0]), "child", "1");
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				System.out.println("hook begins: marker " + Files.exists(marker.file()));
				try {
					// long enough for the hook of the marker, which runs at the same time, to have finished
					Thread.sleep(500);
				} catch (final InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				System.out.println("hook ends: marker " + Files.exists(marker.file()));
			}, "exit-handler"));
		}
	}

	@Test
	void theMarkerOutlivesTheShutdownHooksSoACrashInTheExitHandlersIsTold() throws IOException, InterruptedException {
		final Path launcher = Path.of(System.getProperty("java.home"), "bin", "java");
		final Process child = new ProcessBuilder(launcher.toString(), "-Xmx64m", "-cp", System.getProperty("java.class.path"), ExitChild.class.getName(), this.logs.toString())
				.redirectError(ProcessBuilder.Redirect.DISCARD).start();
		final String out = new String(child.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		assertEquals(0, child.waitFor(), out);
		assertTrue(out.contains("hook begins: marker true") && out.contains("hook ends: marker true"), "still there while the exit handlers run: " + out);
		try (java.util.stream.Stream<Path> left = Files.list(this.logs)) {
			assertEquals(List.of(), left.toList(), "deleted once every hook has run");
		}
	}

	@Test
	void aMarkerOfALiveProcessIsNoLeftover() throws IOException {
		Files.writeString(this.logs.resolve("session-1234.running"), "pid=1234\nstarted=2026-12-13T10:00:00Z\n");
		Files.writeString(this.logs.resolve("session-x.running"), "pid=x\n");
		assertTrue(SessionMarker.leftovers(this.logs, 1, (pid, started) -> true).isEmpty());
		final List<SessionMarker.Leftover> gone = SessionMarker.leftovers(this.logs, 1, (pid, started) -> false);
		assertEquals(1, gone.size(), "the file with no pid in its name is skipped");
		assertEquals(1234, gone.get(0).pid());
		assertEquals(Instant.parse("2026-12-13T10:00:00Z").toString(), gone.get(0).value("started"));
	}

	@Test
	void aDeadMarkerWithThePidOfThisProcessIsALeftoverNotItsOwn() throws IOException {
		// a PID namespace (Flatpak, a container) gives the same pid to every launch: told apart by the start of the session
		final long own = ProcessHandle.current().pid();
		final Path file = this.logs.resolve("session-" + own + ".running");
		Files.writeString(file, "pid=" + own + "\nstarted=2000-01-01T00:00:00Z\nbackend=vulkan\n");
		final List<LastSession.Crash> crashes = LastSession.find(this.logs, own, SessionMarker::processAlive, List.of(this.logs), "x", "");
		assertEquals(1, crashes.size(), "written long before this process started: the session of an earlier launch");
		assertEquals(own, crashes.get(0).marker().pid());
		assertEquals(1, SessionMarker.leftovers(this.logs, own, Instant.now(), (pid, started) -> false).size());
		Files.writeString(file, "pid=" + own + "\nstarted=" + Instant.now().minusSeconds(5) + "\n");
		assertTrue(SessionMarker.leftovers(this.logs, own, Instant.now().minusSeconds(60), (pid, started) -> false).isEmpty(), "written since this process started: its own");
		assertTrue(SessionMarker.leftovers(this.logs, own, (Instant) null, (pid, started) -> false).isEmpty(), "the start of this process unknown: its own");
		assertTrue(SessionMarker.beforeProcess(Instant.parse("2026-12-13T10:00:00Z"), Instant.parse("2026-12-13T10:00:02Z")));
		assertFalse(SessionMarker.beforeProcess(Instant.parse("2026-12-13T10:00:00Z"), Instant.parse("2026-12-13T10:00:01Z")), "the marker is written to the second: a second of slack");
	}

	@Test
	void aPidTakenAgainByALaterProcessIsDead() {
		assertTrue(SessionMarker.processAlive(ProcessHandle.current().pid(), Instant.now().plusSeconds(60)));
		assertFalse(SessionMarker.processAlive(ProcessHandle.current().pid(), Instant.parse("2000-01-01T00:00:00Z")),
				"this process started after a marker of 2000: the pid was taken again");
	}

	@Test
	void aNativeCrashUnderVulkanIsToldWithItsSummaryAndAdvice() throws IOException {
		Files.writeString(this.logs.resolve("session-48213.running"),
				"pid=48213\nstarted=2026-12-13T10:00:00Z\napplication=dementia\nversion=0.9.0\nbackend=vulkan\ndevice=AMD Radeon 780M (RADV PHOENIX) (integrated GPU)\n"
						+ "driver=radv Mesa 26.3.1\n");
		Files.write(this.logs.resolve("hs_err_pid48213.log"), LastSessionTest.RADV_CRASH);
		final String home = this.logs.getParent().toString();
		final List<LastSession.Crash> crashes = LastSession.find(this.logs, 1, (pid, started) -> false, List.of(this.logs.resolve("none"), this.logs),
				"--backend=gl", home);
		assertEquals(1, crashes.size());
		final LastSession.Crash crash = crashes.get(0);
		assertTrue(crash.nativeCrash());
		final List<String> lines = crash.lines();
		assertEquals("Crash: the last session did not end cleanly (pid 48213, started 2026-12-13T10:00:00Z, version 0.9.0, vulkan on AMD Radeon 780M (RADV PHOENIX)"
				+ " (integrated GPU), driver radv Mesa 26.3.1)", lines.get(0));
		assertEquals("Crash: SIGSEGV (0xb) at pc=0x00007f2b4c5f2b1c, pid=48213, tid=48240; problematic frame C [libvulkan_radeon.so+0x5f2b1c]"
				+ " radv_shader_part_cache_get+0x1c; thread galeThread; fatal error file ~/" + this.logs.getFileName() + "/hs_err_pid48213.log", lines.get(1));
		assertTrue(lines.get(2).startsWith("Crash: Java frames: j org.atriasoft.gale.render.vk.ffi.VkDeviceFunctions.vkCmdDrawIndexed"), lines.get(2));
		assertEquals("Crash: advice: a native crash in the graphics driver (libvulkan_radeon.so) under Vulkan: play with the OpenGL backend (--backend=gl),"
				+ " and update the driver", lines.get(3));
		for (final String line : lines) {
			assertFalse(line.contains(home), "the home folder is written ~: " + line);
		}
	}

	@Test
	void aFatalErrorFileOlderThanTheSessionIsAnotherProcessWithTheSamePid() throws IOException {
		Files.writeString(this.logs.resolve("session-48213.running"), "pid=48213\nstarted=2026-12-13T10:00:00Z\nbackend=vulkan\n");
		final Path old = this.logs.resolve("hs_err_pid48213.log");
		Files.write(old, LastSessionTest.RADV_CRASH);
		Files.setLastModifiedTime(old, FileTime.from(Instant.parse("2026-12-01T08:00:00Z")));
		final List<LastSession.Crash> reused = LastSession.find(this.logs, 1, (pid, started) -> false, List.of(this.logs), "--backend=gl", "");
		assertFalse(reused.get(0).nativeCrash(), "the file of last month's process: not this session's");
		assertNull(reused.get(0).hsErr());
		Files.setLastModifiedTime(old, FileTime.from(Instant.parse("2026-12-13T10:03:00Z")));
		assertTrue(LastSession.find(this.logs, 1, (pid, started) -> false, List.of(this.logs), "--backend=gl", "").get(0).nativeCrash(), "written after the start: its own");
		Files.setLastModifiedTime(old, FileTime.from(Instant.parse("2026-12-13T09:59:59Z")));
		assertTrue(LastSession.writtenSince(old, "2026-12-13T10:00:00Z"), "a second of rounding");
		assertTrue(LastSession.writtenSince(old, ""), "no start in the marker: no way to tell");
		assertFalse(LastSession.writtenSince(old, "2026-12-13T10:30:00Z"));
	}

	@Test
	void aSessionKilledWithoutFatalErrorFileIsToldToo() throws IOException {
		Files.writeString(this.logs.resolve("session-777.running"), "pid=777\nstarted=2026-12-13T10:00:00Z\n");
		final List<LastSession.Crash> crashes = LastSession.find(this.logs, 1, (pid, started) -> false, List.of(this.logs), "x", "");
		assertEquals(1, crashes.size());
		assertFalse(crashes.get(0).nativeCrash());
		assertNull(crashes.get(0).hsErr());
		assertEquals(2, crashes.get(0).lines().size());
		assertTrue(crashes.get(0).lines().get(0).endsWith("before its render device was made)"), crashes.get(0).lines().get(0));
		assertTrue(crashes.get(0).lines().get(1).startsWith("Crash: no fatal error file hs_err_pid777.log: the process was killed"));
	}

	@Test
	void checkDeletesTheMarkersItTold() throws IOException {
		final Path marker = this.logs.resolve("session-2147483646.running");
		Files.writeString(marker, "pid=2147483646\nstarted=2026-12-13T10:00:00Z\n");
		final List<LastSession.Crash> crashes = LastSession.check(this.logs);
		assertEquals(1, crashes.size());
		assertFalse(Files.exists(marker));
		assertTrue(LastSession.check(this.logs).isEmpty(), "told once");
	}

	@Test
	void aPathUnderTheHomeIsWrittenWithATildeAndAnyOtherWithItsFileNameOnly() {
		assertEquals("~/.local/share/dementia/logs/hs_err_pid1.log", LastSession.tilde(Path.of("/home/someone/.local/share/dementia/logs/hs_err_pid1.log"), "/home/someone"));
		assertEquals("hs_err_pid1.log", LastSession.tilde(Path.of("/tmp/hs_err_pid1.log"), "/home/someone"));
		assertEquals("x", LastSession.tilde(Path.of("/home/someoneelse/x"), "/home/someone"));
		assertEquals("hs_err_pid1.log", LastSession.tilde(Path.of("/run/media/someone/USB/games/hs_err_pid1.log"), "/home/someone"), "a mount under the name of the user");
		assertEquals("hs_err_pid1.log", LastSession.tilde(Path.of("/tmp/hs_err_pid1.log"), ""), "no home known");
		assertEquals("~", LastSession.tilde(Path.of("/home/someone"), "/home/someone/"));
	}

	@Test
	void aHomeReachedThroughASymbolicLinkIsStillTheHome(@TempDir final Path base) throws IOException {
		final Path real = Files.createDirectories(base.resolve("var/home/someone/.local/share/game/logs"));
		final Path link = Files.createSymbolicLink(base.resolve("home"), base.resolve("var/home"));
		final Path file = Files.writeString(real.resolve("hs_err_pid1.log"), "x");
		final String home = link.resolve("someone").toString();
		assertEquals("~/.local/share/game/logs/hs_err_pid1.log", LastSession.tilde(file, home), "the file by its real path, the home by the link");
		assertEquals("~/.local/share/game/logs/hs_err_pid1.log", LastSession.tilde(link.resolve("someone/.local/share/game/logs/hs_err_pid1.log"), base.resolve("var/home/someone").toString()),
				"the file by the link, the home by its real path");
		assertEquals("~/.local/share/game/logs/missing.log", LastSession.tilde(link.resolve("someone/.local/share/game/logs/missing.log"), base.resolve("var/home/someone").toString()),
				"a file that does not exist yet is resolved by its folder");
		assertEquals("hs_err_pid1.log", LastSession.tilde(file, base.resolve("elsewhere").toString()));
	}

	@Test
	void aPathOfWindowsIsWrittenWithTheVariablesOfTheFoldersAndOneSeparator() {
		final Map<String, String> environment = Map.of("LOCALAPPDATA", "C:\\Users\\Anna\\AppData\\Local", "APPDATA", "C:\\Users\\Anna\\AppData\\Roaming");
		final String home = "C:\\Users\\Anna";
		assertEquals("%LOCALAPPDATA%\\Dementia\\logs\\hs_err_pid276.log",
				LastSession.windowsLabel("C:\\Users\\Anna\\AppData\\Local\\Dementia\\logs\\hs_err_pid276.log", home, environment));
		assertEquals("%APPDATA%\\Dementia", LastSession.windowsLabel("c:\\users\\anna\\appdata\\roaming\\Dementia", home, environment), "the case is ignored");
		assertEquals("~\\Games\\Dementia\\hs_err_pid1.log", LastSession.windowsLabel("C:\\Users\\Anna\\Games\\Dementia/hs_err_pid1.log", home, environment), "a slash becomes a backslash");
		assertEquals("hs_err_pid1.log", LastSession.windowsLabel("D:\\Jeux\\Dementia\\hs_err_pid1.log", home, environment), "outside the profile: the file name only");
		assertEquals("x", LastSession.windowsLabel("C:\\Users\\Annabel\\x", home, environment), "another user is not under this profile");
		assertEquals("~\\AppData\\Local\\Dementia", LastSession.windowsLabel("C:\\Users\\Anna\\AppData\\Local\\Dementia", home, Map.of()), "no variable: the profile");
		assertEquals("a.log", LastSession.windowsLabel("C:\\a.log", "C:\\", Map.of("LOCALAPPDATA", "C:")), "a bare drive is no folder");
	}

	@Test
	void theWindowsLabelIsChosenBySystemNotBySeparator() {
		assertEquals("~/x/y.log", LastSession.tilde(Path.of("/home/anna/x/y.log"), "/home/anna", false, Map.of("LOCALAPPDATA", "/home/anna/x")), "Linux ignores the variables of Windows");
	}
}
