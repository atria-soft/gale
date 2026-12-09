package org.atriasoft.gale.platform;

import java.util.Locale;

/**
 * What the platform says of the person who plays.
 * <p>
 * The display name belongs to the presentation: it never goes into a game, a log line, a crash report or the telemetry
 * (doc/PLATFORM_S2.md section 4), so {@link #toString()} does not print it.
 * @param displayName the name to show, empty without a platform
 * @param language the language of the interface the player chose, the default locale without a platform
 */
public record PlatformUser(String displayName, Locale language) {
	/**
	 * A user, a null name becomes empty and a null language the default locale.
	 * @param displayName the name to show
	 * @param language the language
	 */
	public PlatformUser {
		displayName = displayName == null ? "" : displayName;
		language = language == null ? Locale.getDefault() : language;
	}

	@Override
	public String toString() {
		return "PlatformUser[language=" + this.language.toLanguageTag() + "]";
	}
}
