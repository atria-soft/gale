package org.atriasoft.gale;

/**
 * The application cannot start: no window or render backend can be made for it (an unknown {@code -Dgale.backend} or
 * {@code -Dgale.window}, a window that cannot show the API of the backend, a class path without any backend). Thrown by
 * {@link Gale#run} so that {@code main} ends with a failure instead of returning as if the application had run.
 */
public class GaleStartException extends IllegalStateException {
	private static final long serialVersionUID = 1L;

	/**
	 * @param message what is wrong, with the names available
	 * @param cause the refusal of the selection
	 */
	public GaleStartException(final String message, final Throwable cause) {
		super(message, cause);
	}
}
