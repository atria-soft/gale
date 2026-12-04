package org.atriasoft.gale.context;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.ServiceLoader;
import java.util.function.Consumer;
import java.util.function.Function;

import org.atriasoft.gale.render.RenderApi;
import org.atriasoft.gale.render.RenderBackendProvider;
import org.atriasoft.gale.window.WindowBackendProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The choice of the render backend and of the window at the start of an application (RENDER_API.md section 6). Both are
 * found by {@link ServiceLoader} (each module declares its own in {@code META-INF/services}) and chosen by name:
 * <ul>
 * <li>{@code -Dgale.backend=NAME} ({@code gl}, {@code vulkan}, {@code null}); without it the backend of the highest priority
 * that draws (OpenGL, until Vulkan becomes the default in R6bis), never the null one;</li>
 * <li>{@code -Dgale.window=NAME} ({@code awt}, {@code headless}); without it the window of the highest priority that is a
 * default for the API of the backend ({@link WindowBackendProvider#defaultFor}): AWT for OpenGL, headless for the null
 * backend. Vulkan has no default window before the SDL3 window of R6.7: {@code -Dgale.window=headless} draws it off
 * screen.</li>
 * </ul>
 * A backend that cannot run on this machine ({@link RenderBackendProvider#unavailable()}, a cheap probe made before any window
 * exists) is skipped by the default choice, which takes the next one and announces it once in the log; asked for by name it is
 * refused with the reason, never replaced (RENDER_VULKAN.md section 2). An unknown name, or a window that cannot show the API
 * of the backend, is refused with the names available.
 */
public final class Backends {
	/** The system property that names the render backend. */
	public static final String BACKEND_PROPERTY = "gale.backend";
	private static final Logger LOGGER = LoggerFactory.getLogger(Backends.class);
	/** The system property that names the window. */
	public static final String WINDOW_PROPERTY = "gale.window";

	/**
	 * What was chosen.
	 * @param backend the render backend
	 * @param window the window
	 */
	public record Selection(RenderBackendProvider backend, WindowBackendProvider window) {
	}

	private Backends() {
	}

	/**
	 * The render backends declared on the class path, the highest priority first.
	 * @return the providers
	 */
	public static List<RenderBackendProvider> renderBackends() {
		final List<RenderBackendProvider> found = new ArrayList<>();
		ServiceLoader.load(RenderBackendProvider.class, RenderBackendProvider.class.getClassLoader()).forEach(found::add);
		found.sort(Comparator.comparingInt(RenderBackendProvider::priority).reversed().thenComparing(RenderBackendProvider::name));
		return found;
	}

	/**
	 * The windows declared on the class path, the highest priority first.
	 * @return the providers
	 */
	public static List<WindowBackendProvider> windowBackends() {
		final List<WindowBackendProvider> found = new ArrayList<>();
		ServiceLoader.load(WindowBackendProvider.class, WindowBackendProvider.class.getClassLoader()).forEach(found::add);
		found.sort(Comparator.comparingInt(WindowBackendProvider::priority).reversed().thenComparing(WindowBackendProvider::name));
		return found;
	}

	/**
	 * The choice of the system properties among the declared providers.
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name or a window that cannot show the backend, with the names available
	 */
	public static Selection select() {
		return Backends.select(System.getProperty(Backends.BACKEND_PROPERTY), System.getProperty(Backends.WINDOW_PROPERTY),
				Backends.renderBackends(), Backends.windowBackends());
	}

	/**
	 * Choose among given providers.
	 * @param backendName the name asked for the backend, null or blank for the default
	 * @param windowName the name asked for the window, null or blank for the default
	 * @param backends the render backends, the highest priority first
	 * @param windows the windows, the highest priority first
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name or a window that cannot show the backend, with the names available
	 */
	public static Selection select(final String backendName, final String windowName, final List<RenderBackendProvider> backends,
			final List<WindowBackendProvider> windows) {
		return Backends.select(backendName, windowName, backends, windows, LOGGER::warn);
	}

	/**
	 * Choose among given providers, handing the announcement of a fallback to a consumer instead of the log.
	 * @param backendName the name asked for the backend, null or blank for the default
	 * @param windowName the name asked for the window, null or blank for the default
	 * @param backends the render backends, the highest priority first
	 * @param windows the windows, the highest priority first
	 * @param announcement receives the one line that tells a backend of a higher priority was skipped for it cannot run, called
	 *        at most once and only for the default choice
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name, a backend asked for that cannot run (the reason in the message), no
	 *         backend that can run, or a window that cannot show the backend, with the names available
	 */
	public static Selection select(final String backendName, final String windowName, final List<RenderBackendProvider> backends,
			final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
		final RenderBackendProvider backend = Backends.chooseBackend(backendName, backends, announcement);
		return new Selection(backend, Backends.chooseWindow(windowName, backend, windows));
	}

	/**
	 * Why a backend cannot run, null when it can: a probe that throws counts as a reason, and a blank reason is made readable.
	 */
	private static String probe(final RenderBackendProvider backend) {
		String reason;
		try {
			reason = backend.unavailable();
		} catch (final RuntimeException | LinkageError e) {
			reason = "the probe of the backend failed: " + e;
		}
		if (reason != null && reason.isBlank()) {
			reason = "no reason given";
		}
		return reason;
	}

	/** A reason on one line (the report of a probe may list the devices, one per line). */
	private static String oneLine(final String reason) {
		return reason.strip().replaceAll("\\s*\\R\\s*", "; ");
	}

	private static RenderBackendProvider chooseBackend(final String name, final List<RenderBackendProvider> backends,
			final Consumer<String> announcement) {
		if (backends.isEmpty()) {
			throw new IllegalArgumentException("No render backend found on the class path: the service file META-INF/services/"
					+ RenderBackendProvider.class.getName() + " is missing (a shaded or jlinked jar that dropped it?)");
		}
		if (Backends.isBlank(name)) {
			final List<String> skipped = new ArrayList<>();
			boolean draws = false;
			for (final RenderBackendProvider backend : backends) {
				if (backend.api() == RenderApi.NONE) {
					continue;
				}
				draws = true;
				final String reason = Backends.probe(backend);
				if (reason == null) {
					if (!skipped.isEmpty()) {
						announcement.accept(String.join("; ", skipped) + "; the render backend '" + backend.name() + "' (" + backend.api()
								+ ") is used instead (ask for one with -D" + Backends.BACKEND_PROPERTY + "=NAME to refuse any replacement)");
					}
					return backend;
				}
				skipped.add("the render backend '" + backend.name() + "' cannot run (" + Backends.oneLine(reason) + ")");
			}
			if (draws) {
				throw new IllegalArgumentException("No render backend can run: " + String.join("; ", skipped));
			}
			throw new IllegalArgumentException("No render backend draws: available " + Backends.names(backends, RenderBackendProvider::name)
					+ " (the null backend draws nothing: ask for it with -D" + Backends.BACKEND_PROPERTY + "=null)");
		}
		final String wanted = Backends.normalized(name);
		for (final RenderBackendProvider backend : backends) {
			if (backend.name().equals(wanted)) {
				final String reason = Backends.probe(backend);
				if (reason != null) {
					throw new IllegalArgumentException("The render backend '" + backend.name() + "' (-D" + Backends.BACKEND_PROPERTY
							+ ") cannot run, and no other is taken in its place: " + reason);
				}
				return backend;
			}
		}
		throw new IllegalArgumentException("Unknown render backend '" + name + "' (-D" + Backends.BACKEND_PROPERTY + "): available "
				+ Backends.names(backends, RenderBackendProvider::name));
	}

	private static WindowBackendProvider chooseWindow(final String name, final RenderBackendProvider backend,
			final List<WindowBackendProvider> windows) {
		if (windows.isEmpty()) {
			throw new IllegalArgumentException("No window found on the class path: the service file META-INF/services/"
					+ WindowBackendProvider.class.getName() + " is missing (a shaded or jlinked jar that dropped it?)");
		}
		final List<WindowBackendProvider> showing = new ArrayList<>();
		for (final WindowBackendProvider window : windows) {
			if (window.supports(backend.api())) {
				showing.add(window);
			}
		}
		if (Backends.isBlank(name)) {
			for (final WindowBackendProvider window : showing) {
				if (window.defaultFor(backend.api())) {
					return window;
				}
			}
			if (showing.isEmpty()) {
				throw new IllegalArgumentException("No window shows the render API " + backend.api() + " of the backend '" + backend.name()
						+ "': windows available " + Backends.names(windows, WindowBackendProvider::name));
			}
			throw new IllegalArgumentException("No window shows the render API " + backend.api() + " of the backend '" + backend.name()
					+ "' by default: ask for one with -D" + Backends.WINDOW_PROPERTY + "=NAME, windows for it " + Backends.names(showing, WindowBackendProvider::name));
		}
		final String wanted = Backends.normalized(name);
		for (final WindowBackendProvider window : windows) {
			if (!window.name().equals(wanted)) {
				continue;
			}
			if (!showing.contains(window)) {
				throw new IllegalArgumentException("The window '" + window.name() + "' (-D" + Backends.WINDOW_PROPERTY + ") cannot show the render API "
						+ backend.api() + " of the backend '" + backend.name() + "': windows for it " + Backends.names(showing, WindowBackendProvider::name));
			}
			return window;
		}
		throw new IllegalArgumentException("Unknown window '" + name + "' (-D" + Backends.WINDOW_PROPERTY + "): available "
				+ Backends.names(windows, WindowBackendProvider::name));
	}

	private static boolean isBlank(final String value) {
		return value == null || value.isBlank();
	}

	private static String normalized(final String name) {
		return name.trim().toLowerCase(Locale.ROOT);
	}

	private static <T> String names(final List<T> providers, final Function<T, String> name) {
		final List<String> names = new ArrayList<>();
		for (final T provider : providers) {
			names.add(name.apply(provider));
		}
		return names.isEmpty() ? "none" : String.join(", ", names);
	}
}
