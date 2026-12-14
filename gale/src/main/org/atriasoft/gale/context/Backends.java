package org.atriasoft.gale.context;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.ServiceLoader;
import java.util.Set;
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
 * that draws (Vulkan, then OpenGL, since R6bis), never the null one; Vulkan on a software device alone is passed over for OpenGL
 * ({@link RenderBackendProvider#unsuitableByDefault()});</li>
 * <li>{@code -Dgale.window=NAME} ({@code headless}, {@code sdl}); without it the window of the highest priority
 * that is a default for the API of the backend ({@link WindowBackendProvider#defaultFor}): SDL3 for Vulkan and, since lot S5.4, for
 * OpenGL when SDL3 is installed and its video starts (lot R6.7; without it neither has a default window: Vulkan is skipped, OpenGL is refused
 * with the reasons), headless for the null backend; {@code -Dgale.window=headless} draws Vulkan off screen. The AWT window is gone since lot
 * S5.6 ({@code -Dgale.window=awt} is refused with a message that names SDL3); a window that shows one API only, pinned or preferred, makes
 * the default choice take the backend that it shows;</li>
 * <li>the preference of the application ({@code GaleApplication.setPreferredWindow}, lot S1.7): without {@code -Dgale.window}, the
 * window it names when it shows the API of the backend and its probe ({@link WindowBackendProvider#unavailable}) says nothing,
 * else the default window of the API and one {@code WARN} line with the reason. {@code -Dgale.window} always wins. A window that
 * nobody pinned (a preferred one, even when it is not the default of the API, or the default one) and that passes its probe, then fails
 * to open, is replaced by a new SDL3 window for the next backend of another API that can run, OpenGL in place of Vulkan
 * ({@link Selection#fallbackBackend()}, {@link WindowContext#create}); a window pinned by {@code -Dgale.window} and a backend named
 * with {@code -Dgale.backend} are never replaced.</li>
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
	/** The name of the window that lot S5.6 removed: asked for with {@code -Dgale.window}, it is refused with {@link #AWT_REMOVED}. */
	private static final String AWT_WINDOW = "awt";
	/** The refusal of {@code -Dgale.window=awt}: the window is SDL3's, and OpenGL is asked for with the render backend. */
	static final String AWT_REMOVED = "The AWT window is removed since lot S5 (doc/SDL_S5.md of gale): the window is the SDL3 one (-D"
			+ Backends.WINDOW_PROPERTY + "=sdl, the default); OpenGL is asked for with -D" + Backends.BACKEND_PROPERTY + "=gl, and opens in the SDL3 window too";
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
	 * @param fallback the window to open instead when {@code window} cannot open after its probe said nothing, only when {@code window} is
	 *        the application's preference or the default window of the backend and nothing pinned it with {@code -Dgale.window}, and
	 *        {@code fallbackBackend} is set; null otherwise (a window that was asked for is never replaced)
	 * @param fallbackBackend the render backend that goes with {@code fallback} when it is not {@code backend}: the default choice took
	 *        Vulkan for the window {@code sdl} (preferred, or the default one), no other window shows Vulkan, so a window that fails to open is replaced by a
	 *        new one of the default window of the next backend that can run (OpenGL, in a new SDL3 window since lot S5.4: {@code fallback} is then
	 *        the provider of the window that failed, which makes another window); null when {@code backend} stays
	 */
	public record Selection(RenderBackendProvider backend, WindowBackendProvider window, WindowBackendProvider fallback,
			RenderBackendProvider fallbackBackend) {
		/**
		 * A choice whose fallback window shows the same backend.
		 * @param backend the render backend
		 * @param window the window
		 * @param fallback the window to open instead, null for none
		 */
		public Selection(final RenderBackendProvider backend, final WindowBackendProvider window, final WindowBackendProvider fallback) {
			this(backend, window, fallback, null);
		}

		/**
		 * A choice with no fallback.
		 * @param backend the render backend
		 * @param window the window
		 */
		public Selection(final RenderBackendProvider backend, final WindowBackendProvider window) {
			this(backend, window, null, null);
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
		if (!Backends.isBlank(windowName) && Backends.normalized(windowName).equals(Backends.AWT_WINDOW)) {
			throw new IllegalArgumentException(Backends.AWT_REMOVED);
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
				return new Selection(backend, window);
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
	 * A backend able to run that the default choice put aside ({@link RenderBackendProvider#unsuitableByDefault()}), taken after all
	 * when no other backend can run.
	 * @param backend the backend
	 * @param pick its window
	 * @param skippedBefore the index of its own line in the announcement, which is left out when it is taken after all
	 */
	private record Deferred(RenderBackendProvider backend, Pick pick, int skippedBefore) {
	}

	/**
	 * The default choice: the backends that draw by decreasing priority, the first that the window asked for (or its default)
	 * can show and that has no reason not to run wins; the ones the window cannot show are skipped without a probe. A backend that
	 * can run but that is {@linkplain RenderBackendProvider#unsuitableByDefault() unsuitable as a default} (Vulkan on a software
	 * device) is put aside, one more line of the announcement, and taken only when no backend below it can run. The preferred window
	 * of the application (not pinned) that cannot show the API of a backend while it shows the API of another one makes the default
	 * choice pass the first one over, without a word: the application wants that window, and so the backend that shows in it.
	 */
	private static Selection chooseByPriority(final String windowName, final String preferredWindow,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
		final List<String> skipped = new ArrayList<>();
		final List<String> passedOver = new ArrayList<>();
		final List<String> windowRefusals = new ArrayList<>();
		RenderBackendProvider windowRefused = null;
		Deferred deferred = null;
		boolean draws = false;
		boolean probeFailed = false;
		int drawing = 0;
		for (final RenderBackendProvider backend : backends) {
			if (backend.api() == RenderApi.NONE) {
				continue;
			}
			draws = true;
			drawing++;
			final String preferredOnly = Backends.preferredWindowShowsOthers(windowName, preferredWindow, backend, backends, windows);
			if (preferredOnly != null) {
				LOGGER.debug("The render backend '{}' ({}) is passed over: {}", backend.name(), backend.api(), preferredOnly);
				passedOver.add("the render backend '" + backend.name() + "' (" + backend.api() + ") is passed over, " + preferredOnly);
				continue;
			}
			final Pick pick = Backends.windowFor(windowName, preferredWindow, backend, windows);
			final WindowBackendProvider window = pick.window();
			if (window == null) {
				if (windowRefused == null) {
					windowRefused = backend;
				}
				final String refusal = "the render backend '" + backend.name() + "' (" + backend.api() + ") is skipped, "
						+ (Backends.isBlank(windowName) ? "no window shows it by default" + Backends.windowReasons(backend, windows)
								: "the window '" + Backends.normalized(windowName) + "' cannot show it");
				windowRefusals.add(refusal);
				skipped.add(refusal);
				continue;
			}
			final String reason = Backends.probe(backend);
			if (reason != null) {
				probeFailed = true;
				skipped.add("the render backend '" + backend.name() + "' cannot run (" + Backends.oneLine(reason) + ")");
				continue;
			}
			final String unsuitable = deferred == null ? Backends.unsuitableByDefault(backend) : null;
			if (unsuitable != null) {
				deferred = new Deferred(backend, pick, skipped.size());
				skipped.add("the render backend '" + backend.name() + "' is not taken by default (" + Backends.oneLine(unsuitable) + ")");
				continue;
			}
			return Backends.accept(backend, pick, windowName, skipped, backends, windows, announcement);
		}
		if (deferred != null) {
			// nothing else can run: the backend that was put aside is better than none
			// a backend below it that the window cannot show is no news (-Dgale.window=headless asks for Vulkan, not for OpenGL): not said
			final List<String> others = new ArrayList<>(skipped);
			others.remove(deferred.skippedBefore());
			others.removeAll(windowRefusals);
			return Backends.accept(deferred.backend(), deferred.pick(), windowName, others, List.of(), windows, announcement);
		}
		if (!draws) {
			throw new IllegalArgumentException("No render backend draws: available " + Backends.names(backends, RenderBackendProvider::name)
					+ " (the null backend draws nothing: ask for it with -D" + Backends.BACKEND_PROPERTY + "=null; the modules "
					+ Backends.modules(false) + " bring the ones that draw, at runtime scope)");
		}
		if (!probeFailed && windowRefused != null) {
			if (Backends.isBlank(windowName) && windowRefusals.size() == drawing) {
				// every drawing backend lacks a default window (SDL3 is unusable here): the refusal of the whole choice,
				// not of the backend of the highest priority alone
				throw new IllegalArgumentException(Backends.noDefaultWindow(backends, windows));
			}
			// nothing was probed: the usual refusal of the window, for the backend of the highest priority
			Backends.chooseWindow(windowName, windowRefused, windows);
		}
		final List<String> all = new ArrayList<>(skipped);
		all.addAll(passedOver);
		throw new IllegalArgumentException("No render backend can run: " + String.join("; ", all));
	}

	/**
	 * Take a backend of the default choice: announce what was skipped before it, once, and carry the fallback of its window.
	 * The fallback is the one case of replacement left since lot S5.6: a window that nobody pinned (the preference of the application, even
	 * a window that is not the default one of the API, or the default window) shows this API alone, so when it fails to open the next backend of
	 * another API that can run, with a default window, takes its place: OpenGL in a new SDL3 window ({@link Selection#fallbackBackend()}).
	 * There is none when no such backend exists, when the window was pinned with {@code -Dgale.window}, and when the backend was named with
	 * {@code -Dgale.backend} (that choice never reaches this method: it is refused or taken as it is).
	 * @param windowName the window pinned with {@code -Dgale.window}, null or blank when none: only without one may the window (preferred or default) be
	 *        replaced, by the new SDL3 window of the next backend, when it fails to open
	 * @param laterBackends the backends to look at for that replacement (none when the backend is the last resort)
	 */
	private static Selection accept(final RenderBackendProvider backend, final Pick pick, final String windowName, final List<String> skipped,
			final List<RenderBackendProvider> laterBackends, final List<WindowBackendProvider> windows, final Consumer<String> announcement) {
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
		RenderBackendProvider fallbackBackend = null;
		if (pick.preferred() || Backends.isBlank(windowName)) {
			// a window nobody pinned (the preference of the application, whatever it is, or the default window of the backend) is the only one
			// that shows this API here: if it fails to open, the next backend of another API (OpenGL) opens its default window, a new SDL3 one;
			// the choice of a backend by name never comes here, it has no replacement
			fallbackBackend = Backends.nextBackendWithDefaultWindow(backend, laterBackends, windows);
		}
		if (fallbackBackend != null) {
			// the window of the failed one may be the default window of the next backend too (SDL3 shows both): it makes a new window,
			// nothing of the first one stays
			return new Selection(backend, pick.window(), Backends.defaultWindow(fallbackBackend, null, windows), fallbackBackend);
		}
		return new Selection(backend, pick.window());
	}

	/**
	 * The backend below {@code chosen}, of another API, that can run, is suitable as a default, and has a default window (the window of the
	 * choice included: SDL3 shows OpenGL as well as Vulkan, and a new window of it is opened): the one that takes the place of a window that
	 * fails to open when no other window shows the API of {@code chosen}.
	 */
	private static RenderBackendProvider nextBackendWithDefaultWindow(final RenderBackendProvider chosen,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows) {
		boolean below = false;
		for (final RenderBackendProvider backend : backends) {
			if (backend == chosen) {
				below = true;
				continue;
			}
			if (!below || backend.api() == RenderApi.NONE || backend.api() == chosen.api()) {
				continue;
			}
			if (Backends.defaultWindow(backend, null, windows) != null && Backends.probe(backend) == null
					&& Backends.unsuitableByDefault(backend) == null) {
				return backend;
			}
		}
		return null;
	}

	/** Why a backend that can run is not taken by default, null when it is: a probe that throws counts as no reason. */
	private static String unsuitableByDefault(final RenderBackendProvider backend) {
		try {
			final String reason = backend.unsuitableByDefault();
			return reason != null && reason.isBlank() ? "no reason given" : reason;
		} catch (final RuntimeException | LinkageError e) {
			LOGGER.debug("The check of the backend '{}' as a default failed: {}", backend.name(), e.toString());
			return null;
		}
	}

	/**
	 * Why the default choice passes a backend over: the preferred window of the application (nothing pins {@code -Dgale.window}) exists
	 * and cannot show its API, while it shows the API of another backend that draws. Null when the backend stays in the choice (no
	 * preference, a preferred window that shows it, or that shows no other backend: the null backend, a test).
	 */
	private static String preferredWindowShowsOthers(final String name, final String preferred, final RenderBackendProvider backend,
			final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows) {
		if (!Backends.isBlank(name) || Backends.isBlank(preferred)) {
			return null;
		}
		final String wanted = Backends.normalized(preferred);
		for (final WindowBackendProvider window : windows) {
			if (!window.name().equals(wanted) || window.supports(backend.api())) {
				continue;
			}
			for (final RenderBackendProvider other : backends) {
				if (other != backend && other.api() != RenderApi.NONE && window.supports(other.api())) {
					return "the preferred window '" + wanted + "' shows only " + other.api() + " (the render backend '" + other.name() + "')";
				}
			}
		}
		return null;
	}

	/**
	 * Why the windows that show the API of the backend cannot open on this machine ({@link WindowBackendProvider#unavailable}), as a
	 * suffix for a message: empty when none gives a reason. A probe that throws counts as a reason.
	 */
	private static String windowReasons(final RenderBackendProvider backend, final List<WindowBackendProvider> windows) {
		final List<String> reasons = Backends.windowReasonList(backend, windows);
		return reasons.isEmpty() ? "" : " (" + String.join("; ", reasons) + ")";
	}

	/**
	 * The refusal of a choice where no drawing backend has a default window: it says why the windows cannot open, and the way out. Since
	 * lot S5.4 SDL3's window is the only default window of Vulkan and OpenGL, so it is the reason of SDL3 that matters, not the backend
	 * of the highest priority the choice happened to ask first.
	 */
	private static String noDefaultWindow(final List<RenderBackendProvider> backends, final List<WindowBackendProvider> windows) {
		final List<String> names = new ArrayList<>();
		final Set<String> reasons = new LinkedHashSet<>();
		for (final RenderBackendProvider backend : backends) {
			if (backend.api() != RenderApi.NONE) {
				names.add("'" + backend.name() + "' (" + backend.api() + ")");
				reasons.addAll(Backends.windowReasonList(backend, windows));
			}
		}
		return "No window opens by default for the render backends " + String.join(", ", names) + ": "
				+ (reasons.isEmpty() ? "the SDL3 window, the default window of every drawing backend since lot S5.4, is not available"
						: String.join("; ", reasons))
				+ ". There is no other window since lot S5.6, which removed the AWT one (-D" + Backends.WINDOW_PROPERTY
				+ "=headless draws Vulkan off screen); " + Backends.sdlHint(System.getProperty("os.name")) + " to get the default window";
	}

	/**
	 * What to do when SDL3 does not load, for a system.
	 * @param osName the value of {@code os.name}
	 * @return the phrase: Windows names the DLL of the game folder, never a Linux package
	 */
	static String sdlHint(final String osName) {
		final String os = osName == null ? "" : osName.toLowerCase(Locale.ROOT);
		if (os.contains("win") && !os.contains("darwin")) {
			return "SDL3.dll is missing from the game folder (or cannot be loaded: -Dgale.sdl.library names the file to use); reinstall the game";
		}
		if (os.contains("mac") || os.contains("darwin")) {
			return "install SDL3 (libSDL3.0.dylib) and start from a graphical session";
		}
		return "install SDL3 (libSDL3.so.0) and start from a graphical session";
	}

	private static List<String> windowReasonList(final RenderBackendProvider backend, final List<WindowBackendProvider> windows) {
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
		return reasons;
	}

	/**
	 * A window found for a backend.
	 * @param window the window, null when there is none
	 * @param warning the line that tells the preferred window of the application was not taken, null when it was or none was asked
	 * @param why the reason inside {@code warning} (the probe of the window), null when there is none
	 * @param preferred whether the window was taken for the preference of the application
	 */
	private record Pick(WindowBackendProvider window, String warning, String why, boolean preferred) {
		Pick(final WindowBackendProvider window, final String warning) {
			this(window, warning, null, false);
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
						preference.why(), false);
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
				return new Pick(window, null, null, true);
			}
			final String why = Backends.oneLine(reason.isBlank() ? "no reason given" : reason);
			return new Pick(null, "the preferred window '" + wanted + "' cannot open (" + why + ")", why, false);
		}
		return new Pick(null, "the preferred window '" + preferred.trim() + "' is unknown (available " + Backends.names(windows, WindowBackendProvider::name) + ")");
	}

	/**
	 * The default window of the API of the backend other than {@code chosen} (null for any), that no probe says it cannot open: the one a
	 * window that fails to open is replaced by, for the next backend. Null when there is none.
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
