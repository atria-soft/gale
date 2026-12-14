package org.atriasoft.gale.diag;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the fatal error file of the JVM ({@code hs_err_pid<PID>.log}, written on a native crash) says in a few lines: the signal, the
 * problematic frame and its library, the thread, the first Java frames (doc/RUNTIME.md, "Diagnostics"). Pure: {@link #parse} reads
 * lines, {@link #read} a file.
 * @param signal the signal and where ({@code SIGSEGV (0xb) at pc=0x..., pid=..., tid=...}), empty when not found
 * @param problematicFrame the problematic frame ({@code C  [libvulkan_radeon.so+0x5f2b1c]  radv_shader_part_cache_get+0x1c})
 * @param library the library of that frame ({@code libvulkan_radeon.so}), empty for Java code or when not found
 * @param thread the name of the thread that crashed, empty when not found
 * @param javaFrames the first Java frames of that thread
 * @param jre the version of the runtime
 */
public record HsErrSummary(String signal, String problematicFrame, String library, String thread, List<String> javaFrames, String jre) {
	/** The Java frames kept. */
	static final int JAVA_FRAMES = 4;
	/** The longest text kept of a frame (a symbol of C++, a Java signature). */
	private static final int MAX_FRAME = 240;
	/** The lines read at most: the summary is at the top, the Java frames of the thread soon after. */
	private static final int MAX_LINES = 4000;
	private static final Pattern LIBRARY = Pattern.compile("\\[([^\\]+]+)");
	private static final Pattern THREAD = Pattern.compile("\"([^\"]*)\"");
	/** The pieces of the name of a library of a graphics driver (lower case). */
	private static final List<String> DRIVER_LIBRARIES = List.of("libvulkan", "_dri.so", "libgallium", "libnvidia", "libglx", "libgl.so", "libegl", "libdrm",
			"libllvm", "libamdgpu", "libradeon", "libvk_", "libnvoptix", "libcuda",
			// Windows: the loader and the system's OpenGL, the drivers of NVIDIA (nvoglv64, nvwgf2umx, nvapi64, nvcuda), AMD (atio6axx,
			// atig6pxx, aticfx64, amdvlk64, amdxc64), Intel (ig*icd64, igvk64, igd*umd64) and Mesa for Windows
			"vulkan-1", "opengl32", "nvoglv", "nvwgf", "nvapi", "nvcuda", "atio6", "atig6", "aticfx", "amdvlk", "amdxc", "icd64", "igvk", "igd10", "igd11",
			"igd12", "libgallium_wgl", "vulkan_lvp", "vulkan_radeon", "vulkan_intel");
	/** The pieces of the name of a library of a Vulkan loader or driver (lower case). */
	private static final List<String> VULKAN_LIBRARIES = List.of("libvulkan", "libvk_", "vulkan-1", "amdvlk", "igvk", "vulkan_");

	public HsErrSummary {
		javaFrames = List.copyOf(javaFrames);
	}

	/**
	 * Read a fatal error file.
	 * @param file the file
	 * @return its summary, null when it cannot be read
	 */
	public static HsErrSummary read(final Path file) {
		final List<String> lines = new ArrayList<>();
		try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.ISO_8859_1)) {
			String line;
			while (lines.size() < HsErrSummary.MAX_LINES && (line = reader.readLine()) != null) {
				lines.add(line);
			}
		} catch (final IOException | RuntimeException e) {
			return null;
		}
		return HsErrSummary.parse(lines);
	}

	/**
	 * The summary of the lines of a fatal error file.
	 * @param lines the lines
	 * @return the summary (its parts empty when not found)
	 */
	public static HsErrSummary parse(final List<String> lines) {
		String signal = "";
		String frame = "";
		String thread = "";
		String jre = "";
		final List<String> javaFrames = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			final String line = lines.get(i);
			final String body = line.startsWith("#") ? line.substring(1).strip() : "";
			if (signal.isEmpty() && (body.startsWith("SIG") || body.startsWith("EXCEPTION_") || body.startsWith("Internal Error")
					|| body.startsWith("Out of Memory Error"))) {
				signal = SystemProbe.clean(body, HsErrSummary.MAX_FRAME);
			} else if (jre.isEmpty() && body.startsWith("JRE version:")) {
				jre = SystemProbe.clean(body.substring("JRE version:".length()));
			} else if (frame.isEmpty() && body.equals("Problematic frame:") && i + 1 < lines.size() && lines.get(i + 1).startsWith("#")) {
				frame = SystemProbe.clean(lines.get(i + 1).substring(1), HsErrSummary.MAX_FRAME).replaceAll("\\s+", " ");
			} else if (thread.isEmpty() && line.startsWith("Current thread")) {
				final Matcher matcher = HsErrSummary.THREAD.matcher(line);
				thread = matcher.find() ? SystemProbe.clean(matcher.group(1)) : SystemProbe.clean(line.substring("Current thread".length()));
			} else if (javaFrames.isEmpty() && line.startsWith("Java frames:")) {
				for (int j = i + 1; j < lines.size() && javaFrames.size() < HsErrSummary.JAVA_FRAMES; j++) {
					final String next = lines.get(j);
					if (next.isBlank()) {
						break;
					}
					if (next.length() > 1 && "jJvA".indexOf(next.charAt(0)) >= 0 && next.charAt(1) == ' ') {
						javaFrames.add(HsErrSummary.javaFrame(next));
					}
				}
			}
		}
		String library = "";
		if (!frame.isEmpty() && !frame.startsWith("J ") && !frame.startsWith("j ")) {
			final Matcher matcher = HsErrSummary.LIBRARY.matcher(frame);
			if (matcher.find()) {
				library = matcher.group(1).strip();
			}
		}
		return new HsErrSummary(signal, frame, library, thread, javaFrames, jre);
	}

	/** A Java frame without its addresses. */
	private static String javaFrame(final String line) {
		String frame = line;
		final int at = frame.indexOf(" @ 0x");
		if (at > 0) {
			frame = frame.substring(0, at);
		}
		return SystemProbe.clean(frame, HsErrSummary.MAX_FRAME).replaceAll("\\s+", " ");
	}

	/**
	 * Whether the crash is in a library of a graphics driver (Vulkan, Mesa's DRI and Gallium, NVIDIA's, the loader, LLVM of Mesa; on Windows
	 * the DLLs of the drivers of NVIDIA, AMD and Intel, {@code vulkan-1.dll} and {@code opengl32.dll}).
	 * @return true for a driver
	 */
	public boolean inGraphicsDriver() {
		final String name = this.library.toLowerCase(Locale.ROOT);
		if (name.isEmpty()) {
			return false;
		}
		for (final String piece : HsErrSummary.DRIVER_LIBRARIES) {
			if (name.contains(piece)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether the crash is in the Vulkan loader or in an ICD ({@code libvulkan*}, {@code libvk_*}, {@code vulkan-1.dll}, {@code amdvlk64.dll}; {@code amdxc64.dll}, the shader compiler of the AMD driver, serves OpenGL and Direct3D as well and is not one): the probe of the default choice
	 * (R6bis) loads them before the session knows its backend, so a crash there leaves a marker without backend and is Vulkan's all the same.
	 * @return true for a Vulkan library
	 */
	public boolean inVulkanDriver() {
		final String name = this.library.toLowerCase(Locale.ROOT);
		for (final String piece : HsErrSummary.VULKAN_LIBRARIES) {
			if (name.contains(piece)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * What to do after this crash.
	 * @param backend the backend of the session that crashed ({@code vulkan}, {@code gl}), empty when unknown
	 * @param backendHint how the user picks the OpenGL backend
	 * @return the advice
	 */
	public String advice(final String backend, final String backendHint) {
		if (this.inGraphicsDriver()) {
			if (backend.equals("vulkan") || backend.isEmpty() && this.inVulkanDriver()) {
				return "a native crash in the graphics driver (" + this.library + ") under Vulkan: play with the OpenGL backend (" + backendHint
						+ "), and update the driver";
			}
			if (backend.equals("gl")) {
				return "a native crash in the graphics driver (" + this.library + ") under OpenGL: update the driver";
			}
			return "a native crash in the graphics driver (" + this.library + "): update the driver; under Vulkan, try the OpenGL backend (" + backendHint + ")";
		}
		final String lower = this.library.toLowerCase(Locale.ROOT);
		if (lower.startsWith("libsdl") || lower.startsWith("sdl3")) {
			return "a native crash in SDL (" + this.library + "): update SDL3, or report it with the fatal error file";
		}
		if (lower.equals("libjvm.so") || lower.equals("jvm.dll")) {
			return "a crash of the Java virtual machine itself (" + this.library + "): update Java, or report it with the fatal error file";
		}
		if (this.library.isEmpty()) {
			return "a native crash: report it with the fatal error file";
		}
		return "a native crash in " + this.library + ": report it with the fatal error file";
	}
}
