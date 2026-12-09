package org.atriasoft.gale.platform;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The choice of the platform and the platform of the process (doc/PLATFORM_S2.md sections 2.4 to 2.6), on the model of
 * {@link org.atriasoft.gale.context.Backends}. The providers are found by {@link ServiceLoader}, each module declares its own
 * in {@code META-INF/services}:
 * <ul>
 * <li>{@code -Dgale.platform=NAME} ({@code null}, {@code steam}): prioritary, never replaced: a platform that cannot open is
 * refused with the reason;</li>
 * <li>without it, the provider of the highest priority that can open; one that cannot is skipped, and one {@code WARN} line says so
 * when something other than the null platform was passed over. With gale alone on the class path it is the null platform, without
 * a warning.</li>
 * </ul>
 * One platform per process: {@link org.atriasoft.gale.Gale#run} opens it before the window, the loop pumps it at each turn and
 * closes it after {@code onDestroy}. Before the opening and after the closing {@link #current()} gives the null platform.
 */
public final class Platforms {
	/** The system property that names the platform. */
	public static final String PROPERTY = "gale.platform";
	private static final Logger LOGGER = LoggerFactory.getLogger(Platforms.class);
	/** The platforms of gale and the module that brings each one, for the message of a missing module. */
	private static final Map<String, String> MODULES = Map.of("steam", "org.atriasoft:gale-steam");
	/** The entries of the service files the loader may fail to give before the search stops (the same failure may come again). */
	private static final int MAX_BROKEN_ENTRIES = 32;
	private static final Object LOCK = new Object();
	private static volatile GuardedPlatform current = null;
	/** True after {@link #close()} until the next opening: what {@link #open()} replaces. */
	private static volatile boolean ended = false;

	private Platforms() {
	}

	/**
	 * The platforms declared on the class path, the highest priority first. The null platform is always there. A provider that
	 * cannot be loaded (a class that is missing, a constructor that throws) is skipped with one {@code WARN} line giving the reason,
	 * and the choice goes on without it, unless {@code -Dgale.platform} names it: then the failure is the one of the platform asked
	 * for, and nothing takes its place.
	 * @return the providers
	 * @throws IllegalArgumentException when the platform named by {@code -Dgale.platform} cannot be loaded (the reason in the message)
	 */
	public static List<PlatformProvider> providers() {
		return Platforms.providers(ServiceLoader.load(PlatformProvider.class, PlatformProvider.class.getClassLoader()).stream().iterator(),
				System.getProperty(Platforms.PROPERTY), LOGGER::warn);
	}

	/**
	 * The providers among those a {@link ServiceLoader} gives, one that fails left out.
	 * @param found what the loader gives: its iteration or the creation of a provider may throw
	 * @param name the platform asked for with the system property, null or blank for none
	 * @param warning receives one line for each provider that is skipped
	 * @return the providers, the highest priority first, the null platform among them
	 * @throws IllegalArgumentException when the platform asked for (any name but {@code null}) is the one that failed, or when a failure
	 *         does not say which provider it is (it cannot be ruled out)
	 */
	static List<PlatformProvider> providers(final Iterator<ServiceLoader.Provider<PlatformProvider>> found, final String name,
			final Consumer<String> warning) {
		final List<PlatformProvider> loaded = new ArrayList<>();
		final String wanted = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
		String refusal = null;
		int broken = 0;
		while (broken < Platforms.MAX_BROKEN_ENTRIES) {
			ServiceLoader.Provider<PlatformProvider> candidate;
			try {
				if (!found.hasNext()) {
					break;
				}
				candidate = found.next();
			} catch (final ServiceConfigurationError | RuntimeException e) {
				// the loader could not read an entry of a service file, or load its class: which one is in the message
				broken++;
				final String reason = Platforms.oneLine(Platforms.reason(e));
				warning.accept("Platform: a provider is skipped (" + reason + ")");
				if (refusal == null && !wanted.isEmpty() && !NullPlatformProvider.NAME.equals(wanted)) {
					refusal = reason;
				}
				continue;
			}
			final String type = candidate.type().getName();
			try {
				final PlatformProvider provider = candidate.get();
				if (provider.name() == null || provider.name().isBlank()) {
					throw new IllegalStateException("it gives no name");
				}
				provider.priority();
				loaded.add(provider);
			} catch (final ServiceConfigurationError | RuntimeException | LinkageError e) {
				final String reason = Platforms.oneLine(Platforms.reason(e));
				warning.accept("Platform: provider " + type + " is skipped (" + reason + ")");
				if (refusal == null && type.toLowerCase(Locale.ROOT).contains(wanted) && !wanted.isEmpty()
						&& !NullPlatformProvider.NAME.equals(wanted)) {
					refusal = type + ": " + reason;
				}
			}
		}
		if (refusal != null) {
			throw new IllegalArgumentException("The platform '" + wanted + "' (-D" + Platforms.PROPERTY
					+ ") cannot be loaded, and no other is taken in its place: " + refusal);
		}
		boolean hasNull = false;
		for (final PlatformProvider provider : loaded) {
			hasNull |= NullPlatformProvider.NAME.equals(provider.name());
		}
		if (!hasNull) {
			loaded.add(new NullPlatformProvider());
		}
		loaded.sort(Comparator.comparingInt(PlatformProvider::priority).reversed().thenComparing(PlatformProvider::name));
		return loaded;
	}

	/**
	 * Choose and open among the declared providers, with the system property.
	 * @return the platform, open
	 * @throws IllegalArgumentException for an unknown name, or a platform asked for that cannot open (the reason in the message)
	 */
	public static PlatformDriver select() {
		return Platforms.select(System.getProperty(Platforms.PROPERTY), Platforms.providers(), LOGGER::warn);
	}

	/**
	 * Choose and open among given providers.
	 * @param name the name asked for, null or blank for the default choice
	 * @param providers the providers, the highest priority first
	 * @param announcement receives the one line that tells a platform of a higher priority was skipped for it cannot open, called
	 *        at most once and only for the default choice
	 * @return the platform, open
	 * @throws IllegalArgumentException for an unknown name, or a platform asked for that cannot open (the reason in the message)
	 */
	public static PlatformDriver select(final String name, final List<PlatformProvider> providers, final Consumer<String> announcement) {
		if (name == null || name.isBlank()) {
			return Platforms.chooseByPriority(providers, announcement);
		}
		final String wanted = name.trim().toLowerCase(Locale.ROOT);
		for (final PlatformProvider provider : providers) {
			if (!provider.name().equals(wanted)) {
				continue;
			}
			final String reason = Platforms.probe(provider);
			if (reason != null) {
				throw new IllegalArgumentException("The platform '" + wanted + "' (-D" + Platforms.PROPERTY
						+ ") cannot open, and no other is taken in its place: " + reason);
			}
			try {
				return provider.open();
			} catch (final RuntimeException | LinkageError e) {
				throw new IllegalArgumentException("The platform '" + wanted + "' (-D" + Platforms.PROPERTY
						+ ") cannot open, and no other is taken in its place: " + Platforms.reason(e), e);
			}
		}
		final String module = Platforms.MODULES.get(wanted);
		if (module != null) {
			throw new IllegalArgumentException("The platform '" + wanted + "' (-D" + Platforms.PROPERTY + ") is not on the class path: add the module "
					+ module + " at runtime scope (doc/PLATFORM_S2.md of gale); available " + Platforms.names(providers));
		}
		throw new IllegalArgumentException("Unknown platform '" + name + "' (-D" + Platforms.PROPERTY + "): available " + Platforms.names(providers));
	}

	private static PlatformDriver chooseByPriority(final List<PlatformProvider> providers, final Consumer<String> announcement) {
		final List<String> skipped = new ArrayList<>();
		for (final PlatformProvider provider : providers) {
			final String reason = Platforms.probe(provider);
			if (reason != null) {
				skipped.add("Platform: " + provider.name() + " unavailable (" + Platforms.oneLine(reason) + ")");
				continue;
			}
			final PlatformDriver opened;
			try {
				opened = provider.open();
			} catch (final RuntimeException | LinkageError e) {
				skipped.add("Platform: " + provider.name() + " unavailable (" + Platforms.oneLine(Platforms.reason(e)) + ")");
				continue;
			}
			if (!skipped.isEmpty()) {
				final boolean none = opened == NullPlatform.INSTANCE;
				announcement.accept(String.join("; ", skipped) + (none ? ", the game runs without it" : ", " + opened.name() + " is used instead"));
			}
			return opened;
		}
		announcement.accept(skipped.isEmpty() ? "Platform: no platform declared, the game runs without one"
				: String.join("; ", skipped) + ", the game runs without it");
		return NullPlatform.INSTANCE;
	}

	/** Why a platform cannot open, null when it can: a probe that throws counts as a reason, a blank reason is made readable. */
	private static String probe(final PlatformProvider provider) {
		String reason;
		try {
			reason = provider.unavailable();
		} catch (final RuntimeException | LinkageError e) {
			reason = "the probe of the platform failed: " + e;
		}
		if (reason != null && reason.isBlank()) {
			reason = "no reason given";
		}
		return reason;
	}

	private static String reason(final Throwable failure) {
		final String message = failure.getMessage();
		return message == null || message.isBlank() ? failure.toString() : message;
	}

	private static String oneLine(final String reason) {
		return reason.strip().replaceAll("\\s*\\R\\s*", "; ");
	}

	private static String names(final List<PlatformProvider> providers) {
		final List<String> names = new ArrayList<>();
		for (final PlatformProvider provider : providers) {
			names.add(provider.name());
		}
		return names.isEmpty() ? "none" : String.join(", ", names);
	}

	/**
	 * Open the platform of the process, the choice of the system properties, and announce it in the log. A platform that is already
	 * open and not ended is kept: a second call (a second {@code Gale.run} before the first ended, a library that opens it on its
	 * own) never closes the one the loop pumps. After {@link #close()} it opens again.
	 * @return the platform, never null
	 * @throws IllegalArgumentException when the platform asked for cannot open
	 */
	public static Platform open() {
		synchronized (Platforms.LOCK) {
			final GuardedPlatform now = Platforms.current;
			if (now != null && !Platforms.ended) {
				return now;
			}
			Platforms.closeCurrent();
			Platforms.ended = false;
			return Platforms.install(Platforms.select());
		}
	}

	/**
	 * Make a given platform the one of the process (the choice and the opening made by the caller): for the tests and the tools.
	 * The one open before is closed.
	 * @param driver the platform
	 * @return the platform, wrapped in its guard
	 */
	public static Platform install(final PlatformDriver driver) {
		synchronized (Platforms.LOCK) {
			Platforms.closeCurrent();
			Platforms.ended = false;
			final GuardedPlatform guarded = new GuardedPlatform(driver);
			Platforms.current = guarded;
			Platforms.announce(guarded);
			return guarded;
		}
	}

	private static void announce(final GuardedPlatform platform) {
		if (platform.current() == NullPlatform.INSTANCE) {
			LOGGER.info("Platform: null");
		} else {
			// never the name of the user nor an identifier of the account
			LOGGER.info("Platform: {} (form factor {}, language {})", platform.name(), platform.formFactor().name().toLowerCase(Locale.ROOT),
					platform.user().language().getLanguage());
		}
	}

	/**
	 * The platform of the process: the one {@link #open()} (or {@link #install}) made, the null platform before that and after
	 * {@link #close()}. It never opens a platform itself: one that nobody pumps nor closes would be left open (a test, a bench, a tool
	 * without {@code Gale.run}), and with a store on the class path it would start the store.
	 * @return the platform, never null
	 */
	public static Platform current() {
		final GuardedPlatform now = Platforms.current;
		return now != null && !Platforms.ended ? now : NullPlatform.INSTANCE;
	}

	/**
	 * One turn of the loop, called by gale on its thread before the application regenerates its display. Nothing opened: nothing.
	 * @return whether the overlay of the platform is open: gale draws this turn
	 */
	public static boolean pump() {
		final GuardedPlatform now = Platforms.current;
		return now != null && now.pump();
	}

	/**
	 * The end, called by gale on its thread after {@code onDestroy}: the queue is emptied, the platform closed, the null one takes
	 * over. Nothing opened: nothing.
	 */
	public static void close() {
		synchronized (Platforms.LOCK) {
			// ended first, then the platform is forgotten, then closed: a listener that is told the overlay closed and calls
			// Gale.platform() meets the null platform, never the one that is closing nor a new one
			Platforms.ended = true;
			Platforms.closeCurrent();
		}
	}

	/** For the tests: close what is open and forget that a platform was ever closed, so that the next {@link #open()} is a first one. */
	static void reset() {
		synchronized (Platforms.LOCK) {
			Platforms.closeCurrent();
			Platforms.ended = false;
		}
	}

	private static void closeCurrent() {
		final GuardedPlatform now = Platforms.current;
		Platforms.current = null;
		if (now != null) {
			final String name = now.name();
			now.close();
			LOGGER.info("Platform: {} closed", name);
		}
	}
}
