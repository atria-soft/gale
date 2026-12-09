package org.atriasoft.gale.render;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The debug mode of the backends, one switch for both: {@code -Dgale.debug=true} (OpenGL checks, Vulkan validation layer),
 * or its alias {@code -Dgale.glDebug=true}. Either turns on the debug mode of whichever backend runs.
 */
public final class DebugSetting {
	/** The neutral system property. */
	public static final String PROPERTY = "gale.debug";
	/** The old name of {@link #PROPERTY}, kept as an alias. */
	public static final String ALIAS_PROPERTY = "gale.glDebug";
	private static final Logger LOGGER = LoggerFactory.getLogger(DebugSetting.class);
	private static final AtomicBoolean ALIAS_NOTED = new AtomicBoolean(false);

	private DebugSetting() {
	}

	/**
	 * Whether the debug mode is asked for, by {@code gale.debug} or by the alias {@code gale.glDebug}. The first use of the alone alias is
	 * logged once, with the name to prefer.
	 * @return true when one of the two properties is {@code true}
	 */
	public static boolean enabled() {
		return DebugSetting.resolve(System.getProperty(DebugSetting.PROPERTY), System.getProperty(DebugSetting.ALIAS_PROPERTY));
	}

	/**
	 * The pure rule of {@link #enabled()}.
	 * @param debug the value of {@code gale.debug}, null when not set
	 * @param alias the value of {@code gale.glDebug}, null when not set
	 * @return true when one of the two is {@code true}
	 */
	static boolean resolve(final String debug, final String alias) {
		final boolean main = Boolean.parseBoolean(debug);
		final boolean old = Boolean.parseBoolean(alias);
		if (old && !main && DebugSetting.noteAlias()) {
			DebugSetting.LOGGER.info("-D{}=true is an alias: prefer -D{}=true (the debug mode of GL and Vulkan)", DebugSetting.ALIAS_PROPERTY, DebugSetting.PROPERTY);
		}
		return main || old;
	}

	/** @return true the first time only, until {@link #resetNotice()} */
	static boolean noteAlias() {
		return DebugSetting.ALIAS_NOTED.compareAndSet(false, true);
	}

	/** Forget that the alias was announced (tests). */
	static void resetNotice() {
		DebugSetting.ALIAS_NOTED.set(false);
	}
}
