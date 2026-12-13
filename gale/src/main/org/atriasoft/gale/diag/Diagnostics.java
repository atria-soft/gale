package org.atriasoft.gale.diag;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the journal says so that a crash or a lag can be understood (doc/RUNTIME.md, "Diagnostics"). Stable prefixes, one subject
 * each: {@code System:} and {@code Power:} once when {@code Gale.run} starts, {@code Session:} and {@code Render:} when the render
 * device is made, {@code Advice:} (WARN) for what will be slow or crash, {@code Perf:} and {@code Hitch:} from {@link FramePerf}, and
 * {@code Crash:} from {@link LastSession}. The lines never hold the name of the user or of the host, nor a path: a file under the home folder is written {@code ~/...}, any other by its name alone.
 * <p>
 * The application may say how its user picks the OpenGL backend ({@link #setBackendHint}, {@code --backend=gl} for dementia), and
 * listen for the render device ({@link #onRender}: the session marker, the crash reports). {@code -Dgale.diag.softwareExpected=true}
 * logs the advice of a software device at INFO (the checks that draw with llvmpipe or lavapipe on purpose).
 */
public final class Diagnostics {
	/** A software device is drawn on purpose (the checks on Xvfb, llvmpipe and lavapipe): its advice is logged at INFO. */
	public static final String SOFTWARE_EXPECTED_PROPERTY = "gale.diag.softwareExpected";
	private static final Logger LOGGER = LoggerFactory.getLogger(Diagnostics.class);
	private static final FramePerf PERF = FramePerf.create();
	private static final List<Consumer<RenderReport>> LISTENERS = new CopyOnWriteArrayList<>();
	private static volatile String backendHint = "-Dgale.backend=gl";
	private static volatile List<String> systemLines = List.of();
	private static volatile String sessionLine;
	private static volatile List<String> renderLines = List.of();
	private static volatile RenderReport render;
	private static boolean systemLogged;

	private Diagnostics() {}

	/**
	 * The monitor of the frames of the render loop.
	 * @return the monitor of this process
	 */
	public static FramePerf perf() {
		return Diagnostics.PERF;
	}

	/**
	 * How the user of the application picks the OpenGL backend, for the advice of a Vulkan driver that is missing or crashes.
	 * @param hint for example {@code --backend=gl}; {@code -Dgale.backend=gl} by default
	 */
	public static void setBackendHint(final String hint) {
		if (hint != null && !hint.isBlank()) {
			Diagnostics.backendHint = hint;
		}
	}

	/**
	 * How the user picks the OpenGL backend.
	 * @return the hint
	 */
	public static String backendHint() {
		return Diagnostics.backendHint;
	}

	/**
	 * Log the {@code System:} and {@code Power:} lines and the advice of the power state, once per process ({@code Gale.run} calls
	 * it before the window opens). Never throws: a failure to read the system is a DEBUG line.
	 */
	public static void logSystem() {
		synchronized (Diagnostics.class) {
			if (Diagnostics.systemLogged) {
				return;
			}
			Diagnostics.systemLogged = true;
		}
		try {
			final List<String> lines = new ArrayList<>(SystemProbe.systemLines());
			final PowerState power = PowerState.read();
			lines.add(power.line());
			Diagnostics.systemLines = List.copyOf(lines);
			for (final String line : lines) {
				Diagnostics.LOGGER.info(line);
			}
			for (final String advice : power.advice()) {
				Diagnostics.LOGGER.warn("Advice: {}", advice);
			}
		} catch (final RuntimeException e) {
			Diagnostics.LOGGER.debug("The system could not be described: {}", e.toString());
		}
	}

	/**
	 * A render device was made in a window: the {@code Session:} line (once per process), the {@code Render:} lines, the advice of
	 * the device, then the listeners. Render thread. Never throws.
	 * @param window the window in words ({@code WindowBackend.describe()})
	 * @param onScreen whether the window shows on a screen (false for the headless window, SDL's {@code offscreen} driver)
	 * @param report the device
	 * @param vsync whether the vertical sync is asked
	 */
	public static void renderReady(final String window, final boolean onScreen, final RenderReport report, final boolean vsync) {
		try {
			if (Diagnostics.sessionLine == null) {
				Diagnostics.sessionLine = "Session: " + SystemProbe.session(System.getenv(), window) + ", window " + window;
				Diagnostics.LOGGER.info(Diagnostics.sessionLine);
			}
			final List<String> lines = Diagnostics.renderLines(report, vsync);
			Diagnostics.renderLines = lines;
			Diagnostics.render = report;
			for (final String line : lines) {
				Diagnostics.LOGGER.info(line);
			}
			final boolean expected = Boolean.getBoolean(Diagnostics.SOFTWARE_EXPECTED_PROPERTY);
			for (final String advice : RenderAdvice.advice(report, RenderAdvice.graphicsCards(), System.getenv(), Diagnostics.backendHint)) {
				if (report.software() && advice.startsWith("rendering on a software device") && (!onScreen || expected)) {
					Diagnostics.LOGGER.info("Advice: {} ({})", advice, onScreen ? "expected here: -D" + Diagnostics.SOFTWARE_EXPECTED_PROPERTY + "=true" : "off screen");
				} else {
					Diagnostics.LOGGER.warn("Advice: {}", advice);
				}
			}
		} catch (final RuntimeException e) {
			Diagnostics.LOGGER.debug("The render device could not be described: {}", e.toString());
		}
		for (final Consumer<RenderReport> listener : Diagnostics.LISTENERS) {
			try {
				listener.accept(report);
			} catch (final RuntimeException e) {
				Diagnostics.LOGGER.debug("A listener of the render report failed: {}", e.toString());
			}
		}
	}

	/**
	 * The {@code Render:} lines of a device.
	 * @param report the device
	 * @param vsync whether the vertical sync is asked
	 * @return one or two lines
	 */
	static List<String> renderLines(final RenderReport report, final boolean vsync) {
		final List<String> lines = new ArrayList<>();
		final StringBuilder first = new StringBuilder("Render: ").append(report.backend()).append(" on ").append(report.deviceText());
		if (!report.vendor().isEmpty()) {
			first.append(", vendor ").append(report.vendor());
		}
		first.append(", driver ").append(report.driverText());
		if (!report.api().isEmpty()) {
			first.append(", ").append(report.api());
		}
		first.append(", ").append(report.backend().equals("vulkan") ? "validation " : "debug output ").append(report.validation() ? "on" : "off");
		first.append(", vsync ").append(vsync ? "on" : "off");
		first.append(report.software() ? ", software device" : "");
		lines.add(first.toString());
		if (!report.details().isEmpty() || !report.workarounds().isEmpty()) {
			final StringBuilder second = new StringBuilder("Render: ").append(report.backend()).append(' ').append(String.join("; ", report.details()));
			if (!report.workarounds().isEmpty()) {
				second.append(report.details().isEmpty() ? "" : "; ").append("workarounds ").append(String.join(" ", report.workarounds().stream().sorted().toList()));
			}
			lines.add(second.toString());
		}
		return List.copyOf(lines);
	}

	/**
	 * Be told of each render device made (the one made already first). The listener runs on the render thread and must not throw.
	 * @param listener the listener
	 */
	public static void onRender(final Consumer<RenderReport> listener) {
		Diagnostics.LISTENERS.add(listener);
		final RenderReport current = Diagnostics.render;
		if (current != null) {
			listener.accept(current);
		}
	}

	/**
	 * The last render device made.
	 * @return its report, null before the first one
	 */
	public static RenderReport render() {
		return Diagnostics.render;
	}

	/**
	 * The lines logged so far for the system, the session and the render device, for a crash report.
	 * @return the lines (the {@code System:} and {@code Power:} lines read now when they were not logged)
	 */
	public static List<String> summary() {
		final List<String> lines = new ArrayList<>();
		List<String> system = Diagnostics.systemLines;
		if (system.isEmpty()) {
			try {
				system = new ArrayList<>(SystemProbe.systemLines());
				system.add(PowerState.read().line());
			} catch (final RuntimeException e) {
				system = List.of("System: unknown (" + e.getClass().getSimpleName() + ")");
			}
		}
		lines.addAll(system);
		final String session = Diagnostics.sessionLine;
		lines.add(session != null ? session : "Session: " + SystemProbe.session(System.getenv(), "") + ", no window yet");
		final List<String> rendered = Diagnostics.renderLines;
		lines.addAll(rendered.isEmpty() ? List.of("Render: no device yet") : rendered);
		return lines;
	}
}
