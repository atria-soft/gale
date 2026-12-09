package org.atriasoft.gale.platform;

/**
 * A platform that a module brings, found by {@link java.util.ServiceLoader} (the module declares it in
 * {@code META-INF/services/org.atriasoft.gale.platform.PlatformProvider}) and chosen by {@link Platforms}: the one of the
 * highest priority that can open, or the one {@code -Dgale.platform=NAME} names.
 */
public interface PlatformProvider {
	/**
	 * The name asked for with {@code -Dgale.platform}.
	 * @return the name, in lower case
	 */
	String name();

	/**
	 * The priority of the default choice: the highest that can open wins, the null platform is 0.
	 * @return the priority
	 */
	int priority();

	/**
	 * A cheap probe made before any window exists: why this platform cannot open here.
	 * @return the reason, null when nothing is known against it
	 */
	default String unavailable() {
		return null;
	}

	/**
	 * Open the platform. Called at most once per start, before the window opens.
	 * @return the platform, ready
	 * @throws RuntimeException with the reason when it cannot open
	 */
	PlatformDriver open();
}
