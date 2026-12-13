package org.atriasoft.gale.platform;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The kind of device the game runs on, as the platform knows it. Only a hint for presentation defaults (the size of the
 * interface, full screen): never a rule of a game.
 */
public enum FormFactor {
	/** A desktop or laptop computer with a keyboard and a mouse. */
	DESKTOP,
	/** A handheld console, such as the Steam Deck. */
	HANDHELD;

	/** The system property that forces the form factor whatever the platform says: {@code desktop} or {@code handheld}. */
	public static final String PROPERTY = "gale.platform.formFactor";
	/** The environment variable Steam sets to {@code 1} for a game it starts on a Steam Deck (doc/PLATFORM_S2.md section 2.9). */
	public static final String STEAM_DECK_VARIABLE = "SteamDeck";
	private static final Logger LOGGER = LoggerFactory.getLogger(FormFactor.class);
	private static final AtomicBoolean INVALID_WARNED = new AtomicBoolean();

	/**
	 * Read a form factor by its name.
	 * @param name the name, case ignored
	 * @return the form factor, null when the name is null, blank or unknown
	 */
	public static FormFactor parse(final String name) {
		if (name == null) {
			return null;
		}
		final String wanted = name.trim().toUpperCase(Locale.ROOT);
		for (final FormFactor value : FormFactor.values()) {
			if (value.name().equals(wanted)) {
				return value;
			}
		}
		return null;
	}

	/**
	 * The form factor the environment says, for a platform that knows nothing better: Steam sets {@code SteamDeck=1} for what it
	 * starts on a Steam Deck, a game added to it as a non-Steam game included, which is how the null platform sees the Deck.
	 * @param steamDeck the value of {@link #STEAM_DECK_VARIABLE}, null when it is not set
	 * @return {@link #HANDHELD} for {@code 1}, {@link #DESKTOP} otherwise
	 */
	public static FormFactor ofSteamDeck(final String steamDeck) {
		return "1".equals(steamDeck) ? HANDHELD : DESKTOP;
	}

	/**
	 * The form factor to use: the one {@link #PROPERTY} forces, else the one the platform detected. An invalid value of the property
	 * is ignored with one warning.
	 * @param detected what the platform says
	 * @return the form factor
	 */
	public static FormFactor effective(final FormFactor detected) {
		final String property = System.getProperty(FormFactor.PROPERTY);
		if (property == null || property.isBlank()) {
			return detected;
		}
		final FormFactor forced = FormFactor.parse(property);
		if (forced == null) {
			if (FormFactor.INVALID_WARNED.compareAndSet(false, true)) {
				FormFactor.LOGGER.warn("-D{}={} is neither desktop nor handheld: ignored", FormFactor.PROPERTY, property);
			}
			return detected;
		}
		return forced;
	}
}
