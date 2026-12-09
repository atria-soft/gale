package org.atriasoft.gale.window;

import java.util.Locale;

/**
 * The vertical sync of a window (RENDER_VULKAN.md decision V11): a software setting of the application, read when the window
 * opens and changeable while it runs ({@code GaleApplication.setVsync}). Neutral: the swap interval under OpenGL, the present
 * mode under Vulkan. Off by default (editors, checks); the game turns it on in its own options. The system property
 * {@code gale.vsync} ({@code true} or {@code false}) forces it, whatever the application asks (checks, trials). Pure.
 */
public final class VsyncSetting {
	/** The system property that forces the setting. */
	public static final String PROPERTY = "gale.vsync";

	private VsyncSetting() {
	}

	/**
	 * What the property forces.
	 * @param property the value of {@link #PROPERTY}, may be null
	 * @return {@code TRUE} or {@code FALSE} when it forces the setting, null when it is absent, blank or not a boolean
	 */
	public static Boolean forced(final String property) {
		if (property == null) {
			return null;
		}
		final String value = property.trim().toLowerCase(Locale.ROOT);
		if (value.equals("true")) {
			return Boolean.TRUE;
		}
		if (value.equals("false")) {
			return Boolean.FALSE;
		}
		return null;
	}

	/**
	 * Whether a property value is neither absent nor a boolean (the window says it once and ignores it).
	 * @param property the value of {@link #PROPERTY}, may be null
	 * @return true when it is set to something else than {@code true} or {@code false}
	 */
	public static boolean isInvalid(final String property) {
		return property != null && !property.isBlank() && VsyncSetting.forced(property) == null;
	}

	/**
	 * The setting a window applies.
	 * @param asked what the application asks
	 * @param property the value of {@link #PROPERTY}, may be null
	 * @return the property when it forces the setting, else what the application asks
	 */
	public static boolean effective(final boolean asked, final String property) {
		final Boolean forced = VsyncSetting.forced(property);
		return forced != null ? forced : asked;
	}

	/**
	 * The setting a window applies, the property read from the system.
	 * @param asked what the application asks
	 * @return the property when it forces the setting, else what the application asks
	 */
	public static boolean effective(final boolean asked) {
		return VsyncSetting.effective(asked, System.getProperty(VsyncSetting.PROPERTY));
	}
}
