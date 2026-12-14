package org.atriasoft.gale.diag;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a render device tells about the speed and the crashes to come (doc/RUNTIME.md, "Diagnostics"): a software device, a driver
 * of the table of known bugs, a debug layer. Pure but for {@link #graphicsCards()}, which lists the cards of {@code /sys/class/drm}
 * to name the package of the missing driver. The advice depends on the system (lot S4W.1): Linux names the package of Mesa that misses,
 * Windows only tells to update the driver of the card at its vendor, never a Linux package.
 */
public final class RenderAdvice {
	/** The name of gale's workaround of Mesa issue 16948 in {@link RenderReport#workarounds()} (gale-vk {@code VulkanDevice}). */
	public static final String WORKAROUND_MESA_16948 = "mesa-16948";

	/**
	 * A graphics card of the machine.
	 * @param vendor the vendor ({@code AMD}, {@code Intel}, {@code NVIDIA}, or the PCI id)
	 * @param kernelDriver the kernel driver bound to it ({@code amdgpu}, {@code i915}, {@code xe}, {@code nouveau}, {@code nvidia}), empty when none
	 */
	public record Card(String vendor, String kernelDriver) {}

	/**
	 * A driver version with a known bug.
	 * @param backend the backend it hits ({@code vulkan}, {@code gl})
	 * @param driver a piece of the name of the driver, lower case ({@code radv})
	 * @param from the first version hit, {@code major.minor.patch} of Mesa
	 * @param to the last version hit
	 * @param reference where the bug is described
	 * @param what what happens
	 * @param fixedIn the first version fixed
	 * @param workaround the name of gale's workaround in {@link RenderReport#workarounds()}, null when gale has none
	 */
	public record KnownIssue(String backend, String driver, String from, String to, String reference, String what, String fixedIn, String workaround) {}

	/** The table of the driver versions with a known bug. */
	public static final List<KnownIssue> KNOWN_ISSUES = List.of(
			new KnownIssue("vulkan", "radv", "26.3.0", "26.3.1", "Mesa issue 16948",
					"a crash in radv_shader_part_cache_get at the first draw of a shader that writes gl_FragDepth", "26.3.2",
					RenderAdvice.WORKAROUND_MESA_16948));

	private static final Pattern MESA_VERSION = Pattern.compile("Mesa (\\d+)\\.(\\d+)(?:\\.(\\d+))?");

	private RenderAdvice() {}

	/**
	 * The advice for a render device, one phrase each (logged at WARN after {@code Advice: }).
	 * @param report the device
	 * @param cards the graphics cards of the machine
	 * @param environment the environment (the variables that force a software driver)
	 * @param backendHint how the user picks the OpenGL backend ({@code --backend=gl} for a game, {@code -Dgale.backend=gl} by default)
	 * @return the advice, empty when nothing
	 */
	public static List<String> advice(final RenderReport report, final List<Card> cards, final Map<String, String> environment, final String backendHint) {
		return RenderAdvice.advice(report, cards, environment, backendHint, HostOs.isWindows());
	}

	/**
	 * The advice for a render device of a given system.
	 * @param report the device
	 * @param cards the graphics cards of the machine (always empty on Windows)
	 * @param environment the environment (the variables that force a software driver)
	 * @param backendHint how the user picks the OpenGL backend
	 * @param windows true for the advice of Windows, false for Linux
	 * @return the advice, empty when nothing
	 */
	public static List<String> advice(final RenderReport report, final List<Card> cards, final Map<String, String> environment, final String backendHint,
			final boolean windows) {
		final List<String> advice = new ArrayList<>();
		if (report.software()) {
			advice.add(RenderAdvice.software(report, cards, environment, backendHint, windows));
		}
		final String known = RenderAdvice.knownIssue(report, backendHint);
		if (known != null) {
			advice.add(known);
		}
		if (report.validation()) {
			advice.add(report.backend().equals("vulkan")
					? "the Vulkan validation layer is on (-Dgale.debug=true): every call is checked and the frames are much slower; it is meant for debugging"
					: "the debug output of " + report.backend() + " is on (-Dgale.debug=true): slower, meant for debugging");
		}
		return advice;
	}

	/**
	 * The advice for a software device: slow, and the package that likely misses.
	 * @param report the device (software)
	 * @param cards the graphics cards of the machine
	 * @param environment the environment
	 * @param backendHint how the user picks the OpenGL backend
	 * @return the advice
	 */
	static String software(final RenderReport report, final List<Card> cards, final Map<String, String> environment, final String backendHint) {
		return RenderAdvice.software(report, cards, environment, backendHint, false);
	}

	/**
	 * The advice for a software device of a given system.
	 * @param report the device (software)
	 * @param cards the graphics cards of the machine
	 * @param environment the environment
	 * @param backendHint how the user picks the OpenGL backend
	 * @param windows true for the advice of Windows
	 * @return the advice
	 */
	static String software(final RenderReport report, final List<Card> cards, final Map<String, String> environment, final String backendHint,
			final boolean windows) {
		final boolean vulkan = report.backend().equals("vulkan");
		final StringBuilder text = new StringBuilder("rendering on a software device (").append(report.deviceText())
				.append("): the processor draws every frame, it will be slow");
		final List<String> forced = new ArrayList<>();
		for (final String name : vulkan ? List.of("VK_DRIVER_FILES", "VK_ICD_FILENAMES") : List.of("LIBGL_ALWAYS_SOFTWARE", "GALLIUM_DRIVER", "MESA_LOADER_DRIVER_OVERRIDE")) {
			final String value = environment.get(name);
			if (value != null && !value.isBlank() && !value.equals("0")) {
				forced.add(name);
			}
		}
		if (!forced.isEmpty()) {
			text.append("; ").append(String.join(" and ", forced)).append(forced.size() == 1 ? " is" : " are").append(" set and may force it");
		}
		if (windows) {
			// no /sys/class/drm and no package of Mesa: the driver comes from the vendor of the card
			text.append("; update the graphics driver from the vendor of the card (NVIDIA, AMD or Intel), a virtual machine or a remote session has"
					+ " no graphics card of its own");
			if (vulkan) {
				text.append("; the Vulkan driver is installed with it (vulkan-1.dll finds no device otherwise)");
			}
		} else if (cards.isEmpty()) {
			text.append("; no graphics card is listed in /sys/class/drm (a virtual machine, or a container without /dev/dri)");
		}
		if (!windows) {
			for (final Card card : cards) {
				text.append("; ").append(RenderAdvice.missingDriver(card, vulkan));
			}
		}
		if (vulkan) {
			text.append("; or try the OpenGL backend (").append(backendHint).append(')');
		}
		return text.toString();
	}

	/**
	 * What likely misses for a card to draw.
	 * @param card the card
	 * @param vulkan true for the Vulkan driver, false for OpenGL
	 * @return the phrase
	 */
	static String missingDriver(final Card card, final boolean vulkan) {
		final String kernel = card.kernelDriver().isEmpty() ? "no kernel driver" : "kernel driver " + card.kernelDriver();
		final String head = "the " + card.vendor() + " card (" + kernel + ") ";
		if (card.kernelDriver().isEmpty()) {
			return head + "has no kernel driver bound: the system does not use it";
		}
		return switch (card.vendor()) {
			case "AMD" -> head + (vulkan ? "seems to miss its Vulkan driver: install vulkan-radeon (Arch) or mesa-vulkan-drivers (Debian, Ubuntu, Fedora)"
					: "is not used by OpenGL: check that mesa is installed and that the session may open /dev/dri (the render group)");
			case "Intel" -> head + (vulkan ? "seems to miss its Vulkan driver: install vulkan-intel (Arch) or mesa-vulkan-drivers (Debian, Ubuntu, Fedora)"
					: "is not used by OpenGL: check that mesa is installed and that the session may open /dev/dri (the render group)");
			case "NVIDIA" -> card.kernelDriver().equals("nouveau")
					? head + (vulkan ? "seems to miss its Vulkan driver: install vulkan-nouveau (Arch) or mesa-vulkan-drivers (Debian, Ubuntu, Fedora), or the NVIDIA driver"
							: "is not used by OpenGL: check that mesa is installed, or install the NVIDIA driver")
					: head + "seems to miss the user part of its driver: install nvidia-utils (Arch) or the NVIDIA driver package of the distribution, of the"
							+ " same version as the kernel module";
			default -> head + "is not used: check its " + (vulkan ? "Vulkan" : "OpenGL") + " driver";
		};
	}

	/**
	 * The advice of the table of known bugs for the driver of a device.
	 * @param report the device
	 * @param backendHint how the user picks the OpenGL backend
	 * @return the advice, null when the driver has no known bug
	 */
	static String knownIssue(final RenderReport report, final String backendHint) {
		final int[] version = RenderAdvice.mesaVersion(report.driverInfo());
		if (version == null) {
			return null;
		}
		final String driver = report.driver().toLowerCase(Locale.ROOT);
		for (final KnownIssue issue : RenderAdvice.KNOWN_ISSUES) {
			if (!issue.backend().equals(report.backend()) || !driver.contains(issue.driver())) {
				continue;
			}
			if (RenderAdvice.compare(version, RenderAdvice.parse(issue.from())) < 0 || RenderAdvice.compare(version, RenderAdvice.parse(issue.to())) > 0) {
				continue;
			}
			final String head = report.driverText() + " has a known bug (" + issue.reference() + ": " + issue.what() + "); ";
			if (issue.workaround() == null) {
				return head + "update the driver to Mesa " + issue.fixedIn() + " or later";
			}
			if (report.workarounds().contains(issue.workaround())) {
				return head + "gale's workaround is on (" + issue.workaround() + "); updating the driver to Mesa " + issue.fixedIn() + " or later is still advised";
			}
			return head + "gale's workaround could not be enabled on this device: expect a crash; update the driver to Mesa " + issue.fixedIn()
					+ " or later, or use the OpenGL backend (" + backendHint + ")";
		}
		return null;
	}

	/**
	 * The version of Mesa in a text of a driver ({@code Mesa 26.3.1}, {@code 4.6 (Core Profile) Mesa 26.3.1-arch1.1}).
	 * @param text the text
	 * @return major, minor, patch; null when no version of Mesa is in it
	 */
	static int[] mesaVersion(final String text) {
		final Matcher matcher = RenderAdvice.MESA_VERSION.matcher(text);
		if (!matcher.find()) {
			return null;
		}
		return new int[] { Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)), matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3)) };
	}

	private static int[] parse(final String version) {
		final String[] parts = version.split("\\.");
		return new int[] { Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]) };
	}

	private static int compare(final int[] a, final int[] b) {
		for (int i = 0; i < 3; i++) {
			if (a[i] != b[i]) {
				return Integer.compare(a[i], b[i]);
			}
		}
		return 0;
	}

	/**
	 * The graphics cards of this machine.
	 * @return the cards of {@code /sys/class/drm}
	 */
	public static List<Card> graphicsCards() {
		return RenderAdvice.graphicsCards(Path.of("/"));
	}

	/**
	 * The graphics cards under a root: each {@code card<N>} of {@code sys/class/drm} (not its connectors), its PCI vendor and the
	 * name of the kernel driver bound to it.
	 * @param root the root of the file system (a folder of the tests)
	 * @return the cards, in the order of their names
	 */
	static List<Card> graphicsCards(final Path root) {
		final List<Path> entries = new ArrayList<>();
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(root.resolve("sys/class/drm"), "card[0-9]*")) {
			for (final Path entry : stream) {
				if (entry.getFileName().toString().matches("card[0-9]+")) {
					entries.add(entry);
				}
			}
		} catch (final IOException | RuntimeException e) {
			return List.of();
		}
		entries.sort(null);
		final List<Card> cards = new ArrayList<>();
		for (final Path entry : entries) {
			final String id = SystemProbe.readFirst(entry.resolve("device/vendor")).toLowerCase(Locale.ROOT);
			final String vendor = switch (id) {
				case "0x1002" -> "AMD";
				case "0x8086" -> "Intel";
				case "0x10de" -> "NVIDIA";
				case "" -> "unknown";
				default -> "PCI vendor " + id;
			};
			String kernel = "";
			try {
				final Path driver = entry.resolve("device/driver");
				if (Files.isSymbolicLink(driver)) {
					kernel = Files.readSymbolicLink(driver).getFileName().toString();
				}
			} catch (final IOException | RuntimeException e) {
				kernel = "";
			}
			cards.add(new Card(vendor, kernel));
		}
		return cards;
	}
}
