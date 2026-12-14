package org.atriasoft.gale.diag;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the journal says of a render device, once it is made (doc/RUNTIME.md, "Diagnostics"): the backend, the device, its driver
 * and what gale enabled on it. A {@code RenderDevice} gives it ({@code RenderDevice.report()}); {@link Diagnostics} logs it as the
 * {@code Render:} lines, checks it against {@link RenderAdvice} and keeps it for the crash reports and the session marker.
 * @param backend the name of the backend ({@code vulkan}, {@code gl}, {@code null})
 * @param device the name of the device (Vulkan's deviceName, OpenGL's GL_RENDERER)
 * @param deviceType the kind of device ({@code integrated GPU}, {@code discrete GPU}, {@code virtual GPU}, {@code CPU}, {@code other}),
 *            empty when the backend does not say (OpenGL)
 * @param vendor the vendor (OpenGL's GL_VENDOR), empty when the backend does not say
 * @param driver the name of the driver (Vulkan's driverName: {@code radv}, {@code llvmpipe}, {@code NVIDIA}), empty when unknown
 * @param driverInfo the version of the driver (Vulkan's driverInfo, {@code Mesa 26.3.1}; under OpenGL what follows the version
 *            in GL_VERSION), empty when unknown
 * @param api the API and its version ({@code Vulkan 1.4.318}, {@code OpenGL 4.6 (Core Profile) Mesa 26.3.1})
 * @param validation whether a debug layer checks every call (the Vulkan validation layer, the OpenGL debug output)
 * @param details more facts, one short phrase each (optional features, extensions)
 * @param workarounds the names of the driver workarounds gale enabled on this device ({@link RenderAdvice#WORKAROUND_MESA_16948})
 */
public record RenderReport(String backend, String device, String deviceType, String vendor, String driver, String driverInfo, String api,
		boolean validation, List<String> details, Set<String> workarounds) {
	/** The pieces of a name that mark a device drawn by the processor (Mesa's llvmpipe, lavapipe, softpipe, swrast; the GDI generic renderer and the basic render driver of Microsoft). */
	private static final List<String> SOFTWARE_NAMES = List.of("llvmpipe", "lavapipe", "softpipe", "swrast", "software rasterizer",
			"gdi generic", "microsoft basic render");

	public RenderReport {
		backend = RenderReport.orEmpty(backend);
		device = RenderReport.orEmpty(device);
		deviceType = RenderReport.orEmpty(deviceType);
		vendor = RenderReport.orEmpty(vendor);
		driver = RenderReport.orEmpty(driver);
		driverInfo = RenderReport.orEmpty(driverInfo);
		api = RenderReport.orEmpty(api);
		details = details == null ? List.of() : List.copyOf(details);
		workarounds = workarounds == null ? Set.of() : Set.copyOf(workarounds);
	}

	/**
	 * A report with only the name of the backend, the device and the API (a backend that says no more, the null device).
	 * @param backend the backend
	 * @param device the device
	 * @param api the API and its version
	 * @return the report
	 */
	public static RenderReport basic(final String backend, final String device, final String api) {
		return new RenderReport(backend, device, "", "", "", "", api, false, List.of(), Set.of());
	}

	/**
	 * Whether the processor draws every frame: a device of type CPU, or a name of Mesa's software rasterizers in the name of the
	 * device or of its driver.
	 * @return true for a software device
	 */
	public boolean software() {
		return RenderReport.isSoftware(this.deviceType, this.device, this.driver, this.vendor);
	}

	/**
	 * Whether a device is drawn by the processor: the same rule as {@link #software()}, for the caller that has no report yet (the
	 * choice of the backend looks at a device before it makes it).
	 * @param deviceType the type of the device ({@code CPU}, {@code integrated GPU}), may be empty
	 * @param names the names to look in: the device, its driver, its vendor
	 * @return true for a software device
	 */
	public static boolean isSoftware(final String deviceType, final String... names) {
		if ("CPU".equalsIgnoreCase(deviceType == null ? "" : deviceType.strip())) {
			return true;
		}
		final StringBuilder all = new StringBuilder();
		for (final String name : names) {
			all.append(name == null ? "" : name).append(' ');
		}
		final String text = all.toString().toLowerCase(Locale.ROOT);
		for (final String name : RenderReport.SOFTWARE_NAMES) {
			if (text.contains(name)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The driver in one phrase: its name and its version.
	 * @return for example {@code radv Mesa 26.3.1}, {@code unknown} when the backend does not say
	 */
	public String driverText() {
		final String text = (this.driver + " " + this.driverInfo).trim();
		return text.isEmpty() ? "unknown" : text;
	}

	/**
	 * The device in one phrase: its name and its type.
	 * @return for example {@code AMD Radeon 780M (RADV PHOENIX) (integrated GPU)}
	 */
	public String deviceText() {
		return this.deviceType.isEmpty() ? this.device : this.device + " (" + this.deviceType + ")";
	}

	private static String orEmpty(final String value) {
		return value == null ? "" : value.strip();
	}
}
