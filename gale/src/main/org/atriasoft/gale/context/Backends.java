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
 * <li>{@code -Dgale.window=NAME} ({@code awt}, {@code headless}, {@code sdl}); without it the window of the highest priority
 * that is a default for the API of the backend ({@link WindowBackendProvider#defaultFor}): AWT for OpenGL, headless for the
 * null backend, SDL3 for Vulkan when SDL3 is installed (lot R6.7; without it Vulkan has no default window and is skipped);
 * {@code -Dgale.window=headless} draws Vulkan off screen;</li>
 * <li>the preference of the application ({@code GaleApplication.setPreferredWindow}, lot S1.7): without {@code -Dgale.window}, the
 * window it names when it shows the API of the backend and its probe ({@link WindowBackendProvider#unavailable}) says nothing,
 * else the default window of the API and one {@code WARN} line with the reason. {@code -Dgale.window} always wins. A window taken
 * for the preference is also given a {@link Selection#fallback()}, the default window of the API, for the case where it passes its
 * probe and then fails to open ({@link WindowContext#create}); a window pinned by {@code -Dgale.window} has none.</li>
 * </ul>
 * A backend that cannot run on this machine ({@link RenderBackendProvider#unavailable()}, a cheap probe made before any window
 * exists) is skipped by the default choice, which takes the next one and announces it once in the log; asked for by name it is
 * refused with the reason, never replaced (RENDER_VULKAN.md section 2). An unknown name, or a window that cannot show the API
 * of the backend, is refused with the names available.
 * <p>
 * Each render backend is a module of its own (doc/RENDER_R5.md): {@code org.atriasoft:gale-gl}, {@code gale-vk} and
 * {@code gale-null}, that an application takes at runtime scope. A backend of gale asked for by name whose module is not on the
 * class path is refused with the name of the module to add, and so is a class path without any backend.
 */
public final class Backends {
	/** The system property that names the render backend. */
	public static final String BACKEND_PROPERTY = "gale.backend";
	/** The system property that names the window. */
	public static final String WINDOW_PROPERTY = "gale.window";
	private static final Logger LOGGER = LoggerFactory.getLogger(Backends.class);

	/**
	 * A render backend of gale and the module that brings it (doc/RENDER_R5.md).
	 * @param backend the name of the backend ({@code -Dgale.backend})
	 * @param module the Maven coordinates of its module, without version
	 * @param draws false for the null backend
	 */
	private record Module(String backend, String module, boolean draws) {
	}

	/** The render backends of gale, in the order of the messages. */
	private static final List<Module> MODULES = List.of(new Module("gl", "org.atriasoft:gale-gl", true),
			new Module("vulkan", "org.atriasoft:gale-vk", true), new Module("null", "org.atriasoft:gale-null", false));

	/**
	 * What was chosen.
	 * @param backend the render backend
	 * @param window the window
	 * @param fallback the window to open instead when {@code window} cannot open after its probe said nothing (the default window
	 *        of the API), only when {@code window} is the application's preference and nothing pinned it with
	 *        {@code -Dgale.window}; null otherwise (a window that was asked for is never replaced)
	 */
	public record Selection(RenderBackendProvider backend, WindowBackendProvider window, WindowBackendProvider fallback) {
		/**
		 * A choice with no fallback.
		 * @param backend the render backend
		 * @param window the window
		 */
		public Selection(final RenderBackendProvider backend, final WindowBackendProvider window) {
			this(backend, window, null);
		}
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
	 * @throws IllegalArgumentException for an unknown name, a backend asked for that cannot run (the reason in the message), no
	 *         backend that can run, or a window that cannot show the backend, with the names available
	 */
	public static Selection select() {
		return Backends.select(null);
	}

	/**
	 * The choice of the system properties and of the preference of the application among the declared providers.
	 * @param preferredWindow the window the application prefers ({@code GaleApplication.setPreferredWindow}), null or blank for none
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name, a backend asked for that cannot run (the reason in the message), no
	 *         backend that can run, or a window that cannot show the backend, with the names available
	 */
	public static Selection select(final String preferredWindow) {
		return Backends.select(System.getProperty(Backends.BACKEND_PROPERTY), System.getProperty(Backends.WINDOW_PROPERTY), preferredWindow,
				Backends.renderBackends(), Backends.windowBackends(), LOGGER::warn);
	}

	/**
	 * Choose among given providers.
	 * @param backendName the name asked for the backend, null or blank for the default
	 * @param windowName the name asked for the window, null or blank for the default
	 * @param backends the render backends, the highest priority first
	 * @param windows the windows, the highest priority first
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name, a backend asked for that cannot run (the reason in the message), no
	 *         backend that can run, or a window that cannot show the backend, with the names available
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
		return Backends.choose(backendName, windowName, null, backends, windows, announcement);
	}

	/**
	 * Choose among given providers with the preference of the application, handing the announcement of a fallback to a consumer
	 * instead of the log.
	 * @param backendName the name asked for the backend, null or blank for the default
	 * @param windowName the name asked for the window, null or blank for the default; it wins over the preference
	 * @param preferredWindow the window the application prefers, null or blank for none: taken when it shows the API of the backend
	 *        and its probe says nothing, else the default window of the API is taken and the announcement tells why
	 * @param backends the render backends, the highest priority first
	 * @param windows the windows, the highest priority first
	 * @param announcement receives the one line that tells a backend of a higher priority was skipped for it cannot run, or the
	 *        preferred window cannot open (both in the same line when both happen), called at most once
	 * @return the backend and the window
	 * @throws IllegalArgumentException for an unknown name, a backend asked for that cannot run (the reason in the message), no
	 *         backend that can run, or a window that cannot show the backend, with the names available
	 */
	public static Selection select(final String backendName, final String windowName, final String preferredWindow,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
		return Backends.choose(backendName, windowName, preferredWindow, backends, windows, announcement);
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

	private static Selection choose(final String backendName, final String windowName, final String preferredWindow,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
		if (backends.isEmpty()) {
			throw new IllegalArgumentException("No render backend found on the class path: add at runtime scope the modules of the ones "
					+ "the application runs, " + Backends.modules(true) + " (doc/RENDER_R5.md of gale); or the service file META-INF/services/"
					+ RenderBackendProvider.class.getName() + " is missing (a shaded or jlinked jar that dropped it?)");
		}
		if (windows.isEmpty()) {
			throw new IllegalArgumentException("No window found on the class path: the service file META-INF/services/"
					+ WindowBackendProvider.class.getName() + " is missing (a shaded or jlinked jar that dropped it?)");
		}
		if (!Backends.isBlank(windowName) && !Backends.hasWindowNamed(windows, Backends.normalized(windowName))) {
			throw new IllegalArgumentException("Unknown window '" + windowName + "' (-D" + Backends.WINDOW_PROPERTY + "): available "
					+ Backends.names(windows, WindowBackendProvider::name));
		}
		if (Backends.isBlank(backendName)) {
			return Backends.chooseByPriority(windowName, preferredWindow, backends, windows, announcement);
		}
		final String wanted = Backends.normalized(backendName);
		for (final RenderBackendProvider backend : backends) {
			if (backend.name().equals(wanted)) {
				// the window first: a window that cannot show the API is refused without probing (a probe costs an instance)
				final Pick preferred = Backends.preferredPick(windowName, preferredWindow, backend, windows);
				final WindowBackendProvider window = preferred.window() != null ? preferred.window() : Backends.chooseWindow(windowName, backend, windows);
				final String reason = Backends.probe(backend);
				if (reason != null) {
					throw new IllegalArgumentException("The render backend '" + backend.name() + "' (-D" + Backends.BACKEND_PROPERTY
							+ ") cannot run, and no other is taken in its place: " + reason);
				}
				if (preferred.warning() != null) {
					announcement.accept(Backends.replacement(preferred.warning(), window, backend));
				}
				return new Selection(backend, window, preferred.window() != null ? preferred.fallback() : null);
			}
		}
		for (final Module module : Backends.MODULES) {
			if (module.backend().equals(wanted)) {
				throw new IllegalArgumentException("The render backend '" + wanted + "' (-D" + Backends.BACKEND_PROPERTY
						+ ") is not on the class path: add the module " + module.module() + " at runtime scope (doc/RENDER_R5.md of gale); available "
						+ Backends.names(backends, RenderBackendProvider::name));
			}
		}
		throw new IllegalArgumentException("Unknown render backend '" + backendName + "' (-D" + Backends.BACKEND_PROPERTY + "): available "
				+ Backends.names(backends, RenderBackendProvider::name));
	}

	/**
	 * The modules of the render backends of gale, with the name of each backend, for a message.
	 * @param withNull whether the null backend is named
	 * @return the list, as {@code org.atriasoft:gale-gl (gl), ...}
	 */
	private static String modules(final boolean withNull) {
		final List<String> names = new ArrayList<>();
		for (final Module module : Backends.MODULES) {
			if (withNull || module.draws()) {
				names.add(module.module() + " (" + module.backend() + ")");
			}
		}
		return String.join(", ", names);
	}

	/**
	 * The default choice: the backends that draw by decreasing priority, the first that the window asked for (or its default)
	 * can show and that has no reason not to run wins; the ones the window cannot show are skipped without a probe.
	 */
	private static Selection chooseByPriority(final String windowName, final String preferredWindow,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
		final List<String> skipped = new ArrayList<>();
		RenderBackendProvider windowRefused = null;
		boolean draws = false;
		boolean probeFailed = false;
		for (final RenderBackendProvider backend : backends) {
			if (backend.api() == RenderApi.NONE) {
				continue;
			}
			draws = true;
			final Pick pick = Backends.windowFor(windowName, preferredWindow, backend, windows);
			final WindowBackendProvider window = pick.window();
			if (window == null) {
				if (windowRefused == null) {
					windowRefused = backend;
				}
				skipped.add("the render backend '" + backend.name() + "' (" + backend.api() + ") is skipped, "
						+ (Backends.isBlank(windowName) ? "no window shows it by default" + Backends.windowReasons(backend, windows)
								: "the window '" + Backends.normalized(windowName) + "' cannot show it"));
				continue;
			}
			final String reason = Backends.probe(backend);
			if (reason == null) {
				final List<String> lines = new ArrayList<>();
				if (!skipped.isEmpty()) {
					lines.add(String.join("; ", skipped) + "; the render backend '" + backend.name() + "' (" + backend.api()
							+ ") is used instead (ask for one with -D" + Backends.BACKEND_PROPERTY + "=NAME to refuse any replacement)");
				}
				if (pick.warning() != null) {
					// a backend skipped for the same window already gave its reason: it is not said twice
					lines.add(pick.why() != null && !skipped.isEmpty() && String.join("; ", skipped).contains(pick.why())
							? pick.warning().replace("(" + pick.why() + ")", "(for the reason given above)") : pick.warning());
				}
				if (!lines.isEmpty()) {
					announcement.accept(String.join("; ", lines));
				}
				return new Selection(backend, window, pick.fallback());
			}
			probeFailed = true;
			skipped.add("the render backend '" + backend.name() + "' cannot run (" + Backends.oneLine(reason) + ")");
		}
		if (!draws) {
			throw new IllegalArgumentException("No render backend draws: available " + Backends.names(backends, RenderBackendProvider::name)
					+ " (the null backend draws nothing: ask for it with -D" + Backends.BACKEND_PROPERTY + "=null; the modules "
					+ Backends.modules(false) + " bring the ones that draw, at runtime scope)");
		}
		if (!probeFailed && windowRefused != null) {
			// nothing was probed: the usual refusal of the window, for the backend of the highest priority
			Backends.chooseWindow(windowName, windowRefused, windows);
		}
		throw new IllegalArgumentException("No render backend can run: " + String.join("; ", skipped));
	}

	/**
	 * Why the windows that show the API of the backend cannot open on this machine ({@link WindowBackendProvider#unavailable}), as a
	 * suffix for a message: empty when none gives a reason. A probe that throws counts as a reason.
	 */
	private static String windowReasons(final RenderBackendProvider backend, final List<WindowBackendProvider> windows) {
		final List<String> reasons = new ArrayList<>();
		for (final WindowBackendProvider window : windows) {
			if (!window.supports(backend.api())) {
				continue;
			}
			String reason;
			try {
				reason = window.unavailable(backend.api());
			} catch (final RuntimeException | LinkageError e) {
				reason = "the probe of the window failed: " + e;
			}
			if (reason != null) {
				reasons.add("the window '" + window.name() + "' cannot open (" + Backends.oneLine(reason.isBlank() ? "no reason given" : reason) + ")");
			}
		}
		return reasons.isEmpty() ? "" : " (" + String.join("; ", reasons) + ")";
	}

	/**
	 * A window found for a backend.
	 * @param window the window, null when there is none
	 * @param warning the line that tells the preferred window of the application was not taken, null when it was or none was asked
	 * @param why the reason inside {@code warning} (the probe of the window), null when there is none
	 * @param fallback the default window of the API, for a window taken for the preference of the application, null otherwise
	 */
	private record Pick(WindowBackendProvider window, String warning, String why, WindowBackendProvider fallback) {
		Pick(final WindowBackendProvider window, final String warning) {
			this(window, warning, null, null);
		}
	}

	/**
	 * The window that shows the API of the backend for the name asked, else for the preference of the application, else its
	 * default; {@code window} is null when there is none.
	 */
	private static Pick windowFor(final String name, final String preferred, final RenderBackendProvider backend,
			final List<WindowBackendProvider> windows) {
		final Pick preference = Backends.preferredPick(name, preferred, backend, windows);
		if (preference.window() != null) {
			return preference;
		}
		final String wanted = Backends.isBlank(name) ? null : Backends.normalized(name);
		for (final WindowBackendProvider window : windows) {
			if (!window.supports(backend.api())) {
				continue;
			}
			if (wanted == null ? window.defaultFor(backend.api()) : window.name().equals(wanted)) {
				return new Pick(window, preference.warning() == null ? null : Backends.replacement(preference.warning(), window, backend),
						preference.why(), null);
			}
		}
		return new Pick(null, null);
	}

	/** The line of a preferred window that is not taken, with the window that replaces it. */
	private static String replacement(final String why, final WindowBackendProvider window, final RenderBackendProvider backend) {
		return why + "; the window '" + window.name() + "' (" + backend.api() + ") is used instead (ask for one with -D" + Backends.WINDOW_PROPERTY
				+ "=NAME to refuse any replacement)";
	}

	/**
	 * The preference of the application (lot S1.7), when no window is named with {@code -Dgale.window}. The window is taken when it
	 * shows the API of the backend and its probe says nothing. A window that cannot show the API is not a failure (the null backend,
	 * a test) and gives no warning; one that can but cannot open here, or that is unknown, gives the beginning of the line of the
	 * announcement (the choice adds the window that replaces it).
	 */
	private static Pick preferredPick(final String name, final String preferred, final RenderBackendProvider backend,
			final List<WindowBackendProvider> windows) {
		if (!Backends.isBlank(name) || Backends.isBlank(preferred)) {
			return new Pick(null, null);
		}
		final String wanted = Backends.normalized(preferred);
		for (final WindowBackendProvider window : windows) {
			if (!window.name().equals(wanted)) {
				continue;
			}
			if (!window.supports(backend.api())) {
				LOGGER.debug("The preferred window '{}' cannot show the render API {}: the default window of the API is taken", wanted, backend.api());
				return new Pick(null, null);
			}
			String reason;
			try {
				reason = window.unavailable(backend.api());
			} catch (final RuntimeException | LinkageError e) {
				reason = "the probe of the window failed: " + e;
			}
			if (reason == null) {
				return new Pick(window, null, null, Backends.defaultWindow(backend, window, windows));
			}
			final String why = Backends.oneLine(reason.isBlank() ? "no reason given" : reason);
			return new Pick(null, "the preferred window '" + wanted + "' cannot open (" + why + ")", why, null);
		}
		return new Pick(null, "the preferred window '" + preferred.trim() + "' is unknown (available " + Backends.names(windows, WindowBackendProvider::name) + ")");
	}

	/**
	 * The default window of the API of the backend other than {@code chosen}, that no probe says it cannot open: the one that takes the
	 * place of a preferred window which opens badly. Null when there is none.
	 */
	private static WindowBackendProvider defaultWindow(final RenderBackendProvider backend, final WindowBackendProvider chosen,
			final List<WindowBackendProvider> windows) {
		for (final WindowBackendProvider window : windows) {
			if (window == chosen || !window.supports(backend.api()) || !window.defaultFor(backend.api())) {
				continue;
			}
			try {
				if (window.unavailable(backend.api()) == null) {
					return window;
				}
			} catch (final RuntimeException | LinkageError e) {
				LOGGER.debug("The probe of the window '{}' failed: {}", window.name(), e.toString());
			}
		}
		return null;
	}

	private static boolean hasWindowNamed(final List<WindowBackendProvider> windows, final String wanted) {
		for (final WindowBackendProvider window : windows) {
			if (window.name().equals(wanted)) {
				return true;
			}
		}
		return false;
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
					+ "' by default: ask for one with -D" + Backends.WINDOW_PROPERTY + "=NAME, windows for it " + Backends.names(showing, WindowBackendProvider::name)
					+ Backends.windowReasons(backend, windows));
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
